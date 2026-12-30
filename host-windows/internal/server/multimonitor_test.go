package server

import (
	"errors"
	"testing"
	"time"

	"lazy-remote/host-windows/internal/fakes"
	"lazy-remote/host-windows/internal/protocol"
	"lazy-remote/host-windows/internal/video"
)

// Reference layouts of docs/specs/SPEC-003 (Cenários 7 a 9).
var (
	// dualLayout: two 1920x1080 monitors side by side, primary on the left.
	dualLayout = video.Layout{
		Virtual: video.Rect{X: 0, Y: 0, W: 3840, H: 1080},
		Monitors: []video.Monitor{
			{Index: 1, Bounds: video.Rect{X: 0, Y: 0, W: 1920, H: 1080}, ScalePercent: 100, Primary: true},
			{Index: 2, Bounds: video.Rect{X: 1920, Y: 0, W: 1920, H: 1080}, ScalePercent: 100},
		},
	}
	// leftLayout: the second monitor lies to the left of the primary one (negative origin).
	leftLayout = video.Layout{
		Virtual: video.Rect{X: -1920, Y: 0, W: 3840, H: 1080},
		Monitors: []video.Monitor{
			{Index: 1, Bounds: video.Rect{X: 0, Y: 0, W: 1920, H: 1080}, ScalePercent: 100, Primary: true},
			{Index: 2, Bounds: video.Rect{X: -1920, Y: 0, W: 1920, H: 1080}, ScalePercent: 150},
		},
	}
)

// forcedEncoder reports a keyframe exactly when one was forced.
type forcedEncoder struct {
	fakes.FakeEncoder
}

func (*forcedEncoder) Encode(_ video.RawFrame, force bool) ([]byte, bool, error) {
	return []byte{1}, force, nil
}

// multiHost is a video host over layout, with its fakes exposed.
type multiHost struct {
	host
	displays *fakes.FakeDisplays
	capturer *fakes.FakeCapturer
	clock    *fakes.FakeClock
	encoder  *forcedEncoder
}

func newMultiHost(t *testing.T, layout video.Layout) multiHost {
	t.Helper()
	h, _ := newVideoHost(t, layout.Virtual.W, layout.Virtual.H, 64, 64)
	displays := fakes.NewFakeDisplays(layout)
	enc := &forcedEncoder{FakeEncoder: fakes.FakeEncoder{CodecID: protocol.CodecJPEG}}
	h.srv.cfg.Displays = displays
	h.srv.cfg.Encoder = enc
	return multiHost{
		host:     h,
		displays: displays,
		capturer: h.srv.cfg.Capturer.(*fakes.FakeCapturer),
		clock:    h.srv.cfg.Clock.(*fakes.FakeClock),
		encoder:  enc,
	}
}

// tick fires one layout interval: a frame tick that also re-reads the display layout. The pause lets the work of the
// previous tick end.
func (m multiHost) tick() {
	settle(m.clock)
	m.clock.Advance(layoutInterval)
}

// settle waits until the capture loop has armed its timer, and then a little more for the encoder. A timer armed only
// after the clock moves would never fire.
func settle(c *fakes.FakeClock) {
	for deadline := time.Now().Add(2 * time.Second); !c.Due(frameInterval) && time.Now().Before(deadline); {
		time.Sleep(time.Millisecond)
	}
	time.Sleep(20 * time.Millisecond)
}

// nextFrame reads up to the next frame of a configuration. The clock goes on meanwhile, because the host captures
// nothing while an older frame waits to be sent.
func (m multiHost) nextFrame(p *peer, config uint32) protocol.VideoFrame {
	p.t.Helper()
	stop := pumpClock(m.clock, frameInterval)
	defer stop()
	return p.readUntil(func(msg protocol.Message) bool {
		f, ok := msg.(protocol.VideoFrame)
		return ok && f.ConfigID == config
	}).(protocol.VideoFrame)
}

// readUntil reads and discards cursor, video and video-state traffic until pick accepts a message.
func (p *peer) readUntil(pick func(protocol.Message) bool) protocol.Message {
	p.t.Helper()
	for range 40 {
		msg := p.read()
		if pick(msg) {
			return msg
		}
	}
	p.t.Fatal("expected message never arrived")
	return nil
}

