package server

import (
	"context"
	"errors"
	"io"
	"log"
	"net"
	"net/netip"
	"regexp"
	"runtime"
	"slices"
	"strings"
	"sync"
	"sync/atomic"
	"testing"
	"time"

	"lazy-remote/host-windows/internal/fakes"
	"lazy-remote/host-windows/internal/input"
	"lazy-remote/host-windows/internal/pairing"
	"lazy-remote/host-windows/internal/protocol"
	"lazy-remote/host-windows/internal/session"
	"lazy-remote/host-windows/internal/video"
)

// peer is the simulated client side of one connection.
type peer struct {
	t    *testing.T
	conn net.Conn
	done chan struct{} // closed when the host handler returns
}

// connect starts a host handler over an in-memory connection. wrap, when given,
// replaces the host end.
func connect(t *testing.T, srv *Server, wrap ...func(net.Conn) net.Conn) *peer {
	t.Helper()
	hostEnd, clientEnd := net.Pipe()
	for _, w := range wrap {
		hostEnd = w(hostEnd)
	}
	p := &peer{t: t, conn: clientEnd, done: make(chan struct{})}
	go func() {
		defer close(p.done)
		srv.handleConn(context.Background(), hostEnd)
	}()
	t.Cleanup(func() {
		_ = clientEnd.Close()
		p.waitDone()
	})
	return p
}

func (p *peer) send(msgs ...protocol.Message) {
	p.t.Helper()
	for _, msg := range msgs {
		writeMsg(p.t, p.conn, msg)
	}
}

func (p *peer) read() protocol.Message {
	p.t.Helper()
	return readMsg(p.t, p.conn)
}

func (p *peer) expect(want protocol.Message) {
	p.t.Helper()
	got := p.read()
	wantBytes, err := protocol.EncodeMessage(want)
	if err != nil {
		p.t.Fatalf("encode %#v: %v", want, err)
	}
	gotBytes, err := protocol.EncodeMessage(got)
	if err != nil || string(gotBytes) != string(wantBytes) {
		p.t.Fatalf("got %#v, want %#v", got, want)
	}
}

func (p *peer) expectEOF() {
	p.t.Helper()
	_ = p.conn.SetReadDeadline(time.Now().Add(2 * time.Second))
	msg, err := protocol.ReadMessage(p.conn)
	if !errors.Is(err, io.EOF) {
		p.t.Fatalf("got (%#v, %v), want EOF", msg, err)
	}
}

func (p *peer) waitDone() {
	p.t.Helper()
	select {
	case <-p.done:
	case <-time.After(2 * time.Second):
		p.t.Fatal("host handler did not return")
	}
}

var clientHello = protocol.Hello{
	Version: protocol.Version, Role: protocol.RoleClient, Codecs: []protocol.Codec{protocol.CodecJPEG},
}

func (p *peer) hello() {
	p.t.Helper()
	p.send(clientHello)
	if msg, ok := p.read().(protocol.Hello); !ok {
		p.t.Fatalf("expected host Hello, got %#v", msg)
	}
}

func (p *peer) authenticate(auth protocol.Message) protocol.SessionAccepted {
	p.t.Helper()
	p.hello()
	p.send(auth)
	msg := p.read()
	accepted, ok := msg.(protocol.SessionAccepted)
	if !ok {
		p.t.Fatalf("expected SessionAccepted, got %#v", msg)
	}
	return accepted
}

// hold presses Ctrl and the left button and waits for both acknowledgements.
func (p *peer) hold() {
	p.t.Helper()
	p.send(protocol.Key{Seq: 1, Key: input.KeyCtrl, Pressed: protocol.StatePressed})
	p.expect(protocol.InputAck{LastSeq: 1})
	p.send(protocol.MouseButton{Seq: 2, Button: protocol.MouseButtonLeft, Pressed: protocol.StatePressed})
	p.expect(protocol.InputAck{LastSeq: 2})
}

// released reports whether everything hold pressed was released.
func released(inj *fakes.FakeInjector) bool {
	events := inj.Snapshot()
	return slices.Contains(events, fakes.RecordedInputEvent{Kind: "key", VK: 0xA2}) &&
		slices.Contains(events, fakes.RecordedInputEvent{Kind: "mouse_button", Button: protocol.MouseButtonLeft})
}

type host struct {
	srv      *Server
	inj      *fakes.FakeInjector
	sessions *session.Manager
	pin      protocol.PairRequest
	hasToken func() bool
}

func newHost(t *testing.T) host {
	t.Helper()
	srv, pm, inj, sm := newTestServer(t)
	return host{srv: srv, inj: inj, sessions: sm, pin: protocol.PairRequest{PIN: currentPIN(t, pm)}, hasToken: pm.HasToken}
}

// assertEnded checks the session is over: keys released, token invalid, Waiting.
func (h host) assertEnded(t *testing.T) {
	t.Helper()
	waitForState(t, h.sessions, session.Waiting)
	if h.hasToken() {
		t.Fatal("token is still valid")
	}
}

func resumeRejected(t *testing.T, h host, token [protocol.TokenLength]byte) {
	t.Helper()
	p := connect(t, h.srv)
	p.hello()
	p.send(protocol.ResumeRequest{Token: token})
	p.expect(protocol.AuthRejected{Reason: protocol.AuthRejectTokenInvalid})
}

