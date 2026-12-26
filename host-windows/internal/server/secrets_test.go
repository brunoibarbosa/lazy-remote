package server

import (
	"context"
	"encoding/base64"
	"encoding/hex"
	"errors"
	"fmt"
	"net/netip"
	"strconv"
	"strings"
	"sync"
	"testing"
	"time"

	"lazy-remote/host-windows/internal/console"
	"lazy-remote/host-windows/internal/fakes"
	"lazy-remote/host-windows/internal/input"
	"lazy-remote/host-windows/internal/pairing"
	"lazy-remote/host-windows/internal/protocol"
	"lazy-remote/host-windows/internal/session"
)

// screenStart begins every screen the console draws.
const screenStart = "\x1b[H\x1b[2J"

// sequenceReader yields consecutive bytes, so every PIN and token is different and none
// is likely to show up in the output by chance.
type sequenceReader struct{ next byte }

func (r *sequenceReader) Read(p []byte) (int, error) {
	for i := range p {
		p[i] = r.next
		r.next++
	}
	return len(p), nil
}

// goElements is the element list of b as %#v prints it, inside any array or slice.
func goElements(b []byte) string {
	return strings.TrimSuffix(strings.TrimPrefix(fmt.Sprintf("%#v", b), "[]byte{"), "}")
}

// printedTokenForms lists how a token shows up when printed by mistake: as raw text, hex,
// base64 or with %v, %#v and %q. Only its first bytes, to catch a truncated value too.
func printedTokenForms(token [protocol.TokenLength]byte) []string {
	head := token[:4]
	return []string{
		string(head),
		hex.EncodeToString(head),
		strings.ToUpper(hex.EncodeToString(head)),
		base64.StdEncoding.EncodeToString(head[:3]),
		base64.URLEncoding.EncodeToString(head[:3]),
		strings.Trim(fmt.Sprint(head), "[]"),
		goElements(head),
		strings.Trim(strconv.Quote(string(head)), `"`),
	}
}

// printedPINForms lists the same for a PIN, including the 3 + 3 grouping of the terminal.
func printedPINForms(pin [protocol.PINLength]byte) []string {
	digits := string(pin[:])
	return []string{
		digits,
		digits[:3] + " " + digits[3:],
		hex.EncodeToString(pin[:]),
		strings.Trim(fmt.Sprint(pin), "[]"),
		goElements(pin[:]),
	}
}

// waitScreen waits until the screen now on the terminal contains want.
func waitScreen(t *testing.T, terminal *lockedBuffer, want string) {
	t.Helper()
	deadline := time.Now().Add(2 * time.Second)
	for {
		screens := strings.Split(terminal.String(), screenStart)
		if strings.Contains(screens[len(screens)-1], want) {
			return
		}
		if time.Now().After(deadline) {
			t.Fatalf("screen never showed %q:\n%s", want, screens[len(screens)-1])
		}
		time.Sleep(time.Millisecond)
	}
}

