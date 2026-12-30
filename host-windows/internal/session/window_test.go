package session

import (
	"errors"
	"net/netip"
	"slices"
	"testing"
	"time"

	"lazy-remote/host-windows/internal/authorized"
	"lazy-remote/host-windows/internal/fakes"
	"lazy-remote/host-windows/internal/pairing"
	"lazy-remote/host-windows/internal/protocol"
)

// These tests cover what the window of the host asks of the Manager (docs/specs/SPEC-014-windows-window.md).

// switchReader is a randomness source that yields consecutive bytes until it is told to fail.
type switchReader struct {
	sequenceReader
	broken bool
}

func (r *switchReader) Read(p []byte) (int, error) {
	if r.broken {
		return 0, errors.New("no randomness")
	}
	return r.sequenceReader.Read(p)
}

// count is how many times the observer was told of a change.
func (r *recorder) count() int {
	r.mu.Lock()
	defer r.mu.Unlock()
	return len(r.states)
}

// at is an address of the local network.
func at(n byte) netip.Addr { return netip.AddrFrom4([4]byte{192, 168, 1, n}) }

// setupAlways is a host that asks the PIN in every session, whose list is ready to be used.
func setupAlways(t *testing.T, listed ...Client) onceHost {
	t.Helper()
	o := setupOnce(t, listed...)
	if !o.m.RequirePINAlways() {
		t.Fatal("RequirePINAlways refused in Waiting")
	}
	return o
}

// SPEC-014 AC-13 and AC-16: each session has a number of its own, which coming back after a drop keeps, and there is
// none while the host waits. The connection that was accepted knows it too.
func TestSessionNumbers(t *testing.T) {
	o := setupOnce(t, phone(1))
	seen := []uint64{0}
	current := func(what string) uint64 {
		t.Helper()
		snap := o.m.Snapshot()
		if snap.Session != o.rec.last().Session {
			t.Fatalf("%s: the observer was told session %d, not %d", what, o.rec.last().Session, snap.Session)
		}
		return snap.Session
	}
	newSession := func(what string) uint64 {
		t.Helper()
		n := current(what)
		if n == 0 || slices.Contains(seen, n) {
			t.Fatalf("%s: session %d, want a new number after %v", what, n, seen)
		}
		seen = append(seen, n)
		return n
	}
	same := func(what string, want uint64) {
		t.Helper()
		if got := current(what); got != want {
			t.Fatalf("%s: session %d, want %d", what, got, want)
		}
	}

	if n := o.m.Snapshot().Session; n != 0 {
		t.Fatalf("waiting: session %d, want none", n)
	}
	told := func(what string, res AuthResult, want uint64) {
		t.Helper()
		if res.Session != want {
			t.Fatalf("%s: the connection was told session %d, want %d", what, res.Session, want)
		}
	}
	res, _ := o.accept(phone(2), ipA)
	first := newSession("PIN")
	told("PIN", res, first)
	o.m.Drop(res.Conn)
	same("drop", first)
	back, _ := o.m.Resume(res.Token, ipA)
	same("back after the drop", first)
	told("back after the drop", back, first)
	if back.Conn == res.Conn {
		t.Fatal("the resumption kept the connection, so this test proves nothing")
	}
	live, _ := o.m.Resume(res.Token, ipB)
	same("resumption over the live connection", first)
	told("resumption over the live connection", live, first)
	o.m.EndByClient(live.Conn)
	same("ended by the phone", 0)

	alone, _ := o.enter(phone(1), ipA)
	told("without a PIN", alone, newSession("without a PIN"))
	replaced, _ := o.enter(phone(1), ipB)
	told("in the place of another", replaced, newSession("in the place of another session of the phone"))
	o.m.Drop(replaced.Conn)
	again, _ := o.enter(phone(1), ipA)
	told("in the place of one that was waiting", again, newSession("in the place of one that was waiting"))
	o.m.EndByHost(again.Conn)
	same("ended by the host", 0)

	o.accept(phone(2), ipA)
	newSession("PIN again")
	o.m.Shutdown()
	if n := o.m.Snapshot().Session; n != 0 {
		t.Fatalf("shut down: session %d, want none", n)
	}
}

