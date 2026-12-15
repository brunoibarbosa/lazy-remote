// Package video defines the Capturer and Encoder ports and frame geometry
// calculations for the host video pipeline (docs/specs/SPEC-003-screen-streaming.md).
package video

import (
	"errors"
	"math"

	"lazy-remote/host-windows/internal/protocol"
)

const (
	// MaxFrameWidth is the maximum transmitted video frame width in pixels.
	MaxFrameWidth = 1920

	// MaxFrameHeight is the maximum transmitted video frame height in pixels.
	MaxFrameHeight = 1080
)

// ErrProtectedScreen indicates capture is temporarily blocked by a protected Windows desktop (UAC / lock screen).
var ErrProtectedScreen = errors.New("video: protected screen unavailable")

// RawFrame holds one captured desktop image in top-down RGBA or BGRA pixels.
type RawFrame struct {
	Width     int
	Height    int
	Stride    int
	CaptureUS uint64
	Pixels    []byte
	Changed   bool
}

// CursorState describes the host cursor position in pixels of the virtual desktop
// (the origin may be negative) and its visibility.
type CursorState struct {
	X       int32
	Y       int32
	Visible bool
}

// Capturer abstracts screen capture on the Windows host. It knows rectangles of the
// virtual desktop, not monitors: enumeration lives in DisplaySource
// (docs/architecture/adr/ADR-0008-multi-monitor-capture.md).
type Capturer interface {
	// Capture returns the pixels of region, in physical pixels of the virtual desktop.
	// The frame has exactly region.W x region.H pixels. The returned frame is owned by
	// the caller and stays valid after the call: implementations must not reuse its
	// buffer for a later capture.
	Capture(region Rect) (RawFrame, error)
	// Cursor returns the cursor position in pixels of the virtual desktop.
	Cursor() (CursorState, error)
	Close() error
}

// Encoder abstracts video frame encoding (JPEG in pure Go or optional H.264).
type Encoder interface {
	Codec() protocol.Codec
	// Encode returns independent encoded data owned by the caller: it stays valid
	// after the call and is never overwritten by a later Encode.
	Encode(frame RawFrame, forceKeyframe bool) (data []byte, keyframe bool, err error)
	Close() error
}

// ComputeFrameSize computes the transmitted frame dimensions for a captured desktop,
// preserving aspect ratio with even dimensions up to 1920x1080 (max 1 px rounding error per axis).
func ComputeFrameSize(desktopW, desktopH int) (int, int, error) {
	if desktopW <= 0 || desktopH <= 0 {
		return 0, 0, errors.New("video: desktop dimensions must be positive")
	}
	if desktopW <= MaxFrameWidth && desktopH <= MaxFrameHeight {
		return desktopW, desktopH, nil
	}
	scaleW := float64(MaxFrameWidth) / float64(desktopW)
	scaleH := float64(MaxFrameHeight) / float64(desktopH)
	scale := math.Min(scaleW, scaleH)

	w := roundEvenClamp(float64(desktopW)*scale, 2, MaxFrameWidth)
	h := roundEvenClamp(float64(desktopH)*scale, 2, MaxFrameHeight)
	return w, h, nil
}

func roundEvenClamp(v float64, minEven, maxEven int) int {
	even := int(math.Round(v/2.0)) * 2
	if even < minEven {
		return minEven
	}
	if even > maxEven {
		return maxEven
	}
	return even
}
