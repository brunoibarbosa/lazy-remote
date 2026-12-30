package server

import (
	"context"
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/tls"
	"crypto/x509"
	"crypto/x509/pkix"
	"fmt"
	"math/big"
	"net"
	"net/netip"
	"os"
	"path/filepath"
	"strings"
	"sync/atomic"
	"testing"
	"time"

	"lazy-remote/host-windows/internal/authorized"
	"lazy-remote/host-windows/internal/console"
	"lazy-remote/host-windows/internal/fakes"
	"lazy-remote/host-windows/internal/pairing"
	"lazy-remote/host-windows/internal/protocol"
	"lazy-remote/host-windows/internal/security"
	"lazy-remote/host-windows/internal/session"
)

// phoneCertificate is a certificate like the one a phone makes for its key. Its names and dates mean nothing to the
// host, so it is long expired.
func phoneCertificate(t *testing.T) tls.Certificate {
	t.Helper()
	return phoneCertificateUntil(t, time.Date(1980, 1, 1, 0, 0, 0, 0, time.UTC))
}

func phoneCertificateUntil(t *testing.T, notAfter time.Time) tls.Certificate {
	t.Helper()
	key, err := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	if err != nil {
		t.Fatal(err)
	}
	tmpl := &x509.Certificate{
		SerialNumber: big.NewInt(1), Subject: pkix.Name{CommonName: "Android Keystore"},
		NotBefore: time.Date(1970, 1, 1, 0, 0, 0, 0, time.UTC), NotAfter: notAfter,
	}
	der, err := x509.CreateCertificate(rand.Reader, tmpl, tmpl, &key.PublicKey, key)
	if err != nil {
		t.Fatal(err)
	}
	return tls.Certificate{Certificate: [][]byte{der}, PrivateKey: key}
}

func phoneKey(t *testing.T, cert tls.Certificate) authorized.Key {
	t.Helper()
	parsed, err := x509.ParseCertificate(cert.Certificate[0])
	if err != nil {
		t.Fatal(err)
	}
	return authorized.KeyOf(parsed)
}

// tlsHost is a host with the TLS configuration of production, whose list is in a temporary folder.
type tlsHost struct {
	host
	t      *testing.T
	pins   *pairing.Manager
	clock  *fakes.FakeClock
	dir    string
	screen *lockedBuffer
}

// newTLSHost starts a host that asks the PIN only the first time when once is set; listed are on its list, with the
// names "Phone 1", "Phone 2" and so on. Its terminal is drawn into screen.
func newTLSHost(t *testing.T, once bool, listed ...tls.Certificate) tlsHost {
	t.Helper()
	dir := t.TempDir()
	if !once {
		return startTLSHost(t, dir, nil)
	}
	list, err := authorized.Open(dir)
	if err != nil {
		t.Fatalf("authorized.Open: %v", err)
	}
	for i, cert := range listed {
		if err := list.Authorize(phoneKey(t, cert), fmt.Sprintf("Phone %d", i+1), time.Unix(0, 0)); err != nil {
			t.Fatal(err)
		}
	}
	return startTLSHost(t, dir, list)
}

// startTLSHost starts a host with that list, or one that asks the PIN in every session when there is none.
func startTLSHost(t *testing.T, dir string, list *authorized.List) tlsHost {
	t.Helper()
	h := newHost(t)
	clk := h.srv.cfg.Clock.(*fakes.FakeClock)
	pins, err := pairing.New(clk, &sequenceReader{next: 0x10})
	if err != nil {
		t.Fatalf("pairing.New: %v", err)
	}
	var options []session.Option
	if list != nil {
		options = append(options, session.PINOnce(list))
	}
	screen := &lockedBuffer{}
	terminal := console.New(screen, console.Info{Addresses: []netip.Addr{netip.MustParseAddr("192.168.0.10")}, Port: 47321,
		Fingerprint: "3F2A 91C0"})
	sessions, err := session.New(clk, pins, 30*time.Second, terminal, options...)
	if err != nil {
		t.Fatalf("session.New: %v", err)
	}
	certificate, err := security.LoadOrCreateCertificate(t.TempDir())
	if err != nil {
		t.Fatalf("host certificate: %v", err)
	}
	h.srv.cfg.Pairing, h.srv.cfg.Session, h.srv.cfg.TLSConfig = pins, sessions, TLSConfig(certificate)
	h.sessions, h.hasToken = sessions, pins.HasToken

	ctx, cancel := context.WithCancel(context.Background())
	drawn := make(chan struct{})
	go func() {
		defer close(drawn)
		terminal.Run(ctx, clk, sessions.Snapshot)
	}()
	t.Cleanup(func() {
		cancel()
		<-drawn
	})
	return tlsHost{host: h, t: t, pins: pins, clock: clk, dir: dir, screen: screen}
}

