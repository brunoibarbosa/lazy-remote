//go:build windows

// Package dxgi provides Windows Desktop Duplication capture. COM is called by
// method table without CGO (ADR-0005, rule 4); this file holds the small,
// commented unsafe blocks of the adapter.
package dxgi

import (
	"fmt"
	"syscall"
	"time"
	"unsafe"
)

// GUID mirrors the Windows GUID layout.
type GUID struct {
	Data1 uint32
	Data2 uint16
	Data3 uint16
	Data4 [8]byte
}

var (
	iidIDXGIDevice     = GUID{0x54ec77fa, 0x1377, 0x44e6, [8]byte{0x8c, 0x32, 0x88, 0xfd, 0x5f, 0x44, 0xc8, 0x4c}}
	iidIDXGIOutput1    = GUID{0x00cddea8, 0x939b, 0x4b83, [8]byte{0xa3, 0x40, 0xa6, 0x85, 0x22, 0x66, 0x66, 0xcc}}
	iidID3D11Texture2D = GUID{0x6f15aaf2, 0xd208, 0x4e89, [8]byte{0x9a, 0xb4, 0x48, 0x95, 0x35, 0xd3, 0x4f, 0x9c}}
)

const (
	// HRESULT codes, as returned by the COM calls in the low 32 bits.
	hresultWaitTimeout  = 0x887A0027 // DXGI_ERROR_WAIT_TIMEOUT
	hresultAccessLost   = 0x887A0026 // DXGI_ERROR_ACCESS_LOST
	hresultAccessDenied = 0x80070005 // E_ACCESSDENIED

	d3dDriverTypeHardware = 1
	d3d11SDKVersion       = 7
	d3d11CreateBGRASup    = 0x20
)

var (
	d3d11                 = syscall.NewLazyDLL("d3d11.dll")
	procD3D11CreateDevice = d3d11.NewProc("D3D11CreateDevice")
)

// frameInfo mirrors DXGI_OUTDUPL_FRAME_INFO. BOOL fields are 4-byte ints.
type frameInfo struct {
	lastPresentTime         int64
	lastMouseUpdateTime     int64
	accumulatedFrames       uint32
	rectsCoalesced          int32
	protectedContent        int32
	totalMetadataBufferSize uint32
	pointerShapeBufferSize  uint32
}

// rect mirrors RECT.
type rect struct {
	left, top, right, bottom int32
}

// texture2DDesc mirrors D3D11_TEXTURE2D_DESC.
type texture2DDesc struct {
	width, height, mipLevels, arraySize uint32
	format                              uint32
	sampleCount, sampleQuality          uint32
	usage, bindFlags, cpuAccess, misc   uint32
}

// mappedSubresource mirrors D3D11_MAPPED_SUBRESOURCE.
type mappedSubresource struct {
	data       unsafe.Pointer
	rowPitch   uint32
	depthPitch uint32
}

// ProbeResult is one measurement of the duplication on output 0.
type ProbeResult struct {
	Delivered int
	Timeouts  int
	Lost      int
	// Recapture is the time spent recreating the duplication after a loss.
	Recapture time.Duration
	// Acquires holds the time of each successful AcquireNextFrame, in order.
	Acquires []time.Duration
	// DirtyRects and DirtyArea are the sums over delivered frames.
	DirtyRects uint64
	DirtyArea  uint64
	// Read holds the time of copying the desktop image to CPU memory, when
	// readPixels was set and MapDesktopSurface was supported.
	Read []time.Duration
	// MapUnsupported counts frames where the CPU read failed.
	MapUnsupported int
	// ReadErr is the first CPU read failure, for diagnosis.
	ReadErr string
}

