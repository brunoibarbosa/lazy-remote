package video

import (
	"bytes"
	"testing"
)

func nal(header byte, payload ...byte) []byte {
	return append([]byte{0, 0, 0, 1, header}, payload...)
}

func concat(parts ...[]byte) []byte {
	return bytes.Join(parts, nil)
}

// SPEC-003 codec H.264: one access unit per picture. A unit is complete when the
// next picture's first slice arrives, so a picture's NALs stay together.
func TestH264AccessUnitsSplitsPictures(t *testing.T) {
	var p H264AccessUnits
	if units := p.Feed(concat(nal(0x67, 1), nal(0x68, 1), nal(0x65, 0x80, 1))); len(units) != 0 {
		t.Fatalf("incomplete picture produced %d units", len(units))
	}
	units := p.Feed(concat(nal(0x65, 0x80, 2), nal(0x41, 0x80)))
	if len(units) != 1 {
		t.Fatalf("units = %d, want 1 when the next picture starts", len(units))
	}
	if !IsKeyframe(units[0]) {
		t.Fatal("first unit should be a keyframe (IDR)")
	}
	last := p.Flush()
	if last == nil || !IsKeyframe(last) {
		t.Fatalf("pending unit = %v, want the second IDR", last)
	}
}

func TestH264AccessUnitsKeepsSlicesOfOnePicture(t *testing.T) {
	var p H264AccessUnits
	units := p.Feed(concat(nal(0x65, 0x80), nal(0x41, 0x40), nal(0x41, 0x80), nal(0x41, 0x40)))
	if len(units) != 1 {
		t.Fatalf("units = %d, want 1 completed picture", len(units))
	}
	if got := bytes.Count(units[0], []byte{0, 0, 0, 1}); got != 2 {
		t.Fatalf("NAL units in the access unit = %d, want 2 (IDR and its second slice)", got)
	}
	if IsKeyframe(nal(0x41, 0x80)) {
		t.Fatal("a non-IDR slice is not a keyframe")
	}
}

func TestH264AccessUnitsHonoursAUD(t *testing.T) {
	var p H264AccessUnits
	if units := p.Feed(concat(nal(0x09), nal(0x67, 1), nal(0x68, 1), nal(0x65, 0x80))); len(units) != 0 {
		t.Fatalf("AUD before any picture produced %d units", len(units))
	}
	units := p.Feed(concat(nal(0x09), nal(0x67, 1)))
	if len(units) != 1 {
		t.Fatalf("units = %d, want 1 completed by the next AUD", len(units))
	}
	if !IsKeyframe(units[0]) {
		t.Fatal("unit after SPS/PPS/IDR should be a keyframe")
	}
}

func TestH264AccessUnitsHandlesThreeByteStartCodes(t *testing.T) {
	var p H264AccessUnits
	units := p.Feed(concat(
		[]byte{0, 0, 1, 0x65, 0x80},
		[]byte{0, 0, 1, 0x41, 0x80},
		[]byte{0, 0, 1, 0x41, 0x80},
	))
	if len(units) != 1 {
		t.Fatalf("units = %d, want 1", len(units))
	}
}

func TestH264AccessUnitsAcceptsArbitraryChunks(t *testing.T) {
	stream := concat(nal(0x67, 1), nal(0x65, 0x80, 1), nal(0x65, 0x80, 2), nal(0x65, 0x80, 3))
	var p H264AccessUnits
	var units [][]byte
	for _, b := range stream {
		units = append(units, p.Feed([]byte{b})...)
	}
	if last := p.Flush(); last != nil {
		units = append(units, last)
	}
	// The final unit merges whatever was still buffered at the end of the stream.
	if len(units) != 2 {
		t.Fatalf("units = %d, want 2 regardless of chunking", len(units))
	}
}
