package server

import (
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
		Width:  1920,
		Height: 1080,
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
	_ = clientConn.SetReadDeadline(time.Now().Add(150 * time.Millisecond))
	if msg, err := protocol.ReadMessage(clientConn); err == nil {
		t.Fatalf("paused pipeline should send nothing, got %T", msg)
	}

	vc.Resume()
	c.Advance(time.Second / 30)
	_ = clientConn.SetReadDeadline(time.Now().Add(2 * time.Second))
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
