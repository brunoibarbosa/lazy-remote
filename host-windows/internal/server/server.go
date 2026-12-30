// Package server implements the host side of the Lazy Remote session protocol:
// TLS handshake, version/codec negotiation, authentication by PIN, token or the key of an authorized phone, the
// authenticated session loop, heartbeat, input injection through the Injector
// port, and termination (docs/specs/SPEC-001, SPEC-002 and SPEC-006).
package server

import (
	"context"
	"crypto/tls"
	"errors"
	"net"
	"net/netip"
	"strings"
	"sync"
	"sync/atomic"
	"time"
	"unicode/utf8"

	"lazy-remote/host-windows/internal/clock"
	"lazy-remote/host-windows/internal/input"
	"lazy-remote/host-windows/internal/pairing"
	"lazy-remote/host-windows/internal/protocol"
	"lazy-remote/host-windows/internal/session"
	"lazy-remote/host-windows/internal/video"
)

// Config wires the server to its ports and policies.
type Config struct {
	// Listener accepts raw TCP connections.
	Listener net.Listener

	// TLSConfig, when set, wraps every accepted connection with TLS 1.3.
	TLSConfig *tls.Config

	// Pairing owns the PIN, lockout counters and session token.
	Pairing *pairing.Manager

	// Session serializes pairing, activation, drops and termination.
	Session *session.Manager

	// Injector receives validated input events. Tests use the fake injector.
	Injector input.Injector

	// ProtectedScreen reports whether Windows shows a protected screen (lock screen, administrator prompt), which refuses
	// input. It only reads. When nil, there is never one.
	ProtectedScreen func() bool

	// Clock is the monotonic clock used for timestamps.
	Clock clock.Clock

	// ComputerName is what Windows calls the computer, told to the phone in every SessionAccepted
	// (docs/specs/SPEC-012-known-computers.md, "Nome do computador"). New cuts it to what fits there. It may be empty.
	ComputerName string

	// Codecs lists the video codecs the host can use right now.
	Codecs []protocol.Codec

	// Displays enumerates the monitors and the virtual desktop. When nil, a single
	// monitor of DesktopSize at the origin is assumed.
	Displays video.DisplaySource

	// DesktopSize is the size of that single monitor when Displays is nil;
	// defaults to 1920x1080.
	DesktopSize func() (int, int, error)

	// Capturer and Encoder enable the video pipeline when both are set.
	Capturer video.Capturer
	Encoder  video.Encoder

	// OnViewing, when set, is told what the phone of the session with that number sees: as the video of each connection
	// starts, and at every change (docs/specs/SPEC-014-windows-window.md, "Sessão ativa"). The calls come one at a time
	// and never repeat what was last told of the same connection, and after the first call of a new connection the older
	// ones are silent. It is called from the capture loop, so it must return at once.
	OnViewing func(session uint64, now video.Viewing)

	// TargetFPS is the video cadence; defaults to 30.
	TargetFPS int

	// AllowAddr filters connection origins before TLS. Defaults to LAN ranges.
	AllowAddr func(netip.Addr) bool

	// HandshakeTimeout bounds TCP accept to SessionAccepted or AuthRejected.
	HandshakeTimeout time.Duration

	// HeartbeatInterval is how often the host sends Ping when idle.
	HeartbeatInterval time.Duration

	// SessionTimeout is the receive-silence interval that marks the link dropped.
	SessionTimeout time.Duration

	// ReconnectWindow is announced to clients in SessionAccepted.
	ReconnectWindow time.Duration
}

// drainTimeout bounds how long Serve waits for connections after shutdown, so
// the process ends within the 1 s of SPEC-006 AC-5.
const drainTimeout = 900 * time.Millisecond

// releaseWait bounds how long a connection waits for the one it replaced to
// release its keys and buttons.
const releaseWait = 500 * time.Millisecond

