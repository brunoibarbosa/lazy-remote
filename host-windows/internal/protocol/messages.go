package protocol

import (
	"encoding/binary"
	"io"
	"math"
	"unicode/utf8"
)

// Message is implemented by every typed message defined in the session protocol.
type Message interface {
	Type() MessageType
}

// InputMessage is implemented by every client-to-host input event carrying a sequence number.
type InputMessage interface {
	Message
	Sequence() uint32
}

// Hello declares protocol version, endpoint role, and supported video codecs.
type Hello struct {
	Version uint16
	Role    Role
	Codecs  []Codec
}

// Type returns MsgHello.
func (Hello) Type() MessageType { return MsgHello }

// PairRequest carries the 6-digit ASCII PIN for initial pairing and the name the phone wants to be known by.
type PairRequest struct {
	PIN       [PINLength]byte
	PhoneName string
}

// Type returns MsgPairRequest.
func (PairRequest) Type() MessageType { return MsgPairRequest }

// ResumeRequest carries a 32-byte session token for reconnection.
type ResumeRequest struct {
	Token [TokenLength]byte
}

// Type returns MsgResumeRequest.
func (ResumeRequest) Type() MessageType { return MsgResumeRequest }

// AuthorizedRequest asks to start a session with the key presented in the TLS handshake, without a PIN.
type AuthorizedRequest struct{}

// Type returns MsgAuthorizedRequest.
func (AuthorizedRequest) Type() MessageType { return MsgAuthorizedRequest }

// SessionAccepted confirms authentication and communicates session timing parameters.
type SessionAccepted struct {
	Token             [TokenLength]byte
	HeartbeatMS       uint16
	TimeoutMS         uint16
	ReconnectWindowMS uint32
	// Authorized tells the phone it may start the next session without a PIN.
	Authorized bool
	// ComputerName is what the computer is called, of at most MaxComputerNameBytes and maybe empty. It is only for
	// showing: the certificate says who the computer is (SPEC-012).
	ComputerName string
}

// Type returns MsgSessionAccepted.
func (SessionAccepted) Type() MessageType { return MsgSessionAccepted }

// AuthRejected declines pairing or reconnection with a structured reason.
type AuthRejected struct {
	Reason       AuthRejectReason
	RetryAfterMS uint32
}

// Type returns MsgAuthRejected.
func (AuthRejected) Type() MessageType { return MsgAuthRejected }

// Close signals explicit session termination without awaiting acknowledgement.
type Close struct {
	Reason CloseReason
}

// Type returns MsgClose.
func (Close) Type() MessageType { return MsgClose }

// Ping checks liveness and anchors monotonic clock-offset estimation.
type Ping struct {
	SentUS uint64
}

// Type returns MsgPing.
func (Ping) Type() MessageType { return MsgPing }

// Pong responds immediately to Ping with the echoed and local monotonic timestamps.
type Pong struct {
	EchoUS      uint64
	ResponderUS uint64
}

// Type returns MsgPong.
func (Pong) Type() MessageType { return MsgPong }

// StreamConfig describes the active video codec, frame geometry, and desktop geometry.
type StreamConfig struct {
	ConfigID  uint32
	Codec     Codec
	FrameW    uint16
	FrameH    uint16
	DesktopW  uint16
	DesktopH  uint16
	TargetFPS uint8
}

// Type returns MsgStreamConfig.
func (StreamConfig) Type() MessageType { return MsgStreamConfig }

// VideoFrame carries one encoded video access unit or JPEG image.
type VideoFrame struct {
	ConfigID  uint32
	CaptureUS uint64
	Keyframe  bool
	Data      []byte
}

// Type returns MsgVideoFrame.
func (VideoFrame) Type() MessageType { return MsgVideoFrame }

// KeyframeRequest requests an immediate keyframe from the host encoder.
type KeyframeRequest struct{}

// Type returns MsgKeyframeRequest.
func (KeyframeRequest) Type() MessageType { return MsgKeyframeRequest }

// CursorPosition communicates the host cursor coordinates in video frame pixels.
type CursorPosition struct {
	ConfigID uint32
	X        int32
	Y        int32
	Visible  bool
}

// Type returns MsgCursorPosition.
func (CursorPosition) Type() MessageType { return MsgCursorPosition }

// VideoState reports changes in stream availability (streaming, paused, protected screen, capture failure).
type VideoState struct {
	State VideoStateCode
}

// Type returns MsgVideoState.
func (VideoState) Type() MessageType { return MsgVideoState }

// VideoPause asks the host to pause video capture and transmission while keeping input active.
type VideoPause struct{}

// Type returns MsgVideoPause.
func (VideoPause) Type() MessageType { return MsgVideoPause }

// VideoResume asks the host to resume video capture and send a keyframe.
type VideoResume struct{}

