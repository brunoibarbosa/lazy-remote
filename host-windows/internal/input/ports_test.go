package input_test

import (
	"testing"

	"lazy-remote/host-windows/internal/input"
)

// TestLookupKeyClosedTable verifies SPEC-005 AC-1: all defined protocol key codes
// resolve to the documented Windows VK and extended flags, and unknown codes are rejected.
func TestLookupKeyClosedTable(t *testing.T) {
	known := []struct {
		code    uint16
		wantVK  uint16
		wantExt bool
	}{
		{input.KeyCtrl, 0xA2, false},
		{input.KeyAlt, 0xA4, false},
		{input.KeyShift, 0xA0, false},
		{input.KeyWin, 0x5B, true},
		{input.KeyEsc, 0x1B, false},
		{input.KeyTab, 0x09, false},
		{input.KeyBackspace, 0x08, false},
		{input.KeyEnter, 0x0D, false},
		{input.KeyDel, 0x2E, true},
		{input.KeyUp, 0x26, true},
		{input.KeyDown, 0x28, true},
		{input.KeyLeft, 0x25, true},
		{input.KeyRight, 0x27, true},
		{input.KeySpace, 0x20, false},
		{0x0030, 0x30, false}, // '0'
		{0x0039, 0x39, false}, // '9'
		{0x0041, 0x41, false}, // 'A'
		{0x005A, 0x5A, false}, // 'Z'
		{0x0070, 0x70, false}, // F1
		{0x007B, 0x7B, false}, // F12
	}

	for _, tc := range known {
		spec, ok := input.LookupKey(tc.code)
		if !ok {
			t.Errorf("LookupKey(0x%04x) = not found, want VK 0x%02x", tc.code, tc.wantVK)
			continue
		}
		if spec.VK != tc.wantVK || spec.Extended != tc.wantExt {
			t.Errorf("LookupKey(0x%04x) = %+v, want {VK:0x%02x Extended:%v}", tc.code, spec, tc.wantVK, tc.wantExt)
		}
	}

	unknown := []uint16{0x0000, 0x0005, 0x0019, 0x0021, 0x002F, 0x003A, 0x0040, 0x005B, 0x006F, 0x007C, 0x9999}
	for _, code := range unknown {
		if spec, ok := input.LookupKey(code); ok {
			t.Errorf("LookupKey(0x%04x) = %+v, want unknown", code, spec)
		}
	}
}
