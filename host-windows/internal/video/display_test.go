package video_test

import (
	"errors"
	"math"
	"testing"

	"lazy-remote/host-windows/internal/protocol"
	"lazy-remote/host-windows/internal/video"
)

func monitor(index, x, y, w, h, scale int, primary bool) video.Monitor {
	return video.Monitor{Index: index, Bounds: video.Rect{X: x, Y: y, W: w, H: h}, ScalePercent: scale, Primary: primary}
}

// referenceLayouts are the simulated layouts of SPEC-003 AC-17: one to four monitors,
// negative origin and monitors of different heights.
func referenceLayouts() map[string]video.Layout {
	return map[string]video.Layout{
		"single": {
			Virtual:  video.Rect{W: 1920, H: 1080},
			Monitors: []video.Monitor{monitor(1, 0, 0, 1920, 1080, 100, true)},
		},
		"side by side": {
			Virtual:  video.Rect{W: 3840, H: 1080},
			Monitors: []video.Monitor{monitor(1, 0, 0, 1920, 1080, 100, true), monitor(2, 1920, 0, 1920, 1080, 100, false)},
		},
		"negative origin": {
			Virtual:  video.Rect{X: -2560, Y: -360, W: 4480, H: 1440},
			Monitors: []video.Monitor{monitor(1, 0, 0, 1920, 1080, 100, true), monitor(2, -2560, -360, 2560, 1440, 150, false)},
		},
		"different heights, L shape": {
			Virtual: video.Rect{X: 0, Y: -720, W: 3200, H: 1800},
			Monitors: []video.Monitor{
				monitor(1, 0, 0, 1920, 1080, 100, true),
				monitor(2, 1920, 0, 1280, 1024, 100, false),
				monitor(3, 320, -720, 1280, 720, 125, false),
			},
		},
		"four": {
			Virtual: video.Rect{W: 3840, H: 2160},
			Monitors: []video.Monitor{
				monitor(1, 0, 0, 1920, 1080, 100, true), monitor(2, 1920, 0, 1920, 1080, 100, false),
				monitor(3, 0, 1080, 1920, 1080, 100, false), monitor(4, 1920, 1080, 1920, 1080, 100, false),
			},
		},
	}
}

// SPEC-003 AC-17: MonitorList matches the geometry it was built from.
func TestLayoutMonitorList(t *testing.T) {
	for name, layout := range referenceLayouts() {
		if err := layout.Validate(); err != nil {
			t.Fatalf("%s: Validate: %v", name, err)
		}
		for source := 0; source <= len(layout.Monitors); source++ {
			list := layout.MonitorList(uint8(source))
			if list.Source != uint8(source) || len(list.Monitors) != len(layout.Monitors) ||
				int(list.VirtualX) != layout.Virtual.X || int(list.VirtualY) != layout.Virtual.Y ||
				int(list.VirtualW) != layout.Virtual.W || int(list.VirtualH) != layout.Virtual.H {
				t.Fatalf("%s source %d: list = %+v", name, source, list)
			}
			for i, mon := range layout.Monitors {
				got := list.Monitors[i]
				if int(got.Index) != mon.Index || int(got.X) != mon.Bounds.X || int(got.Y) != mon.Bounds.Y ||
					int(got.W) != mon.Bounds.W || int(got.H) != mon.Bounds.H ||
					int(got.Scale) != mon.ScalePercent || got.Primary != mon.Primary {
					t.Fatalf("%s monitor %d: got %+v, want %+v", name, i+1, got, mon)
				}
			}
			// The encoded form must be accepted by the protocol codec.
			if _, err := protocol.EncodeMessage(list); err != nil {
				t.Fatalf("%s source %d: encode: %v", name, source, err)
			}
		}
	}
}

func TestLayoutRegion(t *testing.T) {
	layout := referenceLayouts()["negative origin"]
	if got, err := layout.Region(protocol.SourceComposite); err != nil || got != layout.Virtual {
		t.Fatalf("composite region = %+v, %v", got, err)
	}
	if got, err := layout.Region(2); err != nil || got != (video.Rect{X: -2560, Y: -360, W: 2560, H: 1440}) {
		t.Fatalf("monitor 2 region = %+v, %v", got, err)
	}
	if _, err := layout.Region(3); !errors.Is(err, video.ErrUnknownSource) {
		t.Fatalf("monitor 3 error = %v, want ErrUnknownSource", err)
	}
}