// open starts a host handler over an in-memory connection and returns the phone's side of TLS, before its handshake.
func (h tlsHost) open(cert *tls.Certificate, options ...func(*tls.Config)) (*tls.Conn, net.Conn, chan struct{}) {
	h.t.Helper()
	hostEnd, clientEnd := net.Pipe()
	done := make(chan struct{})
	go func() {
		defer close(done)
		h.srv.handleConn(context.Background(), hostEnd)
	}()
	h.t.Cleanup(func() {
		_ = clientEnd.Close()
		(&peer{t: h.t, done: done}).waitDone()
	})
	config := &tls.Config{
		InsecureSkipVerify: true, // the phone pins the host's certificate, which is not under test here
		MinVersion:         tls.VersionTLS13,
		GetClientCertificate: func(*tls.CertificateRequestInfo) (*tls.Certificate, error) {
			if cert == nil {
				return &tls.Certificate{}, nil
			}
			return cert, nil
		},
	}
	for _, option := range options {
		option(config)
	}
	return tls.Client(clientEnd, config), clientEnd, done
}

// dial connects a phone that presents cert, or none when it is nil.
func (h tlsHost) dial(cert *tls.Certificate, options ...func(*tls.Config)) *peer {
	h.t.Helper()
	client, raw, done := h.open(cert, options...)
	_ = raw.SetDeadline(time.Now().Add(2 * time.Second))
	if err := client.Handshake(); err != nil {
		h.t.Fatalf("TLS handshake: %v", err)
	}
	_ = raw.SetDeadline(time.Time{})
	return &peer{t: h.t, conn: client, done: done}
}

func (h tlsHost) pair(name string) protocol.PairRequest {
	return protocol.PairRequest{PIN: currentPIN(h.t, h.pins), PhoneName: name}
}

// refused sends request on a new connection and expects the rejection.
func (h tlsHost) refused(cert *tls.Certificate, request protocol.Message, reason protocol.AuthRejectReason) {
	h.t.Helper()
	p := h.dial(cert)
	p.hello()
	p.send(request)
	p.expect(protocol.AuthRejected{Reason: reason})
	p.waitDone()
}

// end closes the session from the phone and waits for the host to be free.
func (h tlsHost) end(p *peer) {
	h.t.Helper()
	p.send(protocol.Close{Reason: protocol.CloseEndedByClient})
	p.waitDone()
	waitForState(h.t, h.sessions, session.Waiting)
}

// endedBy runs end, which ends the session of the phone from the host and only returns with the list on the disk, while
// the phone hears the goodbye. It cannot come after: the connection is in memory and holds nothing, and the host only
// waits closeWriteTimeout for its last message to be read, less than a slow disk takes.
func (p *peer) endedBy(end func() bool) bool {
	p.t.Helper()
	ended := make(chan bool, 1)
	go func() { ended <- end() }()
	p.expect(protocol.Close{Reason: protocol.CloseEndedByHost})
	p.expectEOF()
	return <-ended
}

func (h tlsHost) listed() []authorized.Phone {
	h.t.Helper()
	list, err := authorized.Open(h.dir)
	if err != nil {
		h.t.Fatalf("authorized.Open: %v", err)
	}
	return list.Phones()
}

func (h tlsHost) listFile() string {
	h.t.Helper()
	data, err := os.ReadFile(filepath.Join(h.dir, "authorized-phones.json"))
	if err != nil && !os.IsNotExist(err) {
		h.t.Fatal(err)
	}
	return string(data)
}

