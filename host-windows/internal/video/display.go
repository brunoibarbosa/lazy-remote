package video

import (
	"errors"
	"fmt"
	"math"

	"lazy-remote/host-windows/internal/protocol"
)

// Display geometry of docs/specs/SPEC-003-screen-streaming.md ("Captura" and "Lista e
// seleção de monitores") and docs/architecture/adr/ADR-0008-multi-monitor-capture.md.
// Everything here is in physical pixels of the virtual desktop; the origin may be negative
// when a monitor lies to the left of or above the primary one.

// ErrUnknownSource is returned when a source index does not exist in the current layout.
var ErrUnknownSource = errors.New("video: unknown capture source")

// Rect is a rectangle of the virtual desktop in physical pixels.
type Rect struct {
	X, Y, W, H int
}

// Empty reports whether the rectangle has no area.
func (r Rect) Empty() bool { return r.W <= 0 || r.H <= 0 }

// Contains reports whether the virtual-desktop pixel (x, y) lies inside the rectangle.
func (r Rect) Contains(x, y int) bool {
	return x >= r.X && y >= r.Y && x < r.X+r.W && y < r.Y+r.H
}

// Monitor describes one display of the virtual desktop.
type Monitor struct {
	// Index is the 1-based protocol index, valid only for the layout that produced it.
	Index int
	// Bounds is MONITORINFO.rcMonitor in physical pixels.
	Bounds Rect
	// ScalePercent is the effective Windows scale (100, 125, 150, ...).
	ScalePercent int
	// Primary marks the primary monitor.
	Primary bool
}

// Layout is the geometry of all displays at one instant.
type Layout struct {
	// Virtual is the bounding rectangle of the virtual desktop.
	Virtual Rect
	// Monitors lists the displays; Monitors[i].Index == i+1.
	Monitors []Monitor
}

// DisplaySource enumerates the displays. It is a port: the Windows adapter calls
// EnumDisplayMonitors, tests provide simulated layouts.
type DisplaySource interface {
	Layout() (Layout, error)
}

// Validate checks the layout against the domain limits of SPEC-001: between 1 and 255
// monitors indexed 1..n, and a virtual desktop that fits the u16 fields of MonitorList.
func (l Layout) Validate() error {
	count := len(l.Monitors)
	if count == 0 || count > math.MaxUint8 {
		return fmt.Errorf("video: layout has %d monitors, want 1..255", count)
	}
	if l.Virtual.Empty() || l.Virtual.W > math.MaxUint16 || l.Virtual.H > math.MaxUint16 {
		return fmt.Errorf("video: invalid virtual desktop %+v", l.Virtual)
	}
	for i, m := range l.Monitors {
		if m.Index != i+1 {
			return fmt.Errorf("video: monitor %d has index %d", i+1, m.Index)
		}
		if m.Bounds.Empty() || m.Bounds.W > math.MaxUint16 || m.Bounds.H > math.MaxUint16 {
			return fmt.Errorf("video: invalid bounds for monitor %d: %+v", m.Index, m.Bounds)
		}
	}
	return nil
}

// Equal reports whether two layouts describe the same geometry.
func (l Layout) Equal(o Layout) bool {
	if l.Virtual != o.Virtual || len(l.Monitors) != len(o.Monitors) {
		return false
	}
	for i := range l.Monitors {
		if l.Monitors[i] != o.Monitors[i] {
			return false
		}
	}
	return true
}

// Region returns the rectangle captured for a source: the virtual desktop for the
// composite (protocol.SourceComposite) or the bounds of monitor n.
func (l Layout) Region(source uint8) (Rect, error) {
	if source == protocol.SourceComposite {
		return l.Virtual, nil
	}
	if int(source) > len(l.Monitors) {
		return Rect{}, fmt.Errorf("%w: %d of %d", ErrUnknownSource, source, len(l.Monitors))
	}
	return l.Monitors[source-1].Bounds, nil
}

// MonitorList builds the protocol message that announces the layout and the active source.
func (l Layout) MonitorList(source uint8) protocol.MonitorList {
	list := protocol.MonitorList{
		VirtualX: int32(l.Virtual.X),
		VirtualY: int32(l.Virtual.Y),
		VirtualW: uint16(l.Virtual.W),
		VirtualH: uint16(l.Virtual.H),
		Source:   source,
		Monitors: make([]protocol.MonitorInfo, len(l.Monitors)),
	}
	for i, m := range l.Monitors {
		list.Monitors[i] = protocol.MonitorInfo{
			Index:   uint8(m.Index),
			X:       int32(m.Bounds.X),
			Y:       int32(m.Bounds.Y),
			W:       uint16(m.Bounds.W),
			H:       uint16(m.Bounds.H),
			Scale:   uint16(m.ScalePercent),
			Primary: m.Primary,
		}
	}
	return list
}

// CursorInFrame converts a cursor position of the virtual desktop into pixels of the frame
// that shows region, and reports whether the cursor lies inside the region
// (SPEC-003, "Cursor"): floor((cx - region.X) * frameW / region.W), clamped to the frame.
func CursorInFrame(region Rect, frameW, frameH int, cx, cy int32) (x, y int32, inside bool) {
	if region.Empty() || frameW <= 0 || frameH <= 0 || !region.Contains(int(cx), int(cy)) {
		return 0, 0, false
	}
	fx := (int64(cx) - int64(region.X)) * int64(frameW) / int64(region.W)
	fy := (int64(cy) - int64(region.Y)) * int64(frameH) / int64(region.H)
	return int32(min(fx, int64(frameW-1))), int32(min(fy, int64(frameH-1))), true
}
