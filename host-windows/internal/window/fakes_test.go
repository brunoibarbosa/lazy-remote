package window

import (
	"bytes"
	"encoding/json"
	"fmt"
	"log"
	"net/netip"
	"os"
	"slices"
	"sync"
	"testing"
	"time"

	"lazy-remote/host-windows/internal/authorized"
	"lazy-remote/host-windows/internal/fakes"
	"lazy-remote/host-windows/internal/pairing"
	"lazy-remote/host-windows/internal/session"
	"lazy-remote/host-windows/internal/settings"
)

// The window of these tests is all in memory: nothing is shown, and nothing of the computer is read or changed.
type fakeShell struct {
	mu         sync.Mutex
	visibility Visibility
	place      Place
	// hidden is a new window that still waits for Show.
	hidden bool
	// screenHeight keeps a window within the screen, when set.
	screenHeight int
	// later makes Arrange take effect only at applyArrange, as a window system that does it in its own time.
	later   bool
	pending *Place

	// shows is where the window was, and how big, when it showed.
	opens, arranges, shows  []Place
	views                   []View
	trays                   []Tray
	notices                 []Notice
	copies                  []string
	closes, minimizes, quit int
	copyErr                 error
	// quits and rendered, when set, hear of each Quit and of each Render.
	quits    chan struct{}
	rendered chan View
}

// put is what a window system does with a place it is given.
func (f *fakeShell) put(p Place) Place {
	if p.Centered {
		p.X, p.Y, p.Centered = 100, 50, false
	}
	if f.screenHeight > 0 && p.Height > f.screenHeight {
		p.Height = f.screenHeight
	}
	return p
}

func (f *fakeShell) Open(p Place) {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.opens = append(f.opens, p)
	if f.visibility == Gone {
		f.place, f.hidden = f.put(p), true
	}
	f.visibility = Shown
}

func (f *fakeShell) Show() {
	f.mu.Lock()
	defer f.mu.Unlock()
	if f.visibility != Gone && f.hidden {
		f.hidden = false
		f.shows = append(f.shows, f.place)
	}
}

func (f *fakeShell) Close() {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.closes++
	f.visibility = Gone
}

func (f *fakeShell) Arrange(p Place) {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.arranges = append(f.arranges, p)
	switch {
	case f.visibility == Gone:
	case f.later:
		f.pending = &p
	default:
		f.place = f.put(p)
	}
}

func (f *fakeShell) applyArrange() {
	f.mu.Lock()
	defer f.mu.Unlock()
	if f.pending != nil {
		f.place, f.pending = f.put(*f.pending), nil
	}
}

func (f *fakeShell) Minimize() {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.minimizes++
	if f.visibility != Gone {
		f.visibility = Minimized
	}
}

func (f *fakeShell) Place() (Place, Visibility) {
	f.mu.Lock()
	defer f.mu.Unlock()
	if f.visibility == Gone {
		return Place{}, Gone
	}
	return f.place, f.visibility
}

func (f *fakeShell) Render(view View) {
	f.mu.Lock()
	defer f.mu.Unlock()
	if f.visibility != Gone {
		f.views = append(f.views, view)
	}
	if f.rendered != nil {
		f.rendered <- view
	}
}

func (f *fakeShell) SetTray(tray Tray) {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.trays = append(f.trays, tray)
}

func (f *fakeShell) Notify(notice Notice) {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.notices = append(f.notices, notice)
}

func (f *fakeShell) Copy(text string) error {
	f.mu.Lock()
	defer f.mu.Unlock()
	if f.copyErr == nil {
		f.copies = append(f.copies, text)
	}
	return f.copyErr
}

func (f *fakeShell) Quit() {
	f.mu.Lock()
	f.quit++
	f.mu.Unlock()
	if f.quits != nil {
		f.quits <- struct{}{}
	}
}

// userMoves and the others below are what a person does with the window.
func (f *fakeShell) userMoves(x, y int) { f.userChanges(func() { f.place.X, f.place.Y = x, y }) }
func (f *fakeShell) userResizes(width, height int) {
	f.userChanges(func() { f.place.Width, f.place.Height = width, height })
}
func (f *fakeShell) userMaximizes() { f.userChanges(func() { f.place.Maximized = true }) }
func (f *fakeShell) userRestores() {
	f.userChanges(func() { f.place.Maximized, f.visibility = false, Shown })
}
func (f *fakeShell) userMinimizes() { f.userChanges(func() { f.visibility = Minimized }) }