// SPEC-011 AC-2: with the PIN only once, the right PIN over a connection with a key lists the phone, which is written
// before the answer, and authorizes it. A wrong PIN and a connection without key change nothing. SPEC-011 AC-8: the
// file holds neither PIN nor token.
func TestPairingListsThePhoneOverTLS(t *testing.T) {
	h := newTLSHost(t, true)
	cert := phoneCertificate(t)

	wrong := h.pair("Celular pessoal")
	wrong.PIN[0] = '0' + (wrong.PIN[0]-'0'+1)%10
	h.refused(&cert, wrong, protocol.AuthRejectPINInvalid)
	withoutKey := h.dial(nil)
	if accepted := withoutKey.authenticate(h.pair("Sem chave")); accepted.Authorized {
		t.Fatal("a phone without key was authorized")
	}
	h.end(withoutKey)
	if got := h.listFile(); got != "" {
		t.Fatalf("the list changed:\n%s", got)
	}

	request := h.pair("Celular pessoal")
	p := h.dial(&cert)
	accepted := p.authenticate(request)
	if !accepted.Authorized {
		t.Fatal("the phone was not authorized")
	}
	listed := h.listed() // the file is written by the time the answer arrives
	if len(listed) != 1 || listed[0].Name != "Celular pessoal" || listed[0].Key != phoneKey(t, cert) {
		t.Fatalf("list = %+v", listed)
	}
	file := h.listFile()
	for _, secret := range append(printedPINForms(request.PIN), printedTokenForms(accepted.Token)...) {
		if strings.Contains(file, secret) {
			t.Fatalf("the list holds %q:\n%s", secret, file)
		}
	}
}

// SPEC-011 AC-2 and AC-3: asking the PIN in every session, the phone is neither listed nor authorized, after a drop
// included, and nobody enters without a PIN.
func TestPINInEverySessionOverTLS(t *testing.T) {
	h := newTLSHost(t, false)
	cert := phoneCertificate(t)
	p := h.dial(&cert)
	accepted := p.authenticate(h.pair("Celular"))
	if accepted.Authorized {
		t.Fatal("authorized with -pin session")
	}
	_ = p.conn.(*tls.Conn).NetConn().Close()
	p.waitDone()
	waitForState(t, h.sessions, session.AwaitingReconnect)
	back := h.dial(&cert)
	if again := back.authenticate(protocol.ResumeRequest{Token: accepted.Token}); again.Authorized {
		t.Fatal("authorized on the way back")
	}
	h.end(back)
	h.refused(&cert, protocol.AuthorizedRequest{}, protocol.AuthRejectPINRequired)
	if got := h.listFile(); got != "" {
		t.Fatalf("the list was written:\n%s", got)
	}
}

// SPEC-011 AC-3: a listed phone starts a session without a PIN, with a new token and the PIN shown before discarded;
// a key that is not listed and a connection without key are asked for the PIN.
func TestAuthorizedRequestOverTLS(t *testing.T) {
	listed, unlisted := phoneCertificate(t), phoneCertificate(t)
	h := newTLSHost(t, true, listed)
	shown := h.pair("")

	h.refused(&unlisted, protocol.AuthorizedRequest{}, protocol.AuthRejectPINRequired)
	h.refused(nil, protocol.AuthorizedRequest{}, protocol.AuthRejectPINRequired)

	p := h.dial(&listed)
	accepted := p.authenticate(protocol.AuthorizedRequest{})
	empty := accepted.Token == [protocol.TokenLength]byte{}
	if !accepted.Authorized || empty || !h.pins.ValidateToken(accepted.Token) {
		t.Fatalf("accepted = %+v", accepted)
	}
	p.send(protocol.ReleaseAll{Seq: 1})
	p.expect(protocol.InputAck{LastSeq: 1})
	h.end(p)

	h.refused(&unlisted, shown, protocol.AuthRejectPINInvalid)
	again := h.dial(&listed)
	if next := again.authenticate(protocol.AuthorizedRequest{}); next.Token == accepted.Token {
		t.Fatal("the token was reused")
	}
}

