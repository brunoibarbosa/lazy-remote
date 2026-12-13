package server

import (
	"errors"
	"log"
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

	// selection is the latest MonitorSelect not yet handled by the capture loop.
	selection        uint8
	selectionPending bool
}

// Select records the client's MonitorSelect for the capture loop, which owns the
// capture source (SPEC-003, "Lista e seleção de monitores").
func (v *videoController) Select(source uint8) {
	v.mu.Lock()
	v.selection, v.selectionPending = source, true
	v.mu.Unlock()
}

func (v *videoController) takeSelection() (uint8, bool) {
	v.mu.Lock()
	defer v.mu.Unlock()
	source, ok := v.selection, v.selectionPending
	v.selectionPending = false
	return source, ok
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

// announce publishes a new StreamConfig for the region the source selects. The
// MonitorList that describes the same layout goes first (SPEC-001, "Sequência").
func (s *Server) announce(out *outbound, stream *streamState, layout video.Layout, source uint8) (geometry, error) {
	region, err := layout.Region(source)
	if err != nil {
		return geometry{}, err
	}
	frameW, frameH, err := video.ComputeFrameSize(region.W, region.H)
	if err != nil {
		return geometry{}, err
	}
	g := geometry{
		configID: s.configID.Add(1),
		frameW:   frameW, frameH: frameH,
		region: region, virtual: layout.Virtual, source: source,
	}
	// Stored before sending: the client may use the id as soon as it reads it.
	stream.store(g)
	out.send(layout.MonitorList(source))
	out.send(protocol.StreamConfig{
		ConfigID:  g.configID,
		Codec:     s.cfg.Encoder.Codec(),
		FrameW:    uint16(frameW),
		FrameH:    uint16(frameH),
		DesktopW:  uint16(region.W),
		DesktopH:  uint16(region.H),
		TargetFPS: uint8(s.cfg.TargetFPS),
	})
	return g, nil
}

// readLayout reads and validates the display layout.
func (s *Server) readLayout() (video.Layout, error) {
	layout, err := s.cfg.Displays.Layout()
	if err != nil {
		return video.Layout{}, err
	}
	return layout, layout.Validate()
}

// layoutInterval is how often the display layout is read while streaming.
const layoutInterval = 500 * time.Millisecond

// followShown returns the source that keeps showing the monitor with the given bounds in
// a new layout: its new index, or the composite when it is no longer there (the client
// then tells the user the screen was disconnected). The composite stays the composite.
func followShown(layout video.Layout, source uint8, shown video.Rect) uint8 {
	if source == protocol.SourceComposite {
		return source
	}
	for _, m := range layout.Monitors {
		if m.Bounds == shown {
			if len(layout.Monitors) == 1 {
				return protocol.SourceComposite
			}
			return uint8(m.Index)
		}
	}
	return protocol.SourceComposite
}

// resolveSource maps a requested source onto a layout. With a single monitor the
// composite and the individual view are the same, so the source stays composite.
func resolveSource(layout video.Layout, source uint8) (uint8, bool) {
	if int(source) > len(layout.Monitors) {
		return 0, false
	}
	if len(layout.Monitors) == 1 {
		return protocol.SourceComposite, true
	}
	return source, true
}

// runVideo captures, scales, encodes and queues frames at TargetFPS until done
// closes. It skips a frame before encoding while paused or while the previous one
// is still queued. It owns the capture source: it honours MonitorSelect and follows
// changes of the display layout, announcing MonitorList and, when the captured
// region changes, a new StreamConfig followed by a keyframe (SPEC-003).
func (s *Server) runVideo(out *outbound, vc *videoController, stream *streamState, done <-chan struct{}) {
	layout, err := s.readLayout()
	for logged := false; err != nil; {
		// No geometry, no MonitorList and no StreamConfig: the client keeps loading, like
		// any other capture failure (SPEC-003 "Erros"). Retry instead of ending silently.
		if !logged {
			log.Printf("server: display layout unavailable, video not started: %v", err)
			logged = true
		}
		select {
		case <-done:
			return
		case <-s.cfg.Clock.After(layoutInterval):
		}
		layout, err = s.readLayout()
	}
	source := protocol.SourceComposite
	// shown is the bounds of the monitor being viewed. The monitor is followed by
	// rectangle, not by index: indices are renumbered when a monitor leaves or the
	// primary changes (ADR-0008 §9).
	var shown video.Rect
	lastLayoutUS := s.cfg.Clock.MonotonicMicros()
	g, err := s.announce(out, stream, layout, source)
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
	needKeyframe := false
	// A repeated capture, encode or enqueue failure would otherwise stall the video in
	// silence: the client keeps loading and the terminal shows nothing. Log the first
	// failure of each streak and reset when a frame gets through (SPEC-003 "Erros").
	captureErrLogged := false
	frameErrLogged := false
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

	// reconfigure moves to a new layout and source. The list is always announced;
	// a new StreamConfig only when the captured region differs.
	reconfigure := func(next video.Layout, nextSource uint8) bool {
		region, err := next.Region(nextSource)
		if err != nil {
			return true
		}
		shown = video.Rect{}
		if nextSource != protocol.SourceComposite {
			shown = region
		}
		if region == g.region {
			layout, source = next, nextSource
			g.virtual, g.source = next.Virtual, nextSource
			stream.store(g)
			out.send(next.MonitorList(nextSource))
			return true
		}
		ng, err := s.announce(out, stream, next, nextSource)
		if err != nil {
			return false
		}
		layout, source, g = next, nextSource, ng
		needKeyframe = true
		cursorSent = false
		return true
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
			paused := vc.isPaused()
			if paused != wasPaused {
				wasPaused = paused
				if paused {
					out.send(protocol.VideoState{State: protocol.VideoStatePaused})
				} else {
					// The capture error below announces a protected screen again.
					protected = false
					out.send(protocol.VideoState{State: protocol.VideoStateStreaming})
				}
			}

			// The layout is read twice a second, not per frame: enumerating monitors and
			// their DPI is not free. A failed or invalid reading keeps the geometry in force.
			if now := s.cfg.Clock.MonotonicMicros(); now-lastLayoutUS >= uint64(layoutInterval/time.Microsecond) {
				lastLayoutUS = now
				if next, err := s.readLayout(); err == nil && !next.Equal(layout) {
					if !reconfigure(next, followShown(next, source, shown)) {
						return
					}
				}
			}
			if requested, ok := vc.takeSelection(); ok {
				target, valid := resolveSource(layout, requested)
				switch {
				case !valid || wasPaused:
					// Stale index (race with a monitor change) or paused video: keep the
					// source and tell the client what is current.
					out.send(layout.MonitorList(source))
				case target != source:
					if !reconfigure(layout, target) {
						return
					}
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
			force = force || needKeyframe
			frame, err := s.cfg.Capturer.Capture(g.region)
			if err != nil {
				if errors.Is(err, video.ErrProtectedScreen) {
					if !protected {
						protected = true
						out.send(protocol.VideoState{State: protocol.VideoStateProtectedScreen})
					}
				} else if !captureErrLogged {
					log.Printf("server: capture failed, video not sent: %v", err)
					captureErrLogged = true
				}
				continue
			}
			captureErrLogged = false
			if protected {
				protected = false
				force = true
				out.send(protocol.VideoState{State: protocol.VideoStateStreaming})
			}
			scaled, err := video.Scale(frame, g.frameW, g.frameH)
			if err != nil {
				continue
			}
			data, keyframe, err := s.cfg.Encoder.Encode(scaled, force)
			if err != nil {
				// The frame, and any forced keyframe, will be retried on the next tick.
				needKeyframe = true
				if !frameErrLogged {
					log.Printf("server: video encoding failed: %v", err)
					frameErrLogged = true
				}
				continue
			}
			if _, err := out.queue.EnqueueVideo(protocol.VideoFrame{
				ConfigID:  g.configID,
				CaptureUS: frame.CaptureUS,
				Keyframe:  keyframe,
				Data:      data,
			}); err != nil {
				if errors.Is(err, protocol.ErrWriterClosed) {
					return
				}
				needKeyframe = true
				if !frameErrLogged {
					log.Printf("server: video frame dropped: %v", err)
					frameErrLogged = true
				}
				continue
			}
			frameErrLogged = false
			needKeyframe = false
			sendCursor()
		}
	}
}

// cursorMessage converts a cursor position of the virtual desktop to pixels of the
// frame. A cursor hidden by Windows or outside the captured region is reported as
// not visible, with x and y zero (SPEC-003).
func cursorMessage(g geometry, c video.CursorState) protocol.CursorPosition {
	x, y, inside := video.CursorInFrame(g.region, g.frameW, g.frameH, c.X, c.Y)
	if !inside || !c.Visible {
		return protocol.CursorPosition{ConfigID: g.configID}
	}
	return protocol.CursorPosition{ConfigID: g.configID, X: x, Y: y, Visible: true}
}
