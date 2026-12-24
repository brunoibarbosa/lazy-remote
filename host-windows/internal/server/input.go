package server

import (
	"errors"
	"fmt"
	"sync"
	"unicode/utf16"

	"lazy-remote/host-windows/internal/input"
	"lazy-remote/host-windows/internal/protocol"
	"lazy-remote/host-windows/internal/video"
)

// geometry is the StreamConfig currently announced to the client.
type geometry struct {
	configID       uint32
	frameW, frameH int
	// region is the captured rectangle of the virtual desktop (the whole virtual
	// desktop for the composite, one monitor otherwise); the StreamConfig carries
	// its size as desktop_w x desktop_h.
	region video.Rect
	// virtual is the whole virtual desktop at announcement time.
	virtual video.Rect
	// source is the capture source: protocol.SourceComposite or a monitor index.
	source uint8
}

// streamState shares the current geometry between the video pipeline and the
// input executor of one connection.
type streamState struct {
	mu  sync.Mutex
	g   geometry
	set bool
}

func (s *streamState) store(g geometry) {
	s.mu.Lock()
	s.g, s.set = g, true
	s.mu.Unlock()
}

func (s *streamState) load() (geometry, bool) {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.g, s.set
}

// inputState validates the ordered input stream and translates it into
// Injector calls (docs/specs/SPEC-004 and SPEC-005).
type inputState struct {
	injector input.Injector
	stream   *streamState

	// held owns the keys and buttons that are down, on behalf of this session.
	held    *heldInput
	session uint64

	// cursor reads the real pointer position, in virtual-desktop pixels; nil when the
	// host has no capturer.
	cursor func() (video.CursorState, error)
	// virtual is the virtual desktop that relative moves are clamped to. It follows the
	// announced geometry once there is one.
	virtual video.Rect

	expectedSeq uint32
	// posX, posY is the last position injected or read, in virtual-desktop pixels.
	posX, posY int

	// refusedMove is why the previous event, an absolute move, was refused; 0 otherwise.
	refusedMove protocol.InputRejectReason
}

func newInputState(
	injector input.Injector,
	held *heldInput,
	session uint64,
	stream *streamState,
	virtual video.Rect,
	cursor func() (video.CursorState, error),
) (*inputState, error) {
	if virtual.W <= 1 || virtual.H <= 1 {
		return nil, fmt.Errorf("server: invalid desktop size %dx%d", virtual.W, virtual.H)
	}
	return &inputState{
		injector:    injector,
		held:        held,
		session:     session,
		stream:      stream,
		cursor:      cursor,
		virtual:     virtual,
		expectedSeq: 1,
	}, nil
}