// Type returns MsgVideoResume.
func (VideoResume) Type() MessageType { return MsgVideoResume }

// MonitorInfo describes one display in MonitorList, in physical pixels of the virtual desktop.
type MonitorInfo struct {
	Index   uint8
	X       int32
	Y       int32
	W       uint16
	H       uint16
	Scale   uint16
	Primary bool
}

// MonitorList announces the virtual desktop geometry, the displays, and the effective capture source.
// Source is SourceComposite (0) or the Index of one entry in Monitors.
type MonitorList struct {
	VirtualX int32
	VirtualY int32
	VirtualW uint16
	VirtualH uint16
	Source   uint8
	Monitors []MonitorInfo
}

// Type returns MsgMonitorList.
func (MonitorList) Type() MessageType { return MsgMonitorList }

// MonitorSelect asks the host to capture the composite (0) or one monitor index.
// It is not an input event: it carries no sequence number and is never acknowledged by InputAck.
type MonitorSelect struct {
	Source uint8
}

// Type returns MsgMonitorSelect.
func (MonitorSelect) Type() MessageType { return MsgMonitorSelect }

// MouseMoveRelative conveys a relative trackpad cursor displacement in desktop pixels.
type MouseMoveRelative struct {
	Seq uint32
	DX  int16
	DY  int16
}

// Type returns MsgMouseMoveRelative.
func (MouseMoveRelative) Type() MessageType { return MsgMouseMoveRelative }

// Sequence returns the event sequence number.
func (m MouseMoveRelative) Sequence() uint32 { return m.Seq }

// MouseMoveAbsolute conveys an absolute pointer target in video frame pixels.
type MouseMoveAbsolute struct {
	Seq      uint32
	ConfigID uint32
	X        uint16
	Y        uint16
}

// Type returns MsgMouseMoveAbsolute.
func (MouseMoveAbsolute) Type() MessageType { return MsgMouseMoveAbsolute }

// Sequence returns the event sequence number.
func (m MouseMoveAbsolute) Sequence() uint32 { return m.Seq }

// MouseButton conveys a mouse button press or release.
type MouseButton struct {
	Seq     uint32
	Button  MouseButtonCode
	Pressed PressState
}

// Type returns MsgMouseButton.
func (MouseButton) Type() MessageType { return MsgMouseButton }

// Sequence returns the event sequence number.
func (m MouseButton) Sequence() uint32 { return m.Seq }

// MouseWheel conveys vertical or horizontal scroll wheel movement in 1/120 notch units.
type MouseWheel struct {
	Seq   uint32
	Axis  WheelAxis
	Delta int16
}

// Type returns MsgMouseWheel.
func (MouseWheel) Type() MessageType { return MsgMouseWheel }

// Sequence returns the event sequence number.
func (m MouseWheel) Sequence() uint32 { return m.Seq }

// Key conveys a press or release for a key in the protocol's closed key table.
type Key struct {
	Seq     uint32
	Key     uint16
	Pressed PressState
}

// Type returns MsgKey.
func (Key) Type() MessageType { return MsgKey }

// Sequence returns the event sequence number.
func (m Key) Sequence() uint32 { return m.Seq }

// Text conveys Unicode text to be injected independently of the host keyboard layout.
type Text struct {
	Seq  uint32
	Text string
}

// Type returns MsgText.
func (Text) Type() MessageType { return MsgText }

// Sequence returns the event sequence number.
func (m Text) Sequence() uint32 { return m.Seq }

// ReleaseAll asks the host to release all keys and mouse buttons held by the session.
type ReleaseAll struct {
	Seq uint32
}

// Type returns MsgReleaseAll.
func (ReleaseAll) Type() MessageType { return MsgReleaseAll }

// Sequence returns the event sequence number.
func (m ReleaseAll) Sequence() uint32 { return m.Seq }

// KeyPosition conveys a press or release of a physical key by where it is on the keyboard, in the position format of
// Windows, so that the layout in use there decides what the key means.
type KeyPosition struct {
	Seq      uint32
	Position uint16
	Pressed  PressState
}

// Type returns MsgKeyPosition.
func (KeyPosition) Type() MessageType { return MsgKeyPosition }

// Sequence returns the event sequence number.
func (m KeyPosition) Sequence() uint32 { return m.Seq }

// InputAck cumulatively confirms all input events processed up to LastSeq.
type InputAck struct {
	LastSeq   uint32
	AppliedUS uint64
}

// Type returns MsgInputAck.
func (InputAck) Type() MessageType { return MsgInputAck }

// InputRejected reports that a single input event failed domain validation.
type InputRejected struct {
	Seq    uint32
	Reason InputRejectReason
}

// Type returns MsgInputRejected.
func (InputRejected) Type() MessageType { return MsgInputRejected }

