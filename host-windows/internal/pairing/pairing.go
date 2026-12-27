// Package pairing implements the host's PIN lifecycle, per-IP lockout, limit of
// wrong PINs over the whole network, and in-memory session token rules defined in
// docs/specs/SPEC-002-connection-pairing-and-session.md and
// docs/architecture/adr/ADR-0004-pairing-and-session-security.md.
package pairing

import (
	"crypto/subtle"
	"encoding/binary"
	"errors"
	"fmt"
	"io"
	"net/netip"
	"slices"
	"sync"
	"time"

	"lazy-remote/host-windows/internal/clock"
	"lazy-remote/host-windows/internal/protocol"
)

const (
	// PINValidity is how long a generated PIN stays valid without a successful pairing.
	PINValidity = 10 * time.Minute

	// LockoutThreshold is the number of consecutive PIN failures that locks an IP.
	LockoutThreshold = 5

	// LockoutDuration is how long an IP stays locked out after the threshold is reached.
	LockoutDuration = 5 * time.Minute

	// NetworkLimitFailures wrong PINs within NetworkLimitWindow, from any IP, stop every PIN for LockoutDuration. It
	// only applies while LimitAllPINs is in force.
	NetworkLimitFailures = 20
	NetworkLimitWindow   = 5 * time.Minute

	pinModulus = 1_000_000
	// pinRandomLimit is the largest multiple of pinModulus that fits in u32,
	// used for unbiased rejection sampling.
	pinRandomLimit = 4_294_000_000
)

// ErrRandomSource indicates the injected randomness source failed.
var ErrRandomSource = errors.New("pairing: random source failed")

// PINInfo describes the PIN currently shown by the host terminal.
type PINInfo struct {
	// Digits holds the six ASCII decimal digits.
	Digits string

	// Remaining is how long the PIN stays valid.
	Remaining time.Duration
}

// VerifyResult reports the outcome of a PIN verification.
type VerifyResult struct {
	// Reason is zero when the PIN was accepted; otherwise it is the protocol
	// rejection reason the host sends in AuthRejected.
	Reason protocol.AuthRejectReason

	// RetryAfterMS is the remaining lockout time for locked_out, otherwise zero.
	RetryAfterMS uint32
}

// Accepted reports whether the PIN matched the current valid PIN.
func (r VerifyResult) Accepted() bool {
	return r.Reason == 0
}

type ipState struct {
	failures      int
	lockedUntilUS uint64
}

// Manager owns the current PIN, the per-IP failure counters, and the session token.
// All values live only in memory and are never logged.
type Manager struct {
	clock  clock.Clock
	random io.Reader

	mu            sync.Mutex
	digits        [protocol.PINLength]byte
	generatedAtUS uint64
	hasPIN        bool
	pinGeneration uint64
	ipStates      map[netip.Addr]*ipState
	token         [protocol.TokenLength]byte
	tokenValid    bool

	limitAll bool
	// recentWrong is when each wrong PIN of the last NetworkLimitWindow was checked, from any IP.
	recentWrong []uint64
	// refusedUntilUS ends the refusal of every PIN; refusedUntil is that instant on the wall clock, to be shown.
	refusedUntilUS uint64
	refusedUntil   time.Time
}

// New creates a Manager and generates the first PIN.
func New(c clock.Clock, random io.Reader) (*Manager, error) {
	if c == nil {
		return nil, errors.New("pairing: clock is required")
	}
	if random == nil {
		return nil, errors.New("pairing: random source is required")
	}
	m := &Manager{clock: c, random: random, ipStates: make(map[netip.Addr]*ipState)}
	if err := m.RegeneratePIN(); err != nil {
		return nil, err
	}
	return m, nil
}

// PIN returns the current valid PIN, generating a fresh one when the previous
// expired and no session is active. The host terminal calls this every second.
func (m *Manager) PIN() (PINInfo, bool) {
	m.mu.Lock()
	defer m.mu.Unlock()
	if err := m.ensurePINLocked(); err != nil {
		return PINInfo{}, false
	}
	elapsedUS := m.clock.MonotonicMicros() - m.generatedAtUS
	remaining := PINValidity - time.Duration(elapsedUS)*time.Microsecond
	if remaining < 0 {
		remaining = 0
	}
	return PINInfo{Digits: string(m.digits[:]), Remaining: remaining}, true
}

