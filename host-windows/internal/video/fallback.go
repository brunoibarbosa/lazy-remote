package video

import (
	"errors"
	"fmt"
	"sync"
)

// Fallback implements Capturer over two capturers: Primary and, when Primary
// fails for a reason other than a protected screen, Secondary
// (docs/specs/SPEC-003-screen-streaming.md, "Erros": GDI for the region when a
// DXGI duplication cannot be created). A protected screen is returned as is: no
// capture can read the secure desktop, and the server turns it into
// VideoState(3) instead of a frame.
type Fallback struct {
	Primary   Capturer
	Secondary Capturer
	// OnFallback, when set, is called once per fallback episode with the
	// primary's error, when Secondary starts being used. The next successful
	// Primary capture ends the episode.
	OnFallback func(error)
	// OnRecovery, when set, is called once when Primary captures again after an episode that OnFallback announced. Like
	// OnFallback, it is called inside Capture: it returns at once and does not call back into the Fallback.
	OnRecovery func()

	mu      sync.Mutex
	falling bool
}

// Capture returns Primary's frame or, on failure, Secondary's frame of the same
// region.
func (f *Fallback) Capture(region Rect) (RawFrame, error) {
	f.mu.Lock()
	defer f.mu.Unlock()
	frame, err := f.Primary.Capture(region)
	if err == nil {
		if f.falling && f.OnRecovery != nil {
			f.OnRecovery()
		}
		f.falling = false
		return frame, nil
	}
	if errors.Is(err, ErrProtectedScreen) {
		return RawFrame{}, err
	}
	frame, compatErr := f.Secondary.Capture(region)
	if compatErr != nil {
		return RawFrame{}, fmt.Errorf("video: compatibility capture failed after %v: %w", err, compatErr)
	}
	if !f.falling {
		f.falling = true
		if f.OnFallback != nil {
			f.OnFallback(err)
		}
	}
	return frame, nil
}

// Cursor returns the cursor from Primary, or from Secondary when Primary cannot
// read it.
func (f *Fallback) Cursor() (CursorState, error) {
	cursor, err := f.Primary.Cursor()
	if err == nil {
		return cursor, nil
	}
	return f.Secondary.Cursor()
}

// Close closes both capturers.
func (f *Fallback) Close() error {
	return errors.Join(f.Primary.Close(), f.Secondary.Close())
}