// EncodeMessage encodes a typed Message into a complete framed byte slice.
func EncodeMessage(msg Message) ([]byte, error) {
	payload, err := EncodePayload(msg)
	if err != nil {
		return nil, err
	}
	return EncodeFrame(msg.Type(), payload)
}

// WriteMessage encodes and writes a typed Message to w.
func WriteMessage(w io.Writer, msg Message) error {
	raw, err := EncodeMessage(msg)
	if err != nil {
		return err
	}
	_, err = w.Write(raw)
	return err
}

// ReadMessage reads a single frame from r and decodes it into a typed Message.
func ReadMessage(r io.Reader) (Message, error) {
	frame, err := ReadFrame(r)
	if err != nil {
		return nil, err
	}
	return DecodeFrame(frame)
}

// EncodePayload serializes only the payload bytes of msg.
func EncodePayload(msg Message) ([]byte, error) {
	switch m := msg.(type) {
	case Hello:
		if !m.Role.Valid() {
			return nil, wrapError(ErrInvalidFieldValue, "hello role=%d", m.Role)
		}
		if len(m.Codecs) > math.MaxUint8 {
			return nil, wrapError(ErrInvalidFieldValue, "hello codec count=%d exceeds 255", len(m.Codecs))
		}
		buf := make([]byte, 4+len(m.Codecs))
		binary.BigEndian.PutUint16(buf[0:2], m.Version)
		buf[2] = uint8(m.Role)
		buf[3] = uint8(len(m.Codecs))
		for i, c := range m.Codecs {
			buf[4+i] = uint8(c)
		}
		return buf, nil

	case PairRequest:
		if !isASCIIPIN(m.PIN) {
			return nil, wrapError(ErrInvalidFieldValue, "pair request pin must be 6 ASCII digits")
		}
		if err := validateName("phone name", m.PhoneName, MaxPhoneNameBytes); err != nil {
			return nil, err
		}
		buf := make([]byte, 0, pairRequestMinSize+len(m.PhoneName))
		buf = append(buf, m.PIN[:]...)
		buf = binary.BigEndian.AppendUint16(buf, uint16(len(m.PhoneName)))
		return append(buf, m.PhoneName...), nil

	case ResumeRequest:
		buf := make([]byte, TokenLength)
		copy(buf, m.Token[:])
		return buf, nil

	case SessionAccepted:
		if err := validateName("computer name", m.ComputerName, MaxComputerNameBytes); err != nil {
			return nil, err
		}
		buf := make([]byte, sessionAcceptedMinSize+len(m.ComputerName))
		copy(buf[0:32], m.Token[:])
		binary.BigEndian.PutUint16(buf[32:34], m.HeartbeatMS)
		binary.BigEndian.PutUint16(buf[34:36], m.TimeoutMS)
		binary.BigEndian.PutUint32(buf[36:40], m.ReconnectWindowMS)
		if m.Authorized {
			buf[40] = 1
		}
		binary.BigEndian.PutUint16(buf[41:43], uint16(len(m.ComputerName)))
		copy(buf[sessionAcceptedMinSize:], m.ComputerName)
		return buf, nil

	case AuthRejected:
		if !m.Reason.Valid() {
			return nil, wrapError(ErrInvalidFieldValue, "auth rejected reason=%d", m.Reason)
		}
		buf := make([]byte, 5)
		buf[0] = uint8(m.Reason)
		binary.BigEndian.PutUint32(buf[1:5], m.RetryAfterMS)
		return buf, nil

	case Close:
		if !m.Reason.Valid() {
			return nil, wrapError(ErrInvalidFieldValue, "close reason=%d", m.Reason)
		}
		return []byte{uint8(m.Reason)}, nil

	case Ping:
		buf := make([]byte, 8)
		binary.BigEndian.PutUint64(buf[0:8], m.SentUS)
		return buf, nil

	case Pong:
		buf := make([]byte, 16)
		binary.BigEndian.PutUint64(buf[0:8], m.EchoUS)
		binary.BigEndian.PutUint64(buf[8:16], m.ResponderUS)
		return buf, nil

	case StreamConfig:
		if !m.Codec.Valid() {
			return nil, wrapError(ErrInvalidFieldValue, "stream config codec=%d", m.Codec)
		}
		buf := make([]byte, 14)
		binary.BigEndian.PutUint32(buf[0:4], m.ConfigID)
		buf[4] = uint8(m.Codec)
		binary.BigEndian.PutUint16(buf[5:7], m.FrameW)
		binary.BigEndian.PutUint16(buf[7:9], m.FrameH)
		binary.BigEndian.PutUint16(buf[9:11], m.DesktopW)
		binary.BigEndian.PutUint16(buf[11:13], m.DesktopH)
		buf[13] = m.TargetFPS
		return buf, nil

	case VideoFrame:
		if uint64(13+len(m.Data)) > uint64(MaxPayloadSize) {
			return nil, wrapError(ErrPayloadTooLarge, "video frame payload=%d max=%d", 13+len(m.Data), MaxPayloadSize)
		}
		buf := make([]byte, 13+len(m.Data))
		binary.BigEndian.PutUint32(buf[0:4], m.ConfigID)
		binary.BigEndian.PutUint64(buf[4:12], m.CaptureUS)
		if m.Keyframe {
			buf[12] = 1
		}
		copy(buf[13:], m.Data)
		return buf, nil

	case AuthorizedRequest, KeyframeRequest, VideoPause, VideoResume:
		return nil, nil

	case CursorPosition:
		buf := make([]byte, 13)
		binary.BigEndian.PutUint32(buf[0:4], m.ConfigID)
		binary.BigEndian.PutUint32(buf[4:8], uint32(m.X))
		binary.BigEndian.PutUint32(buf[8:12], uint32(m.Y))
		if m.Visible {
			buf[12] = 1
		}
		return buf, nil

	case VideoState:
		if !m.State.Valid() {
			return nil, wrapError(ErrInvalidFieldValue, "video state=%d", m.State)
		}
		return []byte{uint8(m.State)}, nil

	case MonitorList:
		if err := validateMonitorList(m); err != nil {
			return nil, err
		}
		buf := make([]byte, MonitorListHeaderSize+MonitorEntrySize*len(m.Monitors))
		binary.BigEndian.PutUint32(buf[0:4], uint32(m.VirtualX))
		binary.BigEndian.PutUint32(buf[4:8], uint32(m.VirtualY))
		binary.BigEndian.PutUint16(buf[8:10], m.VirtualW)
		binary.BigEndian.PutUint16(buf[10:12], m.VirtualH)
		buf[12] = uint8(len(m.Monitors))
		buf[13] = m.Source
		for i, mon := range m.Monitors {
			e := buf[MonitorListHeaderSize+i*MonitorEntrySize:]
			e[0] = mon.Index
			binary.BigEndian.PutUint32(e[1:5], uint32(mon.X))
			binary.BigEndian.PutUint32(e[5:9], uint32(mon.Y))
			binary.BigEndian.PutUint16(e[9:11], mon.W)
			binary.BigEndian.PutUint16(e[11:13], mon.H)
			binary.BigEndian.PutUint16(e[13:15], mon.Scale)
			if mon.Primary {
				e[15] = 1
			}
		}
		return buf, nil

	case MonitorSelect:
		return []byte{m.Source}, nil

	case MouseMoveRelative:
		buf := make([]byte, 8)
		binary.BigEndian.PutUint32(buf[0:4], m.Seq)
		binary.BigEndian.PutUint16(buf[4:6], uint16(m.DX))
		binary.BigEndian.PutUint16(buf[6:8], uint16(m.DY))
		return buf, nil

	case MouseMoveAbsolute:
		buf := make([]byte, 12)
		binary.BigEndian.PutUint32(buf[0:4], m.Seq)
		binary.BigEndian.PutUint32(buf[4:8], m.ConfigID)
		binary.BigEndian.PutUint16(buf[8:10], m.X)
		binary.BigEndian.PutUint16(buf[10:12], m.Y)
		return buf, nil

	case MouseButton:
		buf := make([]byte, 6)
		binary.BigEndian.PutUint32(buf[0:4], m.Seq)
		buf[4] = uint8(m.Button)
		buf[5] = uint8(m.Pressed)
		return buf, nil

	case MouseWheel:
		buf := make([]byte, 7)
		binary.BigEndian.PutUint32(buf[0:4], m.Seq)
		buf[4] = uint8(m.Axis)
		binary.BigEndian.PutUint16(buf[5:7], uint16(m.Delta))
		return buf, nil

	case Key:
		buf := make([]byte, 7)
		binary.BigEndian.PutUint32(buf[0:4], m.Seq)
		binary.BigEndian.PutUint16(buf[4:6], m.Key)
		buf[6] = uint8(m.Pressed)
		return buf, nil

	case Text:
		if !utf8.ValidString(m.Text) {
			return nil, wrapError(ErrInvalidUTF8, "text contains invalid UTF-8")
		}
		if len(m.Text) > math.MaxUint16 {
			return nil, wrapError(ErrInvalidFieldValue, "text length=%d exceeds u16", len(m.Text))
		}
		buf := make([]byte, 6+len(m.Text))
		binary.BigEndian.PutUint32(buf[0:4], m.Seq)
		binary.BigEndian.PutUint16(buf[4:6], uint16(len(m.Text)))
		copy(buf[6:], m.Text)
		return buf, nil

	case ReleaseAll:
		buf := make([]byte, 4)
		binary.BigEndian.PutUint32(buf[0:4], m.Seq)
		return buf, nil

	case KeyPosition:
		buf := make([]byte, 7)
		binary.BigEndian.PutUint32(buf[0:4], m.Seq)
		binary.BigEndian.PutUint16(buf[4:6], m.Position)
		buf[6] = uint8(m.Pressed)
		return buf, nil

	case InputAck:
		buf := make([]byte, 12)
		binary.BigEndian.PutUint32(buf[0:4], m.LastSeq)
		binary.BigEndian.PutUint64(buf[4:12], m.AppliedUS)
		return buf, nil

	case InputRejected:
		if !m.Reason.Valid() {
			return nil, wrapError(ErrInvalidFieldValue, "input rejected reason=%d", m.Reason)
		}
		buf := make([]byte, 5)
		binary.BigEndian.PutUint32(buf[0:4], m.Seq)
		buf[4] = uint8(m.Reason)
		return buf, nil

	default:
		return nil, wrapError(ErrUnknownMessageType, "unsupported Go message type %T", msg)
	}
}

