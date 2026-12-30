// Package session implements the host's single-session state machine, token
// invalidation, revocation, reconnect window, and the sessions that authorized
// phones start without a PIN, as defined in
// docs/specs/SPEC-002-connection-pairing-and-session.md and
// docs/specs/SPEC-006-session-termination.md.
package session

import (
	"errors"
	"log"
	"net/netip"
	"sync"
	"time"

	"lazy-remote/host-windows/internal/authorized"
	"lazy-remote/host-windows/internal/clock"
	"lazy-remote/host-windows/internal/pairing"
	"lazy-remote/host-windows/internal/protocol"
)

// State is the host session state shown by the terminal interface.
type State int

const (
	// Waiting means there is no session and a PIN is displayed.
	Waiting State = iota

	// Active means a client is authenticated and connected.
	Active

	// AwaitingReconnect means the connection dropped and the token is still
	// accepted until the reconnect window ends.
	AwaitingReconnect
)

// String returns the specification name of the state.
func (s State) String() string {
	switch s {
	case Waiting:
		return "Waiting"
	case Active:
		return "Active"
	case AwaitingReconnect:
		return "AwaitingReconnect"
	default:
		return "Unknown"
	}
}

// Notice identifies a user-visible terminal event with approved text in SPEC-006.
type Notice int

const (
	// NoticeNone means no notice.
	NoticeNone Notice = iota

	// NoticeEndedByHost is shown after the user presses R.
	NoticeEndedByHost

	// NoticeEndedByClient is shown after receiving Close(ended_by_client).
	NoticeEndedByClient
)

// Unlisted is why a phone that typed the PIN could not be added to the list of authorized phones.
type Unlisted int

const (
	// UnlistedNone means there is nothing to tell.
	UnlistedNone Unlisted = iota

	// UnlistedFull means that the list has no room.
	UnlistedFull

	// UnlistedUnsaved means that the list could not be written.
	UnlistedUnsaved
)

// Client is who asks for a session.
type Client struct {
	// Key identifies the certificate the phone presented; HasKey is false when it presented none.
	Key    authorized.Key
	HasKey bool

	// Name is the name the phone gave with its PIN.
	Name string
}

// ListView is what the terminal shows of the list of authorized phones.
type ListView struct {
	Phones []authorized.Phone

	// Path is the file of the list, and Unreadable reports that it could not be read.
	Path       string
	Unreadable bool

	// Unsaved are the names of the removed phones that would be back if the host were started again.
	Unsaved []string
}

// Snapshot is a point-in-time view used by the terminal adapter.
type Snapshot struct {
	State State

	// Now is the wall-clock instant of the snapshot, for the dates shown relative to today.
	Now time.Time

	// Session numbers the session, and is zero in Waiting. Every new session gets a new number, also one that takes the
	// place of another of the same phone; coming back after a drop keeps it. No number is used twice while the program
	// is open, so that a late click never ends another session (SPEC-014).
	Session uint64

	// Peer is the authenticated client address, without port.
	Peer netip.Addr

	// Since is the wall-clock instant the session became active.
	Since time.Time

	// ReconnectUntil is when the reconnect window ends in AwaitingReconnect.
	ReconnectUntil time.Time

	// ReconnectRemaining is the time left in the reconnect window.
	ReconnectRemaining time.Duration

	// PIN is present only in Waiting.
	PIN    pairing.PINInfo
	HasPIN bool

	// Phone is the name of the phone of the session, which may be empty.
	Phone string

	// PhoneListed reports that the phone of the session is on the list, so it can come back without a PIN.
	PhoneListed bool

	// Unlisted is why the phone of the session could not be listed.
	Unlisted Unlisted

	// List is the list of authorized phones; nil when every session needs a PIN.
	List *ListView

	// PINsRefusedUntil is when the host takes PINs again after too many wrong ones, or zero.
	PINsRefusedUntil time.Time
}

// Observer receives state changes and approved terminal notices. Implementations
// must not call back into the Manager.
type Observer interface {
	OnStateChange(Snapshot)
	OnNotice(Notice)
}