func (f *fakeShell) userChanges(change func()) {
	f.mu.Lock()
	defer f.mu.Unlock()
	change()
}

// fakeSessions is the host as the window sees it: every change is told to the observer, as the Manager does.
type fakeSessions struct {
	mu       sync.Mutex
	clock    *fakes.FakeClock
	observer session.Observer
	snap     session.Snapshot
	number   uint64
	calls    []string
	// refuse makes the changes of the PIN fail, as when a session has just started.
	refuse bool
}

func (f *fakeSessions) Snapshot() session.Snapshot {
	f.mu.Lock()
	defer f.mu.Unlock()
	snap := f.snap
	snap.Now = f.clock.Now()
	if snap.List != nil {
		list := *snap.List
		list.Phones = slices.Clone(list.Phones)
		snap.List = &list
	}
	return snap
}

// set changes the snapshot, and tells the observer outside the lock.
func (f *fakeSessions) set(change func(*session.Snapshot)) {
	f.mu.Lock()
	change(&f.snap)
	f.mu.Unlock()
	f.observer.OnStateChange(f.Snapshot())
}

func (f *fakeSessions) record(format string, args ...any) {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.calls = append(f.calls, fmt.Sprintf(format, args...))
}

func (f *fakeSessions) made() []string {
	f.mu.Lock()
	defer f.mu.Unlock()
	return slices.Clone(f.calls)
}

// connect starts a session with a phone of this name, listed or not.
func (f *fakeSessions) connect(name string, listed bool) {
	f.set(func(s *session.Snapshot) {
		f.number++
		*s = session.Snapshot{State: session.Active, Session: f.number, Phone: name, PhoneListed: listed,
			Peer: netip.MustParseAddr("192.168.0.23"), Since: f.clock.Now(), List: s.List}
	})
}

func (f *fakeSessions) drop() {
	f.set(func(s *session.Snapshot) { s.State, s.ReconnectRemaining = session.AwaitingReconnect, 27*time.Second })
}

func (f *fakeSessions) resume() {
	f.set(func(s *session.Snapshot) { s.State, s.ReconnectRemaining = session.Active, 0 })
}

func (f *fakeSessions) end() {
	f.set(func(s *session.Snapshot) {
		*s = session.Snapshot{State: session.Waiting, HasPIN: true, List: s.List,
			PIN: pairing.PINInfo{Digits: "482913", Remaining: 10 * time.Minute}}
	})
}

func (f *fakeSessions) waiting() bool { return f.Snapshot().State == session.Waiting }

func (f *fakeSessions) NewPIN() bool {
	f.record("new pin")
	if !f.waiting() {
		return false
	}
	f.set(func(s *session.Snapshot) { s.PIN = pairing.PINInfo{Digits: "111222", Remaining: 10 * time.Minute} })
	return true
}

func (f *fakeSessions) RequirePINAlways() bool {
	f.record("require PIN always")
	if f.refuse || !f.waiting() {
		return false
	}
	f.set(func(s *session.Snapshot) { s.List = nil })
	return true
}

func (f *fakeSessions) RequirePINOnce(phones *authorized.List) bool {
	f.record("require PIN once")
	if f.refuse || !f.waiting() {
		return false
	}
	f.set(func(s *session.Snapshot) {
		s.List = &session.ListView{Phones: phones.Phones(), Path: phones.Path(), Unreadable: !phones.Readable()}
	})
	return true
}

func (f *fakeSessions) EndSession(number uint64) bool {
	f.record("end %d", number)
	if f.waiting() || f.Snapshot().Session != number {
		return false
	}
	f.end()
	return true
}

func (f *fakeSessions) EndAndRemove(number uint64) bool {
	f.record("end and remove %d", number)
	if f.waiting() || f.Snapshot().Session != number {
		return false
	}
	f.end()
	return true
}