// SPEC-001 AC-13 and SPEC-006 AC-2.
func TestRevokeReleasesInvalidatesAndCloses(t *testing.T) {
	h := newHost(t)
	p := connect(t, h.srv)
	accepted := p.authenticate(h.pin)
	p.hold()

	h.sessions.Revoke()
	p.expect(protocol.Close{Reason: protocol.CloseEndedByHost})
	p.expectEOF()
	p.waitDone()
	if !released(h.inj) {
		t.Fatalf("keys not released: %+v", h.inj.Snapshot())
	}
	h.assertEnded(t)
	resumeRejected(t, h, accepted.Token)
}

// blockingConn simulates a socket that stops accepting data and ignores write
// deadlines: only Close unblocks it.
type blockingConn struct {
	net.Conn
	stuck  atomic.Bool
	closed chan struct{}
	once   sync.Once
}

func (c *blockingConn) Write(p []byte) (int, error) {
	if c.stuck.Load() {
		<-c.closed
		return 0, net.ErrClosed
	}
	return c.Conn.Write(p)
}

func (c *blockingConn) Close() error {
	c.once.Do(func() { close(c.closed) })
	return c.Conn.Close()
}

// SPEC-006 AC-7 and Cenário 6: neither revocation nor shutdown may depend on the
// socket accepting the farewell.
func TestStuckSocketDoesNotDelayTermination(t *testing.T) {
	for name, end := range map[string]func(*session.Manager) bool{
		"revoke":   (*session.Manager).Revoke,
		"shutdown": (*session.Manager).Shutdown,
	} {
		t.Run(name, func(t *testing.T) {
			h := newHost(t)
			var stuck *blockingConn
			p := connect(t, h.srv, func(c net.Conn) net.Conn {
				stuck = &blockingConn{Conn: c, closed: make(chan struct{})}
				return stuck
			})
			p.authenticate(h.pin)
			p.hold()

			stuck.stuck.Store(true)
			p.send(protocol.Ping{SentUS: 1}) // leaves the writer blocked on the Pong
			p.send(protocol.Ping{SentUS: 2}) // and the session loop still responsive

			start := time.Now()
			end(h.sessions)
			if h.hasToken() {
				t.Fatal("token must be invalid before the socket is touched")
			}
			waitUntil(t, "the release", func() bool { return released(h.inj) })
			select {
			case <-stuck.closed:
				t.Fatalf("the socket was closed before the input was released, %s after the order", time.Since(start))
			default:
			}
			p.waitDone()
			if elapsed := time.Since(start); elapsed >= time.Second {
				t.Fatalf("termination took %s", elapsed)
			}
			if !released(h.inj) {
				t.Fatalf("keys not released: %+v", h.inj.Snapshot())
			}
		})
	}
}

// pipeListener hands out queued in-memory connections.
type pipeListener struct {
	conns  chan net.Conn
	closed chan struct{}
	once   sync.Once
}

func (l *pipeListener) Accept() (net.Conn, error) {
	select {
	case c := <-l.conns:
		return c, nil
	case <-l.closed:
		return nil, net.ErrClosed
	}
}

func (l *pipeListener) Close() error {
	l.once.Do(func() { close(l.closed) })
	return nil
}

func (*pipeListener) Addr() net.Addr { return pipeAddr{} }

// SPEC-006 AC-5: cancelling Serve sends Close(host_shutdown), closes the listener
// and cuts connections that are still in the handshake, within 1 s.
func TestServeShutdown(t *testing.T) {
	h := newHost(t)
	listener := &pipeListener{conns: make(chan net.Conn), closed: make(chan struct{})}
	h.srv.cfg.Listener = listener
	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()
	served := make(chan error, 1)
	go func() { served <- h.srv.Serve(ctx) }()

	dial := func() *peer {
		hostEnd, clientEnd := net.Pipe()
		t.Cleanup(func() { _ = clientEnd.Close() })
		listener.conns <- hostEnd
		return &peer{t: t, conn: clientEnd}
	}
	active := dial()
	active.authenticate(h.pin)
	active.hold()
	idle := dial()

	start := time.Now()
	cancel()
	active.expect(protocol.Close{Reason: protocol.CloseHostShutdown})
	active.expectEOF()
	idle.expectEOF()
	select {
	case err := <-served:
		if err != nil {
			t.Fatalf("Serve: %v", err)
		}
	case <-time.After(time.Second):
		t.Fatal("Serve did not return within 1 s")
	}
	if elapsed := time.Since(start); elapsed >= time.Second {
		t.Fatalf("shutdown took %s", elapsed)
	}
	select {
	case <-listener.closed:
	default:
		t.Fatal("listener is still open")
	}
	if !released(h.inj) || h.hasToken() {
		t.Fatal("session was not cleaned up before Serve returned")
	}
}

// SPEC-001 AC-13 and SPEC-006 AC-4: any Close from the client invalidates the token, releases keys and buttons,
// closes the connection and returns to Waiting. TestCrossedCloses covers the end of the video and the limit of 1 s.
func TestAnyClientCloseInvalidatesToken(t *testing.T) {
	for reason := protocol.CloseEndedByClient; reason <= protocol.CloseReplaced; reason++ {
		h := newHost(t)
		p := connect(t, h.srv)
		p.authenticate(h.pin)
		p.hold()
		p.send(protocol.Close{Reason: reason})
		p.expectEOF()
		p.waitDone()
		if !released(h.inj) {
			t.Fatalf("reason %d: keys not released", reason)
		}
		h.assertEnded(t)
	}
}

