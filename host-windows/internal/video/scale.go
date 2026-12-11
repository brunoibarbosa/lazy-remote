package video

// Scale resizes a 32-bit frame to w×h with bilinear sampling at pixel centers
// (a 2:1 reduction is an exact 2×2 average). A frame that already has the target
// size is returned unchanged.
func Scale(frame RawFrame, w, h int) (RawFrame, error) {
	if w <= 0 || h <= 0 || frame.Width <= 0 || frame.Height <= 0 ||
		frame.Stride < frame.Width*4 || len(frame.Pixels) < frame.Stride*frame.Height {
		return RawFrame{}, ErrInvalidFrame
	}
	if w == frame.Width && h == frame.Height {
		return frame, nil
	}

	// sample returns the two source indexes and the 8-bit weight of the second.
	sample := func(i, dst, src int) (int, int, int) {
		pos := max(((2*i+1)*src*128)/dst-128, 0)
		first := min(pos>>8, src-1)
		return first, min(first+1, src-1), pos & 0xff
	}

	left, right, weight := make([]int, w), make([]int, w), make([]int, w)
	for x := range w {
		a, b, f := sample(x, w, frame.Width)
		left[x], right[x], weight[x] = a*4, b*4, f
	}

	out := make([]byte, w*h*4)
	for y := range h {
		a, b, fy := sample(y, h, frame.Height)
		top := frame.Pixels[a*frame.Stride:]
		bottom := frame.Pixels[b*frame.Stride:]
		row := out[y*w*4:]
		for x := range w {
			l, r, fx := left[x], right[x], weight[x]
			for c := range 4 {
				upper := int(top[l+c])*(256-fx) + int(top[r+c])*fx
				lower := int(bottom[l+c])*(256-fx) + int(bottom[r+c])*fx
				row[x*4+c] = byte((upper*(256-fy) + lower*fy + 1<<15) >> 16)
			}
		}
	}

	frame.Width, frame.Height, frame.Stride, frame.Pixels = w, h, w*4, out
	return frame, nil
}
