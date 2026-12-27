package main

import (
	"context"
	"crypto/rand"
	"errors"
	"log"
	"os"
	"os/signal"
	"path/filepath"
	"syscall"

	"lazy-remote/host-windows/internal/adapters/messagebox"
	"lazy-remote/host-windows/internal/adapters/power"
	"lazy-remote/host-windows/internal/adapters/wailsui"
	"lazy-remote/host-windows/internal/adapters/winconsole"
	"lazy-remote/host-windows/internal/adapters/winregistry"
	"lazy-remote/host-windows/internal/authorized"
	"lazy-remote/host-windows/internal/icon"
	"lazy-remote/host-windows/internal/noticekeys"
	"lazy-remote/host-windows/internal/options"
	"lazy-remote/host-windows/internal/present"
	"lazy-remote/host-windows/internal/security"
	"lazy-remote/host-windows/internal/session"
	"lazy-remote/host-windows/internal/settings"
	"lazy-remote/host-windows/internal/startup"
	"lazy-remote/host-windows/internal/window"
	"lazy-remote/host-windows/internal/window/page"
)

// runWindow runs the host behind its window and the icon beside the clock (SPEC-014).
//
// The log stays on the error stream, which a program built with -H windowsgui does not have: what is written there is
// lost, without harm.
func runWindow(opts options.Options) int {
	// Before the window system, which would otherwise ask for the awareness of the DPI in its own way.
	if err := winconsole.EnableDPIAwareness(); err != nil {
		log.Printf("host: no per-monitor DPI awareness: %v", err)
	}
	localData, err := os.UserCacheDir() // %LOCALAPPDATA%
	if err != nil {
		messagebox.Show(appName, present.NoConfigFolder(err))
		return 1
	}
	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()
	end := newEnding(cancel)

	// A second start of the program ends inside New, before anything is read and any port is opened.
	ui, err := wailsui.New(wailsui.Config{
		Page:           page.Files,
		Icon:           icon.PNG,
		DataDir:        filepath.Join(localData, security.DirName, "WebView2"),
		OnSystemEnd:    end.finish,
		OnNoticesReady: removeSharedNoticeKey,
		OnFailure:      end.windowFailed,
	})
	if errors.Is(err, wailsui.ErrNoWebView2) {
		offerWebView2()
		return 1
	}
	if err != nil {
		messagebox.Show(appName, present.WindowStopped(err))
		return 1
	}
	end.ui = ui

	// Ctrl+C only reaches a program built without -H windowsgui and run from a terminal.
	interrupted := make(chan os.Signal, 1)
	signal.Notify(interrupted, os.Interrupt, syscall.SIGTERM)
	go func() {
		<-interrupted
		end.quit()
	}()

	code, reason := serveInWindow(ctx, opts, end)
	if reason != "" {
		// What the host opened is closed by now, and no icon is left.
		messagebox.Show(appName, reason)
	}
	return code
}

// serveInWindow opens the host, serves it and runs the window until the program ends. It returns the exit code and,
// when there is something to tell the user, what.
func serveInWindow(ctx context.Context, opts options.Options, end *ending) (code int, reason string) {
	executable, err := os.Executable()
	if err != nil {
		return 1, present.NoProgramFile(err)
	}

	// The capture only reports while the server runs, which is after there is a Controller.
	var controller *window.Controller
	compatible := false
	h, failure := openHost(ctx, opts, captureReport{
		unavailable: func(err error) {
			log.Printf("host: capturing the slower way, without DXGI: %v", err)
			compatible = true
		},
		slower: func(err error) {
			log.Printf("host: capturing the slower way: %v", err)
			controller.SetCompatibleCapture(true)
		},
		restored: func() { controller.SetCompatibleCapture(false) },
	})
	if failure != nil {
		return failure.code, failure.text
	}

	store, chosen, err := settings.Open(h.configDir)
	if err != nil {
		log.Print(err) // the options are those of the factory, which ask for the PIN in every session
	}
	openList := func() *authorized.List {
		// There is always a list: one that could not be read holds nobody, and the window says so.
		phones, err := authorized.Open(h.configDir)
		if err != nil {
			// The error has the path of the file, with the name of the user: only -terminal tells it.
			log.Print("host: the authorized phones cannot be read")
		}
		return phones
	}
	// With a PIN in every session the list of authorized phones is neither read nor written. Otherwise the sessions and
	// the window share it: a removal that could not be written would be forgotten by a list read again (RULE-001).
	var phones *authorized.List
	var choices []session.Option
	if !chosen.PINEverySession {
		phones = openList()
		choices = append(choices, session.PINOnce(phones))
	}

	controller = window.New(window.Config{
		Clock:    h.clock,
		Shell:    endingShell{Shell: end.ui, quit: end.quit},
		Settings: store,
		Initial:  chosen,
		Phones:   phones,
		OpenList: openList,
		Startup: startup.New(winregistry.NewRunEntry(winregistry.RunPath, winregistry.RunName), executable,
			opts.StartupArgs()),
		Awake:             power.New(),
		Addresses:         h.addresses,
		Port:              opts.Port,
		SearchUnavailable: !h.searching,
		RunID:             rand.Text(), // the notices of earlier runs stay in Windows
		Hidden:            opts.Tray,
	})
	if compatible {
		controller.SetCompatibleCapture(true)
	}
	if failure := h.start(controller, controller.SetViewing, choices...); failure != nil {
		h.close()
		return failure.code, failure.text
	}

	// From here on the end of the program closes the host, also if the window system panics.
	end.host = h
	defer end.finish()
	go end.serve(ctx, controller.SetAddresses)
	end.ui.Bind(controller)
	go end.control(ctx, controller, h.sessions)
	if err := end.ui.Run(); err != nil {
		end.fail(present.WindowStopped(err))
	}
	select {
	case reason = <-end.problem:
		return 1, reason
	default:
		return 0, ""
	}
}

// offerWebView2 tells that the WebView2 is missing and, on "Sim", opens the page of Microsoft. Nothing is installed.
func offerWebView2() {
	if !messagebox.Ask(appName, present.MissingWebView2) {
		return
	}
	if err := messagebox.OpenPage(present.WebView2Page); err != nil {
		log.Printf("host: opening the page of the WebView2: %v", err)
	}
}

// removeSharedNoticeKey takes back the key that the library of the notices writes under a name that other programs use
// too (ADR-0016).
func removeSharedNoticeKey() {
	executable, err := os.Executable()
	if err == nil {
		err = noticekeys.Remove(winregistry.Keys{}, executable)
	}
	if err != nil {
		log.Printf("host: %v", err)
	}
}
