//go:build windows

// Package sendinput provides the real Windows SendInput adapter behind input.Injector.
// Only cmd/lazyremote-host may import this package; automated tests must never import it.
package sendinput

import (
	"errors"

	"lazy-remote/host-windows/internal/protocol"
)

// ErrNotImplemented indicates the SendInput adapter is pending implementation.
var ErrNotImplemented = errors.New("sendinput: injector adapter not yet implemented")

// Injector implements input.Injector using Windows SendInput APIs.
type Injector struct{}

// New returns a new Windows SendInput Injector instance.
func New() *Injector {
	return &Injector{}
}

// MoveAbsolute injects a normalized absolute pointer movement.
func (*Injector) MoveAbsolute(_, _ int32) error {
	return ErrNotImplemented
}

// MouseButton injects a mouse button press or release.
func (*Injector) MouseButton(_ protocol.MouseButtonCode, _ bool) error {
	return ErrNotImplemented
}

// MouseWheel injects a vertical or horizontal wheel scroll event.
func (*Injector) MouseWheel(_ protocol.WheelAxis, _ int16) error {
	return ErrNotImplemented
}

// Key injects a virtual-key press or release.
func (*Injector) Key(_ uint16, _ bool, _ bool) error {
	return ErrNotImplemented
}

// Unicode injects a UTF-16 code unit via KEYEVENTF_UNICODE.
func (*Injector) Unicode(_ uint16) error {
	return ErrNotImplemented
}
