//go:build windows

// Package gdi provides the Windows GDI BitBlt screen capture adapter behind video.Capturer.
package gdi

import (
	"errors"
	"fmt"
	"sync"
	"syscall"
	"time"
	"unsafe"

	"lazy-remote/host-windows/internal/video"
)

var (
	user32 = syscall.NewLazyDLL("user32.dll")
	gdi32  = syscall.NewLazyDLL("gdi32.dll")

	procGetDC              = user32.NewProc("GetDC")
	procReleaseDC          = user32.NewProc("ReleaseDC")
	procGetCursorInfo      = user32.NewProc("GetCursorInfo")
	procCreateCompatibleDC = gdi32.NewProc("CreateCompatibleDC")
	procCreateCompatibleBM = gdi32.NewProc("CreateCompatibleBitmap")
	procSelectObject       = gdi32.NewProc("SelectObject")
	procBitBlt             = gdi32.NewProc("BitBlt")
	procGetDIBits          = gdi32.NewProc("GetDIBits")
	procDeleteObject       = gdi32.NewProc("DeleteObject")
	procDeleteDC           = gdi32.NewProc("DeleteDC")
)

const (
	srcCopy      = 0x00CC0020
	dibRGBColors = 0

	cursorShowing = 0x0001
)

type point struct {
	x, y int32
}

type cursorInfo struct {
	cbSize      uint32
	flags       uint32
	hCursor     syscall.Handle
	ptScreenPos point
}

type bitmapInfoHeader struct {
	biSize          uint32
	biWidth         int32
	biHeight        int32
	biPlanes        uint16
	biBitCount      uint16
	biCompression   uint32
	biSizeImage     uint32
	biXPelsPerMeter int32
	biYPelsPerMeter int32
	biClrUsed       uint32
	biClrImportant  uint32
}

type bitmapInfo struct {
	header bitmapInfoHeader
	colors [1]uint32
}

// Capturer implements video.Capturer using Windows GDI APIs.
type Capturer struct {
	mu             sync.Mutex
	width          int
	height         int
	hdcScreen      syscall.Handle
	hdcMem         syscall.Handle
	hBitmap        syscall.Handle
	oldBitmap      syscall.Handle
	bitmapSelected bool
	origin         time.Time
	closed         bool
}

// New returns a new GDI Capturer instance.
func New() *Capturer {
	return &Capturer{origin: time.Now()}
}

// Capture captures one top-down BGRA frame of region, a rectangle of the virtual desktop
// whose origin may be negative (docs/specs/SPEC-003, "Captura"). Areas of the region that
// no monitor covers are expected to come back black; that is confirmed only by validation
// on the real desktop.
func (c *Capturer) Capture(region video.Rect) (video.RawFrame, error) {
	c.mu.Lock()
	defer c.mu.Unlock()
	if c.closed {
		return video.RawFrame{}, errors.New("gdi: capturer closed")
	}
	w, h := region.W, region.H
	if region.Empty() {
		return video.RawFrame{}, errors.New("gdi: empty capture region")
	}
	if err := c.ensureLocked(w, h); err != nil {
		return video.RawFrame{}, err
	}

	ok, _, err := procBitBlt.Call(
		uintptr(c.hdcMem), 0, 0, uintptr(w), uintptr(h),
		uintptr(c.hdcScreen), uintptr(int32(region.X)), uintptr(int32(region.Y)), srcCopy,
	)
	if ok == 0 {
		if err == syscall.Errno(0) {
			err = errors.New("BitBlt failed")
		}
		return video.RawFrame{}, fmt.Errorf("gdi: %w", err)
	}

	// GetDIBits requires the bitmap not to be selected into a device context, so
	// the drawing selection is released around the read and restored for the next
	// BitBlt. With the bitmap selected, GetDIBits fails with
	// ERROR_INVALID_PARAMETER and every capture would be lost.
	c.deselectBitmapLocked()

	stride := w * 4
	pixels := make([]byte, stride*h)
	bi := bitmapInfo{header: bitmapInfoHeader{
		biSize:        uint32(unsafe.Sizeof(bitmapInfoHeader{})),
		biWidth:       int32(w),
		biHeight:      int32(-h), // top-down
		biPlanes:      1,
		biBitCount:    32,
		biCompression: 0, // BI_RGB
	}}
	lines, _, err := procGetDIBits.Call(
		uintptr(c.hdcMem), uintptr(c.hBitmap), 0, uintptr(h),
		uintptr(unsafe.Pointer(&pixels[0])), uintptr(unsafe.Pointer(&bi)), dibRGBColors,
	)
	selectErr := c.selectBitmapLocked()
	if lines == 0 {
		if err == syscall.Errno(0) {
			err = errors.New("GetDIBits failed")
		}
		return video.RawFrame{}, fmt.Errorf("gdi: %w", err)
	}
	if selectErr != nil {
		return video.RawFrame{}, selectErr
	}

	return video.RawFrame{
		Width:     w,
		Height:    h,
		Stride:    stride,
		CaptureUS: uint64(time.Since(c.origin) / time.Microsecond),
		Pixels:    pixels,
		Changed:   true,
	}, nil
}

