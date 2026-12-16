package server

import (
	"errors"
	"fmt"
	"net"
	"testing"
	"time"

	"lazy-remote/host-windows/internal/fakes"
	"lazy-remote/host-windows/internal/pairing"
	"lazy-remote/host-windows/internal/protocol"
	"lazy-remote/host-windows/internal/session"
	"lazy-remote/host-windows/internal/video"
)

func TestRunVideoSendsConfigFramesAndHonoursPause(t *testing.T) {
	c := fakes.NewFakeClock(time.Date(2026, 12, 9, 12, 0, 0, 0, time.UTC))
	pm, err := pairing.New(c, &repeatingReader{b: 0x21})
	if err != nil {
		t.Fatalf("pairing.New: %v", err)
	}
	sm, err := session.New(c, pm, 30*time.Second, nopObserver{})
	if err != nil {
		t.Fatalf("session.New: %v", err)
	}
	capturer := &fakes.FakeCapturer{
		Frame: video.RawFrame{
			Width: 1920, Height: 1080, Stride: 1920 * 4,
			Pixels: make([]byte, 1920*4*1080), CaptureUS: 42, Changed: true,
		},
		CursorState: video.CursorState{X: 10, Y: 20, Visible: true},
	}
	encoder := &fakes.FakeEncoder{CodecID: protocol.CodecJPEG, Payload: []byte{0xaa, 0xbb}}
	srv, err := New(Config{
		Listener: &fakesListener{},
		Pairing:  pm,
		Session:  sm,
		Injector: &fakes.FakeInjector{},
		Clock:    c,
		Capturer: capturer,
		Encoder:  encoder,
	})
	if err != nil {
		t.Fatalf("server.New: %v", err)
	}

	serverConn, clientConn := net.Pipe()
	defer clientConn.Close()
	defer serverConn.Close()
	out := newOutbound(serverConn, serverConn, time.Second)
	defer out.close(nil)
	vc := &videoController{}
	done := make(chan struct{})
	defer close(done)
	go srv.runVideo(out, vc, &streamState{}, done)

	if _, ok := readMsg(t, clientConn).(protocol.MonitorList); !ok {
		t.Fatal("expected MonitorList before StreamConfig")
	}
	if _, ok := readMsg(t, clientConn).(protocol.StreamConfig); !ok {
		t.Fatal("expected StreamConfig")
	}
	// Let the capture loop register its timer before advancing the fake clock.
	time.Sleep(20 * time.Millisecond)
	c.Advance(time.Second / 30)
	// The cursor goes in the control queue and may overtake the frame.
	var gotFrame, gotCursor bool
	for range 2 {
		switch readMsg(t, clientConn).(type) {
		case protocol.VideoFrame:
			gotFrame = true
		case protocol.CursorPosition:
			gotCursor = true
		}
	}
	if !gotFrame || !gotCursor {
		t.Fatalf("frame=%v cursor=%v, want both", gotFrame, gotCursor)
	}

	vc.Pause()
	c.Advance(time.Second / 30)
	if state, ok := readMsg(t, clientConn).(protocol.VideoState); !ok || state.State != protocol.VideoStatePaused {
		t.Fatalf("expected VideoState(paused) after pause, got %#v", state)
	}
	_ = clientConn.SetReadDeadline(time.Now().Add(150 * time.Millisecond))
	if msg, err := protocol.ReadMessage(clientConn); err == nil {
		t.Fatalf("paused pipeline should send nothing, got %T", msg)
	}

	vc.Resume()
	c.Advance(time.Second / 30)
	_ = clientConn.SetReadDeadline(time.Now().Add(2 * time.Second))
	if state, ok := readMsg(t, clientConn).(protocol.VideoState); !ok || state.State != protocol.VideoStateStreaming {
		t.Fatalf("expected VideoState(streaming) after resume, got %#v", state)
	}
	msg, err := protocol.ReadMessage(clientConn)
	for err == nil {
		if _, cursor := msg.(protocol.CursorPosition); !cursor {
			break
		}
		msg, err = protocol.ReadMessage(clientConn)
	}
	if err != nil {
		t.Fatalf("read after resume: %v", err)
	}
	frame, ok := msg.(protocol.VideoFrame)
	if !ok || !frame.Keyframe {
		t.Fatalf("expected keyframe VideoFrame after resume, got %#v", msg)
	}
}