// Server accepts connections and drives authenticated sessions.
type Server struct {
	cfg Config

	// configID numbers every StreamConfig, so ids from an earlier connection are stale.
	configID atomic.Uint32

	handlers sync.WaitGroup

	held heldInput

	viewing viewingTold

	mu sync.Mutex
	// released closes when the newest connection has released its input.
	released <-chan struct{}
}

// New validates the configuration and fills defaults.
func New(cfg Config) (*Server, error) {
	if cfg.Listener == nil {
		return nil, errors.New("server: listener is required")
	}
	if cfg.Pairing == nil || cfg.Session == nil {
		return nil, errors.New("server: pairing and session are required")
	}
	if cfg.Injector == nil {
		return nil, errors.New("server: injector is required")
	}
	if cfg.Clock == nil {
		return nil, errors.New("server: clock is required")
	}
	if len(cfg.Codecs) == 0 {
		cfg.Codecs = []protocol.Codec{protocol.CodecJPEG}
	}
	if cfg.AllowAddr == nil {
		cfg.AllowAddr = protocol.IsAllowedLANAddr
	}
	if cfg.DesktopSize == nil {
		cfg.DesktopSize = func() (int, int, error) { return 1920, 1080, nil }
	}
	if cfg.Displays == nil {
		cfg.Displays = singleMonitor{size: cfg.DesktopSize}
	}
	if cfg.HandshakeTimeout <= 0 {
		cfg.HandshakeTimeout = protocol.DefaultHandshakeTimeout
	}
	if cfg.HeartbeatInterval <= 0 {
		cfg.HeartbeatInterval = protocol.DefaultHeartbeatInterval
	}
	if cfg.SessionTimeout <= 0 {
		cfg.SessionTimeout = protocol.DefaultSessionTimeout
	}
	if cfg.ReconnectWindow <= 0 {
		cfg.ReconnectWindow = protocol.DefaultReconnectWindow
	}
	if (cfg.Capturer == nil) != (cfg.Encoder == nil) {
		return nil, errors.New("server: capturer and encoder must be set together")
	}
	if cfg.TargetFPS <= 0 {
		cfg.TargetFPS = 30
	}
	cfg.ComputerName = cutName(cfg.ComputerName)
	s := &Server{cfg: cfg}
	s.held.cfg = &s.cfg
	return s, nil
}

// Serve accepts connections until the listener is closed or ctx is cancelled.
// Cancelling ctx shuts the session manager down, closes the listener at once and
// waits, with a deadline, for the connections to finish.
func (s *Server) Serve(ctx context.Context) error {
	stop := make(chan struct{})
	stopped := make(chan struct{})
	go func() {
		defer close(stopped)
		select {
		case <-ctx.Done():
			s.cfg.Session.Shutdown()
			_ = s.cfg.Listener.Close()
		case <-stop:
		}
	}()
	defer func() {
		close(stop)
		<-stopped
		s.drain()
	}()

	var backoff time.Duration
	for {
		conn, err := s.cfg.Listener.Accept()
		if err != nil {
			if ctx.Err() != nil || errors.Is(err, net.ErrClosed) {
				return nil
			}
			if backoff == 0 {
				backoff = 5 * time.Millisecond
			} else if backoff < time.Second {
				backoff *= 2
			}
			time.Sleep(backoff)
			continue
		}
		backoff = 0
		s.handlers.Add(1)
		go func() {
			defer s.handlers.Done()
			s.handleConn(ctx, conn)
		}()
	}
}

func (s *Server) drain() {
	done := make(chan struct{})
	go func() {
		s.handlers.Wait()
		close(done)
	}()
	timer := time.NewTimer(drainTimeout)
	defer timer.Stop()
	select {
	case <-done:
	case <-timer.C:
	}
}

