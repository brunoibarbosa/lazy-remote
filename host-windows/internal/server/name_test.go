package server

import (
	"crypto/tls"
	"strings"
	"testing"

	"lazy-remote/host-windows/internal/protocol"
	"lazy-remote/host-windows/internal/session"
)

// SPEC-012 AC-9: every SessionAccepted tells the name of the computer, after the PIN, on the way back and to an
// authorized phone.
func TestEverySessionAcceptedTellsTheComputerName(t *testing.T) {
	cert := phoneCertificate(t)
	h := newTLSHost(t, true)
	h.srv.cfg.ComputerName = "DESKTOP-SALA"

	p := h.dial(&cert)
	accepted := p.authenticate(h.pair("Celular"))
	if accepted.ComputerName != "DESKTOP-SALA" {
		t.Fatalf("after the PIN: %q", accepted.ComputerName)
	}
	_ = p.conn.(*tls.Conn).NetConn().Close()
	p.waitDone()
	waitForState(t, h.sessions, session.AwaitingReconnect)
	back := h.dial(&cert)
	if again := back.authenticate(protocol.ResumeRequest{Token: accepted.Token}); again.ComputerName != "DESKTOP-SALA" {
		t.Fatalf("on the way back: %q", again.ComputerName)
	}
	h.end(back)
	if next := h.dial(&cert).authenticate(protocol.AuthorizedRequest{}); next.ComputerName != "DESKTOP-SALA" {
		t.Fatalf("to an authorized phone: %q", next.ComputerName)
	}
}

// SPEC-012 AC-9: the name is cut at 64 bytes without splitting a character. One that could not be sent at all would
// keep the phone from getting SessionAccepted.
func TestComputerNameIsCutToFit(t *testing.T) {
	for _, tc := range []struct{ name, want string }{
		{"", ""},
		{"NOTEBOOK", "NOTEBOOK"},
		{strings.Repeat("a", 64), strings.Repeat("a", 64)},
		{strings.Repeat("a", 65), strings.Repeat("a", 64)},
		{strings.Repeat("a", 63) + "é", strings.Repeat("a", 63)},
		{strings.Repeat("é", 33), strings.Repeat("é", 32)},
		{strings.Repeat("a", 61) + "😀", strings.Repeat("a", 61)},
		{"PC\xed\xa0\x80", "PC"}, // a lone surrogate, as UTF16ToString writes it
	} {
		if got := cutName(tc.name); got != tc.want {
			t.Errorf("cutName(%q) = %q, want %q", tc.name, got, tc.want)
		}
	}

	h := newHost(t)
	cfg := h.srv.cfg
	cfg.ComputerName = strings.Repeat("é", 40)
	srv, err := New(cfg)
	if err != nil {
		t.Fatalf("server.New: %v", err)
	}
	if got := connect(t, srv).authenticate(h.pin).ComputerName; got != strings.Repeat("é", 32) {
		t.Fatalf("SessionAccepted tells %q", got)
	}
}
