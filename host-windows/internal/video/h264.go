package video

// H264AccessUnits splits an Annex B H.264 byte stream into access units, the
// unit the ffmpeg encoder returns per input frame (SPEC-003, codec H.264). It is
// pure logic, so the framing is tested without running an encoder.
//
// An access unit is returned once the next picture's first NAL unit is complete;
// Flush ends the stream, appending the buffered NAL to the pending unit.
type H264AccessUnits struct {
	buf      []byte
	au       []byte
	hasSlice bool
}

const (
	nalTypeSlice    = 1
	nalTypeIDR      = 5
	nalTypeAUD      = 9
	annexBStartCode = "\x00\x00\x00\x01"
)

// Feed appends data and returns every access unit completed by it. The caller
// keeps the returned slices.
func (p *H264AccessUnits) Feed(data []byte) [][]byte {
	p.buf = append(p.buf, data...)
	var units [][]byte
	for {
		start, next := nextNAL(p.buf)
		if start < 0 || next < 0 {
			break // no complete NAL yet
		}
		nalu := p.buf[start:next]
		p.buf = p.buf[next:]
		if unit := p.add(nalu); unit != nil {
			units = append(units, unit)
		}
	}
	return units
}

// Flush ends the stream: the buffered NAL is appended and the pending access
// unit is returned.
func (p *H264AccessUnits) Flush() []byte {
	if off := startCodeEnd(p.buf); off > 0 {
		p.au = append(p.au, annexBStartCode...)
		p.au = append(p.au, p.buf[off:]...)
		p.buf = nil
	}
	if len(p.au) == 0 {
		return nil
	}
	unit := p.au
	p.au, p.hasSlice = nil, false
	return unit
}

// add appends one NAL unit and returns the access unit it completed, if any.
func (p *H264AccessUnits) add(nalu []byte) []byte {
	if len(nalu) == 0 {
		return nil
	}
	nalType := nalu[0] & 0x1f
	startsPicture := (nalType == nalTypeSlice || nalType == nalTypeIDR) && firstSlice(nalu)
	var completed []byte
	switch {
	case nalType == nalTypeAUD:
		completed = p.flush()
	case startsPicture && p.hasSlice:
		completed = p.flush()
	}
	p.au = append(p.au, annexBStartCode...)
	p.au = append(p.au, nalu...)
	if nalType == nalTypeSlice || nalType == nalTypeIDR {
		p.hasSlice = true
	}
	return completed
}

func (p *H264AccessUnits) flush() []byte {
	if len(p.au) == 0 {
		return nil
	}
	unit := p.au
	p.au, p.hasSlice = nil, false
	return unit
}

// nextNAL returns the payload bounds of the first NAL unit and the offset where
// the next one starts, or -1 when there is no complete NAL in buf.
func nextNAL(buf []byte) (start, next int) {
	start = startCodeEnd(buf)
	if start < 0 {
		return -1, -1
	}
	for i := start; i+3 <= len(buf); i++ {
		if buf[i] == 0 && buf[i+1] == 0 && (buf[i+2] == 1 || (i+4 <= len(buf) && buf[i+2] == 0 && buf[i+3] == 1)) {
			return start, i
		}
	}
	// The NAL is complete at the end of the buffer: no next start code yet.
	return start, -1
}

// startCodeEnd returns the offset just after the first Annex B start code, or -1.
func startCodeEnd(buf []byte) int {
	for i := 0; i+3 <= len(buf); i++ {
		if buf[i] == 0 && buf[i+1] == 0 {
			if buf[i+2] == 1 {
				return i + 3
			}
			if i+4 <= len(buf) && buf[i+2] == 0 && buf[i+3] == 1 {
				return i + 4
			}
		}
	}
	return -1
}

// firstSlice reports whether the slice NAL carries first_mb_in_slice = 0: the
// first Exp-Golomb code of the slice header is 1, so the top bit is set.
func firstSlice(nalu []byte) bool {
	return len(nalu) >= 2 && nalu[1]&0x80 != 0
}

// IsKeyframe reports whether the access unit contains an IDR slice.
func IsKeyframe(unit []byte) bool {
	for {
		start, next := nextNAL(unit)
		if start < 0 {
			return false
		}
		if unit[start]&0x1f == nalTypeIDR {
			return true
		}
		if next < 0 {
			return false
		}
		unit = unit[next:]
	}
}