func (st *inputState) handle(msg protocol.Message, out *outbound, now func() uint64) error {
	im, ok := msg.(protocol.InputMessage)
	if !ok {
		return errors.New("server: not an input message")
	}
	if im.Sequence() != st.expectedSeq {
		return fmt.Errorf("server: input seq %d, want %d", im.Sequence(), st.expectedSeq)
	}
	st.expectedSeq++

	g, configured := st.stream.load()
	if configured {
		st.virtual = g.virtual
	}

	refusedMove := st.refusedMove
	st.refusedMove = 0

	var reject protocol.InputRejectReason
	switch m := msg.(type) {
	case protocol.MouseMoveRelative:
		if m.DX < -protocol.MaxRelativeMove || m.DX > protocol.MaxRelativeMove ||
			m.DY < -protocol.MaxRelativeMove || m.DY > protocol.MaxRelativeMove {
			reject = protocol.InputRejectOutOfRange
		} else {
			x, y := st.pointer()
			if err := st.moveTo(x+int(m.DX), y+int(m.DY)); err != nil {
				reject = protocol.InputRejectOutOfRange
			}
		}
	case protocol.MouseMoveAbsolute:
		if !configured || m.ConfigID != g.configID {
			reject = protocol.InputRejectStaleConfig
		} else if int(m.X) >= g.frameW || int(m.Y) >= g.frameH {
			reject = protocol.InputRejectOutOfRange
		} else if err := st.moveTo(
			input.FrameToVirtual(int(m.X), g.frameW, g.region.X, g.region.W),
			input.FrameToVirtual(int(m.Y), g.frameH, g.region.Y, g.region.H),
		); err != nil {
			reject = protocol.InputRejectOutOfRange
		}
		st.refusedMove = reject
	case protocol.MouseButton:
		if !m.Button.Valid() || !m.Pressed.Valid() {
			reject = protocol.InputRejectOutOfRange
		} else if m.Pressed == protocol.StatePressed && refusedMove != 0 {
			// The pointer never reached the place this press is for.
			reject = refusedMove
		} else {
			reject = st.hold(heldTarget{button: m.Button}, msg.Type(), m.Pressed)
		}
	case protocol.MouseWheel:
		if !m.Axis.Valid() || m.Delta < -protocol.MaxWheelDelta || m.Delta > protocol.MaxWheelDelta {
			reject = protocol.InputRejectOutOfRange
		} else if err := st.injector.MouseWheel(m.Axis, m.Delta); err != nil {
			reject = protocol.InputRejectOutOfRange
		}
	case protocol.Key:
		if spec, ok := input.LookupKey(m.Key); !ok {
			reject = protocol.InputRejectUnknownKey
		} else {
			reject = st.hold(heldTarget{key: spec}, msg.Type(), m.Pressed)
		}
	case protocol.KeyPosition:
		if spec, ok := input.LookupPosition(m.Position); !ok {
			reject = protocol.InputRejectUnknownKey
		} else {
			reject = st.hold(heldTarget{key: spec}, msg.Type(), m.Pressed)
		}
	case protocol.Text:
		reason, valid := protocol.ValidateTextContent(m.Text)
		if !valid {
			reject = reason
		} else {
			for _, unit := range utf16.Encode([]rune(m.Text)) {
				if err := st.injector.Unicode(unit); err != nil {
					reject = protocol.InputRejectInvalidText
					break
				}
			}
		}
	case protocol.ReleaseAll:
		st.releaseAll()
	default:
		return errors.New("server: unsupported input message")
	}

	if reject != 0 {
		out.send(protocol.InputRejected{Seq: im.Sequence(), Reason: reject})
	}
	// Read only now, because the input latency includes the injection.
	out.send(protocol.InputAck{LastSeq: im.Sequence(), AppliedUS: now()})
	return nil
}

// pointer returns where a relative move starts: the real cursor position in the
// virtual desktop (SPEC-004), or the last known one when it cannot be read.
func (st *inputState) pointer() (int, int) {
	if st.cursor != nil {
		if c, err := st.cursor(); err == nil {
			st.posX, st.posY = int(c.X), int(c.Y)
		}
	}
	return st.posX, st.posY
}

// moveTo clamps the target to the virtual desktop and injects it.
func (st *inputState) moveTo(x, y int) error {
	st.posX = min(max(x, st.virtual.X), st.virtual.X+st.virtual.W-1)
	st.posY = min(max(y, st.virtual.Y), st.virtual.Y+st.virtual.H-1)
	return st.injector.MoveAbsolute(st.posX, st.posY)
}

// hold presses or releases a key or a button. It returns 0, or why the event was refused.
func (st *inputState) hold(target heldTarget, via protocol.MessageType, state protocol.PressState) protocol.InputRejectReason {
	if !state.Valid() {
		return protocol.InputRejectOutOfRange
	}
	change := st.held.release
	if state == protocol.StatePressed {
		change = st.held.press
	}
	if change(target, holder{session: st.session, via: via}) != nil {
		return protocol.InputRejectOutOfRange
	}
	return 0
}

// releaseAll releases what the session holds.
func (st *inputState) releaseAll() {
	st.held.releaseAll(st.session)
}
