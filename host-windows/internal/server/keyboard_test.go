package server

import (
	"log"
	"slices"
	"strings"
	"testing"
	"time"

	"lazy-remote/host-windows/internal/fakes"
	"lazy-remote/host-windows/internal/input"
	"lazy-remote/host-windows/internal/protocol"
)

// SPEC-001 AC-8: the acknowledgement waits for nothing. It arrives while the simulated
// clock stands still, stamped with that instant, and at least one of the samples takes
// less than 10 ms of real time.
func TestInputAckIsSentWithoutDelay(t *testing.T) {
	h := newHost(t)
	// Moved before the session starts, so applied_us is not zero and no heartbeat is due.
	h.srv.cfg.Clock.(*fakes.FakeClock).Advance(time.Minute)
	stamp := uint64(time.Minute / time.Microsecond)
	p := connect(t, h.srv)
	p.authenticate(h.pin)

	// The fastest of several samples ignores a busy machine, but not a fixed delay.
	fastest := time.Hour
	for seq := uint32(1); seq <= 10; seq++ {
		start := time.Now()
		p.send(protocol.Key{Seq: seq, Key: input.KeyEnter, Pressed: protocol.StatePressed})
		p.expect(protocol.InputAck{LastSeq: seq, AppliedUS: stamp})
		fastest = min(fastest, time.Since(start))
	}
	if fastest >= 10*time.Millisecond {
		t.Fatalf("fastest acknowledgement took %s, want under 10 ms", fastest)
	}

	// A rejected event is processed too, and acknowledged just the same.
	p.send(protocol.Key{Seq: 11, Key: 0x9999, Pressed: protocol.StatePressed})
	p.expect(protocol.InputRejected{Seq: 11, Reason: protocol.InputRejectUnknownKey})
	p.expect(protocol.InputAck{LastSeq: 11, AppliedUS: stamp})
}

// slowInjector spends simulated time on each key, as a busy Windows does.
type slowInjector struct {
	*fakes.FakeInjector
	clk   *fakes.FakeClock
	delay time.Duration
}

func (i slowInjector) Key(vk uint16, extended, pressed bool) error {
	i.clk.Advance(i.delay)
	return i.FakeInjector.Key(vk, extended, pressed)
}

// NFR-001: the input latency ends at the injection, so applied_us is read after it.
func TestInputAckIsStampedAfterTheInjection(t *testing.T) {
	const delay = 40 * time.Millisecond
	h := newHost(t)
	h.srv.cfg.Injector = slowInjector{h.inj, h.srv.cfg.Clock.(*fakes.FakeClock), delay}
	p := connect(t, h.srv)
	p.authenticate(h.pin)
	p.send(protocol.Key{Seq: 1, Key: input.KeyEnter, Pressed: protocol.StatePressed})
	p.expect(protocol.InputAck{LastSeq: 1, AppliedUS: uint64(delay / time.Microsecond)})
}

// unicodeEvents is what the Injector records for the given UTF-16 code units.
func unicodeEvents(units ...uint16) []fakes.RecordedInputEvent {
	events := make([]fakes.RecordedInputEvent, len(units))
	for i, unit := range units {
		events[i] = fakes.RecordedInputEvent{Kind: "unicode", Unicode: unit}
	}
	return events
}

// SPEC-005 AC-2: letters, digits, accents, punctuation, symbols and characters outside the
// BMP reach the Injector as the expected UTF-16 code units, in order. The units are written out by hand, so the
// test does not depend on the conversion it checks.
func TestTextReachesTheInjectorAsUTF16(t *testing.T) {
	texts := []struct {
		text  string
		units []uint16
	}{
		{"Ol\u00e1, \u00e7\u00e3o 42!", []uint16{'O', 'l', 0x00E1, ',', ' ', 0x00E7, 0x00E3, 'o', ' ', '4', '2', '!'}},
		{"@#\u20ac\u2014\u2713", []uint16{'@', '#', 0x20AC, 0x2014, 0x2713}},
		// A decomposed accent is delivered as typed, not recomposed.
		{"e\u0301", []uint16{'e', 0x0301}},
		// Surrogate pairs: an emoji, and one followed by a skin tone modifier.
		{"a\U0001F600b\U0001F44D\U0001F3FD", []uint16{'a', 0xD83D, 0xDE00, 'b', 0xD83D, 0xDC4D, 0xD83C, 0xDFFD}},
		// The edges: last BMP code point, first and last supplementary ones.
		{"\uFFFF\U00010000\U0010FFFF", []uint16{0xFFFF, 0xD800, 0xDC00, 0xDBFF, 0xDFFF}},
	}

	h := newHost(t)
	p := connect(t, h.srv)
	p.authenticate(h.pin)
	var want []fakes.RecordedInputEvent
	for i, tc := range texts {
		seq := uint32(i + 1)
		p.send(protocol.Text{Seq: seq, Text: tc.text})
		p.expect(protocol.InputAck{LastSeq: seq})
		want = append(want, unicodeEvents(tc.units...)...)
		if got := h.inj.Snapshot(); !slices.Equal(got, want) {
			t.Fatalf("after %q: events = %+v, want %+v", tc.text, got, want)
		}
	}
}

