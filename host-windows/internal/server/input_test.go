package server

import (
	"errors"
	"slices"
	"strings"
	"testing"
	"time"

	"lazy-remote/host-windows/internal/fakes"
	"lazy-remote/host-windows/internal/input"
	"lazy-remote/host-windows/internal/protocol"
)

func button(seq uint32, code protocol.MouseButtonCode, state protocol.PressState) protocol.MouseButton {
	return protocol.MouseButton{Seq: seq, Button: code, Pressed: state}
}

// SPEC-004 AC-26: a click in Direct mode is a move, a press and a release. When the move is refused the
// pointer is somewhere else, and the click must not land there.
func TestRefusedMoveTakesTheClickWithIt(t *testing.T) {
	h, _ := newVideoHost(t, 1920, 1080, 1920, 1080)
	p := connect(t, h.srv)
	p.authenticate(h.pin)
	config := p.streamConfig()

	seq := uint32(0)
	next := func() uint32 { seq++; return seq }
	for _, c := range []struct {
		move   protocol.MouseMoveAbsolute
		reason protocol.InputRejectReason
	}{
		{protocol.MouseMoveAbsolute{ConfigID: config.ConfigID + 1, X: 100, Y: 100}, protocol.InputRejectStaleConfig},
		{protocol.MouseMoveAbsolute{ConfigID: config.ConfigID, X: 1920, Y: 100}, protocol.InputRejectOutOfRange},
	} {
		for _, code := range []protocol.MouseButtonCode{protocol.MouseButtonLeft, protocol.MouseButtonRight} {
			c.move.Seq = next()
			p.send(c.move)
			p.expect(protocol.InputRejected{Seq: seq, Reason: c.reason})
			p.expect(protocol.InputAck{LastSeq: seq})
			p.send(button(next(), code, protocol.StatePressed))
			p.expect(protocol.InputRejected{Seq: seq, Reason: c.reason})
			p.expect(protocol.InputAck{LastSeq: seq})
			p.send(button(next(), code, protocol.StateReleased))
			p.expect(protocol.InputAck{LastSeq: seq})
		}
	}
	if events := h.inj.Snapshot(); len(events) != 0 {
		t.Fatalf("the click was applied where the pointer was: %+v", events)
	}

	// Only the press right after the refused move depends on it.
	p.send(protocol.MouseMoveAbsolute{Seq: next(), ConfigID: config.ConfigID + 1})
	p.expect(protocol.InputRejected{Seq: seq, Reason: protocol.InputRejectStaleConfig})
	p.expect(protocol.InputAck{LastSeq: seq})
	for _, msg := range []protocol.Message{
		protocol.MouseMoveAbsolute{Seq: next(), ConfigID: config.ConfigID, X: 960, Y: 540},
		button(next(), protocol.MouseButtonLeft, protocol.StatePressed),
		button(next(), protocol.MouseButtonLeft, protocol.StateReleased),
	} {
		p.send(msg)
		p.expect(protocol.InputAck{LastSeq: msg.(protocol.InputMessage).Sequence()})
	}
	want := []fakes.RecordedInputEvent{
		{Kind: "move_abs", X: 960, Y: 540},
		{Kind: "mouse_button", Button: protocol.MouseButtonLeft, Pressed: true},
		{Kind: "mouse_button", Button: protocol.MouseButtonLeft},
	}
	if events := h.inj.Snapshot(); !slices.Equal(events, want) {
		t.Fatalf("events = %+v, want %+v", events, want)
	}
}

