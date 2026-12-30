//go:build windows

package wailsui

import (
	"syscall"
	"unsafe"

	"lazy-remote/host-windows/internal/window"
)

var (
	user32 = syscall.NewLazyDLL("user32.dll")
	shcore = syscall.NewLazyDLL("shcore.dll")
	ole32  = syscall.NewLazyDLL("ole32.dll")

	procAdjustWindowRectExForDpi = user32.NewProc("AdjustWindowRectExForDpi")
	procAllowSetForegroundWindow = user32.NewProc("AllowSetForegroundWindow")
	procCreateIconFromResourceEx = user32.NewProc("CreateIconFromResourceEx")
	procDestroyIcon              = user32.NewProc("DestroyIcon")
	procFindWindow               = user32.NewProc("FindWindowW")
	procGetDpiForWindow          = user32.NewProc("GetDpiForWindow")
	procGetForegroundWindow      = user32.NewProc("GetForegroundWindow")
	procGetMonitorInfo           = user32.NewProc("GetMonitorInfoW")
	procGetSystemMetrics         = user32.NewProc("GetSystemMetrics")
	procGetSystemMetricsForDpi   = user32.NewProc("GetSystemMetricsForDpi")
	procGetWindowLong            = user32.NewProc("GetWindowLongW")
	procGetWindowPlacement       = user32.NewProc("GetWindowPlacement")
	procGetWindowRect            = user32.NewProc("GetWindowRect")
	procGetWindowThreadProcessID = user32.NewProc("GetWindowThreadProcessId")
	procIsIconic                 = user32.NewProc("IsIconic")
	procIsZoomed                 = user32.NewProc("IsZoomed")
	procMonitorFromRect          = user32.NewProc("MonitorFromRect")
	procSendMessage              = user32.NewProc("SendMessageW")
	procSetForegroundWindow      = user32.NewProc("SetForegroundWindow")
	procSetMenuDefaultItem       = user32.NewProc("SetMenuDefaultItem")
	procSetWindowPlacement       = user32.NewProc("SetWindowPlacement")
	procSetWindowPos             = user32.NewProc("SetWindowPos")
	procShowWindow               = user32.NewProc("ShowWindow")
	procShowWindowAsync          = user32.NewProc("ShowWindowAsync")
	procGetDpiForMonitor         = shcore.NewProc("GetDpiForMonitor")
	procCoGetApartmentType       = ole32.NewProc("CoGetApartmentType")
)

const (
	wmClose           = 0x0010
	wmQueryEndSession = 0x0011
	wmEndSession      = 0x0016
	wmGetMinMaxInfo   = 0x0024
	wmSetIcon         = 0x0080
	wmNCDestroy       = 0x0082
	wmInitMenuPopup   = 0x0117
	wmDPIChanged      = 0x02E0

	swHide            = 0
	swMaximize        = 3
	swShowNoActivate  = 4
	swMinimize        = 6
	swShowMinNoActive = 7
	swShowNA          = 8
	swRestore         = 9

	swpNoSize       = 0x0001
	swpNoMove       = 0x0002
	swpNoZOrder     = 0x0004
	swpNoActivate   = 0x0010
	swpFrameChanged = 0x0020

	hwndTopmost    = ^uintptr(0)  // -1
	hwndNotTopmost = ^uintptr(1)  // -2
	gwlStyle       = ^uintptr(15) // -16
	gwlExStyle     = ^uintptr(19) // -20

	wsThickFrame             = 0x00040000
	wpfRestoreToMaximized    = 0x0002
	monitorDefaultToNull     = 0
	monitorDefaultToNearest  = 2
	smCXIcon                 = 11
	smCXSizeFrame            = 32
	smCXSmallIcon            = 49
	smCXPaddedBorder         = 92
	iconSmall, iconBig       = 0, 1
	iconResourceVersion      = 0x00030000
	baseDPI                  = 96
	mdtEffectiveDPI          = 0
	apartmentImplicitMTA     = 1
	singleInstanceNamePrefix = "wails-app-" // as Wails names the window that a second start looks for
)

// rect mirrors RECT, and point, POINT.
type rect struct{ left, top, right, bottom int32 }

type point struct{ x, y int32 }

func rectAt(x, y, width, height int) rect {
	return rect{int32(x), int32(y), int32(x + width), int32(y + height)}
}

func (r rect) x() int      { return int(r.left) }
func (r rect) y() int      { return int(r.top) }
func (r rect) width() int  { return int(r.right - r.left) }
func (r rect) height() int { return int(r.bottom - r.top) }

// windowPlacement mirrors WINDOWPLACEMENT.
type windowPlacement struct {
	length, flags, showCmd   uint32
	minPosition, maxPosition point
	normalPosition           rect
}