// SPEC-001 AC-11 and AC-12, SPEC-004 AC-9.
func TestDropAndResumeRequest(t *testing.T) {
	h := newHost(t)
	first := connect(t, h.srv)
	accepted := first.authenticate(h.pin)
	first.hold()
	_ = first.conn.Close()
	first.waitDone()
	waitForState(t, h.sessions, session.AwaitingReconnect)
	if !released(h.inj) {
		t.Fatalf("keys not released on drop: %+v", h.inj.Snapshot())
	}

	second := connect(t, h.srv)
	again := second.authenticate(protocol.ResumeRequest{Token: accepted.Token})
	if again.Token != accepted.Token {
		t.Fatal("resume must keep the token")
	}
	second.send(protocol.ReleaseAll{Seq: 1}) // seq restarts at 1
	second.expect(protocol.InputAck{LastSeq: 1})
}

// SPEC-001 AC-12: until the last instant of the 30 s the token still works, and the video of the new connection
// starts over, with its own configuration and a keyframe.
// SPEC-003 AC-4: after that, a frame is a keyframe when the client asks for one.
func TestResumedVideoStartsWithKeyframe(t *testing.T) {
	m := newMultiHost(t, singleLayout(1920, 1080))
	m.encoder.CodecID = protocol.CodecH264 // a still JPEG frame is reused, and always a keyframe
	first := connect(t, m.srv)
	accepted := first.authenticate(m.pin)
	first.nextStreamConfig()
	_ = first.conn.Close()
	first.waitDone()
	waitForState(t, m.sessions, session.AwaitingReconnect)
	waitUntil(t, "the reconnect window", func() bool { return m.clock.Due(30 * time.Second) })
	m.clock.Advance(30*time.Second - time.Millisecond)

	second := connect(t, m.srv)
	if again := second.authenticate(protocol.ResumeRequest{Token: accepted.Token}); again.Token != accepted.Token {
		t.Fatal("resume must keep the token")
	}
	config := second.nextStreamConfig()
	expectFrame := func(name string, keyframe bool) {
		t.Helper()
		m.tick()
		frame := second.readUntil(func(msg protocol.Message) bool {
			_, ok := msg.(protocol.VideoFrame)
			return ok
		}).(protocol.VideoFrame)
		if frame.ConfigID != config.ConfigID || frame.Keyframe != keyframe {
			t.Fatalf("%s frame: config %d, keyframe %v; want config %d, keyframe %v",
				name, frame.ConfigID, frame.Keyframe, config.ConfigID, keyframe)
		}
	}
	expectFrame("first", true)
	expectFrame("second", false)
	second.send(protocol.KeyframeRequest{})
	expectFrame("requested", true)
}

// SPEC-001 AC-18 and Cenário 9: a link cut in the middle of a frame is a drop. Input is
// released and the token survives, so the client comes back without a new PIN.
func TestLinkCutMidFrameKeepsSession(t *testing.T) {
	for name, raw := range map[string][]byte{
		"in the header":    {0x20, 0x00, 0x00},
		"before the body":  {0x20, 0x00, 0x00, 0x00, 0x00, 0x08},
		"in the body":      {0x20, 0x00, 0x00, 0x00, 0x00, 0x08, 0x00, 0x01},
		"in a large frame": append([]byte{0x45, 0x00, 0x00, 0x00, 0x04, 0x00}, make([]byte, 900)...),
	} {
		t.Run(name, func(t *testing.T) {
			h := newHost(t)
			first := connect(t, h.srv)
			accepted := first.authenticate(h.pin)
			first.hold()
			if _, err := first.conn.Write(raw); err != nil {
				t.Fatalf("write: %v", err)
			}
			_ = first.conn.Close()
			first.waitDone()
			waitForState(t, h.sessions, session.AwaitingReconnect)
			if !released(h.inj) {
				t.Fatalf("keys not released on drop: %+v", h.inj.Snapshot())
			}

			second := connect(t, h.srv)
			again := second.authenticate(protocol.ResumeRequest{Token: accepted.Token})
			if again.Token != accepted.Token {
				t.Fatal("resume must keep the token")
			}
		})
	}
}

// SPEC-001 AC-13: Close(replaced) keeps the token. The replaced connection ending at the same time must not drop the
// new one, and revocation must still reach it.
func TestReplacementWithSimultaneousDrop(t *testing.T) {
	for range 20 {
		h := newHost(t)
		old := connect(t, h.srv)
		accepted := old.authenticate(h.pin)
		old.hold()

		next := connect(t, h.srv)
		next.hello()
		next.send(protocol.ResumeRequest{Token: accepted.Token})
		_ = old.conn.Close()
		if _, ok := next.read().(protocol.SessionAccepted); !ok {
			t.Fatal("expected SessionAccepted")
		}
		old.waitDone()
		next.send(protocol.ReleaseAll{Seq: 1})
		next.expect(protocol.InputAck{LastSeq: 1})
		if got := h.sessions.State(); got != session.Active {
			t.Fatalf("state = %s, want Active", got)
		}
		if !released(h.inj) {
			t.Fatal("the replaced connection must release its input")
		}

		h.sessions.Revoke()
		next.expect(protocol.Close{Reason: protocol.CloseEndedByHost})
		next.waitDone()
		h.assertEnded(t)
	}
}

