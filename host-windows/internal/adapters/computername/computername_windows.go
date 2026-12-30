//go:build windows

// Package computername reads the name Windows gives to the computer (docs/specs/SPEC-012-known-computers.md, "Nome do
// computador"). Only cmd/lazyremote-host may import it.
package computername

import (
	"fmt"
	"syscall"
	"unsafe"
)

var (
	kernel32 = syscall.NewLazyDLL("kernel32.dll")

	procGetComputerNameExW = kernel32.NewProc("GetComputerNameExW")
)

// computerNamePhysicalDNSHostname is the COMPUTER_NAME_FORMAT of the name of this machine, which, unlike the NetBIOS
// one, is not cut at 15 characters.
const computerNamePhysicalDNSHostname = 5

// Read returns the name of the computer.
func Read() (string, error) {
	var buf [256]uint16 // a DNS host name has at most 63 characters
	size := uint32(len(buf))
	ok, _, err := procGetComputerNameExW.Call(computerNamePhysicalDNSHostname,
		uintptr(unsafe.Pointer(&buf[0])), uintptr(unsafe.Pointer(&size)))
	if ok == 0 {
		return "", fmt.Errorf("computername: GetComputerNameExW: %w", err)
	}
	return syscall.UTF16ToString(buf[:size]), nil
}
