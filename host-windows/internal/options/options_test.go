package options

import (
	"errors"
	"flag"
	"slices"
	"strings"
	"testing"
)

// SPEC-011 AC-1: without the option or with -pin session the PIN is asked in every session; -pin once asks it only the
// first time. SPEC-014 AC-24: in the terminal the option is as before.
func TestPINOption(t *testing.T) {
	for name, tc := range map[string]struct {
		args []string
		want PINMode
	}{
		"absent":          {nil, PINSession},
		"session":         {[]string{"-pin", "session"}, PINSession},
		"session with =":  {[]string{"-pin=session"}, PINSession},
		"once":            {[]string{"-pin", "once"}, PINOnce},
		"once, two dash":  {[]string{"--pin=once"}, PINOnce},
		"the last counts": {[]string{"-pin", "once", "-pin", "session"}, PINSession},
	} {
		var out strings.Builder
		opts, err := Parse("lazyremote-host", append([]string{"-terminal"}, tc.args...), &out)
		if err != nil || opts.PIN != tc.want || out.Len() != 0 {
			t.Errorf("%s: PIN = %q, err = %v, output %q; want %q", name, opts.PIN, err, out.String(), tc.want)
		}
	}
}

// SPEC-011 AC-1: any other value stops the host and shows the two accepted ones.
func TestUnknownPINValueStopsTheHost(t *testing.T) {
	for value, want := range map[string]string{
		"x":       `Valor inválido em -pin: "x" (use session ou once).`,
		"ONCE":    `Valor inválido em -pin: "ONCE" (use session ou once).`,
		"":        `Valor inválido em -pin: "" (use session ou once).`,
		"once ":   `Valor inválido em -pin: "once " (use session ou once).`,
		"sessão":  `Valor inválido em -pin: "sessão" (use session ou once).`,
		"\x1b[2J": `Valor inválido em -pin: "\x1b[2J" (use session ou once).`,
	} {
		var out strings.Builder
		_, err := Parse("lazyremote-host", []string{"-terminal", "-pin=" + value}, &out)
		if err == nil || errors.Is(err, flag.ErrHelp) {
			t.Errorf("-pin=%q: err = %v, want an error", value, err)
		}
		if out.String() != want+"\n" {
			t.Errorf("-pin=%q: output %q, want %q", value, out.String(), want+"\n")
		}
	}
}

// The port and the codec keep their defaults, limits and messages.
func TestPortAndCodec(t *testing.T) {
	opts, err := Parse("lazyremote-host", nil, &strings.Builder{})
	if err != nil || opts.Port != 47321 || opts.Codec != "jpeg" {
		t.Fatalf("defaults = %+v, %v", opts, err)
	}
	opts, err = Parse("lazyremote-host", []string{"-port", "5000", "-codec", "h264"}, &strings.Builder{})
	if err != nil || opts.Port != 5000 || opts.Codec != "h264" {
		t.Fatalf("options = %+v, %v", opts, err)
	}
	for _, port := range []string{"0", "65536"} {
		var out strings.Builder
		_, err := Parse("lazyremote-host", []string{"-port", port}, &out)
		want := "Porta inválida: " + port + " (use um valor entre 1 e 65535).\n"
		if err == nil || out.String() != want {
			t.Errorf("-port %s: err = %v, output %q; want %q", port, err, out.String(), want)
		}
	}
}

func TestHelpAndUnknownOptions(t *testing.T) {
	var out strings.Builder
	if _, err := Parse("lazyremote-host", []string{"-h"}, &out); !errors.Is(err, flag.ErrHelp) {
		t.Fatalf("-h: err = %v, want flag.ErrHelp", err)
	}
	for _, want := range []string{"Usage of lazyremote-host:", "-pin", "-port", "-codec", "-terminal", "-tray"} {
		if !strings.Contains(out.String(), want) {
			t.Errorf("help lacks %q:\n%s", want, out.String())
		}
	}
	out.Reset()
	_, err := Parse("lazyremote-host", []string{"-nope"}, &out)
	if err == nil || errors.Is(err, flag.ErrHelp) || !strings.Contains(out.String(), "-nope") {
		t.Fatalf("-nope: err = %v, output %q", err, out.String())
	}
}

// SPEC-014 AC-24: -pin without -terminal stops the host and says what to do, also with the default value written by
// hand, and also with a value that no mode has.
func TestPINNeedsTerminal(t *testing.T) {
	const want = "A opção -pin só vale com -terminal. Na janela, use a chave Pedir o PIN em toda sessão.\n"
	for _, args := range [][]string{
		{"-pin", "session"},
		{"-pin=session"},
		{"--pin=once"},
		{"-pin", "x"},
		{"-pin="},
		{"-tray", "-pin", "once"},
		{"-terminal=false", "-pin", "once"},
		{"-port", "5000", "-pin", "session", "%1", "-Embedding"},
	} {
		var out strings.Builder
		_, err := Parse("lazyremote-host", args, &out)
		if err == nil || errors.Is(err, flag.ErrHelp) || out.String() != want {
			t.Errorf("%q: err = %v, output %q; want %q", args, err, out.String(), want)
		}
	}
	opts, err := Parse("lazyremote-host", []string{"-pin", "once", "-terminal"}, &strings.Builder{})
	if err != nil || opts.PIN != PINOnce || !opts.Terminal {
		t.Errorf("-terminal after -pin: %+v, %v", opts, err)
	}
}

