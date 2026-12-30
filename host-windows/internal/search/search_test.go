package search

import (
	"context"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"log"
	"net"
	"net/netip"
	"os"
	"path/filepath"
	"slices"
	"strings"
	"sync"
	"testing"
	"time"

	"lazy-remote/host-windows/internal/fakes"
	"lazy-remote/host-windows/internal/protocol"
)

const testPort = 47321

var testIdentity = [32]byte{1, 2, 3, 31: 32}

type datagram struct {
	data []byte
	addr netip.AddrPort
	err  error
}

// fakeSocket hands the search what the test delivers and keeps what it answers.
type fakeSocket struct {
	in     chan datagram // unbuffered: a delivery returns once the search took it
	closed chan struct{}
	once   sync.Once

	mu   sync.Mutex
	sent []datagram
}

func newFakeSocket() *fakeSocket {
	return &fakeSocket{in: make(chan datagram), closed: make(chan struct{})}
}

func (s *fakeSocket) ReadFromUDPAddrPort(p []byte) (int, netip.AddrPort, error) {
	select {
	case d := <-s.in:
		return copy(p, d.data), d.addr, d.err
	case <-s.closed:
		return 0, netip.AddrPort{}, net.ErrClosed
	}
}

func (s *fakeSocket) WriteToUDPAddrPort(p []byte, to netip.AddrPort) (int, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.sent = append(s.sent, datagram{data: slices.Clone(p), addr: to})
	return len(p), nil
}

func (s *fakeSocket) Close() error {
	s.once.Do(func() { close(s.closed) })
	return nil
}

func (s *fakeSocket) answers() []datagram {
	s.mu.Lock()
	defer s.mu.Unlock()
	return slices.Clone(s.sent)
}

func (s *fakeSocket) deliver(t *testing.T, d datagram) {
	t.Helper()
	select {
	case s.in <- d:
	case <-time.After(2 * time.Second):
		t.Fatal("the search does not read")
	}
}

// settle returns once the search has dealt with everything delivered before: it takes an empty datagram, which it
// ignores, only after that.
func (s *fakeSocket) settle(t *testing.T) {
	t.Helper()
	s.deliver(t, datagram{})
}

// serve runs the search on a fake socket until the test ends, and returns it with the function that stops it and the
// channel closed when it has ended.
func serve(t *testing.T, clk *fakes.FakeClock) (*fakeSocket, context.CancelFunc, <-chan struct{}) {
	t.Helper()
	socket, done := newFakeSocket(), make(chan struct{})
	ctx, cancel := context.WithCancel(context.Background())
	go func() {
		defer close(done)
		Serve(ctx, socket, clk, testPort, testIdentity)
	}()
	t.Cleanup(func() {
		cancel()
		ended(t, done)
	})
	return socket, cancel, done
}

func ended(t *testing.T, done <-chan struct{}) {
	t.Helper()
	select {
	case <-done:
	case <-time.After(2 * time.Second):
		t.Fatal("the search did not end")
	}
}

func question(nonce byte) []byte {
	return protocol.EncodeSearchQuestion(protocol.SearchQuestion{Nonce: [16]byte{nonce, 15: nonce}})
}

func from(address string) netip.AddrPort {
	return netip.AddrPortFrom(netip.MustParseAddr(address), 50000)
}

// ask delivers so many questions, each from another device, and returns how many answers they got.
func ask(t *testing.T, s *fakeSocket, questions int) int {
	t.Helper()
	before := len(s.answers())
	for i := range questions {
		s.deliver(t, datagram{data: question(byte(i)), addr: from(fmt.Sprintf("192.168.0.%d", i+1))})
	}
	s.settle(t)
	return len(s.answers()) - before
}

type lockedBuffer struct {
	mu sync.Mutex
	b  strings.Builder
}

func (l *lockedBuffer) Write(p []byte) (int, error) {
	l.mu.Lock()
	defer l.mu.Unlock()
	return l.b.Write(p)
}

func (l *lockedBuffer) String() string {
	l.mu.Lock()
	defer l.mu.Unlock()
	return l.b.String()
}

