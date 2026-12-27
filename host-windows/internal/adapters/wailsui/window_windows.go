//go:build windows

package wailsui

import (
	"time"

	"github.com/wailsapp/wails/v3/pkg/application"

	"lazy-remote/host-windows/internal/window"
)

// The smallest page of a window that the user resizes (SPEC-014, "Estrutura e layout").
const (
	minWidth  = 360
	minHeight = 200
)

// showDelay is how long a new window waits, after its first view, for the Show that comes with its size.
const showDelay = 500 * time.Millisecond

// showLimit is how long a new window waits for a first view, which needs its page to speak: a window that stayed hidden
// would leave a click on the icon without an answer. It is a variable only for the check build.
var showLimit = 10 * time.Second

// openWindow is the window while there is one. It belongs to the main thread.
type openWindow struct {
	web  *application.WebviewWindow
	hwnd uintptr

	compact bool
	shown   bool
	// What the window does when it first shows.
	maximize, minimize bool

	ready  bool        // the page can draw
	script string      // draws the last view, for when the page can
	timer  *time.Timer // shows the window when no Show comes
}

func (u *UI) open(place window.Place) {
	if w := u.win; w != nil {
		if w.shown {
			raise(w.hwnd)
		}
		w.minimize = false
		return
	}
	web := u.app.Window.NewWithOptions(application.WebviewWindowOptions{
		Title:               appName,
		URL:                 "/",
		Hidden:              true,
		Width:               place.Width,
		Height:              place.Height,
		DisableResize:       place.Compact,
		MaximiseButtonState: maximiseButton(place.Compact),
		BackgroundColour:    background(u.app.Env.IsDarkMode()),
		// Wails itself turns off the keys of the browser (reload, find, print, tools) and its zoom.
		DefaultContextMenuDisabled: true,
		Windows: application.WindowsWindow{
			Theme:       application.SystemDefault,
			Permissions: deniedPermissions(),
		},
	})
	w := &openWindow{web: web, hwnd: uintptr(web.NativeWindow()), compact: place.Compact, maximize: place.Maximized}
	if w.hwnd == 0 || u.isQuitting() {
		return // Quit came while WebView2 was starting
	}
	u.win = w
	w.timer = u.showLater(w)
	u.shownWindow.Store(w.hwnd)
	move(w.hwnd, place)
	u.setWindowIcons(w.hwnd, dpiOf(w.hwnd)) // after the move, which may change the scale
}

func (u *UI) arrange(place window.Place) {
	w := u.win
	if w == nil {
		return
	}
	w.setCompact(place.Compact)
	switch {
	case !w.shown:
		move(w.hwnd, place)
		w.maximize = place.Maximized
	case isIconic(w.hwnd):
		setRestorePlacement(w.hwnd, place, swShowMinNoActive)
	case isZoomed(w.hwnd) && place.Maximized:
		setRestorePlacement(w.hwnd, place, swShowNA) // stays maximized, without coming to the front
	case isZoomed(w.hwnd):
		setRestorePlacement(w.hwnd, place, swShowNoActivate)
	case place.Maximized:
		move(w.hwnd, place)
		maximizeBehind(w.hwnd)
	default:
		move(w.hwnd, place)
	}
}

func (w *openWindow) setCompact(compact bool) {
	if w.compact == compact {
		return
	}
	w.compact = compact
	// Through Wails, which sets them again once the page runs.
	w.web.SetResizable(!compact)
	w.web.SetMaximiseButtonState(maximiseButton(compact))
}

func maximiseButton(compact bool) application.ButtonState {
	if compact {
		return application.ButtonDisabled
	}
	return application.ButtonEnabled
}

func (u *UI) render(script string) {
	w := u.win
	if w == nil {
		return
	}
	if w.script == "" && !w.shown {
		w.timer.Reset(showDelay) // the page is about to say how tall it is
	}
	w.script = script
	if w.ready {
		w.web.ExecJS(script)
	}
}