// Cursor returns the current cursor position in pixels of the virtual desktop, and its
// visibility.
func (*Capturer) Cursor() (video.CursorState, error) {
	ci := cursorInfo{cbSize: uint32(unsafe.Sizeof(cursorInfo{}))}
	ok, _, err := procGetCursorInfo.Call(uintptr(unsafe.Pointer(&ci)))
	if ok == 0 {
		return video.CursorState{}, fmt.Errorf("gdi: GetCursorInfo: %w", err)
	}
	return video.CursorState{
		X:       ci.ptScreenPos.x,
		Y:       ci.ptScreenPos.y,
		Visible: ci.flags&cursorShowing != 0,
	}, nil
}

// Close releases capture resources.
func (c *Capturer) Close() error {
	c.mu.Lock()
	defer c.mu.Unlock()
	if c.closed {
		return nil
	}
	c.closed = true
	c.releaseLocked()
	return nil
}

func (c *Capturer) ensureLocked(w, h int) error {
	if c.hdcScreen == 0 {
		hdc, _, err := procGetDC.Call(0)
		if hdc == 0 {
			return fmt.Errorf("gdi: GetDC: %w", err)
		}
		c.hdcScreen = syscall.Handle(hdc)
	}
	if c.width == w && c.height == h && c.hBitmap != 0 {
		return c.selectBitmapLocked()
	}
	c.releaseBitmapLocked()

	hdcMem, _, err := procCreateCompatibleDC.Call(uintptr(c.hdcScreen))
	if hdcMem == 0 {
		return fmt.Errorf("gdi: CreateCompatibleDC: %w", err)
	}
	c.hdcMem = syscall.Handle(hdcMem)

	hBitmap, _, err := procCreateCompatibleBM.Call(uintptr(c.hdcScreen), uintptr(w), uintptr(h))
	if hBitmap == 0 {
		return fmt.Errorf("gdi: CreateCompatibleBitmap: %w", err)
	}
	c.hBitmap = syscall.Handle(hBitmap)

	if err := c.selectBitmapLocked(); err != nil {
		return err
	}
	c.width, c.height = w, h
	return nil
}

// deselectBitmapLocked releases the bitmap from the memory DC, as GetDIBits
// requires, and keeps the previous object for a later reselect.
func (c *Capturer) deselectBitmapLocked() {
	if c.hdcMem == 0 || !c.bitmapSelected {
		return
	}
	procSelectObject.Call(uintptr(c.hdcMem), uintptr(c.oldBitmap))
	c.bitmapSelected = false
}

// selectBitmapLocked selects the capture bitmap into the memory DC for BitBlt.
func (c *Capturer) selectBitmapLocked() error {
	if c.hdcMem == 0 || c.hBitmap == 0 {
		return errors.New("gdi: bitmap not created")
	}
	if c.bitmapSelected {
		return nil
	}
	old, _, err := procSelectObject.Call(uintptr(c.hdcMem), uintptr(c.hBitmap))
	if old == 0 {
		if err == syscall.Errno(0) {
			err = errors.New("SelectObject failed")
		}
		return fmt.Errorf("gdi: %w", err)
	}
	c.oldBitmap = syscall.Handle(old)
	c.bitmapSelected = true
	return nil
}

func (c *Capturer) releaseBitmapLocked() {
	c.deselectBitmapLocked()
	if c.hBitmap != 0 {
		procDeleteObject.Call(uintptr(c.hBitmap))
	}
	if c.hdcMem != 0 {
		procDeleteDC.Call(uintptr(c.hdcMem))
	}
	c.hBitmap = 0
	c.hdcMem = 0
	c.oldBitmap = 0
	c.bitmapSelected = false
	c.width, c.height = 0, 0
}

func (c *Capturer) releaseLocked() {
	c.releaseBitmapLocked()
	if c.hdcScreen != 0 {
		procReleaseDC.Call(0, uintptr(c.hdcScreen))
		c.hdcScreen = 0
	}
}