// SPEC-003 "Ritmo e descarte": on a still screen the host keeps sending a frame at
// the target rate, but an unchanged JPEG frame is reused instead of encoded again.
func TestRunVideoReusesJPEGForUnchangedFrame(t *testing.T) {
	c := fakes.NewFakeClock(time.Date(2026, 12, 9, 12, 0, 0, 0, time.UTC))
	pm, err := pairing.New(c, &repeatingReader{b: 0x21})
	if err != nil {
		t.Fatalf("pairing.New: %v", err)
	}
	sm, err := session.New(c, pm, 30*time.Second, nopObserver{})
	if err != nil {
		t.Fatalf("session.New: %v", err)
	}
	static := video.RawFrame{
		Width: 8, Height: 8, Stride: 8 * 4,
		Pixels: make([]byte, 8*4*8), CaptureUS: 1, Changed: true,
	}
	capturer := &fakes.FakeCapturer{Frame: static, CursorState: video.CursorState{Visible: false}}
	encoder := &fakes.FakeEncoder{CodecID: protocol.CodecJPEG, Payload: []byte{0xaa, 0xbb}}
	srv, err := New(Config{
		Listener: &fakesListener{}, Pairing: pm, Session: sm,
		Injector: &fakes.FakeInjector{}, Clock: c, Capturer: capturer, Encoder: encoder,
	})
	if err != nil {
		t.Fatalf("server.New: %v", err)
	}
	serverConn, clientConn := net.Pipe()
	defer clientConn.Close()
	defer serverConn.Close()
	out := newOutbound(serverConn, serverConn, time.Second)
	defer out.close(nil)
	done := make(chan struct{})
	finished := make(chan struct{})
	go func() {
		srv.runVideo(out, &videoController{}, &streamState{}, done)
		close(finished)
	}()

	if _, ok := readMsg(t, clientConn).(protocol.MonitorList); !ok {
		t.Fatal("expected MonitorList before StreamConfig")
	}
	if _, ok := readMsg(t, clientConn).(protocol.StreamConfig); !ok {
		t.Fatal("expected StreamConfig")
	}
	time.Sleep(20 * time.Millisecond)

	// nextFrame advances one tick and reads up to the next VideoFrame.
	nextFrame := func() protocol.VideoFrame {
		// Let the encoder goroutine go back to waiting, so the next capture is not
		// dropped by the single-slot channel for timing reasons only.
		time.Sleep(10 * time.Millisecond)
		_ = clientConn.SetReadDeadline(time.Now().Add(2 * time.Second))
		c.Advance(time.Second / 30)
		for {
			switch msg := readMsg(t, clientConn).(type) {
			case protocol.VideoFrame:
				return msg
			case protocol.CursorPosition:
				continue
			default:
				t.Fatalf("unexpected message %T while waiting for a frame", msg)
			}
		}
	}

	for range 3 {
		if frame := nextFrame(); len(frame.Data) != 2 {
			t.Fatalf("frame payload = %d bytes, want 2", len(frame.Data))
		}
	}
	changed := static
	changed.Pixels = make([]byte, len(static.Pixels))
	changed.Pixels[0] = 0xff
	capturer.SetFrame(changed)
	nextFrame()

	// A DXGI capture that reports no change takes the shortcut: no scaling and no
	// encode, but a frame still goes out at the target rate.
	capturer.SetStale(true)
	for range 2 {
		if frame := nextFrame(); len(frame.Data) != 2 {
			t.Fatalf("unchanged frame payload = %d bytes, want 2", len(frame.Data))
		}
	}
	capturer.SetStale(false)

	close(done)
	<-finished
	if encoder.Calls != 2 {
		t.Fatalf("encoder calls = %d, want 2 (first frame and the changed one)", encoder.Calls)
	}
}

