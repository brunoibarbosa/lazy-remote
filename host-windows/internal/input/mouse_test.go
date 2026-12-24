package input_test

import (
	"testing"

	"lazy-remote/host-windows/internal/input"
	"lazy-remote/host-windows/internal/protocol"
)

// SPEC-004 AC-28 and SPEC-007 AC-6: the flags are the ones Windows documents for MOUSEINPUT. A wrong one is not refused by
// SendInput: 0x0100, for instance, releases a side button.
func TestMouseFlagsAreTheDocumentedOnes(t *testing.T) {
	for _, c := range []struct {
		button  protocol.MouseButtonCode
		pressed bool
		want    uint32
	}{
		{protocol.MouseButtonLeft, true, 0x0002},
		{protocol.MouseButtonLeft, false, 0x0004},
		{protocol.MouseButtonRight, true, 0x0008},
		{protocol.MouseButtonRight, false, 0x0010},
		{protocol.MouseButtonMiddle, true, 0x0020},
		{protocol.MouseButtonMiddle, false, 0x0040},
		{protocol.MouseButtonBack, true, 0x0080},
		{protocol.MouseButtonBack, false, 0x0100},
		{protocol.MouseButtonForward, true, 0x0080},
		{protocol.MouseButtonForward, false, 0x0100},
	} {
		// The side buttons share their flags; what tells them apart is the data that goes with them.
		wantData := map[protocol.MouseButtonCode]uint32{protocol.MouseButtonBack: 1, protocol.MouseButtonForward: 2}[c.button]
		got, data, ok := input.MouseButtonFlag(c.button, c.pressed)
		if !ok || got != c.want || data != wantData {
			t.Errorf("MouseButtonFlag(%d, %v) = %#x, %d, %v, want %#x, %d", c.button, c.pressed, got, data, ok, c.want, wantData)
		}
	}
	for _, button := range []protocol.MouseButtonCode{0, 6, 255} {
		if got, _, ok := input.MouseButtonFlag(button, true); ok {
			t.Errorf("MouseButtonFlag(%d) = %#x, want none", button, got)
		}
	}
	for axis, want := range map[protocol.WheelAxis]uint32{
		protocol.WheelAxisVertical:   0x0800,
		protocol.WheelAxisHorizontal: 0x1000,
	} {
		if got := input.MouseWheelFlag(axis); got != want {
			t.Errorf("MouseWheelFlag(%d) = %#x, want %#x", axis, got, want)
		}
	}
}
