package protocol_test

import (
	"bytes"
	"encoding/hex"
	"encoding/json"
	"errors"
	"io"
	"net"
	"os"
	"path/filepath"
	"reflect"
	"testing"
	"testing/iotest"

	"lazy-remote/host-windows/internal/protocol"
)

type validVectorFile struct {
	Version int           `json:"version"`
	Vectors []validVector `json:"vectors"`
}

type validVector struct {
	Name   string         `json:"name"`
	Type   string         `json:"type"`
	Hex    string         `json:"hex"`
	Fields map[string]any `json:"fields"`
}

type invalidVectorFile struct {
	Version int             `json:"version"`
	Vectors []invalidVector `json:"vectors"`
}

type invalidVector struct {
	Name  string `json:"name"`
	Hex   string `json:"hex"`
	Error string `json:"error"`
	Note  string `json:"note"`
}

func testdataPath(t *testing.T, name string) string {
	t.Helper()
	return filepath.Join("..", "..", "..", "testdata", "protocol", name)
}

// TestValidVectorsContract verifies SPEC-001 AC-1 and AC-20: every message type encodes to
// the exact reference bytes and decodes from the exact reference bytes.
func TestValidVectorsContract(t *testing.T) {
	rawJSON, err := os.ReadFile(testdataPath(t, "valid-frames.json"))
	if err != nil {
		t.Fatalf("read valid-frames.json: %v", err)
	}
	var vf validVectorFile
	if err := json.Unmarshal(rawJSON, &vf); err != nil {
		t.Fatalf("unmarshal valid-frames.json: %v", err)
	}
	if vf.Version != int(protocol.Version) {
		t.Fatalf("vector file version = %d, want %d", vf.Version, protocol.Version)
	}

	coveredTypes := make(map[protocol.MessageType]bool)

	for _, vec := range vf.Vectors {
		t.Run(vec.Name, func(t *testing.T) {
			wantBytes, err := hex.DecodeString(vec.Hex)
			if err != nil {
				t.Fatalf("invalid hex %q: %v", vec.Hex, err)
			}
			wantMsg := buildExpectedMessage(t, vec.Type, vec.Fields)
			coveredTypes[wantMsg.Type()] = true

			gotMsg, err := protocol.ReadMessage(bytes.NewReader(wantBytes))
			if err != nil {
				t.Fatalf("ReadMessage(%s) failed: %v", vec.Name, err)
			}
			if !reflect.DeepEqual(gotMsg, wantMsg) {
				t.Errorf("decoded mismatch:\n got: %#v\nwant: %#v", gotMsg, wantMsg)
			}

			gotBytes, err := protocol.EncodeMessage(wantMsg)
			if err != nil {
				t.Fatalf("EncodeMessage(%s) failed: %v", vec.Name, err)
			}
			if !bytes.Equal(gotBytes, wantBytes) {
				t.Errorf("encoded bytes mismatch:\n got: %x\nwant: %x", gotBytes, wantBytes)
			}
		})
	}

	allTypes := []protocol.MessageType{
		protocol.MsgHello,
		protocol.MsgPairRequest,
		protocol.MsgResumeRequest,
		protocol.MsgSessionAccepted,
		protocol.MsgAuthRejected,
		protocol.MsgClose,
		protocol.MsgAuthorizedRequest,
		protocol.MsgPing,
		protocol.MsgPong,
		protocol.MsgStreamConfig,
		protocol.MsgVideoFrame,
		protocol.MsgKeyframeRequest,
		protocol.MsgCursorPosition,
		protocol.MsgVideoState,
		protocol.MsgVideoPause,
		protocol.MsgVideoResume,
		protocol.MsgMonitorList,
		protocol.MsgMonitorSelect,
		protocol.MsgMouseMoveRelative,
		protocol.MsgMouseMoveAbsolute,
		protocol.MsgMouseButton,
		protocol.MsgMouseWheel,
		protocol.MsgKey,
		protocol.MsgText,
		protocol.MsgReleaseAll,
		protocol.MsgInputAck,
		protocol.MsgInputRejected,
		protocol.MsgKeyPosition,
	}
	for _, mt := range allTypes {
		if !coveredTypes[mt] {
			t.Errorf("valid-frames.json missing vector for message type 0x%02x", uint8(mt))
		}
	}
}

