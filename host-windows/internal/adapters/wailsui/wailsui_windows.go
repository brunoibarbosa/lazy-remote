//go:build windows

// Package wailsui is the window system of the host on Windows, behind window.Shell: the window that shows the page, the
// icon beside the clock with its menu, and the notices. It is the only part that knows Wails (ADR-0016), and it decides
// nothing about what they show (docs/specs/SPEC-014-windows-window.md). Only cmd/lazyremote-host may import it;
// automated tests must never import it.
//
// The windows and the icon belong to the main thread, which Run serves. The methods of window.Shell hand it their work,
// which it does in order, so they never wait for what may not be there. Only Place and Copy, which answer, wait for it,
// and give up when no answer can come.
package wailsui

import (
	"encoding/json"
	"errors"
	"fmt"
	"io/fs"
	"log"
	"log/slog"
	"net/http"
	"slices"
	"strings"
	"sync"
	"sync/atomic"
	"time"

	"github.com/wailsapp/wails/v3/pkg/application"

	"lazy-remote/host-windows/internal/window"
)

// Config is what the window system needs from the program.
type Config struct {
	// Page holds index.html, app.css and app.js at its root. Nothing else reaches the window.
	Page fs.FS

	// Icon returns the icon of the program as a PNG, size pixels wide and tall. dot marks a session.
	Icon func(size int, dot bool) []byte

	// DataDir is the working folder of WebView2.
	DataDir string

	// OnSystemEnd is called when Windows is about to shut down, or the user to sign out. It ends the session and
	// returns only when it is over, because Windows may end the program right after.
	OnSystemEnd func()

	// OnNoticesReady is optional. The notices of Windows start with the first notice, which is when their registry keys
	// are written. It is called once, right after, also when they failed to start, as some keys may be written by then.
	OnNoticesReady func()

	// OnFailure is optional. It is called once when the window system fails in a way it can't go on after, on the
	// goroutine where the failure showed, with the window and the icon already gone and nothing answering any more.
	// The process ends when it returns, so what has to happen before the end happens inside it.
	OnFailure func(err error)
}

// ErrNoWebView2 tells that the computer lacks the WebView2 that shows the window.
var ErrNoWebView2 = errors.New("wailsui: WebView2 is not installed")

// The names by which Windows knows the program, and the folder of the WebView2 to use, empty for the one of the
// computer. They are variables only so that a build made to check this package takes others and never meets the
// program.
var (
	appName       = "Lazy Remote"
	instanceID    = "lazy-remote-host"
	webviewFolder = ""
)

// answerTimeout bounds Place and Copy when the main thread is stuck.
const answerTimeout = 10 * time.Second

// UI implements window.Shell with Wails. Create it with New.
type UI struct {
	config Config
	app    *application.App

	mu        sync.Mutex
	events    window.Events
	openAsked bool // the program was started again before Bind
	jobs      []func()
	started   bool // the main thread takes jobs
	quitting  bool

	// gone is closed when the main thread stops answering: on Quit and when Windows ends.
	gone     chan struct{}
	goneOnce sync.Once

	// What a failure takes away, from whatever goroutine it shows on.
	shownWindow atomic.Uintptr
	shownIcon   atomic.Pointer[application.SystemTray]
	failure     sync.Once

	// What follows belongs to the main thread.
	working      bool
	win          *openWindow // nil while there is no window
	tray         *trayIcon
	icons        map[uintptr][2]uintptr // the icons given to each window, small and big
	notices      chan window.Notice     // nil until the first notice, and when the notices failed to start
	noticesTried bool
	endOnce      sync.Once
}

var _ window.Shell = (*UI)(nil)

// New prepares the window system without showing anything. Call it on the main goroutine. When the program is already
// open for this user, New asks that one for its window and ends the process.
func New(config Config) (*UI, error) {
	u := &UI{config: config, gone: make(chan struct{}), icons: map[uintptr][2]uintptr{}}
	page := servePage(config.Page)
	passForeground()
	u.app = application.New(application.Options{
		Name:           appName,
		Logger:         slog.New(slog.NewTextHandler(wailsLog{}, &slog.HandlerOptions{Level: slog.LevelWarn})),
		ErrorHandler:   u.handleError,
		WarningHandler: func(message string) { log.Printf("window: %s", private(message)) },
		PanicHandler:   u.handlePanic,
		Assets: application.AssetOptions{
			Handler: page,
			// The page takes the place of all that Wails would serve, also under /wails/.
			Middleware:     func(http.Handler) http.Handler { return page },
			DisableLogging: true,
		},
		Transport:         noTransport{},
		RawMessageHandler: u.rawMessage,
		OnShutdown:        u.stop,
		SingleInstance: &application.SingleInstanceOptions{
			UniqueID: instanceID,
			// The arguments of the second start are ignored (SPEC-014, "Abrir e fechar").
			OnSecondInstanceLaunch: func(application.SecondInstanceData) { u.openRequested() },
		},
		Windows: application.WindowsOptions{
			WndClass:                      strings.ReplaceAll(appName, " ", ""),
			WndProcInterceptor:            u.windowProc,
			DisableQuitOnLastWindowClosed: true,
			WebviewUserDataPath:           config.DataDir,
			WebviewBrowserPath:            webviewFolder,
		},
	})
	// Without this, Wails would end the process while making the first window, with no message and leaving the icon.
	if version, _ := u.app.Env.Info().PlatformInfo["WebView2"].(string); version == "" {
		return nil, ErrNoWebView2
	}
	return u, nil
}

