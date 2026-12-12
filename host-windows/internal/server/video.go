package server

import (
	"errors"
	"sync"
	"time"

	"lazy-remote/host-windows/internal/protocol"
	"lazy-remote/host-windows/internal/video"
)

// videoController carries the client's pause/resume/keyframe wishes to the
// capture loop.
type videoController struct {
	mu       sync.Mutex
	paused   bool
	keyframe bool
}

// Pause stops capture and transmission while input stays active.
func (v *videoController) Pause() {
	v.mu.Lock()
	v.paused = true
	v.mu.Unlock()
}

// Resume restarts capture and requests a keyframe.
func (v *videoController) Resume() {
	v.mu.Lock()
	v.paused = false
	v.keyframe = true
	v.mu.Unlock()
}

// RequestKeyframe asks the encoder for an immediate keyframe.
func (v *videoController) RequestKeyframe() {
	v.mu.Lock()
	v.keyframe = true
	v.mu.Unlock()
}

func (v *videoController) isPaused() bool {
	v.mu.Lock()
	defer v.mu.Unlock()
	return v.paused
}

func (v *videoController) take() (paused, keyframe bool) {
	v.mu.Lock()
	defer v.mu.Unlock()
	paused, keyframe = v.paused, v.keyframe
	v.keyframe = false
	return paused, keyframe
}

// cursorInterval is how often the cursor is polled between video frames and
// while the video is paused (SPEC-003): slow enough not to compete with video.
const cursorInterval = 100 * time.Millisecond

// announce publishes a new StreamConfig for a desktop of the given size.
func (s *Server) announce(out *outbound, stream *streamState, desktopW, desktopH int) (geometry, error) {
	frameW, frameH, err := video.ComputeFrameSize(desktopW, desktopH)
	if err != nil {
		return geometry{}, err
	}
	g := geometry{
		configID: s.configID.Add(1),
		frameW:   frameW, frameH: frameH,
		desktopW: desktopW, desktopH: desktopH,
	}
	// Stored before sending: the client may use the id as soon as it reads it.
	stream.store(g)
	out.send(protocol.StreamConfig{
		ConfigID:  g.configID,
		Codec:     s.cfg.Encoder.Codec(),
		FrameW:    uint16(frameW),
		FrameH:    uint16(frameH),
		DesktopW:  uint16(desktopW),
		DesktopH:  uint16(desktopH),
		TargetFPS: uint8(s.cfg.TargetFPS),
	})
	return g, nil
}

// runVideo captures, scales, encodes and queues frames at TargetFPS until done
// closes. It skips a frame before encoding while paused or while the previous one
// is still queued, and announces a new StreamConfig when the desktop changes.
func (s *Server) runVideo(out *outbound, vc *videoController, stream *streamState, done <-chan struct{}) {
	deskW, deskH, err := s.cfg.Capturer.DesktopSize()
	if err != nil {
		return
	}
	g, err := s.announce(out, stream, deskW, deskH)
	if err != nil {
		return
	}

	interval := time.Second / time.Duration(s.cfg.TargetFPS)
	timer := s.cfg.Clock.NewTimer(interval)
	defer timer.Stop()
	cursorTimer := s.cfg.Clock.NewTimer(cursorInterval)
	defer cursorTimer.Stop()
	protected := false
	wasPaused := false
	var lastCursor protocol.CursorPosition
	cursorSent := false

	// sendCursor queues the cursor position only when it changed since the last
	// one sent, so a still cursor costs nothing.
	sendCursor := func() {
		cursor, err := s.cfg.Capturer.Cursor()
		if err != nil {
			return
		}
		msg := cursorMessage(g, cursor)
		if cursorSent && msg == lastCursor {
			return
		}
		lastCursor, cursorSent = msg, true
		out.send(msg)
	}

	for {
		select {
		case <-done:
			return
		case <-cursorTimer.C():
			cursorTimer.Reset(cursorInterval)
			sendCursor()
		case <-timer.C():
			timer.Reset(interval)
			if paused := vc.isPaused(); paused != wasPaused {
				wasPaused = paused
				if paused {
					out.send(protocol.VideoState{State: protocol.VideoStatePaused})
				} else {
					// The capture error below announces a protected screen again.
					protected = false
					out.send(protocol.VideoState{State: protocol.VideoStateStreaming})
				}
			}
			if wasPaused {
				sendCursor()
				continue
			}
			if out.queue.HasPendingVideo() {
				continue
			}
			_, force := vc.take()
			frame, err := s.cfg.Capturer.Capture()
			if err != nil {
				if errors.Is(err, video.ErrProtectedScreen) && !protected {
					protected = true
					out.send(protocol.VideoState{State: protocol.VideoStateProtectedScreen})
				}
				continue
			}
			if protected {
				protected = false
				force = true
				out.send(protocol.VideoState{State: protocol.VideoStateStreaming})
			}
			if frame.Width != g.desktopW || frame.Height != g.desktopH {
				if g, err = s.announce(out, stream, frame.Width, frame.Height); err != nil {
					return
				}
				force = true
			}
			scaled, err := video.Scale(frame, g.frameW, g.frameH)
			if err != nil {
				continue
			}
			data, keyframe, err := s.cfg.Encoder.Encode(scaled, force)
			if err != nil {
				continue
			}
			if _, err := out.queue.EnqueueVideo(protocol.VideoFrame{
				ConfigID:  g.configID,
				CaptureUS: frame.CaptureUS,
				Keyframe:  keyframe,
				Data:      data,
			}); errors.Is(err, protocol.ErrWriterClosed) {
				return
			}
			sendCursor()
		}
	}
}

// cursorMessage converts a desktop cursor position to frame pixels. A cursor
// outside the captured monitor is reported as hidden (SPEC-003).
func cursorMessage(g geometry, c video.CursorState) protocol.CursorPosition {
	inside := c.X >= 0 && c.Y >= 0 && int(c.X) < g.desktopW && int(c.Y) < g.desktopH
	return protocol.CursorPosition{
		ConfigID: g.configID,
		X:        int32(int64(c.X) * int64(g.frameW) / int64(g.desktopW)),
		Y:        int32(int64(c.Y) * int64(g.frameH) / int64(g.desktopH)),
		Visible:  c.Visible && inside,
	}
}
