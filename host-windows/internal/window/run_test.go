package window

import (
	"context"
	"errors"
	"net/netip"
	"slices"
	"sync"
	"testing"
	"time"

	"lazy-remote/host-windows/internal/authorized"
	"lazy-remote/host-windows/internal/fakes"
	"lazy-remote/host-windows/internal/pairing"
	"lazy-remote/host-windows/internal/protocol"
	"lazy-remote/host-windows/internal/session"
	"lazy-remote/host-windows/internal/settings"
	"lazy-remote/host-windows/internal/video"
)

var _ Sessions = (*session.Manager)(nil)

// run runs the Controller of h until the test ends, and returns how to end it before.
func run(t *testing.T, h *harness) (stop func()) {
	t.Helper()
	ctx, cancel := context.WithCancel(context.Background())
	done := make(chan struct{})
	go func() {
		defer close(done)
		h.c.Run(ctx, h.sessions)
	}()
	stop = func() {
		cancel()
		select {
		case <-done:
		case <-time.After(5 * time.Second):
			t.Error("Run did not end")
		}
	}
	t.Cleanup(stop)
	return stop
}

func receive[T any](t *testing.T, what string, from <-chan T) T {
	t.Helper()
	select {
	case value := <-from:
		return value
	case <-time.After(5 * time.Second):
		t.Fatalf("no %s", what)
		panic("unreachable")
	}
}

// Events come from any goroutine, before, during and after Run, and none of the methods waits for it. A click is not
// lost, nor is the start of a session that ends before Run looks, and the Sessions may tell the Controller of a change
// from inside a request of Run.
func TestRunTakesEventsFromAnyGoroutine(t *testing.T) {
	h := newHarness(t)
	h.shell.quits = make(chan struct{}, 1)
	burst := func() {
		var group sync.WaitGroup
		for range 8 {
			group.Go(func() {
				for range 50 {
					h.c.SetViewing(1, video.Viewing{Monitors: 2})
					h.c.SetCompatibleCapture(true)
					h.c.SetAddresses([]netip.Addr{netip.MustParseAddr("192.168.0.10")})
					h.c.OnNotice(session.NoticeEndedByHost)
					h.c.OpenRequested()
					h.c.PageMessage(`{"command":"ready"}`)
					h.c.Closed(Place{X: 1, Y: 1, Width: 640, Height: 442})
				}
			})
		}
		group.Wait()
	}

	burst()
	h.sessions.connect("Celular pessoal", false)
	h.sessions.end()
	burst()

	stop := run(t, h)
	h.sessions.connect("Tablet da sala", false)
	burst()
	h.c.EndRequested()
	// Without a session this quits at once, so it is heard only after everything before it was acted on.
	h.c.QuitRequested()
	receive(t, "Quit", h.shell.quits)
	stop()

	// After Run, what still happens does not wait either.
	burst()
	h.c.OnStateChange(session.Snapshot{State: session.Active, Session: 9})

	equalSlices(t, "calls", h.sessions.made(), []string{"end 2"})
	var titles []string
	for _, notice := range h.notices() {
		titles = append(titles, notice.Title)
	}
	for _, want := range []string{"Celular pessoal conectou", "Tablet da sala conectou"} {
		if !slices.Contains(titles, want) {
			t.Errorf("notices = %q, lacks %q", titles, want)
		}
	}
	if h.awake.held || h.awake.releases == 0 {
		t.Errorf("the computer stays awake: %+v", h.awake)
	}
}

// SPEC-014 AC-1: Run computes the window again as the clock goes, also while nothing happens.
func TestRunTicksWithTheClock(t *testing.T) {
	h := newHarness(t)
	h.shell.rendered = make(chan View, 8)
	run(t, h)
	h.c.PageMessage(`{"command":"ready"}`)
	equal(t, "note", receive(t, "view", h.shell.rendered).Waiting.PINNote, "Vale por 9:42")

	h.sessions.mu.Lock()
	h.sessions.snap.PIN.Remaining = 9*time.Minute + 41*time.Second
	h.sessions.mu.Unlock()
	// The clock only moves once Run waits for it.
	for deadline := time.Now().Add(5 * time.Second); !h.clock.Due(time.Second); time.Sleep(time.Millisecond) {
		if time.Now().After(deadline) {
			t.Fatal("Run does not wait for the clock")
		}
	}
	h.clock.Advance(time.Second)
	equal(t, "note", receive(t, "view", h.shell.rendered).Waiting.PINNote, "Vale por 9:41")
}