// SPEC-001 AC-13 and SPEC-004 AC-9: the replaced connection is told so and releases its input. The new one only acts
// after that, so nothing it presses is released by the other.
func TestReplacedConnectionReleasesFirst(t *testing.T) {
	h := newHost(t)
	inj := &gatedInjector{FakeInjector: h.inj, entered: make(chan struct{}, 1), gate: make(chan struct{}), pressed: false}
	h.srv.cfg.Injector = inj
	old := connect(t, h.srv)
	accepted := old.authenticate(h.pin)
	old.hold()

	next := connect(t, h.srv)
	next.authenticate(protocol.ResumeRequest{Token: accepted.Token})
	inj.waitEntered(t) // the old connection is releasing
	acknowledged := make(chan struct{})
	go func() {
		defer close(acknowledged)
		next.send(protocol.Key{Seq: 1, Key: input.KeyCtrl, Pressed: protocol.StatePressed})
		next.expect(protocol.InputAck{LastSeq: 1})
	}()
	select {
	case <-acknowledged:
		t.Fatalf("the new connection acted before the release: %+v", h.inj.Snapshot())
	case <-time.After(50 * time.Millisecond):
	}
	close(inj.gate)
	old.expect(protocol.Close{Reason: protocol.CloseReplaced})
	old.expectEOF()
	<-acknowledged
	events := h.inj.Snapshot()
	if len(events) != 5 || events[4] != (fakes.RecordedInputEvent{Kind: "key", VK: 0xA2, Pressed: true}) {
		t.Fatalf("events = %+v, want two presses, two releases and the new press", events)
	}
}

// SPEC-006 AC-2: what the host has read but not applied when the user presses R is thrown away.
func TestInputWaitingAtTheRevocationIsDiscarded(t *testing.T) {
	press := func(pressed bool) fakes.RecordedInputEvent {
		return fakes.RecordedInputEvent{Kind: "mouse_button", Button: protocol.MouseButtonLeft, Pressed: pressed}
	}
	for range 20 { // the event and the order are both ready, and the host could pick either one
		h := newHost(t)
		inj := &gatedInjector{FakeInjector: h.inj, entered: make(chan struct{}, 1), gate: make(chan struct{}), pressed: true}
		h.srv.cfg.Injector = inj
		p := connect(t, h.srv)
		p.authenticate(h.pin)
		p.send(button(1, protocol.MouseButtonLeft, protocol.StatePressed))
		inj.waitEntered(t)
		p.send(protocol.Key{Seq: 2, Key: input.KeyEnter, Pressed: protocol.StatePressed})
		time.Sleep(time.Millisecond) // the reader hands it over
		if !h.sessions.Revoke() {
			t.Fatal("Revoke had no effect")
		}
		close(inj.gate)
		p.expect(protocol.InputAck{LastSeq: 1})
		p.expect(protocol.Close{Reason: protocol.CloseEndedByHost})
		p.waitDone()
		if got := h.inj.Snapshot(); !slices.Equal(got, []fakes.RecordedInputEvent{press(true), press(false)}) {
			t.Fatalf("events = %+v, want the click and its release", got)
		}
	}
}

// SPEC-001 AC-10.
func TestHeartbeatPingWhenIdle(t *testing.T) {
	h := newHost(t)
	p := connect(t, h.srv)
	p.authenticate(h.pin)

	clk := h.srv.cfg.Clock.(*fakes.FakeClock)
	stop := make(chan struct{})
	defer close(stop)
	go func() {
		for {
			select {
			case <-stop:
				return
			case <-time.After(10 * time.Millisecond):
				clk.Advance(time.Second)
			}
		}
	}()
	if msg, ok := p.read().(protocol.Ping); !ok {
		t.Fatalf("expected Ping, got %#v", msg)
	}
}

func TestSilentClientIsDropped(t *testing.T) {
	h := newHost(t)
	h.srv.cfg.SessionTimeout = 100 * time.Millisecond
	p := connect(t, h.srv)
	p.authenticate(h.pin)
	p.waitDone()
	waitForState(t, h.sessions, session.AwaitingReconnect)
}

// SPEC-001 AC-9.
func TestSequenceOutOfOrderEndsSession(t *testing.T) {
	h := newHost(t)
	p := connect(t, h.srv)
	p.authenticate(h.pin)
	p.hold()
	before := len(h.inj.Snapshot())
	p.send(protocol.Key{Seq: 9, Key: input.KeyEnter, Pressed: protocol.StatePressed})
	p.expect(protocol.Close{Reason: protocol.CloseProtocolError})
	p.waitDone()
	if got := len(h.inj.Snapshot()) - before; got != 2 {
		t.Fatalf("injected %d events, want only the two releases", got)
	}
	h.assertEnded(t)
}