// SPEC-003: the cursor keeps flowing while the video is paused, only when it
// changes, at the slow cursor cadence.
func TestRunVideoSendsCursorChangesWhilePaused(t *testing.T) {
	c := fakes.NewFakeClock(time.Date(2026, 12, 9, 12, 0, 0, 0, time.UTC))
	pm, err := pairing.New(c, &repeatingReader{b: 0x21})
	if err != nil {
		t.Fatalf("pairing.New: %v", err)
	}
	sm, err := session.New(c, pm, 30*time.Second, nopObserver{})
	if err != nil {
		t.Fatalf("session.New: %v", err)
	}
	capturer := &fakes.FakeCapturer{
		Frame: video.RawFrame{
			Width: 1920, Height: 1080, Stride: 1920 * 4,
			Pixels: make([]byte, 1920*4*1080), CaptureUS: 1, Changed: true,
		},
		CursorState: video.CursorState{X: 10, Y: 20, Visible: true},
	}
	srv, err := New(Config{
		Listener: &fakesListener{}, Pairing: pm, Session: sm,
		Injector: &fakes.FakeInjector{}, Clock: c, Capturer: capturer,
		Encoder: &fakes.FakeEncoder{CodecID: protocol.CodecJPEG, Payload: []byte{1}},
	})
	if err != nil {
		t.Fatalf("server.New: %v", err)
	}
	serverConn, clientConn := net.Pipe()
	defer clientConn.Close()
	defer serverConn.Close()
	out := newOutbound(serverConn, serverConn, time.Second)
	defer out.close(nil)
	vc := &videoController{}
	vc.Pause()
	done := make(chan struct{})
	defer close(done)
	go srv.runVideo(out, vc, &streamState{}, done)

	if _, ok := readMsg(t, clientConn).(protocol.MonitorList); !ok {
		t.Fatal("expected MonitorList before StreamConfig")
	}
	if _, ok := readMsg(t, clientConn).(protocol.StreamConfig); !ok {
		t.Fatal("expected StreamConfig")
	}
	time.Sleep(20 * time.Millisecond)
	c.Advance(time.Second / 30)
	var gotPaused, gotCursor bool
	for range 2 {
		switch m := readMsg(t, clientConn).(type) {
		case protocol.VideoState:
			gotPaused = m.State == protocol.VideoStatePaused
		case protocol.CursorPosition:
			gotCursor = m.X == 10 && m.Y == 20
		}
	}
	if !gotPaused || !gotCursor {
		t.Fatalf("paused=%v cursor=%v, want both", gotPaused, gotCursor)
	}

	// Unchanged cursor: nothing is sent.
	c.Advance(cursorInterval)
	_ = clientConn.SetReadDeadline(time.Now().Add(150 * time.Millisecond))
	if msg, err := protocol.ReadMessage(clientConn); err == nil {
		t.Fatalf("still cursor sent %T", msg)
	}

	capturer.SetCursor(video.CursorState{X: 30, Y: 40, Visible: true})
	c.Advance(cursorInterval)
	got, ok := readMsg(t, clientConn).(protocol.CursorPosition)
	if !ok || got.X != 30 || got.Y != 40 || !got.Visible {
		t.Fatalf("cursor after move = %#v", got)
	}
}

// SPEC-003 "Tela protegida" / AC-11: a capturer reporting a protected screen
// (secure desktop) makes the host announce VideoState(3) once, keep the session
// alive without frames, and announce VideoState(1) with a keyframe when the
// capture recovers.
func TestRunVideoAnnouncesProtectedScreen(t *testing.T) {
	c := fakes.NewFakeClock(time.Date(2026, 12, 9, 12, 0, 0, 0, time.UTC))
	pm, err := pairing.New(c, &repeatingReader{b: 0x21})
	if err != nil {
		t.Fatalf("pairing.New: %v", err)
	}
	sm, err := session.New(c, pm, 30*time.Second, nopObserver{})
	if err != nil {
		t.Fatalf("session.New: %v", err)
	}
	capturer := &fakes.FakeCapturer{
		CaptureErr: fmt.Errorf("%w: input desktop %q", video.ErrProtectedScreen, "Winlogon"),
	}
	srv, err := New(Config{
		Listener: &fakesListener{}, Pairing: pm, Session: sm,
		Injector: &fakes.FakeInjector{}, Clock: c, Capturer: capturer,
		Encoder: &fakes.FakeEncoder{CodecID: protocol.CodecJPEG, Payload: []byte{1}},
	})
	if err != nil {
		t.Fatalf("server.New: %v", err)
	}

	serverConn, clientConn := net.Pipe()
	defer clientConn.Close()
	defer serverConn.Close()
	out := newOutbound(serverConn, serverConn, time.Second)
	defer out.close(nil)
	done := make(chan struct{})
	defer close(done)
	go srv.runVideo(out, &videoController{}, &streamState{}, done)

	if _, ok := readMsg(t, clientConn).(protocol.MonitorList); !ok {
		t.Fatal("expected MonitorList before StreamConfig")
	}
	if _, ok := readMsg(t, clientConn).(protocol.StreamConfig); !ok {
		t.Fatal("expected StreamConfig")
	}
	time.Sleep(20 * time.Millisecond)
	c.Advance(time.Second / 30)
	if state, ok := readMsg(t, clientConn).(protocol.VideoState); !ok || state.State != protocol.VideoStateProtectedScreen {
		t.Fatalf("expected VideoState(protected screen), got %#v", state)
	}

	// Still protected: the state is not repeated and no frame is sent.
	c.Advance(time.Second / 30)
	_ = clientConn.SetReadDeadline(time.Now().Add(150 * time.Millisecond))
	if msg, err := protocol.ReadMessage(clientConn); err == nil {
		t.Fatalf("protected capture sent %T, want nothing", msg)
	}

	capturer.SetCaptureErr(nil)
	_ = clientConn.SetReadDeadline(time.Now().Add(2 * time.Second))
	c.Advance(time.Second / 30)
	var gotStreaming bool
	var frame protocol.VideoFrame
	for !gotStreaming || frame.Data == nil {
		switch msg := readMsg(t, clientConn).(type) {
		case protocol.VideoState:
			gotStreaming = msg.State == protocol.VideoStateStreaming
		case protocol.CursorPosition:
		case protocol.VideoFrame:
			frame = msg
		default:
			t.Fatalf("unexpected message %T after recovery", msg)
		}
	}
	if !frame.Keyframe {
		t.Fatal("first frame after a protected screen is not a keyframe")
	}
}

