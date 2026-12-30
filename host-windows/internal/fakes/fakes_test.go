package fakes_test

import (
	"testing"
	"time"

	"lazy-remote/host-windows/internal/clock"
	"lazy-remote/host-windows/internal/fakes"
	"lazy-remote/host-windows/internal/input"
	"lazy-remote/host-windows/internal/protocol"
	"lazy-remote/host-windows/internal/video"
)

// Compile-time port conformance checks.
var (
	_ clock.Clock    = (*fakes.FakeClock)(nil)
	_ input.Injector = (*fakes.FakeInjector)(nil)
	_ video.Capturer = (*fakes.FakeCapturer)(nil)
	_ video.Encoder  = (*fakes.FakeEncoder)(nil)
)

// TestFakesOperateInMemory verifies SPEC-001 AC-15: simulated clock, injector,
// capturer, and encoder work deterministically without OS side effects.
func TestFakesOperateInMemory(t *testing.T) {
	base := time.Date(2026, 12, 9, 12, 0, 0, 0, time.UTC)
	fc := fakes.NewFakeClock(base)

	ch := fc.After(3 * time.Second)
	fc.Advance(2 * time.Second)
	select {
	case <-ch:
		t.Fatal("timer fired early")
	default:
	}

	fc.Advance(1 * time.Second)
	select {
	case got := <-ch:
		if !got.Equal(base.Add(3 * time.Second)) {
			t.Errorf("timer fired at %v, want %v", got, base.Add(3*time.Second))
		}
	default:
		t.Fatal("timer did not fire after reaching deadline")
	}

	if fc.MonotonicMicros() != 3_000_000 {
		t.Errorf("MonotonicMicros = %d, want 3000000", fc.MonotonicMicros())
	}

	inj := &fakes.FakeInjector{}
	if err := inj.Key(input.KeySpec{VK: 0xA2}, true); err != nil {
		t.Fatalf("Key: %v", err)
	}
	if err := inj.Key(input.KeySpec{VK: 0xA2}, false); err != nil {
		t.Fatalf("Key: %v", err)
	}
	if got := len(inj.Snapshot()); got != 2 {
		t.Errorf("recorded events = %d, want 2", got)
	}

	enc := &fakes.FakeEncoder{CodecID: protocol.CodecJPEG, Payload: []byte{0xFF, 0xD8}}
	data, kf, err := enc.Encode(video.RawFrame{Width: 1920, Height: 1080}, false)
	if err != nil || !kf || len(data) != 2 {
		t.Errorf("FakeEncoder.Encode = (%x, %v, %v)", data, kf, err)
	}
}
