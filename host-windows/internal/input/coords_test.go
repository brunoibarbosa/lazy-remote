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

func TestToVirtualDesk(t *testing.T) {
	norm := input.Normalize(960, 1920)
	if got := input.ToVirtualDesk(norm, 1920, 0, 1920); got != norm {
		t.Errorf("single monitor = %d, want %d unchanged", got, norm)
	}
	// A second monitor to the right, then one to the left of the primary.
	if got, want := input.ToVirtualDesk(norm, 1920, 0, 3840), input.Normalize(960, 3840); got != want {
		t.Errorf("monitor on the right = %d, want %d", got, want)
	}
	if got, want := input.ToVirtualDesk(norm, 1920, -1920, 3840), input.Normalize(2880, 3840); got != want {
		t.Errorf("monitor on the left = %d, want %d", got, want)
	}
}
