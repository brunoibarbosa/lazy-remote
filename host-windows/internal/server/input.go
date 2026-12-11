package server

import (
	"errors"
	"fmt"
	"sync"
	"unicode/utf16"

	"lazy-remote/host-windows/internal/input"
	"lazy-remote/host-windows/internal/protocol"
)

// geometry is the StreamConfig currently announced to the client.
type geometry struct {
	configID           uint32
	frameW, frameH     int
	desktopW, desktopH int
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

	desktopW, desktopH int

	expectedSeq uint32
	posX, posY  int

	pressedKeys    map[uint16]bool
	pressedButtons map[protocol.MouseButtonCode]bool
}

func newInputState(injector input.Injector, stream *streamState, desktopSize func() (int, int, error)) (*inputState, error) {
	w, h, err := desktopSize()
	if err != nil {
		return nil, err
	}
	if w <= 1 || h <= 1 {
		return nil, fmt.Errorf("server: invalid desktop size %dx%d", w, h)
	}
	return &inputState{
		injector:       injector,
		stream:         stream,
		desktopW:       w,
		desktopH:       h,
		expectedSeq:    1,
		pressedKeys:    make(map[uint16]bool),
		pressedButtons: make(map[protocol.MouseButtonCode]bool),
	}, nil
}

func (st *inputState) handle(msg protocol.Message, out *outbound, nowUS uint64) error {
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
		st.desktopW, st.desktopH = g.desktopW, g.desktopH
	}

	var reject protocol.InputRejectReason
	switch m := msg.(type) {
	case protocol.MouseMoveRelative:
		if m.DX < -protocol.MaxRelativeMove || m.DX > protocol.MaxRelativeMove ||
			m.DY < -protocol.MaxRelativeMove || m.DY > protocol.MaxRelativeMove {
			reject = protocol.InputRejectOutOfRange
		} else if err := st.moveTo(st.posX+int(m.DX), st.posY+int(m.DY)); err != nil {
			reject = protocol.InputRejectOutOfRange
		}
	case protocol.MouseMoveAbsolute:
		if !configured || m.ConfigID != g.configID {
			reject = protocol.InputRejectStaleConfig
		} else if int(m.X) >= g.frameW || int(m.Y) >= g.frameH {
			reject = protocol.InputRejectOutOfRange
		} else if err := st.moveTo(
			input.FrameToDesktop(int(m.X), g.frameW, g.desktopW),
			input.FrameToDesktop(int(m.Y), g.frameH, g.desktopH),
		); err != nil {
			reject = protocol.InputRejectOutOfRange
		}
	case protocol.MouseButton:
		if !m.Button.Valid() || !m.Pressed.Valid() {
			reject = protocol.InputRejectOutOfRange
		} else {
			pressed := m.Pressed == protocol.StatePressed
			if err := st.injector.MouseButton(m.Button, pressed); err != nil {
				reject = protocol.InputRejectOutOfRange
			} else if pressed {
				st.pressedButtons[m.Button] = true
			} else {
				delete(st.pressedButtons, m.Button)
			}
		}
	case protocol.MouseWheel:
		if !m.Axis.Valid() || m.Delta < -protocol.MaxWheelDelta || m.Delta > protocol.MaxWheelDelta {
			reject = protocol.InputRejectOutOfRange
		} else if err := st.injector.MouseWheel(m.Axis, m.Delta); err != nil {
			reject = protocol.InputRejectOutOfRange
		}
	case protocol.Key:
		spec, ok := input.LookupKey(m.Key)
		if !ok {
			reject = protocol.InputRejectUnknownKey
		} else if !m.Pressed.Valid() {
			reject = protocol.InputRejectOutOfRange
		} else {
			pressed := m.Pressed == protocol.StatePressed
			if err := st.injector.Key(spec.VK, spec.Extended, pressed); err != nil {
				reject = protocol.InputRejectOutOfRange
			} else if pressed {
				st.pressedKeys[m.Key] = true
			} else {
				delete(st.pressedKeys, m.Key)
			}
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
	out.send(protocol.InputAck{LastSeq: im.Sequence(), AppliedUS: nowUS})
	return nil
}

// moveTo clamps the target to the captured desktop and injects it.
func (st *inputState) moveTo(x, y int) error {
	st.posX = min(max(x, 0), st.desktopW-1)
	st.posY = min(max(y, 0), st.desktopH-1)
	return st.injector.MoveAbsolute(
		input.Normalize(st.posX, st.desktopW),
		input.Normalize(st.posY, st.desktopH),
	)
}

func (st *inputState) releaseAll() {
	for code := range st.pressedKeys {
		if spec, ok := input.LookupKey(code); ok {
			_ = st.injector.Key(spec.VK, spec.Extended, false)
		}
		delete(st.pressedKeys, code)
	}
	for button := range st.pressedButtons {
		_ = st.injector.MouseButton(button, false)
		delete(st.pressedButtons, button)
	}
}