// SPEC-001 AC-2, AC-13 and Cenário 3.
func TestInvalidFrameEndsSessionAsProtocolError(t *testing.T) {
	for name, raw := range map[string][]byte{
		"oversized payload": {0x44, 0x00, 0x00, 0x40, 0x00, 0x01},
		"non-zero flags":    {0x20, 0x01, 0x00, 0x00, 0x00, 0x00},
		"unknown type":      {0x7f, 0x00, 0x00, 0x00, 0x00, 0x00},
		"short payload":     {0x20, 0x00, 0x00, 0x00, 0x00, 0x01, 0x00},
	} {
		t.Run(name, func(t *testing.T) {
			h := newHost(t)
			p := connect(t, h.srv)
			p.authenticate(h.pin)
			p.hold()
			// The host stops reading after a bad header, so the write may fail.
			_ = p.conn.SetWriteDeadline(time.Now().Add(time.Second))
			go func() { _, _ = p.conn.Write(raw) }()
			p.expect(protocol.Close{Reason: protocol.CloseProtocolError})
			p.waitDone()
			if !released(h.inj) {
				t.Fatal("keys not released")
			}
			h.assertEnded(t)
		})
	}
}

// SPEC-001 AC-14: an origin outside the local network gets nothing, not even the Hello.
func TestForeignOriginIsIgnored(t *testing.T) {
	h := newHost(t)
	var asked []netip.Addr
	h.srv.cfg.AllowAddr = func(addr netip.Addr) bool {
		asked = append(asked, addr)
		return false
	}
	p := connect(t, h.srv)
	p.expectEOF()
	p.waitDone()
	if len(asked) != 1 {
		t.Fatalf("origins checked = %v, want the one of the connection", asked)
	}
}

// SPEC-001 AC-2 before the authentication: the host answers an invalid frame with the reason, and says nothing to a link
// that was cut. Neither spends the PIN nor counts as an attempt.
func TestBrokenHandshakeCostsNothing(t *testing.T) {
	encode := func(msg protocol.Message) []byte {
		raw, err := protocol.EncodeMessage(msg)
		if err != nil {
			t.Fatalf("encode: %v", err)
		}
		return raw
	}
	hello, pair := encode(clientHello), encode(protocol.PairRequest{PIN: [protocol.PINLength]byte{'0', '0', '0', '0', '0', '0'}})
	cases := map[string]struct {
		afterHello bool
		raw        []byte
		invalid    bool
	}{
		"nothing sent":              {},
		"cut in the Hello header":   {raw: hello[:3]},
		"cut before the Hello body": {raw: hello[:6]},
		"cut in the Hello body":     {raw: hello[:8]},
		"cut after the Hello":       {afterHello: true},
		"cut in the PIN header":     {afterHello: true, raw: pair[:4]},
		"cut in the PIN":            {afterHello: true, raw: pair[:len(pair)-1]},
		"oversized payload":         {raw: []byte{0x44, 0x00, 0x00, 0x40, 0x00, 0x01}, invalid: true},
		"unknown type after Hello":  {afterHello: true, raw: []byte{0x7f, 0x00, 0x00, 0x00, 0x00, 0x00}, invalid: true},
		"short PIN":                 {afterHello: true, raw: []byte{0x03, 0x00, 0x00, 0x00, 0x00, 0x01, 0x30}, invalid: true},
	}
	h := newHost(t)
	for name, c := range cases {
		for range pairing.LockoutThreshold {
			p := connect(t, h.srv)
			if c.afterHello {
				p.hello()
			}
			if c.invalid {
				go func() { _, _ = p.conn.Write(c.raw) }() // the host stops reading at the bad header
				if got, ok := p.read().(protocol.Close); !ok || got.Reason != protocol.CloseProtocolError {
					t.Fatalf("%s: got %#v, want Close(protocol_error)", name, got)
				}
				p.expectEOF()
				continue
			}
			if _, err := p.conn.Write(c.raw); err != nil {
				t.Fatalf("%s: %v", name, err)
			}
			_ = p.conn.Close()
			p.waitDone()
		}
	}
	connect(t, h.srv).authenticate(h.pin)
}

