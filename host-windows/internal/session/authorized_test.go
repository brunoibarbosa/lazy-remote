package session

import (
	"errors"
	"net/netip"
	"slices"
	"sync"
	"testing"
	"time"

	"lazy-remote/host-windows/internal/authorized"
	"lazy-remote/host-windows/internal/fakes"
	"lazy-remote/host-windows/internal/pairing"
	"lazy-remote/host-windows/internal/protocol"
)

// memoryStore keeps what the list writes, and fails on demand.
type memoryStore struct {
	mu    sync.Mutex
	saved []authorized.Phone
	saves int
	err   error
}

func (s *memoryStore) Save(phones []authorized.Phone) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.err != nil {
		return s.err
	}
	s.saved, s.saves = slices.Clone(phones), s.saves+1
	return nil
}

func (*memoryStore) Path() string { return `C:\config\authorized-phones.json` }

func (s *memoryStore) fail(err error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.err = err
}

func (s *memoryStore) written() []authorized.Phone {
	s.mu.Lock()
	defer s.mu.Unlock()
	return slices.Clone(s.saved)
}

// sequenceReader yields consecutive bytes, so that every PIN and token is different.
type sequenceReader struct{ next byte }

func (r *sequenceReader) Read(p []byte) (int, error) {
	for i := range p {
		p[i] = r.next
		r.next++
	}
	return len(p), nil
}

var (
	ipA = netip.MustParseAddr("192.168.0.31")
	ipB = netip.MustParseAddr("192.168.0.32")
)

// phone is a client that presents the key n and, with a PIN, the name "Phone n".
func phone(n byte) Client {
	return Client{Key: authorized.Key{n}, HasKey: true, Name: "Phone " + string('0'+rune(n%10))}
}

type onceHost struct {
	t     *testing.T
	m     *Manager
	p     *pairing.Manager
	c     *fakes.FakeClock
	rec   *recorder
	store *memoryStore
	list  *authorized.List
}

// setupOnce is a host that asks the PIN only the first time, with the listed phones.
func setupOnce(t *testing.T, listed ...Client) onceHost {
	t.Helper()
	store := &memoryStore{}
	var phones []authorized.Phone
	for _, c := range listed {
		phones = append(phones, authorized.Phone{Name: c.Name, Key: c.Key})
	}
	return setupList(t, store, authorized.NewList(store, phones))
}

func setupList(t *testing.T, store *memoryStore, list *authorized.List) onceHost {
	t.Helper()
	c := fakes.NewFakeClock(time.Date(2026, 12, 24, 14, 32, 0, 0, time.UTC))
	p, err := pairing.New(c, &sequenceReader{})
	if err != nil {
		t.Fatalf("pairing.New: %v", err)
	}
	rec := &recorder{}
	m, err := New(c, p, 30*time.Second, rec, PINOnce(list))
	if err != nil {
		t.Fatalf("session.New: %v", err)
	}
	return onceHost{t: t, m: m, p: p, c: c, rec: rec, store: store, list: list}
}

// accept starts a session with the current PIN.
func (o onceHost) accept(client Client, ip netip.Addr) (AuthResult, <-chan protocol.CloseReason) {
	o.t.Helper()
	res, control := o.m.Pair(currentPIN(o.t, o.p), ip, client)
	if !res.Accepted {
		o.t.Fatalf("Pair refused: %+v", res)
	}
	return res, control
}

// enter starts a session without a PIN.
func (o onceHost) enter(client Client, ip netip.Addr) (AuthResult, <-chan protocol.CloseReason) {
	o.t.Helper()
	res, control := o.m.StartAuthorized(ip, client)
	if !res.Accepted || !res.Authorized {
		o.t.Fatalf("StartAuthorized = %+v, want an authorized session", res)
	}
	return res, control
}

func (o onceHost) refused(client Client, ip netip.Addr, want protocol.AuthRejectReason) {
	o.t.Helper()
	res, control := o.m.StartAuthorized(ip, client)
	if res.Accepted || res.Reason != want || control != nil {
		o.t.Fatalf("StartAuthorized = %+v, want reason %d", res, want)
	}
}