// AuthResult reports the outcome of Pair or Resume.
type AuthResult struct {
	Accepted bool
	// Authorized tells the phone that it may start the next session without a PIN.
	Authorized bool
	// Conn identifies the accepted connection. Drop and End* calls carry it so a
	// replaced connection cannot affect the session of the one that replaced it.
	Conn uint64
	// Session is the number of the session, as in Snapshot.
	Session      uint64
	Token        [protocol.TokenLength]byte
	Reason       protocol.AuthRejectReason
	RetryAfterMS uint32
}

// ErrNoObserver is returned when a Manager is created without an Observer.
var ErrNoObserver = errors.New("session: observer is required")

type windowWatch struct {
	generation uint64
	cancel     chan struct{}
}

// Manager serializes pairing, activation, drops, resumptions, and termination.
type Manager struct {
	clock    clock.Clock
	pairing  *pairing.Manager
	window   time.Duration
	observer Observer

	mu               sync.Mutex
	state            State
	peer             netip.Addr
	since            time.Time
	reconnectUntilUS uint64
	control          chan protocol.CloseReason
	windowWatch      *windowWatch
	windowGeneration uint64
	stopped          bool
	conn             uint64
	revoked          bool
	// sessions counts the sessions started since New: the one going on has the last number.
	sessions uint64

	// phones is the list of authorized phones; nil when every session needs a PIN.
	phones *authorized.List
	// client is who started the session, and unlisted why it could not be listed. A resumption keeps both.
	client   Client
	unlisted Unlisted
}

// Option changes who may start a session.
type Option func(*Manager)

// PINOnce makes the PIN needed only the first time: a phone that types it with a key is listed, and from then on starts
// sessions without it. Because a PIN then gives access until the phone is removed, the wrong PINs of the whole network
// are limited too. The Manager is the only user of the list from here on.
func PINOnce(phones *authorized.List) Option {
	return func(m *Manager) { m.useList(phones) }
}

// useList makes the PIN needed only the first time, with these authorized phones.
func (m *Manager) useList(phones *authorized.List) {
	m.phones = phones
	m.pairing.LimitAllPINs()
}

// NewPIN replaces the PIN at once, with its whole validity ahead: the previous one stops working, and no lockout is
// undone. It only works in Waiting and before Shutdown, and reports whether the PIN changed.
func (m *Manager) NewPIN() bool {
	return m.whileWaiting(func() bool {
		if err := m.pairing.RegeneratePIN(); err != nil {
			log.Printf("session: the PIN was not replaced: %v", err)
			return false
		}
		return true
	})
}

// RequirePINAlways makes every session need a PIN from here on, and ends the limit of wrong PINs of the whole network.
// The list of authorized phones is no longer used, and is neither changed nor written. It only works in Waiting and
// before Shutdown, and reports whether it did.
func (m *Manager) RequirePINAlways() bool {
	return m.whileWaiting(func() bool {
		m.phones = nil
		m.pairing.StopLimitingAllPINs()
		return true
	})
}

// RequirePINOnce is PINOnce for a Manager that is already running: the count of wrong PINs of the whole network starts
// from zero. It only works with a list, in Waiting and before Shutdown, and reports whether it did.
func (m *Manager) RequirePINOnce(phones *authorized.List) bool {
	return m.whileWaiting(func() bool {
		if phones == nil {
			return false
		}
		m.useList(phones)
		return true
	})
}

// whileWaiting makes a change that is only allowed between sessions, and tells the observer about it. It reports
// whether the change was made.
func (m *Manager) whileWaiting(change func() bool) bool {
	m.mu.Lock()
	if m.state != Waiting || m.stopped || !change() {
		m.mu.Unlock()
		return false
	}
	snap := m.snapshotLocked()
	m.mu.Unlock()
	m.observer.OnStateChange(snap)
	return true
}

// New creates a Manager in Waiting with the PIN already generated by pairing. Without options every session needs a
// PIN.
func New(c clock.Clock, p *pairing.Manager, reconnectWindow time.Duration, observer Observer,
	options ...Option) (*Manager, error) {
	if c == nil || p == nil {
		return nil, errors.New("session: clock and pairing are required")
	}
	if observer == nil {
		return nil, ErrNoObserver
	}
	if reconnectWindow <= 0 {
		return nil, errors.New("session: reconnect window must be positive")
	}
	m := &Manager{
		clock:    c,
		pairing:  p,
		window:   reconnectWindow,
		observer: observer,
		state:    Waiting,
	}
	for _, option := range options {
		option(m)
	}
	return m, nil
}

