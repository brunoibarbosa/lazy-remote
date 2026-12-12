// Package input defines the Injector port and closed protocol key table used
// to validate and map remote mouse and keyboard events (docs/specs/SPEC-004-touch-cursor-control.md,
// docs/specs/SPEC-005-virtual-keyboard.md).
package input

import "lazy-remote/host-windows/internal/protocol"

// Injector abstracts OS-level mouse and keyboard injection.
// Only the executable binary may wire the real Windows SendInput implementation;
// automated tests must use simulated implementations.
type Injector interface {
	// MoveAbsolute moves the pointer to a pixel of the virtual desktop (physical
	// pixels, the origin is the top-left corner of the primary monitor and may be
	// negative on other monitors). The adapter normalizes it over the whole virtual
	// desktop with MOUSEEVENTF_VIRTUALDESK (docs/specs/SPEC-004).
	MoveAbsolute(x, y int) error
	MouseButton(button protocol.MouseButtonCode, pressed bool) error
	MouseWheel(axis protocol.WheelAxis, delta int16) error
	Key(vk uint16, extended bool, pressed bool) error
	Unicode(utf16Unit uint16) error
}

// KeySpec maps a closed protocol key code to its documented Windows virtual-key code
// and whether KEYEVENTF_EXTENDEDKEY is required.
type KeySpec struct {
	VK       uint16
	Extended bool
}

// Closed protocol key codes shared with the Android client.
const (
	KeyCtrl      uint16 = 0x0001
	KeyAlt       uint16 = 0x0002
	KeyShift     uint16 = 0x0003
	KeyWin       uint16 = 0x0004
	KeyEsc       uint16 = 0x0010
	KeyTab       uint16 = 0x0011
	KeyBackspace uint16 = 0x0012
	KeyEnter     uint16 = 0x0013
	KeyDel       uint16 = 0x0014
	KeyUp        uint16 = 0x0015
	KeyDown      uint16 = 0x0016
	KeyLeft      uint16 = 0x0017
	KeyRight     uint16 = 0x0018
	KeySpace     uint16 = 0x0020
)

var fixedKeyTable = map[uint16]KeySpec{
	KeyCtrl:      {VK: 0xA2, Extended: false}, // VK_LCONTROL
	KeyAlt:       {VK: 0xA4, Extended: false}, // VK_LMENU
	KeyShift:     {VK: 0xA0, Extended: false}, // VK_LSHIFT
	KeyWin:       {VK: 0x5B, Extended: true},  // VK_LWIN
	KeyEsc:       {VK: 0x1B, Extended: false}, // VK_ESCAPE
	KeyTab:       {VK: 0x09, Extended: false}, // VK_TAB
	KeyBackspace: {VK: 0x08, Extended: false}, // VK_BACK
	KeyEnter:     {VK: 0x0D, Extended: false}, // VK_RETURN
	KeyDel:       {VK: 0x2E, Extended: true},  // VK_DELETE
	KeyUp:        {VK: 0x26, Extended: true},  // VK_UP
	KeyDown:      {VK: 0x28, Extended: true},  // VK_DOWN
	KeyLeft:      {VK: 0x25, Extended: true},  // VK_LEFT
	KeyRight:     {VK: 0x27, Extended: true},  // VK_RIGHT
	KeySpace:     {VK: 0x20, Extended: false}, // VK_SPACE
}

// LookupKey resolves a protocol key code into its Windows virtual-key mapping.
// Returns ok=false for any code outside the closed protocol table.
func LookupKey(code uint16) (KeySpec, bool) {
	if spec, ok := fixedKeyTable[code]; ok {
		return spec, true
	}
	if code >= 0x0030 && code <= 0x0039 {
		return KeySpec{VK: code, Extended: false}, true // 0-9
	}
	if code >= 0x0041 && code <= 0x005A {
		return KeySpec{VK: code, Extended: false}, true // A-Z
	}
	if code >= 0x0070 && code <= 0x007B {
		return KeySpec{VK: code, Extended: false}, true // F1-F12
	}
	return KeySpec{}, false
}