// sequence is a source of randomness that makes every PIN and token differ from the one before.
type sequence struct{ n byte }

func (s *sequence) Read(p []byte) (int, error) {
	s.n++
	clear(p)
	p[len(p)-1] = s.n
	return len(p), nil
}

// hosted is the window with the host of the program, which starts with the list, if there is one. opened counts how
// many times the window read the list again.
func hosted(t *testing.T, store *listStore, list *authorized.List) (h *harness, host *session.Manager, opened *int) {
	t.Helper()
	clk := fakes.NewFakeClock(start)
	codes, err := pairing.New(clk, &sequence{})
	if err != nil {
		t.Fatalf("pairing.New: %v", err)
	}
	h, opened = &harness{t: t, clock: clk, shell: &fakeShell{}}, new(int)
	var options []session.Option
	if list != nil {
		options = append(options, session.PINOnce(list))
	}
	h.c = New(Config{
		Clock: clk, Shell: h.shell, Settings: &fakeSettings{}, Startup: &fakeStartup{}, Awake: &fakeAwake{},
		Initial: settings.Settings{PINEverySession: list == nil, NotifyConnection: true},
		Phones:  list,
		OpenList: func() *authorized.List {
			*opened++
			return authorized.NewList(store, store.phones)
		},
		Port: 47321, RunID: "run", Addresses: []netip.Addr{netip.MustParseAddr("192.168.0.10")},
	})
	host, err = session.New(clk, codes, 30*time.Second, h.c, options...)
	if err != nil {
		t.Fatalf("session.New: %v", err)
	}
	t.Cleanup(func() { host.Shutdown() }) // ends the window of reconnection that a drop leaves running
	h.c.start(host)
	h.drain()
	h.ready()
	return h, host, opened
}

// SPEC-014 and RULE-001: a phone whose removal could not be written stays out while the program is open, also after the
// switch of the PIN is turned on and off, which would read it back from the disk. The banner that tells stays in every
// state until a write of the list works.
func TestRemovalThatWasNotWrittenHoldsThroughTheSwitch(t *testing.T) {
	const unsaved = "Celular pessoal foi removido, mas a mudança não foi gravada. Se o Lazy Remote for reaberto, ele " +
		`volta a entrar sem PIN. Para evitar, apague C:\dados\authorized-phones.json.`
	remote := netip.MustParseAddr("192.168.0.23")
	remove := func(h *harness, n int) {
		h.send(Command{Name: CommandAskRemove, Value: h.view().Waiting.Phones[n].ID})
		h.send(Command{Name: CommandConfirm, Value: h.view().Question.ID})
	}
	for name, fromTheStart := range map[string]bool{"list of the program": true, "list the window opened": false} {
		t.Run(name, func(t *testing.T) {
			logged(t)
			store := &listStore{phones: twoPhones()}
			var list *authorized.List
			if fromTheStart {
				list = authorized.NewList(store, store.phones)
			}
			h, host, opened := hosted(t, store, list)
			if !fromTheStart {
				h.send(Command{Name: CommandPINEverySession, On: false})
			}
			reads := *opened

			store.err = errors.New("disk full")
			remove(h, 0)
			equalSlices(t, "banners", h.view().Banners, []string{unsaved})

			h.send(Command{Name: CommandPINEverySession, On: true})
			equalSlices(t, "banners with a PIN in every session", h.view().Banners, []string{unsaved})
			if h.view().Waiting.Phones != nil {
				t.Error("the list is shown")
			}
			h.send(Command{Name: CommandPINEverySession, On: false})
			equal(t, "times the list was read again", *opened, reads)
			equalSlices(t, "banners once back", h.view().Banners, []string{unsaved})
			phones := h.view().Waiting.Phones
			if len(phones) != 1 || phones[0].Name != "Tablet da sala" {
				t.Errorf("phones = %+v", phones)
			}
			client := session.Client{Key: authorized.Key{1}, HasKey: true, Name: "Celular pessoal"}
			if result, _ := host.StartAuthorized(remote, client); result.Accepted {
				t.Error("the removed phone came in without a PIN")
			}

			// Once a write works, the disk says what the host says, and it is read again.
			store.err = nil
			remove(h, 0)
			equal(t, "banners after writing", len(h.view().Banners), 0)
			h.send(Command{Name: CommandPINEverySession, On: true})
			equal(t, "banners with a PIN in every session", len(h.view().Banners), 0)
			h.send(Command{Name: CommandPINEverySession, On: false})
			equal(t, "times the list was read again", *opened, reads+1)
		})
	}
}

