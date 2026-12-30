//go:build windows

package messagebox

import (
	"errors"
	"fmt"
	"net/url"
	"runtime"
	"syscall"
	"unsafe"
)

var (
	shell32 = syscall.NewLazyDLL("shell32.dll")
	ole32   = syscall.NewLazyDLL("ole32.dll")

	procShellExecuteExW = shell32.NewProc("ShellExecuteExW")
	procCoInitializeEx  = ole32.NewProc("CoInitializeEx")
	procCoUninitialize  = ole32.NewProc("CoUninitialize")
)

const (
	coinitApartmentThreaded = 0x2
	coinitDisableOLE1DDE    = 0x4

	seeMaskNoAsync  = 0x00000100
	seeMaskFlagNoUI = 0x00000400
	swShowNormal    = 1
)

// shellExecuteInfo mirrors SHELLEXECUTEINFOW.
type shellExecuteInfo struct {
	size          uint32
	mask          uint32
	window        uintptr
	verb          *uint16
	file          *uint16
	parameters    *uint16
	directory     *uint16
	show          int32
	instance      uintptr
	idList        uintptr
	class         *uint16
	classKey      uintptr
	hotKey        uint32
	iconOrMonitor uintptr
	process       uintptr
}

var _ [112]byte = [unsafe.Sizeof(shellExecuteInfo{})]byte{}

// OpenPage opens an https address in the default browser. The host only gives it fixed pages of its own, and anything
// else is refused: the shell would as well run a file.
func OpenPage(address string) error {
	page, err := url.Parse(address)
	if err != nil || page.Scheme != "https" || page.Host == "" || page.User != nil {
		return errors.New("messagebox: only an https address can be opened")
	}
	return shellOpen(address)
}

// shellOpen asks the shell of Windows to open an address, and returns once that is done.
func shellOpen(address string) error {
	file, err := syscall.UTF16PtrFromString(address)
	if err != nil {
		return fmt.Errorf("messagebox: %w", err)
	}
	// The shell may hand the page to a COM object of the browser, which needs COM ready on this thread.
	runtime.LockOSThread()
	defer runtime.UnlockOSThread()
	if result, _, _ := procCoInitializeEx.Call(0, coinitApartmentThreaded|coinitDisableOLE1DDE); int32(result) >= 0 {
		defer procCoUninitialize.Call()
	}
	// The host may end right after this: without seeMaskNoAsync, the shell could still be opening the page by then.
	info := shellExecuteInfo{mask: seeMaskNoAsync | seeMaskFlagNoUI, file: file, show: swShowNormal}
	info.size = uint32(unsafe.Sizeof(info))
	if ok, _, err := procShellExecuteExW.Call(uintptr(unsafe.Pointer(&info))); ok == 0 {
		return fmt.Errorf("messagebox: ShellExecuteExW: %w", err)
	}
	return nil
}