// minMaxInfo mirrors MINMAXINFO.
type minMaxInfo struct{ reserved, maxSize, maxPosition, minTrackSize, maxTrackSize point }

// monitorInfo mirrors MONITORINFO.
type monitorInfo struct {
	size          uint32
	monitor, work rect
	flags         uint32
}

// screen is one monitor, in physical pixels, with its scale.
type screen struct {
	bounds, work rect
	dpi          int
}

func screenFrom(monitor uintptr) screen {
	info := monitorInfo{size: uint32(unsafe.Sizeof(monitorInfo{}))}
	procGetMonitorInfo.Call(monitor, uintptr(unsafe.Pointer(&info)))
	var dpiX, dpiY uint32
	hr, _, _ := procGetDpiForMonitor.Call(monitor, mdtEffectiveDPI,
		uintptr(unsafe.Pointer(&dpiX)), uintptr(unsafe.Pointer(&dpiY)))
	if hr != 0 || dpiX == 0 {
		dpiX = baseDPI
	}
	return screen{bounds: info.monitor, work: info.work, dpi: int(dpiX)}
}

// comStarted reports whether COM was started in this thread, and not only in another one of the program.
func comStarted() bool {
	var kind, qualifier int32
	result, _, _ := procCoGetApartmentType.Call(uintptr(unsafe.Pointer(&kind)), uintptr(unsafe.Pointer(&qualifier)))
	return int32(result) >= 0 && qualifier != apartmentImplicitMTA
}

func monitorOf(r rect, otherwise uintptr) uintptr {
	monitor, _, _ := procMonitorFromRect.Call(uintptr(unsafe.Pointer(&r)), otherwise)
	return monitor
}

// screenAt is the screen of a point, or the nearest one. The point (0, 0) is always on the main screen.
func screenAt(x, y int) screen {
	return screenFrom(monitorOf(rectAt(x, y, 1, 1), monitorDefaultToNearest))
}

// The positions of window.Place count the pixels that don't depend on the scale from the top left corner of their
// screen. So they never fall on another screen, and reading a place back gives exactly what was asked.
func toPixels(v, dpi int) int   { return rounded(v*dpi, baseDPI) }
func fromPixels(v, dpi int) int { return rounded(v*baseDPI, dpi) }

func rounded(n, divisor int) int {
	half := divisor / 2
	if n < 0 {
		half = -half
	}
	return (n + half) / divisor
}

func dpiOf(hwnd uintptr) int {
	if dpi, _, _ := procGetDpiForWindow.Call(hwnd); dpi != 0 {
		return int(dpi)
	}
	return baseDPI
}

func styleOf(hwnd uintptr) (style, exStyle uintptr) {
	style, _, _ = procGetWindowLong.Call(hwnd, gwlStyle)
	exStyle, _, _ = procGetWindowLong.Call(hwnd, gwlExStyle)
	return style, exStyle
}

// frameOf is what the title bar and the borders add around the page of the window at that scale.
func frameOf(hwnd uintptr, dpi int) rect {
	style, exStyle := styleOf(hwnd)
	var frame rect
	procAdjustWindowRectExForDpi.Call(uintptr(unsafe.Pointer(&frame)), style, 0, exStyle, uintptr(dpi))
	return frame
}

// resizeBorder is the part of the borders that Windows doesn't draw, on the sides and below a window that can be
// resized. It may pass the edge of the work area, or a window snapped to it would be pushed back.
func resizeBorder(hwnd uintptr, dpi int) int {
	if style, _ := styleOf(hwnd); style&wsThickFrame == 0 {
		return 0
	}
	frame, _, _ := procGetSystemMetricsForDpi.Call(smCXSizeFrame, uintptr(dpi))
	padding, _, _ := procGetSystemMetricsForDpi.Call(smCXPaddedBorder, uintptr(dpi))
	return int(frame+padding) - 1
}

func outerSize(hwnd uintptr, place window.Place, dpi int) (width, height int) {
	frame := frameOf(hwnd, dpi)
	return toPixels(place.Width, dpi) + frame.width(), toPixels(place.Height, dpi) + frame.height()
}