// DecodeFrame parses a validated Frame into its typed Message representation.
func DecodeFrame(f Frame) (Message, error) {
	if f.Header.Flags != 0 {
		return nil, wrapError(ErrNonZeroFlags, "flags=0x%02x", f.Header.Flags)
	}
	if uint32(len(f.Payload)) != f.Header.Length {
		return nil, wrapError(ErrMalformedFrame, "header length=%d actual=%d", f.Header.Length, len(f.Payload))
	}
	if f.Header.Length > MaxPayloadSize {
		return nil, wrapError(ErrPayloadTooLarge, "length=%d max=%d", f.Header.Length, MaxPayloadSize)
	}

	p := f.Payload
	switch f.Header.Type {
	case MsgHello:
		if len(p) < 4 {
			return nil, wrapError(ErrMalformedFrame, "hello payload len=%d < 4", len(p))
		}
		role := Role(p[2])
		if !role.Valid() {
			return nil, wrapError(ErrInvalidFieldValue, "hello role=%d", role)
		}
		count := int(p[3])
		if len(p) != 4+count {
			return nil, wrapError(ErrMalformedFrame, "hello codec_count=%d payload len=%d", count, len(p))
		}
		codecs := make([]Codec, count)
		for i := 0; i < count; i++ {
			codecs[i] = Codec(p[4+i])
		}
		return Hello{
			Version: binary.BigEndian.Uint16(p[0:2]),
			Role:    role,
			Codecs:  codecs,
		}, nil

	case MsgPairRequest:
		if len(p) < pairRequestMinSize {
			return nil, wrapError(ErrMalformedFrame, "pair request len=%d < %d", len(p), pairRequestMinSize)
		}
		nameLen := int(binary.BigEndian.Uint16(p[PINLength:pairRequestMinSize]))
		if len(p) != pairRequestMinSize+nameLen {
			return nil, wrapError(ErrMalformedFrame, "pair request str16 len=%d payload len=%d", nameLen, len(p))
		}
		var pin [PINLength]byte
		copy(pin[:], p)
		if !isASCIIPIN(pin) {
			return nil, wrapError(ErrInvalidFieldValue, "pair request pin contains non-digit byte")
		}
		name := string(p[pairRequestMinSize:])
		if err := validateName("phone name", name, MaxPhoneNameBytes); err != nil {
			return nil, err
		}
		return PairRequest{PIN: pin, PhoneName: name}, nil

	case MsgAuthorizedRequest:
		if len(p) != 0 {
			return nil, wrapError(ErrMalformedFrame, "authorized request len=%d want 0", len(p))
		}
		return AuthorizedRequest{}, nil

	case MsgResumeRequest:
		if len(p) != TokenLength {
			return nil, wrapError(ErrMalformedFrame, "resume request len=%d want %d", len(p), TokenLength)
		}
		var tok [TokenLength]byte
		copy(tok[:], p)
		return ResumeRequest{Token: tok}, nil

	case MsgSessionAccepted:
		if len(p) < sessionAcceptedMinSize {
			return nil, wrapError(ErrMalformedFrame, "session accepted len=%d < %d", len(p), sessionAcceptedMinSize)
		}
		nameLen := int(binary.BigEndian.Uint16(p[41:sessionAcceptedMinSize]))
		if len(p) != sessionAcceptedMinSize+nameLen {
			return nil, wrapError(ErrMalformedFrame, "session accepted str16 len=%d payload len=%d", nameLen, len(p))
		}
		authorized, ok := decodeBoolByte(p[40])
		if !ok {
			return nil, wrapError(ErrInvalidFieldValue, "session accepted authorized=%d", p[40])
		}
		name := string(p[sessionAcceptedMinSize:])
		if err := validateName("computer name", name, MaxComputerNameBytes); err != nil {
			return nil, err
		}
		var tok [TokenLength]byte
		copy(tok[:], p[0:32])
		return SessionAccepted{
			Token:             tok,
			HeartbeatMS:       binary.BigEndian.Uint16(p[32:34]),
			TimeoutMS:         binary.BigEndian.Uint16(p[34:36]),
			ReconnectWindowMS: binary.BigEndian.Uint32(p[36:40]),
			Authorized:        authorized,
			ComputerName:      name,
		}, nil

	case MsgAuthRejected:
		if len(p) != 5 {
			return nil, wrapError(ErrMalformedFrame, "auth rejected len=%d want 5", len(p))
		}
		reason := AuthRejectReason(p[0])
		if !reason.Valid() {
			return nil, wrapError(ErrInvalidFieldValue, "auth rejected reason=%d", reason)
		}
		return AuthRejected{
			Reason:       reason,
			RetryAfterMS: binary.BigEndian.Uint32(p[1:5]),
		}, nil

	case MsgClose:
		if len(p) != 1 {
			return nil, wrapError(ErrMalformedFrame, "close len=%d want 1", len(p))
		}
		reason := CloseReason(p[0])
		if !reason.Valid() {
			return nil, wrapError(ErrInvalidFieldValue, "close reason=%d", reason)
		}
		return Close{Reason: reason}, nil

	case MsgPing:
		if len(p) != 8 {
			return nil, wrapError(ErrMalformedFrame, "ping len=%d want 8", len(p))
		}
		return Ping{SentUS: binary.BigEndian.Uint64(p[0:8])}, nil

	case MsgPong:
		if len(p) != 16 {
			return nil, wrapError(ErrMalformedFrame, "pong len=%d want 16", len(p))
		}
		return Pong{
			EchoUS:      binary.BigEndian.Uint64(p[0:8]),
			ResponderUS: binary.BigEndian.Uint64(p[8:16]),
		}, nil

	case MsgStreamConfig:
		if len(p) != 14 {
			return nil, wrapError(ErrMalformedFrame, "stream config len=%d want 14", len(p))
		}
		codec := Codec(p[4])
		if !codec.Valid() {
			return nil, wrapError(ErrInvalidFieldValue, "stream config codec=%d", codec)
		}
		return StreamConfig{
			ConfigID:  binary.BigEndian.Uint32(p[0:4]),
			Codec:     codec,
			FrameW:    binary.BigEndian.Uint16(p[5:7]),
			FrameH:    binary.BigEndian.Uint16(p[7:9]),
			DesktopW:  binary.BigEndian.Uint16(p[9:11]),
			DesktopH:  binary.BigEndian.Uint16(p[11:13]),
			TargetFPS: p[13],
		}, nil

	case MsgVideoFrame:
		if len(p) < 13 {
			return nil, wrapError(ErrMalformedFrame, "video frame len=%d < 13", len(p))
		}
		kf, ok := decodeBoolByte(p[12])
		if !ok {
			return nil, wrapError(ErrInvalidFieldValue, "video frame keyframe=%d", p[12])
		}
		data := make([]byte, len(p)-13)
		copy(data, p[13:])
		return VideoFrame{
			ConfigID:  binary.BigEndian.Uint32(p[0:4]),
			CaptureUS: binary.BigEndian.Uint64(p[4:12]),
			Keyframe:  kf,
			Data:      data,
		}, nil

	case MsgKeyframeRequest:
		if len(p) != 0 {
			return nil, wrapError(ErrMalformedFrame, "keyframe request len=%d want 0", len(p))
		}
		return KeyframeRequest{}, nil

	case MsgCursorPosition:
		if len(p) != 13 {
			return nil, wrapError(ErrMalformedFrame, "cursor position len=%d want 13", len(p))
		}
		vis, ok := decodeBoolByte(p[12])
		if !ok {
			return nil, wrapError(ErrInvalidFieldValue, "cursor position visible=%d", p[12])
		}
		return CursorPosition{
			ConfigID: binary.BigEndian.Uint32(p[0:4]),
			X:        int32(binary.BigEndian.Uint32(p[4:8])),
			Y:        int32(binary.BigEndian.Uint32(p[8:12])),
			Visible:  vis,
		}, nil

	case MsgVideoState:
		if len(p) != 1 {
			return nil, wrapError(ErrMalformedFrame, "video state len=%d want 1", len(p))
		}
		state := VideoStateCode(p[0])
		if !state.Valid() {
			return nil, wrapError(ErrInvalidFieldValue, "video state=%d", state)
		}
		return VideoState{State: state}, nil

	case MsgVideoPause:
		if len(p) != 0 {
			return nil, wrapError(ErrMalformedFrame, "video pause len=%d want 0", len(p))
		}
		return VideoPause{}, nil

	case MsgVideoResume:
		if len(p) != 0 {
			return nil, wrapError(ErrMalformedFrame, "video resume len=%d want 0", len(p))
		}
		return VideoResume{}, nil

	case MsgMonitorList:
		if len(p) < MonitorListHeaderSize {
			return nil, wrapError(ErrMalformedFrame, "monitor list len=%d < %d", len(p), MonitorListHeaderSize)
		}
		count := int(p[12])
		if len(p) != MonitorListHeaderSize+MonitorEntrySize*count {
			return nil, wrapError(ErrMalformedFrame, "monitor list monitor_count=%d payload len=%d", count, len(p))
		}
		ml := MonitorList{
			VirtualX: int32(binary.BigEndian.Uint32(p[0:4])),
			VirtualY: int32(binary.BigEndian.Uint32(p[4:8])),
			VirtualW: binary.BigEndian.Uint16(p[8:10]),
			VirtualH: binary.BigEndian.Uint16(p[10:12]),
			Source:   p[13],
			Monitors: make([]MonitorInfo, count),
		}
		for i := 0; i < count; i++ {
			e := p[MonitorListHeaderSize+i*MonitorEntrySize:]
			primary, ok := decodeBoolByte(e[15])
			if !ok {
				return nil, wrapError(ErrInvalidFieldValue, "monitor list primary=%d", e[15])
			}
			ml.Monitors[i] = MonitorInfo{
				Index:   e[0],
				X:       int32(binary.BigEndian.Uint32(e[1:5])),
				Y:       int32(binary.BigEndian.Uint32(e[5:9])),
				W:       binary.BigEndian.Uint16(e[9:11]),
				H:       binary.BigEndian.Uint16(e[11:13]),
				Scale:   binary.BigEndian.Uint16(e[13:15]),
				Primary: primary,
			}
		}
		if err := validateMonitorList(ml); err != nil {
			return nil, err
		}
		return ml, nil

	case MsgMonitorSelect:
		if len(p) != 1 {
			return nil, wrapError(ErrMalformedFrame, "monitor select len=%d want 1", len(p))
		}
		return MonitorSelect{Source: p[0]}, nil

	case MsgMouseMoveRelative:
		if len(p) != 8 {
			return nil, wrapError(ErrMalformedFrame, "mouse move relative len=%d want 8", len(p))
		}
		return MouseMoveRelative{
			Seq: binary.BigEndian.Uint32(p[0:4]),
			DX:  int16(binary.BigEndian.Uint16(p[4:6])),
			DY:  int16(binary.BigEndian.Uint16(p[6:8])),
		}, nil

	case MsgMouseMoveAbsolute:
		if len(p) != 12 {
			return nil, wrapError(ErrMalformedFrame, "mouse move absolute len=%d want 12", len(p))
		}
		return MouseMoveAbsolute{
			Seq:      binary.BigEndian.Uint32(p[0:4]),
			ConfigID: binary.BigEndian.Uint32(p[4:8]),
			X:        binary.BigEndian.Uint16(p[8:10]),
			Y:        binary.BigEndian.Uint16(p[10:12]),
		}, nil

	case MsgMouseButton:
		if len(p) != 6 {
			return nil, wrapError(ErrMalformedFrame, "mouse button len=%d want 6", len(p))
		}
		return MouseButton{
			Seq:     binary.BigEndian.Uint32(p[0:4]),
			Button:  MouseButtonCode(p[4]),
			Pressed: PressState(p[5]),
		}, nil

	case MsgMouseWheel:
		if len(p) != 7 {
			return nil, wrapError(ErrMalformedFrame, "mouse wheel len=%d want 7", len(p))
		}
		return MouseWheel{
			Seq:   binary.BigEndian.Uint32(p[0:4]),
			Axis:  WheelAxis(p[4]),
			Delta: int16(binary.BigEndian.Uint16(p[5:7])),
		}, nil

	case MsgKey:
		if len(p) != 7 {
			return nil, wrapError(ErrMalformedFrame, "key len=%d want 7", len(p))
		}
		return Key{
			Seq:     binary.BigEndian.Uint32(p[0:4]),
			Key:     binary.BigEndian.Uint16(p[4:6]),
			Pressed: PressState(p[6]),
		}, nil

	case MsgText:
		if len(p) < 6 {
			return nil, wrapError(ErrMalformedFrame, "text len=%d < 6", len(p))
		}
		strLen := int(binary.BigEndian.Uint16(p[4:6]))
		if len(p) != 6+strLen {
			return nil, wrapError(ErrMalformedFrame, "text str16 len=%d payload len=%d", strLen, len(p))
		}
		rawStr := p[6:]
		if !utf8.Valid(rawStr) {
			return nil, wrapError(ErrInvalidUTF8, "text contains invalid UTF-8 bytes")
		}
		return Text{
			Seq:  binary.BigEndian.Uint32(p[0:4]),
			Text: string(rawStr),
		}, nil

	case MsgReleaseAll:
		if len(p) != 4 {
			return nil, wrapError(ErrMalformedFrame, "release all len=%d want 4", len(p))
		}
		return ReleaseAll{Seq: binary.BigEndian.Uint32(p[0:4])}, nil

	case MsgKeyPosition:
		if len(p) != 7 {
			return nil, wrapError(ErrMalformedFrame, "key position len=%d want 7", len(p))
		}
		return KeyPosition{
			Seq:      binary.BigEndian.Uint32(p[0:4]),
			Position: binary.BigEndian.Uint16(p[4:6]),
			Pressed:  PressState(p[6]),
		}, nil

	case MsgInputAck:
		if len(p) != 12 {
			return nil, wrapError(ErrMalformedFrame, "input ack len=%d want 12", len(p))
		}
		return InputAck{
			LastSeq:   binary.BigEndian.Uint32(p[0:4]),
			AppliedUS: binary.BigEndian.Uint64(p[4:12]),
		}, nil

	case MsgInputRejected:
		if len(p) != 5 {
			return nil, wrapError(ErrMalformedFrame, "input rejected len=%d want 5", len(p))
		}
		reason := InputRejectReason(p[4])
		if !reason.Valid() {
			return nil, wrapError(ErrInvalidFieldValue, "input rejected reason=%d", reason)
		}
		return InputRejected{
			Seq:    binary.BigEndian.Uint32(p[0:4]),
			Reason: reason,
		}, nil

	default:
		return nil, wrapError(ErrUnknownMessageType, "type=0x%02x", uint8(f.Header.Type))
	}
}

