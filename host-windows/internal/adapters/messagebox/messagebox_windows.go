//go:build windows

// Package messagebox shows the messages of Windows that the host needs when it has no window, and opens a page of the
// program in the browser (docs/specs/SPEC-014-windows-window.md, "Erros"). Only cmd/lazyremote-host may import it.
package messagebox

import (
	"log"
	"syscall"
	"unsafe"
)

var (
	user32 = syscall.NewLazyDLL("user32.dll")

	procMessageBoxW = user32.NewProc("MessageBoxW")
)

const (
	mbOK            = 0x00000000
	mbYesNo         = 0x00000004 // with the first button, "yes", as the default
	mbIconError     = 0x00000010
	mbSetForeground = 0x00010000
	mbTopMost       = 0x00040000

	idYes = 6
)

// Show shows a failure with one button, in front of the other windows, and returns when the user closes it.
func Show(title, text string) {
	box(title, text, mbOK)
}

// Ask shows a failure that ends in a question and reports whether the user answered "Sim", which is the default.
// Windows writes the two buttons in its own language.
func Ask(title, text string) bool {
	return box(title, text, mbYesNo) == idYes
}

// box shows a message box without an owner and returns the button used, or 0 when Windows could not show it. The text
// never goes to the log: it may hold the folder of the user, which names the person.
func box(title, text string, buttons uintptr) uintptr {
	caption, err := syscall.UTF16PtrFromString(title)
	if err != nil {
		log.Printf("messagebox: the title: %v", err)
		return 0
	}
	body, err := syscall.UTF16PtrFromString(text)
	if err != nil {
		log.Printf("messagebox: the text: %v", err)
		return 0
	}
	answer, _, err := procMessageBoxW.Call(0, uintptr(unsafe.Pointer(body)), uintptr(unsafe.Pointer(caption)),
		buttons|mbIconError|mbSetForeground|mbTopMost)
	if answer == 0 {
		log.Printf("messagebox: MessageBoxW: %v", err)
	}
	return answer
}