// showLater shows a window that got no Show, when its time comes.
func (u *UI) showLater(w *openWindow) *time.Timer {
	return time.AfterFunc(showLimit, func() {
		u.ask(func() {
			if u.win == w {
				u.show(w)
			}
		})
	})
}

// show makes a new window visible, in the state it was asked for.
func (u *UI) show(w *openWindow) {
	if w.shown {
		return
	}
	w.shown = true
	w.timer.Stop()
	if w.maximize {
		showWindow(w.hwnd, swMaximize)
	}
	w.web.Show() // also shows the page, which Wails keeps hidden with the window
	if w.minimize {
		showWindow(w.hwnd, swMinimize)
		return
	}
	raise(w.hwnd)
}

func (u *UI) minimize() {
	switch w := u.win; {
	case w == nil:
	case !w.shown:
		w.minimize = true
	default:
		showWindow(w.hwnd, swMinimize)
	}
}

// closeWindow destroys the window, which frees the memory of WebView2.
func (u *UI) closeWindow() {
	w := u.win
	if w == nil {
		return
	}
	u.forget()
	showWindow(w.hwnd, swHide) // Wails destroys it a moment later
	w.web.Close()
}

func (u *UI) forget() {
	u.win.timer.Stop()
	u.win = nil
	u.shownWindow.Store(0)
}

func (u *UI) placeNow() (window.Place, window.Visibility) {
	w := u.win
	if w == nil {
		return window.Place{}, window.Gone
	}
	visibility := window.Shown
	maximized := w.maximize && !w.shown
	var at rect
	switch {
	case isIconic(w.hwnd):
		visibility = window.Minimized
		var restoresMaximized bool
		at, restoresMaximized = restorePlacement(w.hwnd)
		maximized = restoresMaximized
	case isZoomed(w.hwnd):
		at, _ = restorePlacement(w.hwnd)
		maximized = true
	default:
		at = windowRect(w.hwnd)
	}
	place := placeOf(w.hwnd, at)
	place.Maximized, place.Compact = maximized, w.compact
	return place, visibility
}

// windowProc sees the messages of the windows of the program before Wails does, on the main thread. It reports whether
// the message is dealt with.
func (u *UI) windowProc(hwnd uintptr, message uint32, wParam, lParam uintptr) (uintptr, bool) {
	switch message {
	case wmQueryEndSession:
		return 1, true
	case wmEndSession:
		// Kept from Wails, which ends the program also when Windows gave up shutting down.
		if wParam != 0 {
			u.systemEnds()
		}
		return 0, true
	case wmInitMenuPopup:
		u.boldOpenItem(hwnd, wParam, lParam)
	case wmDPIChanged:
		// The new scale asks for icons of other sizes. Wails then resizes the window.
		if _, has := u.icons[hwnd]; has {
			u.setWindowIcons(hwnd, int(wParam&0xFFFF))
		}
	case wmNCDestroy:
		u.releaseWindowIcons(hwnd)
	}
	w := u.win
	if w == nil || hwnd != w.hwnd {
		return 0, false
	}
	switch message {
	case wmClose:
		// Close forgets the window before closing it, so this is the user: the button, Alt+F4 or the taskbar.
		if !u.isQuitting() {
			place, _ := u.placeNow()
			u.forget()
			u.bound().Closed(place)
		}
	case wmGetMinMaxInfo:
		if !w.compact {
			setMinimumSize(hwnd, lParam, minWidth, minHeight)
			return 0, true
		}
	}
	return 0, false
}

// systemEnds waits, on the main thread, for the session to end: Windows may end the process once it returns.
func (u *UI) systemEnds() {
	u.endOnce.Do(func() {
		u.giveUp() // nothing can be answered while this thread waits
		u.config.OnSystemEnd()
		go u.Quit() // from outside, so that it runs after this message
	})
}
