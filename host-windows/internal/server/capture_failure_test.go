package server

import (
	"errors"
	"testing"
	"time"

	"lazy-remote/host-windows/internal/protocol"
	"lazy-remote/host-windows/internal/video"
)

// nextState reads up to the next VideoState and returns it, moving the clock meanwhile.
func (m multiHost) nextState(p *peer) protocol.VideoStateCode {
	p.t.Helper()
	defer pumpClock(m.clock, frameInterval)()
	return p.readUntil(func(msg protocol.Message) bool {
		_, ok := msg.(protocol.VideoState)
		return ok
	}).(protocol.VideoState).State
}

// advance moves the clock frame by frame, as the capture loop follows it.
func (m multiHost) advance(d time.Duration) {
	for ; d > 0; d -= frameInterval {
		settle(m.clock)
		m.clock.Advance(frameInterval)
	}
}

var errCapture = errors.New("no capture works")

func (p *peer) startVideo(m multiHost) {
	p.t.Helper()
	p.authenticate(m.pin)
	m.nextFrame(p, p.nextStreamConfig().ConfigID)
}

// SPEC-003 AC-29: the phone is told once when the capture has been failing for 2 s, and the video comes back with a
// keyframe. A shorter failure changes nothing on the phone.
func TestCaptureFailureIsAnnounced(t *testing.T) {
	m := newMultiHost(t, dualLayout)
	m.encoder.CodecID = protocol.CodecH264 // only forced frames are keyframes
	p := connect(t, m.srv)
	p.startVideo(m)

	started := m.clock.MonotonicMicros()
	m.capturer.SetCaptureErr(errCapture)
	if state := m.nextState(p); state != protocol.VideoStateCaptureFailed {
		t.Fatalf("state = %d, want the capture failure", state)
	}
	if waited := time.Duration(m.clock.MonotonicMicros()-started) * time.Microsecond; waited < 2*time.Second {
		t.Fatalf("announced after %v, want at least 2 s", waited)
	}
	m.capturer.SetCaptureErr(nil)
	// Nothing else is announced between the two.
	if state := m.nextState(p); state != protocol.VideoStateStreaming {
		t.Fatalf("state = %d, want streaming", state)
	}
	p.readUntil(func(msg protocol.Message) bool {
		frame, ok := msg.(protocol.VideoFrame)
		return ok && frame.Keyframe
	})
}

// SPEC-003 AC-29: failures that do not last are not added up.
func TestShortCaptureFailuresAreNotAnnounced(t *testing.T) {
	m := newMultiHost(t, dualLayout)
	p := connect(t, m.srv)
	p.startVideo(m)
	seen := p.watch()
	for range 3 {
		m.capturer.SetCaptureErr(errCapture)
		m.advance(captureFailureNotice / 2)
		m.capturer.SetCaptureErr(nil)
		m.advance(2 * frameInterval)
	}
	seen.mu.Lock()
	defer seen.mu.Unlock()
	if len(seen.states) != 0 {
		t.Fatalf("states = %v, want none", seen.states)
	}
}

// SPEC-003 AC-29: the protected screen and the pause have their own states, and a failure that goes on after them is
// announced again.
func TestCaptureFailureNextToTheOtherStates(t *testing.T) {
	m := newMultiHost(t, dualLayout)
	p := connect(t, m.srv)
	p.startVideo(m)
	expect := func(what string, want protocol.VideoStateCode) {
		t.Helper()
		if got := m.nextState(p); got != want {
			t.Fatalf("%s: state = %d, want %d", what, got, want)
		}
	}

	m.capturer.SetCaptureErr(video.ErrProtectedScreen)
	expect("protected screen", protocol.VideoStateProtectedScreen)
	m.capturer.SetCaptureErr(errCapture)
	expect("failure after the protected screen", protocol.VideoStateCaptureFailed)
	m.capturer.SetCaptureErr(video.ErrProtectedScreen)
	expect("protected screen after the failure", protocol.VideoStateProtectedScreen)
	m.capturer.SetCaptureErr(errCapture)
	expect("failure again", protocol.VideoStateCaptureFailed)

	p.send(protocol.VideoPause{})
	expect("pause", protocol.VideoStatePaused)
	p.send(protocol.VideoResume{})
	resumed := m.clock.MonotonicMicros()
	expect("resume", protocol.VideoStateStreaming)
	expect("failure after the pause", protocol.VideoStateCaptureFailed)
	// The user already knew about it, so the second notice does not wait.
	if waited := time.Duration(m.clock.MonotonicMicros()-resumed) * time.Microsecond; waited >= captureFailureNotice {
		t.Fatalf("announced %v after the resume, want at once", waited)
	}
	m.capturer.SetCaptureErr(nil)
	expect("recovery", protocol.VideoStateStreaming)
}

// SPEC-003 AC-29: the same when the host cannot even read the size of the screens.
func TestUnreadableLayoutIsAnnounced(t *testing.T) {
	m := newMultiHost(t, dualLayout)
	m.displays.SetError(errCapture)
	p := connect(t, m.srv)
	p.authenticate(m.pin)
	if state := m.nextState(p); state != protocol.VideoStateCaptureFailed {
		t.Fatalf("state = %d, want the capture failure", state)
	}
	m.displays.SetError(nil)
	stop := pumpClock(m.clock, layoutInterval)
	config := p.nextStreamConfig().ConfigID
	stop()
	if state := m.nextState(p); state != protocol.VideoStateStreaming {
		t.Fatalf("state = %d, want streaming", state)
	}
	if !m.nextFrame(p, config).Keyframe {
		t.Fatal("the first frame is not a keyframe")
	}
}
