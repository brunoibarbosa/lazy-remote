package server

import (
	"errors"
	"fmt"
	"slices"
	"strings"
	"sync"
	"testing"
	"time"

	"lazy-remote/host-windows/internal/fakes"
	"lazy-remote/host-windows/internal/input"
	"lazy-remote/host-windows/internal/protocol"
	"lazy-remote/host-windows/internal/session"
)

// Positions used by these tests, as Windows documents them.
const (
	posEnter, posA, posArrowRight       = 0x001C, 0x001E, 0xE04D
	posCtrl, posShift, posAlt, posAltGr = 0x001D, 0x002A, 0x0038, 0xE038
	posRightCtrl, posWin, posRightShift = 0xE01D, 0xE05B, 0x0036
)

// windows is a simulated desktop. It refuses every input while a protected screen is up, and only the releases while it
// is stubborn, which stands for any other reason.
type windows struct {
	*fakes.FakeInjector
	mu        sync.Mutex
	protected bool
	stubborn  bool
	reads     int // times the host looked whether the protected screen was up
	refused   int // inputs refused
}

func (w *windows) accept(pressed bool) error {
	w.mu.Lock()
	defer w.mu.Unlock()
	if w.protected || w.stubborn && !pressed {
		w.refused++
		return errors.New("refused")
	}
	return nil
}

func (w *windows) Key(key input.KeySpec, pressed bool) error {
	if err := w.accept(pressed); err != nil {
		return err
	}
	return w.FakeInjector.Key(key, pressed)
}

func (w *windows) MouseButton(code protocol.MouseButtonCode, pressed bool) error {
	if err := w.accept(pressed); err != nil {
		return err
	}
	return w.FakeInjector.MouseButton(code, pressed)
}

func (w *windows) isProtected() bool {
	w.mu.Lock()
	defer w.mu.Unlock()
	w.reads++
	return w.protected
}

func (w *windows) set(protected, stubborn bool) {
	w.mu.Lock()
	defer w.mu.Unlock()
	w.protected, w.stubborn = protected, stubborn
}

func (w *windows) counts() (reads, refused int) {
	w.mu.Lock()
	defer w.mu.Unlock()
	return w.reads, w.refused
}

type heldHost struct {
	host
	win *windows
	clk *fakes.FakeClock
}

func newHeldHost(t *testing.T) heldHost {
	t.Helper()
	h, _ := newVideoHost(t, 1920, 1080, 1920, 1080)
	w := &windows{FakeInjector: h.inj}
	h.srv.cfg.Injector = w
	h.srv.cfg.ProtectedScreen = w.isProtected
	return heldHost{host: h, win: w, clk: h.srv.cfg.Clock.(*fakes.FakeClock)}
}

// tick lets the host look at the protected screen once more. It returns when the host has looked.
func (h heldHost) tick(t *testing.T) {
	t.Helper()
	before, _ := h.win.counts()
	h.clk.Advance(releaseInterval)
	waitUntil(t, "the host to look at the screen", func() bool { reads, _ := h.win.counts(); return reads > before })
}

// inputs sends events of one connection and waits for each acknowledgement, skipping the video.
type inputs struct {
	*phone
	p   *peer
	t   *testing.T
	seq uint32
}

func (h heldHost) start(t *testing.T) *inputs {
	t.Helper()
	p := connect(t, h.srv)
	p.authenticate(h.pin)
	return &inputs{phone: p.watch(), p: p, t: t}
}

func (i *inputs) send(build func(seq uint32) protocol.Message) {
	i.t.Helper()
	i.seq++
	i.p.send(build(i.seq))
	waitUntil(i.t, "the acknowledgement", func() bool { return i.acknowledged(i.seq) })
}

func (i *inputs) position(position uint16, state protocol.PressState) {
	i.t.Helper()
	i.send(func(seq uint32) protocol.Message {
		return protocol.KeyPosition{Seq: seq, Position: position, Pressed: state}
	})
}

func (i *inputs) bar(code uint16, state protocol.PressState) {
	i.t.Helper()
	i.send(func(seq uint32) protocol.Message { return protocol.Key{Seq: seq, Key: code, Pressed: state} })
}

func (i *inputs) button(code protocol.MouseButtonCode, state protocol.PressState) {
	i.t.Helper()
	i.send(func(seq uint32) protocol.Message { return button(seq, code, state) })
}

