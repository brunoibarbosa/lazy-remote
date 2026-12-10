//go:build windows

// Package gdi provides the Windows GDI BitBlt screen capture adapter behind video.Capturer.
package gdi

import (
	"errors"

	"lazy-remote/host-windows/internal/video"
)

// ErrNotImplemented indicates the GDI capture adapter is pending implementation.
var ErrNotImplemented = errors.New("gdi: capture adapter not yet implemented")

// Capturer implements video.Capturer using Windows GDI APIs.
type Capturer struct{}

// New returns a new GDI Capturer instance.
func New() *Capturer {
	return &Capturer{}
}

// Capture captures one desktop frame.
func (*Capturer) Capture() (video.RawFrame, error) {
	return video.RawFrame{}, ErrNotImplemented
}

// DesktopSize returns the primary monitor physical pixel dimensions.
func (*Capturer) DesktopSize() (int, int, error) {
	return 0, 0, ErrNotImplemented
}

// Cursor returns the current cursor position and visibility.
func (*Capturer) Cursor() (video.CursorState, error) {
	return video.CursorState{}, ErrNotImplemented
}

// Close releases capture resources.
func (*Capturer) Close() error {
	return nil
}
