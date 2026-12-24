package session

import (
	"net/netip"
	"sync"
	"testing"
	"time"

	"lazy-remote/host-windows/internal/fakes"
	"lazy-remote/host-windows/internal/pairing"
	"lazy-remote/host-windows/internal/protocol"
)

type repeatingReader struct{ b byte }

func (r *repeatingReader) Read(p []byte) (int, error) {
	for i := range p {
		p[i] = r.b
	}
	return len(p), nil
}

type recorder struct {
	mu      sync.Mutex
	states  []Snapshot
	notices []Notice
}

func (r *recorder) OnStateChange(s Snapshot) {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.states = append(r.states, s)
}

func (r *recorder) OnNotice(n Notice) {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.notices = append(r.notices, n)
}

func (r *recorder) last() Snapshot {
	r.mu.Lock()
	defer r.mu.Unlock()
	if len(r.states) == 0 {
		return Snapshot{}
	}
	return r.states[len(r.states)-1]
}

func setup(t *testing.T) (*Manager, *pairing.Manager, *fakes.FakeClock, *recorder) {
	t.Helper()
	c := fakes.NewFakeClock(time.Date(2026, 12, 9, 12, 0, 0, 0, time.UTC))
	p, err := pairing.New(c, &repeatingReader{b: 0x33})
	if err != nil {
		t.Fatalf("pairing.New: %v", err)
	}
	rec := &recorder{}
	m, err := New(c, p, 30*time.Second, rec)
	if err != nil {
		t.Fatalf("session.New: %v", err)
	}
	return m, p, c, rec
}

func currentPIN(t *testing.T, p *pairing.Manager) [protocol.PINLength]byte {
	t.Helper()
	info, ok := p.PIN()
	if !ok {
		t.Fatal("PIN unavailable")
	}
	var pin [protocol.PINLength]byte
	copy(pin[:], info.Digits)
	return pin
}

func TestPairActivatesSession(t *testing.T) {
	m, p, _, rec := setup(t)
	ip := netip.MustParseAddr("192.168.0.20")
	res, control := m.Pair(currentPIN(t, p), ip, Client{})
	if !res.Accepted {
		t.Fatalf("Pair rejected: %+v", res)
	}
	if res.Token == ([protocol.TokenLength]byte{}) {
		t.Fatal("accepted pairing must issue a token")
	}
	if control == nil {
		t.Fatal("accepted pairing must return a control channel")
	}
	if got := m.State(); got != Active {
		t.Fatalf("state = %s, want Active", got)
	}
	if rec.last().State != Active {
		t.Fatalf("observer last state = %s", rec.last().State)
	}
}

// SPEC-002 AC-7 (active session): PairRequest is refused with session_busy.
func TestPairWhileActiveIsBusy(t *testing.T) {
	m, p, _, _ := setup(t)
	ip := netip.MustParseAddr("192.168.0.21")
	if res, _ := m.Pair(currentPIN(t, p), ip, Client{}); !res.Accepted {
		t.Fatalf("first Pair rejected: %+v", res)
	}
	res, _ := m.Pair([protocol.PINLength]byte{'1', '2', '3', '4', '5', '6'}, ip, Client{})
	if res.Reason != protocol.AuthRejectSessionBusy {
		t.Fatalf("second Pair reason = %d, want session_busy", res.Reason)
	}
}

func TestDropAndResume(t *testing.T) {
	m, p, _, _ := setup(t)
	ip := netip.MustParseAddr("192.168.0.22")
	res, _ := m.Pair(currentPIN(t, p), ip, Client{})
	if !res.Accepted {
		t.Fatalf("Pair rejected: %+v", res)
	}
	m.Drop(res.Conn)
	if got := m.State(); got != AwaitingReconnect {
		t.Fatalf("state after drop = %s", got)
	}
	rr, _ := m.Resume(res.Token, ip)
	if !rr.Accepted {
		t.Fatalf("Resume rejected: %+v", rr)
	}
	if got := m.State(); got != Active {
		t.Fatalf("state after resume = %s", got)
	}
}

// SPEC-001 AC-12: after 30 s the token is refused.
func TestReconnectWindowExpires(t *testing.T) {
	m, p, c, _ := setup(t)
	ip := netip.MustParseAddr("192.168.0.23")
	res, _ := m.Pair(currentPIN(t, p), ip, Client{})
	if !res.Accepted {
		t.Fatalf("Pair rejected: %+v", res)
	}
	m.Drop(res.Conn)
	// The watcher of the window arms its timer in another goroutine.
	for deadline := time.Now().Add(2 * time.Second); !c.Due(30*time.Second) && time.Now().Before(deadline); {
		time.Sleep(time.Millisecond)
	}
	c.Advance(30 * time.Second)
	waitForState(t, m, Waiting)
	rr, _ := m.Resume(res.Token, ip)
	if rr.Reason != protocol.AuthRejectTokenInvalid {
		t.Fatalf("Resume after window reason = %d, want token_invalid", rr.Reason)
	}
}

func TestRevokeSignalsCloseAndEnds(t *testing.T) {
	m, p, _, rec := setup(t)
	ip := netip.MustParseAddr("192.168.0.24")
	res, control := m.Pair(currentPIN(t, p), ip, Client{})
	if !res.Accepted {
		t.Fatalf("Pair rejected: %+v", res)
	}
	if !m.Revoke() {
		t.Fatal("Revoke should act on an active session")
	}
	select {
	case reason := <-control:
		if reason != protocol.CloseEndedByHost {
			t.Fatalf("control reason = %d, want ended_by_host", reason)
		}
	case <-time.After(time.Second):
		t.Fatal("no control signal after Revoke")
	}
	m.EndByHost(res.Conn)
	if got := m.State(); got != Waiting {
		t.Fatalf("state after EndByHost = %s", got)
	}
	if rec.last().State != Waiting || !rec.last().HasPIN {
		t.Fatalf("observer snapshot after end = %+v", rec.last())
	}
}