func (i *inputs) releaseAll() {
	i.t.Helper()
	i.send(func(seq uint32) protocol.Message { return protocol.ReleaseAll{Seq: seq} })
}

const down, up = protocol.StatePressed, protocol.StateReleased

// scan is what the Injector receives for a physical key.
func scan(position uint16, state protocol.PressState) fakes.RecordedInputEvent {
	return fakes.RecordedInputEvent{
		Kind: "key", Scan: position & 0xFF, Extended: position>>8 == 0xE0, Pressed: state == down,
	}
}

func virtual(vk uint16, state protocol.PressState) fakes.RecordedInputEvent {
	return fakes.RecordedInputEvent{Kind: "key", VK: vk, Extended: vk == 0x5B, Pressed: state == down}
}

func click(code protocol.MouseButtonCode, state protocol.PressState) fakes.RecordedInputEvent {
	return fakes.RecordedInputEvent{Kind: "mouse_button", Button: code, Pressed: state == down}
}

// wantCtrl is the virtual key the host presses on its own.
const wantCtrl = 0xA2

func (h heldHost) injected(t *testing.T, what string, want ...fakes.RecordedInputEvent) {
	t.Helper()
	if got := h.inj.Snapshot(); !slices.Equal(got, want) {
		t.Fatalf("%s:\n got %+v\nwant %+v", what, got, want)
	}
}

// SPEC-007 AC-2 and AC-6: a physical key goes to Windows by its position, a repeated press goes again, and the side
// buttons are pressed and released like the others.
func TestPhysicalKeysAndSideButtonsAreInjected(t *testing.T) {
	h := newHeldHost(t)
	in := h.start(t)
	in.position(posArrowRight, down)
	in.position(posArrowRight, down)
	in.position(posArrowRight, up)
	in.position(0x0045, down) // Num Lock
	in.position(0x0045, up)
	in.button(protocol.MouseButtonLeft, down)
	in.button(protocol.MouseButtonBack, down)
	in.button(protocol.MouseButtonBack, up)
	in.button(protocol.MouseButtonLeft, up)
	numLock := fakes.RecordedInputEvent{Kind: "key", VK: 0x90, Extended: true}
	numLockDown := numLock
	numLockDown.Pressed = true
	h.injected(t, "keys and buttons",
		scan(posArrowRight, down), scan(posArrowRight, down), scan(posArrowRight, up), numLockDown, numLock,
		click(protocol.MouseButtonLeft, down), click(protocol.MouseButtonBack, down),
		click(protocol.MouseButtonBack, up), click(protocol.MouseButtonLeft, up))
}

// SPEC-007 AC-11: the common keys and the buttons go first, then Alt, Win, Shift and Ctrl. Releasing Alt or Win alone
// would open a menu, so the host holds Ctrl while it does.
func TestReleaseOrder(t *testing.T) {
	for name, c := range map[string]struct {
		press func(*inputs)
		want  []fakes.RecordedInputEvent
	}{
		"a common key and a button in the order they were pressed": {
			press: func(i *inputs) {
				i.position(posCtrl, down)
				i.button(protocol.MouseButtonRight, down)
				i.position(posA, down)
			},
			want: []fakes.RecordedInputEvent{click(protocol.MouseButtonRight, up), scan(posA, up), scan(posCtrl, up)},
		},
		"Alt alone": {
			press: func(i *inputs) { i.position(posAlt, down) },
			want:  []fakes.RecordedInputEvent{virtual(wantCtrl, down), scan(posAlt, up), virtual(wantCtrl, up)},
		},
		"Win of the bar with Shift and a key": {
			press: func(i *inputs) {
				i.bar(input.KeyWin, down)
				i.position(posRightShift, down)
				i.position(posA, down)
			},
			want: []fakes.RecordedInputEvent{
				scan(posA, up), virtual(wantCtrl, down), virtual(0x5B, up), scan(posRightShift, up), virtual(wantCtrl, up),
			},
		},
		"everything, with Ctrl already held": {
			press: func(i *inputs) {
				for _, p := range []uint16{posRightCtrl, posShift, posWin, posAltGr} {
					i.position(p, down)
				}
			},
			want: []fakes.RecordedInputEvent{scan(posAltGr, up), scan(posWin, up), scan(posShift, up), scan(posRightCtrl, up)},
		},
		"nothing": {press: func(*inputs) {}},
	} {
		t.Run(name, func(t *testing.T) {
			// The order is the same for the message, for the end of the session and for a lost link.
			for how, end := range map[string]func(heldHost, *inputs){
				"ReleaseAll": func(_ heldHost, i *inputs) { i.releaseAll() },
				"end": func(_ heldHost, i *inputs) {
					i.p.send(protocol.Close{Reason: protocol.CloseEndedByClient})
					i.p.waitDone()
				},
				"drop": func(_ heldHost, i *inputs) {
					_ = i.p.conn.Close()
					i.p.waitDone()
				},
			} {
				h := newHeldHost(t)
				in := h.start(t)
				c.press(in)
				pressed := len(h.inj.Snapshot())
				end(h, in)
				if got := h.inj.Snapshot()[pressed:]; !slices.Equal(got, c.want) {
					t.Errorf("%s:\n got %+v\nwant %+v", how, got, c.want)
				}
			}
		})
	}
}

