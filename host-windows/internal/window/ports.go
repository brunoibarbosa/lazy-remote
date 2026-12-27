// Package window decides what the window of the host, the icon beside the clock, its menu and the notices of Windows
// show, and what each click does (docs/specs/SPEC-014-windows-window.md). It knows nothing about Windows or about the
// library that draws the window: both stay behind Shell (ADR-0016), so that everything here is tested without opening
// a window.
package window

import (
	"lazy-remote/host-windows/internal/authorized"
	"lazy-remote/host-windows/internal/session"
	"lazy-remote/host-windows/internal/settings"
)

// Shell is the window system: the only part that knows the library that draws the window. The Controller calls it from
// a single goroutine, and none of the methods may wait for the Controller.
type Shell interface {
	// Open brings the window to the front or, when there is none, creates it at place. A new window stays hidden until
	// Show, so that it never shows empty or in the wrong size.
	Open(place Place)

	// Show shows a new window, in front of the others. It does nothing to one that already shows. A window that gets no
	// Show does it by itself half a second after its first Render, or ten seconds after Open.
	Show()

	// Close destroys the window, if there is one. The program stays beside the clock.
	Close()

	// Arrange moves the window, if there is one, and changes its size. It neither brings the window to the front nor
	// opens a minimized one, which takes the place when the user restores it.
	Arrange(place Place)

	// Minimize puts the window, if there is one, back in the taskbar.
	Minimize()

	// Place tells where the window is and whether the user sees it. The place of a maximized or minimized window is the
	// one it goes back to when restored. It is empty when there is no window.
	Place() (Place, Visibility)

	// Render hands the view to the page. It does nothing while there is no window.
	Render(view View)

	// SetTray changes the icon beside the clock, the text over it and its menu.
	SetTray(tray Tray)

	// Notify shows a notice of Windows.
	Notify(notice Notice)

	// Copy puts text in the clipboard.
	Copy(text string) error

	// Quit ends the program in order, as Ctrl+C does in the terminal.
	Quit()
}

// Events are what the window system tells the Controller. They return at once, and come from any goroutine.
type Events interface {
	// OpenRequested asks for the window: a click on the icon, the item of its menu, the text of a notice, or the program
	// started again.
	OpenRequested()

	// EndRequested and QuitRequested are the other two items of the menu.
	EndRequested()
	QuitRequested()

	// Closed tells that the user closed the window, and where it was. It doesn't come after Shell.Close.
	Closed(place Place)

	// PageMessage is a message of the page. The Shell only hands over those of the pages of the program.
	PageMessage(message string)

	// NoticeClicked tells which button of a notice was used. An empty action is a click on its text.
	NoticeClicked(ref, action string)
}

// Visibility is whether the user sees the window.
type Visibility int

const (
	// Gone means that there is no window: only the icon beside the clock.
	Gone Visibility = iota

	// Minimized means that the window is in the taskbar.
	Minimized

	// Shown means that the window is on the screen, perhaps behind others.
	Shown
)

// Place is where the window is and how big it is, in pixels that don't depend on the scale of the screen.
type Place struct {
	// X and Y are the top left corner of the window. Centered asks for the middle of the main screen instead.
	X, Y     int
	Centered bool

	// Width and Height are those of the page: the Shell adds the title bar and the borders, and keeps the window within
	// the screen.
	Width, Height int

	// Maximized fills the screen; the other fields are where the window goes back to.
	Maximized bool

	// Compact is the window of a session: without the maximize button, and with a size that the user doesn't change.
	Compact bool
}

// View is what the page draws. The sentences with a name, a time or a number come ready; the other texts of the design
// are in the page itself. Exactly one of Waiting, Session and a Question to quit fills the window.
type View struct {
	// Banners are the warnings at the top, from the first to the last.
	Banners []string `json:"banners"`

	Waiting *Waiting `json:"waiting"`
	Session *Session `json:"session"`

	// Question waits for an answer. The one about removing a phone goes over Waiting; the one about quitting comes alone.
	Question *Question `json:"question"`
}

// Waiting is the window that is ready to connect a phone.
type Waiting struct {
	// QR is the QR Code without its margin, one string of "0" and "1" (black) for each row. It is nil without a network.
	QR []string `json:"qr"`

	// PIN is written as it is read, like "482 913", and PINNote says for how long it is good. Both are empty without one.
	PIN     string `json:"pin"`
	PINNote string `json:"pinNote"`

	// Addresses are empty without a network.
	Addresses []Address `json:"addresses"`

	// PINEverySession and the three switches below are the options. PINNote and PINEverySessionNote may be empty.
	PINEverySession     bool   `json:"pinEverySession"`
	PINEverySessionNote string `json:"pinEverySessionNote"`
	StartWithWindows    bool   `json:"startWithWindows"`
	NotifyConnection    bool   `json:"notifyConnection"`
	KeepAwake           bool   `json:"keepAwake"`

	// Phones is the list of authorized phones: nil when it is not shown, and empty when it is shown with nobody.
	Phones []Phone `json:"phones"`
}