// SPEC-006 AC-4: the end of the session invalidates the token and brings a new PIN.
func TestEndByClient(t *testing.T) {
	m, p, _, _ := setup(t)
	ip := netip.MustParseAddr("192.168.0.25")
	res, _ := m.Pair(currentPIN(t, p), ip, Client{})
	if !res.Accepted {
		t.Fatalf("Pair rejected: %+v", res)
	}
	before := p.PINGeneration()
	m.EndByClient(res.Conn)
	if got := m.State(); got != Waiting {
		t.Fatalf("state = %s, want Waiting", got)
	}
	if p.HasToken() || p.PINGeneration() == before {
		t.Fatalf("token valid = %v, PIN renewed = %v", p.HasToken(), p.PINGeneration() != before)
	}
}

func TestShutdownFromActive(t *testing.T) {
	m, p, _, _ := setup(t)
	ip := netip.MustParseAddr("192.168.0.26")
	res, control := m.Pair(currentPIN(t, p), ip, Client{})
	if !res.Accepted {
		t.Fatalf("Pair rejected: %+v", res)
	}
	if !m.Shutdown() {
		t.Fatal("Shutdown should act on an active session")
	}
	select {
	case reason := <-control:
		if reason != protocol.CloseHostShutdown {
			t.Fatalf("control reason = %d, want host_shutdown", reason)
		}
	case <-time.After(time.Second):
		t.Fatal("no control signal after Shutdown")
	}
	if p.HasToken() || m.Snapshot().HasPIN {
		t.Fatal("shutdown must discard token and PIN")
	}
	if got := m.State(); got != Waiting {
		t.Fatalf("state after shutdown = %s", got)
	}
}

// A replaced connection must not drop or end the session that replaced it.
func TestStaleConnectionIsIgnored(t *testing.T) {
	m, p, _, _ := setup(t)
	ip := netip.MustParseAddr("192.168.0.27")
	old, _ := m.Pair(currentPIN(t, p), ip, Client{})
	current, control := m.Resume(old.Token, ip)
	if !current.Accepted || current.Conn == old.Conn {
		t.Fatalf("Resume = %+v, want a new connection", current)
	}

	m.Drop(old.Conn)
	m.EndByClient(old.Conn)
	m.EndProtocolError(old.Conn)
	if got := m.State(); got != Active {
		t.Fatalf("state = %s, want Active", got)
	}

	m.Revoke()
	if reason := <-control; reason != protocol.CloseEndedByHost {
		t.Fatalf("control reason = %d, want ended_by_host", reason)
	}
	if p.HasToken() {
		t.Fatal("Revoke must invalidate the token before returning")
	}
	m.Drop(current.Conn)
	if got := m.State(); got != Waiting {
		t.Fatalf("drop after revoke: state = %s, want Waiting", got)
	}
}

func TestExpiredPINOnPairNotifiesObserver(t *testing.T) {
	m, p, c, rec := setup(t)
	pin := currentPIN(t, p)
	c.Advance(pairing.PINValidity)
	// The repeating reader yields the same digits, so a wrong PIN is sent on
	// purpose: only the notification of the regeneration matters here.
	pin[0] = '0' + (pin[0]-'0'+1)%10
	m.Pair(pin, netip.MustParseAddr("192.168.0.28"), Client{})
	if last := rec.last(); !last.HasPIN || last.PIN.Remaining != pairing.PINValidity {
		t.Fatalf("observer snapshot = %+v, want the regenerated PIN", last)
	}
}

func waitForState(t *testing.T, m *Manager, want State) {
	t.Helper()
	deadline := time.Now().Add(2 * time.Second)
	for time.Now().Before(deadline) {
		if m.State() == want {
			return
		}
		time.Sleep(5 * time.Millisecond)
	}
	t.Fatalf("state = %s, want %s", m.State(), want)
}

// SPEC-006 AC-3: R wins over a ResumeRequest that arrives with it. Both wait for the manager's lock, R first, and the
// resumption runs as soon as R lets the lock go.
func TestRevokeIsNotUndoneByAResumption(t *testing.T) {
	m, p, _, _ := setup(t)
	ip := netip.MustParseAddr("192.168.0.21")
	accepted, _ := m.Pair(currentPIN(t, p), ip, Client{})
	if !accepted.Accepted {
		t.Fatalf("Pair = %+v", accepted)
	}
	m.Drop(accepted.Conn)

	var both sync.WaitGroup
	queue := func(f func()) {
		both.Add(1)
		go func() {
			defer both.Done()
			f()
		}()
		time.Sleep(5 * time.Millisecond)
	}
	m.mu.Lock()
	queue(func() {
		if !m.Revoke() {
			t.Error("Revoke had no effect")
		}
	})
	queue(func() {
		if res, _ := m.Resume(accepted.Token, ip); res.Accepted {
			t.Error("the session came back after R")
		}
	})
	// A waiter that still finds the lock taken after 1 ms makes Go hand it over in the order of arrival.
	m.mu.Unlock()
	m.mu.Lock()
	time.Sleep(5 * time.Millisecond)
	m.mu.Unlock()
	both.Wait()
	if p.HasToken() || m.State() != Waiting {
		t.Fatalf("token valid = %v, state = %s; want an ended session", p.HasToken(), m.State())
	}
}