func (p *peer) monitorList() protocol.MonitorList {
	p.t.Helper()
	return p.readUntil(func(m protocol.Message) bool { _, ok := m.(protocol.MonitorList); return ok }).(protocol.MonitorList)
}

func (p *peer) nextStreamConfig() protocol.StreamConfig {
	p.t.Helper()
	return p.readUntil(func(m protocol.Message) bool { _, ok := m.(protocol.StreamConfig); return ok }).(protocol.StreamConfig)
}

// expectNoConfigTraffic fails when the host sends a MonitorList or StreamConfig within a short while.
func (p *peer) expectNoConfigTraffic() {
	p.t.Helper()
	for {
		_ = p.conn.SetReadDeadline(time.Now().Add(200 * time.Millisecond))
		msg, err := protocol.ReadMessage(p.conn)
		if err != nil {
			return
		}
		switch msg.(type) {
		case protocol.MonitorList, protocol.StreamConfig:
			p.t.Fatalf("unexpected %T", msg)
		}
	}
}

// SPEC-001 "Sequência" and SPEC-003 Cenário 7: MonitorList, then StreamConfig of the composite.
func TestSessionStartAnnouncesMonitorListThenCompositeConfig(t *testing.T) {
	m := newMultiHost(t, dualLayout)
	p := connect(t, m.srv)
	p.authenticate(m.pin)

	list, ok := p.read().(protocol.MonitorList)
	if !ok {
		t.Fatal("expected MonitorList right after SessionAccepted")
	}
	want := dualLayout.MonitorList(protocol.SourceComposite)
	if list.Source != 0 || list.VirtualW != 3840 || list.VirtualH != 1080 || len(list.Monitors) != 2 ||
		list.Monitors[1] != want.Monitors[1] {
		t.Fatalf("list = %+v", list)
	}
	config, ok := p.read().(protocol.StreamConfig)
	if !ok || config.DesktopW != 3840 || config.DesktopH != 1080 || config.FrameW != 1920 || config.FrameH != 540 {
		t.Fatalf("config = %+v", config)
	}
}

// SPEC-003 AC-19 and AC-4, SPEC-001 AC-17: a valid, different selection restarts the stream.
func TestMonitorSelectSwitchesRegionAndForcesKeyframe(t *testing.T) {
	m := newMultiHost(t, dualLayout)
	p := connect(t, m.srv)
	p.authenticate(m.pin)
	first := p.nextStreamConfig()
	m.tick()
	m.nextFrame(p, first.ConfigID) // the keyframe that starts the stream

	p.send(protocol.MonitorSelect{Source: 2})
	m.tick()
	list := p.monitorList()
	if list.Source != 2 {
		t.Fatalf("list source = %d, want 2", list.Source)
	}
	config := p.nextStreamConfig()
	if config.ConfigID == first.ConfigID || config.DesktopW != 1920 || config.DesktopH != 1080 ||
		config.FrameW != 1920 || config.FrameH != 1080 {
		t.Fatalf("config = %+v (first %+v)", config, first)
	}

	// The frame of the new configuration is a keyframe, captured from monitor 2.
	if frame := m.nextFrame(p, config.ConfigID); !frame.Keyframe {
		t.Fatal("first frame after MonitorSelect is not a keyframe")
	}
	regions := m.capturer.Regions()
	if got, want := regions[len(regions)-1], dualLayout.Monitors[1].Bounds; got != want {
		t.Fatalf("captured region = %+v, want %+v", got, want)
	}

	// MonitorSelect carries no seq: the next input event is still seq 1, with the new config.
	p.send(protocol.MouseMoveAbsolute{Seq: 1, ConfigID: config.ConfigID, X: 960, Y: 540})
	p.readUntil(func(msg protocol.Message) bool { _, ok := msg.(protocol.InputAck); return ok })
	want := fakes.RecordedInputEvent{Kind: "move_abs", X: 1920 + 960, Y: 540}
	if events := m.inj.Snapshot(); len(events) != 1 || events[0] != want {
		t.Fatalf("events = %+v, want %+v", events, want)
	}
}

