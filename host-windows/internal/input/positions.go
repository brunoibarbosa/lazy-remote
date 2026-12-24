package input

// Positions of the keys the host treats apart from the others, in the format of KeyPosition: the low byte is the Scan 1
// code Windows documents for the key and the high byte is its prefix
// (https://learn.microsoft.com/windows/win32/inputdev/about-keyboard-input#scan-codes).
const (
	PositionLeftCtrl   uint16 = 0x001D
	PositionRightCtrl  uint16 = 0xE01D
	PositionLeftShift  uint16 = 0x002A
	PositionRightShift uint16 = 0x0036
	PositionLeftAlt    uint16 = 0x0038
	PositionRightAlt   uint16 = 0xE038
	PositionLeftWin    uint16 = 0xE05B
	PositionRightWin   uint16 = 0xE05C

	positionNumLock uint16 = 0x0045
	positionPause   uint16 = 0xE11D
)

// LookupPosition resolves the position of one of the 107 keys of a full ABNT2 keyboard. It returns ok=false for any
// other value, which keeps keys such as Power and Sleep out.
func LookupPosition(position uint16) (spec KeySpec, ok bool) {
	switch {
	// Windows documents the same scan code for these two, so they go by virtual key.
	case position == positionNumLock:
		return KeySpec{VK: 0x90, Extended: true, Position: position}, true // VK_NUMLOCK
	case position == positionPause:
		return KeySpec{VK: 0x13, Position: position}, true // VK_PAUSE

	case position >= 0x0001 && position <= 0x0053, // Esc to the decimal key of the keypad
		position >= 0x0056 && position <= 0x0058, // the key beside Z, F11 and F12
		position == 0x0073,                       // "/ ?" of ABNT2
		position == 0x007E:                       // "." of the ABNT2 keypad
		return KeySpec{Scan: position, Position: position}, true
	}
	switch position {
	case 0xE01C, 0xE035, 0xE037, // Enter and "/" of the keypad, PrintScreen
		PositionRightCtrl, PositionRightAlt,
		0xE047, 0xE048, 0xE049, 0xE04B, 0xE04D, 0xE04F, 0xE050, 0xE051, // Home, Up, Page Up, Left, Right, End, Down, Page Down
		0xE052, 0xE053, // Insert, Delete
		PositionLeftWin, PositionRightWin, 0xE05D: // Menu
		return KeySpec{Scan: position & 0xFF, Extended: true, Position: position}, true
	}
	return KeySpec{}, false
}