func (f *fakeSessions) RemovePhone(key authorized.Key) bool {
	f.record("remove %d", key[0])
	f.set(func(s *session.Snapshot) {
		s.List = &session.ListView{Path: s.List.Path, Phones: slices.DeleteFunc(slices.Clone(s.List.Phones),
			func(p authorized.Phone) bool { return p.Key == key })}
	})
	return true
}

type fakeSettings struct {
	mu                   sync.Mutex
	saved, remembered    []settings.Settings
	saveErr, rememberErr error
}

func (f *fakeSettings) Save(s settings.Settings) error {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.saved = append(f.saved, s)
	return f.saveErr
}

func (f *fakeSettings) Remember(s settings.Settings) error {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.remembered = append(f.remembered, s)
	return f.rememberErr
}

type fakeStartup struct {
	on              bool
	setErr, readErr error
	reads           int
	sets            []bool
}

func (f *fakeStartup) Enabled() (bool, error) {
	f.reads++
	return f.on, f.readErr
}

func (f *fakeStartup) Set(on bool) error {
	f.sets = append(f.sets, on)
	if f.setErr == nil {
		f.on = on
	}
	return f.setErr
}

type fakeAwake struct {
	held            bool
	holds, releases int
	err             error
}

func (f *fakeAwake) Hold() error {
	f.holds++
	f.held = f.err == nil
	return f.err
}

func (f *fakeAwake) Release() {
	f.releases++
	f.held = false
}

// listStore keeps the list of authorized phones in memory, and fails to when err is set.
type listStore struct {
	phones []authorized.Phone
	err    error
}

func (s *listStore) Save(phones []authorized.Phone) error {
	if s.err != nil {
		return s.err
	}
	s.phones = slices.Clone(phones)
	return nil
}

func (s *listStore) Path() string { return `C:\dados\authorized-phones.json` }

// start is the instant every test begins at.
var start = time.Date(2026, 12, 24, 14, 32, 0, 0, time.UTC)

type harness struct {
	t        *testing.T
	clock    *fakes.FakeClock
	shell    *fakeShell
	sessions *fakeSessions
	settings *fakeSettings
	startup  *fakeStartup
	awake    *fakeAwake
	store    *listStore
	list     func() *authorized.List
	c        *Controller

	// told is how many heights the page of the window there is has told.
	told int
}

// newHarness is a host that waits for a phone, with a PIN in every session, on two networks. Each change edits the
// configuration before the Controller is made.
func newHarness(t *testing.T, changes ...func(*harness, *Config)) *harness {
	t.Helper()
	h := &harness{
		t: t, clock: fakes.NewFakeClock(start), shell: &fakeShell{}, settings: &fakeSettings{},
		startup: &fakeStartup{}, awake: &fakeAwake{}, store: &listStore{},
	}
	h.list = func() *authorized.List { return authorized.NewList(h.store, h.store.phones) }
	h.sessions = &fakeSessions{clock: h.clock, snap: session.Snapshot{State: session.Waiting, HasPIN: true,
		PIN: pairing.PINInfo{Digits: "482913", Remaining: 9*time.Minute + 42*time.Second}}}
	config := Config{
		Clock: h.clock, Shell: h.shell, Settings: h.settings,
		Initial:  settings.Settings{PINEverySession: true, NotifyConnection: true, KeepAwake: true},
		OpenList: func() *authorized.List { return h.list() }, Startup: h.startup, Awake: h.awake,
		Addresses: []netip.Addr{netip.MustParseAddr("192.168.0.10"), netip.MustParseAddr("10.0.0.5")},
		Port:      47321, RunID: "run1",
	}
	for _, change := range changes {
		change(h, &config)
	}
	h.c = New(config)
	h.sessions.observer = h.c
	return h
}

// running is newHarness after Run began and the page said it can draw.
func running(t *testing.T, changes ...func(*harness, *Config)) *harness {
	t.Helper()
	h := newHarness(t, changes...)
	h.c.start(h.sessions)
	h.drain()
	h.ready()
	return h
}

// withPhones starts the host with the PIN only once and these phones listed.
func withPhones(phones ...authorized.Phone) func(*harness, *Config) {
	return func(h *harness, c *Config) {
		h.store.phones = phones
		h.sessions.snap.List = &session.ListView{Phones: phones, Path: h.store.Path()}
		c.Initial.PINEverySession = false
	}
}

