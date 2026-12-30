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

// SPEC-003 AC-20 and SPEC-004 AC-17: frame pixel -> virtual desktop pixel -> normalized value,
// exact to well under 1 px for the composite and for each monitor, with a negative origin.
func TestFrameToNormalizedVirtualDesktop(t *testing.T) {
	// Virtual desktop of two 1920x1080 monitors, the second one to the left of the primary.
	const vx, vy, vw, vh = -1920, 0, 3840, 1080
	regions := []struct {
		name           string
		x, y, w, h     int
		frameW, frameH int
	}{
		{"composite", vx, vy, vw, vh, 1920, 540},
		{"primary", 0, 0, 1920, 1080, 1920, 1080},
		{"left monitor", -1920, 0, 1920, 1080, 1920, 1080},
	}
	for _, r := range regions {
		for _, f := range [][2]int{{0, 0}, {r.frameW / 2, r.frameH / 2}, {r.frameW - 1, r.frameH - 1}} {
			px := input.FrameToVirtual(f[0], r.frameW, r.x, r.w)
			py := input.FrameToVirtual(f[1], r.frameH, r.y, r.h)
			if px < r.x || px >= r.x+r.w || py < r.y || py >= r.y+r.h {
				t.Fatalf("%s %v: (%d, %d) outside the region", r.name, f, px, py)
			}
			nx := input.VirtualDeskNormalize(px, vx, vw)
			ny := input.VirtualDeskNormalize(py, vy, vh)
			// SendInput maps the normalized value back to floor(norm * size / 65536).
			backX := vx + int(int64(nx)*vw/65536)
			backY := vy + int(int64(ny)*vh/65536)
			if backX != px || backY != py {
				t.Errorf("%s %v: injected (%d, %d), want (%d, %d)", r.name, f, backX, backY, px, py)
			}
		}
	}
}
