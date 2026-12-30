package protocol_test

import (
	"bytes"
	"errors"
	"io"
	"net"
	"net/netip"
	"reflect"
	"strings"
	"testing"

	"lazy-remote/host-windows/internal/protocol"
)

// TestRoundTripOverPipe verifies SPEC-001 AC-1 and SPEC-001 AC-15:
// all message types round-trip over an in-memory net.Pipe without real sockets.
func TestRoundTripOverPipe(t *testing.T) {
	var token [protocol.TokenLength]byte
	for i := range token {
		token[i] = byte(255 - i)
	}
	var pin [protocol.PINLength]byte
	copy(pin[:], "007419")

	messages := []protocol.Message{
		protocol.Hello{Version: protocol.Version, Role: protocol.RoleHost, Codecs: []protocol.Codec{}},
		protocol.Hello{Version: protocol.Version, Role: protocol.RoleClient, Codecs: []protocol.Codec{protocol.CodecH264, protocol.CodecJPEG}},
		protocol.PairRequest{PIN: pin},
		protocol.PairRequest{PIN: pin, PhoneName: strings.Repeat("a", protocol.MaxPhoneNameBytes)},
		protocol.AuthorizedRequest{},
		protocol.ResumeRequest{Token: token},
		protocol.SessionAccepted{Token: token, HeartbeatMS: 1000, TimeoutMS: 3000, ReconnectWindowMS: 30000, Authorized: true},
		protocol.SessionAccepted{Token: token, ComputerName: "NOTEBOOK-SALÃO"},
		protocol.AuthRejected{Reason: protocol.AuthRejectPINInvalid, RetryAfterMS: 0},
		protocol.AuthRejected{Reason: protocol.AuthRejectPINRequired},
		protocol.Close{Reason: protocol.CloseReplaced},
		protocol.Ping{SentUS: 0},
		protocol.Pong{EchoUS: 123, ResponderUS: 456},
		protocol.StreamConfig{ConfigID: 2, Codec: protocol.CodecH264, FrameW: 1280, FrameH: 720, DesktopW: 1280, DesktopH: 720, TargetFPS: 30},
		protocol.VideoFrame{ConfigID: 2, CaptureUS: 99, Keyframe: false, Data: []byte{}},
		protocol.VideoFrame{ConfigID: 2, CaptureUS: 100, Keyframe: true, Data: []byte{0x00, 0x00, 0x00, 0x01, 0x67}},
		protocol.KeyframeRequest{},
		protocol.CursorPosition{ConfigID: 2, X: -100, Y: 2048, Visible: false},
		protocol.VideoState{State: protocol.VideoStatePaused},
		protocol.VideoState{State: protocol.VideoStateCaptureFailed},
		protocol.VideoPause{},
		protocol.VideoResume{},
		protocol.MonitorList{VirtualX: -2560, VirtualY: -300, VirtualW: 4480, VirtualH: 1440, Source: 3, Monitors: []protocol.MonitorInfo{
			{Index: 1, X: 0, Y: 0, W: 1920, H: 1080, Scale: 100, Primary: true},
			{Index: 2, X: -2560, Y: -300, W: 2560, H: 1440, Scale: 150},
			{Index: 3, X: 1920, Y: 0, W: 0, H: 0, Scale: 0},
		}},
		protocol.MonitorSelect{Source: 255},
		protocol.MouseMoveRelative{Seq: 1, DX: -2048, DY: 2048},
		protocol.MouseMoveAbsolute{Seq: 2, ConfigID: 2, X: 0, Y: 719},
		protocol.MouseButton{Seq: 3, Button: protocol.MouseButtonMiddle, Pressed: protocol.StateReleased},
		protocol.MouseWheel{Seq: 4, Axis: protocol.WheelAxisHorizontal, Delta: 1200},
		protocol.Key{Seq: 5, Key: 0x007B, Pressed: protocol.StatePressed},
		protocol.Text{Seq: 6, Text: strings.Repeat("a", protocol.MaxTextBytes)},
		protocol.Text{Seq: 7, Text: "Ação rápida 🚀"},
		protocol.ReleaseAll{Seq: 8},
		protocol.InputAck{LastSeq: 8, AppliedUS: 55555},
		protocol.InputRejected{Seq: 8, Reason: protocol.InputRejectStaleConfig},
		protocol.KeyPosition{Seq: 9, Position: 0xE05D, Pressed: protocol.StatePressed},
	}

	c1, c2 := net.Pipe()
	defer c1.Close()
	defer c2.Close()

	errCh := make(chan error, 1)
	go func() {
		for _, m := range messages {
			if err := protocol.WriteMessage(c1, m); err != nil {
				errCh <- err
				return
			}
		}
		errCh <- c1.Close()
	}()

	for i, want := range messages {
		got, err := protocol.ReadMessage(c2)
		if err != nil {
			t.Fatalf("message[%d] (%T) read failed: %v", i, want, err)
		}
		if !reflect.DeepEqual(got, want) {
			t.Errorf("message[%d] mismatch:\n got: %#v\nwant: %#v", i, got, want)
		}
	}

	if _, err := protocol.ReadMessage(c2); !errors.Is(err, io.EOF) {
		t.Errorf("expected io.EOF after final message, got %v", err)
	}
	if err := <-errCh; err != nil {
		t.Fatalf("writer failed: %v", err)
	}
}