func (s *Server) handleConn(ctx context.Context, raw net.Conn) {
	defer raw.Close()
	ip := remoteIP(raw)
	if !s.cfg.AllowAddr(ip) {
		return
	}
	// Unauthenticated connections are cut as soon as the host shuts down.
	abort := context.AfterFunc(ctx, func() { _ = raw.Close() })
	defer abort()
	_ = raw.SetDeadline(time.Now().Add(s.cfg.HandshakeTimeout))

	conn := raw
	var client session.Client
	if s.cfg.TLSConfig != nil {
		tlsConn := tls.Server(raw, s.cfg.TLSConfig)
		if err := tlsConn.HandshakeContext(ctx); err != nil {
			return
		}
		conn = tlsConn
		client = presentedClient(tlsConn.ConnectionState())
	}
	out := newOutbound(raw, conn, s.cfg.SessionTimeout)
	defer out.close(nil)

	auth, control, ok := s.handshake(conn, out, ip, client)
	if !ok {
		return
	}
	abort()
	out.send(protocol.SessionAccepted{
		Token:             auth.Token,
		HeartbeatMS:       uint16(s.cfg.HeartbeatInterval / time.Millisecond),
		TimeoutMS:         uint16(s.cfg.SessionTimeout / time.Millisecond),
		ReconnectWindowMS: uint32(s.cfg.ReconnectWindow / time.Millisecond),
		Authorized:        auth.Authorized,
		ComputerName:      s.cfg.ComputerName,
	})
	s.runSession(conn, out, viewer{conn: auth.Conn, session: auth.Session}, control)
}

// handshake runs the pre-authentication exchange of SPEC-001: Hello first, then
// PairRequest, AuthorizedRequest or ResumeRequest, with Ping, Pong and Close allowed
// in between. client holds the key the phone presented in TLS.
func (s *Server) handshake(conn net.Conn, out *outbound, ip netip.Addr,
	client session.Client) (session.AuthResult, <-chan protocol.CloseReason, bool) {
	none := session.AuthResult{}
	fail := func(reason protocol.CloseReason) (session.AuthResult, <-chan protocol.CloseReason, bool) {
		out.close(protocol.Close{Reason: reason})
		return none, nil, false
	}
	abandon := func(err error) (session.AuthResult, <-chan protocol.CloseReason, bool) {
		if isProtocolError(err) {
			return fail(protocol.CloseProtocolError)
		}
		return none, nil, false
	}

	first, err := protocol.ReadMessage(conn)
	if err != nil {
		return abandon(err)
	}
	if _, ok := first.(protocol.Close); ok {
		return none, nil, false
	}
	hello, ok := first.(protocol.Hello)
	if !ok || hello.Role != protocol.RoleClient {
		return fail(protocol.CloseProtocolError)
	}
	out.send(protocol.Hello{Version: protocol.Version, Role: protocol.RoleHost, Codecs: s.cfg.Codecs})
	if hello.Version != protocol.Version {
		return fail(protocol.CloseVersionIncompatible)
	}
	if !hasCommonCodec(hello.Codecs, s.cfg.Codecs) {
		return fail(protocol.CloseNoCommonCodec)
	}

	for {
		msg, err := protocol.ReadMessage(conn)
		if err != nil {
			return abandon(err)
		}
		var (
			auth    session.AuthResult
			control <-chan protocol.CloseReason
		)
		switch m := msg.(type) {
		case protocol.Ping:
			out.send(protocol.Pong{EchoUS: m.SentUS, ResponderUS: s.cfg.Clock.MonotonicMicros()})
			continue
		case protocol.Pong:
			continue
		case protocol.Close:
			return none, nil, false
		case protocol.PairRequest:
			client.Name = m.PhoneName
			auth, control = s.cfg.Session.Pair(m.PIN, ip, client)
		case protocol.AuthorizedRequest:
			auth, control = s.cfg.Session.StartAuthorized(ip, client)
		case protocol.ResumeRequest:
			auth, control = s.cfg.Session.Resume(m.Token, ip)
		default:
			return fail(protocol.CloseProtocolError)
		}
		if !auth.Accepted {
			out.send(protocol.AuthRejected{Reason: auth.Reason, RetryAfterMS: auth.RetryAfterMS})
			return none, nil, false
		}
		return auth, control, true
	}
}