func (o onceHost) wrongPIN(ip netip.Addr, want protocol.AuthRejectReason) AuthResult {
	o.t.Helper()
	pin := currentPIN(o.t, o.p)
	pin[0] = '0' + (pin[0]-'0'+1)%10
	res, _ := o.m.Pair(pin, ip, phone(9))
	if res.Accepted || res.Reason != want {
		o.t.Fatalf("Pair with a wrong PIN = %+v, want reason %d", res, want)
	}
	return res
}

func (o onceHost) tokenRefused(token [protocol.TokenLength]byte) {
	o.t.Helper()
	if res, _ := o.m.Resume(token, ipA); res.Accepted || res.Reason != protocol.AuthRejectTokenInvalid {
		o.t.Fatalf("Resume with the old token = %+v", res)
	}
}

func signalled(t *testing.T, control <-chan protocol.CloseReason, want protocol.CloseReason) {
	t.Helper()
	select {
	case got := <-control:
		if got != want {
			t.Fatalf("connection told to close with %d, want %d", got, want)
		}
	default:
		t.Fatalf("connection not told to close with %d", want)
	}
}

func quiet(t *testing.T, control <-chan protocol.CloseReason) {
	t.Helper()
	select {
	case got := <-control:
		t.Fatalf("connection told to close with %d", got)
	default:
	}
}

func listedKeys(phones []authorized.Phone) []authorized.Key {
	var keys []authorized.Key
	for _, p := range phones {
		keys = append(keys, p.Key)
	}
	return keys
}

// SPEC-011 AC-2: with the PIN only once, the right PIN on a connection with a key lists the phone, which is written
// before the answer, and says it may come back without a PIN.
func TestRightPINListsThePhone(t *testing.T) {
	o := setupOnce(t)
	client := Client{Key: authorized.Key{1}, HasKey: true, Name: "Celular\x1b pessoal"}

	o.wrongPIN(ipA, protocol.AuthRejectPINInvalid)
	if len(o.store.written()) != 0 {
		t.Fatal("a wrong PIN listed the phone")
	}
	res, _ := o.accept(client, ipA)
	written := o.store.written()
	want := authorized.Phone{Name: "Celular pessoal", Key: authorized.Key{1}, Added: o.c.Now(), LastUsed: o.c.Now()}
	if !res.Authorized || len(written) != 1 || written[0] != want {
		t.Fatalf("authorized = %v, written = %+v; want %+v", res.Authorized, written, want)
	}
	if snap := o.m.Snapshot(); snap.Phone != "Celular pessoal" || !snap.PhoneListed || snap.Unlisted != UnlistedNone {
		t.Fatalf("snapshot = %+v", snap)
	}
}

// SPEC-011 AC-2: without a key the list does not change and the phone is not authorized.
func TestPhoneWithoutKeyIsNotListed(t *testing.T) {
	o := setupOnce(t)
	res, _ := o.accept(Client{Name: "Sem chave"}, ipA)
	if res.Authorized || len(o.store.written()) != 0 {
		t.Fatalf("authorized = %v, written = %v", res.Authorized, o.store.written())
	}
	if snap := o.m.Snapshot(); snap.Phone != "Sem chave" || snap.PhoneListed || snap.Unlisted != UnlistedNone {
		t.Fatalf("snapshot = %+v", snap)
	}
}

