package clock_test

import (
	"testing"
	"time"

	"lazy-remote/host-windows/internal/clock"
)

// Compile-time check that RealClock satisfies Clock.
var _ clock.Clock = (*clock.RealClock)(nil)

func TestRealClockMonotonicNonDecreasing(t *testing.T) {
	rc := clock.NewRealClock()
	t1 := rc.MonotonicMicros()
	t2 := rc.MonotonicMicros()
	if t2 < t1 {
		t.Errorf("MonotonicMicros decreased: t1=%d t2=%d", t1, t2)
	}

	tm := rc.NewTimer(5 * time.Millisecond)
	defer tm.Stop()
	if !tm.Stop() {
		// Timer may have already fired on a busy host; that is acceptable.
		select {
		case <-tm.C():
		default:
		}
	}
}