// SPEC-001 AC-3, AC-4, AC-5 and AC-19.
func TestPreAuthentication(t *testing.T) {
	t.Run("ping and pong are allowed after Hello", func(t *testing.T) {
		h := newHost(t)
		p := connect(t, h.srv)
		p.hello()
		p.send(protocol.Ping{SentUS: 7})
		p.expect(protocol.Pong{EchoUS: 7})
		p.send(protocol.Pong{}, h.pin)
		if _, ok := p.read().(protocol.SessionAccepted); !ok {
			t.Fatal("expected SessionAccepted")
		}
	})
	t.Run("first message must be Hello", func(t *testing.T) {
		h := newHost(t)
		p := connect(t, h.srv)
		p.send(h.pin)
		p.expect(protocol.Close{Reason: protocol.CloseProtocolError})
		p.expectEOF()
	})
	t.Run("input before authentication", func(t *testing.T) {
		h := newHost(t)
		p := connect(t, h.srv)
		p.hello()
		p.send(protocol.ReleaseAll{Seq: 1})
		p.expect(protocol.Close{Reason: protocol.CloseProtocolError})
		p.expectEOF()
	})
	t.Run("close", func(t *testing.T) {
		h := newHost(t)
		p := connect(t, h.srv)
		p.hello()
		p.send(protocol.Close{Reason: protocol.CloseEndedByClient})
		p.expectEOF()
	})
	t.Run("version mismatch", func(t *testing.T) {
		h := newHost(t)
		p := connect(t, h.srv)
		old := clientHello
		old.Version = protocol.Version + 1
		p.send(old)
		if _, ok := p.read().(protocol.Hello); !ok {
			t.Fatal("expected host Hello")
		}
		p.expect(protocol.Close{Reason: protocol.CloseVersionIncompatible})
		p.expectEOF()
	})
	// SPEC-001 AC-3 and Cenário 2: a phone of version 3 is told the version of the host and refused.
	t.Run("client of version 3", func(t *testing.T) {
		h := newHost(t)
		p := connect(t, h.srv)
		previous := clientHello
		previous.Version = 3
		p.send(previous)
		if msg, ok := p.read().(protocol.Hello); !ok || msg.Version != 4 {
			t.Fatalf("expected the Hello of version 4, got %#v", msg)
		}
		p.expect(protocol.Close{Reason: protocol.CloseVersionIncompatible})
		p.expectEOF()
	})
	t.Run("no codec in common", func(t *testing.T) {
		h := newHost(t)
		p := connect(t, h.srv)
		newer := clientHello
		newer.Codecs = []protocol.Codec{protocol.CodecH264, 9}
		p.send(newer)
		if _, ok := p.read().(protocol.Hello); !ok {
			t.Fatal("expected host Hello")
		}
		p.expect(protocol.Close{Reason: protocol.CloseNoCommonCodec})
		p.expectEOF()
	})
	t.Run("unknown codec next to a common one", func(t *testing.T) {
		h := newHost(t)
		p := connect(t, h.srv)
		newer := clientHello
		newer.Codecs = []protocol.Codec{9, protocol.CodecJPEG}
		p.send(newer)
		if _, ok := p.read().(protocol.Hello); !ok {
			t.Fatal("expected host Hello")
		}
		p.send(h.pin)
		if _, ok := p.read().(protocol.SessionAccepted); !ok {
			t.Fatal("expected SessionAccepted")
		}
	})
	t.Run("handshake deadline", func(t *testing.T) {
		h := newHost(t)
		if got := h.srv.cfg.HandshakeTimeout; got != 10*time.Second {
			t.Fatalf("default deadline = %s, want 10 s", got)
		}
		h.srv.cfg.HandshakeTimeout = 50 * time.Millisecond
		p := connect(t, h.srv)
		p.hello()
		// The deadline counts from the accept: a client that keeps talking does not extend it.
		start := time.Now()
		for protocol.WriteMessage(p.conn, protocol.Ping{}) == nil {
			if _, err := protocol.ReadMessage(p.conn); err != nil {
				break
			}
			if time.Since(start) > time.Second {
				t.Fatal("pings extended the deadline")
			}
		}
		p.expectEOF()
	})
}

type countingEncoder struct {
	fakes.FakeEncoder
	calls atomic.Int32
}

func (e *countingEncoder) Encode(video.RawFrame, bool) ([]byte, bool, error) {
	e.calls.Add(1)
	return []byte{1}, true, nil
}

func newVideoHost(t *testing.T, desktopW, desktopH, frameW, frameH int) (host, *countingEncoder) {
	t.Helper()
	h := newHost(t)
	enc := &countingEncoder{FakeEncoder: fakes.FakeEncoder{CodecID: protocol.CodecJPEG}}
	h.srv.cfg.Capturer = &fakes.FakeCapturer{
		Frame: video.RawFrame{Width: frameW, Height: frameH, Stride: frameW * 4, Pixels: make([]byte, frameW*frameH*4)},
	}
	h.srv.cfg.Encoder = enc
	h.srv.cfg.Displays = fakes.NewFakeDisplays(singleLayout(desktopW, desktopH))
	return h, enc
}

// streamConfig reads the MonitorList that precedes the StreamConfig (SPEC-001) and
// returns the StreamConfig.
func (p *peer) streamConfig() protocol.StreamConfig {
	p.t.Helper()
	msg := p.read()
	if _, ok := msg.(protocol.MonitorList); ok {
		msg = p.read()
	}
	config, ok := msg.(protocol.StreamConfig)
	if !ok {
		p.t.Fatalf("expected StreamConfig, got %#v", msg)
	}
	return config
}

// SPEC-004 AC-3 and AC-10, SPEC-001 Cenário 4.
func TestAbsoluteMoveUsesFrameCoordinates(t *testing.T) {
	h, _ := newVideoHost(t, 2560, 1440, 2560, 1440)
	p := connect(t, h.srv)
	p.authenticate(h.pin)
	config := p.streamConfig()
	if config.FrameW != 1920 || config.FrameH != 1080 || config.DesktopW != 2560 || config.DesktopH != 1440 {
		t.Fatalf("config = %+v", config)
	}

	p.send(protocol.MouseMoveAbsolute{Seq: 1, ConfigID: config.ConfigID + 1, X: 1, Y: 1})
	p.expect(protocol.InputRejected{Seq: 1, Reason: protocol.InputRejectStaleConfig})
	p.expect(protocol.InputAck{LastSeq: 1})
	p.send(protocol.MouseMoveAbsolute{Seq: 2, ConfigID: config.ConfigID, X: 1920, Y: 500})
	p.expect(protocol.InputRejected{Seq: 2, Reason: protocol.InputRejectOutOfRange})
	p.expect(protocol.InputAck{LastSeq: 2})
	if events := h.inj.Snapshot(); len(events) != 0 {
		t.Fatalf("rejected moves were injected: %+v", events)
	}

	p.send(protocol.MouseMoveAbsolute{Seq: 3, ConfigID: config.ConfigID, X: 960, Y: 540})
	p.expect(protocol.InputAck{LastSeq: 3})
	want := fakes.RecordedInputEvent{Kind: "move_abs", X: 1280, Y: 720}
	if events := h.inj.Snapshot(); len(events) != 1 || events[0] != want {
		t.Fatalf("events = %+v, want %+v", events, want)
	}
}