// outerRect is where the window goes, in physical pixels, for its page to be at place: within the work area of its
// screen, or in the middle of the main one when asked or when its screen is gone. It also tells the scale used.
func outerRect(hwnd uintptr, place window.Place) (rect, int) {
	from := screenAt(place.X, place.Y)
	x := from.bounds.x() + toPixels(place.X-from.bounds.x(), from.dpi)
	y := from.bounds.y() + toPixels(place.Y-from.bounds.y(), from.dpi)
	width, height := outerSize(hwnd, place, from.dpi)

	monitor := monitorOf(rectAt(x, y, width, height), monitorDefaultToNull)
	centered := place.Centered || monitor == 0
	var on screen
	if centered {
		on = screenAt(0, 0)
	} else {
		on = screenFrom(monitor)
	}
	width, height = outerSize(hwnd, place, on.dpi)
	border := resizeBorder(hwnd, on.dpi)
	width = min(width, on.work.width()+2*border)
	height = min(height, on.work.height()+border)
	if centered {
		x = on.work.x() + (on.work.width()-width)/2
		y = on.work.y() + (on.work.height()-height)/2
	}
	x = max(on.work.x()-border, min(x, int(on.work.right)+border-width))
	y = max(on.work.y(), min(y, int(on.work.bottom)+border-height))
	return rectAt(x, y, width, height), on.dpi
}

// placeOf is the inverse of outerRect.
func placeOf(hwnd uintptr, at rect) window.Place {
	on := screenAt(at.x(), at.y())
	dpi := dpiOf(hwnd)
	frame := frameOf(hwnd, dpi)
	return window.Place{
		X:      on.bounds.x() + fromPixels(at.x()-on.bounds.x(), on.dpi),
		Y:      on.bounds.y() + fromPixels(at.y()-on.bounds.y(), on.dpi),
		Width:  fromPixels(at.width()-frame.width(), dpi),
		Height: fromPixels(at.height()-frame.height(), dpi),
	}
}

// move puts a window that is neither minimized nor maximized at place, without showing or activating it.
func move(hwnd uintptr, place window.Place) {
	// Reaching a screen of another scale makes the window resize itself, which the second pass sets right.
	for range 2 {
		at, dpi := outerRect(hwnd, place)
		procSetWindowPos.Call(hwnd, 0, uintptr(at.x()), uintptr(at.y()), uintptr(at.width()), uintptr(at.height()),
			swpNoZOrder|swpNoActivate|swpFrameChanged)
		if dpiOf(hwnd) == dpi {
			return
		}
	}
}

func windowRect(hwnd uintptr) rect {
	var r rect
	procGetWindowRect.Call(hwnd, uintptr(unsafe.Pointer(&r)))
	return r
}

func placementOf(hwnd uintptr) windowPlacement {
	p := windowPlacement{length: uint32(unsafe.Sizeof(windowPlacement{}))}
	procGetWindowPlacement.Call(hwnd, uintptr(unsafe.Pointer(&p)))
	return p
}

// workspaceOffset is how far the coordinates of WINDOWPLACEMENT are from those of the screen: the room that a taskbar
// takes at the top or on the left.
func workspaceOffset(at rect) (x, y int) {
	on := screenFrom(monitorOf(at, monitorDefaultToNearest))
	return on.work.x() - on.bounds.x(), on.work.y() - on.bounds.y()
}

// restorePlacement is where a minimized or maximized window goes back to, and whether to maximized.
func restorePlacement(hwnd uintptr) (at rect, maximized bool) {
	p := placementOf(hwnd)
	dx, dy := workspaceOffset(p.normalPosition)
	normal := p.normalPosition
	return rectAt(normal.x()+dx, normal.y()+dy, normal.width(), normal.height()), p.flags&wpfRestoreToMaximized != 0
}

// setRestorePlacement gives a minimized or maximized window the place it goes back to, and the state it takes now.
func setRestorePlacement(hwnd uintptr, place window.Place, show uint32) {
	at, _ := outerRect(hwnd, place)
	dx, dy := workspaceOffset(at)
	p := placementOf(hwnd)
	p.normalPosition = rectAt(at.x()-dx, at.y()-dy, at.width(), at.height())
	p.showCmd = show
	p.flags &^= wpfRestoreToMaximized
	if place.Maximized && show == swShowMinNoActive {
		p.flags |= wpfRestoreToMaximized
	}
	procSetWindowPlacement.Call(hwnd, uintptr(unsafe.Pointer(&p)))
}

func isIconic(hwnd uintptr) bool {
	yes, _, _ := procIsIconic.Call(hwnd)
	return yes != 0
}

func isZoomed(hwnd uintptr) bool {
	yes, _, _ := procIsZoomed.Call(hwnd)
	return yes != 0
}

func showWindow(hwnd uintptr, command uintptr) {
	procShowWindow.Call(hwnd, command)
}

// hideWithoutWaiting hides a window from any goroutine, also when its thread no longer answers.
func hideWithoutWaiting(hwnd uintptr) {
	procShowWindowAsync.Call(hwnd, swHide)
}

