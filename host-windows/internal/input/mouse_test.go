package input_test

import (
	"testing"

	"lazy-remote/host-windows/internal/input"
	"lazy-remote/host-windows/internal/protocol"
)

// SPEC-004 AC-28: the flags are the ones Windows documents for MOUSEINPUT. A wrong one is not refused by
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
	} {
		if got, ok := input.MouseButtonFlag(c.button, c.pressed); !ok || got != c.want {
			t.Errorf("MouseButtonFlag(%d, %v) = %#x, %v, want %#x", c.button, c.pressed, got, ok, c.want)
		}
	}
	for _, button := range []protocol.MouseButtonCode{0, 4, 255} {
		if got, ok := input.MouseButtonFlag(button, true); ok {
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
