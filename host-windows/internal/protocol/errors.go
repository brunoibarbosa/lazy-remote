package protocol

import (
	"errors"
	"fmt"
)

var (
	// ErrPayloadTooLarge indicates a frame payload exceeds MaxPayloadSize.
	ErrPayloadTooLarge = errors.New("protocol: payload exceeds maximum size")

	// ErrNonZeroFlags indicates a non-zero reserved flags byte in protocol v1.
	ErrNonZeroFlags = errors.New("protocol: non-zero reserved flags")

	// ErrUnknownMessageType indicates a frame type undefined in protocol v1.
	ErrUnknownMessageType = errors.New("protocol: unknown message type")

	// ErrMalformedFrame indicates a truncated header/payload or unexpected payload length.
	ErrMalformedFrame = errors.New("protocol: malformed frame")

	// ErrInvalidUTF8 indicates a str16 field containing invalid UTF-8 bytes.
	ErrInvalidUTF8 = errors.New("protocol: invalid utf-8 string")

	// ErrInvalidFieldValue indicates a non-input message field outside its allowed domain.
	ErrInvalidFieldValue = errors.New("protocol: invalid field value")

	// ErrInvalidSequence indicates an input event sequence number that does not match the expected value.
	ErrInvalidSequence = errors.New("protocol: out-of-order input sequence")
)

// Error wraps a sentinel protocol error with diagnostic context.
type Error struct {
	Kind   error
	Detail string
}

// Error implements the error interface.
func (e *Error) Error() string {
	if e.Detail == "" {
		return e.Kind.Error()
	}
	return fmt.Sprintf("%s: %s", e.Kind.Error(), e.Detail)
}

// Unwrap allows errors.Is matching against sentinel Kind errors.
func (e *Error) Unwrap() error {
	return e.Kind
}

func wrapError(kind error, format string, args ...any) error {
	return &Error{
		Kind:   kind,
		Detail: fmt.Sprintf(format, args...),
	}
}
