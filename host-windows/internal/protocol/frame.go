package protocol

import (
	"encoding/binary"
	"errors"
	"io"
)

// FrameHeader represents the 6-byte binary envelope preceding every payload.
type FrameHeader struct {
	Type   MessageType
	Flags  uint8
	Length uint32
}

// Frame pairs a validated header with its raw payload bytes.
type Frame struct {
	Header  FrameHeader
	Payload []byte
}

// ReadHeader reads and validates a 6-byte frame header without reading the payload.
// If the stream ends cleanly before the first byte, io.EOF is returned unchanged.
// If the stream ends mid-header, ErrMalformedFrame is returned.
func ReadHeader(r io.Reader) (FrameHeader, error) {
	var raw [HeaderSize]byte
	if _, err := io.ReadFull(r, raw[:]); err != nil {
		if errors.Is(err, io.EOF) {
			return FrameHeader{}, io.EOF
		}
		if errors.Is(err, io.ErrUnexpectedEOF) {
			return FrameHeader{}, wrapError(ErrMalformedFrame, "truncated frame header")
		}
		return FrameHeader{}, err
	}

	h := FrameHeader{
		Type:   MessageType(raw[0]),
		Flags:  raw[1],
		Length: binary.BigEndian.Uint32(raw[2:6]),
	}
	if h.Flags != 0 {
		return FrameHeader{}, wrapError(ErrNonZeroFlags, "flags=0x%02x", h.Flags)
	}
	if h.Length > MaxPayloadSize {
		return FrameHeader{}, wrapError(ErrPayloadTooLarge, "length=%d max=%d", h.Length, MaxPayloadSize)
	}
	return h, nil
}

// ReadFrame reads a complete frame from r. Oversized payloads and non-zero flags
// fail during header inspection before any payload bytes are allocated or read.
func ReadFrame(r io.Reader) (Frame, error) {
	h, err := ReadHeader(r)
	if err != nil {
		return Frame{}, err
	}
	if h.Length == 0 {
		return Frame{Header: h}, nil
	}

	payload := make([]byte, h.Length)
	if _, err := io.ReadFull(r, payload); err != nil {
		if errors.Is(err, io.EOF) || errors.Is(err, io.ErrUnexpectedEOF) {
			return Frame{}, wrapError(ErrMalformedFrame, "truncated payload for type 0x%02x", uint8(h.Type))
		}
		return Frame{}, err
	}
	return Frame{Header: h, Payload: payload}, nil
}

// EncodeFrame serializes a frame header and payload into a single byte slice.
func EncodeFrame(msgType MessageType, payload []byte) ([]byte, error) {
	if uint64(len(payload)) > uint64(MaxPayloadSize) {
		return nil, wrapError(ErrPayloadTooLarge, "length=%d max=%d", len(payload), MaxPayloadSize)
	}
	out := make([]byte, HeaderSize+len(payload))
	out[0] = uint8(msgType)
	out[1] = 0
	binary.BigEndian.PutUint32(out[2:6], uint32(len(payload)))
	copy(out[HeaderSize:], payload)
	return out, nil
}

// WriteFrame writes a framed payload to w as a single Write call to reduce TCP fragmentation.
func WriteFrame(w io.Writer, msgType MessageType, payload []byte) error {
	raw, err := EncodeFrame(msgType, payload)
	if err != nil {
		return err
	}
	_, err = w.Write(raw)
	return err
}