// TestInvalidVectorsContract verifies SPEC-001 AC-2 and AC-20: malformed, oversized, non-zero-flag,
// unknown-type, and invalid-UTF-8 frames are rejected with the expected protocol error.
func TestInvalidVectorsContract(t *testing.T) {
	rawJSON, err := os.ReadFile(testdataPath(t, "invalid-frames.json"))
	if err != nil {
		t.Fatalf("read invalid-frames.json: %v", err)
	}
	var ivf invalidVectorFile
	if err := json.Unmarshal(rawJSON, &ivf); err != nil {
		t.Fatalf("unmarshal invalid-frames.json: %v", err)
	}

	errorKinds := map[string]error{
		"payload_too_large":   protocol.ErrPayloadTooLarge,
		"nonzero_flags":       protocol.ErrNonZeroFlags,
		"unknown_type":        protocol.ErrUnknownMessageType,
		"malformed_frame":     protocol.ErrMalformedFrame,
		"invalid_utf8":        protocol.ErrInvalidUTF8,
		"invalid_field_value": protocol.ErrInvalidFieldValue,
		"truncated_stream":    io.ErrUnexpectedEOF,
	}

	for _, vec := range ivf.Vectors {
		t.Run(vec.Name, func(t *testing.T) {
			raw, err := hex.DecodeString(vec.Hex)
			if err != nil {
				t.Fatalf("invalid hex %q: %v", vec.Hex, err)
			}
			wantErr, ok := errorKinds[vec.Error]
			if !ok {
				t.Fatalf("unknown expected error category %q", vec.Error)
			}

			// Verify over in-memory bytes.Reader.
			if msg, err := protocol.ReadMessage(bytes.NewReader(raw)); !errors.Is(err, wantErr) {
				t.Errorf("ReadMessage(bytes): got msg=%#v err=%v, want %v", msg, err, wantErr)
			}

			// Verify over net.Pipe (in-memory stream, no real network socket).
			client, server := net.Pipe()
			defer client.Close()
			defer server.Close()

			go func() {
				_, _ = client.Write(raw)
				_ = client.Close()
			}()

			if msg, err := protocol.ReadMessage(server); !errors.Is(err, wantErr) {
				t.Errorf("ReadMessage(net.Pipe): got msg=%#v err=%v, want %v", msg, err, wantErr)
			}
		})
	}
}

// TestLinkCutIsNotAProtocolError verifies SPEC-001 AC-18: a stream that ends early is a
// lost link, never a violation by the peer. TLS reports a record cut in transit as
// io.ErrUnexpectedEOF even between two frames.
func TestLinkCutIsNotAProtocolError(t *testing.T) {
	frame, err := protocol.EncodeMessage(protocol.Text{Seq: 1, Text: "abc"})
	if err != nil {
		t.Fatalf("EncodeMessage: %v", err)
	}
	for cut := 0; cut < len(frame); cut++ {
		r := io.MultiReader(bytes.NewReader(frame[:cut]), iotest.ErrReader(io.ErrUnexpectedEOF))
		for name, stream := range map[string]io.Reader{"eof": bytes.NewReader(frame[:cut]), "tls": r} {
			_, err := protocol.ReadMessage(stream)
			var violation *protocol.Error
			if err == nil || errors.As(err, &violation) {
				t.Errorf("%s after %d bytes: err = %v, want a link error", name, cut, err)
			}
		}
	}
}

