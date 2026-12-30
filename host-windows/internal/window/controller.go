package window

import (
	"context"
	"log"
	"net/netip"
	"reflect"
	"slices"
	"sync"
	"time"

	"lazy-remote/host-windows/internal/authorized"
	"lazy-remote/host-windows/internal/clock"
	"lazy-remote/host-windows/internal/session"
	"lazy-remote/host-windows/internal/settings"
	"lazy-remote/host-windows/internal/video"
)

const (
	// refresh is how often everything is computed again while the window is on the screen, for the countdowns.
	refresh = time.Second

	// copiedFor is how long an address says that it was copied.
	copiedFor = 2 * time.Second
)

// Config is what a Controller needs.
type Config struct {
	Clock clock.Clock
	Shell Shell

	// Settings keeps the options, and Initial are those read when the program opened.
	Settings Settings
	Initial  settings.Settings

	// Phones is the list of authorized phones that the Sessions use from the start, or nil with a PIN in every session.
	// OpenList reads the list again, and never returns nil.
	Phones   *authorized.List
	OpenList func() *authorized.List

	Startup Startup
	Awake   Awake

	// Addresses are those of the computer when the program opens; SetAddresses follows their changes.
	Addresses []netip.Addr
	Port      uint16

	// SearchUnavailable tells that another program holds the UDP port of the search.
	SearchUnavailable bool

	// RunID is different each time the program opens. It is part of the Ref of the notices, so that a button of an old
	// one is never taken for a button of this run.
	RunID string

	// Hidden starts the program without showing the window.
	Hidden bool
}

// Controller decides what the window, the icon beside the clock, its menu and the notices show, and what each click
// does. Only the goroutine of Run touches its state and calls the Shell, the Sessions, the Settings, the Startup and
// the Awake: the other methods leave a message for it and return at once, also before Run starts.
type Controller struct {
	config Config

	// mu only guards the inbox, so that leaving a message never waits for what Run is doing.
	mu    sync.Mutex
	inbox []func()
	wake  chan struct{}

	// Everything below belongs to the goroutine of Run.
	sessions Sessions
	settings settings.Settings

	addresses  []netip.Addr
	compatible bool

	// viewing is what the phone of session viewingOf sees: the newest one whose start arrived.
	viewing   video.Viewing
	viewingOf uint64

	// phones is the list last given to the Sessions. It may only be read here while they don't use it, which is while
	// Snapshot.List is nil: with a PIN in every session.
	phones *authorized.List

	// place is where the window of the current state goes, and saved where it goes back to after a session. requested
	// is what was last asked of the Shell, and applied what the Shell made of it. windowCompact is the shape of the
	// window that was last asked: it is not that of place when a session starts or ends just as the window is closed.
	place, saved, requested, applied Place
	windowCompact                    bool
	compactHeight                    int
	userSized                        bool

	// ready, view, fitted and unshown are those of the window there is: whether its page can draw, what it last got,
	// the number of the last CommandFit heard of it, and whether it still waits for Show.
	ready   bool
	view    *View
	fitted  int
	unshown bool

	tray    Tray
	hasTray bool

	// quit and removing are the open questions, and questions numbers them, so that a late answer answers no other.
	quit      *quitQuestion
	removing  *removal
	questions int
	quitting  bool

	// copied is the address that says it was copied, until the clock reaches copiedUntil.
	copied      string
	copiedUntil uint64

	// started are the sessions already seen, and notices the session of each notice of a connection.
	started map[uint64]bool
	notices map[string]uint64

	// startup is what Windows says about opening the program. notSaved and startupRefused are the failures that the
	// window tells until the same action works or it closes.
	startup, notSaved, startupRefused bool

	// held is the session that keeps the computer awake, or zero, and awakeFailed the last one that could not.
	held, awakeFailed uint64
}

// quitQuestion asks before quitting during the session with that number. before is how the window was, to go back to.
type quitQuestion struct {
	id      string
	session uint64
	before  Visibility
}

// removal asks before removing the phone with that key.
type removal struct {
	id  string
	key authorized.Key
}

var (
	_ Events           = (*Controller)(nil)
	_ session.Observer = (*Controller)(nil)
)