// SPEC-011 AC-2 and AC-3: asking for the PIN in every session, nobody is listed or authorized, not even on the way back
// after a drop, and nobody enters without a PIN.
func TestPINInEverySessionUsesNoList(t *testing.T) {
	m, p, _, _ := setup(t)
	client := phone(1)
	res, _ := m.Pair(currentPIN(t, p), ipA, client)
	if !res.Accepted || res.Authorized {
		t.Fatalf("Pair = %+v", res)
	}
	if snap := m.Snapshot(); snap.List != nil || snap.PhoneListed || snap.Phone != client.Name {
		t.Fatalf("snapshot = %+v", snap)
	}
	if m.RemoveSessionPhone() || m.RemovePhone(client.Key) || m.State() != Active {
		t.Fatal("there is nothing to remove without the list")
	}
	m.Drop(res.Conn)
	back, _ := m.Resume(res.Token, ipA)
	if !back.Accepted || back.Authorized {
		t.Fatalf("Resume = %+v", back)
	}
	if res, _ := m.StartAuthorized(ipB, phone(2)); res.Reason != protocol.AuthRejectSessionBusy {
		t.Fatalf("another phone = %+v, want session_busy", res)
	}
	if res, _ := m.StartAuthorized(ipA, client); res.Reason != protocol.AuthRejectPINRequired {
		t.Fatalf("the phone of the session = %+v, want pin_required", res)
	}
	m.Revoke()
	m.EndByHost(back.Conn)
	if res, _ := m.StartAuthorized(ipA, client); res.Reason != protocol.AuthRejectPINRequired {
		t.Fatalf("StartAuthorized = %+v, want pin_required", res)
	}
}

// SPEC-011 AC-3: a listed phone starts a session with a new token and the PIN shown before stops working; a key that is
// not listed and a connection without key are asked for the PIN.
func TestListedPhoneStartsWithoutPIN(t *testing.T) {
	o := setupOnce(t, phone(1))
	shown := currentPIN(t, o.p)

	o.refused(phone(2), ipA, protocol.AuthRejectPINRequired)
	o.refused(Client{Key: phone(1).Key}, ipA, protocol.AuthRejectPINRequired)
	o.refused(Client{}, ipA, protocol.AuthRejectPINRequired)
	if o.m.State() != Waiting || currentPIN(t, o.p) != shown {
		t.Fatal("a refusal changed the host")
	}

	res, control := o.enter(phone(1), ipA)
	if control == nil || res.Token == ([protocol.TokenLength]byte{}) || !o.p.ValidateToken(res.Token) {
		t.Fatalf("session = %+v", res)
	}
	if snap := o.rec.last(); snap.State != Active || snap.Peer != ipA || snap.Phone != "Phone 1" || !snap.PhoneListed ||
		snap.HasPIN || snap.Since != o.c.Now() {
		t.Fatalf("observer saw %+v", snap)
	}
	if got := o.store.written(); len(got) != 1 || got[0].LastUsed != o.c.Now() {
		t.Fatalf("last use not written: %+v", got)
	}
	o.m.EndByClient(res.Conn)
	if stale, _ := o.m.Pair(shown, ipA, phone(2)); stale.Reason != protocol.AuthRejectPINInvalid {
		t.Fatalf("the PIN shown before the session = %+v, want pin_invalid", stale)
	}
}

// SPEC-011: the answer to a resumption also tells whether the phone may come back without a PIN, and the session keeps
// the key it started with.
func TestResumptionKeepsThePhone(t *testing.T) {
	o := setupOnce(t)
	res, _ := o.accept(phone(1), ipA)
	o.m.Drop(res.Conn)
	back, control := o.m.Resume(res.Token, ipB)
	if !back.Accepted || !back.Authorized {
		t.Fatalf("Resume = %+v", back)
	}
	if !o.m.RemoveSessionPhone() {
		t.Fatal("the resumed session lost its phone")
	}
	signalled(t, control, protocol.CloseEndedByHost)
}