// TestOversizedPayloadRejectedWithoutReadingPayload verifies SPEC-001 AC-2:
// a header claiming length > 4 MiB fails before reading any payload bytes.
func TestOversizedPayloadRejectedWithoutReadingPayload(t *testing.T) {
	// Type=0x31 (VideoFrame), Flags=0x00, Length=4194305 (0x00400001), followed by sentinel payload bytes.
	data := []byte{0x31, 0x00, 0x00, 0x40, 0x00, 0x01, 0xDE, 0xAD, 0xBE, 0xEF}
	r := &countingReader{r: bytes.NewReader(data)}

	_, err := protocol.ReadFrame(r)
	if !errors.Is(err, protocol.ErrPayloadTooLarge) {
		t.Fatalf("ReadFrame err = %v, want %v", err, protocol.ErrPayloadTooLarge)
	}
	if r.bytesRead != protocol.HeaderSize {
		t.Errorf("bytes read = %d, want exactly %d (header only)", r.bytesRead, protocol.HeaderSize)
	}
}

type countingReader struct {
	r         io.Reader
	bytesRead int
}

func (c *countingReader) Read(p []byte) (int, error) {
	n, err := c.r.Read(p)
	c.bytesRead += n
	return n, err
}

func buildExpectedMessage(t *testing.T, typ string, fields map[string]any) protocol.Message {
	t.Helper()

	u64 := func(k string) uint64 { return uint64(fields[k].(float64)) }
	i64 := func(k string) int64 { return int64(fields[k].(float64)) }
	str := func(k string) string { return fields[k].(string) }
	boolean := func(k string) bool { return fields[k].(bool) }
	hexBytes := func(k string) []byte {
		b, err := hex.DecodeString(str(k))
		if err != nil {
			t.Fatalf("decode hex field %s: %v", k, err)
		}
		return b
	}

	switch typ {
	case "Hello":
		rawCodecs := fields["codecs"].([]any)
		codecs := make([]protocol.Codec, len(rawCodecs))
		for i, c := range rawCodecs {
			codecs[i] = protocol.Codec(c.(float64))
		}
		return protocol.Hello{
			Version: uint16(u64("version")),
			Role:    protocol.Role(u64("role")),
			Codecs:  codecs,
		}
	case "PairRequest":
		var pin [protocol.PINLength]byte
		copy(pin[:], str("pin"))
		return protocol.PairRequest{PIN: pin, PhoneName: str("phone_name")}
	case "ResumeRequest":
		var tok [protocol.TokenLength]byte
		copy(tok[:], hexBytes("token"))
		return protocol.ResumeRequest{Token: tok}
	case "SessionAccepted":
		var tok [protocol.TokenLength]byte
		copy(tok[:], hexBytes("token"))
		return protocol.SessionAccepted{
			Token:             tok,
			HeartbeatMS:       uint16(u64("heartbeat_ms")),
			TimeoutMS:         uint16(u64("timeout_ms")),
			ReconnectWindowMS: uint32(u64("reconnect_window_ms")),
			Authorized:        boolean("authorized"),
			ComputerName:      str("computer_name"),
		}
	case "AuthRejected":
		return protocol.AuthRejected{
			Reason:       protocol.AuthRejectReason(u64("reason")),
			RetryAfterMS: uint32(u64("retry_after_ms")),
		}
	case "Close":
		return protocol.Close{Reason: protocol.CloseReason(u64("reason"))}
	case "AuthorizedRequest":
		return protocol.AuthorizedRequest{}
	case "Ping":
		return protocol.Ping{SentUS: u64("sent_us")}
	case "Pong":
		return protocol.Pong{EchoUS: u64("echo_us"), ResponderUS: u64("responder_us")}
	case "StreamConfig":
		return protocol.StreamConfig{
			ConfigID:  uint32(u64("config_id")),
			Codec:     protocol.Codec(u64("codec")),
			FrameW:    uint16(u64("frame_w")),
			FrameH:    uint16(u64("frame_h")),
			DesktopW:  uint16(u64("desktop_w")),
			DesktopH:  uint16(u64("desktop_h")),
			TargetFPS: uint8(u64("target_fps")),
		}
	case "VideoFrame":
		return protocol.VideoFrame{
			ConfigID:  uint32(u64("config_id")),
			CaptureUS: u64("capture_us"),
			Keyframe:  boolean("keyframe"),
			Data:      hexBytes("data"),
		}
	case "KeyframeRequest":
		return protocol.KeyframeRequest{}
	case "CursorPosition":
		return protocol.CursorPosition{
			ConfigID: uint32(u64("config_id")),
			X:        int32(i64("x")),
			Y:        int32(i64("y")),
			Visible:  boolean("visible"),
		}
	case "VideoState":
		return protocol.VideoState{State: protocol.VideoStateCode(u64("state"))}
	case "VideoPause":
		return protocol.VideoPause{}
	case "VideoResume":
		return protocol.VideoResume{}
	case "MonitorList":
		rawMonitors := fields["monitors"].([]any)
		monitors := make([]protocol.MonitorInfo, len(rawMonitors))
		for i, raw := range rawMonitors {
			m := raw.(map[string]any)
			monitors[i] = protocol.MonitorInfo{
				Index:   uint8(m["index"].(float64)),
				X:       int32(m["x"].(float64)),
				Y:       int32(m["y"].(float64)),
				W:       uint16(m["w"].(float64)),
				H:       uint16(m["h"].(float64)),
				Scale:   uint16(m["scale"].(float64)),
				Primary: m["primary"].(bool),
			}
		}
		return protocol.MonitorList{
			VirtualX: int32(i64("virtual_x")),
			VirtualY: int32(i64("virtual_y")),
			VirtualW: uint16(u64("virtual_w")),
			VirtualH: uint16(u64("virtual_h")),
			Source:   uint8(u64("source")),
			Monitors: monitors,
		}
	case "MonitorSelect":
		return protocol.MonitorSelect{Source: uint8(u64("source"))}
	case "MouseMoveRelative":
		return protocol.MouseMoveRelative{
			Seq: uint32(u64("seq")),
			DX:  int16(i64("dx")),
			DY:  int16(i64("dy")),
		}
	case "MouseMoveAbsolute":
		return protocol.MouseMoveAbsolute{
			Seq:      uint32(u64("seq")),
			ConfigID: uint32(u64("config_id")),
			X:        uint16(u64("x")),
			Y:        uint16(u64("y")),
		}
	case "MouseButton":
		return protocol.MouseButton{
			Seq:     uint32(u64("seq")),
			Button:  protocol.MouseButtonCode(u64("button")),
			Pressed: protocol.PressState(u64("pressed")),
		}
	case "MouseWheel":
		return protocol.MouseWheel{
			Seq:   uint32(u64("seq")),
			Axis:  protocol.WheelAxis(u64("axis")),
			Delta: int16(i64("delta")),
		}
	case "Key":
		return protocol.Key{
			Seq:     uint32(u64("seq")),
			Key:     uint16(u64("key")),
			Pressed: protocol.PressState(u64("pressed")),
		}
	case "Text":
		return protocol.Text{
			Seq:  uint32(u64("seq")),
			Text: str("text"),
		}
	case "ReleaseAll":
		return protocol.ReleaseAll{Seq: uint32(u64("seq"))}
	case "InputAck":
		return protocol.InputAck{
			LastSeq:   uint32(u64("last_seq")),
			AppliedUS: u64("applied_us"),
		}
	case "InputRejected":
		return protocol.InputRejected{
			Seq:    uint32(u64("seq")),
			Reason: protocol.InputRejectReason(u64("reason")),
		}
	case "KeyPosition":
		return protocol.KeyPosition{
			Seq:      uint32(u64("seq")),
			Position: uint16(u64("position")),
			Pressed:  protocol.PressState(u64("pressed")),
		}
	default:
		t.Fatalf("unsupported vector type %q", typ)
		return nil
	}
}
