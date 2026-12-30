//go:build windows

package wailsui

import (
	"strings"
	"unicode"
	"unicode/utf16"

	"github.com/wailsapp/wails/v3/pkg/application"

	"lazy-remote/host-windows/internal/window"
)

// tooltipUnits is the longest text over the icon that Windows keeps, in units of UTF-16.
const tooltipUnits = 127

// trayIcon is the icon beside the clock and its menu. It belongs to the main thread. Wails puts the icon back when the
// Explorer restarts.
type trayIcon struct {
	icon        *application.SystemTray
	menu        *application.Menu
	status, end *application.MenuItem

	canEnd     bool
	drawn, dot bool
}

func (u *UI) newTray() *trayIcon {
	t := &trayIcon{icon: u.app.SystemTray.New(), menu: application.NewMenu()}
	t.status = t.menu.Add(appName).SetEnabled(false)
	t.end = t.menu.Add("Encerrar sessão").SetHidden(true)
	t.end.OnClick(func(*application.Context) { u.bound().EndRequested() })
	t.menu.AddSeparator()
	t.menu.Add("Abrir o Lazy Remote").OnClick(func(*application.Context) { u.openRequested() })
	t.menu.AddSeparator()
	t.menu.Add("Sair").OnClick(func(*application.Context) { u.bound().QuitRequested() })
	// A right click opens the menu, which is what Wails does by itself.
	t.icon.OnClick(u.openRequested)
	u.tray = t
	u.shownIcon.Store(t.icon)
	u.setTray(window.Tray{Text: appName, Status: appName})
	return t
}

func (u *UI) setTray(tray window.Tray) {
	t := u.tray
	if !t.drawn || t.dot != tray.Dot {
		t.drawn, t.dot = true, tray.Dot
		t.icon.SetIcon(u.config.Icon(systemMetric(smCXSmallIcon), tray.Dot))
	}
	t.icon.SetTooltip(shorten(oneLine(tray.Text), tooltipUnits))
	t.status.SetLabel(menuText(tray.Status))
	t.end.SetHidden(!tray.CanEnd)
	t.canEnd = tray.CanEnd
	t.icon.SetMenu(t.menu) // builds again what the icon opens
}

// boldOpenItem shows "Abrir o Lazy Remote" in bold, as what a click on the icon does, which Wails has no way to say.
// The menu of the icon is the only one that opens outside the window.
func (u *UI) boldOpenItem(hwnd, menu, lParam uintptr) {
	systemMenu := lParam>>16 != 0
	if u.tray == nil || systemMenu || (u.win != nil && hwnd == u.win.hwnd) {
		return
	}
	position := 2 // after the first line and the separator; hidden items are left out
	if u.tray.canEnd {
		position = 3
	}
	setDefaultItem(menu, position)
}

// menuText keeps a name from being taken for a shortcut key, which Windows marks with "&".
func menuText(text string) string {
	return strings.ReplaceAll(oneLine(text), "&", "&&")
}

// oneLine keeps a text in one line: in a menu, a tab would also split it in two columns.
func oneLine(text string) string {
	return strings.Map(func(r rune) rune {
		if unicode.IsControl(r) {
			return ' '
		}
		return r
	}, text)
}

// shorten cuts, with an ellipsis, a text longer than units of UTF-16. Wails would cut it without one.
func shorten(text string, units int) string {
	if len(utf16.Encode([]rune(text))) <= units {
		return text
	}
	length := 0
	for i, r := range text {
		if length += utf16.RuneLen(r); length > units-1 {
			return text[:i] + "…"
		}
	}
	return text
}
