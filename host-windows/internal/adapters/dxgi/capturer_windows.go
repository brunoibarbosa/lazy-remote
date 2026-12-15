//go:build windows

package dxgi

import (
	"errors"
	"fmt"
	"runtime"
	"sync"
	"syscall"
	"time"
	"unsafe"

	"lazy-remote/host-windows/internal/video"
)

var (
	user32            = syscall.NewLazyDLL("user32.dll")
	procGetCursorInfo = user32.NewProc("GetCursorInfo")
)

const (
	hresultNotFound = 0x887A0002 // DXGI_ERROR_NOT_FOUND
	dxgiFormatBGRA  = 87         // DXGI_FORMAT_B8G8R8A8_UNORM

	// D3D11_USAGE_STAGING and D3D11_CPU_ACCESS_READ.
	d3d11UsageStaging  = 3
	d3d11CPUAccessRead = 0x20000
	d3d11MapRead       = 1
	subresourceWhole   = 0
)

// dxgiOutputDesc mirrors DXGI_OUTPUT_DESC.
type dxgiOutputDesc struct {
	deviceName        [32]uint16
	rect              rect
	attachedToDesktop int32
	rotation          uint32
	monitor           uintptr
}

// subresourceData mirrors D3D11_SUBRESOURCE_DATA.
type subresourceData struct {
	sysMem      unsafe.Pointer
	sysMemPitch uint32
	sysMemSlice uint32
}

// box mirrors D3D11_BOX.
type box struct {
	left, top, front, right, bottom, back uint32
}

// output is one duplicated DXGI output and its desktop rectangle.
type output struct {
	dupl   unsafe.Pointer
	bounds video.Rect
}

// Capturer implements video.Capturer with DXGI Desktop Duplication: one
// duplication per output, composed into the requested region of the virtual
// desktop (ADR-0002, ADR-0008). Calls to the Windows COM interfaces go through
// comCall, in this adapter only, without CGO (ADR-0005 rule 4).
type Capturer struct {
	mu         sync.Mutex
	device     unsafe.Pointer
	dxgiDevice unsafe.Pointer
	context    unsafe.Pointer
	outputs    []*output
	// dest holds the composed desktop image of region; staging is its
	// CPU-readable copy. Both are recreated when region changes.
	dest    unsafe.Pointer
	staging unsafe.Pointer
	region  video.Rect
	origin  time.Time
	closed  bool
}

// New creates the D3D11 device and duplicates every output of its adapter.
func New() (*Capturer, error) {
	device, dxgiDevice, context, err := createDevice()
	if err != nil {
		return nil, err
	}
	c := &Capturer{device: device, dxgiDevice: dxgiDevice, context: context, origin: time.Now()}
	if err := c.refreshOutputsLocked(); err != nil {
		_ = c.Close()
		return nil, err
	}
	return c, nil
}

// Capture composes the current desktop content of region, a rectangle of the
// virtual desktop whose origin may be negative, and returns it as top-down BGRA
// pixels. Areas no monitor covers stay black (ADR-0008).
func (c *Capturer) Capture(region video.Rect) (video.RawFrame, error) {
	c.mu.Lock()
	defer c.mu.Unlock()
	if c.closed {
		return video.RawFrame{}, errors.New("dxgi: capturer closed")
	}
	if region.Empty() {
		return video.RawFrame{}, errors.New("dxgi: empty capture region")
	}
	if err := c.ensureLocked(region); err != nil {
		return video.RawFrame{}, err
	}

	changed := false
	lost := false
	for _, o := range c.outputs {
		var info frameInfo
		var resource unsafe.Pointer
		hr := comCall(o.dupl, 8, // AcquireNextFrame (8), no wait
			0,
			uintptr(unsafe.Pointer(&info)),
			uintptr(unsafe.Pointer(&resource)),
		)
		switch uint32(hr) {
		case 0:
			if inter := intersect(o.bounds, region); !inter.Empty() {
				c.copyLocked(resource, o.bounds, region, inter)
			}
			comRelease(resource)
			comCall(o.dupl, 14) // ReleaseFrame (14)
			changed = true
		case hresultAccessLost:
			// A mode change, secure desktop or desktop switch: recreate every
			// duplication and keep the last composed image until new frames arrive.
			lost = true
		}
		if lost {
			break
		}
	}
	if lost {
		if err := c.refreshOutputsLocked(); err != nil {
			return video.RawFrame{}, err
		}
	}
	return c.readLocked(region, changed)
}