func TestLayoutValidateRejectsBadLayouts(t *testing.T) {
	good := referenceLayouts()["side by side"]
	bad := map[string]video.Layout{
		"no monitors":      {Virtual: good.Virtual},
		"empty virtual":    {Monitors: good.Monitors},
		"wrong index":      {Virtual: good.Virtual, Monitors: []video.Monitor{monitor(2, 0, 0, 1920, 1080, 100, true)}},
		"empty monitor":    {Virtual: good.Virtual, Monitors: []video.Monitor{monitor(1, 0, 0, 0, 1080, 100, true)}},
		"virtual too wide": {Virtual: video.Rect{W: 70000, H: 1080}, Monitors: good.Monitors},
	}
	for name, layout := range bad {
		if layout.Validate() == nil {
			t.Errorf("%s: Validate accepted the layout", name)
		}
	}
}

func TestLayoutEqual(t *testing.T) {
	layouts := referenceLayouts()
	a, b := layouts["side by side"], layouts["side by side"]
	if !a.Equal(b) {
		t.Fatal("identical layouts differ")
	}
	b.Monitors = append([]video.Monitor(nil), b.Monitors...)
	b.Monitors[1].ScalePercent = 150
	if a.Equal(b) {
		t.Fatal("a scale change was not detected")
	}
	if a.Equal(layouts["single"]) {
		t.Fatal("layouts of different sizes are equal")
	}
}

// SPEC-003 AC-18: the composite is never enlarged, fits 1920x1080, is even when reduced
// and keeps the aspect ratio within 1 px per axis.
func TestCompositeFrameSize(t *testing.T) {
	cases := []struct{ w, h, wantW, wantH int }{
		{1920, 1080, 1920, 1080},
		{3840, 1080, 1920, 540},
		{5120, 1440, 1920, 540},
		{5760, 1080, 1920, 360},
		{3000, 1920, 1688, 1080},
		{1280, 720, 1280, 720},
	}
	for _, tc := range cases {
		w, h, err := video.ComputeFrameSize(tc.w, tc.h)
		if err != nil || w != tc.wantW || h != tc.wantH {
			t.Errorf("ComputeFrameSize(%d, %d) = %d, %d, %v; want %d, %d", tc.w, tc.h, w, h, err, tc.wantW, tc.wantH)
			continue
		}
		if w > tc.w || h > tc.h || w > video.MaxFrameWidth || h > video.MaxFrameHeight {
			t.Errorf("%dx%d: enlarged or too big: %dx%d", tc.w, tc.h, w, h)
		}
		if tc.w > video.MaxFrameWidth || tc.h > video.MaxFrameHeight {
			scale := math.Min(float64(video.MaxFrameWidth)/float64(tc.w), float64(video.MaxFrameHeight)/float64(tc.h))
			if w%2 != 0 || h%2 != 0 ||
				math.Abs(float64(w)-float64(tc.w)*scale) > 1 || math.Abs(float64(h)-float64(tc.h)*scale) > 1 {
				t.Errorf("%dx%d: odd size or ratio error: %dx%d", tc.w, tc.h, w, h)
			}
		}
	}
}

// SPEC-003 AC-20 and SPEC-004 AC-17: cursor conversion is exact for the composite and for each monitor,
// including a negative origin.
func TestCursorInFrame(t *testing.T) {
	layout := referenceLayouts()["negative origin"]
	for source := 0; source <= 2; source++ {
		region, _ := layout.Region(uint8(source))
		fw, fh, _ := video.ComputeFrameSize(region.W, region.H)
		// Every corner of the region, and the first pixel outside it.
		for _, c := range [][2]int{{region.X, region.Y}, {region.X + region.W - 1, region.Y + region.H - 1}} {
			x, y, inside := video.CursorInFrame(region, fw, fh, int32(c[0]), int32(c[1]))
			if !inside || x < 0 || y < 0 || int(x) >= fw || int(y) >= fh {
				t.Fatalf("source %d corner %v: (%d, %d, %v)", source, c, x, y, inside)
			}
		}
		if x, y, inside := video.CursorInFrame(region, fw, fh, int32(region.X-1), int32(region.Y)); inside || x != 0 || y != 0 {
			t.Fatalf("source %d: pixel left of the region reported inside", source)
		}
		if _, _, inside := video.CursorInFrame(region, fw, fh, int32(region.X+region.W), int32(region.Y)); inside {
			t.Fatalf("source %d: pixel right of the region reported inside", source)
		}
	}
	// Monitor 2 is shown at native size (2560x1440 -> 1920x1080): (-2560+1280, -360+720) is its center.
	region, _ := layout.Region(2)
	if x, y, inside := video.CursorInFrame(region, 1920, 1080, -1280, 360); !inside || x != 960 || y != 540 {
		t.Fatalf("center = (%d, %d, %v), want (960, 540, true)", x, y, inside)
	}
}