// SPEC-014 AC-2: a new PIN at once, with 10 minutes, instead of the previous one; no lockout is undone.
func TestNewPIN(t *testing.T) {
	o := setupOnce(t)
	for range pairing.LockoutThreshold {
		o.wrongPIN(ipB, protocol.AuthRejectPINInvalid)
	}
	old := currentPIN(t, o.p)
	o.c.Advance(4 * time.Minute)
	told := o.rec.count()

	if !o.m.NewPIN() {
		t.Fatal("NewPIN refused in Waiting")
	}
	snap := o.rec.last()
	if o.rec.count() != told+1 || !snap.HasPIN || snap.PIN.Digits == string(old[:]) ||
		snap.PIN.Remaining != pairing.PINValidity {
		t.Fatalf("observer told %d times, last snapshot %+v", o.rec.count()-told, snap)
	}
	if res, _ := o.m.Pair(old, ipA, Client{}); res.Reason != protocol.AuthRejectPINInvalid {
		t.Fatalf("Pair with the replaced PIN = %+v", res)
	}
	o.wrongPIN(ipB, protocol.AuthRejectLockedOut)
	res, _ := o.accept(Client{}, ipA)
	o.m.EndByClient(res.Conn)
}

// SPEC-014 AC-2: a new PIN doesn't end the refusal of all PINs that many wrong ones caused.
func TestNewPINKeepsTheNetworkLimit(t *testing.T) {
	o := setupOnce(t)
	for n := range pairing.NetworkLimitFailures {
		o.wrongPIN(at(byte(100+n)), protocol.AuthRejectPINInvalid)
	}
	until := o.m.Snapshot().PINsRefusedUntil
	if until.IsZero() {
		t.Fatal("no refusal going on, so this test proves nothing")
	}
	if !o.m.NewPIN() {
		t.Fatal("NewPIN refused in Waiting")
	}
	if got := o.rec.last().PINsRefusedUntil; !got.Equal(until) {
		t.Fatalf("refusing PINs until %v, want %v", got, until)
	}
	if res, _ := o.m.Pair(currentPIN(t, o.p), ipA, Client{}); res.Reason != protocol.AuthRejectLockedOut {
		t.Fatalf("Pair with the new PIN during the refusal = %+v", res)
	}
	o.c.Advance(until.Sub(o.c.Now()))
	o.accept(Client{}, ipA)
}

// SPEC-014 AC-2: NewPIN does nothing during a session, after Shutdown, or without randomness.
func TestNewPINRefused(t *testing.T) {
	random := &switchReader{}
	c := fakes.NewFakeClock(time.Date(2026, 12, 27, 12, 0, 0, 0, time.UTC))
	p, err := pairing.New(c, random)
	if err != nil {
		t.Fatalf("pairing.New: %v", err)
	}
	rec := &recorder{}
	m, err := New(c, p, 30*time.Second, rec)
	if err != nil {
		t.Fatalf("session.New: %v", err)
	}
	refused := func(what string) {
		t.Helper()
		told, generation := rec.count(), p.PINGeneration()
		if m.NewPIN() || rec.count() != told || p.PINGeneration() != generation {
			t.Fatalf("%s: NewPIN changed something", what)
		}
	}

	pin := currentPIN(t, p)
	random.broken = true
	refused("no randomness")
	random.broken = false
	res, _ := m.Pair(pin, ipA, Client{}) // the PIN on the screen is still good
	if !res.Accepted {
		t.Fatalf("Pair = %+v, want the PIN kept", res)
	}

	refused("active")
	m.Drop(res.Conn)
	refused("awaiting the reconnection")
	if back, _ := m.Resume(res.Token, ipA); !back.Accepted {
		t.Fatalf("Resume = %+v, want the token kept", back)
	}
	m.Shutdown()
	refused("shut down")
	if _, ok := p.PIN(); !ok || m.Snapshot().HasPIN {
		t.Fatal("the host shows a PIN after the shutdown")
	}
}