// OutputBounds returns the desktop rectangle of each duplicated output.
func (c *Capturer) OutputBounds() []video.Rect {
	c.mu.Lock()
	defer c.mu.Unlock()
	bounds := make([]video.Rect, len(c.outputs))
	for i, o := range c.outputs {
		bounds[i] = o.bounds
	}
	return bounds
}

// Cursor returns the cursor position in pixels of the virtual desktop and its
// visibility.
func (*Capturer) Cursor() (video.CursorState, error) {
	ci := cursorInfo{cbSize: uint32(unsafe.Sizeof(cursorInfo{}))}
	ok, _, err := procGetCursorInfo.Call(uintptr(unsafe.Pointer(&ci)))
	if ok == 0 {
		return video.CursorState{}, fmt.Errorf("dxgi: GetCursorInfo: %w", err)
	}
	return video.CursorState{
		X:       ci.ptScreenPos.x,
		Y:       ci.ptScreenPos.y,
		Visible: ci.flags&cursorShowing != 0,
	}, nil
}

// Close releases the duplications, textures and the D3D11 device.
func (c *Capturer) Close() error {
	c.mu.Lock()
	defer c.mu.Unlock()
	if c.closed {
		return nil
	}
	c.closed = true
	for _, o := range c.outputs {
		comRelease(o.dupl)
	}
	c.outputs = nil
	c.releaseFramesLocked()
	comRelease(c.context)
	comRelease(c.dxgiDevice)
	comRelease(c.device)
	c.context, c.dxgiDevice, c.device = nil, nil, nil
	return nil
}

// refreshOutputsLocked recreates one duplication per output of the adapter.
func (c *Capturer) refreshOutputsLocked() error {
	for _, o := range c.outputs {
		comRelease(o.dupl)
	}
	c.outputs = nil

	var adapter unsafe.Pointer
	if hr := comCall(c.dxgiDevice, 7, uintptr(unsafe.Pointer(&adapter))); failed(hr) || adapter == nil {
		return fmt.Errorf("dxgi: GetAdapter: 0x%08x", uint32(hr))
	}
	defer comRelease(adapter)

	var last error
	for i := 0; ; i++ {
		var out unsafe.Pointer
		hr := comCall(adapter, 7, uintptr(i), uintptr(unsafe.Pointer(&out)))
		if uint32(hr) == hresultNotFound {
			break
		}
		if failed(hr) || out == nil {
			last = fmt.Errorf("dxgi: EnumOutputs(%d): 0x%08x", i, uint32(hr))
			break
		}
		var desc dxgiOutputDesc
		if hr := comCall(out, 7, uintptr(unsafe.Pointer(&desc))); failed(hr) { // IDXGIOutput::GetDesc (7)
			comRelease(out)
			last = fmt.Errorf("dxgi: output %d desc: 0x%08x", i, uint32(hr))
			continue
		}
		var out1 unsafe.Pointer
		if hr := queryInterface(out, &iidIDXGIOutput1, &out1); failed(hr) {
			comRelease(out)
			last = fmt.Errorf("dxgi: output %d IDXGIOutput1: 0x%08x", i, uint32(hr))
			continue
		}
		dupl, hr := duplicateOutput(out1, c.device)
		comRelease(out1)
		comRelease(out)
		if failed(hr) {
			last = fmt.Errorf("dxgi: output %d DuplicateOutput: 0x%08x", i, uint32(hr))
			continue
		}
		c.outputs = append(c.outputs, &output{
			dupl: dupl,
			// Desktop coordinates in physical pixels; rotation is not handled yet
			// (landscape monitors only in the MVP).
			bounds: video.Rect{X: int(desc.rect.left), Y: int(desc.rect.top), W: int(desc.rect.right - desc.rect.left), H: int(desc.rect.bottom - desc.rect.top)},
		})
	}
	if len(c.outputs) == 0 {
		if last != nil {
			return last
		}
		return errors.New("dxgi: no output available")
	}
	return nil
}