// Address is one address of the computer, as the user types it in the phone.
type Address struct {
	Text string `json:"text"`

	// Copied is set for a moment after it was copied.
	Copied bool `json:"copied"`
}

// Phone is one line of the list of authorized phones.
type Phone struct {
	// ID goes back in CommandAskRemove.
	ID      string `json:"id"`
	Name    string `json:"name"`
	LastUse string `json:"lastUse"`
}

// Session is the window during a session, also while it waits for the phone to come back.
type Session struct {
	// ID goes back in CommandEndSession and CommandEndAndRemove, so that a late click never ends another session.
	ID     string `json:"id"`
	Title  string `json:"title"`
	Detail string `json:"detail"`

	// Listed shows the second button and what it means: the phone can come back without a PIN.
	Listed bool `json:"listed"`
}

// The kinds of Question.
const (
	QuestionRemove = "remove"
	QuestionQuit   = "quit"
)

// Question asks before something that is not done at once.
type Question struct {
	Kind string `json:"kind"`

	// ID goes back in CommandConfirm and CommandCancel, so that a late answer never answers another question.
	ID      string `json:"id"`
	Title   string `json:"title"`
	Text    string `json:"text"`
	Confirm string `json:"confirm"`
}

// What the page may ask, as the JSON object of Command. Anything else is ignored.
const (
	// CommandReady tells that the page can draw. It comes once for each window.
	CommandReady = "ready"

	// CommandFit tells in Value how wide the window is and how tall is what the page drew in it, in pixels, like
	// "640x442", and in On whether that is the window of a session. It comes whenever one of them changes. N counts
	// them from 1 in each page, because two that come close together may arrive in the wrong order.
	CommandFit = "fit"

	// CommandCopyAddress carries the text of the address, and CommandAskRemove the ID of the phone.
	CommandCopyAddress = "copy-address"
	CommandAskRemove   = "ask-remove"

	CommandNewPIN = "new-pin"

	// The options carry in On what they change to.
	CommandPINEverySession  = "pin-every-session"
	CommandStartWithWindows = "start-with-windows"
	CommandNotifyConnection = "notify-connection"
	CommandKeepAwake        = "keep-awake"

	// The two buttons of a session carry its ID.
	CommandEndSession   = "end-session"
	CommandEndAndRemove = "end-and-remove"

	// The answers carry the ID of the question.
	CommandConfirm = "confirm"
	CommandCancel  = "cancel"
)

// Command is a message of the page.
type Command struct {
	Name  string `json:"command"`
	Value string `json:"value,omitempty"`
	On    bool   `json:"on,omitempty"`
	N     int    `json:"n,omitempty"`
}

// Tray is the icon beside the clock.
type Tray struct {
	// Dot marks a session, active or waiting for the phone.
	Dot bool

	// Text shows when the mouse is over the icon, and Status is the first line of the menu, which only informs. Both say
	// the same as Dot.
	Text   string
	Status string

	// CanEnd shows the item that ends the session.
	CanEnd bool
}

// Notice is a notice of Windows.
type Notice struct {
	// Ref goes back in Events.NoticeClicked. It is never repeated, not even by another run of the program.
	Ref   string
	Title string
	Text  string

	// Buttons are shown in this order; there may be none.
	Buttons []NoticeButton
}

// The buttons of a Notice.
const (
	ActionEndSession = "end-session"
	ActionDismiss    = "dismiss"
)

// NoticeButton is a button of a Notice, whose Action goes back in Events.NoticeClicked.
type NoticeButton struct {
	Action string
	Label  string
}

// Sessions is what the window asks of the host. The implementation is *session.Manager.
type Sessions interface {
	Snapshot() session.Snapshot

	// NewPIN replaces the PIN at once. It only works while there is no session.
	NewPIN() bool

	// RequirePINAlways and RequirePINOnce change when a phone needs the PIN. They only work while there is no session.
	RequirePINAlways() bool
	RequirePINOnce(phones *authorized.List) bool

	// EndSession ends the session with that number, and EndAndRemove also takes its phone off the list. They do nothing
	// when the session is another one or there is none.
	EndSession(number uint64) bool
	EndAndRemove(number uint64) bool

	RemovePhone(key authorized.Key) bool
}

// Settings keeps the options between runs of the program. The implementation is *settings.Store.
type Settings interface {
	// Save writes what the user chose, also over a file that could not be read.
	Save(settings.Settings) error

	// Remember writes what the program itself noted. It leaves a file that could not be read alone.
	Remember(settings.Settings) error
}

// Startup is the option to open the program with Windows, which lives in Windows. The implementation is *startup.Entry.
type Startup interface {
	// Enabled reports whether Windows opens this same file when the user signs in.
	Enabled() (bool, error)
	Set(on bool) error
}

// Awake keeps the computer from sleeping and from turning the screen off by itself. Hold and Release may be repeated.
type Awake interface {
	Hold() error
	Release()
}