// SPEC-003 "Erros": a capture failure keeps the session alive and the video resumes,
// with the same StreamConfig, as soon as the capturer recovers. Before the DIB section
// fix the failure was silent and the client stayed on the loading screen forever.
func TestRunVideoRecoversAfterCaptureFailure(t *testing.T) {
	c := fakes.NewFakeClock(time.Date(2026, 12, 9, 12, 0, 0, 0, time.UTC))
	pm, err := pairing.New(c, &repeatingReader{b: 0x21})
	if err != nil {
		t.Fatalf("pairing.New: %v", err)
	}
	sm, err := session.New(c, pm, 30*time.Second, nopObserver{})
	if err != nil {
		t.Fatalf("session.New: %v", err)
	}
	capturer := &fakes.FakeCapturer{CaptureErr: errors.New("gdi: GetDIBits failed")}
	srv, err := New(Config{
		Listener: &fakesListener{},
		Pairing:  pm,
		Session:  sm,
		Injector: &fakes.FakeInjector{},
		Clock:    c,
		Capturer: capturer,
		Encoder:  &fakes.FakeEncoder{CodecID: protocol.CodecJPEG, Payload: []byte{0xaa, 0xbb}},
	})
	if err != nil {
		t.Fatalf("server.New: %v", err)
	}

	serverConn, clientConn := net.Pipe()
	defer clientConn.Close()
	defer serverConn.Close()
	out := newOutbound(serverConn, serverConn, time.Second)
	defer out.close(nil)
	done := make(chan struct{})
	defer close(done)
	go srv.runVideo(out, &videoController{}, &streamState{}, done)

	if _, ok := readMsg(t, clientConn).(protocol.MonitorList); !ok {
		t.Fatal("expected MonitorList before StreamConfig")
	}
	config, ok := readMsg(t, clientConn).(protocol.StreamConfig)
	if !ok {
		t.Fatal("expected StreamConfig")
	}
	// Let the capture loop register its timer before advancing the fake clock.
	time.Sleep(20 * time.Millisecond)
	c.Advance(time.Second / 30)

	_ = clientConn.SetReadDeadline(time.Now().Add(150 * time.Millisecond))
	if msg, err := protocol.ReadMessage(clientConn); err == nil {
		t.Fatalf("failed capture sent %T, want nothing", msg)
	}

	capturer.SetCaptureErr(nil)
	c.Advance(time.Second / 30)
	_ = clientConn.SetReadDeadline(time.Now().Add(2 * time.Second))
	var frame protocol.VideoFrame
	for {
		switch msg := readMsg(t, clientConn).(type) {
		case protocol.VideoFrame:
			frame = msg
		case protocol.CursorPosition:
			continue
		default:
			t.Fatalf("unexpected message %T while waiting for the recovered frame", msg)
		}
		break
	}
	if frame.ConfigID != config.ConfigID {
		t.Fatalf("recovered frame config_id = %d, want %d", frame.ConfigID, config.ConfigID)
	}
	if len(frame.Data) == 0 {
		t.Fatal("recovered frame has no payload")
	}
}