// SPEC-007 AC-14: the same key held by the bar and by the physical keyboard is only released when both let go of it.
func TestKeyHeldInTwoPlaces(t *testing.T) {
	h := newHeldHost(t)
	in := h.start(t)
	in.bar(input.KeyCtrl, down)
	in.position(posCtrl, down)
	in.bar(input.KeyCtrl, up)
	in.position(posA, down)
	in.position(posA, up)
	in.position(posCtrl, up)
	in.position(posCtrl, up) // nobody holds it any more
	h.injected(t, "bar and keyboard",
		virtual(wantCtrl, down), scan(posCtrl, down), scan(posA, down), scan(posA, up), virtual(wantCtrl, up))

	// The two Ctrl keys are different keys.
	in.position(posCtrl, down)
	in.position(posRightCtrl, down)
	in.position(posCtrl, up)
	if got := h.inj.Snapshot(); got[len(got)-1] != scan(posCtrl, up) {
		t.Fatalf("last event = %+v, want the left Ctrl released", got[len(got)-1])
	}
}

// SPEC-007 AC-20 and Cenário 4: Windows refuses the releases made during a protected screen. The host keeps them, only
// reads the state of the screen while it is up, and makes them at most 1 s after it goes away, whatever happened to the
// session in the meantime.
func TestReleaseRefusedByAProtectedScreenIsMadeLater(t *testing.T) {
	cases := map[string]func(*testing.T, heldHost, *inputs){
		"during the session":    func(*testing.T, heldHost, *inputs) {},
		"with the video paused": func(_ *testing.T, _ heldHost, i *inputs) { i.p.send(protocol.VideoPause{}) },
		"after a drop": func(t *testing.T, h heldHost, i *inputs) {
			_ = i.p.conn.Close()
			i.p.waitDone()
			waitForState(t, h.sessions, session.AwaitingReconnect)
		},
		"after the end": func(t *testing.T, h heldHost, i *inputs) {
			i.p.send(protocol.Close{Reason: protocol.CloseEndedByClient})
			i.p.waitDone()
			h.assertEnded(t)
		},
	}
	// Refusals of a protected screen never count towards giving up. One more request than that would start over the
	// count and hide it, so each amount is a case.
	for times := range releaseAttempts {
		cases[fmt.Sprintf("after asking %d times", times+1)] = func(_ *testing.T, _ heldHost, i *inputs) {
			for range times + 1 {
				i.releaseAll()
			}
		}
	}
	for name, meanwhile := range cases {
		t.Run(name, func(t *testing.T) {
			h := newHeldHost(t)
			in := h.start(t)
			for _, p := range []uint16{posCtrl, posShift, posEnter} {
				in.position(p, down)
			}
			in.button(protocol.MouseButtonLeft, down)
			h.win.set(true, false)
			for _, p := range []uint16{posEnter, posShift, posCtrl} {
				in.position(p, up)
			}
			in.button(protocol.MouseButtonLeft, up)
			pressed := h.inj.Snapshot()
			if len(pressed) != 4 {
				t.Fatalf("events = %+v, want only the four presses", pressed)
			}
			meanwhile(t, h, in)

			_, refused := h.win.counts()
			for range 5 {
				h.tick(t)
			}
			if _, now := h.win.counts(); now != refused {
				t.Fatalf("the host tried %d inputs while the protected screen was up", now-refused)
			}
			h.win.set(false, false)
			h.tick(t)
			waitUntil(t, "the releases", func() bool { return len(h.inj.Snapshot()) == 8 })
			h.injected(t, "after the protected screen", append(pressed,
				scan(posEnter, up), click(protocol.MouseButtonLeft, up), scan(posShift, up), scan(posCtrl, up))...)
		})
	}
}