// SPEC-003: a resolution change announces a new MonitorList and StreamConfig.
func TestGeometryChangeSendsNewStreamConfig(t *testing.T) {
	h, _ := newVideoHost(t, 1920, 1080, 1280, 720)
	displays := h.srv.cfg.Displays.(*fakes.FakeDisplays)
	p := connect(t, h.srv)
	p.authenticate(h.pin)
	first := p.streamConfig()

	displays.SetLayout(singleLayout(1280, 720))
	clk := h.srv.cfg.Clock.(*fakes.FakeClock)
	settle(clk)
	clk.Advance(layoutInterval)
	second := p.streamConfig()
	if second.ConfigID == first.ConfigID || second.FrameW != 1280 || second.DesktopH != 720 {
		t.Fatalf("second config = %+v (first %+v)", second, first)
	}
}

// singleLayout is one primary monitor of w x h at the origin.
func singleLayout(w, h int) video.Layout {
	bounds := video.Rect{W: w, H: h}
	return video.Layout{
		Virtual:  bounds,
		Monitors: []video.Monitor{{Index: 1, Bounds: bounds, ScalePercent: 100, Primary: true}},
	}
}

// SPEC-002 AC-6 and AC-7, SPEC-001 AC-3: a success zeroes the failure counter of the IP, and neither an
// incompatible version, session_busy nor an invalid token counts as a failure. Every pipe
// connection has the same origin address.
func TestOnlyWrongPINsCountTowardsLockout(t *testing.T) {
	h := newHost(t)
	wrong := protocol.PairRequest{PIN: [protocol.PINLength]byte{'0', '0', '0', '0', '0', '0'}}
	badToken := protocol.ResumeRequest{}

	refused := func(request protocol.Message, reason protocol.AuthRejectReason) {
		t.Helper()
		p := connect(t, h.srv)
		p.hello()
		p.send(request)
		p.expect(protocol.AuthRejected{Reason: reason})
		p.waitDone()
	}
	// oneShort leaves the IP one counted failure away from the lockout.
	oneShort := func() {
		t.Helper()
		for range pairing.LockoutThreshold - 1 {
			refused(wrong, protocol.AuthRejectPINInvalid)
		}
	}
	// pair fails the test when the IP is locked out.
	pair := func() *peer {
		t.Helper()
		p := connect(t, h.srv)
		p.authenticate(h.pin)
		return p
	}
	end := func(p *peer) {
		t.Helper()
		p.send(protocol.Close{Reason: protocol.CloseEndedByClient})
		p.waitDone()
		waitForState(t, h.sessions, session.Waiting)
	}

	oneShort()
	incompatible := connect(t, h.srv)
	newer := clientHello
	newer.Version = protocol.Version + 1
	incompatible.send(newer)
	incompatible.read() // host Hello
	incompatible.expect(protocol.Close{Reason: protocol.CloseVersionIncompatible})
	incompatible.waitDone()
	refused(badToken, protocol.AuthRejectTokenInvalid)
	active := pair()

	// Enough refusals to lock the IP, had any of them counted.
	for range pairing.LockoutThreshold {
		refused(wrong, protocol.AuthRejectSessionBusy)
		refused(badToken, protocol.AuthRejectTokenInvalid)
	}
	_ = active.conn.Close()
	active.waitDone()
	waitForState(t, h.sessions, session.AwaitingReconnect)
	refused(wrong, protocol.AuthRejectSessionBusy)
	h.sessions.Revoke()
	end(pair())

	// Each success starts the count again.
	oneShort()
	end(pair())
	oneShort()
	end(pair())
}

// SPEC-006 AC-3: R while the host awaits reconnection invalidates the token at once, and
// a later ResumeRequest is refused. The clock never moves, so the window never ends.
func TestRevokeWhileAwaitingReconnect(t *testing.T) {
	h := newHost(t)
	p := connect(t, h.srv)
	accepted := p.authenticate(h.pin)
	p.hold()
	_ = p.conn.Close()
	p.waitDone()
	waitForState(t, h.sessions, session.AwaitingReconnect)
	if !h.hasToken() {
		t.Fatal("the token must survive the drop")
	}

	if !h.sessions.Revoke() {
		t.Fatal("Revoke had no effect")
	}
	if h.hasToken() {
		t.Fatal("token is still valid after Revoke returned")
	}
	if got := h.sessions.State(); got != session.Waiting {
		t.Fatalf("state = %s, want Waiting", got)
	}
	resumeRejected(t, h, accepted.Token)
}

// lockedBuffer collects output that other goroutines write.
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

// captureLog redirects the standard logger, the only one the host uses, until the test ends.
func captureLog(t *testing.T) *lockedBuffer {
	t.Helper()
	captured, previous := &lockedBuffer{}, log.Writer()
	log.SetOutput(captured)
	t.Cleanup(func() { log.SetOutput(previous) })
	return captured
}

