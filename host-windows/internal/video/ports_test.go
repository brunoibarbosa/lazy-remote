package video_test

import (
	"math"
	"testing"

	"lazy-remote/host-windows/internal/video"
)

// TestComputeFrameSize verifies SPEC-003 AC-1: reference desktop resolutions map to
// even dimensions <= 1920x1080 preserving aspect ratio with <= 1 px rounding error per axis.
func TestComputeFrameSize(t *testing.T) {
	cases := []struct {
		desktopW, desktopH int
		wantW, wantH       int
	}{
		{1280, 720, 1280, 720},
		{1366, 768, 1366, 768},
		{1920, 1080, 1920, 1080},
		{2560, 1440, 1920, 1080},
		{3840, 2160, 1920, 1080},
		{3440, 1440, 1920, 804},
		{1080, 1920, 608, 1080},
	}

	for _, tc := range cases {
		gotW, gotH, err := video.ComputeFrameSize(tc.desktopW, tc.desktopH)
		if err != nil {
			t.Fatalf("ComputeFrameSize(%dx%d): %v", tc.desktopW, tc.desktopH, err)
		}
		if gotW != tc.wantW || gotH != tc.wantH {
			t.Errorf("ComputeFrameSize(%dx%d) = %dx%d, want %dx%d",
				tc.desktopW, tc.desktopH, gotW, gotH, tc.wantW, tc.wantH)
		}
		if gotW > video.MaxFrameWidth || gotH > video.MaxFrameHeight {
			t.Errorf("ComputeFrameSize(%dx%d) = %dx%d exceeds max", tc.desktopW, tc.desktopH, gotW, gotH)
		}
		if gotW%2 != 0 || gotH%2 != 0 {
			t.Errorf("ComputeFrameSize(%dx%d) = %dx%d has odd dimension", tc.desktopW, tc.desktopH, gotW, gotH)
		}

		// Verify rounding error <= 1 px on both axes when downscaled.
		if tc.desktopW > video.MaxFrameWidth || tc.desktopH > video.MaxFrameHeight {
			scale := math.Min(float64(video.MaxFrameWidth)/float64(tc.desktopW), float64(video.MaxFrameHeight)/float64(tc.desktopH))
			if math.Abs(float64(gotW)-float64(tc.desktopW)*scale) > 1.0 {
				t.Errorf("width rounding error > 1 px for %dx%d", tc.desktopW, tc.desktopH)
			}
			if math.Abs(float64(gotH)-float64(tc.desktopH)*scale) > 1.0 {
				t.Errorf("height rounding error > 1 px for %dx%d", tc.desktopW, tc.desktopH)
			}
		}
	}

	if _, _, err := video.ComputeFrameSize(0, 1080); err == nil {
		t.Error("expected error for desktopW=0")
	}
	if _, _, err := video.ComputeFrameSize(1920, -1); err == nil {
		t.Error("expected error for desktopH=-1")
	}
}