// SPEC-003 AC-11: nothing was sent behind the protected screen, so the video comes back with a keyframe.
func TestVideoComesBackFromAProtectedScreenWithAKeyframe(t *testing.T) {
	m := newMultiHost(t, dualLayout)
	m.encoder.CodecID = protocol.CodecH264 // only forced frames are keyframes
	p := connect(t, m.srv)
	p.authenticate(m.pin)
	config := p.nextStreamConfig().ConfigID
	m.nextFrame(p, config) // the keyframe that starts the stream
	if m.nextFrame(p, config).Keyframe {
		t.Fatal("the second frame is a keyframe, so this test proves nothing")
	}

	defer pumpClock(m.clock, frameInterval)()
	wait := func(want protocol.VideoStateCode) {
		t.Helper()
		p.readUntil(func(msg protocol.Message) bool {
			state, ok := msg.(protocol.VideoState)
			return ok && state.State == want
		})
	}
	m.capturer.SetCaptureErr(video.ErrProtectedScreen)
	wait(protocol.VideoStateProtectedScreen)
	m.capturer.SetCaptureErr(nil)
	wait(protocol.VideoStateStreaming)
	p.readUntil(func(msg protocol.Message) bool {
		frame, ok := msg.(protocol.VideoFrame)
		return ok && frame.Keyframe
	})
}

// SPEC-001 AC-17, SPEC-003 AC-19 and AC-25: same source is inert; an unknown index resends the list only.
func TestMonitorSelectSameOrUnknownKeepsSource(t *testing.T) {
	m := newMultiHost(t, dualLayout)
	p := connect(t, m.srv)
	p.authenticate(m.pin)
	p.nextStreamConfig()

	p.send(protocol.MonitorSelect{Source: 0})
	m.tick()
	p.expectNoConfigTraffic()

	p.send(protocol.MonitorSelect{Source: 5})
	m.tick()
	if list := p.monitorList(); list.Source != 0 || len(list.Monitors) != 2 {
		t.Fatalf("list after stale select = %+v", list)
	}
	m.tick()
	p.expectNoConfigTraffic()

	// The session survived: input still goes through.
	p.send(protocol.ReleaseAll{Seq: 1})
	p.readUntil(func(msg protocol.Message) bool { _, ok := msg.(protocol.InputAck); return ok })
}

// SPEC-003 AC-10: while paused the selection is refused and the effective source is announced.
func TestMonitorSelectWhilePausedIsRefused(t *testing.T) {
	m := newMultiHost(t, dualLayout)
	p := connect(t, m.srv)
	p.authenticate(m.pin)
	p.nextStreamConfig()

	p.send(protocol.VideoPause{})
	m.tick()
	p.readUntil(func(msg protocol.Message) bool {
		s, ok := msg.(protocol.VideoState)
		return ok && s.State == protocol.VideoStatePaused
	})
	p.send(protocol.MonitorSelect{Source: 2})
	m.tick()
	if list := p.monitorList(); list.Source != 0 {
		t.Fatalf("list source = %d, want the unchanged composite", list.Source)
	}
	p.expectNoConfigTraffic()
}

// SPEC-003 AC-24 and Cenário 12: the shown monitor disappears, the host falls back to the composite.
func TestDisconnectedMonitorFallsBackToComposite(t *testing.T) {
	m := newMultiHost(t, dualLayout)
	p := connect(t, m.srv)
	p.authenticate(m.pin)
	p.nextStreamConfig()
	p.send(protocol.MonitorSelect{Source: 2})
	m.tick()
	selected := p.nextStreamConfig()

	m.displays.SetLayout(singleLayout(1920, 1080))
	m.tick()
	list := p.monitorList()
	if list.Source != 0 || len(list.Monitors) != 1 || list.VirtualW != 1920 {
		t.Fatalf("list after disconnect = %+v", list)
	}
	config := p.nextStreamConfig()
	if config.ConfigID == selected.ConfigID || config.DesktopW != 1920 || config.DesktopH != 1080 {
		t.Fatalf("config after disconnect = %+v", config)
	}
	if frame := m.nextFrame(p, config.ConfigID); !frame.Keyframe {
		t.Fatal("first frame after the fallback is not a keyframe")
	}
}

