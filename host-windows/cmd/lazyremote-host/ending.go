package main

import (
	"context"
	"log"
	"net/netip"
	"os"
	"sync"
	"time"

	"lazy-remote/host-windows/internal/adapters/messagebox"
	"lazy-remote/host-windows/internal/adapters/wailsui"
	"lazy-remote/host-windows/internal/present"
	"lazy-remote/host-windows/internal/window"
)

// endLimit is how long the end of the program may take, whatever hangs (SPEC-014 AC-5).
const endLimit = time.Second

// ending is the one way out of the program with a window, whatever asks for it: the Controller, Windows, the server,
// the window system or Ctrl+C (SPEC-014, "Abrir e fechar"). The session ends, the port, the encoder and the capture
// close, the Controller lets the computer sleep again, and the process goes.
type ending struct {
	// cancel ends the life of the host: the server, which ends the session with Close(host_shutdown), the search
	// and the Controller.
	cancel context.CancelFunc

	// ui is set before anything can ask the program to end, and host before the server and the Controller run.
	ui   *wailsui.UI
	host *host

	// served and controlled are closed when the server and the Controller have ended.
	served, controlled chan struct{}

	// problem holds what first stopped the program on its own, to tell the user once no icon is left.
	problem chan string

	watchdog, finished sync.Once
}

// newEnding returns the way out of a program whose life ends with cancel.
func newEnding(cancel context.CancelFunc) *ending {
	return &ending{cancel: cancel, served: make(chan struct{}), controlled: make(chan struct{}),
		problem: make(chan string, 1)}
}

// serve runs the server until the end of the program. A server that stops before that ends the program.
func (e *ending) serve(ctx context.Context, addresses func([]netip.Addr)) {
	defer close(e.served)
	if err := e.host.serve(ctx, addresses); err != nil {
		e.fail(present.ServerStopped(err))
	}
}

// control runs the Controller until the end of the program. Without it nothing would show a session, so a panic in it
// ends the program, and the session with it.
func (e *ending) control(ctx context.Context, controller *window.Controller, sessions window.Sessions) {
	defer close(e.controlled)
	defer func() {
		if cause := recover(); cause != nil {
			log.Printf("host: the Controller failed: %v", cause)
			e.fail(present.WindowStopped(cause))
		}
	}()
	controller.Run(ctx, sessions)
}

// quit is the end that was asked for. The process goes after endLimit even if something keeps it from ending in order.
func (e *ending) quit() {
	e.watchdog.Do(func() { time.AfterFunc(endLimit, func() { os.Exit(0) }) })
	e.cancel()
	e.ui.Quit()
}

// fail is the end of a program that cannot go on: the session ends at once, and the window and the icon go, so that
// the user can be told why.
func (e *ending) fail(reason string) {
	select {
	case e.problem <- reason:
	default:
	}
	e.cancel()
	e.ui.Quit()
}

// finish ends the session, closes the port, the encoder and the capture and waits for the Controller, in that order,
// and returns once that is done or after endLimit. It is what Windows waits for when it shuts down.
func (e *ending) finish() {
	e.finished.Do(func() {
		done := make(chan struct{})
		go func() {
			defer close(done)
			e.cancel()
			<-e.served
			e.host.close()
			<-e.controlled
		}()
		select {
		case <-done:
		case <-time.After(endLimit):
		}
	})
}

// windowFailed is told of a failure of the window after which nothing can be shown any more: the session ends first,
// then the user reads why, and the process goes. The library would end it as well, but a program left without window
// and icon could not be closed.
func (e *ending) windowFailed(err error) {
	e.finish()
	messagebox.Show(appName, present.WindowStopped(err))
	os.Exit(1)
}

// endingShell is the window system as the Controller sees it: its Quit ends the whole program.
type endingShell struct {
	window.Shell
	quit func()
}

// Quit implements window.Shell.
func (s endingShell) Quit() { s.quit() }
