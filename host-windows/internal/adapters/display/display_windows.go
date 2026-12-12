//go:build windows

// Package display provides the Windows monitor enumeration adapter behind
// video.DisplaySource (docs/specs/SPEC-003-screen-streaming.md, "Captura"). Only
// cmd/lazyremote-host may import this package; automated tests must never import it.
package display

import (
	"errors"
	"fmt"
	"slices"
	"sync"
	"syscall"
	"unsafe"

	"lazy-remote/host-windows/internal/video"
)

var (
	user32 = syscall.NewLazyDLL("user32.dll")
	shcore = syscall.NewLazyDLL("shcore.dll")

	procEnumDisplayMonitors = user32.NewProc("EnumDisplayMonitors")
	procGetMonitorInfo      = user32.NewProc("GetMonitorInfoW")
	procGetSystemMetrics    = user32.NewProc("GetSystemMetrics")
	procGetDpiForMonitor    = shcore.NewProc("GetDpiForMonitor")
)

const (
	smXVirtualScreen  = 76
	smYVirtualScreen  = 77
	smCXVirtualScreen = 78
	smCYVirtualScreen = 79

	monitorInfoPrimary = 0x00000001
	mdtEffectiveDPI    = 0
	baseDPI            = 96
)

type winRect struct {
	left, top, right, bottom int32
}

// monitorInfo mirrors MONITORINFO.
type monitorInfo struct {
	cbSize    uint32
	rcMonitor winRect
	rcWork    winRect
	dwFlags   uint32
}

// enumCallback is created once: syscall.NewCallback slots are never freed. The
// results go through a package-level collector guarded by enumMu.
var (
	enumMu       sync.Mutex
	enumFound    []video.Monitor
	enumCallback = syscall.NewCallback(func(hMonitor, _, _, _ uintptr) uintptr {
		info := monitorInfo{cbSize: uint32(unsafe.Sizeof(monitorInfo{}))}
		if ok, _, _ := procGetMonitorInfo.Call(hMonitor, uintptr(unsafe.Pointer(&info))); ok == 0 {
			return 1 // skip this monitor, keep enumerating
		}
		r := info.rcMonitor
		enumFound = append(enumFound, video.Monitor{
			Bounds:       video.Rect{X: int(r.left), Y: int(r.top), W: int(r.right - r.left), H: int(r.bottom - r.top)},
			ScalePercent: scalePercent(hMonitor),
			Primary:      info.dwFlags&monitorInfoPrimary != 0,
		})
		return 1
	})
)

// scalePercent returns the effective Windows scale of a monitor (100, 125, 150, ...),
// or 100 when the per-monitor DPI cannot be read.
func scalePercent(hMonitor uintptr) int {
	if procGetDpiForMonitor.Find() != nil {
		return 100
	}
	var dpiX, dpiY uint32
	if hr, _, _ := procGetDpiForMonitor.Call(hMonitor, mdtEffectiveDPI,
		uintptr(unsafe.Pointer(&dpiX)), uintptr(unsafe.Pointer(&dpiY))); hr != 0 || dpiX == 0 {
		return 100
	}
	return int((uint64(dpiX)*100 + baseDPI/2) / baseDPI)
}

// Source implements video.DisplaySource with EnumDisplayMonitors.
type Source struct{}

// New returns a Windows display source.
func New() *Source { return &Source{} }

// Layout enumerates the monitors and the virtual desktop in physical pixels (the process
// must be DPI-aware per monitor v2). Monitors are ordered primary first, then left to
// right and top to bottom, so indices stay stable while the layout does not change.
func (*Source) Layout() (video.Layout, error) {
	enumMu.Lock()
	enumFound = nil
	ok, _, err := procEnumDisplayMonitors.Call(0, 0, enumCallback, 0)
	monitors := enumFound
	enumFound = nil
	enumMu.Unlock()
	if ok == 0 {
		if err == nil || errors.Is(err, syscall.Errno(0)) {
			err = errors.New("EnumDisplayMonitors failed")
		}
		return video.Layout{}, fmt.Errorf("display: %w", err)
	}
	if len(monitors) == 0 {
		return video.Layout{}, errors.New("display: no monitors")
	}

	slices.SortStableFunc(monitors, func(a, b video.Monitor) int {
		switch {
		case a.Primary != b.Primary:
			if a.Primary {
				return -1
			}
			return 1
		case a.Bounds.X != b.Bounds.X:
			return a.Bounds.X - b.Bounds.X
		default:
			return a.Bounds.Y - b.Bounds.Y
		}
	})
	for i := range monitors {
		monitors[i].Index = i + 1
	}

	virtual := video.Rect{
		X: metric(smXVirtualScreen), Y: metric(smYVirtualScreen),
		W: metric(smCXVirtualScreen), H: metric(smCYVirtualScreen),
	}
	if virtual.Empty() {
		virtual = boundingBox(monitors)
	}
	return video.Layout{Virtual: virtual, Monitors: monitors}, nil
}

func metric(index uintptr) int {
	v, _, _ := procGetSystemMetrics.Call(index)
	return int(int32(v))
}

// boundingBox is the union of the monitor rectangles, the virtual desktop by definition.
func boundingBox(monitors []video.Monitor) video.Rect {
	first := monitors[0].Bounds
	left, top, right, bottom := first.X, first.Y, first.X+first.W, first.Y+first.H
	for _, m := range monitors[1:] {
		left = min(left, m.Bounds.X)
		top = min(top, m.Bounds.Y)
		right = max(right, m.Bounds.X+m.Bounds.W)
		bottom = max(bottom, m.Bounds.Y+m.Bounds.H)
	}
	return video.Rect{X: left, Y: top, W: right - left, H: bottom - top}
}
