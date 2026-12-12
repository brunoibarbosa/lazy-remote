//go:build windows

// Package sendinput provides the real Windows SendInput adapter behind input.Injector.
// Only cmd/lazyremote-host may import this package; automated tests must never import it.
package sendinput

import (
	"fmt"
	"syscall"
	"unsafe"

	"lazy-remote/host-windows/internal/input"
	"lazy-remote/host-windows/internal/protocol"
)

var (
	user32               = syscall.NewLazyDLL("user32.dll")
	procSendInput        = user32.NewProc("SendInput")
	procGetSystemMetrics = user32.NewProc("GetSystemMetrics")
)

const (
	inputMouse    = 0
	inputKeyboard = 1

	mouseMove     = 0x0001
	mouseAbsolute = 0x8000
	mouseVirtual  = 0x4000 // MOUSEEVENTF_VIRTUALDESK

	smCXScreen        = 0
	smCYScreen        = 1
	smXVirtualScreen  = 76
	smYVirtualScreen  = 77
	smCXVirtualScreen = 78
	smCYVirtualScreen = 79
	mouseLeftDown     = 0x0002
	mouseLeftUp       = 0x0004
	mouseRightDn      = 0x0008
	mouseRightUp      = 0x0010
	mouseMiddleDn     = 0x0020
	mouseMiddleUp     = 0x0040
	mouseWheel        = 0x0800
	mouseHWheel       = 0x0100

	keyExtended = 0x0001
	keyUp       = 0x0002
	keyUnicode  = 0x0004
)

type mouseInput struct {
	dx, dy      int32
	mouseData   uint32
	dwFlags     uint32
	time        uint32
	dwExtraInfo uintptr
}

type keybdInput struct {
	wVk         uint16
	wScan       uint16
	dwFlags     uint32
	time        uint32
	dwExtraInfo uintptr
}

// winInput mirrors the Windows INPUT structure. The union is stored as raw bytes
// so both MOUSEINPUT and KEYBDINPUT fit without Go alignment surprises.
type winInput struct {
	typ  uint32
	_    uint32
	data [32]byte
}

// Injector implements input.Injector using Windows SendInput APIs.
type Injector struct{}

// New returns a new Windows SendInput Injector instance.
func New() *Injector {
	return &Injector{}
}

func send(in winInput) error {
	n, _, err := procSendInput.Call(1, uintptr(unsafe.Pointer(&in)), unsafe.Sizeof(in))
	if n != 1 {
		return fmt.Errorf("sendinput: SendInput inserted %d events: %w", n, err)
	}
	return nil
}

func mouseEvent(flags uint32, dx, dy int32, data uint32) winInput {
	in := winInput{typ: inputMouse}
	mi := (*mouseInput)(unsafe.Pointer(&in.data[0]))
	*mi = mouseInput{dx: dx, dy: dy, mouseData: data, dwFlags: flags}
	return in
}

func keyEvent(vk, scan uint16, flags uint32) winInput {
	in := winInput{typ: inputKeyboard}
	ki := (*keybdInput)(unsafe.Pointer(&in.data[0]))
	*ki = keybdInput{wVk: vk, wScan: scan, dwFlags: flags}
	return in
}

func metric(index uintptr) int {
	v, _, _ := procGetSystemMetrics.Call(index)
	return int(int32(v))
}

// MoveAbsolute injects a pointer movement to a pixel of the virtual desktop (origin at
// the top-left of the primary monitor, negative on monitors to its left or above). The
// pixel is normalized once, directly over the virtual desktop that SendInput
// addresses with MOUSEEVENTF_VIRTUALDESK (SPEC-004). Multi-monitor behaviour is
// confirmed only by validation on the real desktop (SPEC-003 AC-15).
func (*Injector) MoveAbsolute(px, py int) error {
	vw, vh := metric(smCXVirtualScreen), metric(smCYVirtualScreen)
	if vw <= 0 || vh <= 0 {
		return fmt.Errorf("sendinput: screen metrics unavailable")
	}
	x := input.VirtualDeskNormalize(px, metric(smXVirtualScreen), vw)
	y := input.VirtualDeskNormalize(py, metric(smYVirtualScreen), vh)
	return send(mouseEvent(mouseMove|mouseAbsolute|mouseVirtual, x, y, 0))
}

// MouseButton injects a mouse button press or release.
func (*Injector) MouseButton(button protocol.MouseButtonCode, pressed bool) error {
	var down, up uint32
	switch button {
	case protocol.MouseButtonLeft:
		down, up = mouseLeftDown, mouseLeftUp
	case protocol.MouseButtonRight:
		down, up = mouseRightDn, mouseRightUp
	case protocol.MouseButtonMiddle:
		down, up = mouseMiddleDn, mouseMiddleUp
	default:
		return fmt.Errorf("sendinput: invalid button %d", button)
	}
	flag := up
	if pressed {
		flag = down
	}
	return send(mouseEvent(flag, 0, 0, 0))
}

// MouseWheel injects a vertical or horizontal wheel event. The protocol delta is
// already in 1/120 notch units, the unit Windows expects.
func (*Injector) MouseWheel(axis protocol.WheelAxis, delta int16) error {
	flag := uint32(mouseWheel)
	if axis == protocol.WheelAxisHorizontal {
		flag = mouseHWheel
	}
	return send(mouseEvent(flag, 0, 0, uint32(int32(delta))))
}

// Key injects a virtual-key press or release.
func (*Injector) Key(vk uint16, extended bool, pressed bool) error {
	var flags uint32
	if extended {
		flags |= keyExtended
	}
	if !pressed {
		flags |= keyUp
	}
	return send(keyEvent(vk, 0, flags))
}

// Unicode injects a UTF-16 code unit via KEYEVENTF_UNICODE (down then up).
func (*Injector) Unicode(utf16Unit uint16) error {
	if err := send(keyEvent(0, utf16Unit, keyUnicode)); err != nil {
		return err
	}
	return send(keyEvent(0, utf16Unit, keyUnicode|keyUp))
}