// SPEC-002 AC-12: the PIN and the token stay out of the host's log through pairing and
// reconnection. The terminal is where the PIN is meant to be read (SPEC-002, "Host:
// inicialização e exibição"), so there it may appear only on the PIN line of the waiting
// screen. The token never appears.
func TestPINAndTokenStayOutOfHostOutput(t *testing.T) {
	logged := captureLog(t)
	h := newHost(t)
	clk := h.srv.cfg.Clock.(*fakes.FakeClock)
	pins, err := pairing.New(clk, &sequenceReader{next: 0xA0})
	if err != nil {
		t.Fatalf("pairing.New: %v", err)
	}
	screen := &lockedBuffer{}
	terminal := console.New(screen, console.Info{Addresses: []netip.Addr{netip.MustParseAddr("192.168.0.10")}, Port: 47321,
		Fingerprint: "3F2A 91C0"})
	sessions, err := session.New(clk, pins, 30*time.Second, terminal)
	if err != nil {
		t.Fatalf("session.New: %v", err)
	}
	h.srv.cfg.Pairing, h.srv.cfg.Session = pins, sessions
	// An unreadable display layout makes the video pipeline write to the log.
	displays := fakes.NewFakeDisplays(singleLayout(64, 64))
	displays.SetError(errors.New("no displays"))
	h.srv.cfg.Capturer, h.srv.cfg.Displays = &fakes.FakeCapturer{}, displays
	h.srv.cfg.Encoder = &fakes.FakeEncoder{CodecID: protocol.CodecJPEG}

	ctx, cancel := context.WithCancel(context.Background())
	drawn := make(chan struct{})
	go func() {
		defer close(drawn)
		terminal.Run(ctx, clk, sessions.Snapshot)
	}()
	stopTerminal := sync.OnceFunc(func() {
		cancel()
		<-drawn
	})
	defer stopTerminal()

	var shownPINs [][protocol.PINLength]byte
	var tokens [][protocol.TokenLength]byte
	// waiting waits for the PIN screen and returns the request that pairs with its PIN.
	waiting := func() protocol.PairRequest {
		t.Helper()
		pin := currentPIN(t, pins)
		shownPINs = append(shownPINs, pin)
		waitScreen(t, screen, "PIN:       "+string(pin[:3])+" "+string(pin[3:]))
		return protocol.PairRequest{PIN: pin}
	}
	refused := func(request protocol.Message, reason protocol.AuthRejectReason) {
		t.Helper()
		p := connect(t, h.srv)
		p.hello()
		p.send(request)
		p.expect(protocol.AuthRejected{Reason: reason})
		p.waitDone()
	}

	// Pairing, after a failed attempt, then a drop, two refusals and the resumption.
	pair := waiting()
	refused(protocol.PairRequest{PIN: [protocol.PINLength]byte{'0', '0', '0', '0', '0', '0'}},
		protocol.AuthRejectPINInvalid)
	first := connect(t, h.srv)
	accepted := first.authenticate(pair)
	tokens = append(tokens, accepted.Token)
	waitScreen(t, screen, "sessão ativa")
	first.send(protocol.Key{Seq: 1, Key: input.KeyEnter, Pressed: protocol.StatePressed})
	first.expect(protocol.InputAck{LastSeq: 1})
	_ = first.conn.Close()
	first.waitDone()
	waitScreen(t, screen, "Aguardando reconexão")
	refused(pair, protocol.AuthRejectSessionBusy)
	refused(protocol.ResumeRequest{}, protocol.AuthRejectTokenInvalid)
	second := connect(t, h.srv)
	second.authenticate(protocol.ResumeRequest{Token: accepted.Token})
	waitScreen(t, screen, "sessão ativa")
	sessions.Revoke()
	second.expect(protocol.Close{Reason: protocol.CloseEndedByHost})
	second.waitDone()

	// A secret inside a message the host must refuse is not echoed either.
	for _, strayToken := range []bool{false, true} {
		pair = waiting()
		p := connect(t, h.srv)
		next := p.authenticate(pair)
		tokens = append(tokens, next.Token)
		waitScreen(t, screen, "sessão ativa")
		var stray protocol.Message = pair
		if strayToken {
			stray = protocol.ResumeRequest{Token: next.Token}
		}
		p.send(stray)
		p.expect(protocol.Close{Reason: protocol.CloseProtocolError})
		p.waitDone()
	}
	waiting()
	stopTerminal()
	terminal.Closing()

	output := logged.String()
	if !strings.Contains(output, "display layout unavailable") {
		t.Fatalf("the log capture saw nothing from the host: %q", output)
	}
	var pinForms, tokenForms []string
	for _, pin := range shownPINs {
		pinForms = append(pinForms, printedPINForms(pin)...)
	}
	for _, token := range tokens {
		tokenForms = append(tokenForms, printedTokenForms(token)...)
	}
	absent := func(where, text string, secrets []string) {
		t.Helper()
		for _, secret := range secrets {
			if strings.Contains(text, secret) {
				t.Errorf("%s holds %q:\n%s", where, secret, text)
			}
		}
	}
	absent("the log", output, pinForms)
	absent("the log", output, tokenForms)
	for _, one := range strings.Split(screen.String(), screenStart) {
		var besidesPINLine []string
		for _, line := range strings.Split(one, "\n") {
			if !strings.Contains(one, "aguardando conexão") || !strings.HasPrefix(line, "  PIN:") {
				besidesPINLine = append(besidesPINLine, line)
			}
		}
		absent("the terminal, outside the PIN line,", strings.Join(besidesPINLine, "\n"), pinForms)
		absent("the terminal", one, tokenForms)
	}
}