// ValidateTextContent checks domain rules for a Text event payload:
// length between 1 and MaxTextBytes bytes and no ASCII control characters (U+0000-U+001F, U+007F).
func ValidateTextContent(s string) (InputRejectReason, bool) {
	if len(s) == 0 || len(s) > MaxTextBytes {
		return InputRejectOutOfRange, false
	}
	for _, r := range s {
		if (r >= 0x0000 && r <= 0x001F) || r == 0x007F {
			return InputRejectInvalidText, false
		}
	}
	return 0, true
}

const (
	// pairRequestMinSize is a PairRequest with an empty phone name: the PIN and the length of the name.
	pairRequestMinSize = PINLength + 2
	// sessionAcceptedMinSize is a SessionAccepted with an empty computer name: the token, the periods, the authorized
	// byte and the length of the name.
	sessionAcceptedMinSize = TokenLength + 2 + 2 + 4 + 1 + 2
)

// validateName checks a str16 that names a device: valid UTF-8 of at most maxBytes.
func validateName(field, name string, maxBytes int) error {
	if !utf8.ValidString(name) {
		return wrapError(ErrInvalidUTF8, "%s contains invalid UTF-8", field)
	}
	if len(name) > maxBytes {
		return wrapError(ErrInvalidFieldValue, "%s has %d bytes, max %d", field, len(name), maxBytes)
	}
	return nil
}