// SPEC-004 AC-26: in Trackpad mode the client clicks where the pointer is, whatever happened before.
func TestPressAfterAnotherEventIsNotRefused(t *testing.T) {
	h, _ := newVideoHost(t, 1920, 1080, 1920, 1080)
	p := connect(t, h.srv)
	p.authenticate(h.pin)
	config := p.streamConfig()

	p.send(protocol.MouseMoveAbsolute{Seq: 1, ConfigID: config.ConfigID + 1})
	p.expect(protocol.InputRejected{Seq: 1, Reason: protocol.InputRejectStaleConfig})
	p.expect(protocol.InputAck{LastSeq: 1})
	p.send(protocol.MouseMoveRelative{Seq: 2, DX: 5, DY: 5})
	p.expect(protocol.InputAck{LastSeq: 2})
	p.send(button(3, protocol.MouseButtonLeft, protocol.StatePressed))
	p.expect(protocol.InputAck{LastSeq: 3})
	if events := h.inj.Snapshot(); len(events) != 2 || !events[1].Pressed {
		t.Fatalf("events = %+v, want a move and a press", events)
	}
}

// SPEC-004 AC-26: a release acts only on a button or key this session holds. Alone, it would reach whatever is under
// the pointer, such as an open menu, or release a key held on the computer's own keyboard.
func TestReleaseWithoutPressIsOnlyAcknowledged(t *testing.T) {
	h := newHost(t)
	p := connect(t, h.srv)
	p.authenticate(h.pin)

	p.send(button(1, protocol.MouseButtonLeft, protocol.StateReleased))
	p.expect(protocol.InputAck{LastSeq: 1})
	p.send(button(2, protocol.MouseButtonRight, protocol.StatePressed))
	p.expect(protocol.InputAck{LastSeq: 2})
	p.send(button(3, protocol.MouseButtonLeft, protocol.StateReleased))
	p.expect(protocol.InputAck{LastSeq: 3})
	p.send(protocol.Key{Seq: 4, Key: input.KeyShift, Pressed: protocol.StateReleased})
	p.expect(protocol.InputAck{LastSeq: 4})
	want := []fakes.RecordedInputEvent{{Kind: "mouse_button", Button: protocol.MouseButtonRight, Pressed: true}}
	if events := h.inj.Snapshot(); !slices.Equal(events, want) {
		t.Fatalf("events = %+v, want %+v", events, want)
	}
}

