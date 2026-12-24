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

	// refreshInterval bounds how often a lost or failed duplication is recreated
	// (SPEC-003, "Captura": at most one attempt per second, never one per frame).
	refreshInterval = time.Second

	// firstImageWait bounds the wait for the first image of a new duplication. It takes
	// about one refresh of the monitor, even when nothing moves on the screen.
	firstImageWait = 250 * time.Millisecond
)

var (
	// errNoOutput means the capturer has no duplication to read from. It is returned
	// instead of a black frame so the video pipeline reports the failure (SPEC-003).
	errNoOutput = errors.New("dxgi: no output available")

	// errNoImage means a new duplication did not deliver the desktop in time. It is
	// returned instead of a black frame for the same reason.
	errNoImage = errors.New("dxgi: no image from the output yet")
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
	// hasImage is whether an image of the desktop arrived since the duplication was
	// created. Windows delivers a black surface before it.
	hasImage bool
}

// failedOutput is an output that could not be duplicated, with its desktop
// rectangle when known, and why.
type failedOutput struct {
	bounds video.Rect
	err    error
}

// Capturer implements video.Capturer with DXGI Desktop Duplication: one
// duplication per output, composed into the requested region of the virtual
// desktop (ADR-0002, ADR-0008). Calls to the Windows COM interfaces go through
// comCall, in this adapter only, without CGO (ADR-0005 rule 4).
//
// The device is created on the default adapter and only that adapter's outputs
// are enumerated: with monitors on several adapters, the other adapter's area
// is not covered (it stays black in the composed mode, and the individual mode
// of such a monitor fails and the caller can fall back to GDI).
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
	// composed is whether dest has the image of every output of region, from the
	// current duplications.
	composed bool
	// imageDue is until when a capture waits for the first image of the duplications.
	imageDue time.Time
	origin   time.Time
	// lastRefresh is when the duplications were last recreated, successful or not;
	// it paces the retry so a failing recreation is not attempted per frame.
	// refreshErr is why the last attempt failed, so the retry keeps the reason in
	// the log instead of replacing it with a generic "no output". outputErr is why
	// the last attempt could not duplicate every enumerated output (a monitor off,
	// a duplication busy): the composed mode still uses the others, but a region
	// covered only by a failed output reports it.
	lastRefresh time.Time
	refreshErr  error
	outputErr   error
	// failed holds the outputs that could not be duplicated, with their desktop
	// rectangle when known; unknownFailure marks a failure that happened before
	// the rectangle was known (enumeration or description). A region overlapping
	// one of them is not fully captured, even when other duplications cover it,
	// so Capture reports the failure instead of leaving a black area there
	// (SPEC-003, "Erros": GDI for the region).
	failed         []failedOutput
	unknownFailure bool
	closed         bool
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
	// A failed recreation leaves region without a duplication. Without this check
	// the copy below would return the initial black texture as a valid frame,
	// which the pipeline cannot tell apart from a screen that is really black.
	if err := c.ensureCoveredLocked(region); err != nil {
		return video.RawFrame{}, err
	}

	changed, lost := c.composeLocked(region)
	if lost {
		// A secure desktop (lock screen, UAC, Ctrl+Alt+Del) cannot be captured:
		// report it so the server sends VideoState(3) instead of a frame
		// (SPEC-003, "Tela protegida"). Any other loss is a mode or desktop
		// change: recreate at most once per refreshInterval and keep the last
		// composed image meanwhile, because retrying per frame would spin on a
		// desktop that stays unavailable.
		if secure, name := secureDesktop(); secure {
			return video.RawFrame{}, fmt.Errorf("%w: input desktop %q", video.ErrProtectedScreen, name)
		}
		if err := c.rebuildIfDueLocked(region); err != nil {
			return video.RawFrame{}, err
		}
		if !c.coversLocked(region) {
			// The recreation did not bring back a duplication for this region, not
			// even a partial one: same failure as ensureCoveredLocked, no frame.
			return video.RawFrame{}, c.coverageErrLocked(region)
		}
		if !c.composed {
			// The duplications are new, and nothing of them is in dest yet.
			arrived, _ := c.composeLocked(region)
			changed = changed || arrived
		}
	}
	if !c.composed {
		return video.RawFrame{}, errNoImage
	}
	return c.readLocked(region, changed)
}