// State returns the current state.
func (m *Manager) State() State {
	m.mu.Lock()
	defer m.mu.Unlock()
	return m.state
}

// Snapshot returns a consistent view for rendering. In Waiting it may generate a
// new PIN when the previous one expired.
func (m *Manager) Snapshot() Snapshot {
	m.mu.Lock()
	defer m.mu.Unlock()
	return m.snapshotLocked()
}

// ReconnectRemaining returns the time left in the reconnect window.
func (m *Manager) ReconnectRemaining() time.Duration {
	m.mu.Lock()
	defer m.mu.Unlock()
	if m.state != AwaitingReconnect {
		return 0
	}
	now := m.clock.MonotonicMicros()
	if now >= m.reconnectUntilUS {
		return 0
	}
	return time.Duration(m.reconnectUntilUS-now) * time.Microsecond
}

// Pair verifies the PIN and, on success, starts an active session and issues a token. With the PIN only once, the phone
// is listed before Pair returns. The returned control channel receives the close reason when the session is replaced
// or ended by the host.
func (m *Manager) Pair(pin [protocol.PINLength]byte, remote netip.Addr,
	client Client) (AuthResult, <-chan protocol.CloseReason) {
	m.mu.Lock()
	if m.stopped {
		m.mu.Unlock()
		return AuthResult{Reason: protocol.AuthRejectPINExpired}, nil
	}
	if m.state != Waiting {
		// SPEC-002 AC-7: a session active or awaiting reconnect is busy. This is
		// checked before PIN verification and never counts as an IP failure.
		m.mu.Unlock()
		return AuthResult{Reason: protocol.AuthRejectSessionBusy}, nil
	}

	pinGeneration := m.pairing.PINGeneration()
	refusedUntil := m.pairing.PINsRefusedUntil()
	result, err := m.pairing.Verify(pin, remote)
	if err != nil || !result.Accepted() {
		// Verify replaces an expired PIN and may start to refuse every PIN; the terminal must show both.
		changed := m.pairing.PINGeneration() != pinGeneration || !m.pairing.PINsRefusedUntil().Equal(refusedUntil)
		snap := m.snapshotLocked()
		m.mu.Unlock()
		if changed {
			m.observer.OnStateChange(snap)
		}
		if err != nil {
			return AuthResult{Reason: protocol.AuthRejectPINExpired}, nil
		}
		return AuthResult{Reason: result.Reason, RetryAfterMS: result.RetryAfterMS}, nil
	}

	token, err := m.pairing.IssueToken()
	if err != nil {
		reason := protocol.AuthRejectPINInvalid
		if regenErr := m.pairing.RegeneratePIN(); regenErr != nil {
			reason = protocol.AuthRejectPINExpired
		}
		m.mu.Unlock()
		return AuthResult{Reason: reason}, nil
	}

	m.since = m.clock.Now()
	m.client = client
	m.client.Name = authorized.CleanName(client.Name)
	m.unlisted = m.listLocked()
	m.sessions++
	conn, control := m.activateLocked(remote)
	accepted := AuthResult{Accepted: true, Conn: conn, Session: m.sessions, Token: token, Authorized: m.listedLocked()}
	snap := m.snapshotLocked()
	m.mu.Unlock()
	m.observer.OnStateChange(snap)

	return accepted, control
}

// listLocked lists the phone that has just typed the PIN, or updates its entry, and returns why it was left out.
func (m *Manager) listLocked() Unlisted {
	if m.phones == nil || !m.client.HasKey {
		return UnlistedNone
	}
	err := m.phones.Authorize(m.client.Key, m.client.Name, m.clock.Now())
	switch {
	case err == nil || errors.Is(err, authorized.ErrUnreadable): // the terminal already says the list is unreadable
		return UnlistedNone
	case errors.Is(err, authorized.ErrFull):
		return UnlistedFull
	}
	log.Printf("session: the list of authorized phones was not written: %v", err)
	if m.listedLocked() {
		return UnlistedNone // only its name and the date of its last session were lost
	}
	return UnlistedUnsaved
}

