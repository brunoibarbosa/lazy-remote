package input

// Coordinate conversions of docs/specs/SPEC-004-touch-cursor-control.md,
// "Conversão de coordenadas e precisão". All use integer arithmetic.

// FrameToDesktop maps the center of a video frame pixel to a desktop pixel:
// floor((f + 0.5) * desktop / frame).
func FrameToDesktop(f, frame, desktop int) int {
	return int((2*int64(f) + 1) * int64(desktop) / (2 * int64(frame)))
}

// FrameToVirtual maps a frame pixel to a pixel of the virtual desktop, given the origin
// and size of the captured region on that axis. The origin may be negative.
func FrameToVirtual(f, frame, origin, size int) int {
	return origin + FrameToDesktop(f, frame, size)
}

// Normalize maps a pixel to the 0..65535 range of SendInput absolute moves:
// round((pos + 0.5) * 65535 / size).
func Normalize(pos, size int) int32 {
	return int32(((2*int64(pos)+1)*65535 + int64(size)) / (2 * int64(size)))
}

// VirtualDeskNormalize normalizes one axis of a desktop pixel over the whole
// virtual desktop, as MOUSEEVENTF_VIRTUALDESK expects. origin and size describe
// the virtual desktop on that axis (origin is negative when a monitor lies to
// the left of or above the primary one). The pixel is rounded only once.
func VirtualDeskNormalize(pos, origin, size int) int32 {
	return Normalize(min(max(pos-origin, 0), size-1), size)
}
