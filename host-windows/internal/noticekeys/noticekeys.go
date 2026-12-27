// Package noticekeys removes the key that the library of the notices of Windows writes for this program and shares with
// every other program that uses it: whoever writes it first keeps it, and a notice of another program could then open
// Lazy Remote (docs/knowledge/research/RES-010-windows-window-toolkit.md, "Avisos do Windows"; ADR-0016).
package noticekeys

import "fmt"

// sharedKey is the key under the current user. Its default value is the path of the program that wrote it.
const sharedKey = `Software\Classes\CLSID\{0F82E845-CB89-4039-BDBF-67CA33254C76}\LocalServer32`

// Registry is what the removal needs of the registry of the current user.
type Registry interface {
	// DefaultValue reads the default value of the key; found is false when there is no key or no value.
	DefaultValue(key string) (value string, found bool, err error)

	// DeleteKey removes the key.
	DeleteKey(key string) error
}

// Remove deletes the shared key only if its value is exactly the path of executable, quoted or not. A key of another
// program is never touched.
func Remove(registry Registry, executable string) error {
	value, found, err := registry.DefaultValue(sharedKey)
	if err != nil {
		return fmt.Errorf("noticekeys: reading the shared key: %w", err)
	}
	if !found || value != executable && value != `"`+executable+`"` {
		return nil
	}
	if err := registry.DeleteKey(sharedKey); err != nil {
		return fmt.Errorf("noticekeys: deleting the shared key: %w", err)
	}
	return nil
}
