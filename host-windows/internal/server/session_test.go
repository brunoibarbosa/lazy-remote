package server

import (
	"context"
	"errors"
	"io"
	"net"
	"slices"
	"sync"
	"sync/atomic"
	"testing"
	"time"

	"lazy-remote/host-windows/internal/fakes"
	"lazy-remote/host-windows/internal/input"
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

// SPEC-006 AC-2.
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

// SPEC-006 Cenário 6 and AC-7: neither revocation nor shutdown may depend on the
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

// SPEC-001 AC-13: any Close from the client invalidates the token.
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

// SPEC-001 AC-11 and AC-12.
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

// The replaced connection ending at the same time must not drop the new one, and
// revocation must still reach it.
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

// SPEC-001 AC-2 and Cenário 3.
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

// SPEC-001 AC-3, AC-4.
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
	t.Run("handshake deadline", func(t *testing.T) {
		h := newHost(t)
		h.srv.cfg.HandshakeTimeout = 50 * time.Millisecond
		p := connect(t, h.srv)
		p.hello()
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
	time.Sleep(20 * time.Millisecond) // let the capture loop register its timer
	clk.Advance(time.Second / 30)
	second := p.streamConfig()
	if second.ConfigID == first.ConfigID || second.FrameW != 1280 || second.DesktopH != 720 {
		t.Fatalf("second config = %+v (first %+v)", second, first)
	}
}

// SPEC-001 AC-6: with a frame still pending nothing else is encoded.
func TestPendingVideoSkipsEncoding(t *testing.T) {
	h, enc := newVideoHost(t, 64, 64, 64, 64)
	p := connect(t, h.srv)
	p.authenticate(h.pin)
	p.streamConfig()

	clk := h.srv.cfg.Clock.(*fakes.FakeClock)
	for range 8 { // the client never reads
		time.Sleep(10 * time.Millisecond)
		clk.Advance(time.Second / 30)
	}
	if got := enc.calls.Load(); got < 1 || got > 2 {
		t.Fatalf("encoded %d frames, want one in flight and at most one pending", got)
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