// SPEC-011 AC-5: asking for a PIN is not a wrong PIN, for the IP or for the network, and a listed phone enters from a
// locked IP without changing the counter or the lockout.
func TestWithoutPINNothingCountsAsAFailure(t *testing.T) {
	o := setupOnce(t, phone(1))
	for range pairing.LockoutThreshold {
		o.wrongPIN(ipA, protocol.AuthRejectPINInvalid)
	}
	o.c.Advance(time.Minute)
	res, _ := o.enter(phone(1), ipA)
	o.m.EndByClient(res.Conn)
	if got := o.wrongPIN(ipA, protocol.AuthRejectLockedOut); got.RetryAfterMS != 4*60*1000 {
		t.Fatalf("lockout changed: %+v", got)
	}

	for range pairing.LockoutThreshold - 1 {
		o.wrongPIN(ipB, protocol.AuthRejectPINInvalid)
	}
	for range 2 * pairing.NetworkLimitFailures {
		o.refused(phone(2), ipB, protocol.AuthRejectPINRequired)
	}
	o.wrongPIN(ipB, protocol.AuthRejectPINInvalid) // the fifth of this IP, so it was not locked before
	o.wrongPIN(ipB, protocol.AuthRejectLockedOut)
	if !o.m.Snapshot().PINsRefusedUntil.IsZero() {
		t.Fatal("refusals without PIN counted for the network")
	}
}

// SPEC-011 AC-17: after 20 wrong PINs from several IPs, PINs are refused, the terminal is told, a listed phone still
// enters and the session is not affected.
func TestNetworkLimitLeavesListedPhonesAlone(t *testing.T) {
	o := setupOnce(t, phone(1))
	ip := func(i int) netip.Addr { return netip.AddrFrom4([4]byte{10, 0, 0, byte(i)}) }
	for i := range pairing.NetworkLimitFailures {
		o.wrongPIN(ip(i+1), protocol.AuthRejectPINInvalid)
	}
	until := o.c.Now().Add(pairing.LockoutDuration)
	if snap := o.rec.last(); !snap.PINsRefusedUntil.Equal(until) {
		t.Fatalf("observer saw refused until %v, want %v", snap.PINsRefusedUntil, until)
	}
	res, control := o.enter(phone(1), ip(1))
	quiet(t, control)
	pair, _ := o.m.Pair([protocol.PINLength]byte{}, ip(50), phone(2))
	if pair.Reason != protocol.AuthRejectSessionBusy {
		t.Fatalf("PIN during the session = %+v", pair)
	}
	o.m.EndByClient(res.Conn)
	if got := o.wrongPIN(ip(50), protocol.AuthRejectLockedOut); got.RetryAfterMS != 5*60*1000 {
		t.Fatalf("refusal = %+v", got)
	}
	o.c.Advance(pairing.LockoutDuration)
	o.accept(phone(2), ip(50))
}

// SPEC-011 AC-17: asking for the PIN in every session, wrong PINs from other IPs do not stop one.
func TestPINInEverySessionHasNoNetworkLimit(t *testing.T) {
	m, p, _, _ := setup(t)
	for i := range pairing.NetworkLimitFailures {
		pin := currentPIN(t, p)
		pin[0] = '0' + (pin[0]-'0'+1)%10
		m.Pair(pin, netip.AddrFrom4([4]byte{10, 0, 0, byte(i + 1)}), Client{})
	}
	if res, _ := m.Pair(currentPIN(t, p), ipA, Client{}); !res.Accepted {
		t.Fatalf("Pair = %+v", res)
	}
}

// SPEC-011 AC-6: during the session of another phone, or of a phone without key, the request is refused as busy.
func TestAnotherPhoneFindsTheHostBusy(t *testing.T) {
	type starter func(o onceHost) (AuthResult, <-chan protocol.CloseReason)
	for name, start := range map[string]starter{
		"listed phone": func(o onceHost) (AuthResult, <-chan protocol.CloseReason) {
			return o.enter(phone(1), ipA)
		},
		"phone without key": func(o onceHost) (AuthResult, <-chan protocol.CloseReason) {
			return o.accept(Client{}, ipA)
		},
	} {
		t.Run(name, func(t *testing.T) {
			o := setupOnce(t, phone(1), phone(2))
			res, control := start(o)
			for _, other := range []Client{phone(2), phone(3), {}} {
				o.refused(other, ipB, protocol.AuthRejectSessionBusy)
			}
			o.m.Drop(res.Conn)
			o.refused(phone(2), ipB, protocol.AuthRejectSessionBusy)
			if back, _ := o.m.Resume(res.Token, ipA); !back.Accepted {
				t.Fatalf("the session was affected: %+v", back)
			}
			quiet(t, control)
		})
	}
}