// SPEC-007 AC-20: Alt alone, kept during the protected screen, is released with Ctrl held, as in every release the user
// did not make.
func TestAltKeptByAProtectedScreenDoesNotOpenAMenu(t *testing.T) {
	h := newHeldHost(t)
	in := h.start(t)
	in.position(posAlt, down)
	h.win.set(true, false)
	in.position(posAlt, up)
	h.win.set(false, false)
	h.tick(t)
	waitUntil(t, "the release", func() bool { return len(h.inj.Snapshot()) == 4 })
	h.injected(t, "Alt after the protected screen",
		scan(posAlt, down), virtual(wantCtrl, down), scan(posAlt, up), virtual(wantCtrl, up))
}

// SPEC-007 AC-20: pressing the key again cancels the release that was kept: the user is holding it now.
func TestNewPressCancelsTheReleaseThatWasKept(t *testing.T) {
	h := newHeldHost(t)
	in := h.start(t)
	in.position(posShift, down)
	in.button(protocol.MouseButtonLeft, down)
	h.win.set(true, false)
	in.position(posShift, up)
	in.button(protocol.MouseButtonLeft, up)
	in.position(posShift, down) // still refused: it changes nothing
	h.win.set(false, false)
	in.position(posShift, down)
	h.tick(t)
	waitUntil(t, "the release of the button", func() bool { return len(h.inj.Snapshot()) == 4 })
	h.injected(t, "only the button is released",
		scan(posShift, down), click(protocol.MouseButtonLeft, down), scan(posShift, down), click(protocol.MouseButtonLeft, up))
	in.position(posShift, up)
	h.injected(t, "the key is released by the user",
		scan(posShift, down), click(protocol.MouseButtonLeft, down), scan(posShift, down), click(protocol.MouseButtonLeft, up),
		scan(posShift, up))
}

// SPEC-007 AC-20 and AC-22: outside a protected screen the host tries three times, writes that it failed without saying
// which key, and tries again when Windows accepts another release.
func TestReleaseRefusedForAnotherReasonIsGivenUp(t *testing.T) {
	logged := captureLog(t)
	h := newHeldHost(t)
	in := h.start(t)
	in.position(posShift, down)
	in.position(posA, down)
	h.win.set(false, true)
	in.position(posShift, up)
	h.tick(t)
	h.tick(t)
	waitUntil(t, "the third refusal", func() bool { _, refused := h.win.counts(); return refused == 3 })
	waitUntil(t, "the log", func() bool { return strings.Contains(logged.String(), "refused to release") })
	if text := logged.String(); strings.Count(text, "\n") != 1 || strings.Contains(strings.ToLower(text), "shift") {
		t.Fatalf("log = %q, want one line without the key", text)
	}
	// Nothing is left to wait for.
	time.Sleep(20 * time.Millisecond)
	h.clk.Advance(releaseInterval)
	time.Sleep(20 * time.Millisecond)
	if _, refused := h.win.counts(); refused != 3 {
		t.Fatalf("the host tried %d times, want 3", refused)
	}

	h.win.set(false, false)
	in.position(posA, up)
	h.injected(t, "the next release brings the other one",
		scan(posShift, down), scan(posA, down), scan(posA, up), scan(posShift, up))
}

// SPEC-001, Reconexão: a connection that was replaced and is slow to end does not release what the new one holds.
func TestLateEndOfTheOldConnectionKeepsTheNewKeys(t *testing.T) {
	h := newHeldHost(t)
	old, new := holder{session: 1, via: protocol.MsgKeyPosition}, holder{session: 2, via: protocol.MsgKeyPosition}
	spec, _ := input.LookupPosition(posCtrl)
	held := &h.srv.held
	for _, by := range []holder{old, new} {
		if err := held.press(heldTarget{key: spec}, by); err != nil {
			t.Fatal(err)
		}
	}
	held.releaseAll(old.session)
	h.injected(t, "both hold it", scan(posCtrl, down), scan(posCtrl, down))
	held.releaseAll(new.session)
	h.injected(t, "the new one let go", scan(posCtrl, down), scan(posCtrl, down), scan(posCtrl, up))
}
