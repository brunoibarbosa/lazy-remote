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

// networkHost is a Manager that limits the PINs of the whole network, with what the tests of that limit need.
type networkHost struct {
	t       *testing.T
	m       *Manager
	clock   *fakes.FakeClock
	correct [protocol.PINLength]byte
	wrong   [protocol.PINLength]byte
	next    int
}

func newNetworkHost(t *testing.T) *networkHost {
	t.Helper()
	m, c := newManager(t)
	m.LimitAllPINs()
	h := &networkHost{t: t, m: m, clock: c, correct: mustPIN(t, m)}
	h.wrong = h.correct
	h.wrong[0] ^= 1
	return h
}

// ip returns an address that has not been used yet, so no IP is ever locked by itself.
func (h *networkHost) ip() netip.Addr {
	h.next++
	return netip.AddrFrom4([4]byte{10, 0, byte(h.next / 250), byte(h.next % 250)})
}

func (h *networkHost) verify(pin [protocol.PINLength]byte, from netip.Addr, want protocol.AuthRejectReason,
	retryAfter time.Duration) {
	h.t.Helper()
	res, err := h.m.Verify(pin, from)
	if err != nil || res.Reason != want || res.RetryAfterMS != uint32(retryAfter.Milliseconds()) {
		h.t.Fatalf("Verify = %+v, %v; want reason %d, retry after %s", res, err, want, retryAfter)
	}
}

// fail sends n wrong PINs, each from another IP, and requires every one to be checked.
func (h *networkHost) fail(n int) {
	h.t.Helper()
	for range n {
		h.verify(h.wrong, h.ip(), protocol.AuthRejectPINInvalid, 0)
	}
}

func (h *networkHost) refusing(want bool) {
	h.t.Helper()
	if until := h.m.PINsRefusedUntil(); until.IsZero() == want {
		h.t.Fatalf("PINs refused until %v, want refusing = %v", until, want)
	}
}

// SPEC-011 AC-17: the 20th wrong PIN within 5 minutes, adding up every IP, stops every PIN for 5 minutes, without
// checking it; then the count starts again from zero.
func TestWrongPINsOfEveryIPStopAllPINs(t *testing.T) {
	h := newNetworkHost(t)
	h.fail(NetworkLimitFailures - 1)
	h.refusing(false)
	h.fail(1) // the 20th is still answered as a wrong PIN; the refusal starts with it
	h.refusing(true)
	if want := h.clock.Now().Add(5 * time.Minute); !h.m.PINsRefusedUntil().Equal(want) {
		t.Fatalf("refused until %v, want %v", h.m.PINsRefusedUntil(), want)
	}

	h.verify(h.correct, h.ip(), protocol.AuthRejectLockedOut, 5*time.Minute)
	h.clock.Advance(time.Minute)
	h.verify(h.wrong, h.ip(), protocol.AuthRejectLockedOut, 4*time.Minute)
	h.clock.Advance(4*time.Minute - time.Millisecond)
	h.verify(h.correct, h.ip(), protocol.AuthRejectLockedOut, time.Millisecond)

	h.clock.Advance(time.Millisecond)
	h.refusing(false)
	h.fail(NetworkLimitFailures - 1)
	h.refusing(false)
	// The PIN refused during the block was never used up.
	h.verify(h.correct, h.ip(), 0, 0)
}

// SPEC-011 AC-17: only the wrong PINs of the last 5 minutes add up.
func TestOnlyRecentWrongPINsAddUp(t *testing.T) {
	h := newNetworkHost(t)
	h.fail(10)
	h.clock.Advance(3 * time.Minute)
	h.fail(9)
	h.clock.Advance(2 * time.Minute) // the first ten are now 5 minutes old
	h.fail(10)
	h.refusing(false)
	h.fail(1)
	h.refusing(true)
}

// SPEC-011 AC-17: the PIN of an IP that is already locked is not checked, a request with no PIN to guess is not a
// failure, and a successful pairing does not zero the count.
func TestWhatAddsUpForTheNetworkLimit(t *testing.T) {
	h := newNetworkHost(t)
	locked := h.ip()
	for range LockoutThreshold {
		h.verify(h.wrong, locked, protocol.AuthRejectPINInvalid, 0)
	}
	for range 3 * NetworkLimitFailures {
		h.verify(h.wrong, locked, protocol.AuthRejectLockedOut, LockoutDuration)
	}
	h.m.DiscardPIN() // as during a session
	for range 3 * NetworkLimitFailures {
		h.verify(h.wrong, h.ip(), protocol.AuthRejectPINExpired, 0)
	}
	if err := h.m.RegeneratePIN(); err != nil {
		t.Fatal(err)
	}
	h.fail(NetworkLimitFailures - LockoutThreshold - 1)
	h.verify(h.correct, h.ip(), 0, 0)
	if err := h.m.RegeneratePIN(); err != nil {
		t.Fatal(err)
	}
	h.refusing(false)
	h.fail(1)
	h.refusing(true)
}

// SPEC-011 AC-17: without the limit, wrong PINs from other IPs stop nobody.
func TestWithoutTheNetworkLimit(t *testing.T) {
	m, c := newManager(t)
	h := &networkHost{t: t, m: m, clock: c, correct: mustPIN(t, m)}
	h.wrong = h.correct
	h.wrong[0] ^= 1
	h.fail(2 * NetworkLimitFailures)
	h.refusing(false)
	h.verify(h.correct, h.ip(), 0, 0)
}

// SPEC-014 AC-8: turning the limit off ends a refusal going on and forgets the count, so nothing adds up until it is
// turned on again, from zero. The lockout of an IP holds through both.
func TestStopLimitingAllPINs(t *testing.T) {
	h := newNetworkHost(t)
	locked := h.ip()
	for range LockoutThreshold {
		h.verify(h.wrong, locked, protocol.AuthRejectPINInvalid, 0)
	}
	h.fail(NetworkLimitFailures - LockoutThreshold)
	h.refusing(true)

	h.m.StopLimitingAllPINs()
	h.refusing(false)
	h.verify(h.wrong, locked, protocol.AuthRejectLockedOut, LockoutDuration)
	h.fail(2 * NetworkLimitFailures)
	h.refusing(false)

	h.m.LimitAllPINs()
	h.verify(h.wrong, locked, protocol.AuthRejectLockedOut, LockoutDuration)
	h.fail(NetworkLimitFailures - 1)
	h.refusing(false)
	h.fail(1)
	h.refusing(true)
}

// SPEC-014 AC-8: LimitAllPINs starts from zero every time, also with wrong PINs counted and during a refusal.
func TestLimitAllPINsStartsFromZero(t *testing.T) {
	h := newNetworkHost(t)
	h.fail(NetworkLimitFailures - 1)
	h.m.LimitAllPINs()
	h.fail(NetworkLimitFailures - 1)
	h.refusing(false)
	h.fail(1)
	h.refusing(true)

	h.m.LimitAllPINs()
	h.refusing(false)
	h.fail(NetworkLimitFailures - 1)
	h.refusing(false)
	h.verify(h.correct, h.ip(), 0, 0)
}
