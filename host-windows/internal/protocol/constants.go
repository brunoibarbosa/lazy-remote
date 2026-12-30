// Package protocol implements the binary framing, message codecs, LAN origin
// filtering, and priority sending queues shared between the Lazy Remote host
// and Android client, as specified in docs/specs/SPEC-001-session-protocol.md,
// and the datagrams of the search on the local network of
// docs/specs/SPEC-012-known-computers.md.
package protocol

import "time"

const (
	// Version is the protocol version implemented by this package.
	Version uint16 = 4

	// DefaultPort is the default TCP port on which the Windows host listens.
	DefaultPort uint16 = 47321

	// HeaderSize is the fixed byte length of a frame header: type(1) + flags(1) + length(4).
	HeaderSize = 6

	// MaxPayloadSize is the maximum allowed frame payload size (4 MiB).
	MaxPayloadSize uint32 = 4 * 1024 * 1024

	// PINLength is the fixed number of ASCII decimal digits in a pairing PIN.
	PINLength = 6

	// MaxPhoneNameBytes is the maximum UTF-8 byte length of the phone name in PairRequest.
	MaxPhoneNameBytes = 64

	// MaxComputerNameBytes is the maximum UTF-8 byte length of the computer name in SessionAccepted.
	MaxComputerNameBytes = 64

	// MonitorListHeaderSize is the fixed byte length of MonitorList before its monitor entries.
	MonitorListHeaderSize = 14

	// MonitorEntrySize is the fixed byte length of one MonitorList monitor entry.
	MonitorEntrySize = 16

	// SourceComposite is the MonitorList/MonitorSelect source value for the composite of all monitors.
	SourceComposite uint8 = 0

	// TokenLength is the fixed byte length of a session reconnection token (256 bits).
	TokenLength = 32

	// MaxRelativeMove is the maximum absolute value of dx or dy in MouseMoveRelative.
	MaxRelativeMove int16 = 2048

	// MaxWheelDelta is the maximum absolute value of delta in MouseWheel.
	MaxWheelDelta int16 = 1200

	// MaxTextBytes is the maximum UTF-8 byte length of a single Text event.
	MaxTextBytes = 1024

	// DefaultHeartbeatInterval is the idle interval before sending a Ping.
	DefaultHeartbeatInterval = 1000 * time.Millisecond

	// DefaultSessionTimeout is the receive silence interval after which a link is considered dropped.
	DefaultSessionTimeout = 3000 * time.Millisecond

	// DefaultReconnectWindow is the time after drop detection during which a token remains valid.
	DefaultReconnectWindow = 30000 * time.Millisecond

	// DefaultHandshakeTimeout is the maximum time from TCP accept to SessionAccepted or AuthRejected.
	DefaultHandshakeTimeout = 10000 * time.Millisecond

	// DefaultHeartbeatMS is the default heartbeat interval in milliseconds.
	DefaultHeartbeatMS uint16 = 1000

	// DefaultTimeoutMS is the default connection timeout in milliseconds.
	DefaultTimeoutMS uint16 = 3000

	// DefaultReconnectWindowMS is the default reconnect window in milliseconds.
	DefaultReconnectWindowMS uint32 = 30000
)

// MessageType identifies the payload schema of a protocol frame.
type MessageType uint8

const (
	// Control messages (0x01-0x1F).
	MsgHello             MessageType = 0x01
	MsgPairRequest       MessageType = 0x02
	MsgResumeRequest     MessageType = 0x03
	MsgSessionAccepted   MessageType = 0x04
	MsgAuthRejected      MessageType = 0x05
	MsgClose             MessageType = 0x06
	MsgAuthorizedRequest MessageType = 0x07

	// Timing messages (0x20-0x2F).
	MsgPing MessageType = 0x20
	MsgPong MessageType = 0x21

	// Video messages (0x30-0x3F).
	MsgStreamConfig    MessageType = 0x30
	MsgVideoFrame      MessageType = 0x31
	MsgKeyframeRequest MessageType = 0x32
	MsgCursorPosition  MessageType = 0x33
	MsgVideoState      MessageType = 0x34
	MsgVideoPause      MessageType = 0x35
	MsgVideoResume     MessageType = 0x36
	MsgMonitorList     MessageType = 0x37
	MsgMonitorSelect   MessageType = 0x38

	// Input messages (0x40-0x4F).
	MsgMouseMoveRelative MessageType = 0x40
	MsgMouseMoveAbsolute MessageType = 0x41
	MsgMouseButton       MessageType = 0x42
	MsgMouseWheel        MessageType = 0x43
	MsgKey               MessageType = 0x44
	MsgText              MessageType = 0x45
	MsgReleaseAll        MessageType = 0x46
	MsgInputAck          MessageType = 0x47
	MsgInputRejected     MessageType = 0x48
	MsgKeyPosition       MessageType = 0x49
)