// SPEC-014 AC-8 and AC-11: with the PIN only once, the next phone with the PIN is listed and the listed ones enter
// without it; asking it in every session again keeps the list as it is, unused.
func TestChangingWhenThePINIsNeeded(t *testing.T) {
	o := setupAlways(t, phone(1))
	if snap := o.rec.last(); snap.List != nil {
		t.Fatalf("the list is still shown: %+v", snap.List)
	}
	o.refused(phone(1), ipA, protocol.AuthRejectPINRequired)

	if o.m.RequirePINOnce(nil) {
		t.Fatal("RequirePINOnce took no list")
	}
	if !o.m.RequirePINOnce(o.list) {
		t.Fatal("RequirePINOnce refused in Waiting")
	}
	if snap := o.rec.last(); snap.List == nil || !slices.Equal(listedKeys(snap.List.Phones), []authorized.Key{{1}}) {
		t.Fatalf("snapshot = %+v", snap)
	}
	added := o.c.Now()
	res, _ := o.accept(phone(2), ipA)
	o.m.EndByClient(res.Conn)
	o.c.Advance(time.Hour)
	entered, _ := o.enter(phone(1), ipA)
	o.m.EndByClient(entered.Conn)
	phones := o.m.Snapshot().List.Phones
	if !res.Authorized || len(phones) != 2 || phones[0].Name != "Phone 1" || phones[1].Name != "Phone 2" ||
		!phones[0].LastUsed.Equal(o.c.Now()) || !phones[1].LastUsed.Equal(added) {
		t.Fatalf("authorized = %v, phones = %+v", res.Authorized, phones)
	}

	before, writes := o.list.Phones(), o.store.saves
	if !o.m.RequirePINAlways() {
		t.Fatal("RequirePINAlways refused in Waiting")
	}
	if snap := o.rec.last(); snap.List != nil {
		t.Fatalf("the list is still shown: %+v", snap.List)
	}
	if o.m.RemovePhone(phone(1).Key) {
		t.Fatal("a phone was removed from a list that is not used")
	}
	o.refused(phone(1), ipA, protocol.AuthRejectPINRequired)
	listed, _ := o.accept(phone(1), ipA)
	o.m.Drop(listed.Conn)
	back, _ := o.m.Resume(listed.Token, ipA)
	o.m.EndByClient(back.Conn)
	unlisted, _ := o.accept(phone(3), ipA)
	o.m.EndByClient(unlisted.Conn)
	if listed.Authorized || back.Authorized || unlisted.Authorized {
		t.Fatalf("authorized = %v, %v and %v", listed.Authorized, back.Authorized, unlisted.Authorized)
	}
	if !slices.Equal(o.list.Phones(), before) || o.store.saves != writes {
		t.Fatalf("phones = %+v, %d writes", o.list.Phones(), o.store.saves-writes)
	}

	if !o.m.RequirePINOnce(o.list) {
		t.Fatal("RequirePINOnce refused the second time")
	}
	o.enter(phone(2), ipA)
}

// SPEC-014 AC-8: the limit of wrong PINs of every IP only holds with the PIN asked once. Asking it in every session
// ends a refusal going on; going back starts the count again. The lockout of an IP holds through both.
func TestNetworkLimitFollowsWhenThePINIsNeeded(t *testing.T) {
	o := setupOnce(t)
	last := byte(100)
	// wrong sends n wrong PINs, each from another IP.
	wrong := func(n int) {
		t.Helper()
		for range n {
			last++
			o.wrongPIN(at(last), protocol.AuthRejectPINInvalid)
		}
	}
	for range pairing.LockoutThreshold {
		o.wrongPIN(ipB, protocol.AuthRejectPINInvalid)
	}
	wrong(pairing.NetworkLimitFailures - pairing.LockoutThreshold)
	o.wrongPIN(ipA, protocol.AuthRejectLockedOut)

	o.m.RequirePINAlways()
	if until := o.rec.last().PINsRefusedUntil; !until.IsZero() {
		t.Fatalf("still refusing PINs until %v", until)
	}
	o.wrongPIN(ipB, protocol.AuthRejectLockedOut)
	wrong(2 * pairing.NetworkLimitFailures)
	res, _ := o.accept(Client{}, ipA)
	o.m.EndByClient(res.Conn)

	o.m.RequirePINOnce(o.list)
	o.wrongPIN(ipB, protocol.AuthRejectLockedOut)
	wrong(pairing.NetworkLimitFailures - 1)
	if until := o.m.Snapshot().PINsRefusedUntil; !until.IsZero() {
		t.Fatalf("refusing PINs until %v before the 20th wrong one", until)
	}
	wrong(1)
	o.wrongPIN(ipA, protocol.AuthRejectLockedOut)
}