// listedLocked reports whether the phone of the session can start the next one without a PIN.
func (m *Manager) listedLocked() bool {
	if m.phones == nil || !m.client.HasKey {
		return false
	}
	_, listed := m.phones.Find(m.client.Key)
	return listed
}

// StartAuthorized starts a session for a listed phone, without a PIN. A session of the same phone gives way to it with
// Close(replaced) and loses its token; during the session of another phone the host is busy. Checking the list and
// starting are one step, so a removal happens before or after, never in between.
func (m *Manager) StartAuthorized(remote netip.Addr, client Client) (AuthResult, <-chan protocol.CloseReason) {
	required := AuthResult{Reason: protocol.AuthRejectPINRequired}
	m.mu.Lock()
	own := client.HasKey && m.client.HasKey && client.Key == m.client.Key
	if m.state != Waiting && !own {
		m.mu.Unlock()
		return AuthResult{Reason: protocol.AuthRejectSessionBusy}, nil
	}
	var phone authorized.Phone
	listed := false
	if m.phones != nil && client.HasKey && !m.stopped {
		phone, listed = m.phones.Find(client.Key)
	}
	if !listed {
		m.mu.Unlock()
		return required, nil
	}
	// The new token replaces the one of the session that gives way.
	token, err := m.pairing.IssueToken()
	if err != nil {
		m.mu.Unlock()
		return required, nil
	}
	if m.state == Active {
		signal(m.control, protocol.CloseReplaced)
	}
	m.pairing.DiscardPIN()
	m.since = m.clock.Now()
	m.client = Client{Key: phone.Key, HasKey: true, Name: phone.Name}
	m.unlisted = UnlistedNone
	m.sessions++
	conn, control := m.activateLocked(remote)
	if err := m.phones.Use(phone.Key, m.since); err != nil {
		log.Printf("session: the list of authorized phones was not written: %v", err)
	}
	snap := m.snapshotLocked()
	m.mu.Unlock()
	m.observer.OnStateChange(snap)

	return AuthResult{Accepted: true, Authorized: true, Conn: conn, Session: snap.Session, Token: token}, control
}

// Resume validates a reconnection token. While AwaitingReconnect it reuses the
// same token; while Active it replaces the previous connection.
func (m *Manager) Resume(token [protocol.TokenLength]byte, remote netip.Addr) (AuthResult, <-chan protocol.CloseReason) {
	rejected := AuthResult{Reason: protocol.AuthRejectTokenInvalid}
	m.mu.Lock()
	if m.stopped || m.revoked || m.state == Waiting || !m.pairing.ValidateToken(token) {
		m.mu.Unlock()
		return rejected, nil
	}

	if m.state == AwaitingReconnect && m.clock.MonotonicMicros() >= m.reconnectUntilUS {
		m.finishLocked()
		snap := m.snapshotLocked()
		m.mu.Unlock()
		m.observer.OnStateChange(snap)
		return rejected, nil
	}

	if m.state == Active {
		signal(m.control, protocol.CloseReplaced)
	}
	conn, control := m.activateLocked(remote)
	accepted := AuthResult{Accepted: true, Conn: conn, Session: m.sessions, Token: token, Authorized: m.listedLocked()}
	snap := m.snapshotLocked()
	m.mu.Unlock()
	m.observer.OnStateChange(snap)
	return accepted, control
}

// Drop records that connection conn was lost. The token remains valid for the
// reconnect window. Calls from a replaced connection are ignored.
func (m *Manager) Drop(conn uint64) {
	m.mu.Lock()
	if conn != m.conn || m.state != Active || m.stopped {
		m.mu.Unlock()
		return
	}
	if m.revoked {
		// R was pressed before the loop saw the drop: finish the revocation.
		m.endAndUnlock(NoticeEndedByHost)
		return
	}
	m.state = AwaitingReconnect
	m.reconnectUntilUS = m.clock.MonotonicMicros() + uint64(m.window/time.Microsecond)
	m.control = nil
	m.windowGeneration++
	generation := m.windowGeneration
	watch := &windowWatch{generation: generation, cancel: make(chan struct{})}
	m.windowWatch = watch
	snap := m.snapshotLocked()
	m.mu.Unlock()

	m.observer.OnStateChange(snap)
	go m.awaitWindowEnd(generation)
}

