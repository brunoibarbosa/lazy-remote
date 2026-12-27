// Package settings keeps the options of the window between runs of the host
// (docs/specs/SPEC-014-windows-window.md, "O que o programa guarda").
package settings

// Settings are the options of the window and what the program noted for itself.
type Settings struct {
	// PINEverySession asks for a PIN in every session. Without it, a phone needs one only the first time.
	PINEverySession bool

	// NotifyConnection shows a notice of Windows when a phone connects.
	NotifyConnection bool

	// KeepAwake keeps the computer awake during a session.
	KeepAwake bool

	// CloseNoticeShown records that the user was told, once, that closing the window doesn't end the program.
	CloseNoticeShown bool
}
