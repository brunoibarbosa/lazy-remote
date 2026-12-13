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
	procCreateDIBSection   = gdi32.NewProc("CreateDIBSection")
	procSelectObject       = gdi32.NewProc("SelectObject")
	procBitBlt             = gdi32.NewProc("BitBlt")
	procGdiFlush           = gdi32.NewProc("GdiFlush")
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
	mu        sync.Mutex
	width     int
	height    int
	hdcScreen syscall.Handle
	hdcMem    syscall.Handle
	hBitmap   syscall.Handle
	oldBitmap syscall.Handle
	bits      unsafe.Pointer
	origin    time.Time
	closed    bool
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
	if region.Empty() {
		return video.RawFrame{}, errors.New("gdi: empty capture region")
	}
	if c.hdcScreen == 0 {
		hdc, _, err := procGetDC.Call(0)
		if hdc == 0 {
			return video.RawFrame{}, fmt.Errorf("gdi: GetDC: %w", err)
		}
		c.hdcScreen = syscall.Handle(hdc)
	}
	return c.captureLocked(c.hdcScreen, region)
}

// captureLocked copies region of src into a top-down BGRA frame. The caller holds the
// mutex. The source is a parameter so the BitBlt and the pixel layout stay in one small
// function; the adapter is exercised only by manual validation (ADR-0005 regra 6).
//
// The destination is a DIB section, not a CreateCompatibleBitmap DDB read back with
// GetDIBits: on the reference Windows machine GetDIBits returns 0 lines for the DDB
// (even with the bitmap deselected), so every capture was lost and the client stayed
// on the loading screen forever. BitBlt writes straight into the section's pixels,
// which also saves a full copy per frame.
func (c *Capturer) captureLocked(src syscall.Handle, region video.Rect) (video.RawFrame, error) {
	if region.Empty() {
		return video.RawFrame{}, errors.New("gdi: empty capture region")
	}
	if err := c.ensureLocked(src, region.W, region.H); err != nil {
		return video.RawFrame{}, err
	}

	ok, _, err := procBitBlt.Call(
		uintptr(c.hdcMem), 0, 0, uintptr(region.W), uintptr(region.H),
		uintptr(src), uintptr(int32(region.X)), uintptr(int32(region.Y)), srcCopy,
	)
	if ok == 0 {
		if err == syscall.Errno(0) {
			err = errors.New("BitBlt failed")
		}
		return video.RawFrame{}, fmt.Errorf("gdi: %w", err)
	}
	// BitBlt into a memory DC is synchronous, but GdiFlush guarantees the pixels are
	// visible before they are copied out of the section.
	procGdiFlush.Call()

	stride := region.W * 4
	pixels := make([]byte, stride*region.H)
	copy(pixels, unsafe.Slice((*byte)(c.bits), len(pixels)))
	return video.RawFrame{
		Width:     region.W,
		Height:    region.H,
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

func (c *Capturer) ensureLocked(src syscall.Handle, w, h int) error {
	if c.width == w && c.height == h && c.hBitmap != 0 {
		return nil
	}
	c.releaseBitmapLocked()

	hdcMem, _, err := procCreateCompatibleDC.Call(uintptr(src))
	if hdcMem == 0 {
		return fmt.Errorf("gdi: CreateCompatibleDC: %w", err)
	}
	c.hdcMem = syscall.Handle(hdcMem)

	bi := bitmapInfo{header: bitmapInfoHeader{
		biSize:        uint32(unsafe.Sizeof(bitmapInfoHeader{})),
		biWidth:       int32(w),
		biHeight:      int32(-h), // top-down BGRA
		biPlanes:      1,
		biBitCount:    32,
		biCompression: 0, // BI_RGB
	}}
	var bits unsafe.Pointer
	hBitmap, _, err := procCreateDIBSection.Call(
		uintptr(src), uintptr(unsafe.Pointer(&bi)), dibRGBColors,
		uintptr(unsafe.Pointer(&bits)), 0, 0,
	)
	if hBitmap == 0 || bits == nil {
		c.releaseBitmapLocked()
		if err == syscall.Errno(0) {
			err = errors.New("CreateDIBSection failed")
		}
		return fmt.Errorf("gdi: %w", err)
	}
	c.hBitmap = syscall.Handle(hBitmap)
	c.bits = bits

	old, _, err := procSelectObject.Call(uintptr(c.hdcMem), uintptr(c.hBitmap))
	if old == 0 {
		c.releaseBitmapLocked()
		if err == syscall.Errno(0) {
			err = errors.New("SelectObject failed")
		}
		return fmt.Errorf("gdi: %w", err)
	}
	c.oldBitmap = syscall.Handle(old)
	c.width, c.height = w, h
	return nil
}

func (c *Capturer) releaseBitmapLocked() {
	if c.hdcMem != 0 && c.hBitmap != 0 && c.oldBitmap != 0 {
		procSelectObject.Call(uintptr(c.hdcMem), uintptr(c.oldBitmap))
	}
	if c.hBitmap != 0 {
		procDeleteObject.Call(uintptr(c.hBitmap))
	}
	if c.hdcMem != 0 {
		procDeleteDC.Call(uintptr(c.hdcMem))
	}
	c.hBitmap = 0
	c.hdcMem = 0
	c.oldBitmap = 0
	c.bits = nil
	c.width, c.height = 0, 0
}

func (c *Capturer) releaseLocked() {
	c.releaseBitmapLocked()
	if c.hdcScreen != 0 {
		procReleaseDC.Call(0, uintptr(c.hdcScreen))
		c.hdcScreen = 0
	}
}
