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
	iidIDXGIDevice  = GUID{0x54ec77fa, 0x1377, 0x44e6, [8]byte{0x8c, 0x32, 0x88, 0xfd, 0x5f, 0x44, 0xc8, 0x4c}}
	iidIDXGIOutput1 = GUID{0x00cddea8, 0x939b, 0x4b83, [8]byte{0xa3, 0x40, 0xa6, 0x85, 0x22, 0x66, 0x66, 0xcc}}
)

const (
	// HRESULT codes, as returned by the COM calls in the low 32 bits.
	hresultWaitTimeout = 0x887A0027 // DXGI_ERROR_WAIT_TIMEOUT
	hresultAccessLost  = 0x887A0026 // DXGI_ERROR_ACCESS_LOST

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
}

// Probe duplicates output 0 for the given duration and measures AcquireNextFrame
// (with timeoutMS), the dirty rectangles and any duplication loss. It reads the
// screen but never saves pixels and never injects input.
func Probe(duration time.Duration, timeoutMS uintptr) (ProbeResult, error) {
	device, dxgiDevice, err := createDevice()
	if err != nil {
		return ProbeResult{}, err
	}
	defer comRelease(device)
	defer comRelease(dxgiDevice)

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

// createDevice returns the D3D11 device (what DuplicateOutput expects) and its
// IDXGIDevice (used only to reach the adapter).
func createDevice() (unsafe.Pointer, unsafe.Pointer, error) {
	var device unsafe.Pointer
	hr, _, _ := procD3D11CreateDevice.Call(
		0, // default adapter
		d3dDriverTypeHardware,
		0, // no software rasterizer
		d3d11CreateBGRASup,
		0, 0, // default feature levels
		d3d11SDKVersion,
		uintptr(unsafe.Pointer(&device)),
		0, 0, // feature level and immediate context not needed
	)
	if failed(hr) {
		return nil, nil, fmt.Errorf("D3D11CreateDevice: 0x%08x", uint32(hr))
	}
	var dxgiDevice unsafe.Pointer
	if hr := queryInterface(device, &iidIDXGIDevice, &dxgiDevice); failed(hr) {
		comRelease(device)
		return nil, nil, fmt.Errorf("IDXGIDevice: 0x%08x", uint32(hr))
	}
	return device, dxgiDevice, nil
}

func duplicateOutput(output1, device unsafe.Pointer) (unsafe.Pointer, uintptr) {
	var dupl unsafe.Pointer
	// IDXGIOutput1::DuplicateOutput (22) takes the Direct3D device interface.
	hr := comCall(output1, 22, uintptr(device), uintptr(unsafe.Pointer(&dupl)))
	return dupl, hr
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