// EndByClient handles Close(ended_by_client): the token is invalidated and the
// host returns to Waiting with a new PIN.
func (m *Manager) EndByClient(conn uint64) {
	m.end(conn, NoticeEndedByClient)
}

// EndByHost handles a completed local revocation: the token is invalidated and
// the host returns to Waiting with a new PIN.
func (m *Manager) EndByHost(conn uint64) {
	m.end(conn, NoticeEndedByHost)
}

// EndProtocolError invalidates the token after a protocol violation. The host
// returns to Waiting with a new PIN.
func (m *Manager) EndProtocolError(conn uint64) {
	m.end(conn, NoticeNone)
}

// Revoke requests immediate local revocation. The token is invalidated before it
// returns. In Active it also signals the session loop, which releases input,
// sends Close(ended_by_host) and finishes. In Waiting it has no effect.
func (m *Manager) Revoke() bool {
	m.mu.Lock()
	return m.revokeAndUnlock()
}

// EndSession is Revoke for the session with that number: it does nothing when the session is another one or there is
// none. Checking and ending are one step, so that a late click never ends the next session.
func (m *Manager) EndSession(number uint64) bool {
	m.mu.Lock()
	if !m.goingOnLocked(number) {
		m.mu.Unlock()
		return false
	}
	return m.revokeAndUnlock()
}

// goingOnLocked reports whether the session with that number is the one going on.
func (m *Manager) goingOnLocked(number uint64) bool {
	return m.state != Waiting && number == m.sessions
}

func (m *Manager) revokeAndUnlock() bool {
	switch m.state {
	case Active:
		m.revokeActiveLocked()
		m.mu.Unlock()
		return true
	case AwaitingReconnect:
		m.endAndUnlock(NoticeEndedByHost)
		return true
	default:
		m.mu.Unlock()
		return false
	}
}

// revokeActiveLocked invalidates the token and tells the connection of the active session to end it.
func (m *Manager) revokeActiveLocked() {
	m.revoked = true
	m.pairing.InvalidateToken()
	signal(m.control, protocol.CloseEndedByHost)
}

// RemovePhone takes a phone off the list and ends its session, in this order and as one step: a request of the same
// phone that arrives meanwhile finds it removed. It reports whether the phone was on the list.
func (m *Manager) RemovePhone(key authorized.Key) bool {
	m.mu.Lock()
	return m.removeAndUnlock(key)
}

// RemoveSessionPhone removes the phone of the current session, when it is listed, and ends the session.
func (m *Manager) RemoveSessionPhone() bool {
	m.mu.Lock()
	return m.removeSessionPhoneAndUnlock()
}

// EndAndRemove is RemoveSessionPhone for the session with that number: it does nothing when the session is another one
// or there is none. Checking and removing are one step, as in EndSession.
func (m *Manager) EndAndRemove(number uint64) bool {
	m.mu.Lock()
	if !m.goingOnLocked(number) {
		m.mu.Unlock()
		return false
	}
	return m.removeSessionPhoneAndUnlock()
}

func (m *Manager) removeSessionPhoneAndUnlock() bool {
	if m.state == Waiting || !m.client.HasKey {
		m.mu.Unlock()
		return false
	}
	return m.removeAndUnlock(m.client.Key)
}

func (m *Manager) removeAndUnlock(key authorized.Key) bool {
	if m.phones == nil || m.stopped || !m.phones.Remove(key) {
		m.mu.Unlock()
		return false
	}
	notice := NoticeNone
	if m.client.HasKey && m.client.Key == key {
		switch m.state {
		case Active:
			m.revokeActiveLocked()
		case AwaitingReconnect:
			m.finishLocked()
			notice = NoticeEndedByHost
		}
	}
	// The connection has been told to end before the disk is waited for.
	if err := m.phones.Save(); err != nil {
		log.Printf("session: the removal of an authorized phone was not written: %v", err)
	}
	snap := m.snapshotLocked()
	m.mu.Unlock()

	if notice != NoticeNone {
		m.observer.OnNotice(notice)
	}
	m.observer.OnStateChange(snap)
	return true
}