// SPEC-003 "se apenas outro monitor mudou, a lista é reenviada sem novo StreamConfig".
func TestOtherMonitorChangeResendsListWithoutStreamConfig(t *testing.T) {
	m := newMultiHost(t, dualLayout)
	p := connect(t, m.srv)
	p.authenticate(m.pin)
	p.nextStreamConfig()
	p.send(protocol.MonitorSelect{Source: 1})
	m.tick()
	p.nextStreamConfig()

	changed := dualLayout
	changed.Monitors = append([]video.Monitor(nil), dualLayout.Monitors...)
	changed.Monitors[1].ScalePercent = 150
	m.displays.SetLayout(changed)
	m.tick()
	if list := p.monitorList(); list.Source != 1 || list.Monitors[1].Scale != 150 {
		t.Fatalf("list = %+v", list)
	}
	p.expectNoConfigTraffic()
}

// SPEC-003 AC-20 with a negative origin: composite and individual input land on the right pixel.
func TestAbsoluteMoveWithNegativeVirtualOrigin(t *testing.T) {
	m := newMultiHost(t, leftLayout)
	p := connect(t, m.srv)
	p.authenticate(m.pin)
	composite := p.nextStreamConfig()
	if composite.DesktopW != 3840 || composite.FrameW != 1920 || composite.FrameH != 540 {
		t.Fatalf("composite = %+v", composite)
	}

	// Frame (0, 0) is the top-left of the virtual desktop; (959, 270) is just left of the origin.
	p.send(protocol.MouseMoveAbsolute{Seq: 1, ConfigID: composite.ConfigID, X: 0, Y: 0})
	p.send(protocol.MouseMoveAbsolute{Seq: 2, ConfigID: composite.ConfigID, X: 959, Y: 270})
	p.send(protocol.MouseMoveAbsolute{Seq: 3, ConfigID: composite.ConfigID, X: 960, Y: 270})
	for range 3 {
		p.readUntil(func(msg protocol.Message) bool { _, ok := msg.(protocol.InputAck); return ok })
	}
	want := []fakes.RecordedInputEvent{
		{Kind: "move_abs", X: -1919, Y: 1},
		{Kind: "move_abs", X: -1, Y: 541},
		{Kind: "move_abs", X: 1, Y: 541},
	}
	if got := m.inj.Snapshot(); len(got) != 3 || got[0] != want[0] || got[1] != want[1] || got[2] != want[2] {
		t.Fatalf("events = %+v, want %+v", got, want)
	}

	// Individual view of monitor 2, at x = -1920.
	p.send(protocol.MonitorSelect{Source: 2})
	m.tick()
	config := p.nextStreamConfig()
	p.send(protocol.MouseMoveAbsolute{Seq: 4, ConfigID: config.ConfigID, X: 0, Y: 0})
	p.readUntil(func(msg protocol.Message) bool {
		a, ok := msg.(protocol.InputAck)
		return ok && a.LastSeq == 4
	})
	got := m.inj.Snapshot()
	if last := got[len(got)-1]; last != (fakes.RecordedInputEvent{Kind: "move_abs", X: -1920, Y: 0}) {
		t.Fatalf("last event = %+v", last)
	}
}

// SPEC-004 AC-7: a relative move starts at the real cursor and is clamped to the virtual desktop.
func TestRelativeMoveCrossesMonitorsAndClamps(t *testing.T) {
	m := newMultiHost(t, leftLayout)
	m.capturer.SetCursor(video.CursorState{X: -1900, Y: 500, Visible: true})
	p := connect(t, m.srv)
	p.authenticate(m.pin)
	p.nextStreamConfig()

	p.send(
		protocol.MouseMoveRelative{Seq: 1, DX: 100, DY: -2},
		protocol.MouseMoveRelative{Seq: 2, DX: -2048, DY: 2000},
	)
	for range 2 {
		p.readUntil(func(msg protocol.Message) bool { _, ok := msg.(protocol.InputAck); return ok })
	}
	got := m.inj.Snapshot()
	if len(got) != 2 || got[0] != (fakes.RecordedInputEvent{Kind: "move_abs", X: -1800, Y: 498}) ||
		got[1] != (fakes.RecordedInputEvent{Kind: "move_abs", X: -1920, Y: 1079}) {
		// The fake cursor does not follow injection, so the second move also starts at (-1900, 500).
		t.Fatalf("events = %+v", got)
	}
}