// TestPreAuthAllowedMessages verifies SPEC-001 AC-4: only PairRequest, ResumeRequest, AuthorizedRequest,
// Ping, Pong, and Close are permitted before SessionAccepted.
func TestPreAuthAllowedMessages(t *testing.T) {
	allowed := map[protocol.MessageType]bool{
		protocol.MsgPairRequest:       true,
		protocol.MsgResumeRequest:     true,
		protocol.MsgAuthorizedRequest: true,
		protocol.MsgPing:              true,
		protocol.MsgPong:              true,
		protocol.MsgClose:             true,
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
		if got := protocol.IsPreAuthAllowed(mt); got != allowed[mt] {
			t.Errorf("IsPreAuthAllowed(0x%02x) = %v, want %v", uint8(mt), got, allowed[mt])
		}
	}
}

// TestPriorityWriterDrainsControlBeforeVideo verifies SPEC-001 AC-6:
// CursorPosition, InputAck, Pong, and Close are always written before a pending VideoFrame,
// no control message is dropped, and the single-slot video queue does not overwrite encoded frames.
func TestPriorityWriterDrainsControlBeforeVideo(t *testing.T) {
	pw := protocol.NewPriorityWriter()

	vf1 := protocol.VideoFrame{ConfigID: 1, CaptureUS: 100, Keyframe: true, Data: []byte{1, 2, 3}}
	accepted, err := pw.EnqueueVideo(vf1)
	if err != nil || !accepted {
		t.Fatalf("first EnqueueVideo = (%v, %v), want (true, nil)", accepted, err)
	}
	if !pw.HasPendingVideo() {
		t.Fatal("HasPendingVideo = false after EnqueueVideo")
	}

	// Second video frame while one is pending must be rejected without overwriting vf1.
	vf2 := protocol.VideoFrame{ConfigID: 1, CaptureUS: 200, Keyframe: false, Data: []byte{9, 9, 9}}
	accepted, err = pw.EnqueueVideo(vf2)
	if err != nil || accepted {
		t.Fatalf("second EnqueueVideo = (%v, %v), want (false, nil)", accepted, err)
	}

	// Enqueue control messages after the video frame.
	ctrlMsgs := []protocol.Message{
		protocol.CursorPosition{ConfigID: 1, X: 10, Y: 20, Visible: true},
		protocol.InputAck{LastSeq: 5, AppliedUS: 500},
		protocol.Pong{EchoUS: 10, ResponderUS: 20},
		protocol.Close{Reason: protocol.CloseEndedByHost},
	}
	for _, m := range ctrlMsgs {
		if err := pw.EnqueueControl(m); err != nil {
			t.Fatalf("EnqueueControl(%T): %v", m, err)
		}
	}

	var out bytes.Buffer
	// Drain 5 frames: all 4 control messages must come first, then vf1.
	for i := 0; i < 5; i++ {
		if err := pw.WriteNext(&out); err != nil {
			t.Fatalf("WriteNext[%d]: %v", i, err)
		}
	}
	if pw.HasPendingVideo() {
		t.Error("HasPendingVideo = true after draining video frame")
	}

	r := bytes.NewReader(out.Bytes())
	wantOrder := append(ctrlMsgs, vf1)
	for i, want := range wantOrder {
		got, err := protocol.ReadMessage(r)
		if err != nil {
			t.Fatalf("ReadMessage[%d]: %v", i, err)
		}
		if !reflect.DeepEqual(got, want) {
			t.Errorf("order[%d] mismatch:\n got: %#v\nwant: %#v", i, got, want)
		}
	}

	pw.Close()
	if err := pw.WriteNext(&out); !errors.Is(err, io.EOF) {
		t.Errorf("WriteNext after Close = %v, want io.EOF", err)
	}
	if err := pw.EnqueueControl(protocol.Ping{}); !errors.Is(err, protocol.ErrWriterClosed) {
		t.Errorf("EnqueueControl after Close = %v, want ErrWriterClosed", err)
	}
}