// New creates a Controller. Nothing happens until Run.
func New(config Config) *Controller {
	return &Controller{
		config:        config,
		wake:          make(chan struct{}, 1),
		settings:      config.Initial,
		phones:        config.Phones,
		addresses:     slices.Clone(config.Addresses),
		place:         Place{Centered: true, Width: waitingWidth, Height: firstWaitingHeight},
		compactHeight: firstCompactHeight,
		started:       map[uint64]bool{},
		notices:       map[string]uint64{},
	}
}

// Run shows the window, unless Config.Hidden, and acts on what happens until ctx is done.
func (c *Controller) Run(ctx context.Context, sessions Sessions) {
	c.start(sessions)
	defer c.stop()
	timer := c.config.Clock.NewTimer(c.wait())
	defer timer.Stop()
	for ctx.Err() == nil {
		select {
		case <-ctx.Done():
		case <-c.wake:
			c.process()
		case <-timer.C():
			c.tick()
		}
		timer.Reset(c.wait())
	}
}

// SetAddresses replaces the addresses of the computer.
func (c *Controller) SetAddresses(addresses []netip.Addr) {
	addresses = slices.Clone(addresses)
	c.post(func() { c.addresses = addresses })
}

// SetViewing tells what the phone of the session with that number sees. It comes after the start of the session, and
// is ignored once another one has started: the connection of the phone before may take a moment to end.
func (c *Controller) SetViewing(number uint64, viewing video.Viewing) {
	c.post(func() {
		if number == c.viewingOf {
			c.viewing = viewing
		}
	})
}

// SetCompatibleCapture tells whether the screen is captured in the slower, compatible way. It stays so until told
// otherwise, also from one session to the next.
func (c *Controller) SetCompatibleCapture(on bool) {
	c.post(func() { c.compatible = on })
}

// OnStateChange implements session.Observer. The snapshot is queued, and not just a sign to look again, so that a
// session that is over before Run looks is still told.
func (c *Controller) OnStateChange(s session.Snapshot) {
	c.post(func() {
		if s.State == session.Waiting {
			return
		}
		if s.Session > c.viewingOf {
			c.viewingOf, c.viewing = s.Session, video.Viewing{}
		}
		c.note(s)
	})
}

// OnNotice implements session.Observer. The end of a session gives no banner and no notice (SPEC-014, "Sessão ativa").
func (c *Controller) OnNotice(session.Notice) {}

// OpenRequested implements Events.
func (c *Controller) OpenRequested() { c.post(c.openRequested) }

// EndRequested implements Events.
func (c *Controller) EndRequested() { c.post(c.endRequested) }

// QuitRequested implements Events.
func (c *Controller) QuitRequested() { c.post(c.quitRequested) }

// Closed implements Events.
func (c *Controller) Closed(place Place) { c.post(func() { c.closed(place) }) }

// PageMessage implements Events.
func (c *Controller) PageMessage(message string) { c.post(func() { c.command(message) }) }

// NoticeClicked implements Events.
func (c *Controller) NoticeClicked(ref, action string) {
	c.post(func() { c.noticeClicked(ref, action) })
}

// post leaves a message for Run. The inbox has no limit, so that no click is lost and no caller waits.
func (c *Controller) post(message func()) {
	c.mu.Lock()
	c.inbox = append(c.inbox, message)
	c.mu.Unlock()
	select {
	case c.wake <- struct{}{}:
	default:
	}
}

// start is what Run does before the first event.
func (c *Controller) start(sessions Sessions) {
	c.sessions = sessions
	c.update()
	if !c.config.Hidden {
		c.open()
	}
}

// process acts on the messages left since the last time, in the order they came.
func (c *Controller) process() {
	c.mu.Lock()
	messages := c.inbox
	c.inbox = nil
	c.mu.Unlock()
	for _, message := range messages {
		if c.quitting {
			return
		}
		message()
		c.update()
	}
}

// tick is what the passing of time changes. It also notices a window that the user restored, which nothing tells.
func (c *Controller) tick() {
	expired := c.copied != "" && c.config.Clock.MonotonicMicros() >= c.copiedUntil
	if expired {
		c.copied = ""
	}
	if c.follow() == Shown || expired {
		c.update()
	}
}