// Bind sets who is told what happens. It is called before Run.
func (u *UI) Bind(events window.Events) {
	u.mu.Lock()
	u.events = events
	asked := u.openAsked
	u.openAsked = false
	u.mu.Unlock()
	if asked {
		events.OpenRequested()
	}
}

// Run shows the icon beside the clock and serves the window until Quit. It is called on the main goroutine.
func (u *UI) Run() error {
	if u.isQuitting() {
		return nil
	}
	// Watched from here, once the program has chosen where its log goes.
	output := log.Writer()
	log.SetOutput(webviewWatch{output})
	defer log.SetOutput(output)
	application.InvokeAsync(u.start) // Wails keeps it until its loop runs
	err := u.app.Run()
	u.stop()
	if err != nil {
		return fmt.Errorf("wailsui: %w", err)
	}
	return nil
}

func (u *UI) start() {
	u.mu.Lock()
	quitting := u.quitting
	u.started = !quitting
	u.mu.Unlock()
	if quitting {
		u.app.Quit() // Quit came while the loop was starting
		return
	}
	u.tray = u.newTray()
	u.work()
}

// Quit ends the program in order: Run returns, and no icon is left behind.
func (u *UI) Quit() {
	u.mu.Lock()
	first, started := !u.quitting, u.started
	u.quitting = true
	u.mu.Unlock()
	u.giveUp()
	if first && started {
		application.InvokeAsync(u.app.Quit)
	}
}

// stop records that the window system ended, also when Windows or another program ended it.
func (u *UI) stop() {
	u.mu.Lock()
	u.quitting = true
	u.jobs = nil
	u.mu.Unlock()
	u.giveUp()
}

func (u *UI) giveUp() {
	u.goneOnce.Do(func() { close(u.gone) })
}

func (u *UI) isQuitting() bool {
	u.mu.Lock()
	defer u.mu.Unlock()
	return u.quitting
}

// ask has the main thread run job after all that was asked before. It doesn't wait, and reports false after Quit.
func (u *UI) ask(job func()) bool {
	u.mu.Lock()
	if u.quitting {
		u.mu.Unlock()
		return false
	}
	u.jobs = append(u.jobs, job)
	started := u.started
	u.mu.Unlock()
	if started {
		application.InvokeAsync(u.work)
	}
	return true
}

// work runs the jobs on the main thread. Making a window handles messages, so work can be called again before it
// returns: only the first call takes jobs, which keeps their order.
func (u *UI) work() {
	if u.working {
		return
	}
	u.working = true
	defer func() { u.working = false }()
	for job := u.next(); job != nil; job = u.next() {
		job()
	}
}

func (u *UI) next() func() {
	u.mu.Lock()
	defer u.mu.Unlock()
	if u.quitting || len(u.jobs) == 0 {
		return nil
	}
	job := u.jobs[0]
	u.jobs = u.jobs[1:]
	return job
}

// answer is ask for a job with a result, and reports whether it ran. It gives up when the job can't run: before Run,
// after Quit, while Windows ends, and after answerTimeout.
func (u *UI) answer(job func()) bool {
	u.mu.Lock()
	started := u.started
	u.mu.Unlock()
	done := make(chan struct{})
	if !started || !u.ask(func() { job(); close(done) }) {
		return false
	}
	select {
	case <-done:
		return true
	case <-u.gone:
	case <-time.After(answerTimeout):
	}
	return false
}

// bound is who is told what happens. Everything but a second start of the program happens after Bind.
func (u *UI) bound() window.Events {
	u.mu.Lock()
	defer u.mu.Unlock()
	return u.events
}

func (u *UI) openRequested() {
	u.mu.Lock()
	events := u.events
	u.openAsked = events == nil
	u.mu.Unlock()
	if events != nil {
		events.OpenRequested()
	}
}

// Open implements window.Shell.
func (u *UI) Open(place window.Place) {
	u.ask(func() { u.open(place) })
}

// Show implements window.Shell.
func (u *UI) Show() {
	u.ask(func() {
		if u.win != nil {
			u.show(u.win)
		}
	})
}

// Close implements window.Shell.
func (u *UI) Close() {
	u.ask(u.closeWindow)
}

// Arrange implements window.Shell.
func (u *UI) Arrange(place window.Place) {
	u.ask(func() { u.arrange(place) })
}

// Minimize implements window.Shell.
func (u *UI) Minimize() {
	u.ask(u.minimize)
}

// Place implements window.Shell.
func (u *UI) Place() (window.Place, window.Visibility) {
	var place window.Place
	var visibility window.Visibility
	if !u.answer(func() { place, visibility = u.placeNow() }) {
		return window.Place{}, window.Gone
	}
	return place, visibility
}

// Render implements window.Shell.
func (u *UI) Render(view window.View) {
	// encoding/json writes <, >, &, U+2028 and U+2029 as escapes, so no name of a phone ends the call or its line.
	data, err := json.Marshal(view)
	if err != nil {
		log.Printf("window: encode the view: %v", err)
		return
	}
	script := "lazyRemote.render(" + string(data) + ")"
	u.ask(func() { u.render(script) })
}

// SetTray implements window.Shell.
func (u *UI) SetTray(tray window.Tray) {
	u.ask(func() { u.setTray(tray) })
}

// Notify implements window.Shell.
func (u *UI) Notify(notice window.Notice) {
	notice.Buttons = slices.Clone(notice.Buttons)
	u.ask(func() { u.notify(notice) })
}

// Copy implements window.Shell.
func (u *UI) Copy(text string) error {
	var set bool
	if !u.answer(func() { set = u.app.Clipboard.SetText(text) }) {
		return errors.New("wailsui: copy: the window system is not running")
	}
	if !set {
		return errors.New("wailsui: copy: Windows refused the text")
	}
	return nil
}