// SPEC-003 AC-6: the cursor is reported in frame pixels of the shown region, hidden outside it.
func TestCursorMessageFollowsRegion(t *testing.T) {
	composite := geometry{
		configID: 3, frameW: 1920, frameH: 540,
		region: video.Rect{X: -1920, W: 3840, H: 1080},
	}
	cases := []struct {
		name string
		g    geometry
		c    video.CursorState
		want protocol.CursorPosition
	}{
		{"composite left monitor", composite, video.CursorState{X: -1920, Y: 0, Visible: true},
			protocol.CursorPosition{ConfigID: 3, Visible: true}},
		{"composite across the border", composite, video.CursorState{X: 0, Y: 540, Visible: true},
			protocol.CursorPosition{ConfigID: 3, X: 960, Y: 270, Visible: true}},
		{"hidden by windows", composite, video.CursorState{X: 0, Y: 540},
			protocol.CursorPosition{ConfigID: 3}},
		{"individual, cursor on the other monitor",
			geometry{configID: 4, frameW: 1920, frameH: 1080, region: video.Rect{X: 0, W: 1920, H: 1080}},
			video.CursorState{X: -10, Y: 5, Visible: true}, protocol.CursorPosition{ConfigID: 4}},
		{"individual, last pixel",
			geometry{configID: 4, frameW: 960, frameH: 540, region: video.Rect{X: 1920, W: 1920, H: 1080}},
			video.CursorState{X: 3839, Y: 1079, Visible: true}, protocol.CursorPosition{ConfigID: 4, X: 959, Y: 539, Visible: true}},
	}
	for _, tc := range cases {
		if got := cursorMessage(tc.g, tc.c); got != tc.want {
			t.Errorf("%s: got %+v, want %+v", tc.name, got, tc.want)
		}
	}
}

// threeLayout: three 1920x1080 monitors in a row, the primary one in the middle.
func threeLayout(primary int) video.Layout {
	layout := video.Layout{Virtual: video.Rect{X: -1920, W: 5760, H: 1080}}
	xs := []int{-1920, 0, 1920}
	for i, x := range xs {
		layout.Monitors = append(layout.Monitors, video.Monitor{
			Index: i + 1, Bounds: video.Rect{X: x, W: 1920, H: 1080}, ScalePercent: 100, Primary: i == primary,
		})
	}
	return layout
}

// ADR-0008 §9: the shown monitor is followed by rectangle. Removing monitor 2 renumbers monitor 3;
// the host keeps showing the same screen, announcing only the new list.
func TestShownMonitorFollowedByRectangleWhenIndicesShift(t *testing.T) {
	m := newMultiHost(t, threeLayout(1))
	p := connect(t, m.srv)
	p.authenticate(m.pin)
	p.nextStreamConfig()
	p.send(protocol.MonitorSelect{Source: 3})
	m.tick()
	p.nextStreamConfig()

	shifted := video.Layout{
		Virtual: video.Rect{X: -1920, W: 5760, H: 1080},
		Monitors: []video.Monitor{
			{Index: 1, Bounds: video.Rect{X: -1920, W: 1920, H: 1080}, ScalePercent: 100, Primary: true},
			{Index: 2, Bounds: video.Rect{X: 1920, W: 1920, H: 1080}, ScalePercent: 100},
		},
	}
	m.displays.SetLayout(shifted)
	m.tick()
	if list := p.monitorList(); list.Source != 2 || list.Monitors[1].X != 1920 {
		t.Fatalf("list = %+v, want the same screen as source 2", list)
	}
	p.expectNoConfigTraffic()
}

