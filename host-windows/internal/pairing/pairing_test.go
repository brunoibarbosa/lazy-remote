package pairing

import (
	"errors"
	"net/netip"
	"strings"
	"testing"
	"time"

	"lazy-remote/host-windows/internal/fakes"
	"lazy-remote/host-windows/internal/protocol"
)

// repeatingReader yields a deterministic, non-zero byte stream.
type repeatingReader struct{ b byte }

func (r *repeatingReader) Read(p []byte) (int, error) {
	for i := range p {
		p[i] = r.b
	}
	return len(p), nil
}

func newManager(t *testing.T) (*Manager, *fakes.FakeClock) {
	t.Helper()
	c := fakes.NewFakeClock(time.Date(2026, 12, 9, 12, 0, 0, 0, time.UTC))
	m, err := New(c, &repeatingReader{b: 0x5a})
	if err != nil {
		t.Fatalf("New: %v", err)
	}
	return m, c
}

func mustPIN(t *testing.T, m *Manager) [protocol.PINLength]byte {
	t.Helper()
	info, ok := m.PIN()
	if !ok {
		t.Fatal("PIN unavailable")
	}
	var pin [protocol.PINLength]byte
	copy(pin[:], info.Digits)
	return pin
}

// SPEC-002 AC-1 (format): the PIN has six decimal digits.
func TestPINFormat(t *testing.T) {
	m, _ := newManager(t)
	info, ok := m.PIN()
	if !ok {
		t.Fatal("PIN unavailable")
	}
	if len(info.Digits) != protocol.PINLength {
		t.Fatalf("PIN %q has length %d", info.Digits, len(info.Digits))
	}
	for _, r := range info.Digits {
		if r < '0' || r > '9' {
			t.Fatalf("PIN %q is not all digits", info.Digits)
		}
	}
}

func TestPINExpiresAndRegenerates(t *testing.T) {
	m, c := newManager(t)
	first, _ := m.PIN()
	c.Advance(PINValidity)
	second, ok := m.PIN()
	if !ok {
		t.Fatal("PIN unavailable after expiry")
	}
	// With a constant random source the digits repeat, but the validity window restarts.
	if second.Remaining <= PINValidity-time.Second {
		t.Fatalf("remaining after regeneration = %s, want near %s", second.Remaining, PINValidity)
	}
	if first.Digits != second.Digits {
		t.Log("deterministic source produced different digits; acceptable")
	}
}

// SPEC-002 AC-4: the PIN works until the last instant of the 10 minutes. After that it is refused, and the one
// generated in its place works.
func TestPINValidity(t *testing.T) {
	ip := netip.MustParseAddr("192.168.0.10")
	setup := func(t *testing.T, age time.Duration) (*Manager, [protocol.PINLength]byte) {
		t.Helper()
		digits := &repeatingReader{b: 0x5a}
		c := fakes.NewFakeClock(time.Date(2026, 12, 9, 12, 0, 0, 0, time.UTC))
		m, err := New(c, digits)
		if err != nil {
			t.Fatalf("New: %v", err)
		}
		pin := mustPIN(t, m)
		digits.b = 0x11 // from now on, a new PIN has other digits
		c.Advance(age)
		return m, pin
	}
	expect := func(t *testing.T, m *Manager, pin [protocol.PINLength]byte, want protocol.AuthRejectReason) {
		t.Helper()
		if res, err := m.Verify(pin, ip); err != nil || res.Reason != want {
			t.Fatalf("Verify = %+v, %v; want reason %d", res, err, want)
		}
	}

	t.Run("accepted until the last instant", func(t *testing.T) {
		m, pin := setup(t, PINValidity-time.Microsecond)
		if mustPIN(t, m) != pin {
			t.Fatal("the PIN on screen changed before its time")
		}
		expect(t, m, pin, 0)
	})
	t.Run("refused after it", func(t *testing.T) {
		m, expired := setup(t, PINValidity)
		expect(t, m, expired, protocol.AuthRejectPINInvalid)
		expect(t, m, mustPIN(t, m), 0)
	})
}

// SPEC-002 AC-5.
func TestWrongPINLockout(t *testing.T) {
	m, c := newManager(t)
	ip, other := netip.MustParseAddr("192.168.0.10"), netip.MustParseAddr("192.168.0.11")
	correct := mustPIN(t, m)
	wrong := correct
	wrong[0] ^= 1
	verify := func(pin [protocol.PINLength]byte, from netip.Addr, reason protocol.AuthRejectReason, retryAfter time.Duration) {
		t.Helper()
		res, err := m.Verify(pin, from)
		if err != nil {
			t.Fatalf("Verify: %v", err)
		}
		if res.Reason != reason || res.RetryAfterMS != uint32(retryAfter.Milliseconds()) {
			t.Fatalf("result = %+v, want reason %d and retry after %s", res, reason, retryAfter)
		}
	}

	// The fifth failure is still pin_invalid; the lockout starts with it.
	for range 5 {
		verify(wrong, ip, protocol.AuthRejectPINInvalid, 0)
	}
	// Even the correct PIN is refused, with the time left.
	verify(correct, ip, protocol.AuthRejectLockedOut, 5*time.Minute)
	c.Advance(time.Minute)
	verify(correct, ip, protocol.AuthRejectLockedOut, 4*time.Minute)
	verify(wrong, other, protocol.AuthRejectPINInvalid, 0)

	// After the lockout the count starts again.
	c.Advance(4 * time.Minute)
	for range 4 {
		verify(wrong, ip, protocol.AuthRejectPINInvalid, 0)
	}
	if res, err := m.Verify(correct, ip); err != nil || !res.Accepted() {
		t.Fatalf("correct PIN after the lockout = %+v, %v; want accepted", res, err)
	}
}