// SPEC-011 AC-6: a request of the phone of the session ends it with Close(replaced), its token stops working and a new
// session starts, also while the host awaits reconnection.
func TestSamePhoneReplacesItsSession(t *testing.T) {
	o := setupOnce(t, phone(1))
	old, oldControl := o.enter(phone(1), ipA)
	o.c.Advance(time.Minute)
	next, control := o.enter(phone(1), ipB)

	signalled(t, oldControl, protocol.CloseReplaced)
	if next.Conn == old.Conn || next.Token == old.Token {
		t.Fatalf("the new session repeats the old one: %+v and %+v", old, next)
	}
	o.tokenRefused(old.Token)
	o.m.Drop(old.Conn)
	o.m.EndByClient(old.Conn)
	if snap := o.m.Snapshot(); snap.State != Active || snap.Peer != ipB || snap.Since != o.c.Now() {
		t.Fatalf("the old connection touched the new session: %+v", snap)
	}

	o.m.Drop(next.Conn)
	third, _ := o.enter(phone(1), ipA)
	quiet(t, control)
	o.tokenRefused(next.Token)
	if o.m.State() != Active || !o.p.ValidateToken(third.Token) {
		t.Fatal("the third session did not start")
	}
	// The window of the dropped session is gone.
	o.c.Advance(time.Minute)
	if o.m.State() != Active {
		t.Fatalf("state = %s, want Active", o.m.State())
	}
}

// SPEC-011 AC-7: X takes the phone off the list and ends its session as R, without asking; its next request is told to
// use a PIN.
func TestRemoveSessionPhone(t *testing.T) {
	o := setupOnce(t, phone(1), phone(2))
	res, control := o.enter(phone(1), ipA)
	if !o.m.RemoveSessionPhone() {
		t.Fatal("X had no effect")
	}
	signalled(t, control, protocol.CloseEndedByHost)
	if o.p.HasToken() {
		t.Fatal("the token is still valid")
	}
	o.refused(phone(1), ipA, protocol.AuthRejectPINRequired)
	o.m.EndByHost(res.Conn)
	o.refused(phone(1), ipA, protocol.AuthRejectPINRequired)
	if got := listedKeys(o.store.written()); !slices.Equal(got, []authorized.Key{phone(2).Key}) {
		t.Fatalf("written = %v, want only phone 2", got)
	}
	if o.m.State() != Waiting || !slices.Equal(o.rec.notices, []Notice{NoticeEndedByHost}) {
		t.Fatalf("state = %s, notices = %v", o.m.State(), o.rec.notices)
	}
}

// SPEC-011 AC-7: X also works while the host awaits reconnection.
func TestRemoveWhileAwaitingReconnect(t *testing.T) {
	o := setupOnce(t, phone(1))
	res, _ := o.enter(phone(1), ipA)
	o.m.Drop(res.Conn)
	if !o.m.RemoveSessionPhone() {
		t.Fatal("X had no effect")
	}
	o.tokenRefused(res.Token)
	o.refused(phone(1), ipA, protocol.AuthRejectPINRequired)
	if o.m.State() != Waiting || !o.rec.last().HasPIN || len(o.store.written()) != 0 ||
		!slices.Equal(o.rec.notices, []Notice{NoticeEndedByHost}) {
		t.Fatalf("state = %s, snapshot %+v, notices %v", o.m.State(), o.rec.last(), o.rec.notices)
	}
}

// SPEC-011 AC-7: R ends the session and keeps the phone, which comes back without a PIN.
func TestRevokeKeepsThePhone(t *testing.T) {
	o := setupOnce(t, phone(1))
	res, control := o.enter(phone(1), ipA)
	o.m.Revoke()
	signalled(t, control, protocol.CloseEndedByHost)
	o.m.EndByHost(res.Conn)
	o.enter(phone(1), ipA)
}

