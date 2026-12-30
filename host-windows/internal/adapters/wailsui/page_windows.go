//go:build windows

package wailsui

import (
	"context"
	"io/fs"
	"log"
	"net/http"
	"net/url"
	"path"
	"strings"

	"github.com/wailsapp/wails/v3/pkg/application"
)

// contentPolicy only lets the page load what comes inside the program (ADR-0016).
const contentPolicy = "default-src 'none'; script-src 'self'; style-src 'self'; img-src 'self'; form-action 'none'; " +
	"base-uri 'none'; frame-ancestors 'none'"

// The types are fixed here because Go would take them from the registry of the computer.
var contentTypes = map[string]string{
	".html": "text/html; charset=utf-8",
	".css":  "text/css; charset=utf-8",
	".js":   "text/javascript; charset=utf-8",
}

// servePage serves the files of the page and nothing else.
func servePage(files fs.FS) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		header := w.Header()
		header.Set("Content-Security-Policy", contentPolicy)
		header.Set("Cache-Control", "no-store")
		name := strings.TrimPrefix(r.URL.Path, "/")
		if name == "" {
			name = "index.html"
		}
		kind, known := contentTypes[path.Ext(name)]
		content, err := fs.ReadFile(files, name)
		if !known || err != nil || r.Method != http.MethodGet {
			http.NotFound(w, r)
			return
		}
		header.Set("Content-Type", kind)
		header.Set("X-Content-Type-Options", "nosniff")
		if _, err := w.Write(content); err != nil {
			log.Printf("window: serve the page: %s", private(err.Error()))
		}
	})
}

// noTransport leaves the page without the calls of Wails to windows, dialogs, clipboard and the like: it only sends
// messages, which are checked, and receives scripts.
type noTransport struct{}

func (noTransport) Start(context.Context, *application.MessageProcessor) error { return nil }
func (noTransport) JSClient() []byte                                           { return nil }
func (noTransport) Stop() error                                                { return nil }

// deniedPermissions refuses the permissions of WebView2 one by one, past the kinds known today: one without a rule
// would be asked to the user, and a window without any rule is granted all of them.
func deniedPermissions() map[application.CoreWebView2PermissionKind]application.CoreWebView2PermissionState {
	denied := map[application.CoreWebView2PermissionKind]application.CoreWebView2PermissionState{}
	for kind := range application.CoreWebView2PermissionKind(32) {
		denied[kind] = application.CoreWebView2PermissionStateDeny
	}
	return denied
}

// background is the colour of the page (app.css), so that no other one shows before it draws.
func background(dark bool) application.RGBA {
	if dark {
		return application.NewRGB(0x0F, 0x12, 0x14)
	}
	return application.NewRGB(0xF6, 0xF7, 0xF8)
}

// rawMessage takes what a page sends. The window can be led to another address, which Wails can't refuse, so only the
// messages of the page of the program go on.
func (u *UI) rawMessage(source application.Window, message string, origin *application.OriginInfo) {
	if origin == nil || !fromProgram(origin.Origin) || !fromProgram(origin.TopOrigin) {
		return
	}
	id := source.ID()
	u.ask(func() { u.pageMessage(id, message) })
}

// fromProgram reports whether address is one that only servePage answers.
func fromProgram(address string) bool {
	parsed, err := url.Parse(address)
	return err == nil && parsed.Scheme == "http" && parsed.Host == "wails.localhost" && parsed.User == nil
}

// pageMessage hands over a message of the page of the window that exists now. The first one also tells that the page
// can draw: Wails holds scripts back until its own JavaScript, which the page doesn't load, says that it runs.
func (u *UI) pageMessage(id uint, message string) {
	w := u.win
	if w == nil || w.web.ID() != id {
		return
	}
	if !w.ready {
		w.ready = true
		w.web.HandleMessage("wails:runtime:ready")
		if w.script != "" {
			w.web.ExecJS(w.script)
		}
	}
	u.bound().PageMessage(message)
}
