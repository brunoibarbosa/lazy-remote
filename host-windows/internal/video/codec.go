package video

import (
	"errors"

	"lazy-remote/host-windows/internal/protocol"
)

// DefaultCodecName is the value of the -codec option when the user gives none.
const DefaultCodecName = "jpeg"

// ErrUnknownCodec reports a -codec value the host does not know.
var ErrUnknownCodec = errors.New("video: unknown codec")

// SelectEncoder builds the encoder named by the -codec option and returns it with
// the codecs the host offers in Hello. startH264, which runs an external process,
// is called only for "h264".
func SelectEncoder(name string, startH264 func() (Encoder, error)) (Encoder, []protocol.Codec, error) {
	switch name {
	case "jpeg":
		return NewJPEGEncoder(), []protocol.Codec{protocol.CodecJPEG}, nil
	case "h264":
		encoder, err := startH264()
		if err != nil {
			return nil, nil, err
		}
		return encoder, []protocol.Codec{protocol.CodecH264}, nil
	default:
		return nil, nil, ErrUnknownCodec
	}
}