// SPEC-011 AC-7: X only removes the listed phone of a session.
func TestRemoveSessionPhoneWithoutListedPhone(t *testing.T) {
	o := setupOnce(t, phone(1))
	if o.m.RemoveSessionPhone() {
		t.Fatal("X removed something with no session")
	}
	res, control := o.accept(Client{Name: "Sem chave"}, ipA)
	if o.m.RemoveSessionPhone() || o.m.State() != Active {
		t.Fatal("X acted on a session without a listed phone")
	}
	quiet(t, control)
	if !o.p.ValidateToken(res.Token) || len(o.m.Snapshot().List.Phones) != 1 {
		t.Fatal("X changed the session or the list")
	}
}

// SPEC-011 AC-7: removing by number works in the waiting state and also when the session of that phone has just
// started; the session of another phone goes on.
func TestRemovePhone(t *testing.T) {
	o := setupOnce(t, phone(1), phone(2), phone(3))
	if !o.m.RemovePhone(phone(2).Key) || o.m.RemovePhone(phone(2).Key) {
		t.Fatal("phone 2 is removed once")
	}
	if got := listedKeys(o.rec.last().List.Phones); !slices.Equal(got, []authorized.Key{phone(1).Key, phone(3).Key}) {
		t.Fatalf("observer saw %v", got)
	}
	res, control := o.enter(phone(1), ipA)
	if !o.m.RemovePhone(phone(3).Key) {
		t.Fatal("phone 3 was not removed")
	}
	quiet(t, control)
	if o.m.State() != Active || !o.p.ValidateToken(res.Token) {
		t.Fatal("removing another phone ended the session")
	}
	if !o.m.RemovePhone(phone(1).Key) {
		t.Fatal("phone 1 was not removed")
	}
	signalled(t, control, protocol.CloseEndedByHost)
	o.tokenRefused(res.Token)
}

// SPEC-011 AC-7 and Casos-limite: whatever the order of a removal and the requests of the same phone, the phone has no
// session afterwards and is told to use a PIN.
func TestRemovalRacesWithRequestsOfTheSamePhone(t *testing.T) {
	const requests = 4
	for round := range 400 {
		o := setupOnce(t, phone(1))
		remove := func() bool { return o.m.RemovePhone(phone(1).Key) }
		var controls []<-chan protocol.CloseReason
		if round%2 == 0 {
			// X needs the session it ends.
			_, control := o.enter(phone(1), ipA)
			controls = append(controls, control)
			remove = o.m.RemoveSessionPhone
		}

		var mu sync.Mutex
		var all sync.WaitGroup
		start := make(chan struct{})
		together := func(f func()) {
			all.Add(1)
			go func() {
				defer all.Done()
				<-start
				f()
			}()
		}
		for range requests {
			together(func() {
				res, control := o.m.StartAuthorized(ipB, phone(1))
				mu.Lock()
				defer mu.Unlock()
				if res.Accepted {
					controls = append(controls, control)
				} else if res.Reason != protocol.AuthRejectPINRequired {
					t.Errorf("refused with %d", res.Reason)
				}
			})
		}
		together(func() {
			if !remove() {
				t.Error("the removal had no effect")
			}
		})
		close(start)
		all.Wait()

		for _, control := range controls {
			select {
			case <-control:
			default:
				t.Fatalf("round %d: a session of the removed phone goes on", round)
			}
		}
		if o.p.HasToken() {
			t.Fatalf("round %d: a token of the removed phone is still valid", round)
		}
		o.refused(phone(1), ipA, protocol.AuthRejectPINRequired)
		if t.Failed() {
			return
		}
	}
}