// The window with the host of the program (SPEC-014 AC-1, AC-2, AC-5, AC-11, AC-13 and AC-16): its changes reach the
// window through OnStateChange, also those made from inside a request of the window, and its refusals hold.
func TestWindowWithTheHost(t *testing.T) {
	store := &listStore{}
	h, host, _ := hosted(t, store, nil)

	digits := func() [protocol.PINLength]byte {
		var pin [protocol.PINLength]byte
		copy(pin[:], host.Snapshot().PIN.Digits)
		return pin
	}
	remote := netip.MustParseAddr("192.168.0.23")

	// A new PIN at once, with its whole validity, and an expired one is replaced by itself.
	first := digits()
	h.send(Command{Name: CommandNewPIN})
	second := digits()
	equal(t, "note", h.view().Waiting.PINNote, "Vale por 10:00")
	if first == second || h.view().Waiting.PIN != string(second[:3])+" "+string(second[3:]) {
		t.Errorf("PIN %q after %q, shown %q", second, first, h.view().Waiting.PIN)
	}
	if result, _ := host.Pair(first, remote, session.Client{}); result.Accepted {
		t.Error("the previous PIN was accepted")
	}
	h.pass(pairing.PINValidity)
	if digits() == second || h.view().Waiting.PINNote != "Vale por 10:00" {
		t.Errorf("the expired PIN stayed: %q", h.view().Waiting.PINNote)
	}

	h.send(Command{Name: CommandPINEverySession, On: false})
	equal(t, "switch", h.view().Waiting.PINEverySession, false)
	client := session.Client{Key: authorized.Key{7}, HasKey: true, Name: "Celular pessoal"}
	accepted, control := host.Pair(digits(), remote, client)
	h.drain()
	equal(t, "title", h.view().Session.Title, "Celular pessoal está controlando este computador")
	equal(t, "listed", h.view().Session.Listed, true)
	equal(t, "notice", h.notices()[0].Title, "Celular pessoal conectou")

	host.Drop(accepted.Conn)
	h.drain()
	equal(t, "detail", h.view().Session.Detail, "Esperando ele voltar. A sessão termina sozinha em 0:30.")
	h.c.QuitRequested()
	h.drain()
	h.send(Command{Name: CommandCancel, Value: h.view().Question.ID})
	accepted, control = host.Resume(accepted.Token, remote)
	h.drain()
	equal(t, "notices after coming back", len(h.notices()), 1)

	// The server ends the connection it is told to.
	end := func(command string) {
		t.Helper()
		h.send(Command{Name: command, Value: h.view().Session.ID})
		select {
		case <-control:
		default:
			t.Fatalf("%s told the connection nothing", command)
		}
		host.EndByHost(accepted.Conn)
		h.drain()
	}
	end(CommandEndSession)
	equal(t, "phones", len(h.view().Waiting.Phones), 1)

	accepted, control = host.StartAuthorized(remote, client)
	h.drain()
	equal(t, "session number", h.view().Session.ID, "2")
	h.c.NoticeClicked(h.notices()[0].Ref, ActionEndSession)
	h.drain()
	equal(t, "state after the old notice", host.State(), session.Active)
	select {
	case <-control:
		t.Fatal("an old notice ended the session")
	default:
	}
	end(CommandEndAndRemove)
	equal(t, "phones", len(h.view().Waiting.Phones), 0)

	accepted, control = host.Pair(digits(), remote, client)
	h.drain()
	end(CommandEndSession)
	h.send(Command{Name: CommandAskRemove, Value: h.view().Waiting.Phones[0].ID})
	h.send(Command{Name: CommandConfirm, Value: h.view().Question.ID})
	equal(t, "phones", len(h.view().Waiting.Phones), 0)
	equal(t, "phones on the disk", len(store.phones), 0)
}
