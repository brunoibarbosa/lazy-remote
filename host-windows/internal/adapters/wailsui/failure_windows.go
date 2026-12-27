//go:build windows

package wailsui

import (
	"bytes"
	"errors"
	"fmt"
	"io"
	"log"
	"os"
	"regexp"
	"runtime"
	"strings"

	"github.com/wailsapp/wails/v3/pkg/application"
)

// Wails and WebView2 end the process after the failures they can't go on after. Before that the program is told,
// through Config.OnFailure. A failure shows in one of four ways: Wails hands a FatalError to handleError; WebView2
// hands its error to handleError, from its errorCallback; when WebView2 fails to start it only writes to the log, which
// webviewWatch sees; and Wails hands the panics it recovers to handlePanic.

// handleError logs what Wails reports, and takes note of the failures after which Wails ends the process.
func (u *UI) handleError(err error) {
	var fatal *application.FatalError
	// WebView2 reports its own fatal failures as ordinary errors, and ends the process right after.
	ends := errors.As(err, &fatal) || calledBy("edge.(*Chromium).errorCallback")
	if fatal != nil && fatal.Unwrap() != nil {
		err = fatal.Unwrap() // without the banner of Wails
	}
	message := private(err.Error())
	log.Printf("window: %s", message)
	if ends {
		u.fail(errors.New(message))
	}
}

// webviewWatch stands between the log and where it goes. When WebView2 fails to start, Wails 3.2.0 has already lost the
// handler of the program: the package that talks to WebView2 puts its own back, writes the failure to the log, with a
// stack that names the folders of whoever built the program, and ends the process. A panic in that write keeps it from
// ending at once: Wails recovers it and hands it to handlePanic.
type webviewWatch struct{ next io.Writer }

// webviewFailure is what that panic carries.
type webviewFailure struct{ message string }

func (f webviewFailure) Error() string { return f.message }

func (w webviewWatch) Write(line []byte) (int, error) {
	_, message, found := bytes.Cut(line, []byte("[WebView2 Error] "))
	if found && calledBy("edge.globalErrorHandler") {
		panic(webviewFailure{"WebView2 failed: " + private(string(bytes.TrimSpace(message)))})
	}
	return w.next.Write(line)
}

// handlePanic takes the place of the handler of Wails for the panics it recovers, in its own code and in what it calls.
// They end the process, as they would outside Wails: what panicked is left half done, and a program that lost its window
// or its icon that way could not be closed.
func (u *UI) handlePanic(details *application.PanicDetails) {
	var failure webviewFailure
	if errors.As(details.Error, &failure) {
		log.Printf("window: %s", failure.message)
		u.fail(failure)
	} else {
		message := private(fmt.Sprint(details.Error))
		log.Printf("window: panic: %s\n%s", message, private(details.StackTrace))
		u.fail(errors.New(message))
	}
	os.Exit(1)
}

// fail tells the program of a failure that ends the process, once. Another failure waits for the first one to be told,
// unless it comes from within the telling, where waiting would hang the process.
func (u *UI) fail(err error) {
	if !calledBy("wailsui.(*UI).tellFailure") {
		u.failure.Do(func() { u.tellFailure(err) })
	}
}

func (u *UI) tellFailure(err error) {
	u.stop() // the main thread may never answer again
	if hwnd := u.shownWindow.Load(); hwnd != 0 {
		hideWithoutWaiting(hwnd)
	}
	// Removed now, or it would stay beside the clock as a ghost. Away from the main thread, which may never answer again,
	// only this removal is certain: Windows keeps the hidden window behind the icon, which goes with the process.
	if icon := u.shownIcon.Load(); icon != nil {
		icon.Destroy()
	}
	if u.config.OnFailure != nil {
		u.config.OnFailure(err)
	}
}

// calledBy reports whether a function whose name ends in suffix is among the callers.
func calledBy(suffix string) bool {
	counters := make([]uintptr, 128)
	frames := runtime.CallersFrames(counters[:runtime.Callers(2, counters)])
	for {
		frame, more := frames.Next()
		if strings.HasSuffix(frame.Function, suffix) {
			return true
		}
		if !more {
			return false
		}
	}
}

var userFolder = regexp.MustCompile(`(?i)[a-z]:[\\/]+users[\\/]+[^\\/:*?"<>|\r\n]+`)

// private takes the folder of the user, which names the person, out of a message of Wails.
func private(message string) string {
	return userFolder.ReplaceAllString(message, "%USERPROFILE%")
}

// wailsLog sends the warnings and errors of the logger of Wails to the log of the program.
type wailsLog struct{}

func (wailsLog) Write(line []byte) (int, error) {
	log.Printf("window: %s", private(strings.TrimSpace(string(line))))
	return len(line), nil
}
