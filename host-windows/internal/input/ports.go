// Package input defines the Injector port and the closed key tables used to validate and map remote mouse and keyboard
// events (docs/specs/SPEC-004-touch-cursor-control.md, docs/specs/SPEC-005-virtual-keyboard.md,
// docs/specs/SPEC-007-physical-keyboard-and-mouse.md).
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
	Key(key KeySpec, pressed bool) error
	Unicode(utf16Unit uint16) error
}

// KeySpec says how Windows is told about a key: by its virtual-key code or, with KEYEVENTF_SCANCODE, by its scan code.
type KeySpec struct {
	// VK is the virtual-key code, or 0 for a key injected by its scan code.
	VK uint16
	// Scan is the scan code without its prefix, or 0 for a key injected by its virtual-key code.
	Scan uint16
	// Extended adds KEYEVENTF_EXTENDEDKEY.
	Extended bool
	// Position is where the key is on the keyboard, in the format of KeyPosition. Two keys with the same position are
	// one key for Windows. It is 0 when the place depends on the keyboard layout.
	Position uint16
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
	KeyCtrl:      {VK: 0xA2, Position: PositionLeftCtrl},                // VK_LCONTROL
	KeyAlt:       {VK: 0xA4, Position: PositionLeftAlt},                 // VK_LMENU
	KeyShift:     {VK: 0xA0, Position: PositionLeftShift},               // VK_LSHIFT
	KeyWin:       {VK: 0x5B, Extended: true, Position: PositionLeftWin}, // VK_LWIN
	KeyEsc:       {VK: 0x1B, Position: 0x0001},                          // VK_ESCAPE
	KeyTab:       {VK: 0x09, Position: 0x000F},                          // VK_TAB
	KeyBackspace: {VK: 0x08, Position: 0x000E},                          // VK_BACK
	KeyEnter:     {VK: 0x0D, Position: 0x001C},                          // VK_RETURN
	KeyDel:       {VK: 0x2E, Extended: true, Position: 0xE053},          // VK_DELETE
	KeyUp:        {VK: 0x26, Extended: true, Position: 0xE048},          // VK_UP
	KeyDown:      {VK: 0x28, Extended: true, Position: 0xE050},          // VK_DOWN
	KeyLeft:      {VK: 0x25, Extended: true, Position: 0xE04B},          // VK_LEFT
	KeyRight:     {VK: 0x27, Extended: true, Position: 0xE04D},          // VK_RIGHT
	KeySpace:     {VK: 0x20, Position: 0x0039},                          // VK_SPACE
}

// LookupKey resolves a protocol key code into its Windows virtual-key mapping.
// Returns ok=false for any code outside the closed protocol table.
func LookupKey(code uint16) (KeySpec, bool) {
	if spec, ok := fixedKeyTable[code]; ok {
		return spec, true
	}
	switch {
	case code >= 0x0030 && code <= 0x0039, code >= 0x0041 && code <= 0x005A: // 0-9, A-Z
		return KeySpec{VK: code}, true
	case code >= 0x0070 && code <= 0x0079: // F1-F10
		return KeySpec{VK: code, Position: code - 0x0070 + 0x003B}, true
	case code == 0x007A || code == 0x007B: // F11, F12
		return KeySpec{VK: code, Position: code - 0x007A + 0x0057}, true
	}
	return KeySpec{}, false
}