// SPEC-001 AC-7, SPEC-004 AC-10, SPEC-005 AC-4 and SPEC-007 AC-2: a value outside its domain is refused, with the
// reason of the table, and never reaches the Injector. The limits themselves are valid.
func TestInputOutOfDomainIsRefusedWithoutInjection(t *testing.T) {
	const (
		move, turn = protocol.MaxRelativeMove, protocol.MaxWheelDelta
		down       = protocol.StatePressed
		outOfRange = protocol.InputRejectOutOfRange
		badText    = protocol.InputRejectInvalidText
	)
	longest := strings.Repeat("x", protocol.MaxTextBytes)
	h, _ := newVideoHost(t, 4096, 2160, 64, 64)
	p := connect(t, h.srv)
	p.authenticate(h.pin)
	config := p.streamConfig()

	seq := uint32(0)
	next := func() uint32 { seq++; return seq }
	for i, c := range []struct {
		msg    protocol.Message
		reason protocol.InputRejectReason
	}{
		{protocol.MouseMoveRelative{Seq: next(), DX: move + 1}, outOfRange},
		{protocol.MouseMoveRelative{Seq: next(), DX: -move - 1}, outOfRange},
		{protocol.MouseMoveRelative{Seq: next(), DY: move + 1}, outOfRange},
		{protocol.MouseMoveRelative{Seq: next(), DY: -move - 1}, outOfRange},
		{protocol.MouseWheel{Seq: next(), Delta: turn + 1}, outOfRange},
		{protocol.MouseWheel{Seq: next(), Delta: -turn - 1}, outOfRange},
		{protocol.MouseWheel{Seq: next(), Axis: protocol.WheelAxisHorizontal + 1, Delta: 120}, outOfRange},
		{button(next(), 0, down), outOfRange},
		{button(next(), protocol.MouseButtonForward+1, down), outOfRange},
		{button(next(), protocol.MouseButtonLeft, down+1), outOfRange},
		{protocol.Key{Seq: next(), Key: input.KeyEnter, Pressed: down + 1}, outOfRange},
		{protocol.Key{Seq: next(), Key: 0x9999, Pressed: down}, protocol.InputRejectUnknownKey},
		{protocol.KeyPosition{Seq: next(), Position: 0x001E, Pressed: down + 1}, outOfRange},
		{protocol.KeyPosition{Seq: next(), Position: 0xE05E, Pressed: down}, protocol.InputRejectUnknownKey}, // Power
		{protocol.KeyPosition{Seq: next(), Position: 0x0054, Pressed: down + 1}, protocol.InputRejectUnknownKey},
		{protocol.Text{Seq: next()}, outOfRange},
		{protocol.Text{Seq: next(), Text: longest + "x"}, outOfRange},
		{protocol.Text{Seq: next(), Text: "a\x00b"}, badText},
		{protocol.Text{Seq: next(), Text: "a\x1f"}, badText},
		{protocol.Text{Seq: next(), Text: "a\x7f"}, badText},
		{protocol.MouseMoveAbsolute{Seq: next(), ConfigID: config.ConfigID, X: config.FrameW}, outOfRange},
		{protocol.MouseMoveAbsolute{Seq: next(), ConfigID: config.ConfigID, Y: config.FrameH}, outOfRange},
		{protocol.MouseMoveAbsolute{Seq: next(), ConfigID: config.ConfigID - 1}, protocol.InputRejectStaleConfig},
	} {
		p.send(c.msg)
		p.expect(protocol.InputRejected{Seq: uint32(i + 1), Reason: c.reason})
		p.expect(protocol.InputAck{LastSeq: uint32(i + 1)})
	}
	if events := h.inj.Snapshot(); len(events) != 0 {
		t.Fatalf("refused values reached the Injector: %+v", events)
	}

	for _, msg := range []protocol.InputMessage{
		protocol.MouseMoveRelative{Seq: next(), DX: move, DY: move},
		protocol.MouseMoveRelative{Seq: next(), DX: -move, DY: -move},
		protocol.MouseWheel{Seq: next(), Delta: turn},
		protocol.MouseWheel{Seq: next(), Axis: protocol.WheelAxisHorizontal, Delta: -turn},
		protocol.Text{Seq: next(), Text: longest},
	} {
		p.send(msg)
		p.expect(protocol.InputAck{LastSeq: msg.Sequence()})
	}
	want := []fakes.RecordedInputEvent{
		{Kind: "move_abs", X: int(move), Y: int(move)}, // the fake cursor stays at (0, 0)
		{Kind: "move_abs"},
		{Kind: "mouse_wheel", Delta: turn},
		{Kind: "mouse_wheel", Axis: protocol.WheelAxisHorizontal, Delta: -turn},
	}
	for range longest {
		want = append(want, unicodeEvents('x')...)
	}
	if events := h.inj.Snapshot(); !slices.Equal(events, want) {
		t.Fatalf("injected %d calls, want %d: %+v", len(events), len(want), events[:min(len(events), 5)])
	}
}

// gatedInjector holds the presses, or the releases, until gate is closed.
type gatedInjector struct {
	*fakes.FakeInjector
	pressed bool // which of the two it holds
	entered chan struct{}
	gate    chan struct{}
}

func (i *gatedInjector) wait(pressed bool) {
	if pressed != i.pressed {
		return
	}
	select {
	case i.entered <- struct{}{}:
	default:
	}
	<-i.gate
}

func (i *gatedInjector) waitEntered(t *testing.T) {
	t.Helper()
	select {
	case <-i.entered:
	case <-time.After(2 * time.Second):
		t.Fatal("the injector was never called")
	}
}

func (i *gatedInjector) MouseButton(code protocol.MouseButtonCode, pressed bool) error {
	i.wait(pressed)
	return i.FakeInjector.MouseButton(code, pressed)
}

func (i *gatedInjector) Key(key input.KeySpec, pressed bool) error {
	i.wait(pressed)
	return i.FakeInjector.Key(key, pressed)
}