func captureLog(t *testing.T) *lockedBuffer {
	t.Helper()
	captured, previous := &lockedBuffer{}, log.Writer()
	log.SetOutput(captured)
	t.Cleanup(func() { log.SetOutput(previous) })
	return captured
}

// SPEC-012 AC-26: the host answers only who asked, with the nonce of the question, its port and its identity, and it
// never sends anything by itself.
func TestAnswersOnlyTheSenderWithThePortAndTheIdentity(t *testing.T) {
	socket, _, _ := serve(t, fakes.NewFakeClock(time.Now()))
	socket.settle(t)
	if sent := socket.answers(); len(sent) != 0 {
		t.Fatalf("sent %d datagrams without being asked", len(sent))
	}

	// Private and local origins, the same filter as the connection.
	origins := []string{"192.168.0.23", "10.1.2.3", "172.16.0.9", "172.31.255.1", "169.254.10.20", "127.0.0.1"}
	for i, origin := range origins {
		socket.deliver(t, datagram{data: question(byte(i + 1)), addr: from(origin)})
		socket.settle(t)
		sent := socket.answers()
		if len(sent) != i+1 {
			t.Fatalf("%s: %d answers, want %d", origin, len(sent), i+1)
		}
		last := sent[i]
		if last.addr != from(origin) {
			t.Errorf("%s: answered %v", origin, last.addr)
		}
		answer, ok := protocol.DecodeSearchAnswer(last.data)
		want := protocol.SearchAnswer{Nonce: [16]byte{byte(i + 1), 15: byte(i + 1)}, Port: testPort, Fingerprint: testIdentity}
		if !ok || answer != want || len(last.data) >= protocol.SearchQuestionSize {
			t.Errorf("%s: answer of %d bytes = %+v, %v; want %+v", origin, len(last.data), answer, ok, want)
		}
	}
}

func referenceDatagrams(t *testing.T) (invalid map[string][]byte) {
	t.Helper()
	content, err := os.ReadFile(filepath.Join("..", "..", "..", "testdata", "protocol", "search-messages.json"))
	if err != nil {
		t.Fatal(err)
	}
	type vector struct{ Name, Type, Hex string }
	var data struct{ Vectors, Invalid []vector }
	if err := json.Unmarshal(content, &data); err != nil {
		t.Fatal(err)
	}
	invalid = map[string][]byte{}
	add := func(vectors []vector, onlyType string) {
		for _, v := range vectors {
			if onlyType != "" && v.Type != onlyType {
				continue
			}
			raw, err := hex.DecodeString(v.Hex)
			if err != nil {
				t.Fatal(err)
			}
			invalid[v.Name] = raw
		}
	}
	add(data.Invalid, "SearchQuestion")
	add(data.Vectors, "SearchAnswer") // an answer is not a question
	if len(invalid) < 6 {
		t.Fatalf("only %d reference datagrams that are not a question", len(invalid))
	}
	return invalid
}

// SPEC-012 AC-27: what is not a question, or comes from a public address, gets no answer and leaves no record.
func TestIgnoresWhatIsNotAQuestionFromTheLocalNetwork(t *testing.T) {
	logged := captureLog(t)
	socket, _, _ := serve(t, fakes.NewFakeClock(time.Now()))

	others := referenceDatagrams(t)
	others["question_followed_by_much_more"] = append(question(1), make([]byte, 1400)...)
	for name, data := range others {
		socket.deliver(t, datagram{data: data, addr: from("192.168.0.23")})
		socket.settle(t)
		if sent := socket.answers(); len(sent) != 0 {
			t.Fatalf("%s got an answer", name)
		}
	}
	for _, origin := range []string{"8.8.8.8", "100.64.0.1", "172.32.0.1", "192.169.0.1", "0.0.0.0"} {
		socket.deliver(t, datagram{data: question(1), addr: from(origin)})
		socket.settle(t)
		if sent := socket.answers(); len(sent) != 0 {
			t.Fatalf("a question from %s got an answer", origin)
		}
	}
	if text := logged.String(); text != "" {
		t.Errorf("logged %q", text)
	}
}

