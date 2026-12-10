// Package clock defines the monotonic Clock port used by the host core so timing,
// PIN expiration, IP lockouts, heartbeats, and reconnect windows are testable deterministically.
package clock

import "time"

// Timer represents a stoppable single-shot timer produced by Clock.
type Timer interface {
	C() <-chan time.Time
	Stop() bool
	Reset(d time.Duration) bool
}

// Clock abstracts time queries and timers for deterministic core testing.
type Clock interface {
	Now() time.Time
	MonotonicMicros() uint64
	After(d time.Duration) <-chan time.Time
	NewTimer(d time.Duration) Timer
}

// RealClock implements Clock backed by the standard Go time package.
type RealClock struct {
	origin time.Time
}

// NewRealClock creates a RealClock anchored to the current monotonic instant.
func NewRealClock() *RealClock {
	return &RealClock{origin: time.Now()}
}

// Now returns the current time.
func (c *RealClock) Now() time.Time {
	return time.Now()
}

// MonotonicMicros returns elapsed microseconds since the clock was created,
// derived strictly from Go's monotonic clock reading.
func (c *RealClock) MonotonicMicros() uint64 {
	elapsed := time.Since(c.origin)
	if elapsed < 0 {
		return 0
	}
	return uint64(elapsed / time.Microsecond)
}

// After waits for duration d and then sends the current time on the returned channel.
func (c *RealClock) After(d time.Duration) <-chan time.Time {
	return time.After(d)
}

// NewTimer creates a standard time.Timer wrapped in Timer.
func (c *RealClock) NewTimer(d time.Duration) Timer {
	return &realTimer{t: time.NewTimer(d)}
}

type realTimer struct {
	t *time.Timer
}

func (rt *realTimer) C() <-chan time.Time        { return rt.t.C }
func (rt *realTimer) Stop() bool                 { return rt.t.Stop() }
func (rt *realTimer) Reset(d time.Duration) bool { return rt.t.Reset(d) }
