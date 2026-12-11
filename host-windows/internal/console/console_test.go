package console

import (
	"context"
	"net/netip"
	"strings"
	"sync"
	"testing"
	"time"

	"lazy-remote/host-windows/internal/fakes"
	"lazy-remote/host-windows/internal/pairing"
	"lazy-remote/host-windows/internal/session"
)

type output struct {
	mu sync.Mutex
	b  strings.Builder
}

func (o *output) Write(p []byte) (int, error) {
	o.mu.Lock()
	defer o.mu.Unlock()
	return o.b.Write(p)
}

// screen returns what is visible since the last clear.
func (o *output) screen() string {
	o.mu.Lock()
	defer o.mu.Unlock()
	s := o.b.String()
	if i := strings.LastIndex(s, clearScreen); i >= 0 {
		return s[i+len(clearScreen):]
	}
	return s
}

// countingReader makes every generated PIN differ from the previous one.
type countingReader struct{ n byte }

func (r *countingReader) Read(p []byte) (int, error) {
	r.n++
	clear(p)
	p[len(p)-1] = r.n
	return len(p), nil
}

func waitFor(t *testing.T, o *output, want string) {
	t.Helper()
	deadline := time.Now().Add(2 * time.Second)
	for time.Now().Before(deadline) {
		if strings.Contains(o.screen(), want) {
			return
		}
		time.Sleep(5 * time.Millisecond)
	}
	t.Fatalf("screen does not contain %q:\n%s", want, o.screen())
}

// SPEC-002 AC-4: the terminal counts down and shows the PIN that replaces an
// expired one without any session event.
func TestRunRefreshesCountdownAndExpiredPIN(t *testing.T) {
	c := fakes.NewFakeClock(time.Date(2026, 12, 9, 14, 32, 0, 0, time.UTC))
	pm, err := pairing.New(c, &countingReader{})
	if err != nil {
		t.Fatalf("pairing.New: %v", err)
	}
	out := &output{}
	term := New(out, Info{Addresses: []string{"192.168.0.10:47321", "10.0.0.5:47321"}, Fingerprint: "3F2A 91C0"})
	sm, err := session.New(c, pm, 30*time.Second, term)
	if err != nil {
		t.Fatalf("session.New: %v", err)
	}
	ctx, cancel := context.WithCancel(context.Background())
	done := make(chan struct{})
	go func() {
		defer close(done)
		term.Run(ctx, c, sm.Snapshot)
	}()
	defer func() {
		cancel()
		<-done
	}()

	waitFor(t, out, "PIN:       000 001      válido por 10:00")
	waitFor(t, out, "Endereço:  192.168.0.10:47321\n             (também: 10.0.0.5:47321)")
	waitFor(t, out, "Certificado: 3F2A 91C0 (para conferência)")
	c.Advance(18 * time.Second)
	waitFor(t, out, "válido por 9:42")
	c.Advance(pairing.PINValidity)
	waitFor(t, out, "000 002      válido por 10:00")
}

func TestRenderSessionStatesAndNotices(t *testing.T) {
	term := New(&output{}, Info{Video: func() string { return "JPEG 1920×1080" }})
	peer := netip.MustParseAddr("192.168.0.23")
	since := time.Date(2026, 12, 9, 14, 32, 5, 0, time.UTC)

	for _, tc := range []struct {
		snap session.Snapshot
		want []string
	}{
		{session.Snapshot{State: session.Active, Peer: peer, Since: since}, []string{
			"Lazy Remote — sessão ativa com 192.168.0.23", "Desde 14:32. Vídeo: JPEG 1920×1080.",
			"R  encerrar a sessão agora", "Ctrl+C  sair (encerra a sessão)"}},
		{session.Snapshot{State: session.AwaitingReconnect, Peer: peer, ReconnectRemaining: 27 * time.Second}, []string{
			"Conexão com 192.168.0.23 perdida. Aguardando reconexão por 0:27. R encerra agora."}},
		{session.Snapshot{State: session.Waiting}, []string{"Nenhuma rede local encontrada."}},
	} {
		screen := term.render(tc.snap)
		for _, want := range tc.want {
			if !strings.Contains(screen, want) {
				t.Errorf("%s screen lacks %q:\n%s", tc.snap.State, want, screen)
			}
		}
	}

	for notice, want := range map[session.Notice]string{
		session.NoticeEndedByHost:   "Sessão encerrada pelo computador.",
		session.NoticeEndedByClient: "Sessão encerrada pelo celular.",
	} {
		term.OnNotice(notice)
		term.OnStateChange(session.Snapshot{State: session.Waiting})
		if screen := term.render(session.Snapshot{State: session.Waiting}); !strings.Contains(screen, want) {
			t.Errorf("screen lacks %q:\n%s", want, screen)
		}
	}
	term.OnStateChange(session.Snapshot{State: session.Active})
	if screen := term.render(session.Snapshot{State: session.Waiting}); strings.Contains(screen, "encerrada") {
		t.Errorf("a new session must clear the notice:\n%s", screen)
	}
}

func TestReadCommandsRevokesWithoutEnter(t *testing.T) {
	var calls int
	New(&output{}, Info{}).ReadCommands(strings.NewReader("xrq R\r\n"), func() { calls++ })
	if calls != 2 {
		t.Fatalf("revoke calls = %d, want 2", calls)
	}
}
