package server

import (
	"context"
	"net"
	"testing"
	"time"

	"lazy-remote/host-windows/internal/fakes"
	"lazy-remote/host-windows/internal/pairing"
	"lazy-remote/host-windows/internal/protocol"
	"lazy-remote/host-windows/internal/session"
)

type nopObserver struct{}

func (nopObserver) OnStateChange(session.Snapshot) {}
func (nopObserver) OnNotice(session.Notice)        {}

type repeatingReader struct{ b byte }

func (r *repeatingReader) Read(p []byte) (int, error) {
	for i := range p {
		p[i] = r.b
	}
	return len(p), nil
}

func newTestServer(t *testing.T) (*Server, *pairing.Manager, *fakes.FakeInjector, *session.Manager) {
	t.Helper()
	c := fakes.NewFakeClock(time.Date(2026, 12, 9, 12, 0, 0, 0, time.UTC))
	pm, err := pairing.New(c, &repeatingReader{b: 0x21})
	if err != nil {
		t.Fatalf("pairing.New: %v", err)
	}
	sm, err := session.New(c, pm, 30*time.Second, nopObserver{})
	if err != nil {
		t.Fatalf("session.New: %v", err)
	}
	inj := &fakes.FakeInjector{}
	srv, err := New(Config{
		Listener: &fakesListener{},
		Pairing:  pm,
		Session:  sm,
		Injector: inj,
		Clock:    c,
	})
	if err != nil {
		t.Fatalf("server.New: %v", err)
	}
	return srv, pm, inj, sm
}

// fakesListener satisfies Config validation; tests drive handleConn directly.
type fakesListener struct{}

func (*fakesListener) Accept() (net.Conn, error) { return nil, net.ErrClosed }
func (*fakesListener) Close() error              { return nil }
func (*fakesListener) Addr() net.Addr            { return pipeAddr{} }

type pipeAddr struct{}

func (pipeAddr) Network() string { return "pipe" }
func (pipeAddr) String() string  { return "pipe" }

func readMsg(t *testing.T, conn net.Conn) protocol.Message {
	t.Helper()
	_ = conn.SetReadDeadline(time.Now().Add(2 * time.Second))
	msg, err := protocol.ReadMessage(conn)
	if err != nil {
		t.Fatalf("read message: %v", err)
	}
	return msg
}

func writeMsg(t *testing.T, conn net.Conn, msg protocol.Message) {
	t.Helper()
	_ = conn.SetWriteDeadline(time.Now().Add(2 * time.Second))
	if err := protocol.WriteMessage(conn, msg); err != nil {
		t.Fatalf("write message: %v", err)
	}
}

func currentPIN(t *testing.T, p *pairing.Manager) [protocol.PINLength]byte {
	t.Helper()
	info, ok := p.PIN()
	if !ok {
		t.Fatal("PIN unavailable")
	}
	var pin [protocol.PINLength]byte
	copy(pin[:], info.Digits)
	return pin
}

// SPEC-002 AC-3 and SPEC-001 AC-10: PairRequest with the current PIN results in SessionAccepted, which tells the
// client the periods of the heartbeat and of the reconnection.
func TestHandleConnPairsAndInjects(t *testing.T) {
	srv, pm, inj, sm := newTestServer(t)
	serverConn, clientConn := net.Pipe()
	defer clientConn.Close()
	go srv.handleConn(context.Background(), serverConn)

	writeMsg(t, clientConn, protocol.Hello{Version: protocol.Version, Role: protocol.RoleClient, Codecs: []protocol.Codec{protocol.CodecJPEG}})
	if _, ok := readMsg(t, clientConn).(protocol.Hello); !ok {
		t.Fatal("expected host Hello")
	}
	writeMsg(t, clientConn, protocol.PairRequest{PIN: currentPIN(t, pm)})
	accepted, ok := readMsg(t, clientConn).(protocol.SessionAccepted)
	if !ok {
		t.Fatal("expected SessionAccepted")
	}
	if accepted.Token == ([protocol.TokenLength]byte{}) {
		t.Fatal("SessionAccepted must carry a token")
	}
	if accepted.HeartbeatMS != 1000 || accepted.TimeoutMS != 3000 || accepted.ReconnectWindowMS != 30000 {
		t.Fatalf("SessionAccepted announces other periods: %+v", accepted)
	}

	writeMsg(t, clientConn, protocol.MouseMoveRelative{Seq: 1, DX: 10, DY: 5})
	ack, ok := readMsg(t, clientConn).(protocol.InputAck)
	if !ok || ack.LastSeq != 1 {
		t.Fatalf("expected InputAck(1), got %#v", ack)
	}
	events := inj.Snapshot()
	if len(events) == 0 || events[0].Kind != "move_abs" {
		t.Fatalf("injector events = %+v, want a move_abs event", events)
	}

	writeMsg(t, clientConn, protocol.Close{Reason: protocol.CloseEndedByClient})
	waitForState(t, sm, session.Waiting)
}

func TestHandleConnRejectsWrongPIN(t *testing.T) {
	srv, _, _, _ := newTestServer(t)
	serverConn, clientConn := net.Pipe()
	defer clientConn.Close()
	go srv.handleConn(context.Background(), serverConn)

	writeMsg(t, clientConn, protocol.Hello{Version: protocol.Version, Role: protocol.RoleClient, Codecs: []protocol.Codec{protocol.CodecJPEG}})
	readMsg(t, clientConn) // host Hello
	writeMsg(t, clientConn, protocol.PairRequest{PIN: [protocol.PINLength]byte{'0', '0', '0', '0', '0', '0'}})
	rejected, ok := readMsg(t, clientConn).(protocol.AuthRejected)
	if !ok || rejected.Reason != protocol.AuthRejectPINInvalid {
		t.Fatalf("expected AuthRejected(pin_invalid), got %#v", rejected)
	}
}

func waitForState(t *testing.T, m *session.Manager, want session.State) {
	t.Helper()
	deadline := time.Now().Add(2 * time.Second)
	for time.Now().Before(deadline) {
		if m.State() == want {
			return
		}
		time.Sleep(5 * time.Millisecond)
	}
	t.Fatalf("state = %s, want %s", m.State(), want)
}