// cutName cuts the name of the computer to what SessionAccepted carries, without splitting a character: with a longer
// one, or one that is not UTF-8, the message could not be encoded, and the phone would never get it.
func cutName(name string) string {
	name = strings.ToValidUTF8(name, "")
	cut := min(len(name), protocol.MaxComputerNameBytes)
	for cut < len(name) && !utf8.RuneStart(name[cut]) {
		cut--
	}
	return name[:cut]
}

// isProtocolError tells a malformed frame apart from a lost link.
func isProtocolError(err error) bool {
	var protocolErr *protocol.Error
	return errors.As(err, &protocolErr)
}

type readResult struct {
	msg protocol.Message
	err error
}

// claimInput waits for the previous connection to release its input and returns
// the function this connection calls once it released its own.
func (s *Server) claimInput() func() {
	released := make(chan struct{})
	s.mu.Lock()
	previous := s.released
	s.released = released
	s.mu.Unlock()
	if previous != nil {
		timer := time.NewTimer(releaseWait)
		defer timer.Stop()
		select {
		case <-previous:
		case <-timer.C:
		}
	}
	return sync.OnceFunc(func() { close(released) })
}

func (s *Server) runSession(conn net.Conn, out *outbound, who viewer, control <-chan protocol.CloseReason) {
	id := who.conn
	release := s.claimInput()
	defer release()

	stream := &streamState{}
	var cursor func() (video.CursorState, error)
	if s.cfg.Capturer != nil {
		cursor = s.cfg.Capturer.Cursor
	}
	layout, err := s.readLayout()
	if err != nil && s.cfg.Capturer != nil {
		// The video loop retries the reading; until it announces a geometry, input is
		// clamped to a default desktop rather than ending the session.
		layout, err = video.Layout{Virtual: video.Rect{W: 1920, H: 1080}}, nil
	}
	var st *inputState
	if err == nil {
		st, err = newInputState(s.cfg.Injector, &s.held, id, stream, layout.Virtual, cursor)
	}
	if err != nil {
		s.cfg.Session.EndProtocolError(id)
		out.close(protocol.Close{Reason: protocol.CloseProtocolError})
		return
	}
	if cursor != nil {
		// Relative moves start from where the pointer already is.
		st.pointer()
	}

	msgs := make(chan readResult)
	done := make(chan struct{})
	vc := &videoController{}
	var workers sync.WaitGroup
	start := func(f func()) {
		workers.Add(1)
		go func() {
			defer workers.Done()
			f()
		}()
	}
	start(func() { readLoop(conn, s.cfg.SessionTimeout, msgs, done) })
	start(func() { heartbeat(s.cfg.Clock, s.cfg.HeartbeatInterval, out, done) })
	if s.cfg.Capturer != nil {
		start(func() { s.runVideo(who, out, vc, stream, done) })
	}

	letGo := func() {
		st.releaseAll()
		release()
	}
	hangUp := func(last protocol.Message) {
		close(done)
		out.close(last)
	}
	// finish releases input and invalidates the session before touching the
	// socket, which may be stuck (SPEC-006).
	finish := func(last protocol.Message, end func(uint64)) {
		letGo()
		end(id)
		hangUp(last)
		workers.Wait()
	}
	// signalled ends a connection whose token is no longer valid. The phone hears it first: after a removal, the
	// session manager only answers when the list is on the disk.
	signalled := func(reason protocol.CloseReason) {
		letGo()
		hangUp(protocol.Close{Reason: reason})
		// Shutdown and replacement leave nothing for this connection to end.
		if reason == protocol.CloseEndedByHost {
			s.cfg.Session.EndByHost(id)
		}
		workers.Wait()
	}

	for {
		var r readResult
		select {
		case reason := <-control:
			signalled(reason)
			return
		case r = <-msgs:
		}
		// A revocation wins over input that arrived at the same time.
		select {
		case reason := <-control:
			signalled(reason)
			return
		default:
		}

		if r.err != nil {
			if isProtocolError(r.err) {
				finish(protocol.Close{Reason: protocol.CloseProtocolError}, s.cfg.Session.EndProtocolError)
			} else {
				finish(nil, s.cfg.Session.Drop)
			}
			return
		}
		// Any Close from the client invalidates the token (SPEC-001).
		if c, ok := r.msg.(protocol.Close); ok {
			if c.Reason == protocol.CloseEndedByClient {
				finish(nil, s.cfg.Session.EndByClient)
			} else {
				finish(nil, s.cfg.Session.EndProtocolError)
			}
			return
		}
		if !s.handleMessage(st, vc, out, r.msg) {
			finish(protocol.Close{Reason: protocol.CloseProtocolError}, s.cfg.Session.EndProtocolError)
			return
		}
	}
}

