// Package page holds the page that the window of the host shows, as the screens approved for it
// (docs/specs/SPEC-014-windows-window.md). The page draws the view of package window and sends back its commands; it
// loads nothing but these files (ADR-0016).
package page

import "embed"

// Files are index.html, at the root, and everything it loads.
//
//go:embed index.html app.css app.js
var Files embed.FS