// Probe duplicates output 0 for the given duration and measures AcquireNextFrame
// (with timeoutMS), the dirty rectangles, any duplication loss and, when readPixels
// is set, the cost of copying the desktop image to CPU memory. It reads the screen
// but never saves pixels and never injects input.
func Probe(duration time.Duration, timeoutMS uintptr, readPixels bool) (ProbeResult, error) {
	device, dxgiDevice, context, err := createDevice()
	if err != nil {
		return ProbeResult{}, err
	}
	defer comRelease(device)
	defer comRelease(dxgiDevice)
	defer comRelease(context)
	var staging unsafe.Pointer
	defer func() { comRelease(staging) }()

	// IDXGIDevice::GetAdapter (7), IDXGIAdapter::EnumOutputs (7): out-parameters, so
	// no uintptr is converted back into a pointer.
	var adapter unsafe.Pointer
	if hr := comCall(dxgiDevice, 7, uintptr(unsafe.Pointer(&adapter))); failed(hr) || adapter == nil {
		return ProbeResult{}, fmt.Errorf("GetAdapter: 0x%08x", uint32(hr))
	}
	defer comRelease(adapter)
	var output unsafe.Pointer
	if hr := comCall(adapter, 7, 0, uintptr(unsafe.Pointer(&output))); failed(hr) || output == nil {
		return ProbeResult{}, fmt.Errorf("EnumOutputs(0): 0x%08x", uint32(hr))
	}
	defer comRelease(output)

	var output1 unsafe.Pointer
	if hr := queryInterface(output, &iidIDXGIOutput1, &output1); failed(hr) {
		return ProbeResult{}, fmt.Errorf("IDXGIOutput1: 0x%08x", uint32(hr))
	}
	defer comRelease(output1)

	dupl, hr := duplicateOutput(output1, device)
	if failed(hr) {
		return ProbeResult{}, fmt.Errorf("DuplicateOutput: 0x%08x", uint32(hr))
	}

	var result ProbeResult
	deadline := time.Now().Add(duration)
	for time.Now().Before(deadline) {
		var info frameInfo
		var resource unsafe.Pointer
		t0 := time.Now()
		hr := comCall(dupl, 8, // AcquireNextFrame (8)
			timeoutMS,
			uintptr(unsafe.Pointer(&info)),
			uintptr(unsafe.Pointer(&resource)),
		)
		elapsed := time.Since(t0)
		switch uint32(hr) {
		case 0:
			result.Delivered++
			result.Acquires = append(result.Acquires, elapsed)
			rects, area, err := dirtyStats(dupl)
			if err != nil {
				comCall(dupl, 14) // ReleaseFrame before returning
				comRelease(resource)
				comRelease(dupl)
				return ProbeResult{}, err
			}
			result.DirtyRects, result.DirtyArea = result.DirtyRects+rects, result.DirtyArea+area
			if readPixels {
				result.readDesktop(device, context, resource, &staging)
			}
			comRelease(resource) // the surface is invalid after ReleaseFrame
			comCall(dupl, 14)    // ReleaseFrame (14), before the next AcquireNextFrame
		case hresultWaitTimeout:
			result.Timeouts++
		case hresultAccessLost:
			result.Lost++
			comRelease(dupl)
			t1 := time.Now()
			dupl, hr = duplicateOutput(output1, device)
			result.Recapture += time.Since(t1)
			if failed(hr) {
				return ProbeResult{}, fmt.Errorf("recapture: 0x%08x", uint32(hr))
			}
		default:
			comRelease(dupl)
			return ProbeResult{}, fmt.Errorf("AcquireNextFrame: 0x%08x", uint32(hr))
		}
	}
	comRelease(dupl)
	return result, nil
}

// comCall invokes vtable method index of a COM object. obj is the COM pointer
// (an unsafe.Pointer so the GC never mistakes it for a Go pointer); the caller
// passes the remaining uintptr arguments.
//
// //go:uintptrescapes moves to the heap every Go value whose address the caller
// converted to uintptr (out-parameters and input buffers). Without it such a value
// can stay on the goroutine stack, and a stack growth between the conversion and the
// COM call moves the stack: Windows then writes the out-parameter into the old
// frame and the call returns S_OK with a null result.
//
//go:uintptrescapes
func comCall(obj unsafe.Pointer, index int, args ...uintptr) uintptr {
	// A COM object begins with a pointer to its vtable of function pointers.
	vtable := (*[64]uintptr)(*(*unsafe.Pointer)(obj))
	method := vtable[index]
	r1, _, _ := syscall.SyscallN(method, append([]uintptr{uintptr(obj)}, args...)...)
	return r1
}

// comRelease calls IUnknown::Release (vtable index 2).
func comRelease(obj unsafe.Pointer) {
	if obj != nil {
		comCall(obj, 2)
	}
}

// queryInterface calls IUnknown::QueryInterface (vtable index 0) for iid.
func queryInterface(obj unsafe.Pointer, iid *GUID, out *unsafe.Pointer) uintptr {
	return comCall(obj, 0, uintptr(unsafe.Pointer(iid)), uintptr(unsafe.Pointer(out)))
}

func failed(hr uintptr) bool { return int32(hr) < 0 }