// SPEC-002 AC-3: a PIN works once. There is none during the session, and the next one is different.
func TestUsedPINIsRefused(t *testing.T) {
	random := &repeatingReader{b: 0x5a}
	m, err := New(fakes.NewFakeClock(time.Date(2026, 12, 9, 12, 0, 0, 0, time.UTC)), random)
	if err != nil {
		t.Fatalf("New: %v", err)
	}
	ip := netip.MustParseAddr("192.168.0.12")
	used := mustPIN(t, m)
	if res, err := m.Verify(used, ip); err != nil || !res.Accepted() {
		t.Fatalf("first use = %+v, %v; want accepted", res, err)
	}
	// With no PIN to guess, the attempts do not count for the lockout.
	for range LockoutThreshold {
		if res, err := m.Verify(used, ip); err != nil || res.Reason != protocol.AuthRejectPINExpired {
			t.Fatalf("second use during the session = %+v, %v; want pin_expired", res, err)
		}
	}
	random.b++
	if err := m.RegeneratePIN(); err != nil {
		t.Fatalf("RegeneratePIN: %v", err)
	}
	if res, err := m.Verify(used, ip); err != nil || res.Reason != protocol.AuthRejectPINInvalid {
		t.Fatalf("second use after the session = %+v, %v; want pin_invalid", res, err)
	}
	if res, err := m.Verify(mustPIN(t, m), ip); err != nil || !res.Accepted() {
		t.Fatalf("new PIN = %+v, %v; want accepted", res, err)
	}
}

// SPEC-002 AC-3: a successful pairing discards the PIN and issues a token.
func TestSuccessfulPINIssuesToken(t *testing.T) {
	m, _ := newManager(t)
	ip := netip.MustParseAddr("192.168.0.11")
	pin := mustPIN(t, m)
	res, err := m.Verify(pin, ip)
	if err != nil || !res.Accepted() {
		t.Fatalf("Verify correct PIN = %+v, %v", res, err)
	}
	m.mu.Lock()
	hasPIN := m.hasPIN
	m.mu.Unlock()
	if hasPIN {
		t.Fatal("PIN should be discarded after a successful pairing")
	}

	token, err := m.IssueToken()
	if err != nil {
		t.Fatalf("IssueToken: %v", err)
	}
	if !m.ValidateToken(token) {
		t.Fatal("issued token should be valid")
	}
	var other [protocol.TokenLength]byte
	other[0] = token[0] ^ 0xff
	if m.ValidateToken(other) {
		t.Fatal("different token must not validate")
	}
	m.InvalidateToken()
	if m.ValidateToken(token) {
		t.Fatal("token must be invalid after InvalidateToken")
	}
}

func TestRandomSourceFailure(t *testing.T) {
	c := fakes.NewFakeClock(time.Now())
	m, err := New(c, errorReader{})
	if !errors.Is(err, ErrRandomSource) {
		t.Fatalf("New with failing source = %v, want ErrRandomSource", err)
	}
	if m != nil {
		t.Fatal("manager should be nil on failure")
	}
}

type errorReader struct{}

func (errorReader) Read([]byte) (int, error) { return 0, errors.New("boom") }

func TestPINInfoString(t *testing.T) {
	m, _ := newManager(t)
	info, _ := m.PIN()
	if strings.TrimSpace(info.Digits) == "" {
		t.Fatal("empty PIN digits")
	}
}

// SPEC-002 AC-6: a successful pairing zeroes the failure counter of the IP, so wrong
// PINs before and after it never add up to a lockout.
func TestSuccessResetsTheFailureCounter(t *testing.T) {
	m, _ := newManager(t)
	ip := netip.MustParseAddr("192.168.0.12")
	wrong := [protocol.PINLength]byte{'0', '0', '0', '0', '0', '0'}

	for round := 1; round <= 3; round++ {
		correct := mustPIN(t, m)
		for attempt := 1; attempt < LockoutThreshold; attempt++ {
			res, err := m.Verify(wrong, ip)
			if err != nil || res.Reason != protocol.AuthRejectPINInvalid {
				t.Fatalf("round %d, wrong attempt %d = %+v, %v; want pin_invalid", round, attempt, res, err)
			}
		}
		res, err := m.Verify(correct, ip)
		if err != nil || !res.Accepted() {
			t.Fatalf("round %d, correct PIN = %+v, %v; want accepted", round, res, err)
		}
	}
}