// SPEC-011 AC-2: a resumption also says whether the phone may come back without a PIN.
func TestResumptionOfAListedPhoneOverTLS(t *testing.T) {
	cert := phoneCertificate(t)
	h := newTLSHost(t, true, cert)
	p := h.dial(&cert)
	accepted := p.authenticate(protocol.AuthorizedRequest{})
	_ = p.conn.(*tls.Conn).NetConn().Close()
	p.waitDone()
	waitForState(t, h.sessions, session.AwaitingReconnect)
	// A phone whose key stopped working comes back without it: the token is enough.
	back := h.dial(nil)
	if again := back.authenticate(protocol.ResumeRequest{Token: accepted.Token}); !again.Authorized {
		t.Fatalf("resumption = %+v, want authorized", again)
	}
}

// SPEC-011 AC-4: the certificate of a listed phone without its private key does not complete TLS.
func TestCertificateWithoutItsKeyIsRefused(t *testing.T) {
	cert, other := phoneCertificate(t), phoneCertificate(t)
	h := newTLSHost(t, true, cert)
	before := h.listFile()
	copied := tls.Certificate{Certificate: cert.Certificate, PrivateKey: other.PrivateKey}

	client, raw, done := h.open(&copied)
	_ = raw.SetDeadline(time.Now().Add(2 * time.Second))
	// In TLS 1.3 the phone ends its side before the host checks the signature, so the refusal shows on the first read.
	err := client.Handshake()
	if err == nil {
		_, err = protocol.ReadMessage(client)
	}
	if err == nil || !strings.Contains(err.Error(), "remote error: tls:") {
		t.Fatalf("err = %v, want the host to refuse the signature", err)
	}
	(&peer{t: t, done: done}).waitDone()
	if h.sessions.State() != session.Waiting || h.listFile() != before {
		t.Fatalf("state = %s; the copy got somewhere", h.sessions.State())
	}

	// The same certificate with its key is accepted.
	h.dial(&cert).authenticate(protocol.AuthorizedRequest{})
}

// SPEC-011 AC-4: TLS sessions are not resumed, so every connection proves it holds the key.
func TestTLSSessionsAreNotResumed(t *testing.T) {
	// Valid now, like the certificate of a phone: TLS never resumes the session of an expired one, which would hide a
	// host that allows resumption.
	cert := phoneCertificateUntil(t, time.Date(2100, 1, 1, 0, 0, 0, 0, time.UTC))
	h := newTLSHost(t, true, cert)
	cache := tls.NewLRUClientSessionCache(4)
	var asked atomic.Int32
	cached := func(c *tls.Config) {
		c.ClientSessionCache, c.ServerName = cache, "lazy-remote-host"
		present := c.GetClientCertificate
		c.GetClientCertificate = func(info *tls.CertificateRequestInfo) (*tls.Certificate, error) {
			asked.Add(1)
			return present(info)
		}
	}
	for attempt := 1; attempt <= 2; attempt++ {
		p := h.dial(&cert, cached)
		// Read while writing: over a pipe without buffers, a host that sent a session ticket would be stuck until the
		// phone took it, and the resumption the ticket allows would never be seen.
		greeting := make(chan protocol.Message, 1)
		go func() {
			_ = p.conn.SetReadDeadline(time.Now().Add(2 * time.Second))
			msg, _ := protocol.ReadMessage(p.conn)
			greeting <- msg
		}()
		p.send(clientHello)
		if msg, ok := (<-greeting).(protocol.Hello); !ok {
			t.Fatalf("connection %d: expected host Hello, got %#v", attempt, msg)
		}
		p.send(protocol.AuthorizedRequest{})
		if msg, ok := p.read().(protocol.SessionAccepted); !ok {
			t.Fatalf("connection %d: expected SessionAccepted, got %#v", attempt, msg)
		}
		if p.conn.(*tls.Conn).ConnectionState().DidResume {
			t.Fatalf("connection %d resumed the TLS session", attempt)
		}
		h.end(p)
	}
	if asked.Load() != 2 {
		t.Fatalf("the certificate was asked %d times in 2 connections", asked.Load())
	}
}