// composeLocked brings dest up to date with every output of region. It reports whether
// something arrived and whether a duplication was lost, which ends it.
func (c *Capturer) composeLocked(region video.Rect) (arrived, lost bool) {
	imaged := true
	for _, o := range c.outputs {
		inter := intersect(o.bounds, region)
		some, gone := c.acquireLocked(o, region, inter)
		arrived = arrived || some
		if gone {
			return arrived, true
		}
		imaged = imaged && (o.hasImage || inter.Empty())
	}
	c.composed = c.composed || imaged
	return arrived, false
}

// acquireLocked takes what the duplication of o has since the last call and copies the
// part inter of its image into dest. While dest is not composed, it waits for the first
// image. It reports whether something arrived and whether the duplication was lost.
func (c *Capturer) acquireLocked(o *output, region, inter video.Rect) (arrived, lost bool) {
	for {
		var wait time.Duration
		if !c.composed && !o.hasImage && !inter.Empty() {
			wait = max(0, time.Until(c.imageDue).Truncate(time.Millisecond))
		}
		var info frameInfo
		var resource unsafe.Pointer
		hr := comCall(o.dupl, 8, // AcquireNextFrame (8)
			uintptr(wait/time.Millisecond),
			uintptr(unsafe.Pointer(&info)),
			uintptr(unsafe.Pointer(&resource)),
		)
		switch uint32(hr) {
		case 0:
			// Without the time of an image, only the pointer changed.
			o.hasImage = o.hasImage || info.lastPresentTime != 0
			if o.hasImage && !inter.Empty() {
				c.copyLocked(resource, o.bounds, region, inter)
			}
			comRelease(resource)
			comCall(o.dupl, 14) // ReleaseFrame (14)
			arrived = true
		case hresultWaitTimeout:
		case hresultAccessLost:
			return arrived, true
		default:
			return arrived, false
		}
		if o.hasImage || wait == 0 {
			return arrived, false
		}
	}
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
func (c *Capturer) refreshOutputsLocked() (err error) {
	// Remember the outcome for the paced retry in rebuildIfDueLocked.
	defer func() { c.refreshErr = err }()
	for _, o := range c.outputs {
		comRelease(o.dupl)
	}
	c.outputs = nil
	c.composed = false
	c.lastRefresh = time.Now()
	// The wait for their first image starts when the duplications are ready, because
	// creating them takes a while.
	defer func() { c.imageDue = time.Now().Add(firstImageWait) }()
	c.outputErr = nil
	c.failed = nil
	c.unknownFailure = false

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
			// The remaining outputs are unknown: no region can be assumed covered.
			c.unknownFailure = true
			break
		}
		var desc dxgiOutputDesc
		if hr := comCall(out, 7, uintptr(unsafe.Pointer(&desc))); failed(hr) { // IDXGIOutput::GetDesc (7)
			comRelease(out)
			last = fmt.Errorf("dxgi: output %d desc: 0x%08x", i, uint32(hr))
			c.unknownFailure = true
			continue
		}
		// Desktop coordinates in physical pixels; rotation is not handled yet
		// (landscape monitors only in the MVP).
		bounds := video.Rect{X: int(desc.rect.left), Y: int(desc.rect.top), W: int(desc.rect.right - desc.rect.left), H: int(desc.rect.bottom - desc.rect.top)}
		if desc.attachedToDesktop == 0 {
			// Monitor off or disconnected: there is no content to capture. It stays
			// out of the duplications, and its area is a capture failure
			// (SPEC-003, "Erros"), not a black screen.
			comRelease(out)
			last = fmt.Errorf("dxgi: output %d not attached to the desktop", i)
			c.failed = append(c.failed, failedOutput{bounds: bounds, err: last})
			continue
		}
		var out1 unsafe.Pointer
		if hr := queryInterface(out, &iidIDXGIOutput1, &out1); failed(hr) || out1 == nil {
			comRelease(out)
			last = fmt.Errorf("dxgi: output %d IDXGIOutput1: 0x%08x", i, uint32(hr))
			c.failed = append(c.failed, failedOutput{bounds: bounds, err: last})
			continue
		}
		dupl, hr := duplicateOutput(out1, c.device)
		comRelease(out1)
		comRelease(out)
		if failed(hr) || dupl == nil {
			last = fmt.Errorf("dxgi: output %d DuplicateOutput: 0x%08x", i, uint32(hr))
			if uint32(hr) == hresultAccessDenied {
				// E_ACCESSDENIED is how the secure desktop denies capture: only a
				// LOCAL_SYSTEM process can access it (Microsoft documentation of
				// DuplicateOutput). The input desktop check names the cause.
				secure, reason := secureDesktop()
				if secure {
					last = fmt.Errorf("%w: %s", video.ErrProtectedScreen, reason)
				} else {
					last = fmt.Errorf("dxgi: output %d DuplicateOutput: 0x%08x (input desktop: %s)", i, uint32(hr), reason)
				}
			}
			c.failed = append(c.failed, failedOutput{bounds: bounds, err: last})
			continue
		}
		c.outputs = append(c.outputs, &output{dupl: dupl, bounds: bounds})
	}
	if len(c.outputs) == 0 {
		if last != nil {
			return last
		}
		return errNoOutput
	}
	// A partial failure keeps the composed mode working with the rest, but the
	// reason stays available for a region no duplication covers.
	c.outputErr = last
	return nil
}

