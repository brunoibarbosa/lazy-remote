package video

import "testing"

func TestScaleAveragesHalfSize(t *testing.T) {
	frame := RawFrame{Width: 2, Height: 2, Stride: 8, CaptureUS: 7, Pixels: []byte{
		0, 10, 200, 255, 20, 30, 200, 255,
		40, 50, 200, 255, 60, 70, 200, 255,
	}}
	got, err := Scale(frame, 1, 1)
	if err != nil {
		t.Fatalf("Scale: %v", err)
	}
	want := []byte{30, 40, 200, 255}
	if got.Width != 1 || got.Height != 1 || got.Stride != 4 || got.CaptureUS != 7 || string(got.Pixels) != string(want) {
		t.Fatalf("Scale = %+v, want pixels %v", got, want)
	}
}

func TestScaleKeepsColorAndRejectsBadInput(t *testing.T) {
	got, err := Scale(solidBGRA(2560, 1440, 1, 2, 3), 1920, 1080)
	if err != nil {
		t.Fatalf("Scale: %v", err)
	}
	last := got.Pixels[len(got.Pixels)-4:]
	if len(got.Pixels) != 1920*1080*4 || last[0] != 1 || last[1] != 2 || last[2] != 3 {
		t.Fatalf("scaled frame has %d bytes, last pixel %v", len(got.Pixels), last)
	}
	if _, err := Scale(RawFrame{Width: 4, Height: 4, Stride: 16}, 2, 2); err == nil {
		t.Fatal("expected error for short pixel buffer")
	}
}