// SPEC-014 AC-9 and AC-24: -terminal and -tray are off unless written, and -tray takes nothing from the terminal.
func TestTerminalAndTray(t *testing.T) {
	for name, tc := range map[string]struct {
		args           []string
		terminal, tray bool
	}{
		"neither":  {nil, false, false},
		"terminal": {[]string{"-terminal"}, true, false},
		"tray":     {[]string{"-tray"}, false, true},
		"both":     {[]string{"-tray", "-terminal", "-pin", "once", "-port", "5000"}, true, true},
	} {
		var out strings.Builder
		opts, err := Parse("lazyremote-host", tc.args, &out)
		if err != nil || opts.Terminal != tc.terminal || opts.Tray != tc.tray || out.Len() != 0 {
			t.Errorf("%s: %+v, %v, output %q", name, opts, err, out.String())
		}
	}
}

// SPEC-014 AC-16: what Windows adds to the command line when an old notice opens the program is ignored, wherever it
// is, and the other options still count.
func TestWhatWindowsAddsIsIgnored(t *testing.T) {
	for _, args := range [][]string{
		{"-Embedding"},
		{"%1", "-Embedding"},
		{"-embedding", "%1"},
		{"/Embedding"},
		{"/EMBEDDING", "%1"},
	} {
		var out strings.Builder
		opts, err := Parse("lazyremote-host", args, &out)
		plain, _ := Parse("lazyremote-host", nil, &strings.Builder{})
		if err != nil || opts != plain || out.Len() != 0 {
			t.Errorf("%q: %+v, %v, output %q; want %+v", args, opts, err, out.String(), plain)
		}
	}

	// The package flag stops at the first argument that is not an option: none of these may hide what follows.
	args := []string{"%1", "-port", "5000", "/Embedding", "-codec", "h264", "-Embedding", "-tray"}
	before := slices.Clone(args)
	opts, err := Parse("lazyremote-host", args, &strings.Builder{})
	if err != nil || opts.Port != 5000 || opts.Codec != "h264" || !opts.Tray {
		t.Errorf("%q: %+v, %v", before, opts, err)
	}
	if !slices.Equal(args, before) {
		t.Errorf("the arguments of the caller changed to %q", args)
	}

	if _, err := Parse("lazyremote-host", []string{"-Embeddings"}, &strings.Builder{}); err == nil {
		t.Error("-Embeddings is taken as what Windows adds")
	}
}

// SPEC-014 AC-9: the entry that opens the program with Windows takes -tray, and -port and -codec only when they were
// written this time, also with their default values.
func TestStartupArgs(t *testing.T) {
	for name, tc := range map[string]struct {
		args []string
		want []string
	}{
		"nothing written": {nil, []string{"-tray"}},
		"tray written":    {[]string{"-tray"}, []string{"-tray"}},
		"port":            {[]string{"-port", "5000"}, []string{"-tray", "-port", "5000"}},
		"default port":    {[]string{"-port=47321"}, []string{"-tray", "-port", "47321"}},
		"codec":           {[]string{"--codec=h264"}, []string{"-tray", "-codec", "h264"}},
		"default codec":   {[]string{"-codec", "jpeg"}, []string{"-tray", "-codec", "jpeg"}},
		"both": {[]string{"-codec", "h264", "-port", "5000"},
			[]string{"-tray", "-port", "5000", "-codec", "h264"}},
		"the last counts":  {[]string{"-port", "1", "-port", "65535"}, []string{"-tray", "-port", "65535"}},
		"old notice":       {[]string{"%1", "-Embedding"}, []string{"-tray"}},
		"other way to say": {[]string{"-port", "0x10"}, []string{"-tray", "-port", "16"}},
	} {
		opts, err := Parse("lazyremote-host", tc.args, &strings.Builder{})
		got := opts.StartupArgs()
		if err != nil || !slices.Equal(got, tc.want) {
			t.Errorf("%s: %q, %v; want %q", name, got, err, tc.want)
			continue
		}
		// The next sign in reads them back to the same choices.
		again, err := Parse("lazyremote-host", got, &strings.Builder{})
		if err != nil || !again.Tray || again.Port != opts.Port || again.Codec != opts.Codec ||
			!slices.Equal(again.StartupArgs(), got) {
			t.Errorf("%s: %q read back as %+v, %v", name, got, again, err)
		}
	}
}