// noticeRecorder keeps the end-of-session notices meant for the terminal.
type noticeRecorder struct {
	nopObserver
	mu      sync.Mutex
	notices []session.Notice
}

func (r *noticeRecorder) OnNotice(n session.Notice) {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.notices = append(r.notices, n)
}

func (r *noticeRecorder) recorded() []session.Notice {
	r.mu.Lock()
	defer r.mu.Unlock()
	return slices.Clone(r.notices)
}

// waitNoServerGoroutines fails when host code of this package is still running after 1 s.
func waitNoServerGoroutines(t *testing.T) {
	t.Helper()
	host := regexp.MustCompile(`internal/server\.(\(\*Server\)\.|\(\*outbound\)\.|readLoop|heartbeat)`)
	buf := make([]byte, 1<<20)
	deadline := time.Now().Add(time.Second)
	for {
		var left []string
		for _, stack := range strings.Split(string(buf[:runtime.Stack(buf, true)]), "\n\n") {
			if host.MatchString(stack) {
				left = append(left, stack)
			}
		}
		if len(left) == 0 {
			return
		}
		if time.Now().After(deadline) {
			t.Fatalf("goroutines left behind:\n%s", strings.Join(left, "\n\n"))
		}
		time.Sleep(time.Millisecond)
	}
}

// SPEC-006 AC-8 and Cenário 5: two Close messages that cross end both sides within 1 s,
// with no error beyond the farewells and no goroutine left behind.
func TestCrossedCloses(t *testing.T) {
	farewell := protocol.Close{Reason: protocol.CloseEndedByClient}
	byHost := protocol.Message(protocol.Close{Reason: protocol.CloseEndedByHost})
	// cross runs one session, with video, that both sides end as trigger says. It returns
	// what the client received and what the terminal was told.
	cross := func(t *testing.T, trigger func(*peer, *session.Manager)) ([]protocol.Message, []session.Notice) {
		t.Helper()
		waitNoServerGoroutines(t) // leftovers of earlier tests must not count
		logged := captureLog(t)
		h, _ := newVideoHost(t, 64, 64, 64, 64)
		terminal := &noticeRecorder{}
		sessions, err := session.New(h.srv.cfg.Clock, h.srv.cfg.Pairing, 30*time.Second, terminal)
		if err != nil {
			t.Fatalf("session.New: %v", err)
		}
		h.srv.cfg.Session, h.sessions = sessions, sessions
		p := connect(t, h.srv)
		accepted := p.authenticate(h.pin)
		p.streamConfig()
		p.hold()

		start := time.Now()
		trigger(p, sessions)
		var received []protocol.Message
		for {
			_ = p.conn.SetReadDeadline(time.Now().Add(2 * time.Second))
			msg, err := protocol.ReadMessage(p.conn)
			if errors.Is(err, io.EOF) {
				break
			}
			if err != nil {
				t.Fatalf("client read: %v", err)
			}
			received = append(received, msg)
		}
		p.waitDone()
		waitNoServerGoroutines(t)
		if elapsed := time.Since(start); elapsed >= time.Second {
			t.Fatalf("both sides took %s to end", elapsed)
		}
		if !released(h.inj) {
			t.Fatalf("keys not released: %+v", h.inj.Snapshot())
		}
		h.assertEnded(t)
		resumeRejected(t, h, accepted.Token)
		if got := logged.String(); got != "" {
			t.Fatalf("host logged %q", got)
		}
		return received, terminal.recorded()
	}

	t.Run("client Close crosses the host farewell", func(t *testing.T) {
		received, notices := cross(t, func(p *peer, sessions *session.Manager) {
			sessions.Revoke()
			p.send(farewell) // sent before reading the host's, so the two cross
		})
		if !slices.Equal(received, []protocol.Message{byHost}) {
			t.Fatalf("client received %#v, want only Close(ended_by_host)", received)
		}
		if !slices.Equal(notices, []session.Notice{session.NoticeEndedByHost}) {
			t.Fatalf("notices = %v, want ended by host", notices)
		}
	})
	t.Run("R after the host processed the client Close", func(t *testing.T) {
		received, notices := cross(t, func(p *peer, sessions *session.Manager) {
			p.send(farewell)
			waitForState(t, sessions, session.Waiting)
			if sessions.Revoke() {
				t.Fatal("R acted on a session that had ended")
			}
		})
		if len(received) != 0 {
			t.Fatalf("client received %#v, want nothing", received)
		}
		if !slices.Equal(notices, []session.Notice{session.NoticeEndedByClient}) {
			t.Fatalf("notices = %v, want ended by client", notices)
		}
	})
	t.Run("R right after the client Close", func(t *testing.T) {
		// Which of the two the host sees first is up to the scheduler, hence the rounds.
		for range 20 {
			received, notices := cross(t, func(p *peer, sessions *session.Manager) {
				p.send(farewell)
				sessions.Revoke()
			})
			if len(received) > 1 || len(received) == 1 && received[0] != byHost {
				t.Fatalf("client received %#v, want nothing or Close(ended_by_host)", received)
			}
			if len(notices) != 1 || notices[0] == session.NoticeNone {
				t.Fatalf("notices = %v, want one of the two ways of ending", notices)
			}
		}
	})
}
