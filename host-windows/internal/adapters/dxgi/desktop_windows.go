//go:build windows

package dxgi

import (
	"errors"
	"fmt"
	"strings"
	"syscall"
	"unsafe"
)

// Input desktop detection (SPEC-003, "Tela protegida"): while a secure desktop
// is active (lock screen, UAC, Ctrl+Alt+Del), Desktop Duplication cannot be
// used and the server must announce VideoState(3) instead of a frame.

var (
	procOpenInputDesktop          = user32.NewProc("OpenInputDesktop")
	procCloseDesktop              = user32.NewProc("CloseDesktop")
	procGetUserObjectInformationW = user32.NewProc("GetUserObjectInformationW")
)

const (
	uoIName            = 2      // UOI_NAME
	desktopReadObjects = 0x0001 // DESKTOP_READOBJECTS, enough to read UOI_NAME
)

// inputDesktopName returns the name of the desktop that receives user input:
// "Default" on the normal desktop, "Winlogon" on the secure desktop.
//
// The buffers passed to the Win32 calls are Go memory whose address becomes a
// uintptr for the duration of the call. syscall.Proc.Call is annotated with
// //go:uintptrescapes in the standard library, so the GC keeps name and needed
// alive and unmoved until it returns; needed is filled by the documented first
// call with a null buffer and bounds the second one.
func inputDesktopName() (string, error) {
	h, _, err := procOpenInputDesktop.Call(0, 0, desktopReadObjects)
	if h == 0 {
		return "", fmt.Errorf("dxgi: OpenInputDesktop: %w", err)
	}
	defer procCloseDesktop.Call(h)
	// GetUserObjectInformationW with a null buffer reports the required size.
	var needed uint32
	procGetUserObjectInformationW.Call(h, uoIName, 0, 0, uintptr(unsafe.Pointer(&needed)))
	if needed == 0 {
		return "", fmt.Errorf("dxgi: GetUserObjectInformationW(UOI_NAME): no size")
	}
	name := make([]uint16, (needed+1)/2)
	ok, _, err := procGetUserObjectInformationW.Call(h, uoIName,
		uintptr(unsafe.Pointer(&name[0])), uintptr(needed), uintptr(unsafe.Pointer(&needed)))
	if ok == 0 {
		return "", fmt.Errorf("dxgi: GetUserObjectInformationW(UOI_NAME): %w", err)
	}
	return syscall.UTF16ToString(name), nil
}

// ProtectedScreen reports whether Windows shows a protected screen (lock screen, administrator prompt) at this moment.
// It only reads.
func ProtectedScreen() bool {
	secure, _ := secureDesktop()
	return secure
}

// secureDesktop reports whether the input desktop is a secure one, and its name
// or the reason it could not be read. The desktop of an unlocked session is
// always openable by its own user, so access denied means the input desktop is
// the secure one (lock screen, UAC, Ctrl+Alt+Del), which is not ours to read.
func secureDesktop() (bool, string) {
	name, err := inputDesktopName()
	if err != nil {
		if errors.Is(err, syscall.ERROR_ACCESS_DENIED) {
			return true, err.Error()
		}
		return false, err.Error()
	}
	return !strings.EqualFold(name, "Default"), name
}