// SPEC-005 AC-7: a release Windows refuses keeps the button and the key on the host's list, and a refused press does not
// put them there. The end of the session releases what Windows still holds, and nothing else.
func TestRefusedInputKeepsTheListOfWhatIsHeld(t *testing.T) {
	press, release := protocol.StatePressed, protocol.StateReleased
	for name, c := range map[string]struct {
		refusePress bool
		states      []protocol.PressState
		released    int // how many times each one is released at the end
	}{
		"refused release": {states: []protocol.PressState{press, release}, released: 1},
		"refused press":   {refusePress: true, states: []protocol.PressState{press}},
	} {
		t.Run(name, func(t *testing.T) {
			h := newHost(t)
			h.srv.cfg.Injector = &pickyInjector{FakeInjector: h.inj, pressed: c.refusePress, times: 2}
			p := connect(t, h.srv)
			p.authenticate(h.pin)
			seq := uint32(0)
			for _, state := range c.states {
				refused := (state == press) == c.refusePress
				for _, msg := range []protocol.Message{
					button(seq+1, protocol.MouseButtonLeft, state),
					protocol.Key{Seq: seq + 2, Key: input.KeyCtrl, Pressed: state},
				} {
					seq++
					p.send(msg)
					if refused {
						p.expect(protocol.InputRejected{Seq: seq, Reason: protocol.InputRejectOutOfRange})
					}
					p.expect(protocol.InputAck{LastSeq: seq})
				}
			}
			before := len(h.inj.Snapshot())
			p.send(protocol.Close{Reason: protocol.CloseEndedByClient})
			h.assertEnded(t)
			p.waitDone()

			got := map[string]int{}
			for _, e := range h.inj.Snapshot()[before:] {
				if e.Pressed {
					t.Fatalf("unexpected press: %+v", e)
				}
				got[e.Kind]++
			}
			if got["mouse_button"] != c.released || got["key"] != c.released {
				t.Fatalf("released at the end = %v, want %d of each", got, c.released)
			}
		})
	}
}

// pickyInjector refuses the first presses, or the first releases, as Windows does while a window with higher privileges
// has the focus.
type pickyInjector struct {
	*fakes.FakeInjector
	pressed bool // which of the two it refuses
	times   int
}

func (i *pickyInjector) check(pressed bool) error {
	if pressed != i.pressed || i.times == 0 {
		return nil
	}
	i.times--
	return errors.New("refused")
}

func (i *pickyInjector) MouseButton(code protocol.MouseButtonCode, pressed bool) error {
	if err := i.check(pressed); err != nil {
		return err
	}
	return i.FakeInjector.MouseButton(code, pressed)
}

func (i *pickyInjector) Key(key input.KeySpec, pressed bool) error {
	if err := i.check(pressed); err != nil {
		return err
	}
	return i.FakeInjector.Key(key, pressed)
}

// SPEC-005 AC-7: what Windows refused to release is still held, so the end of the session tries again.
func TestRefusedReleaseIsTriedAgain(t *testing.T) {
	h := newHost(t)
	h.srv.cfg.Injector = &pickyInjector{FakeInjector: h.inj, times: 2}
	p := connect(t, h.srv)
	p.authenticate(h.pin)

	p.send(button(1, protocol.MouseButtonLeft, protocol.StatePressed))
	p.expect(protocol.InputAck{LastSeq: 1})
	p.send(protocol.Key{Seq: 2, Key: input.KeyCtrl, Pressed: protocol.StatePressed})
	p.expect(protocol.InputAck{LastSeq: 2})
	p.send(protocol.ReleaseAll{Seq: 3})
	p.expect(protocol.InputAck{LastSeq: 3})
	if events := h.inj.Snapshot(); len(events) != 2 {
		t.Fatalf("events = %+v, want only the two presses", events)
	}
	p.send(protocol.Close{Reason: protocol.CloseEndedByClient})
	h.assertEnded(t)

	released := map[string]int{}
	for _, e := range h.inj.Snapshot()[2:] {
		if e.Pressed {
			t.Fatalf("unexpected press: %+v", e)
		}
		released[e.Kind]++
	}
	if released["mouse_button"] != 1 || released["key"] != 1 {
		t.Fatalf("released = %v, want the button and the key once each", released)
	}
}