// SPEC-014 AC-8: the window only changes when the PIN is needed while nobody is connected.
func TestWhenThePINIsNeededDoesNotChangeDuringASession(t *testing.T) {
	for _, once := range []bool{true, false} {
		setup := setupOnce
		if !once {
			setup = setupAlways
		}
		o := setup(t, phone(1))
		change := o.m.RequirePINAlways
		if !once {
			change = func() bool { return o.m.RequirePINOnce(o.list) }
		}
		refused := func(what string) {
			t.Helper()
			told := o.rec.count()
			if change() || o.rec.count() != told || (o.m.Snapshot().List != nil) != once {
				t.Fatalf("once = %v, %s: something changed", once, what)
			}
		}
		res, control := o.accept(phone(2), ipA)
		refused("active")
		quiet(t, control)
		o.m.Drop(res.Conn)
		refused("awaiting the reconnection")
		if back, _ := o.m.Resume(res.Token, ipA); !back.Accepted || back.Authorized != once {
			t.Fatalf("once = %v: Resume = %+v", once, back)
		}
		o.m.Shutdown()
		refused("shut down")
	}
}

// SPEC-014 AC-13 and AC-16: ending by number ends that session as R does, and no other one.
func TestEndSession(t *testing.T) {
	o := setupOnce(t)
	if o.m.EndSession(0) {
		t.Fatal("ended a session while waiting")
	}
	res, control := o.accept(phone(1), ipA)
	first := o.m.Snapshot().Session
	if o.m.EndSession(0) || o.m.EndSession(first+1) || !o.p.HasToken() {
		t.Fatal("ended the session with another number")
	}
	quiet(t, control)
	if !o.m.EndSession(first) {
		t.Fatal("EndSession refused the session going on")
	}
	signalled(t, control, protocol.CloseEndedByHost)
	o.tokenRefused(res.Token)
	o.m.EndByHost(res.Conn)
	if o.m.State() != Waiting || o.m.EndSession(first) {
		t.Fatalf("state = %s after ending", o.m.State())
	}

	res, control = o.accept(phone(1), ipA)
	if o.m.EndSession(first) || !o.p.HasToken() {
		t.Fatal("the number of an ended session ended the next one")
	}
	quiet(t, control)
	second := o.m.Snapshot().Session
	o.m.Drop(res.Conn)
	if o.m.EndSession(first) || o.m.State() != AwaitingReconnect {
		t.Fatal("the number of an ended session ended the one awaiting reconnection")
	}
	told := o.rec.count()
	if !o.m.EndSession(second) || o.m.State() != Waiting || o.rec.count() != told+1 {
		t.Fatalf("state = %s, observer told %d times", o.m.State(), o.rec.count()-told)
	}
	o.tokenRefused(res.Token)
	if !slices.Equal(o.rec.notices, []Notice{NoticeEndedByHost, NoticeEndedByHost}) {
		t.Fatalf("notices = %v", o.rec.notices)
	}
}