// Role identifies the endpoint role declared in Hello.
type Role uint8

const (
	RoleHost   Role = 1
	RoleClient Role = 2
)

// Valid reports whether r is a defined protocol role.
func (r Role) Valid() bool {
	return r == RoleHost || r == RoleClient
}

// Codec identifies a supported video codec.
type Codec uint8

const (
	CodecH264 Codec = 1
	CodecJPEG Codec = 2
)

// Valid reports whether c is a defined protocol codec.
func (c Codec) Valid() bool {
	return c == CodecH264 || c == CodecJPEG
}

// VideoStateCode represents the stream state communicated by VideoState.
type VideoStateCode uint8

const (
	VideoStateStreaming       VideoStateCode = 1
	VideoStatePaused          VideoStateCode = 2
	VideoStateProtectedScreen VideoStateCode = 3
	VideoStateCaptureFailed   VideoStateCode = 4
)

// Valid reports whether s is a defined video state code.
func (s VideoStateCode) Valid() bool {
	return s >= VideoStateStreaming && s <= VideoStateCaptureFailed
}

// AuthRejectReason explains why authentication was rejected in AuthRejected.
type AuthRejectReason uint8

const (
	AuthRejectPINInvalid   AuthRejectReason = 1
	AuthRejectPINExpired   AuthRejectReason = 2
	AuthRejectLockedOut    AuthRejectReason = 3
	AuthRejectSessionBusy  AuthRejectReason = 4
	AuthRejectTokenInvalid AuthRejectReason = 5
	AuthRejectPINRequired  AuthRejectReason = 6
)

// Valid reports whether r is a defined authentication rejection reason.
func (r AuthRejectReason) Valid() bool {
	return r >= AuthRejectPINInvalid && r <= AuthRejectPINRequired
}

// CloseReason explains why a session was explicitly closed in Close.
type CloseReason uint8

const (
	CloseEndedByClient       CloseReason = 1
	CloseEndedByHost         CloseReason = 2
	CloseHostShutdown        CloseReason = 3
	CloseProtocolError       CloseReason = 4
	CloseVersionIncompatible CloseReason = 5
	CloseNoCommonCodec       CloseReason = 6
	CloseReplaced            CloseReason = 7
)

// Valid reports whether r is a defined close reason.
func (r CloseReason) Valid() bool {
	return r >= CloseEndedByClient && r <= CloseReplaced
}

// InputRejectReason explains why a single input event was rejected without closing the session.
type InputRejectReason uint8

const (
	InputRejectOutOfRange  InputRejectReason = 1
	InputRejectUnknownKey  InputRejectReason = 2
	InputRejectStaleConfig InputRejectReason = 3
	InputRejectInvalidText InputRejectReason = 4
)

// Valid reports whether r is a defined input rejection reason.
func (r InputRejectReason) Valid() bool {
	return r >= InputRejectOutOfRange && r <= InputRejectInvalidText
}

// MouseButtonCode identifies a mouse button in MouseButton events.
type MouseButtonCode uint8

const (
	MouseButtonLeft    MouseButtonCode = 1
	MouseButtonRight   MouseButtonCode = 2
	MouseButtonMiddle  MouseButtonCode = 3
	MouseButtonBack    MouseButtonCode = 4
	MouseButtonForward MouseButtonCode = 5
)

// Valid reports whether b is a defined mouse button.
func (b MouseButtonCode) Valid() bool {
	return b >= MouseButtonLeft && b <= MouseButtonForward
}

// WheelAxis identifies the scroll axis in MouseWheel events.
type WheelAxis uint8

const (
	WheelAxisVertical   WheelAxis = 0
	WheelAxisHorizontal WheelAxis = 1
)

// Valid reports whether a is a defined wheel axis.
func (a WheelAxis) Valid() bool {
	return a == WheelAxisVertical || a == WheelAxisHorizontal
}

// PressState represents pressed/released state on the wire (0 = released, 1 = pressed).
type PressState uint8

const (
	StateReleased PressState = 0
	StatePressed  PressState = 1
)

// Valid reports whether s is either StateReleased or StatePressed.
func (s PressState) Valid() bool {
	return s == StateReleased || s == StatePressed
}

// IsPreAuthAllowed reports whether msgType may be received before SessionAccepted.
func IsPreAuthAllowed(msgType MessageType) bool {
	switch msgType {
	case MsgPairRequest, MsgResumeRequest, MsgAuthorizedRequest, MsgPing, MsgPong, MsgClose:
		return true
	default:
		return false
	}
}

// IsControlMessage reports whether msgType belongs to the host's priority control queue.
// Every message except VideoFrame is treated as control and never dropped.
func IsControlMessage(msgType MessageType) bool {
	return msgType != MsgVideoFrame
}
