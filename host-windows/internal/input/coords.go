package input

// Coordinate conversions of docs/specs/SPEC-004-touch-cursor-control.md,
// "Conversão de coordenadas e precisão". All use integer arithmetic.

// FrameToDesktop maps the center of a video frame pixel to a desktop pixel:
// floor((f + 0.5) * desktop / frame).
func FrameToDesktop(f, frame, desktop int) int {
	return int((2*int64(f) + 1) * int64(desktop) / (2 * int64(frame)))
}

// Normalize maps a pixel to the 0..65535 range of SendInput absolute moves:
// round((pos + 0.5) * 65535 / size).
func Normalize(pos, size int) int32 {
	return int32(((2*int64(pos)+1)*65535 + int64(size)) / (2 * int64(size)))
}

// ToVirtualDesk converts one axis normalized over the primary monitor into the
// range of the whole virtual desktop, which MOUSEEVENTF_VIRTUALDESK expects.
// origin and size describe the virtual desktop; the primary monitor starts at 0.
func ToVirtualDesk(norm int32, primary, origin, size int) int32 {
	if origin == 0 && size == primary {
		return norm
	}
	pixel := int(int64(norm) * int64(primary) / 65535)
	return Normalize(min(pixel, primary-1)-origin, size)
}