func phone(n byte, name string, lastUsed time.Time) authorized.Phone {
	return authorized.Phone{Name: name, Key: authorized.Key{n}, Added: lastUsed, LastUsed: lastUsed}
}

// twoPhones are the phones of the approved screen.
func twoPhones() []authorized.Phone {
	return []authorized.Phone{
		phone(1, "Celular pessoal", start),
		phone(2, "Tablet da sala", time.Date(2026, 12, 12, 20, 0, 0, 0, time.UTC)),
	}
}

// drain does what Run does with the messages, until none is left: acting on one may leave another.
func (h *harness) drain() {
	h.t.Helper()
	for {
		h.c.mu.Lock()
		left := len(h.c.inbox)
		h.c.mu.Unlock()
		if left == 0 || h.c.quitting {
			return
		}
		h.c.process()
	}
}

func (h *harness) send(command Command) {
	h.t.Helper()
	message, err := json.Marshal(command)
	if err != nil {
		h.t.Fatal(err)
	}
	h.c.PageMessage(string(message))
	h.drain()
}

// ready is the page of a new window telling that it can draw. It counts its heights from the start.
func (h *harness) ready() {
	h.t.Helper()
	h.told = 0
	h.send(Command{Name: CommandReady})
}

// fit is the page telling how tall is what it drew last, once it has the width of the window.
func (h *harness) fit(height int) {
	h.t.Helper()
	place, _ := h.shell.Place()
	width := place.Width
	if place.Maximized {
		width = 1920
	}
	h.fits(width, height, h.view().Waiting == nil)
}

// fits is the page telling a height that may be of another view or of another width.
func (h *harness) fits(width, height int, compact bool) {
	h.t.Helper()
	h.told++
	h.fitsAs(h.told, width, height, compact)
}

// fitsAs is the height number n of the page, whenever it arrives.
func (h *harness) fitsAs(n, width, height int, compact bool) {
	h.t.Helper()
	h.send(Command{Name: CommandFit, Value: fmt.Sprintf("%dx%d", width, height), On: compact, N: n})
}

// open asks for the window, as a click on the icon does, and lets the page of a new one say it can draw.
func (h *harness) open() {
	_, before := h.shell.Place()
	h.c.OpenRequested()
	h.drain()
	if before == Gone {
		h.ready()
	}
}

// userCloses is the user closing the window, which the Shell tells with the place it had.
func (h *harness) userCloses() {
	place, _ := h.shell.Place()
	h.shell.userChanges(func() { h.shell.visibility = Gone })
	h.c.Closed(place)
	h.drain()
}

// pass lets the time go by, and ticks once.
func (h *harness) pass(d time.Duration) {
	h.clock.Advance(d)
	h.c.tick()
	h.drain()
}

// view is what is on the page.
func (h *harness) view() View {
	h.t.Helper()
	h.shell.mu.Lock()
	defer h.shell.mu.Unlock()
	if len(h.shell.views) == 0 {
		h.t.Fatal("nothing was rendered")
	}
	return h.shell.views[len(h.shell.views)-1]
}

func (h *harness) tray() Tray {
	h.t.Helper()
	h.shell.mu.Lock()
	defer h.shell.mu.Unlock()
	if len(h.shell.trays) == 0 {
		h.t.Fatal("the icon was never set")
	}
	return h.shell.trays[len(h.shell.trays)-1]
}

func (h *harness) notices() []Notice {
	h.shell.mu.Lock()
	defer h.shell.mu.Unlock()
	return slices.Clone(h.shell.notices)
}

// logged collects what goes to the log during the test.
func logged(t *testing.T) *bytes.Buffer {
	t.Helper()
	var buffer bytes.Buffer
	log.SetOutput(&buffer)
	t.Cleanup(func() { log.SetOutput(os.Stderr) })
	return &buffer
}

func equal[T comparable](t *testing.T, what string, got, want T) {
	t.Helper()
	if got != want {
		t.Errorf("%s = %#v, want %#v", what, got, want)
	}
}

func equalSlices[T comparable](t *testing.T, what string, got, want []T) {
	t.Helper()
	if !slices.Equal(got, want) {
		t.Errorf("%s = %#v, want %#v", what, got, want)
	}
}
