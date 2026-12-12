package input_test

import (
	"testing"

	"lazy-remote/host-windows/internal/input"
)

func TestFrameToDesktop(t *testing.T) {
	for _, tc := range []struct{ f, frame, desktop, want int }{
		{0, 1920, 1920, 0},
		{960, 1920, 1920, 960},
		{1919, 1920, 1920, 1919},
		{0, 1920, 2560, 0},
		{960, 1920, 2560, 1280},
		{1919, 1920, 2560, 2559},
		{1919, 1920, 3840, 3839},
	} {
		if got := input.FrameToDesktop(tc.f, tc.frame, tc.desktop); got != tc.want {
			t.Errorf("FrameToDesktop(%d, %d, %d) = %d, want %d", tc.f, tc.frame, tc.desktop, got, tc.want)
		}
	}
}

func TestNormalize(t *testing.T) {
	for _, tc := range []struct {
		pos, size int
		want      int32
	}{
		{0, 1920, 17},
		{960, 1920, 32785},
		{1919, 1920, 65518},
	} {
		if got := input.Normalize(tc.pos, tc.size); got != tc.want {
			t.Errorf("Normalize(%d, %d) = %d, want %d", tc.pos, tc.size, got, tc.want)
		}
	}
}

func TestVirtualDeskNormalize(t *testing.T) {
	for _, tc := range []struct {
		name              string
		pos, origin, size int
		want              int32
	}{
		{"single monitor center", 960, 0, 1920, input.Normalize(960, 1920)},
		{"single monitor last pixel", 1919, 0, 1920, 65518},
		{"monitor on the right", 960, 0, 3840, input.Normalize(960, 3840)},
		{"monitor on the left", 960, -1920, 3840, input.Normalize(2880, 3840)},
		{"clamped below", -5000, -1920, 3840, input.Normalize(0, 3840)},
		{"clamped above", 9999, 0, 1920, input.Normalize(1919, 1920)},
	} {
		if got := input.VirtualDeskNormalize(tc.pos, tc.origin, tc.size); got != tc.want {
			t.Errorf("%s: VirtualDeskNormalize(%d, %d, %d) = %d, want %d", tc.name, tc.pos, tc.origin, tc.size, got, tc.want)
		}
	}
}