// raise brings the window to the front, restoring a minimized one.
func raise(hwnd uintptr) {
	if isIconic(hwnd) {
		showWindow(hwnd, swRestore)
	}
	if ok, _, _ := procSetForegroundWindow.Call(hwnd); ok == 0 {
		// Windows leaves the keyboard with the program in use: at least the window comes above it.
		procSetWindowPos.Call(hwnd, hwndTopmost, 0, 0, 0, 0, swpNoMove|swpNoSize|swpNoActivate)
		procSetWindowPos.Call(hwnd, hwndNotTopmost, 0, 0, 0, 0, swpNoMove|swpNoSize|swpNoActivate)
	}
}

// maximizeBehind maximizes without taking the front: Windows only maximizes by activating, so the window that was in
// front gets it back.
func maximizeBehind(hwnd uintptr) {
	front, _, _ := procGetForegroundWindow.Call()
	showWindow(hwnd, swMaximize)
	if front != 0 && front != hwnd {
		procSetForegroundWindow.Call(front)
	}
}

// pointer turns the address that a window message carries into a pointer. Windows owns that memory, so going through
// the variable only keeps go vet from taking it for a Go pointer kept as a number.
func pointer(address uintptr) unsafe.Pointer {
	return *(*unsafe.Pointer)(unsafe.Pointer(&address))
}

// setMinimumSize answers WM_GETMINMAXINFO with the smallest page of the window.
func setMinimumSize(hwnd, lParam uintptr, width, height int) {
	dpi := dpiOf(hwnd)
	frame := frameOf(hwnd, dpi)
	info := (*minMaxInfo)(pointer(lParam))
	smallest := point{int32(toPixels(width, dpi) + frame.width()), int32(toPixels(height, dpi) + frame.height())}
	info.minTrackSize = smallest
}

func setDefaultItem(menu uintptr, position int) {
	procSetMenuDefaultItem.Call(menu, uintptr(position), 1) // 1: by position
}

func systemMetric(index uintptr) int {
	value, _, _ := procGetSystemMetrics.Call(index)
	return int(value)
}

// setWindowIcons gives the window the icon of the program drawn in the two sizes of that scale: the small one of the
// title bar and the big one of the taskbar. Wails only gives it the big one, which Windows would shrink for the title
// bar (SPEC-014, AC-23). The icons that the new ones replace are released.
func (u *UI) setWindowIcons(hwnd uintptr, dpi int) {
	icons := u.icons[hwnd]
	for i, sized := range []struct{ kind, metric uintptr }{{iconSmall, smCXSmallIcon}, {iconBig, smCXIcon}} {
		size, _, _ := procGetSystemMetricsForDpi.Call(sized.metric, uintptr(dpi))
		handle := newIcon(u.config.Icon(int(size), false), int(size))
		if handle == 0 {
			continue
		}
		procSendMessage.Call(hwnd, wmSetIcon, sized.kind, handle)
		destroyIcon(icons[i])
		icons[i] = handle
	}
	u.icons[hwnd] = icons
}

// releaseWindowIcons releases the icons of a window that is being destroyed.
func (u *UI) releaseWindowIcons(hwnd uintptr) {
	for _, handle := range u.icons[hwnd] {
		destroyIcon(handle)
	}
	delete(u.icons, hwnd)
}

// newIcon makes an icon of Windows from a PNG of that size, or returns 0.
func newIcon(png []byte, size int) uintptr {
	if len(png) == 0 {
		return 0
	}
	handle, _, _ := procCreateIconFromResourceEx.Call(uintptr(unsafe.Pointer(&png[0])), uintptr(len(png)), 1,
		iconResourceVersion, uintptr(size), uintptr(size), 0)
	return handle
}

func destroyIcon(handle uintptr) {
	if handle != 0 {
		procDestroyIcon.Call(handle)
	}
}

// firstInstance is the window that a first run of the program left for the next ones, or 0.
func firstInstance() uintptr {
	class, err := syscall.UTF16PtrFromString(singleInstanceNamePrefix + instanceID + "-sic")
	if err != nil {
		return 0
	}
	name, err := syscall.UTF16PtrFromString(singleInstanceNamePrefix + instanceID + "-siw")
	if err != nil {
		return 0
	}
	hwnd, _, _ := procFindWindow.Call(uintptr(unsafe.Pointer(class)), uintptr(unsafe.Pointer(name)))
	return hwnd
}

// passForeground lets a first run of the program bring its window to the front: only the process that the user has just
// started may do that, and Wails ends this one right after asking the first for its window.
func passForeground() {
	if hwnd := firstInstance(); hwnd != 0 {
		var process uint32
		procGetWindowThreadProcessID.Call(hwnd, uintptr(unsafe.Pointer(&process)))
		procAllowSetForegroundWindow.Call(uintptr(process))
	}
}