// SPEC-011 AC-6: during the session of a phone another one is told the host is busy; the same phone gets a new session,
// while the old connection gets Close(replaced), releases the keys and loses the token.
func TestSamePhoneReplacesItsSessionOverTLS(t *testing.T) {
	cert, other := phoneCertificate(t), phoneCertificate(t)
	h := newTLSHost(t, true, cert, other)
	old := h.dial(&cert)
	accepted := old.authenticate(protocol.AuthorizedRequest{})
	old.hold()

	h.refused(&other, protocol.AuthorizedRequest{}, protocol.AuthRejectSessionBusy)
	h.refused(nil, protocol.AuthorizedRequest{}, protocol.AuthRejectSessionBusy)

	next := h.dial(&cert)
	next.hello()
	next.send(protocol.AuthorizedRequest{})
	// The old connection is read first, for the reason in endedBy: the answer to the new one waits for the disk.
	old.expect(protocol.Close{Reason: protocol.CloseReplaced})
	old.expectEOF()
	old.waitDone()
	replaced, ok := next.read().(protocol.SessionAccepted)
	if !ok {
		t.Fatal("the new connection was not accepted")
	}
	if replaced.Token == accepted.Token || !released(h.inj) {
		t.Fatalf("token reused or keys held: %+v", h.inj.Snapshot())
	}
	h.refused(&cert, protocol.ResumeRequest{Token: accepted.Token}, protocol.AuthRejectTokenInvalid)
	next.send(protocol.ReleaseAll{Seq: 1})
	next.expect(protocol.InputAck{LastSeq: 1})
	if h.sessions.State() != session.Active {
		t.Fatalf("state = %s, want Active", h.sessions.State())
	}
}

// SPEC-011 AC-7: X ends the session within 1 s, releasing the keys, and the phone is told to use a PIN next time; R
// ends it and keeps the phone.
func TestRemovingThePhoneOfTheSession(t *testing.T) {
	cert := phoneCertificate(t)
	h := newTLSHost(t, true, cert)
	first := h.dial(&cert)
	first.authenticate(protocol.AuthorizedRequest{})
	h.sessions.Revoke()
	first.expect(protocol.Close{Reason: protocol.CloseEndedByHost})
	first.waitDone()
	waitForState(t, h.sessions, session.Waiting)

	p := h.dial(&cert)
	accepted := p.authenticate(protocol.AuthorizedRequest{})
	p.hold()
	start := time.Now()
	if !p.endedBy(h.sessions.RemoveSessionPhone) {
		t.Fatal("X had no effect")
	}
	p.waitDone()
	if elapsed := time.Since(start); elapsed >= time.Second {
		t.Fatalf("the session took %s to end", elapsed)
	}
	if !released(h.inj) {
		t.Fatalf("keys not released: %+v", h.inj.Snapshot())
	}
	h.assertEnded(t)
	h.refused(&cert, protocol.AuthorizedRequest{}, protocol.AuthRejectPINRequired)
	h.refused(&cert, protocol.ResumeRequest{Token: accepted.Token}, protocol.AuthRejectTokenInvalid)
	if got := h.listed(); len(got) != 0 {
		t.Fatalf("still listed: %+v", got)
	}
}

// slowStore is a disk that takes as long as the test wants.
type slowStore struct{ written chan struct{} }

func (s slowStore) Save([]authorized.Phone) error {
	<-s.written
	return nil
}

func (slowStore) Path() string { return "authorized-phones.json" }

// SPEC-011 AC-7: the session of the removed phone does not wait for the disk to end.
func TestRemovalDoesNotWaitForTheDisk(t *testing.T) {
	cert := phoneCertificate(t)
	store := slowStore{written: make(chan struct{}, 1)}
	store.written <- struct{}{} // the date of the session
	h := startTLSHost(t, t.TempDir(), authorized.NewList(store, []authorized.Phone{{Key: phoneKey(t, cert)}}))
	p := h.dial(&cert)
	p.authenticate(protocol.AuthorizedRequest{})
	p.hold()

	removed := make(chan bool, 1)
	go func() { removed <- h.sessions.RemoveSessionPhone() }()
	p.expect(protocol.Close{Reason: protocol.CloseEndedByHost})
	p.expectEOF()
	if !released(h.inj) {
		t.Fatalf("keys not released: %+v", h.inj.Snapshot())
	}
	select {
	case <-removed:
		t.Fatal("the list was written before the test let it")
	default:
	}
	close(store.written)
	if !<-removed {
		t.Fatal("X had no effect")
	}
	p.waitDone()
	h.assertEnded(t)
	h.refused(&cert, protocol.AuthorizedRequest{}, protocol.AuthRejectPINRequired)
}