// createDevice returns the D3D11 device (what DuplicateOutput expects), its
// IDXGIDevice (used only to reach the adapter) and the immediate context.
func createDevice() (device, dxgiDevice, context unsafe.Pointer, err error) {
	hr, _, _ := procD3D11CreateDevice.Call(
		0, // default adapter
		d3dDriverTypeHardware,
		0, // no software rasterizer
		d3d11CreateBGRASup,
		0, 0, // default feature levels
		d3d11SDKVersion,
		uintptr(unsafe.Pointer(&device)),
		0,
		uintptr(unsafe.Pointer(&context)),
	)
	if failed(hr) {
		return nil, nil, nil, fmt.Errorf("D3D11CreateDevice: 0x%08x", uint32(hr))
	}
	if hr := queryInterface(device, &iidIDXGIDevice, &dxgiDevice); failed(hr) || dxgiDevice == nil {
		comRelease(device)
		comRelease(context)
		return nil, nil, nil, fmt.Errorf("IDXGIDevice: 0x%08x", uint32(hr))
	}
	return device, dxgiDevice, context, nil
}

func duplicateOutput(output1, device unsafe.Pointer) (unsafe.Pointer, uintptr) {
	var dupl unsafe.Pointer
	// IDXGIOutput1::DuplicateOutput (22) takes the Direct3D device interface.
	hr := comCall(output1, 22, uintptr(device), uintptr(unsafe.Pointer(&dupl)))
	return dupl, hr
}

// readDesktop copies the acquired desktop image to a CPU-readable staging
// texture, maps it and copies it to Go memory (the cost measured), then unmaps.
// The pixels are discarded: only the timing is kept. staging is created once.
func (r *ProbeResult) readDesktop(device, context, resource unsafe.Pointer, staging *unsafe.Pointer) {
	fail := func(stage string, hr uintptr) {
		r.MapUnsupported++
		if r.ReadErr == "" {
			r.ReadErr = fmt.Sprintf("%s: 0x%08x", stage, uint32(hr))
		}
	}
	var texture unsafe.Pointer
	if hr := queryInterface(resource, &iidID3D11Texture2D, &texture); failed(hr) {
		fail("ID3D11Texture2D", hr)
		return
	}
	defer comRelease(texture)
	var desc texture2DDesc
	if hr := comCall(texture, 10, uintptr(unsafe.Pointer(&desc))); failed(hr) { // ID3D11Texture2D::GetDesc (10)
		fail("GetDesc", hr)
		return
	}
	if *staging == nil {
		stagingDesc := desc
		stagingDesc.mipLevels, stagingDesc.arraySize = 1, 1
		stagingDesc.usage, stagingDesc.bindFlags = 3, 0      // D3D11_USAGE_STAGING
		stagingDesc.cpuAccess, stagingDesc.misc = 0x20000, 0 // D3D11_CPU_ACCESS_READ
		stagingDesc.sampleCount, stagingDesc.sampleQuality = 1, 0
		if hr := comCall(device, 5, // ID3D11Device::CreateTexture2D (5)
			uintptr(unsafe.Pointer(&stagingDesc)), 0, uintptr(unsafe.Pointer(staging)),
		); failed(hr) {
			fail("CreateTexture2D", hr)
			return
		}
	}
	t0 := time.Now()
	comCall(context, 47, uintptr(*staging), uintptr(texture)) // CopyResource (47)
	var mapped mappedSubresource
	if hr := comCall(context, 14, // ID3D11DeviceContext::Map (14)
		uintptr(*staging), 0, 1 /* D3D11_MAP_READ */, 0, uintptr(unsafe.Pointer(&mapped)),
	); failed(hr) {
		fail("Map", hr)
		return
	}
	buf := make([]byte, int(mapped.rowPitch)*int(desc.height))
	copy(buf, unsafe.Slice((*byte)(mapped.data), len(buf)))
	elapsed := time.Since(t0)
	comCall(context, 15, uintptr(*staging), 0) // Unmap (15)
	r.Read = append(r.Read, elapsed)
}

// dirtyStats reads the dirty rectangles of the acquired frame, growing the buffer
// when the frame has more rectangles than fit.
func dirtyStats(dupl unsafe.Pointer) (count, area uint64, err error) {
	size := 64
	for {
		buf := make([]rect, size)
		var required uint32
		hr := comCall(dupl, 9, // GetFrameDirtyRects (9)
			uintptr(len(buf)*int(unsafe.Sizeof(rect{}))),
			uintptr(unsafe.Pointer(&buf[0])),
			uintptr(unsafe.Pointer(&required)),
		)
		if int(required) > len(buf)*int(unsafe.Sizeof(rect{})) {
			size = int(required)/int(unsafe.Sizeof(rect{})) + 1
			continue
		}
		if failed(hr) {
			return 0, 0, fmt.Errorf("GetFrameDirtyRects: 0x%08x", uint32(hr))
		}
		n := int(required) / int(unsafe.Sizeof(rect{}))
		for _, r := range buf[:n] {
			area += uint64(r.right-r.left) * uint64(r.bottom-r.top)
		}
		return uint64(n), area, nil
	}
}