// PINGeneration changes every time a new PIN is generated, so callers can tell
// that the one on screen was replaced.
func (m *Manager) PINGeneration() uint64 {
	m.mu.Lock()
	defer m.mu.Unlock()
	return m.pinGeneration
}

// RegeneratePIN discards any current PIN and creates a new one, starting a new
// validity window. It is called when the host returns to Waiting.
func (m *Manager) RegeneratePIN() error {
	m.mu.Lock()
	defer m.mu.Unlock()
	return m.regeneratePINLocked()
}

// DiscardPIN removes the current PIN without creating a new one. It is called
// when a session becomes active, because no PIN is shown during a session.
func (m *Manager) DiscardPIN() {
	m.mu.Lock()
	defer m.mu.Unlock()
	m.hasPIN = false
	m.digits = [protocol.PINLength]byte{}
	m.generatedAtUS = 0
}

// LimitAllPINs also adds up the wrong PINs of every IP and, after too many, refuses every PIN for a while. It is for a
// host where typing the PIN once gives access until the phone is removed. The count starts from zero: neither an older
// wrong PIN nor a refusal going on is kept.
func (m *Manager) LimitAllPINs() {
	m.mu.Lock()
	defer m.mu.Unlock()
	m.limitAll = true
	m.forgetWrongPINsLocked()
}

// StopLimitingAllPINs ends that limit, also in the middle of a refusal. The lockout of each IP is not touched.
func (m *Manager) StopLimitingAllPINs() {
	m.mu.Lock()
	defer m.mu.Unlock()
	m.limitAll = false
	m.forgetWrongPINsLocked()
}

// forgetWrongPINsLocked empties the count of the whole network and ends the refusal it caused.
func (m *Manager) forgetWrongPINsLocked() {
	m.recentWrong = nil
	m.refusedUntilUS, m.refusedUntil = 0, time.Time{}
}

// PINsRefusedUntil returns the wall-clock time until which every PIN is refused, or the zero time when PINs are taken.
func (m *Manager) PINsRefusedUntil() time.Time {
	m.mu.Lock()
	defer m.mu.Unlock()
	if m.clock.MonotonicMicros() >= m.refusedUntilUS {
		return time.Time{}
	}
	return m.refusedUntil
}

// Verify checks a PIN for the given source IP. It applies the refusal of every PIN and the lockout of the IP before
// looking at the PIN, counts only wrong-PIN attempts, and zeros the IP counter on success.
func (m *Manager) Verify(pin [protocol.PINLength]byte, remote netip.Addr) (VerifyResult, error) {
	m.mu.Lock()
	defer m.mu.Unlock()

	nowUS := m.clock.MonotonicMicros()
	if nowUS < m.refusedUntilUS {
		return VerifyResult{
			Reason:       protocol.AuthRejectLockedOut,
			RetryAfterMS: uint32((m.refusedUntilUS - nowUS) / 1000),
		}, nil
	}
	if st := m.ipStates[remote]; st != nil && st.lockedUntilUS > 0 && nowUS >= st.lockedUntilUS {
		// The lockout ended: the counter is zeroed.
		delete(m.ipStates, remote)
	}
	if st := m.ipStates[remote]; st != nil && st.lockedUntilUS > nowUS {
		return VerifyResult{
			Reason:       protocol.AuthRejectLockedOut,
			RetryAfterMS: uint32((st.lockedUntilUS - nowUS) / 1000),
		}, nil
	}

	if !m.hasPIN {
		return VerifyResult{Reason: protocol.AuthRejectPINExpired}, nil
	}
	if m.clock.MonotonicMicros()-m.generatedAtUS >= uint64(PINValidity/time.Microsecond) {
		// SPEC-002: an expired PIN is discarded and a new one is generated at once,
		// so the old PIN is reported as pin_invalid rather than pin_expired.
		if err := m.regeneratePINLocked(); err != nil {
			return VerifyResult{}, err
		}
	}

	if subtle.ConstantTimeCompare(pin[:], m.digits[:]) == 1 {
		delete(m.ipStates, remote)
		m.hasPIN = false
		m.digits = [protocol.PINLength]byte{}
		m.generatedAtUS = 0
		return VerifyResult{}, nil
	}

	st := m.ipStates[remote]
	if st == nil {
		st = &ipState{}
		m.ipStates[remote] = st
	}
	st.failures++
	if st.failures >= LockoutThreshold {
		st.lockedUntilUS = nowUS + uint64(LockoutDuration/time.Microsecond)
	}
	if m.limitAll {
		m.countWrongPINLocked(nowUS)
	}
	// The failure that reaches a limit is itself still reported as pin_invalid; the next
	// attempt receives locked_out (SPEC-002, Cenário 3).
	return VerifyResult{Reason: protocol.AuthRejectPINInvalid}, nil
}

