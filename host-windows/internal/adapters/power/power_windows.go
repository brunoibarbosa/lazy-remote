//go:build windows

// Package power asks Windows to keep the computer awake, with a power request
// (docs/specs/SPEC-014-windows-window.md, "Opções da janela"). Only cmd/lazyremote-host may import it.
package power

import (
	"fmt"
	"log"
	"syscall"
	"unsafe"
)

var (
	kernel32 = syscall.NewLazyDLL("kernel32.dll")

	procPowerCreateRequest = kernel32.NewProc("PowerCreateRequest")
	procPowerSetRequest    = kernel32.NewProc("PowerSetRequest")
	procPowerClearRequest  = kernel32.NewProc("PowerClearRequest")
)

// reason is what Windows tells whoever asks what is keeping the computer awake ("powercfg /requests").
const reason = "Sessão do Lazy Remote em andamento"

const (
	powerRequestContextSimpleString = 0x1
	powerRequestDisplayRequired     = 0
	powerRequestSystemRequired      = 1
)

// requests keep the computer from sleeping and the screen from turning off by itself.
var requests = [...]uintptr{powerRequestSystemRequired, powerRequestDisplayRequired}

// reasonContext mirrors REASON_CONTEXT with a simple string, which is the first member of its union.
type reasonContext struct {
	version uint32 // POWER_REQUEST_CONTEXT_VERSION, which is 0
	flags   uint32
	reason  *uint16
	_       [16]byte // the rest of the larger member of the union
}

// Awake implements window.Awake. Like the window that uses it, it is for one goroutine at a time.
type Awake struct {
	handle syscall.Handle // of the power request; zero while nothing is asked for
}

// New returns an Awake that doesn't hold anything yet.
func New() *Awake { return &Awake{} }

// Hold keeps the computer awake and its screen on until Release. Holding again changes nothing.
func (a *Awake) Hold() error {
	if a.handle != 0 {
		return nil
	}
	why, err := syscall.UTF16PtrFromString(reason)
	if err != nil {
		return fmt.Errorf("power: %w", err)
	}
	context := reasonContext{flags: powerRequestContextSimpleString, reason: why}
	created, _, err := procPowerCreateRequest.Call(uintptr(unsafe.Pointer(&context)))
	handle := syscall.Handle(created)
	if handle == syscall.InvalidHandle {
		return fmt.Errorf("power: PowerCreateRequest: %w", err)
	}
	for i, request := range requests {
		if ok, _, err := procPowerSetRequest.Call(created, request); ok == 0 {
			drop(handle, requests[:i])
			return fmt.Errorf("power: PowerSetRequest: %w", err)
		}
	}
	a.handle = handle
	return nil
}

// Release lets the computer sleep again. It does nothing while nothing is held.
func (a *Awake) Release() {
	if a.handle == 0 {
		return
	}
	drop(a.handle, requests[:])
	a.handle = 0
}

// drop takes back what was asked for and closes the power request. Nothing is left for the caller to do about a
// failure, so it only goes to the log.
func drop(handle syscall.Handle, asked []uintptr) {
	for _, request := range asked {
		if ok, _, err := procPowerClearRequest.Call(uintptr(handle), request); ok == 0 {
			log.Printf("power: PowerClearRequest: %v", err)
		}
	}
	if err := syscall.CloseHandle(handle); err != nil {
		log.Printf("power: CloseHandle: %v", err)
	}
}