// SPEC-011 AC-7: X together with a request of the same phone, many times: the phone ends up without a session, and
// every connection that was accepted is told to close.
func TestRemovalRacesWithARequestOverTLS(t *testing.T) {
	cert := phoneCertificate(t)
	for round := range 30 {
		h := newTLSHost(t, true, cert)
		old := h.dial(&cert)
		old.authenticate(protocol.AuthorizedRequest{})
		next := h.dial(&cert)
		next.hello()

		farewell := make(chan protocol.Message, 1)
		go func() {
			_ = old.conn.SetReadDeadline(time.Now().Add(2 * time.Second))
			msg, _ := protocol.ReadMessage(old.conn)
			farewell <- msg
		}()
		removed := make(chan bool, 1)
		go func() {
			if round%2 == 0 {
				time.Sleep(time.Duration(round) * 50 * time.Microsecond)
			}
			removed <- h.sessions.RemoveSessionPhone()
		}()
		next.send(protocol.AuthorizedRequest{})

		switch answer := next.read().(type) {
		case protocol.AuthRejected:
			if answer.Reason != protocol.AuthRejectPINRequired {
				t.Fatalf("round %d: refused with %d", round, answer.Reason)
			}
		case protocol.SessionAccepted: // it came first: the removal ends it
			_ = next.conn.SetReadDeadline(time.Now().Add(2 * time.Second))
			msg, err := protocol.ReadMessage(next.conn)
			if got, ok := msg.(protocol.Close); !ok || got.Reason != protocol.CloseEndedByHost {
				t.Fatalf("round %d: the session of the removed phone goes on: %#v, %v", round, msg, err)
			}
		default:
			t.Fatalf("round %d: got %#v", round, answer)
		}
		if !<-removed {
			t.Fatalf("round %d: X had no effect", round)
		}
		if got, ok := (<-farewell).(protocol.Close); !ok ||
			got.Reason != protocol.CloseEndedByHost && got.Reason != protocol.CloseReplaced {
			t.Fatalf("round %d: the first connection got %#v", round, got)
		}
		old.waitDone()
		next.waitDone()
		h.assertEnded(t)
		h.refused(&cert, protocol.AuthorizedRequest{}, protocol.AuthRejectPINRequired)
	}
}

// SPEC-011 AC-10 and AC-11: with 9 phones listed, the tenth enters with the PIN and is not authorized, and the terminal
// says so, without anything of its name that could act on it.
func TestTenthPhoneIsNotAuthorized(t *testing.T) {
	var certs []tls.Certificate
	for range authorized.MaxPhones {
		certs = append(certs, phoneCertificate(t))
	}
	h := newTLSHost(t, true, certs...)
	tenth := phoneCertificate(t)
	p := h.dial(&tenth)
	if accepted := p.authenticate(h.pair("Celular\x1b[2J \u202epessoal")); accepted.Authorized {
		t.Fatal("the tenth phone was authorized")
	}
	waitScreen(t, h.screen, "Celular[2J pessoal entrou, mas não foi autorizado: a lista já tem 9 aparelhos. "+
		"Remova um para abrir espaço.")
	waitScreen(t, h.screen, "sessão ativa com Celular[2J pessoal (127.0.0.1)")
	if strings.Contains(h.screen.String(), "\x1b[2J ") || strings.ContainsRune(h.screen.String(), '\u202e') {
		t.Fatalf("the name reached the terminal as it came: %q", h.screen.String())
	}
	if got := h.listed(); len(got) != authorized.MaxPhones {
		t.Fatalf("%d phones listed", len(got))
	}
}