// SPEC-012 AC-28: at most 20 answers in any second, for all the senders together; what passes that is dropped.
func TestAtMostTwentyAnswersInAnySecond(t *testing.T) {
	clk := fakes.NewFakeClock(time.Now())
	socket, _, _ := serve(t, clk)

	// What is not answered does not count.
	for range 30 {
		socket.deliver(t, datagram{data: question(1), addr: from("8.8.8.8")})
		socket.deliver(t, datagram{data: []byte("noise"), addr: from("192.168.0.23")})
	}
	steps := []struct {
		after       time.Duration
		asked, want int
	}{
		{0, 10, 10},                      // at 0 s
		{500 * time.Millisecond, 15, 10}, // at 0.5 s: 20 in the last second
		{499 * time.Millisecond, 5, 0},   // at 0.999 s
		{time.Millisecond, 15, 10},       // at 1 s: the first ten are old
		{499 * time.Millisecond, 5, 0},   // at 1.499 s
		{time.Millisecond, 30, 10},       // at 1.5 s
		{3 * time.Second, 30, 20},        // after a pause, 20 again, no more
	}
	for i, step := range steps {
		clk.Advance(step.after)
		if got := ask(t, socket, step.asked); got != step.want {
			t.Fatalf("step %d: %d answers to %d questions, want %d", i, got, step.asked, step.want)
		}
	}
}

// SPEC-012 AC-26: the search lasts as long as the program. A read that fails once (on Windows, the one after an answer
// to a closed port) does not end it, and does not turn it into a busy loop.
func TestGoesOnAfterAReadFailsWithoutSpinning(t *testing.T) {
	clk := fakes.NewFakeClock(time.Now())
	socket, _, _ := serve(t, clk)

	for i := range 3 {
		socket.deliver(t, datagram{err: errors.New("an existing connection was forcibly closed by the remote host")})
		deadline := time.Now().Add(2 * time.Second)
		for !clk.Due(retryPause) {
			if time.Now().After(deadline) {
				t.Fatalf("failure %d: no pause before reading again", i)
			}
			time.Sleep(time.Millisecond)
		}
		select {
		case socket.in <- datagram{data: question(1), addr: from("192.168.0.23")}:
			t.Fatalf("failure %d: read again before the pause ended", i)
		case <-time.After(20 * time.Millisecond):
		}
		clk.Advance(retryPause)
		if got := ask(t, socket, 1); got != 1 {
			t.Fatalf("failure %d: %d answers after it", i, got)
		}
	}
}

// SPEC-012 AC-26: the search ends with the program, also while it waits after a failure.
func TestEndsWithTheProgram(t *testing.T) {
	t.Run("while it reads", func(t *testing.T) {
		socket, cancel, done := serve(t, fakes.NewFakeClock(time.Now()))
		socket.settle(t)
		cancel()
		ended(t, done)
		select {
		case <-socket.closed:
		default:
			t.Error("the socket stayed open")
		}
	})
	t.Run("during the pause", func(t *testing.T) {
		socket, cancel, done := serve(t, fakes.NewFakeClock(time.Now()))
		socket.deliver(t, datagram{err: errors.New("failure")})
		cancel() // the fake clock never ends the pause
		ended(t, done)
	})
	t.Run("with the socket closed", func(t *testing.T) {
		socket, _, done := serve(t, fakes.NewFakeClock(time.Now()))
		_ = socket.Close()
		ended(t, done)
	})
}

// SPEC-012 AC-29: with the port in use, the host goes on without the search, and says so.
func TestStartReportsAPortInUse(t *testing.T) {
	logged := captureLog(t)
	busy := func() (Socket, error) { return nil, errors.New("only one usage of each socket address is permitted") }
	if Start(context.Background(), busy, fakes.NewFakeClock(time.Now()), testPort, testIdentity) {
		t.Fatal("Start() = true with the port in use")
	}
	if text := logged.String(); !strings.Contains(text, "only one usage") {
		t.Errorf("the reason was not logged: %q", text)
	}

	socket := newFakeSocket()
	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()
	free := func() (Socket, error) { return socket, nil }
	if !Start(ctx, free, fakes.NewFakeClock(time.Now()), testPort, testIdentity) {
		t.Fatal("Start() = false with the port free")
	}
	if got := ask(t, socket, 1); got != 1 {
		t.Fatalf("%d answers", got)
	}
	cancel()
	ended(t, socket.closed)
}
