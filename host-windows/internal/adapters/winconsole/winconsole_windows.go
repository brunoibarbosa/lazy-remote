//go:build windows

// Package winconsole prepares the Windows console for the host terminal
// interface and declares the process DPI awareness. Only cmd/lazyremote-host
// may import it.
package winconsole

import (
	"fmt"
	"os"
	"syscall"
)

var (
	kernel32 = syscall.NewLazyDLL("kernel32.dll")
	user32   = syscall.NewLazyDLL("user32.dll")

	procSetConsoleMode                = kernel32.NewProc("SetConsoleMode")
	procSetProcessDpiAwarenessContext = user32.NewProc("SetProcessDpiAwarenessContext")
)

const (
	enableLineInput                 = 0x0002
	enableEchoInput                 = 0x0004
	enableVirtualTerminalProcessing = 0x0004
	dpiAwarenessContextPerMonitorV2 = ^uintptr(3) // (HANDLE)-4
)

// Setup enables escape sequences on stdout and single-key input on stdin, so R
// works without Enter. It returns a function that restores both modes. A stream
// that is not a console is left as it is.
func Setup() (restore func()) {
	var restores []func()
	change := func(f *os.File, set, unset uint32) {
		handle := syscall.Handle(f.Fd())
		var mode uint32
		if syscall.GetConsoleMode(handle, &mode) != nil {
			return
		}
		if ok, _, _ := procSetConsoleMode.Call(uintptr(handle), uintptr((mode|set)&^unset)); ok != 0 {
			restores = append(restores, func() { procSetConsoleMode.Call(uintptr(handle), uintptr(mode)) })
		}
	}
	change(os.Stdout, enableVirtualTerminalProcessing, 0)
	// ENABLE_PROCESSED_INPUT stays on, so Ctrl+C still raises the signal.
	change(os.Stdin, 0, enableLineInput|enableEchoInput)
	return func() {
		for _, r := range restores {
			r()
		}
	}
}

// EnableDPIAwareness declares per-monitor v2 awareness so that capture and
// injection use physical pixels (SPEC-003, SPEC-004). It must run before any
// call that reads screen metrics.
func EnableDPIAwareness() error {
	if err := procSetProcessDpiAwarenessContext.Find(); err != nil {
		return fmt.Errorf("winconsole: %w", err)
	}
	if ok, _, err := procSetProcessDpiAwarenessContext.Call(dpiAwarenessContextPerMonitorV2); ok == 0 {
		return fmt.Errorf("winconsole: SetProcessDpiAwarenessContext: %w", err)
	}
	return nil
}
