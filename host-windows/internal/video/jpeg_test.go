package video

import (
	"bytes"
	"image/jpeg"
	"testing"

	"lazy-remote/host-windows/internal/protocol"
)

func solidBGRA(w, h int, b, g, r byte) RawFrame {
	pixels := make([]byte, w*h*4)
	for i := 0; i < w*h; i++ {
		pixels[4*i] = b
		pixels[4*i+1] = g
		pixels[4*i+2] = r
		pixels[4*i+3] = 0xff
	}
	return RawFrame{Width: w, Height: h, Stride: w * 4, Pixels: pixels, Changed: true}
}

func TestJPEGEncoderRoundTrip(t *testing.T) {
	enc := NewJPEGEncoder()
	if enc.Codec() != protocol.CodecJPEG {
		t.Fatalf("codec = %d", enc.Codec())
	}
	frame := solidBGRA(8, 8, 0, 0, 255) // pure red
	data, keyframe, err := enc.Encode(frame, false)
	if err != nil {
		t.Fatalf("Encode: %v", err)
	}
	if !keyframe {
		t.Fatal("JPEG frames must be keyframes")
	}
	img, err := jpeg.Decode(bytes.NewReader(data))
	if err != nil {
		t.Fatalf("decode: %v", err)
	}
	if img.Bounds().Dx() != 8 || img.Bounds().Dy() != 8 {
		t.Fatalf("decoded bounds = %v", img.Bounds())
	}
	r, g, b, _ := img.At(4, 4).RGBA()
	if r < 0xf000 || g > 0x1000 || b > 0x1000 {
		t.Fatalf("center pixel = (%d,%d,%d), want red", r, g, b)
	}
}

func TestJPEGEncoderRejectsInvalidFrames(t *testing.T) {
	enc := NewJPEGEncoder()
	cases := []RawFrame{
		{Width: 0, Height: 1, Stride: 4, Pixels: make([]byte, 4)},
		{Width: 2, Height: 2, Stride: 4, Pixels: make([]byte, 16)}, // stride too small
		{Width: 2, Height: 2, Stride: 8, Pixels: make([]byte, 8)},  // short pixels
	}
	for i, c := range cases {
		if _, _, err := enc.Encode(c, false); err == nil {
			t.Fatalf("case %d: expected error", i)
		}
	}
}
