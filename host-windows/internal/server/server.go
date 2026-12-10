// Package server implements the host side of the Lazy Remote session protocol:
// TLS handshake, version/codec negotiation, PIN or token authentication, the
// authenticated session loop, heartbeat, input injection through the Injector
// port, and termination (docs/specs/SPEC-001, SPEC-002 and SPEC-006).
package server

import (
	"context"
	"crypto/tls"
	"errors"
	"fmt"
	"net"
	"net/netip"
	"sync"
	"time"
	"unicode/utf16"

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

	// Clock is the monotonic clock used for timestamps.
	Clock clock.Clock

	// Codecs lists the video codecs the host can use right now.
	Codecs []protocol.Codec

	// DesktopSize reports the captured desktop dimensions for coordinate mapping.
	DesktopSize func() (int, int, error)

	// Capturer and Encoder enable the video pipeline when both are set.
	Capturer video.Capturer
	Encoder  video.Encoder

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

// Server accepts connections and drives authenticated sessions.
type Server struct {
	cfg Config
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
	return &Server{cfg: cfg}, nil
}

// Serve accepts connections until the listener is closed or ctx is cancelled.
func (s *Server) Serve(ctx context.Context) error {
	stop := make(chan struct{})
	defer close(stop)
	go func() {
		select {
		case <-ctx.Done():
			_ = s.cfg.Listener.Close()
		case <-stop:
		}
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
		go s.handleConn(ctx, conn)
	}
}

func (s *Server) handleConn(ctx context.Context, raw net.Conn) {
	defer raw.Close()
	ip := remoteIP(raw)
	if !s.cfg.AllowAddr(ip) {
		return
	}
	_ = raw.SetDeadline(time.Now().Add(s.cfg.HandshakeTimeout))

	conn := raw
	if s.cfg.TLSConfig != nil {
		tlsConn := tls.Server(raw, s.cfg.TLSConfig)
		if err := tlsConn.HandshakeContext(ctx); err != nil {
			return
		}
		conn = tlsConn
	}
	w := &connWriter{conn: conn}

	hello, err := readHello(conn)
	if err != nil {
		return
	}
	if hello.Role != protocol.RoleClient {
		_ = w.Write(protocol.Close{Reason: protocol.CloseProtocolError})
		return
	}
	if err := w.Write(protocol.Hello{Version: protocol.Version, Role: protocol.RoleHost, Codecs: s.cfg.Codecs}); err != nil {
		return
	}
	if hello.Version != protocol.Version {
		_ = w.Write(protocol.Close{Reason: protocol.CloseVersionIncompatible})
		return
	}
	if !hasCommonCodec(hello.Codecs, s.cfg.Codecs) {
		_ = w.Write(protocol.Close{Reason: protocol.CloseNoCommonCodec})
		return
	}

	authMsg, err := protocol.ReadMessage(conn)
	if err != nil {
		return
	}
	var (
		auth    session.AuthResult
		control <-chan protocol.CloseReason
	)
	switch m := authMsg.(type) {
	case protocol.PairRequest:
		auth, control = s.cfg.Session.Pair(m.PIN, ip)
	case protocol.ResumeRequest:
		auth, control = s.cfg.Session.Resume(m.Token, ip)
	default:
		_ = w.Write(protocol.Close{Reason: protocol.CloseProtocolError})
		return
	}
	if !auth.Accepted {
		_ = w.Write(protocol.AuthRejected{Reason: auth.Reason, RetryAfterMS: auth.RetryAfterMS})
		return
	}
	accepted := protocol.SessionAccepted{
		Token:             auth.Token,
		HeartbeatMS:       uint16(s.cfg.HeartbeatInterval / time.Millisecond),
		TimeoutMS:         uint16(s.cfg.SessionTimeout / time.Millisecond),
		ReconnectWindowMS: uint32(s.cfg.ReconnectWindow / time.Millisecond),
	}
	if err := w.Write(accepted); err != nil {
		s.cfg.Session.Drop()
		return
	}
	_ = conn.SetDeadline(time.Time{})
	s.runSession(conn, w, control)
}

type readResult struct {
	msg protocol.Message
	err error
}

func (s *Server) runSession(conn net.Conn, w *connWriter, control <-chan protocol.CloseReason) {
	st, err := newInputState(s.cfg.Injector, s.cfg.DesktopSize)
	if err != nil {
		_ = w.Write(protocol.Close{Reason: protocol.CloseProtocolError})
		s.cfg.Session.EndProtocolError()
		return
	}

	msgs := make(chan readResult)
	done := make(chan struct{})
	defer close(done)
	go readLoop(conn, s.cfg.SessionTimeout, msgs, done)
	go heartbeat(s.cfg.Clock, s.cfg.HeartbeatInterval, w, done)

	vc := &videoController{}
	if s.cfg.Capturer != nil {
		go s.runVideo(w, vc, done)
	}

	finish := func(closeMsg *protocol.Close, end func()) {
		if closeMsg != nil {
			_ = w.Write(*closeMsg)
		}
		_ = conn.Close()
		st.releaseAll()
		if end != nil {
			end()
		}
	}

	for {
		select {
		case reason := <-control:
			switch reason {
			case protocol.CloseEndedByHost:
				finish(&protocol.Close{Reason: protocol.CloseEndedByHost}, s.cfg.Session.EndByHost)
			case protocol.CloseHostShutdown:
				finish(&protocol.Close{Reason: protocol.CloseHostShutdown}, s.cfg.Session.EndShutdown)
			case protocol.CloseReplaced:
				finish(&protocol.Close{Reason: protocol.CloseReplaced}, nil)
			default:
				finish(&protocol.Close{Reason: protocol.CloseProtocolError}, s.cfg.Session.EndProtocolError)
			}
			return

		case r := <-msgs:
			if r.err != nil {
				finish(nil, s.cfg.Session.Drop)
				return
			}
			if !s.handleMessage(st, vc, w, r.msg) {
				finish(&protocol.Close{Reason: protocol.CloseProtocolError}, s.cfg.Session.EndProtocolError)
				return
			}
			if c, ok := r.msg.(protocol.Close); ok {
				_ = conn.Close()
				st.releaseAll()
				switch c.Reason {
				case protocol.CloseEndedByClient:
					s.cfg.Session.EndByClient()
				default:
					s.cfg.Session.Drop()
				}
				return
			}
		}
	}
}

// handleMessage processes one authenticated-session message. It returns false
// when the message is a protocol violation that must end the session.
func (s *Server) handleMessage(st *inputState, vc *videoController, w *connWriter, msg protocol.Message) bool {
	switch m := msg.(type) {
	case protocol.Ping:
		return w.Write(protocol.Pong{EchoUS: m.SentUS, ResponderUS: s.cfg.Clock.MonotonicMicros()}) == nil
	case protocol.Pong:
		return true
	case protocol.Close:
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
	case protocol.MouseMoveRelative, protocol.MouseMoveAbsolute, protocol.MouseButton,
		protocol.MouseWheel, protocol.Key, protocol.Text, protocol.ReleaseAll:
		if err := st.handle(msg, w, s.cfg.Clock.MonotonicMicros()); err != nil {
			return false
		}
		return true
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

func heartbeat(c clock.Clock, interval time.Duration, w *connWriter, done <-chan struct{}) {
	timer := c.NewTimer(interval)
	defer timer.Stop()
	for {
		select {
		case <-timer.C():
			if err := w.Write(protocol.Ping{SentUS: c.MonotonicMicros()}); err != nil {
				return
			}
			timer.Reset(interval)
		case <-done:
			return
		}
	}
}

type connWriter struct {
	mu   sync.Mutex
	conn net.Conn
}

func (w *connWriter) Write(msg protocol.Message) error {
	w.mu.Lock()
	defer w.mu.Unlock()
	return protocol.WriteMessage(w.conn, msg)
}

func readHello(conn net.Conn) (protocol.Hello, error) {
	msg, err := protocol.ReadMessage(conn)
	if err != nil {
		return protocol.Hello{}, err
	}
	hello, ok := msg.(protocol.Hello)
	if !ok {
		return protocol.Hello{}, fmt.Errorf("server: expected Hello, got %T", msg)
	}
	return hello, nil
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

// inputState validates the ordered input stream and translates it into
// Injector calls (docs/specs/SPEC-004 and SPEC-005).
type inputState struct {
	injector input.Injector

	desktopW, desktopH int

	expectedSeq uint32
	posX, posY  float64

	configID  uint32
	hasConfig bool

	pressedKeys    map[uint16]bool
	pressedButtons map[protocol.MouseButtonCode]bool
}

func newInputState(injector input.Injector, desktopSize func() (int, int, error)) (*inputState, error) {
	w, h, err := desktopSize()
	if err != nil {
		return nil, err
	}
	if w <= 1 || h <= 1 {
		return nil, fmt.Errorf("server: invalid desktop size %dx%d", w, h)
	}
	return &inputState{
		injector:       injector,
		desktopW:       w,
		desktopH:       h,
		expectedSeq:    1,
		pressedKeys:    make(map[uint16]bool),
		pressedButtons: make(map[protocol.MouseButtonCode]bool),
	}, nil
}

func (st *inputState) handle(msg protocol.Message, w *connWriter, nowUS uint64) error {
	im, ok := msg.(protocol.InputMessage)
	if !ok {
		return errors.New("server: not an input message")
	}
	if im.Sequence() != st.expectedSeq {
		return fmt.Errorf("server: input seq %d, want %d", im.Sequence(), st.expectedSeq)
	}
	st.expectedSeq++

	var reject protocol.InputRejectReason
	switch m := msg.(type) {
	case protocol.MouseMoveRelative:
		if m.DX < -2048 || m.DX > 2048 || m.DY < -2048 || m.DY > 2048 {
			reject = protocol.InputRejectOutOfRange
		} else {
			st.moveTo(st.posX+float64(m.DX), st.posY+float64(m.DY))
			if err := st.injectAbsolute(); err != nil {
				reject = protocol.InputRejectOutOfRange
			}
		}
	case protocol.MouseMoveAbsolute:
		if st.hasConfig && m.ConfigID != st.configID {
			reject = protocol.InputRejectStaleConfig
		} else if int(m.X) >= st.desktopW || int(m.Y) >= st.desktopH {
			reject = protocol.InputRejectOutOfRange
		} else {
			st.moveTo(float64(m.X), float64(m.Y))
			if err := st.injectAbsolute(); err != nil {
				reject = protocol.InputRejectOutOfRange
			}
		}
	case protocol.MouseButton:
		if !m.Button.Valid() || !m.Pressed.Valid() {
			reject = protocol.InputRejectOutOfRange
		} else {
			pressed := m.Pressed == protocol.StatePressed
			if err := st.injector.MouseButton(m.Button, pressed); err != nil {
				reject = protocol.InputRejectOutOfRange
			} else if pressed {
				st.pressedButtons[m.Button] = true
			} else {
				delete(st.pressedButtons, m.Button)
			}
		}
	case protocol.MouseWheel:
		if !m.Axis.Valid() {
			reject = protocol.InputRejectOutOfRange
		} else if err := st.injector.MouseWheel(m.Axis, m.Delta); err != nil {
			reject = protocol.InputRejectOutOfRange
		}
	case protocol.Key:
		spec, ok := input.LookupKey(m.Key)
		if !ok || !m.Pressed.Valid() {
			reject = protocol.InputRejectUnknownKey
		} else {
			pressed := m.Pressed == protocol.StatePressed
			if err := st.injector.Key(spec.VK, spec.Extended, pressed); err != nil {
				reject = protocol.InputRejectOutOfRange
			} else if pressed {
				st.pressedKeys[m.Key] = true
			} else {
				delete(st.pressedKeys, m.Key)
			}
		}
	case protocol.Text:
		reason, valid := protocol.ValidateTextContent(m.Text)
		if !valid {
			reject = reason
		} else {
			for _, unit := range utf16.Encode([]rune(m.Text)) {
				if err := st.injector.Unicode(unit); err != nil {
					reject = protocol.InputRejectInvalidText
					break
				}
			}
		}
	case protocol.ReleaseAll:
		st.releaseAll()
	default:
		return errors.New("server: unsupported input message")
	}

	if reject != 0 {
		if err := w.Write(protocol.InputRejected{Seq: im.Sequence(), Reason: reject}); err != nil {
			return err
		}
	}
	return w.Write(protocol.InputAck{LastSeq: im.Sequence(), AppliedUS: nowUS})
}

func (st *inputState) moveTo(x, y float64) {
	if x < 0 {
		x = 0
	}
	if y < 0 {
		y = 0
	}
	if x > float64(st.desktopW-1) {
		x = float64(st.desktopW - 1)
	}
	if y > float64(st.desktopH-1) {
		y = float64(st.desktopH - 1)
	}
	st.posX, st.posY = x, y
}

func (st *inputState) injectAbsolute() error {
	normX := int32(st.posX * 65535 / float64(st.desktopW-1))
	normY := int32(st.posY * 65535 / float64(st.desktopH-1))
	return st.injector.MoveAbsolute(normX, normY)
}

func (st *inputState) releaseAll() {
	for code := range st.pressedKeys {
		if spec, ok := input.LookupKey(code); ok {
			_ = st.injector.Key(spec.VK, spec.Extended, false)
		}
		delete(st.pressedKeys, code)
	}
	for button := range st.pressedButtons {
		_ = st.injector.MouseButton(button, false)
		delete(st.pressedButtons, button)
	}
}