// Shutdown ends the host for good: the token and PIN are discarded at once and
// no new ones are issued. It reports whether a connection was told to send
// Close(host_shutdown).
func (m *Manager) Shutdown() bool {
	m.mu.Lock()
	defer m.mu.Unlock()
	active := m.state == Active
	if active {
		signal(m.control, protocol.CloseHostShutdown)
	}
	m.stopped = true
	m.pairing.InvalidateToken()
	m.pairing.DiscardPIN()
	m.stopWindowWatchLocked()
	m.state = Waiting
	m.peer = netip.Addr{}
	m.control = nil
	m.client, m.unlisted = Client{}, UnlistedNone
	return active
}

// signal never blocks: a pending reason already ends the connection.
func signal(control chan protocol.CloseReason, reason protocol.CloseReason) {
	select {
	case control <- reason:
	default:
	}
}

func (m *Manager) activateLocked(remote netip.Addr) (uint64, chan protocol.CloseReason) {
	m.stopWindowWatchLocked()
	m.conn++
	m.state = Active
	m.revoked = false
	m.peer = remote
	m.control = make(chan protocol.CloseReason, 1)
	return m.conn, m.control
}

func (m *Manager) end(conn uint64, notice Notice) {
	m.mu.Lock()
	if m.stopped || conn != m.conn || m.state == Waiting {
		m.mu.Unlock()
		return
	}
	m.endAndUnlock(notice)
}

// endAndUnlock ends the session under the lock that decided it, so that no resumption
// gets in between, and tells the observer after releasing the lock.
func (m *Manager) endAndUnlock(notice Notice) {
	m.finishLocked()
	snap := m.snapshotLocked()
	m.mu.Unlock()

	if notice != NoticeNone {
		m.observer.OnNotice(notice)
	}
	m.observer.OnStateChange(snap)
}

// finishLocked returns to Waiting with a new PIN.
func (m *Manager) finishLocked() {
	m.state = Waiting
	m.revoked = false
	m.peer = netip.Addr{}
	m.control = nil
	m.client, m.unlisted = Client{}, UnlistedNone
	m.pairing.InvalidateToken()
	m.stopWindowWatchLocked()
	// Without a new PIN the host reports pin_expired until the randomness source
	// works again; the session is still terminated (SPEC-006).
	_ = m.pairing.RegeneratePIN()
}

func (m *Manager) snapshotLocked() Snapshot {
	snap := Snapshot{
		State: m.state, Peer: m.peer, Since: m.since, Now: m.clock.Now(),
		Phone: m.client.Name, PhoneListed: m.listedLocked(), Unlisted: m.unlisted,
		PINsRefusedUntil: m.pairing.PINsRefusedUntil(),
	}
	if m.state != Waiting {
		snap.Session = m.sessions
	}
	if m.phones != nil {
		snap.List = &ListView{
			Phones: m.phones.Phones(), Path: m.phones.Path(),
			Unreadable: !m.phones.Readable(), Unsaved: m.phones.Unsaved(),
		}
	}
	switch m.state {
	case Waiting:
		if m.stopped {
			return snap
		}
		if info, ok := m.pairing.PIN(); ok {
			snap.PIN = info
			snap.HasPIN = true
		}
	case AwaitingReconnect:
		if now := m.clock.MonotonicMicros(); m.reconnectUntilUS > now {
			snap.ReconnectRemaining = time.Duration(m.reconnectUntilUS-now) * time.Microsecond
			snap.ReconnectUntil = m.clock.Now().Add(snap.ReconnectRemaining)
		}
	}
	return snap
}

func (m *Manager) awaitWindowEnd(generation uint64) {
	m.mu.Lock()
	watch := m.windowWatch
	if watch == nil || watch.generation != generation {
		m.mu.Unlock()
		return
	}
	cancel := watch.cancel
	m.mu.Unlock()

	timer := m.clock.NewTimer(m.window)
	defer timer.Stop()
	select {
	case <-timer.C():
	case <-cancel:
		return
	}

	m.mu.Lock()
	if m.stopped || m.state != AwaitingReconnect || m.windowGeneration != generation {
		m.mu.Unlock()
		return
	}
	m.finishLocked()
	snap := m.snapshotLocked()
	m.mu.Unlock()
	m.observer.OnStateChange(snap)
}

func (m *Manager) stopWindowWatchLocked() {
	if m.windowWatch != nil {
		close(m.windowWatch.cancel)
		m.windowWatch = nil
	}
}
