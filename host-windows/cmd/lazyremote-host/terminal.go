package main

import (
	"context"
	"fmt"
	"log"
	"os"
	"time"

	"lazy-remote/host-windows/internal/adapters/display"
	"lazy-remote/host-windows/internal/adapters/messagebox"
	"lazy-remote/host-windows/internal/adapters/winconsole"
	"lazy-remote/host-windows/internal/authorized"
	"lazy-remote/host-windows/internal/console"
	"lazy-remote/host-windows/internal/options"
	"lazy-remote/host-windows/internal/present"
	"lazy-remote/host-windows/internal/security"
	"lazy-remote/host-windows/internal/session"
	"lazy-remote/host-windows/internal/video"
)

// runTerminal runs the host in a terminal of its own, for diagnosis (SPEC-014, "Opções da linha de comando"). It reads
// nothing of what the window keeps, and touches neither the library of the window, the registry nor the WebView2.
func runTerminal(opts options.Options) int {
	// The terminal comes first: a program built with -H windowsgui has nowhere to write before it.
	if err := winconsole.Open(appName); err != nil {
		messagebox.Show(appName, present.NoTerminal(err))
		return 1
	}
	// Ctrl+C and closing the terminal end in order, also while the host is still opening.
	ctx, finished := winconsole.NotifyEnd(context.Background())
	defer finished()

	code, reason := serveInTerminal(ctx, opts)
	if reason != "" {
		// What the host opened is closed by now; the reason stays in sight until a key.
		fmt.Fprintln(os.Stderr, reason)
		fmt.Fprintln(os.Stderr, present.PressKeyToClose)
		winconsole.WaitKey()
	}
	return code
}

// serveInTerminal serves until ctx is done and returns the exit code. When the host cannot start, or stops on its own, it
// also returns why.
func serveInTerminal(ctx context.Context, opts options.Options) (code int, reason string) {
	if err := winconsole.EnableDPIAwareness(); err != nil {
		fmt.Fprintf(os.Stderr, "Aviso: sem suporte a DPI por monitor; com escala diferente de 100%% o toque pode "+
			"errar o alvo. %v\n", err)
	}

	h, failure := openHost(ctx, opts, captureReport{
		unavailable: func(err error) {
			fmt.Fprintf(os.Stderr, "Captura em modo compatível (mais lento): DXGI indisponível (%v).\n", err)
		},
		slower: func(err error) {
			fmt.Fprintf(os.Stderr, "Captura em modo compatível (mais lento): %v\n", err)
		},
	})
	if failure != nil {
		return failure.code, failure.text
	}
	defer h.close()

	codec := "JPEG"
	if opts.Codec == "h264" {
		codec = "H.264"
	}
	terminal := console.New(os.Stdout, console.Info{
		Addresses:         h.addresses,
		Port:              opts.Port,
		SearchUnavailable: !h.searching,
		Fingerprint:       security.Fingerprint(h.cert),
		Video:             func() string { return describeVideo(h.displays, codec) },
		WindowSize:        winconsole.WindowSize,
	})
	// With a PIN in every session the list of authorized phones is neither read nor written.
	var choices []session.Option
	if opts.PIN == options.PINOnce {
		// There is always a list: one that could not be read holds nobody, and the terminal says so.
		phones, err := authorized.Open(h.configDir)
		if err != nil {
			log.Print(err)
		}
		choices = append(choices, session.PINOnce(phones))
	}
	if failure := h.start(terminal, nil, choices...); failure != nil {
		return failure.code, failure.text
	}

	restore := winconsole.Setup()
	defer restore()

	drawing, stopDrawing := context.WithCancel(ctx)
	defer stopDrawing()
	drawn := make(chan struct{})
	go func() {
		defer close(drawn)
		terminal.Run(drawing, h.clock, h.sessions.Snapshot)
		terminal.Closing()
	}()
	go terminal.ReadCommands(winconsole.Keys(), h.sessions)
	err := h.serve(ctx, terminal.SetAddresses)
	// A server that stops on its own leaves ctx as it was, and nothing may be drawn over the reason.
	stopDrawing()
	// A console frozen by a text selection must not hold the process.
	select {
	case <-drawn:
	case <-time.After(50 * time.Millisecond):
	}
	if err != nil {
		return 1, present.ServerStopped(err)
	}
	return 0, ""
}

// describeVideo is what the terminal says of the video of a session, like "JPEG 1920×1080 (2 telas)".
func describeVideo(displays *display.Source, codec string) string {
	layout, err := displays.Layout()
	if err != nil {
		return codec
	}
	w, h, err := video.ComputeFrameSize(layout.Virtual.W, layout.Virtual.H)
	if err != nil {
		return codec
	}
	if len(layout.Monitors) > 1 {
		return fmt.Sprintf("%s %d×%d (%d telas)", codec, w, h, len(layout.Monitors))
	}
	return fmt.Sprintf("%s %d×%d", codec, w, h)
}