// SPEC-014 AC-13 and AC-16: ending and removing by number does what X does, to that session and no other one.
func TestEndAndRemove(t *testing.T) {
	o := setupOnce(t, phone(1))
	_, control := o.enter(phone(1), ipA)
	first := o.m.Snapshot().Session
	again, control2 := o.enter(phone(1), ipB) // the phone starts over, and the first session is gone
	signalled(t, control, protocol.CloseReplaced)
	second, writes := o.m.Snapshot().Session, o.store.saves
	if o.m.EndAndRemove(first) || o.m.EndAndRemove(0) || o.store.saves != writes || len(o.list.Phones()) != 1 {
		t.Fatalf("another number removed the phone: %+v, %d writes", o.list.Phones(), o.store.saves-writes)
	}
	quiet(t, control2)

	if !o.m.EndAndRemove(second) {
		t.Fatal("EndAndRemove refused the session going on")
	}
	signalled(t, control2, protocol.CloseEndedByHost)
	if len(o.store.written()) != 0 || o.p.HasToken() {
		t.Fatalf("written = %+v, token valid = %v", o.store.written(), o.p.HasToken())
	}
	o.m.EndByHost(again.Conn)
	o.refused(phone(1), ipA, protocol.AuthRejectPINRequired)

	res, _ := o.accept(phone(2), ipA)
	o.m.Drop(res.Conn)
	if !o.m.EndAndRemove(o.m.Snapshot().Session) || o.m.State() != Waiting || len(o.store.written()) != 0 {
		t.Fatalf("state = %s, written = %+v", o.m.State(), o.store.written())
	}
}

// SPEC-014 AC-13: without an authorized phone there is nothing to remove, and the session goes on.
func TestEndAndRemoveWithoutListedPhone(t *testing.T) {
	o := setupAlways(t, phone(1))
	_, control := o.accept(phone(1), ipA) // on the list, which is not used
	if o.m.EndAndRemove(o.m.Snapshot().Session) || o.m.State() != Active || len(o.list.Phones()) != 1 {
		t.Fatalf("state = %s, phones = %+v", o.m.State(), o.list.Phones())
	}
	quiet(t, control)
}

// SPEC-014 AC-16: a late order to end a session never reaches the next one, whatever happens first.
func TestLateEndNeverEndsTheNextSession(t *testing.T) {
	for name, order := range map[string]func(*Manager, uint64) bool{
		"end":            (*Manager).EndSession,
		"end and remove": (*Manager).EndAndRemove,
	} {
		t.Run(name, func(t *testing.T) {
			o := setupOnce(t)
			for i := range 100 {
				res, _ := o.accept(phone(1), ipA)
				number := o.m.Snapshot().Session
				done := make(chan struct{})
				go func() {
					defer close(done)
					order(o.m, number)
				}()
				o.m.EndByClient(res.Conn)
				next, control := o.accept(phone(2), ipA)
				<-done
				quiet(t, control)
				if o.m.State() != Active || !o.p.HasToken() {
					t.Fatalf("round %d: the next session ended", i)
				}
				o.m.EndByClient(next.Conn)
			}
		})
	}
}

// lockProbe fails the test when it is told of a change while the Manager is still locked.
type lockProbe struct {
	t    *testing.T
	m    *Manager
	told int
}

func (o *lockProbe) OnStateChange(Snapshot) { o.check() }
func (o *lockProbe) OnNotice(Notice)        { o.check() }

func (o *lockProbe) check() {
	free := make(chan struct{})
	go func() {
		o.m.State() // needs the lock
		close(free)
	}()
	select {
	case <-free:
		o.told++
	case <-time.After(2 * time.Second):
		o.t.Error("observer called with the lock held")
	}
}

// Every change the window asks for is told to the observer, without the lock.
func TestChangesOfTheWindowAreToldWithoutTheLock(t *testing.T) {
	o := setupOnce(t)
	probe := &lockProbe{t: t, m: o.m}
	o.m.observer = probe
	told := func(what string, change func() bool) {
		t.Helper()
		before := probe.told
		if !change() || probe.told == before {
			t.Fatalf("%s: not done or not told", what)
		}
	}
	told("new PIN", o.m.NewPIN)
	told("PIN always", o.m.RequirePINAlways)
	told("PIN once", func() bool { return o.m.RequirePINOnce(o.list) })
	res, _ := o.accept(phone(1), ipA)
	o.m.Drop(res.Conn)
	told("end", func() bool { return o.m.EndSession(o.m.sessions) })
	res, _ = o.accept(phone(1), ipA)
	o.m.Drop(res.Conn)
	told("end and remove", func() bool { return o.m.EndAndRemove(o.m.sessions) })
}