// countWrongPINLocked adds a wrong PIN to those of the whole network. Reaching the limit refuses every PIN and starts
// the count again.
func (m *Manager) countWrongPINLocked(nowUS uint64) {
	window := uint64(NetworkLimitWindow / time.Microsecond)
	m.recentWrong = slices.DeleteFunc(m.recentWrong, func(at uint64) bool { return nowUS-at >= window })
	m.recentWrong = append(m.recentWrong, nowUS)
	if len(m.recentWrong) < NetworkLimitFailures {
		return
	}
	m.recentWrong = nil
	m.refusedUntilUS = nowUS + uint64(LockoutDuration/time.Microsecond)
	m.refusedUntil = m.clock.Now().Add(LockoutDuration)
}

// IssueToken creates a new random 256-bit session token and makes it the only
// valid token. The previous token, if any, becomes invalid.
func (m *Manager) IssueToken() ([protocol.TokenLength]byte, error) {
	var token [protocol.TokenLength]byte
	if _, err := io.ReadFull(m.random, token[:]); err != nil {
		return token, fmt.Errorf("%w: %v", ErrRandomSource, err)
	}
	m.mu.Lock()
	defer m.mu.Unlock()
	m.token = token
	m.tokenValid = true
	return token, nil
}

// ValidateToken reports whether token is the current valid session token.
func (m *Manager) ValidateToken(token [protocol.TokenLength]byte) bool {
	m.mu.Lock()
	defer m.mu.Unlock()
	return m.tokenValid && subtle.ConstantTimeCompare(token[:], m.token[:]) == 1
}

// InvalidateToken makes every previously issued token invalid.
func (m *Manager) InvalidateToken() {
	m.mu.Lock()
	defer m.mu.Unlock()
	m.tokenValid = false
	m.token = [protocol.TokenLength]byte{}
}

// HasToken reports whether a session token is currently valid.
func (m *Manager) HasToken() bool {
	m.mu.Lock()
	defer m.mu.Unlock()
	return m.tokenValid
}

func (m *Manager) ensurePINLocked() error {
	if !m.hasPIN {
		return m.regeneratePINLocked()
	}
	if m.clock.MonotonicMicros()-m.generatedAtUS >= uint64(PINValidity/time.Microsecond) {
		return m.regeneratePINLocked()
	}
	return nil
}

func (m *Manager) regeneratePINLocked() error {
	digits, err := m.randomPINLocked()
	if err != nil {
		return err
	}
	m.digits = digits
	m.generatedAtUS = m.clock.MonotonicMicros()
	m.hasPIN = true
	m.pinGeneration++
	return nil
}

func (m *Manager) randomPINLocked() ([protocol.PINLength]byte, error) {
	var digits [protocol.PINLength]byte
	var buf [4]byte
	for {
		if _, err := io.ReadFull(m.random, buf[:]); err != nil {
			return digits, fmt.Errorf("%w: %v", ErrRandomSource, err)
		}
		value := binary.BigEndian.Uint32(buf[:])
		if value >= pinRandomLimit {
			continue
		}
		n := value % pinModulus
		// Six decimal digits, zero-padded on the left (SPEC-002 AC-1).
		for i := protocol.PINLength - 1; i >= 0; i-- {
			digits[i] = byte('0' + n%10)
			n /= 10
		}
		return digits, nil
	}
}