// What the user types never goes to the log, accepted or refused.
func TestTypedTextStaysOutOfTheLog(t *testing.T) {
	logged := captureLog(t)
	log.Print("capturing")
	h := newHost(t)
	p := connect(t, h.srv)
	p.authenticate(h.pin)
	p.send(protocol.Text{Seq: 1, Text: "segredo"})
	p.expect(protocol.InputAck{LastSeq: 1})
	p.send(protocol.Text{Seq: 2, Text: "senha\u0007"}) // a control character is refused
	p.expect(protocol.InputRejected{Seq: 2, Reason: protocol.InputRejectInvalidText})
	p.expect(protocol.InputAck{LastSeq: 2})
	p.send(protocol.Key{Seq: 3, Key: input.KeyEnter, Pressed: protocol.StatePressed})
	p.expect(protocol.InputAck{LastSeq: 3})
	p.send(protocol.Close{Reason: protocol.CloseEndedByClient})
	p.waitDone()
	if got := logged.String(); !strings.HasSuffix(got, "capturing\n") || strings.Count(got, "\n") != 1 {
		t.Fatalf("the log says %q, want only the line of the test", got)
	}
}

// expectAck reads the next acknowledgement. Heartbeats are skipped: the host may send
// one while a test moves the simulated clock.
func (p *peer) expectAck(want protocol.InputAck) {
	p.t.Helper()
	for {
		msg := p.read()
		if _, heartbeat := msg.(protocol.Ping); heartbeat {
			continue
		}
		if got, ok := msg.(protocol.InputAck); !ok || got != want {
			p.t.Fatalf("got %#v, want %#v", msg, want)
		}
		return
	}
}

type keystroke struct {
	event func(seq uint32) protocol.Message
	calls []fakes.RecordedInputEvent
}

func key(code, vk uint16, state protocol.PressState) keystroke {
	return keystroke{
		event: func(seq uint32) protocol.Message { return protocol.Key{Seq: seq, Key: code, Pressed: state} },
		calls: []fakes.RecordedInputEvent{{Kind: "key", VK: vk, Pressed: state == protocol.StatePressed}},
	}
}

func text(s string, units ...uint16) keystroke {
	return keystroke{
		event: func(seq uint32) protocol.Message { return protocol.Text{Seq: seq, Text: s} },
		calls: unicodeEvents(units...),
	}
}

// SPEC-005 AC-8: 150 keyboard events, 5 per simulated second for 30 s, are each confirmed
// by their own InputAck and each reach the Injector. Identical events in a row are
// deliberate: a host that merged them would lose keystrokes.
func TestSteadyTypingIsFullyAcknowledged(t *testing.T) {
	const down, up = protocol.StatePressed, protocol.StateReleased
	round := []keystroke{
		key(input.KeyShift, 0xA0, down),
		key(0x0041, 0x41, down),
		key(0x0041, 0x41, up),
		key(input.KeyShift, 0xA0, up),
		text("\u00e9", 0x00E9),
		text("\u00e9", 0x00E9),
		key(input.KeyBackspace, 0x08, down),
		key(input.KeyBackspace, 0x08, down), // key repeat
		key(input.KeyBackspace, 0x08, up),
		text("\U0001F600", 0xD83D, 0xDE00),
	}
	const events, interval = 150, 200 * time.Millisecond

	h := newHost(t)
	p := connect(t, h.srv)
	p.authenticate(h.pin)
	clk := h.srv.cfg.Clock.(*fakes.FakeClock)

	var want []fakes.RecordedInputEvent
	for i := range events {
		seq, stroke := uint32(i+1), round[i%len(round)]
		clk.Advance(interval)
		p.send(stroke.event(seq))
		p.expectAck(protocol.InputAck{LastSeq: seq, AppliedUS: uint64(seq) * uint64(interval/time.Microsecond)})
		want = append(want, stroke.calls...)
	}
	if got := h.inj.Snapshot(); !slices.Equal(got, want) {
		t.Fatalf("injected %d calls, want %d:\n%+v", len(got), len(want), got)
	}
}