// ensureCoveredLocked makes sure region is fully supplied by the duplications,
// rebuilding them when it is not, at most once per refreshInterval. A region no
// duplication covers, or one overlapping a failed output, would otherwise come
// back as the initial black texture.
func (c *Capturer) ensureCoveredLocked(region video.Rect) error {
	if c.coversLocked(region) {
		return nil
	}
	if err := c.rebuildIfDueLocked(region); err != nil {
		return err
	}
	if c.coversLocked(region) {
		return nil
	}
	return c.coverageErrLocked(region)
}

// coverageErrLocked explains why region cannot be composed: the failure of an
// output overlapping it, or the lack of any duplication overlapping it.
func (c *Capturer) coverageErrLocked(region video.Rect) error {
	for _, f := range c.failed {
		if !intersect(f.bounds, region).Empty() {
			return f.err
		}
	}
	if c.outputErr != nil {
		return c.outputErr
	}
	return fmt.Errorf("dxgi: no duplication covers %d,%d %dx%d", region.X, region.Y, region.W, region.H)
}

// coversLocked reports whether region is fully supplied: some duplication
// overlaps it, and no output that failed to duplicate overlaps it. A partially
// covered region is reported as a failure so the caller can fall back to GDI
// instead of accepting a black area (SPEC-003, "Erros").
func (c *Capturer) coversLocked(region video.Rect) bool {
	overlaps := false
	for _, o := range c.outputs {
		if !intersect(o.bounds, region).Empty() {
			overlaps = true
			break
		}
	}
	if !overlaps || c.unknownFailure {
		return false
	}
	for _, f := range c.failed {
		if !intersect(f.bounds, region).Empty() {
			return false
		}
	}
	return true
}

// rebuildIfDueLocked rebuilds the capture of region unless the duplications were
// recreated less than refreshInterval ago, and otherwise reports the reason of the last
// failure: a desktop that stays unavailable must not be retried on every captured frame
// (SPEC-003, "Captura").
func (c *Capturer) rebuildIfDueLocked(region video.Rect) error {
	if time.Since(c.lastRefresh) < refreshInterval {
		return c.refreshErr
	}
	return c.rebuildLocked(region)
}

// ensureLocked makes sure the textures are the ones of region.
func (c *Capturer) ensureLocked(region video.Rect) error {
	if c.dest != nil && c.region == region {
		return nil
	}
	return c.rebuildLocked(region)
}

// rebuildLocked creates the textures of region and every duplication again. They go
// together: a monitor that moved would leave its old image where it was.
func (c *Capturer) rebuildLocked(region video.Rect) error {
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