// SPEC-011 AC-8: a write that fails does not stop a listed phone, which stays authorized, with and without a PIN.
func TestUnwrittenNameOrDateDoesNotStopAListedPhone(t *testing.T) {
	o := setupOnce(t, phone(1))
	o.store.fail(errors.New("disk full"))
	res, _ := o.enter(phone(1), ipA)
	o.m.EndByClient(res.Conn)

	renamed := phone(1)
	renamed.Name = "New name"
	again, _ := o.accept(renamed, ipA)
	if !again.Authorized {
		t.Fatalf("Pair = %+v", again)
	}
	if snap := o.m.Snapshot(); !snap.PhoneListed || snap.Unlisted != UnlistedNone || snap.Phone != "New name" {
		t.Fatalf("snapshot = %+v", snap)
	}
}

// A new phone that cannot be written is not listed, and the terminal is told.
func TestUnwrittenNewPhoneIsNotListed(t *testing.T) {
	o := setupOnce(t, phone(1))
	o.store.fail(errors.New("disk full"))
	res, _ := o.accept(phone(2), ipA)
	snap := o.m.Snapshot()
	if res.Authorized || snap.PhoneListed || snap.Unlisted != UnlistedUnsaved || len(snap.List.Phones) != 1 {
		t.Fatalf("authorized = %v, snapshot = %+v", res.Authorized, snap)
	}
	o.m.EndByClient(res.Conn)
	if snap := o.m.Snapshot(); snap.Unlisted != UnlistedNone || snap.Phone != "" {
		t.Fatalf("the next screen keeps the session that ended: %+v", snap)
	}
}

// SPEC-011 AC-10: with 9 phones listed, the tenth enters with the PIN and is not authorized.
func TestFullListLeavesTheTenthPhoneOut(t *testing.T) {
	var listed []Client
	for i := range authorized.MaxPhones {
		listed = append(listed, phone(byte(i+1)))
	}
	o := setupOnce(t, listed...)
	res, _ := o.accept(phone(10), ipA)
	snap := o.m.Snapshot()
	if res.Authorized || snap.Unlisted != UnlistedFull || len(snap.List.Phones) != authorized.MaxPhones {
		t.Fatalf("authorized = %v, snapshot = %+v", res.Authorized, snap)
	}
	o.m.EndByClient(res.Conn)
	o.refused(phone(10), ipA, protocol.AuthRejectPINRequired)
}

// SPEC-011 AC-9: with a list that cannot be read, nobody enters without a PIN and nobody is authorized.
func TestUnreadableListAuthorizesNobody(t *testing.T) {
	store := &memoryStore{}
	o := setupList(t, store, authorized.NewUnreadableList(store))
	o.refused(phone(1), ipA, protocol.AuthRejectPINRequired)
	res, _ := o.accept(phone(1), ipA)
	snap := o.m.Snapshot()
	if res.Authorized || snap.Unlisted != UnlistedNone || !snap.List.Unreadable || snap.List.Path != store.Path() {
		t.Fatalf("authorized = %v, snapshot = %+v", res.Authorized, snap)
	}
	if o.m.RemoveSessionPhone() || store.saves != 0 {
		t.Fatalf("the unreadable list was used: %d writes", store.saves)
	}
}

// A removal that cannot be written holds while the host runs, and the terminal is told whose it was.
func TestUnwrittenRemovalHolds(t *testing.T) {
	o := setupOnce(t, phone(1))
	o.store.fail(errors.New("disk full"))
	_, control := o.enter(phone(1), ipA)
	o.m.RemoveSessionPhone()
	signalled(t, control, protocol.CloseEndedByHost)
	if got := o.rec.last().List.Unsaved; !slices.Equal(got, []string{"Phone 1"}) {
		t.Fatalf("unsaved = %q", got)
	}
	o.refused(phone(1), ipA, protocol.AuthRejectPINRequired)
}

// After a shutdown nobody starts a session and nothing is removed.
func TestShutdownStopsAuthorizedSessions(t *testing.T) {
	o := setupOnce(t, phone(1))
	o.m.Shutdown()
	o.refused(phone(1), ipA, protocol.AuthRejectPINRequired)
	if o.m.RemovePhone(phone(1).Key) || o.p.HasToken() {
		t.Fatal("the host acted after the shutdown")
	}
}
