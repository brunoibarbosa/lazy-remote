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

func (v *videoController) take() (paused, keyframe bool) {
	v.mu.Lock()
	defer v.mu.Unlock()
	paused, keyframe = v.paused, v.keyframe
	v.keyframe = false
	return paused, keyframe
}

// runVideo captures, encodes and writes frames at TargetFPS until done closes.
// It drops a frame before encoding while paused and honours keyframe requests.
func (s *Server) runVideo(w *connWriter, vc *videoController, done <-chan struct{}) {
	deskW, deskH, err := s.cfg.Capturer.DesktopSize()
	if err != nil {
		return
	}
	frameW, frameH, err := video.ComputeFrameSize(deskW, deskH)
	if err != nil {
		return
	}
	const configID uint32 = 1
	if err := w.Write(protocol.StreamConfig{
		ConfigID:  configID,
		Codec:     s.cfg.Encoder.Codec(),
		FrameW:    uint16(frameW),
		FrameH:    uint16(frameH),
		DesktopW:  uint16(deskW),
		DesktopH:  uint16(deskH),
		TargetFPS: uint8(s.cfg.TargetFPS),
	}); err != nil {
		return
	}

	interval := time.Second / time.Duration(s.cfg.TargetFPS)
	timer := s.cfg.Clock.NewTimer(interval)
	defer timer.Stop()
	protected := false

	for {
		select {
		case <-done:
			return
		case <-timer.C():
			timer.Reset(interval)
			paused, force := vc.take()
			if paused {
				continue
			}
			frame, err := s.cfg.Capturer.Capture()
			if err != nil {
				if errors.Is(err, video.ErrProtectedScreen) && !protected {
					protected = true
					_ = w.Write(protocol.VideoState{State: protocol.VideoStateProtectedScreen})
				}
				continue
			}
			if protected {
				protected = false
				force = true
				_ = w.Write(protocol.VideoState{State: protocol.VideoStateStreaming})
			}
			data, keyframe, err := s.cfg.Encoder.Encode(frame, force)
			if err != nil {
				continue
			}
			if err := w.Write(protocol.VideoFrame{
				ConfigID:  configID,
				CaptureUS: frame.CaptureUS,
				Keyframe:  keyframe,
				Data:      data,
			}); err != nil {
				return
			}
			if cursor, err := s.cfg.Capturer.Cursor(); err == nil {
				_ = w.Write(protocol.CursorPosition{
					ConfigID: configID,
					X:        cursor.X,
					Y:        cursor.Y,
					Visible:  cursor.Visible,
				})
			}
		}
	}
}
