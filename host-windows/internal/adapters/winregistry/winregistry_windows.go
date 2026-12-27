//go:build windows

// Package winregistry reads and writes the registry of the current user (HKEY_CURRENT_USER), which needs no
// administrator: the entry that opens the host with Windows and the key that the notices of Windows leave behind
// (docs/specs/SPEC-014-windows-window.md, "O que o programa guarda"). Only cmd/lazyremote-host may import it.
package winregistry

import (
	"fmt"
	"syscall"
	"unsafe"
)

// Where Windows looks for what to open when the user signs in, and the name of the host there.
const (
	RunPath = `Software\Microsoft\Windows\CurrentVersion\Run`
	RunName = "Lazy Remote"
)

var (
	advapi32 = syscall.NewLazyDLL("advapi32.dll")

	procRegGetValueW       = advapi32.NewProc("RegGetValueW")
	procRegSetKeyValueW    = advapi32.NewProc("RegSetKeyValueW")
	procRegDeleteKeyValueW = advapi32.NewProc("RegDeleteKeyValueW")
	procRegDeleteKeyW      = advapi32.NewProc("RegDeleteKeyW")
)

// The flags of RegGetValueW: only a REG_SZ or a REG_EXPAND_SZ, which comes as it is written, without expanding.
const (
	rrfRegSZ       = 0x00000002
	rrfRegExpandSZ = 0x00000004
	rrfNoExpand    = 0x10000000
)

// RunEntry is a value that holds a command line, like those that Windows runs when the user signs in. It implements
// startup.Registry.
type RunEntry struct {
	path, name string
}

// NewRunEntry returns the value called name in the key at path, under the current user. The host gives RunPath and
// RunName.
func NewRunEntry(path, name string) *RunEntry {
	return &RunEntry{path: path, name: name}
}

// Read returns the command line of the entry; found is false when there is none.
func (e *RunEntry) Read() (command string, found bool, err error) {
	return read(e.path, e.name)
}

// Write creates the entry, or replaces the one there is.
func (e *RunEntry) Write(command string) error {
	path, name, err := pointers(e.path, e.name)
	if err != nil {
		return err
	}
	data, err := syscall.UTF16FromString(command)
	if err != nil {
		return fmt.Errorf("winregistry: the command line: %w", err)
	}
	status, _, _ := procRegSetKeyValueW.Call(uintptr(syscall.HKEY_CURRENT_USER), uintptr(unsafe.Pointer(path)),
		uintptr(unsafe.Pointer(name)), syscall.REG_SZ, uintptr(unsafe.Pointer(&data[0])), uintptr(2*len(data)))
	if status != 0 {
		return fmt.Errorf("winregistry: writing a value of %s: %w", e.path, syscall.Errno(status))
	}
	return nil
}

// Delete removes the entry. Removing one that doesn't exist is not an error.
func (e *RunEntry) Delete() error {
	path, name, err := pointers(e.path, e.name)
	if err != nil {
		return err
	}
	status, _, _ := procRegDeleteKeyValueW.Call(uintptr(syscall.HKEY_CURRENT_USER), uintptr(unsafe.Pointer(path)),
		uintptr(unsafe.Pointer(name)))
	if status != 0 && syscall.Errno(status) != syscall.ERROR_FILE_NOT_FOUND {
		return fmt.Errorf("winregistry: deleting a value of %s: %w", e.path, syscall.Errno(status))
	}
	return nil
}

// Keys reads and removes whole keys of the current user, named by their path under it. It implements
// noticekeys.Registry.
type Keys struct{}

// DefaultValue returns the default value of the key; found is false when there is no key or no value.
func (Keys) DefaultValue(key string) (value string, found bool, err error) {
	return read(key, "")
}

// DeleteKey removes the key and its values. Windows refuses a key that has subkeys. Removing one that doesn't exist is
// not an error.
func (Keys) DeleteKey(key string) error {
	path, err := syscall.UTF16PtrFromString(key)
	if err != nil {
		return fmt.Errorf("winregistry: the path of a key: %w", err)
	}
	status, _, _ := procRegDeleteKeyW.Call(uintptr(syscall.HKEY_CURRENT_USER), uintptr(unsafe.Pointer(path)))
	if status != 0 && syscall.Errno(status) != syscall.ERROR_FILE_NOT_FOUND {
		return fmt.Errorf("winregistry: deleting the key %s: %w", key, syscall.Errno(status))
	}
	return nil
}

// read returns the string in a value of a key of the current user. An empty name asks for the default value.
func read(key, value string) (string, bool, error) {
	path, name, err := pointers(key, value)
	if err != nil {
		return "", false, err
	}
	buf := make([]uint16, 260)
	for {
		size := uint32(2 * len(buf)) // in bytes; Windows answers with how many it needs
		status, _, _ := procRegGetValueW.Call(uintptr(syscall.HKEY_CURRENT_USER), uintptr(unsafe.Pointer(path)),
			uintptr(unsafe.Pointer(name)), rrfRegSZ|rrfRegExpandSZ|rrfNoExpand, 0,
			uintptr(unsafe.Pointer(&buf[0])), uintptr(unsafe.Pointer(&size)))
		switch {
		case status == 0:
			// RegGetValueW always ends the string, even one stored without its end.
			return syscall.UTF16ToString(buf), true, nil
		case syscall.Errno(status) == syscall.ERROR_MORE_DATA:
			buf = make([]uint16, max(int(size)/2, len(buf))+1)
		case syscall.Errno(status) == syscall.ERROR_FILE_NOT_FOUND:
			return "", false, nil
		default:
			// A value of another type is one of these.
			return "", false, fmt.Errorf("winregistry: reading a value of %s: %w", key, syscall.Errno(status))
		}
	}
}

// pointers converts the path of a key and the name of a value to what Windows takes.
func pointers(key, value string) (path, name *uint16, err error) {
	if path, err = syscall.UTF16PtrFromString(key); err != nil {
		return nil, nil, fmt.Errorf("winregistry: the path of a key: %w", err)
	}
	if name, err = syscall.UTF16PtrFromString(value); err != nil {
		return nil, nil, fmt.Errorf("winregistry: the name of a value: %w", err)
	}
	return path, name, nil
}