// TestInputOutOfDomainDecodesForInputRejected verifies SPEC-001 AC-7:
// input domain violations decode cleanly so the host can reply InputRejected instead of closing.
func TestInputOutOfDomainDecodesForInputRejected(t *testing.T) {
	// MouseButton with button=9, pressed=2 -> structurally valid wire frame, domain invalid.
	btn := protocol.MouseButton{Seq: 1, Button: 9, Pressed: 2}
	raw, err := protocol.EncodeMessage(btn)
	if err != nil {
		t.Fatalf("EncodeMessage(btn): %v", err)
	}
	decoded, err := protocol.ReadMessage(bytes.NewReader(raw))
	if err != nil {
		t.Fatalf("ReadMessage(btn): %v", err)
	}
	gotBtn := decoded.(protocol.MouseButton)
	if gotBtn.Button.Valid() || gotBtn.Pressed.Valid() {
		t.Errorf("expected out-of-domain button/pressed to report Valid() == false: %#v", gotBtn)
	}

	// Text with 1025 bytes or control characters decodes cleanly for InputRejected validation.
	cases := []struct {
		name       string
		text       string
		wantOK     bool
		wantReason protocol.InputRejectReason
	}{
		{"empty", "", false, protocol.InputRejectOutOfRange},
		{"max_valid_1024", strings.Repeat("x", protocol.MaxTextBytes), true, 0},
		{"too_long_1025", strings.Repeat("x", protocol.MaxTextBytes+1), false, protocol.InputRejectOutOfRange},
		{"nul_control", "ab\x00cd", false, protocol.InputRejectInvalidText},
		{"newline_control", "line1\nline2", false, protocol.InputRejectInvalidText},
		{"del_control", "ab\x7fcd", false, protocol.InputRejectInvalidText},
		{"valid_unicode", "Olá, mundo! 123", true, 0},
	}

	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			msg := protocol.Text{Seq: 1, Text: tc.text}
			wire, err := protocol.EncodeMessage(msg)
			if err != nil {
				t.Fatalf("EncodeMessage: %v", err)
			}
			got, err := protocol.ReadMessage(bytes.NewReader(wire))
			if err != nil {
				t.Fatalf("ReadMessage: %v", err)
			}
			reason, ok := protocol.ValidateTextContent(got.(protocol.Text).Text)
			if ok != tc.wantOK || reason != tc.wantReason {
				t.Errorf("ValidateTextContent(%q) = (%v, %v), want (%v, %v)", tc.name, reason, ok, tc.wantReason, tc.wantOK)
			}
		})
	}
}

// TestIsAllowedLANAddr verifies SPEC-001 AC-14 and SPEC-002 AC-8: private and local IPv4/IPv6 ranges
// are accepted and public or invalid addresses are rejected.
func TestIsAllowedLANAddr(t *testing.T) {
	cases := []struct {
		addr string
		want bool
	}{
		{"10.0.0.1", true},
		{"10.255.255.254", true},
		{"172.15.255.255", false},
		{"172.16.0.1", true},
		{"172.31.255.254", true},
		{"172.32.0.1", false},
		{"192.168.0.10", true},
		{"169.254.1.2", true},
		{"127.0.0.1", true},
		{"8.8.8.8", false},
		{"1.1.1.1", false},
		{"203.0.113.5", false},
		{"fc00::1", true},
		{"fd12:3456:789a::1", true},
		{"fe80::1", true},
		{"::1", true},
		{"2001:db8::1", false},
		{"2606:4700:4700::1111", false},
		{"::ffff:192.168.0.23", true},
		{"::ffff:8.8.8.8", false},
	}

	for _, tc := range cases {
		ip := netip.MustParseAddr(tc.addr)
		if got := protocol.IsAllowedLANAddr(ip); got != tc.want {
			t.Errorf("IsAllowedLANAddr(%s) = %v, want %v", tc.addr, got, tc.want)
		}
	}

	if protocol.IsAllowedLANAddr(netip.Addr{}) {
		t.Error("IsAllowedLANAddr(invalid) = true, want false")
	}
}