// handleMessage processes one authenticated-session message. It returns false
// when the message is a protocol violation that must end the session.
func (s *Server) handleMessage(st *inputState, vc *videoController, out *outbound, msg protocol.Message) bool {
	switch m := msg.(type) {
	case protocol.Ping:
		out.send(protocol.Pong{EchoUS: m.SentUS, ResponderUS: s.cfg.Clock.MonotonicMicros()})
		return true
	case protocol.Pong:
		return true
	case protocol.VideoPause:
		vc.Pause()
		return true
	case protocol.VideoResume:
		vc.Resume()
		return true
	case protocol.KeyframeRequest:
		vc.RequestKeyframe()
		return true
	case protocol.MonitorSelect:
		// Not an input event: no seq, no InputAck (SPEC-001). The capture loop validates it.
		vc.Select(m.Source)
		return true
	case protocol.MouseMoveRelative, protocol.MouseMoveAbsolute, protocol.MouseButton,
		protocol.MouseWheel, protocol.Key, protocol.KeyPosition, protocol.Text, protocol.ReleaseAll:
		return st.handle(msg, out, s.cfg.Clock.MonotonicMicros) == nil
	default:
		return false
	}
}

func readLoop(conn net.Conn, timeout time.Duration, out chan<- readResult, done <-chan struct{}) {
	for {
		_ = conn.SetReadDeadline(time.Now().Add(timeout))
		msg, err := protocol.ReadMessage(conn)
		select {
		case out <- readResult{msg: msg, err: err}:
		case <-done:
			return
		}
		if err != nil {
			return
		}
	}
}

// heartbeat sends Ping only after interval without any write (SPEC-001).
func heartbeat(c clock.Clock, interval time.Duration, out *outbound, done <-chan struct{}) {
	timer := c.NewTimer(interval)
	defer timer.Stop()
	for {
		select {
		case <-timer.C():
			out.send(protocol.Ping{SentUS: c.MonotonicMicros()})
		case <-out.wrote:
			if !timer.Stop() {
				select {
				case <-timer.C():
				default:
				}
			}
		case <-done:
			return
		}
		timer.Reset(interval)
	}
}

func hasCommonCodec(client, host []protocol.Codec) bool {
	for _, c := range client {
		for _, h := range host {
			if c == h {
				return true
			}
		}
	}
	return false
}

func remoteIP(conn net.Conn) netip.Addr {
	if addr, ok := conn.RemoteAddr().(*net.TCPAddr); ok {
		return addr.AddrPort().Addr().Unmap()
	}
	return netip.MustParseAddr("127.0.0.1")
}

// singleMonitor is the layout used when no DisplaySource is configured: one
// monitor of the configured size at the origin.
type singleMonitor struct {
	size func() (int, int, error)
}

func (d singleMonitor) Layout() (video.Layout, error) {
	w, h := 1920, 1080
	if d.size != nil {
		var err error
		if w, h, err = d.size(); err != nil {
			return video.Layout{}, err
		}
	}
	bounds := video.Rect{W: w, H: h}
	return video.Layout{
		Virtual:  bounds,
		Monitors: []video.Monitor{{Index: 1, Bounds: bounds, ScalePercent: 100, Primary: true}},
	}, nil
}
