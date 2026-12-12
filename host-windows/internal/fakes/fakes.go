// Package fakes provides in-memory simulated implementations of host core ports
// for automated tests, without touching real OS input, display capture, or network sockets.
package fakes

import (
	"sync"
	"time"

	"lazy-remote/host-windows/internal/clock"
	"lazy-remote/host-windows/internal/protocol"
	"lazy-remote/host-windows/internal/video"
)

// FakeClock is a manually controlled monotonic clock for deterministic tests.
type FakeClock struct {
	mu      sync.Mutex
	now     time.Time
	elapsed time.Duration
	timers  []*fakeTimer
}

// NewFakeClock creates a FakeClock starting at the given base time.
func NewFakeClock(base time.Time) *FakeClock {
	return &FakeClock{now: base}
}

// Now returns the simulated current time.
func (c *FakeClock) Now() time.Time {
	c.mu.Lock()
	defer c.mu.Unlock()
	return c.now.Add(c.elapsed)
}

// MonotonicMicros returns the simulated monotonic elapsed microseconds.
func (c *FakeClock) MonotonicMicros() uint64 {
	c.mu.Lock()
	defer c.mu.Unlock()
	if c.elapsed < 0 {
		return 0
	}
	return uint64(c.elapsed / time.Microsecond)
}

// Advance moves the simulated clock forward by d and fires any expired timers.
func (c *FakeClock) Advance(d time.Duration) {
	c.mu.Lock()
	c.elapsed += d
	current := c.now.Add(c.elapsed)
	var ready []*fakeTimer
	for _, t := range c.timers {
		if t.active && !t.deadline.After(current) {
			t.active = false
			ready = append(ready, t)
		}
	}
	c.mu.Unlock()

	for _, t := range ready {
		select {
		case t.ch <- current:
		default:
		}
	}
}

// After returns a channel that fires when the simulated clock advances by d.
func (c *FakeClock) After(d time.Duration) <-chan time.Time {
	return c.NewTimer(d).C()
}

// NewTimer creates a simulated timer scheduled relative to the current simulated time.
func (c *FakeClock) NewTimer(d time.Duration) clock.Timer {
	c.mu.Lock()
	defer c.mu.Unlock()
	t := &fakeTimer{
		clock:    c,
		ch:       make(chan time.Time, 1),
		deadline: c.now.Add(c.elapsed).Add(d),
		active:   true,
	}
	c.timers = append(c.timers, t)
	return t
}

type fakeTimer struct {
	clock    *FakeClock
	ch       chan time.Time
	deadline time.Time
	active   bool
}

func (t *fakeTimer) C() <-chan time.Time { return t.ch }

func (t *fakeTimer) Stop() bool {
	t.clock.mu.Lock()
	defer t.clock.mu.Unlock()
	wasActive := t.active
	t.active = false
	return wasActive
}

func (t *fakeTimer) Reset(d time.Duration) bool {
	t.clock.mu.Lock()
	defer t.clock.mu.Unlock()
	wasActive := t.active
	t.deadline = t.clock.now.Add(t.clock.elapsed).Add(d)
	t.active = true
	return wasActive
}

// RecordedInputEvent captures one simulated call made to FakeInjector.
type RecordedInputEvent struct {
	Kind     string
	X        int
	Y        int
	Button   protocol.MouseButtonCode
	Axis     protocol.WheelAxis
	Delta    int16
	VK       uint16
	Extended bool
	Pressed  bool
	Unicode  uint16
}

// FakeInjector records all injection calls in memory without touching the OS.
type FakeInjector struct {
	mu     sync.Mutex
	Events []RecordedInputEvent
}

// MoveAbsolute records an absolute pointer move in desktop pixels.
func (f *FakeInjector) MoveAbsolute(x, y int) error {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.Events = append(f.Events, RecordedInputEvent{Kind: "move_abs", X: x, Y: y})
	return nil
}

// MouseButton records a mouse button press or release.
func (f *FakeInjector) MouseButton(button protocol.MouseButtonCode, pressed bool) error {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.Events = append(f.Events, RecordedInputEvent{Kind: "mouse_button", Button: button, Pressed: pressed})
	return nil
}

// MouseWheel records a scroll wheel event.
func (f *FakeInjector) MouseWheel(axis protocol.WheelAxis, delta int16) error {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.Events = append(f.Events, RecordedInputEvent{Kind: "mouse_wheel", Axis: axis, Delta: delta})
	return nil
}

// Key records a virtual-key press or release.
func (f *FakeInjector) Key(vk uint16, extended bool, pressed bool) error {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.Events = append(f.Events, RecordedInputEvent{Kind: "key", VK: vk, Extended: extended, Pressed: pressed})
	return nil
}

// Unicode records a UTF-16 code unit injection.
func (f *FakeInjector) Unicode(utf16Unit uint16) error {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.Events = append(f.Events, RecordedInputEvent{Kind: "unicode", Unicode: utf16Unit})
	return nil
}

// Snapshot returns a copy of all recorded events.
func (f *FakeInjector) Snapshot() []RecordedInputEvent {
	f.mu.Lock()
	defer f.mu.Unlock()
	cp := make([]RecordedInputEvent, len(f.Events))
	copy(cp, f.Events)
	return cp
}

// FakeCapturer returns preconfigured frames and cursor states in memory.
type FakeCapturer struct {
	mu          sync.Mutex
	Width       int
	Height      int
	Frame       video.RawFrame
	CursorState video.CursorState
	CaptureErr  error
	Closed      bool
}

// Capture returns the configured synthetic frame or error.
func (c *FakeCapturer) Capture() (video.RawFrame, error) {
	c.mu.Lock()
	defer c.mu.Unlock()
	if c.CaptureErr != nil {
		return video.RawFrame{}, c.CaptureErr
	}
	return c.Frame, nil
}

// DesktopSize returns the configured synthetic desktop dimensions.
func (c *FakeCapturer) DesktopSize() (int, int, error) {
	return c.Width, c.Height, nil
}

// Cursor returns the configured synthetic cursor state.
func (c *FakeCapturer) Cursor() (video.CursorState, error) {
	c.mu.Lock()
	defer c.mu.Unlock()
	return c.CursorState, nil
}

// SetCursor changes the synthetic cursor state while a pipeline is running.
func (c *FakeCapturer) SetCursor(state video.CursorState) {
	c.mu.Lock()
	c.CursorState = state
	c.mu.Unlock()
}

// Close marks the fake capturer closed.
func (c *FakeCapturer) Close() error {
	c.Closed = true
	return nil
}

// FakeEncoder encodes frames into deterministic synthetic bytes in memory.
type FakeEncoder struct {
	CodecID protocol.Codec
	Payload []byte
	Err     error
	Calls   int
	Closed  bool
}

// Codec returns the configured codec identifier.
func (e *FakeEncoder) Codec() protocol.Codec { return e.CodecID }

// Encode records the call and returns synthetic encoded bytes.
func (e *FakeEncoder) Encode(_ video.RawFrame, forceKeyframe bool) ([]byte, bool, error) {
	e.Calls++
	if e.Err != nil {
		return nil, false, e.Err
	}
	out := make([]byte, len(e.Payload))
	copy(out, e.Payload)
	isKF := forceKeyframe || e.CodecID == protocol.CodecJPEG
	return out, isKF, nil
}

// Close marks the fake encoder closed.
func (e *FakeEncoder) Close() error {
	e.Closed = true
	return nil
}
