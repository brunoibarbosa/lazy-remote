package input

import "lazy-remote/host-windows/internal/protocol"

// Flags of the Windows MOUSEINPUT structure, as documented in
// https://learn.microsoft.com/windows/win32/api/winuser/ns-winuser-mouseinput.
const (
	mouseLeftDown   = 0x0002
	mouseLeftUp     = 0x0004
	mouseRightDown  = 0x0008
	mouseRightUp    = 0x0010
	mouseMiddleDown = 0x0020
	mouseMiddleUp   = 0x0040
	mouseXDown      = 0x0080
	mouseXUp        = 0x0100
	mouseWheel      = 0x0800
	mouseHWheel     = 0x1000

	// The data that tells one side button from the other: XBUTTON1 and XBUTTON2.
	mouseXButton1 = 1
	mouseXButton2 = 2
)

// MouseButtonFlag returns the flag that presses or releases a button with the data Windows expects beside it, and
// ok=false for a button outside the protocol.
func MouseButtonFlag(button protocol.MouseButtonCode, pressed bool) (flag, data uint32, ok bool) {
	var down, up uint32
	switch button {
	case protocol.MouseButtonLeft:
		down, up = mouseLeftDown, mouseLeftUp
	case protocol.MouseButtonRight:
		down, up = mouseRightDown, mouseRightUp
	case protocol.MouseButtonMiddle:
		down, up = mouseMiddleDown, mouseMiddleUp
	case protocol.MouseButtonBack:
		down, up, data = mouseXDown, mouseXUp, mouseXButton1
	case protocol.MouseButtonForward:
		down, up, data = mouseXDown, mouseXUp, mouseXButton2
	default:
		return 0, 0, false
	}
	if pressed {
		return down, data, true
	}
	return up, data, true
}

// MouseWheelFlag returns the flag that turns the wheel along an axis.
func MouseWheelFlag(axis protocol.WheelAxis) uint32 {
	if axis == protocol.WheelAxisHorizontal {
		return mouseHWheel
	}
	return mouseWheel
}
