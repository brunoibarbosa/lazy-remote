package server

import (
	"bytes"
	"errors"
	"log"
	"sync"
	"sync/atomic"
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

// captureFailureNotice is how long the capture may fail before the client is told. The DXGI capturer tries again once per
// second, so a failure that its next attempt solves never shows up.
const captureFailureNotice = 2 * time.Second

// outage follows a capture that stopped working, and what the client was told about it.
type outage struct {
	told    protocol.VideoStateCode // the protected screen, the capture failure, or 0
	failing bool                    // for a reason other than the protected screen
	sinceUS uint64                  // when the failures in a row began
}

// captureFailed reports that the client was told of a capture failure, and of nothing about the capture since.
func (o *outage) captureFailed() bool { return o.told == protocol.VideoStateCaptureFailed }

// failed registers a capture that did not work. It returns the state to announce, or 0.
func (o *outage) failed(err error, nowUS uint64) protocol.VideoStateCode {
	state := protocol.VideoStateProtectedScreen
	if errors.Is(err, video.ErrProtectedScreen) {
		o.failing = false
	} else {
		if !o.failing {
			o.failing, o.sinceUS = true, nowUS
		}
		if nowUS-o.sinceUS < uint64(captureFailureNotice/time.Microsecond) {
			return 0
		}
		state = protocol.VideoStateCaptureFailed
	}
	if o.told == state {
		return 0
	}
	o.told = state
	return state
}

// recovered registers a capture that worked. It reports whether the client was told otherwise.
func (o *outage) recovered() bool {
	told := o.told != 0
	*o = outage{}
	return told
}

// resumed starts over after a pause, which replaced what the client was told. A failure it knew about is announced
// again without another wait.
func (o *outage) resumed() {
	if o.told != protocol.VideoStateCaptureFailed {
		o.failing = false
	}
	o.told = 0
}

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
// region changes, a new StreamConfig followed by a keyframe (SPEC-003). It also tells what the phone sees (SPEC-014).
func (s *Server) runVideo(who viewer, out *outbound, vc *videoController, stream *streamState, done <-chan struct{}) {
	var down outage
	layout, err := s.readLayout()
	for logged := false; err != nil; {
		// No geometry, no MonitorList and no StreamConfig: a capture failure like any other
		// (SPEC-003 "Erros"). Retry instead of ending silently.
		if !logged {
			log.Printf("server: display layout unavailable, video not started: %v", err)
			logged = true
		}
		if state := down.failed(err, s.cfg.Clock.MonotonicMicros()); state != 0 {
			out.send(protocol.VideoState{State: state})
		}
		// The number of monitors is one of the things that could not be read.
		s.tellViewing(who, video.Viewing{Paused: vc.isPaused(), Failing: down.captureFailed()})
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

	// jpegShortcut is true when the encoder can reuse the last payload, so an
	// unchanged capture needs neither scaling nor pixel comparison.
	jpegShortcut := s.cfg.Encoder.Codec() == protocol.CodecJPEG

	// Encode runs in its own goroutine so capturing the next frame overlaps the
	// (slower) encoding of the current one. The single-slot channel keeps at most one
	// frame waiting: a new capture is dropped instead of queueing (SPEC-003, "Ritmo e
	// descarte"). The item carries a snapshot of the stream config, because the
	// capture loop may announce a new StreamConfig while it is being encoded.
	type encodeItem struct {
		frame    video.RawFrame
		force    bool
		configID uint32
	}
	encCh := make(chan encodeItem, 1)
	var encWG sync.WaitGroup
	// encNeedKeyframe asks the capture loop for a forced frame, because only that loop can
	// get fresh pixels. The encoder sets it when a frame is lost in its hands.
	var encNeedKeyframe atomic.Bool
	encWG.Add(1)
	go func() {
		defer encWG.Done()
		frameErrLogged := false
		// Every JPEG frame is independent, so an identical frame can reuse the previous
		// payload instead of paying a full encode; an H.264 frame cannot, because it
		// would break the reference chain.
		jpegCodec := s.cfg.Encoder.Codec() == protocol.CodecJPEG
		var last video.RawFrame
		var lastData []byte
		var lastConfig uint32
		sameFrame := func(item encodeItem) bool {
			f := item.frame
			// Another monitor may have the same size: its image is never reused.
			if lastData == nil || item.configID != lastConfig ||
				f.Width != last.Width || f.Height != last.Height || f.Stride != last.Stride {
				return false
			}
			if !f.Changed {
				return true // the capturer reported no change (DXGI dirty tracking)
			}
			return bytes.Equal(f.Pixels, last.Pixels)
		}
		for item := range encCh {
			if jpegCodec && !item.force && sameFrame(item) {
				if _, err := out.queue.EnqueueVideo(protocol.VideoFrame{
					ConfigID:  item.configID,
					CaptureUS: item.frame.CaptureUS,
					Keyframe:  true,
					Data:      lastData,
				}); err == nil {
					continue
				}
			}
			if len(item.frame.Pixels) == 0 {
				continue // unchanged frame with nothing to reuse: the capture loop will send the pixels
			}
			data, keyframe, err := s.cfg.Encoder.Encode(item.frame, item.force)
			if err != nil {
				encNeedKeyframe.Store(true)
				if !frameErrLogged {
					log.Printf("server: video encoding failed: %v", err)
					frameErrLogged = true
				}
				continue
			}
			accepted, err := out.queue.EnqueueVideo(protocol.VideoFrame{
				ConfigID:  item.configID,
				CaptureUS: item.frame.CaptureUS,
				Keyframe:  keyframe,
				Data:      data,
			})
			if err != nil {
				if errors.Is(err, protocol.ErrWriterClosed) {
					return
				}
				encNeedKeyframe.Store(true)
				if !frameErrLogged {
					log.Printf("server: video frame dropped: %v", err)
					frameErrLogged = true
				}
				continue
			}
			if !accepted && item.force {
				// Backpressure kept the previous frame: request the keyframe again.
				encNeedKeyframe.Store(true)
			}
			frameErrLogged = false
			if jpegCodec {
				last, lastData, lastConfig = item.frame, data, item.configID
			}
		}
	}()
	defer func() {
		close(encCh)
		encWG.Wait()
	}()

	wasPaused := false
	needKeyframe := true // the encoder may carry on from another connection, and the screen may be still
	// owed marks a change that was captured but never reached the encoder. The capturer reports a
	// change only once, so it is remembered until a frame with the current pixels gets through.
	owed := false
	// Only the first failure in a row is logged, and the log starts over when a frame gets
	// through (SPEC-003 "Erros").
	captureErrLogged := false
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
		// Every turn, so that no change is missed: tellViewing drops what stayed the same.
		s.tellViewing(who, video.Viewing{
			Monitors: len(layout.Monitors), Source: int(source), Paused: vc.isPaused(), Failing: down.captureFailed(),
		})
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
					// What the capture finds below is announced again.
					down.resumed()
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
			force = force || needKeyframe || encNeedKeyframe.Swap(false)
			frame, err := s.cfg.Capturer.Capture(g.region)
			if err != nil {
				// Keep a requested keyframe for the next capture that succeeds.
				needKeyframe = force
				state := down.failed(err, s.cfg.Clock.MonotonicMicros())
				if state == protocol.VideoStateProtectedScreen {
					log.Printf("server: protected screen (%v); video not sent until it ends", err)
				} else if down.failing && !captureErrLogged {
					log.Printf("server: capture failed, video not sent: %v", err)
					captureErrLogged = true
				}
				if state != 0 {
					out.send(protocol.VideoState{State: state})
				}
				continue
			}
			captureErrLogged = false
			if down.recovered() {
				force = true
				out.send(protocol.VideoState{State: protocol.VideoStateStreaming})
			}
			item := encodeItem{force: force, configID: g.configID}
			changed := frame.Changed || owed
			if changed || force || !jpegShortcut {
				scaled, err := video.Scale(frame, g.frameW, g.frameH)
				if err != nil {
					needKeyframe, owed = force, changed
					continue
				}
				scaled.Changed = changed
				item.frame = scaled
			} else {
				// Nothing changed on screen and the encoder can reuse the last JPEG:
				// skip scaling and the pixel comparison. The frame keeps the current
				// geometry and capture time so the client's latency stays honest.
				item.frame = video.RawFrame{
					Width: g.frameW, Height: g.frameH, Stride: g.frameW * 4,
					CaptureUS: frame.CaptureUS,
				}
			}
			select {
			case encCh <- item:
				needKeyframe, owed = false, false
			default:
				// The encoder is still busy with the previous frame: drop this one before
				// encoding, and keep what it carried for the next capture.
				needKeyframe, owed = force, changed
			}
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