// ensureLocked (re)creates the destination and staging textures for region.
func (c *Capturer) ensureLocked(region video.Rect) error {
	if c.dest != nil && c.region == region {
		return nil
	}
	c.releaseFramesLocked()
	desc := texture2DDesc{
		width: uint32(region.W), height: uint32(region.H),
		mipLevels: 1, arraySize: 1, format: dxgiFormatBGRA, sampleCount: 1,
	}
	// Start black so areas no monitor covers stay black between frames.
	zeros := make([]byte, region.W*4*region.H)
	init := subresourceData{
		sysMem:      unsafe.Pointer(&zeros[0]),
		sysMemPitch: uint32(region.W * 4),
		sysMemSlice: uint32(len(zeros)),
	}
	if hr := comCall(c.device, 5, // ID3D11Device::CreateTexture2D (5)
		uintptr(unsafe.Pointer(&desc)), uintptr(unsafe.Pointer(&init)), uintptr(unsafe.Pointer(&c.dest)),
	); failed(hr) {
		return fmt.Errorf("dxgi: CreateTexture2D: 0x%08x", uint32(hr))
	}
	runtime.KeepAlive(zeros)
	staging := desc
	staging.usage = d3d11UsageStaging
	staging.cpuAccess = d3d11CPUAccessRead
	if hr := comCall(c.device, 5, // ID3D11Device::CreateTexture2D (5)
		uintptr(unsafe.Pointer(&staging)), 0, uintptr(unsafe.Pointer(&c.staging)),
	); failed(hr) {
		c.releaseFramesLocked()
		return fmt.Errorf("dxgi: CreateTexture2D(staging): 0x%08x", uint32(hr))
	}
	c.region = region
	// The new textures start black and a duplication only delivers what changed
	// since the last acquire: recreate them so every output sends a full frame
	// again, even a monitor that has been static since the last region.
	return c.refreshOutputsLocked()
}

// copyLocked copies the intersection inter of one output texture into dest.
func (c *Capturer) copyLocked(resource unsafe.Pointer, bounds, region, inter video.Rect) {
	if resource == nil {
		// AcquireNextFrame succeeds with a null surface when only the pointer
		// changed (documented): nothing to copy into the desktop image.
		return
	}
	var texture unsafe.Pointer
	if hr := queryInterface(resource, &iidID3D11Texture2D, &texture); failed(hr) {
		return
	}
	defer comRelease(texture)
	src := box{
		left: uint32(inter.X - bounds.X), top: uint32(inter.Y - bounds.Y), front: 0,
		right: uint32(inter.X - bounds.X + inter.W), bottom: uint32(inter.Y - bounds.Y + inter.H), back: 1,
	}
	comCall(c.context, 46, // CopySubresourceRegion (46)
		uintptr(c.dest), subresourceWhole,
		uintptr(inter.X-region.X), uintptr(inter.Y-region.Y), 0,
		uintptr(texture), subresourceWhole,
		uintptr(unsafe.Pointer(&src)),
	)
}

// readLocked copies dest to the staging texture and then to Go memory.
func (c *Capturer) readLocked(region video.Rect, changed bool) (video.RawFrame, error) {
	comCall(c.context, 47, // CopyResource (47)
		uintptr(c.staging), uintptr(c.dest))
	var mapped mappedSubresource
	if hr := comCall(c.context, 14, // Map (14)
		uintptr(c.staging), subresourceWhole, d3d11MapRead, 0, uintptr(unsafe.Pointer(&mapped)),
	); failed(hr) {
		return video.RawFrame{}, fmt.Errorf("dxgi: Map: 0x%08x", uint32(hr))
	}
	stride := region.W * 4
	pixels := make([]byte, stride*region.H)
	src := unsafe.Slice((*byte)(mapped.data), int(mapped.rowPitch)*region.H)
	for y := 0; y < region.H; y++ {
		copy(pixels[y*stride:(y+1)*stride], src[y*int(mapped.rowPitch):])
	}
	comCall(c.context, 15, uintptr(c.staging), subresourceWhole) // Unmap (15)
	return video.RawFrame{
		Width:     region.W,
		Height:    region.H,
		Stride:    stride,
		CaptureUS: uint64(time.Since(c.origin) / time.Microsecond),
		Pixels:    pixels,
		Changed:   changed,
	}, nil
}

func (c *Capturer) releaseFramesLocked() {
	comRelease(c.staging)
	comRelease(c.dest)
	c.staging, c.dest = nil, nil
	c.region = video.Rect{}
}

// intersect returns the overlap of a and b, or an empty rectangle.
func intersect(a, b video.Rect) video.Rect {
	left, top := max(a.X, b.X), max(a.Y, b.Y)
	right, bottom := min(a.X+a.W, b.X+b.W), min(a.Y+a.H, b.Y+b.H)
	if right <= left || bottom <= top {
		return video.Rect{}
	}
	return video.Rect{X: left, Y: top, W: right - left, H: bottom - top}
}

// cursorInfo mirrors CURSORINFO.
type cursorInfo struct {
	cbSize      uint32
	flags       uint32
	hCursor     uintptr
	ptScreenPos struct{ x, y int32 }
}

const cursorShowing = 0x0001
