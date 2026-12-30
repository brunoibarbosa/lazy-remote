package video_test

import (
	"errors"
	"slices"
	"testing"

	"lazy-remote/host-windows/internal/fakes"
	"lazy-remote/host-windows/internal/protocol"
	"lazy-remote/host-windows/internal/video"
)

// SPEC-003 AC-5: only the explicit h264 option runs the function that starts the
// external encoder. Without it the host offers JPEG alone and starts no process,
// whether or not ffmpeg is installed.
func TestSelectEncoder(t *testing.T) {
	external := &fakes.FakeEncoder{CodecID: protocol.CodecH264}
	for _, tc := range []struct {
		title, name string
		starts      int
		codecs      []protocol.Codec
	}{
		{"without the option", video.DefaultCodecName, 0, []protocol.Codec{protocol.CodecJPEG}},
		{"jpeg", "jpeg", 0, []protocol.Codec{protocol.CodecJPEG}},
		// SPEC-003 "Codec" also lists JPEG beside H.264; the host does not offer it today.
		{"h264", "h264", 1, []protocol.Codec{protocol.CodecH264}},
	} {
		t.Run(tc.title, func(t *testing.T) {
			starts := 0
			encoder, codecs, err := video.SelectEncoder(tc.name, func() (video.Encoder, error) {
				starts++
				return external, nil
			})
			if err != nil {
				t.Fatalf("SelectEncoder(%q): %v", tc.name, err)
			}
			if starts != tc.starts {
				t.Fatalf("H.264 started %d times, want %d", starts, tc.starts)
			}
			if !slices.Equal(codecs, tc.codecs) {
				t.Fatalf("offered codecs = %v, want %v", codecs, tc.codecs)
			}
			if got := encoder.Codec(); got != tc.codecs[0] {
				t.Fatalf("encoder codec = %d, want %d", got, tc.codecs[0])
			}
			if started := encoder == video.Encoder(external); started != (tc.starts == 1) {
				t.Fatalf("encoder is the external one = %v, want %v", started, tc.starts == 1)
			}
		})
	}

	t.Run("h264 that does not start", func(t *testing.T) {
		failure := errors.New("no ffmpeg")
		encoder, codecs, err := video.SelectEncoder("h264", func() (video.Encoder, error) { return nil, failure })
		if !errors.Is(err, failure) || encoder != nil || codecs != nil {
			t.Fatalf("SelectEncoder = %v, %v, %v; want only the start error", encoder, codecs, err)
		}
	})

	t.Run("unknown name", func(t *testing.T) {
		for _, name := range []string{"", "H264", "vp9"} {
			encoder, codecs, err := video.SelectEncoder(name, func() (video.Encoder, error) {
				t.Fatalf("%q started H.264", name)
				return nil, nil
			})
			if !errors.Is(err, video.ErrUnknownCodec) || encoder != nil || codecs != nil {
				t.Fatalf("SelectEncoder(%q) = %v, %v, %v; want ErrUnknownCodec", name, encoder, codecs, err)
			}
		}
	})
}
