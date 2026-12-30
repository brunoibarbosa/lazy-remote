package server

import (
	"crypto/tls"
	"errors"
	"net"
	"testing"
	"time"

	"lazy-remote/host-windows/internal/pairing"
	"lazy-remote/host-windows/internal/protocol"
	"lazy-remote/host-windows/internal/session"
)

// cutAfterWrite closes the link as soon as the phone sent what it had to send, before the computer answers.
type cutAfterWrite struct{ net.Conn }

func (c cutAfterWrite) Write(p []byte) (int, error) {
	n, err := c.Conn.Write(p)
	_ = c.Conn.Close()
	return n, err
}

// The ways a phone drops a connection it does not use: during TLS or right after it, without a frame of the protocol.
const (
	dropBeforeTLS       = "before TLS"
	dropInTheHello      = "in the middle of the first TLS message"
	dropBeforeTheAnswer = "before the computer answers"
	dropBeforeItsKey    = "after the computer answers, before the phone does"
	dropRefusing        = "refusing the computer"
	dropWithAFarewell   = "after TLS, with its farewell"
	dropCutAfterTLS     = "after TLS, cut"
)

var drops = []string{dropBeforeTLS, dropInTheHello, dropBeforeTheAnswer, dropBeforeItsKey, dropRefusing,
	dropWithAFarewell, dropCutAfterTLS}

// drop connects with cert, or none, drops the connection in that way and returns once the host is done with it.
func drop(t *testing.T, h tlsHost, cert *tls.Certificate, way string) {
	t.Helper()
	var raw net.Conn
	answered := false // the computer answered, and the phone dropped the connection because of what it saw
	client, raw, done := h.open(cert, func(config *tls.Config) {
		switch way {
		case dropBeforeItsKey:
			config.GetClientCertificate = func(*tls.CertificateRequestInfo) (*tls.Certificate, error) {
				answered = true
				_ = raw.Close()
				return &tls.Certificate{}, nil
			}
		case dropRefusing:
			config.VerifyConnection = func(tls.ConnectionState) error {
				answered = true
				// From here on both ends can be writing to the pipe, and would wait forever.
				_ = raw.SetDeadline(time.Now().Add(100 * time.Millisecond))
				return errors.New("another computer")
			}
		}
	})
	_ = raw.SetDeadline(time.Now().Add(2 * time.Second))

	switch way {
	case dropBeforeTLS:
	case dropInTheHello:
		// A TLS record of 128 bytes, of which only one is sent.
		if _, err := raw.Write([]byte{0x16, 0x03, 0x01, 0x00, 0x80, 0x01}); err != nil {
			t.Fatalf("%s: %v", way, err)
		}
	case dropBeforeTheAnswer:
		config := &tls.Config{InsecureSkipVerify: true, MinVersion: tls.VersionTLS13}
		if err := tls.Client(cutAfterWrite{raw}, config).Handshake(); err == nil {
			t.Fatalf("%s: TLS completed", way)
		}
	case dropBeforeItsKey, dropRefusing:
		if err := client.Handshake(); err == nil || !answered {
			t.Fatalf("%s: TLS ended with %v, and the computer answered: %t", way, err, answered)
		}
	case dropWithAFarewell, dropCutAfterTLS:
		if err := client.Handshake(); err != nil {
			t.Fatalf("%s: TLS handshake: %v", way, err)
		}
		if way == dropWithAFarewell {
			_ = client.Close()
		}
	}
	_ = raw.Close()
	(&peer{t: t, done: done}).waitDone()
}

// SPEC-001, "Casos-limite", and SPEC-012 AC-12: the phone opens several connections at once and drops those it does not
// use. None of them spends the PIN, counts against the IP, takes the session or leaves a record.
func TestConnectionsThePhoneDropsCostNothing(t *testing.T) {
	logged := captureLog(t)
	cert := phoneCertificate(t)
	h := newTLSHost(t, true)

	// One failure short of the lockout, which one more, had any connection counted, would start.
	wrong := h.pair("Celular")
	wrong.PIN[0] = '0' + (wrong.PIN[0]-'0'+1)%10
	for range pairing.LockoutThreshold - 1 {
		h.refused(&cert, wrong, protocol.AuthRejectPINInvalid)
	}
	shown := h.pair("Celular")

	dropAll := func(want session.State) {
		t.Helper()
		for _, way := range drops {
			for _, c := range []*tls.Certificate{&cert, nil} {
				drop(t, h, c, way)
				if got := h.sessions.State(); got != want {
					t.Fatalf("after a connection dropped %s: %s", way, got)
				}
			}
		}
	}
	dropAll(session.Waiting)
	if h.pair("Celular") != shown {
		t.Fatal("the PIN changed")
	}

	// Refused if the PIN was spent, the IP locked out or the session taken.
	p := h.dial(&cert)
	p.authenticate(shown)
	listed := h.listFile()

	dropAll(session.Active)
	p.send(protocol.ReleaseAll{Seq: 1})
	p.expect(protocol.InputAck{LastSeq: 1})
	if h.listFile() != listed {
		t.Errorf("the list changed:\n%s", h.listFile())
	}
	if text := logged.String(); text != "" {
		t.Errorf("logged %q", text)
	}
}
