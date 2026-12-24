package options

import (
	"errors"
	"flag"
	"strings"
	"testing"
)

// SPEC-011 AC-1: without the option or with -pin session the PIN is asked in every session; -pin once asks it only the
// first time.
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
		opts, err := Parse("lazyremote-host", tc.args, &out)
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
		_, err := Parse("lazyremote-host", []string{"-pin=" + value}, &out)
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
	for _, want := range []string{"Usage of lazyremote-host:", "-pin", "-port", "-codec"} {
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
