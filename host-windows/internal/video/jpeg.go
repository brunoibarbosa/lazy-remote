package video

import (
	"bytes"
	"errors"
	"image"

	"github.com/gen2brain/jpegn"

	"lazy-remote/host-windows/internal/protocol"
)

// DefaultJPEGQuality is the initial quality proposed by SPEC-003 pending research.
const DefaultJPEGQuality = 80

// ErrInvalidFrame indicates a captured frame with inconsistent geometry or pixels.
var ErrInvalidFrame = errors.New("video: invalid raw frame")

// JPEGEncoder implements Encoder using jpegn, a pure-Go JPEG codec with SIMD
// kernels (ADR-0009): several times faster than image/jpeg at the same quality.
// It expects top-down BGRA pixels, the layout produced by the Windows capturers.
type JPEGEncoder struct {
	Quality int
}

// NewJPEGEncoder creates a JPEG encoder with the default quality.
func NewJPEGEncoder() *JPEGEncoder {
	return &JPEGEncoder{Quality: DefaultJPEGQuality}
}

// Codec returns the JPEG codec identifier.
func (*JPEGEncoder) Codec() protocol.Codec { return protocol.CodecJPEG }

// Encode converts a BGRA frame to RGBA and encodes it as JPEG. Every JPEG frame
// is a keyframe.
func (e *JPEGEncoder) Encode(frame RawFrame, _ bool) ([]byte, bool, error) {
	if frame.Width <= 0 || frame.Height <= 0 {
		return nil, false, ErrInvalidFrame
	}
	stride := frame.Stride
	if stride < frame.Width*4 {
		return nil, false, ErrInvalidFrame
	}
	if len(frame.Pixels) < stride*frame.Height {
		return nil, false, ErrInvalidFrame
	}

	img := image.NewRGBA(image.Rect(0, 0, frame.Width, frame.Height))
	for y := 0; y < frame.Height; y++ {
		row := frame.Pixels[y*stride:]
		dst := img.Pix[y*img.Stride:]
		for x := 0; x < frame.Width; x++ {
			b, g, r := row[4*x], row[4*x+1], row[4*x+2]
			dst[4*x] = r
			dst[4*x+1] = g
			dst[4*x+2] = b
			dst[4*x+3] = 0xff
		}
	}

	quality := e.Quality
	if quality <= 0 || quality > 100 {
		quality = DefaultJPEGQuality
	}
	var buf bytes.Buffer
	if err := jpegn.Encode(&buf, img, &jpegn.EncodeOptions{Quality: quality}); err != nil {
		return nil, false, err
	}
	return buf.Bytes(), true, nil
}

// Close releases encoder resources.
func (*JPEGEncoder) Close() error { return nil }