// validateMonitorList checks the MonitorList domain rules of SPEC-001: at least one and at most
// 255 monitors, indices unique and within 1..monitor_count, and source 0 or an existing index.
func validateMonitorList(m MonitorList) error {
	count := len(m.Monitors)
	if count == 0 {
		return wrapError(ErrInvalidFieldValue, "monitor list monitor_count=0")
	}
	if count > math.MaxUint8 {
		return wrapError(ErrInvalidFieldValue, "monitor list monitor_count=%d exceeds 255", count)
	}
	seen := make(map[uint8]bool, count)
	for _, mon := range m.Monitors {
		if mon.Index == 0 || int(mon.Index) > count {
			return wrapError(ErrInvalidFieldValue, "monitor list index=%d outside 1..%d", mon.Index, count)
		}
		if seen[mon.Index] {
			return wrapError(ErrInvalidFieldValue, "monitor list duplicate index=%d", mon.Index)
		}
		seen[mon.Index] = true
	}
	if int(m.Source) > count {
		return wrapError(ErrInvalidFieldValue, "monitor list source=%d outside 0..%d", m.Source, count)
	}
	return nil
}

func isASCIIPIN(pin [PINLength]byte) bool {
	for _, b := range pin {
		if b < '0' || b > '9' {
			return false
		}
	}
	return true
}

func decodeBoolByte(b byte) (bool, bool) {
	switch b {
	case 0:
		return false, true
	case 1:
		return true, true
	default:
		return false, false
	}
}