// wait is how long until the next tick.
func (c *Controller) wait() time.Duration {
	now := c.config.Clock.MonotonicMicros()
	switch {
	case c.copied == "":
		return refresh
	case now >= c.copiedUntil:
		return 0
	}
	return min(refresh, time.Duration(c.copiedUntil-now)*time.Microsecond)
}

// stop is what Run does when it ends.
func (c *Controller) stop() {
	c.config.Awake.Release()
}

// update brings the window, the icon and the computer in line with the session and with what was chosen, and returns
// the snapshot it went by.
func (c *Controller) update() session.Snapshot {
	s := c.sessions.Snapshot()
	if c.quitting {
		return s
	}
	if s.State != session.Waiting {
		c.note(s)
	}
	visibility := c.follow()
	if c.quit != nil && c.quit.session != s.Session {
		c.dismissQuit()
		visibility = c.follow()
	}
	c.setCompact(s.State != session.Waiting, visibility)
	if c.removing != nil {
		if _, shown := listedPhone(s, c.removing.key); !shown {
			c.removing = nil
		}
	}
	c.keepAwake(s)
	c.showTray(s)
	if visibility != Gone {
		c.resize()
	}
	c.render(s)
	return s
}

// note acts once on each session, when it is first seen.
func (c *Controller) note(s session.Snapshot) {
	if c.started[s.Session] {
		return
	}
	c.started[s.Session] = true
	c.removing = nil
	if c.settings.NotifyConnection {
		c.tellConnected(s)
	}
}

// render hands the page what it has to draw, when that changed.
func (c *Controller) render(s session.Snapshot) {
	if !c.ready {
		return
	}
	view := c.viewOf(s)
	if c.view != nil && reflect.DeepEqual(*c.view, view) {
		return
	}
	c.view = &view
	c.config.Shell.Render(view)
}

func (c *Controller) showTray(s session.Snapshot) {
	tray := trayOf(s)
	if c.hasTray && tray == c.tray {
		return
	}
	c.tray, c.hasTray = tray, true
	c.config.Shell.SetTray(tray)
}

// keepAwake holds the computer awake during an active session, with that option on (SPEC-014 AC-10).
func (c *Controller) keepAwake(s session.Snapshot) {
	var want uint64
	if s.State == session.Active && c.settings.KeepAwake {
		want = s.Session
	}
	if want == c.held {
		return
	}
	c.held = want
	if want == 0 {
		c.config.Awake.Release()
		return
	}
	if err := c.config.Awake.Hold(); err != nil && c.awakeFailed != want {
		c.awakeFailed = want
		log.Printf("window: the computer may sleep during the session: %v", err)
	}
}

func (c *Controller) openRequested() {
	c.update()
	c.open()
}

func (c *Controller) endRequested() {
	if s := c.update(); s.State != session.Waiting {
		c.sessions.EndSession(s.Session)
	}
}

// quitRequested quits at once without a session, and asks first during one.
func (c *Controller) quitRequested() {
	s := c.update()
	if s.State == session.Waiting {
		c.quitNow()
		return
	}
	if c.quit == nil {
		c.quit = &quitQuestion{id: c.nextQuestion(), session: s.Session, before: c.follow()}
	}
	c.open()
}

func (c *Controller) quitNow() {
	c.quitting = true
	c.config.Shell.Quit()
}

// dismissQuit closes the question about quitting and leaves the window as it was before it.
func (c *Controller) dismissQuit() {
	before := c.quit.before
	c.quit = nil
	switch before {
	case Gone:
		c.config.Shell.Close()
		c.forgetWindow()
	case Minimized:
		c.config.Shell.Minimize()
	}
}

// closed is the user closing the window: the program and the session go on, and an open question is cancelled.
func (c *Controller) closed(place Place) {
	c.adopt(place)
	c.quit = nil
	c.forgetWindow()
	c.tellStillOpen()
}

func (c *Controller) noticeClicked(ref, action string) {
	switch action {
	case "":
		c.openRequested()
	case ActionEndSession:
		if number, ok := c.notices[ref]; ok {
			c.sessions.EndSession(number)
		}
	}
}
