package pairing

import (
	"bytes"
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

func TestWrongPINLockout(t *testing.T) {
	m, c := newManager(t)
	ip := netip.MustParseAddr("192.168.0.10")
	wrong := [protocol.PINLength]byte{'0', '0', '0', '0', '0', '0'}
	correct := mustPIN(t, m)
	if bytes.Equal(wrong[:], correct[:]) {
		wrong[0] = '1'
	}

	for i := 1; i < LockoutThreshold; i++ {
		res, err := m.Verify(wrong, ip)
		if err != nil {
			t.Fatalf("Verify %d: %v", i, err)
		}
		if res.Reason != protocol.AuthRejectPINInvalid {
			t.Fatalf("attempt %d reason = %d, want pin_invalid", i, res.Reason)
		}
	}
	// Fifth failure is still pin_invalid; the next attempt is locked out.
	if _, err := m.Verify(wrong, ip); err != nil {
		t.Fatalf("Verify 5: %v", err)
	}
	res, err := m.Verify(wrong, ip)
	if err != nil {
		t.Fatalf("Verify locked: %v", err)
	}
	if res.Reason != protocol.AuthRejectLockedOut || res.RetryAfterMS == 0 {
		t.Fatalf("locked result = %+v, want locked_out with retry", res)
	}

	c.Advance(LockoutDuration)
	res, err = m.Verify(correct, ip)
	if err != nil {
		t.Fatalf("Verify after lockout: %v", err)
	}
	if !res.Accepted() {
		t.Fatalf("correct PIN after lockout rejected: %+v", res)
	}
}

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
