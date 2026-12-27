// Command lazyremote-host is the Windows host executable entry point for Lazy Remote. It composes the portable core
// with platform adapters (never imported by automated tests) and runs it behind a window and an icon beside the clock
// or, with -terminal, in a terminal (docs/specs/SPEC-014-windows-window.md).
package main

import (
	"errors"
	"flag"
	"os"
	"strings"

	"lazy-remote/host-windows/internal/adapters/messagebox"
	"lazy-remote/host-windows/internal/options"
)

// The executable takes its icon and its name from rsrc_windows_amd64.syso, which go build links into it. "go generate"
// in this folder writes the file again, after one of them changes.
//
//go:generate go run ../generate-resources

// appName is the title of the messages of Windows and of the terminal of the host.
const appName = "Lazy Remote"

func main() {
	os.Exit(run())
}

// run reads the command line and runs the host in the way it asks for.
func run() int {
	// A program built with -H windowsgui has nowhere to write, so the help and what is wrong with the command line are
	// told in a message of Windows, also with -terminal.
	var usage strings.Builder
	opts, err := options.Parse(os.Args[0], os.Args[1:], &usage)
	if err != nil {
		messagebox.Show(appName, strings.TrimSpace(usage.String()))
		if errors.Is(err, flag.ErrHelp) {
			return 0
		}
		return 2
	}
	if opts.Terminal {
		return runTerminal(opts)
	}
	return runWindow(opts)
}