// TestMonitorListEncodeRejectsInvalidDomain verifies SPEC-001 AC-16 on the encoding side:
// the host never emits a MonitorList the client would have to reject.
func TestMonitorListEncodeRejectsInvalidDomain(t *testing.T) {
	one := protocol.MonitorInfo{Index: 1, W: 1920, H: 1080, Scale: 100, Primary: true}
	many := make([]protocol.MonitorInfo, 256)
	for i := range many {
		many[i] = protocol.MonitorInfo{Index: uint8(i + 1)}
	}
	cases := map[string]protocol.MonitorList{
		"zero monitors":       {VirtualW: 1920, VirtualH: 1080},
		"source out of range": {Source: 2, Monitors: []protocol.MonitorInfo{one}},
		"index zero":          {Monitors: []protocol.MonitorInfo{{Index: 0}}},
		"duplicate index":     {Monitors: []protocol.MonitorInfo{one, one}},
		"more than 255":       {Monitors: many},
	}
	for name, ml := range cases {
		t.Run(name, func(t *testing.T) {
			if _, err := protocol.EncodeMessage(ml); !errors.Is(err, protocol.ErrInvalidFieldValue) {
				t.Fatalf("EncodeMessage err = %v, want %v", err, protocol.ErrInvalidFieldValue)
			}
		})
	}
}

// TestMonitorSelectIsNotInput verifies SPEC-001 AC-17 at the codec level: MonitorSelect
// carries no sequence number and is not an InputMessage.
func TestMonitorSelectIsNotInput(t *testing.T) {
	var msg protocol.Message = protocol.MonitorSelect{Source: 1}
	if _, ok := msg.(protocol.InputMessage); ok {
		t.Fatal("MonitorSelect must not implement InputMessage")
	}
	if protocol.IsPreAuthAllowed(protocol.MsgMonitorSelect) || protocol.IsPreAuthAllowed(protocol.MsgMonitorList) {
		t.Fatal("monitor messages must not be accepted before SessionAccepted")
	}
}

// SPEC-001 AC-2: a name the client could not send is refused before it reaches the wire, too.
func TestPairRequestNameIsCheckedWhenEncoding(t *testing.T) {
	pin := [protocol.PINLength]byte{'4', '8', '2', '9', '1', '3'}
	for name, want := range map[string]error{
		strings.Repeat("a", protocol.MaxPhoneNameBytes+1):       protocol.ErrInvalidFieldValue,
		strings.Repeat("é", protocol.MaxPhoneNameBytes/2) + "a": protocol.ErrInvalidFieldValue, // 33 characters, 65 bytes
		"\xff\xfe": protocol.ErrInvalidUTF8,
	} {
		if _, err := protocol.EncodeMessage(protocol.PairRequest{PIN: pin, PhoneName: name}); !errors.Is(err, want) {
			t.Errorf("EncodeMessage(name of %d bytes) err = %v, want %v", len(name), err, want)
		}
	}
}

// SPEC-001 AC-20: a computer name the client would refuse never reaches the wire.
func TestComputerNameIsCheckedWhenEncoding(t *testing.T) {
	for name, want := range map[string]error{
		strings.Repeat("a", protocol.MaxComputerNameBytes+1): protocol.ErrInvalidFieldValue,
		// 33 characters, 65 bytes
		strings.Repeat("é", protocol.MaxComputerNameBytes/2) + "a": protocol.ErrInvalidFieldValue,
		"\xff\xfe": protocol.ErrInvalidUTF8,
	} {
		if _, err := protocol.EncodeMessage(protocol.SessionAccepted{ComputerName: name}); !errors.Is(err, want) {
			t.Errorf("EncodeMessage(computer name of %d bytes) err = %v, want %v", len(name), err, want)
		}
	}
}