// The shown monitor disappears among three: back to the composite, with a new StreamConfig.
func TestShownMonitorGoneAmongThreeFallsBackToComposite(t *testing.T) {
	m := newMultiHost(t, threeLayout(1))
	p := connect(t, m.srv)
	p.authenticate(m.pin)
	p.nextStreamConfig()
	p.send(protocol.MonitorSelect{Source: 2})
	m.tick()
	selected := p.nextStreamConfig()

	m.displays.SetLayout(video.Layout{
		Virtual: video.Rect{X: -1920, W: 5760, H: 1080},
		Monitors: []video.Monitor{
			{Index: 1, Bounds: video.Rect{X: -1920, W: 1920, H: 1080}, ScalePercent: 100, Primary: true},
			{Index: 2, Bounds: video.Rect{X: 1920, W: 1920, H: 1080}, ScalePercent: 100},
		},
	})
	m.tick()
	if list := p.monitorList(); list.Source != 0 {
		t.Fatalf("list source = %d, want the composite", list.Source)
	}
	if config := p.nextStreamConfig(); config.ConfigID == selected.ConfigID || config.DesktopW != 5760 {
		t.Fatalf("config = %+v", config)
	}
}

// Changing the primary monitor reorders the indices without any disconnection.
func TestPrimaryChangeKeepsShownMonitor(t *testing.T) {
	m := newMultiHost(t, threeLayout(1))
	p := connect(t, m.srv)
	p.authenticate(m.pin)
	p.nextStreamConfig()
	p.send(protocol.MonitorSelect{Source: 3})
	m.tick()
	p.nextStreamConfig()

	// Monitor 3 (x = 1920) becomes the primary: the adapter lists the primary first.
	reordered := video.Layout{
		Virtual: video.Rect{X: -1920, W: 5760, H: 1080},
		Monitors: []video.Monitor{
			{Index: 1, Bounds: video.Rect{X: 1920, W: 1920, H: 1080}, ScalePercent: 100, Primary: true},
			{Index: 2, Bounds: video.Rect{X: -1920, W: 1920, H: 1080}, ScalePercent: 100},
			{Index: 3, Bounds: video.Rect{W: 1920, H: 1080}, ScalePercent: 100},
		},
	}
	m.displays.SetLayout(reordered)
	m.tick()
	if list := p.monitorList(); list.Source != 1 {
		t.Fatalf("list source = %d, want 1 (same screen, new index)", list.Source)
	}
	p.expectNoConfigTraffic()
}

// A failed first reading is retried instead of leaving the session without a stream.
// pumpClock advances the fake clock repeatedly until stop is called, so a capture
// loop that registers its timer late still observes a tick on a slow machine.
func pumpClock(c *fakes.FakeClock, step time.Duration) (stop func()) {
	done, stopped := make(chan struct{}), make(chan struct{})
	go func() {
		defer close(stopped)
		ticker := time.NewTicker(5 * time.Millisecond)
		defer ticker.Stop()
		for {
			select {
			case <-done:
				return
			case <-ticker.C:
				c.Advance(step)
			}
		}
	}()
	return func() {
		close(done)
		<-stopped
	}
}

func TestVideoStartsOnceTheLayoutBecomesAvailable(t *testing.T) {
	m := newMultiHost(t, dualLayout)
	m.displays.SetError(errors.New("no displays"))
	p := connect(t, m.srv)
	p.authenticate(m.pin)
	m.displays.SetError(nil)
	stop := pumpClock(m.clock, layoutInterval)
	defer stop()
	if list := p.monitorList(); len(list.Monitors) != 2 {
		t.Fatalf("list = %+v", list)
	}
	p.nextStreamConfig()
}

// SPEC-003 AC-18/AC-19: in the composite with a negative origin the host announces
// 1920x540 and captures the whole virtual desktop, including the area left of zero.
// A region clipped at (0, 0) would lose the negative monitor and leave the client
// without video.
func TestCompositeCaptureCoversNegativeVirtualOrigin(t *testing.T) {
	m := newMultiHost(t, leftLayout)
	p := connect(t, m.srv)
	p.authenticate(m.pin)
	config := p.nextStreamConfig()
	if config.DesktopW != 3840 || config.DesktopH != 1080 || config.FrameW != 1920 || config.FrameH != 540 {
		t.Fatalf("config = %+v, want 3840x1080 desktop and 1920x540 frame", config)
	}

	m.tick()
	if frame := m.nextFrame(p, config.ConfigID); len(frame.Data) == 0 {
		t.Fatalf("first composite frame = %+v, want data", frame)
	}

	regions := m.capturer.Regions()
	if len(regions) == 0 || regions[0] != leftLayout.Virtual {
		t.Fatalf("captured regions = %+v, want the virtual desktop %+v first", regions, leftLayout.Virtual)
	}
}
