package server

import (
	"runtime"
	"slices"
	"sync"
	"sync/atomic"
	"testing"
	"time"

	"lazy-remote/host-windows/internal/authorized"
	"lazy-remote/host-windows/internal/protocol"
	"lazy-remote/host-windows/internal/video"
)

// These tests cover what the host tells its window (docs/specs/SPEC-014-windows-window.md).

// views keeps what Config.OnViewing was told, and of which session.
type views struct {
	mu       sync.Mutex
	seen     []video.Viewing
	sessions []uint64
}

func (v *views) add(session uint64, now video.Viewing) {
	v.mu.Lock()
	defer v.mu.Unlock()
	v.seen = append(v.seen, now)
	v.sessions = append(v.sessions, session)
}

func (v *views) of() []uint64 {
	v.mu.Lock()
	defer v.mu.Unlock()
	return slices.Clone(v.sessions)
}

func (v *views) all() []video.Viewing {
	v.mu.Lock()
	defer v.mu.Unlock()
	return slices.Clone(v.seen)
}

// watched is a video host whose phone reads all the time, so that the clock can run while a test waits for a report.
type watched struct {
	multiHost
	t     *testing.T
	views *views
}

func newWatched(t *testing.T, layout video.Layout) watched {
	t.Helper()
	w := watched{multiHost: newMultiHost(t, layout), t: t, views: &views{}}
	w.srv.cfg.OnViewing = w.views.add
	return w
}

// phone starts a session and returns what arrives at it from then on.
func (w watched) phone() (*peer, *phone) {
	w.t.Helper()
	p := connect(w.t, w.srv)
	p.authenticate(w.pin)
	return p, p.watch()
}

// reports waits, with the clock running, until OnViewing was told exactly want.
func (w watched) reports(want ...video.Viewing) {
	w.t.Helper()
	defer pumpClock(w.clock, frameInterval)()
	deadline := time.Now().Add(2 * time.Second)
	for !slices.Equal(w.views.all(), want) {
		if time.Now().After(deadline) {
			w.t.Fatalf("reports = %+v\nwant      %+v", w.views.all(), want)
		}
		time.Sleep(time.Millisecond)
	}
}

// states waits, with the clock running, until the phone was told the last state.
func (w watched) states(seen *phone, last protocol.VideoStateCode) {
	w.t.Helper()
	defer pumpClock(w.clock, frameInterval)()
	waitUntil(w.t, "the state on the phone", func() bool {
		seen.mu.Lock()
		defer seen.mu.Unlock()
		return len(seen.states) > 0 && seen.states[len(seen.states)-1] == last
	})
}

// SPEC-014 AC-12: what the phone sees is told as its video starts and after every change of screen, monitors and pause.
// With a single monitor there is no screen to tell apart.
func TestViewingFollowsScreenMonitorsAndPause(t *testing.T) {
	w := newWatched(t, dualLayout)
	p, _ := w.phone()
	want := []video.Viewing{{Monitors: 2}}
	next := func(now video.Viewing) {
		t.Helper()
		want = append(want, now)
		w.reports(want...)
	}
	w.reports(want...)

	p.send(protocol.MonitorSelect{Source: 2})
	next(video.Viewing{Monitors: 2, Source: 2})
	p.send(protocol.VideoPause{})
	next(video.Viewing{Monitors: 2, Source: 2, Paused: true})
	p.send(protocol.VideoResume{})
	next(video.Viewing{Monitors: 2, Source: 2})
	w.displays.SetLayout(singleLayout(1920, 1080))
	next(video.Viewing{Monitors: 1})
	p.send(protocol.MonitorSelect{Source: 1}) // the only screen: nothing changes
	p.send(protocol.VideoPause{})
	next(video.Viewing{Monitors: 1, Paused: true})
	p.send(protocol.VideoResume{})
	next(video.Viewing{Monitors: 1})
	w.displays.SetLayout(dualLayout)
	next(video.Viewing{Monitors: 2})
}

// SPEC-014 AC-12: a capture that stops working is told when the phone is told, and until a capture works again, also
// across a pause. A protected screen is not a failure.
func TestViewingFollowsCaptureFailures(t *testing.T) {
	w := newWatched(t, dualLayout)
	p, seen := w.phone()
	working := video.Viewing{Monitors: 2}
	failing := video.Viewing{Monitors: 2, Failing: true}
	want := []video.Viewing{working}
	next := func(now video.Viewing) {
		t.Helper()
		want = append(want, now)
		w.reports(want...)
	}
	w.reports(want...)

	w.capturer.SetCaptureErr(errCapture)
	w.advance(captureFailureNotice / 2)
	if got := w.views.all(); !slices.Equal(got, want) {
		t.Fatalf("reports before the phone was told = %+v", got)
	}
	next(failing)
	w.states(seen, protocol.VideoStateCaptureFailed)
	p.send(protocol.VideoPause{})
	next(video.Viewing{Monitors: 2, Paused: true, Failing: true})
	p.send(protocol.VideoResume{})
	next(failing) // still not captured: the resume does not pass for a recovery
	w.capturer.SetCaptureErr(nil)
	next(working)

	w.capturer.SetCaptureErr(video.ErrProtectedScreen)
	w.states(seen, protocol.VideoStateProtectedScreen)
	w.capturer.SetCaptureErr(errCapture)
	next(failing)
	w.capturer.SetCaptureErr(video.ErrProtectedScreen)
	next(working) // the phone now says that the screen is protected
	w.capturer.SetCaptureErr(nil)
	w.states(seen, protocol.VideoStateStreaming)
	w.reports(want...)
}

// SPEC-014 AC-12: without a layout there is no number of monitors to tell, but the pause and the failure are told.
func TestViewingWithoutLayout(t *testing.T) {
	w := newWatched(t, dualLayout)
	w.displays.SetError(errCapture)
	p, _ := w.phone()
	want := []video.Viewing{{}}
	next := func(now video.Viewing) {
		t.Helper()
		want = append(want, now)
		w.reports(want...)
	}
	next(video.Viewing{Failing: true})
	p.send(protocol.VideoPause{})
	next(video.Viewing{Paused: true, Failing: true})
	p.send(protocol.VideoResume{})
	next(video.Viewing{Failing: true})
	w.displays.SetError(nil)
	want = append(want, video.Viewing{Monitors: 2, Failing: true})
	next(video.Viewing{Monitors: 2})
}

// SPEC-014 AC-12: a connection that takes the place of another is told from its start, also when it sees the same. It
// is told as the same session when the phone came back, and as the new one when another began.
func TestViewingOfTheConnectionThatTakesOver(t *testing.T) {
	w := newWatched(t, dualLayout)
	first := connect(t, w.srv)
	accepted := first.authenticate(w.pin)
	first.watch()
	w.reports(video.Viewing{Monitors: 2})
	number := w.sessions.Snapshot().Session

	second := connect(t, w.srv)
	second.authenticate(protocol.ResumeRequest{Token: accepted.Token})
	second.watch()
	first.waitDone()
	w.reports(video.Viewing{Monitors: 2}, video.Viewing{Monitors: 2})
	second.send(protocol.MonitorSelect{Source: 1})
	w.reports(video.Viewing{Monitors: 2}, video.Viewing{Monitors: 2}, video.Viewing{Monitors: 2, Source: 1})

	if !w.sessions.EndSession(number) {
		t.Fatal("EndSession refused the session going on")
	}
	second.waitDone()
	var pair protocol.PairRequest
	copy(pair.PIN[:], w.sessions.Snapshot().PIN.Digits)
	third := connect(t, w.srv)
	third.authenticate(pair)
	third.watch()
	w.reports(video.Viewing{Monitors: 2}, video.Viewing{Monitors: 2}, video.Viewing{Monitors: 2, Source: 1},
		video.Viewing{Monitors: 2})
	next := w.sessions.Snapshot().Session
	if got, want := w.views.of(), []uint64{number, number, number, next}; next == number || !slices.Equal(got, want) {
		t.Fatalf("told of the sessions %v, want %v", got, want)
	}
}

// SPEC-014 AC-12: a value is not told twice for one connection, and an older one is silent after a newer one was told.
func TestTellViewing(t *testing.T) {
	seen := &views{}
	s := &Server{cfg: Config{OnViewing: seen.add}}
	one, two := video.Viewing{Monitors: 1}, video.Viewing{Monitors: 2}
	first, second, third := viewer{conn: 1, session: 7}, viewer{conn: 2, session: 7}, viewer{conn: 3, session: 8}
	s.tellViewing(first, one)
	s.tellViewing(first, one)
	s.tellViewing(first, two)
	s.tellViewing(third, two) // a new connection, also with the same view
	s.tellViewing(first, one) // the ones before it are over
	s.tellViewing(second, one)
	s.tellViewing(third, two)
	s.tellViewing(third, one)
	if got, want := seen.all(), []video.Viewing{one, two, two, one}; !slices.Equal(got, want) {
		t.Fatalf("told %+v, want %+v", got, want)
	}
	if got, want := seen.of(), []uint64{7, 7, 8, 8}; !slices.Equal(got, want) {
		t.Fatalf("told of the sessions %v, want %v", got, want)
	}
}

// The window relies on calls that never overlap and never go back to an older connection, whatever the goroutines do.
func TestTellViewingFromManyConnectionsAtOnce(t *testing.T) {
	var busy atomic.Bool
	var seen []video.Viewing // only touched inside the calls
	s := &Server{}
	s.cfg.OnViewing = func(_ uint64, now video.Viewing) {
		if !busy.CompareAndSwap(false, true) {
			t.Error("two calls at once")
			return
		}
		runtime.Gosched()
		seen = append(seen, now)
		busy.Store(false)
	}
	var running sync.WaitGroup
	for conn := 1; conn <= 8; conn++ {
		running.Add(1)
		go func() {
			defer running.Done()
			for i := range 200 {
				s.tellViewing(viewer{conn: uint64(conn)}, video.Viewing{Source: conn, Monitors: i / 3 % 2})
			}
		}()
	}
	running.Wait()
	for i := 1; i < len(seen); i++ {
		if seen[i].Source < seen[i-1].Source || seen[i] == seen[i-1] {
			t.Fatalf("call %d = %+v after %+v", i, seen[i], seen[i-1])
		}
	}
	if len(seen) == 0 || seen[len(seen)-1].Source != 8 {
		t.Fatalf("the newest connection was not told: %d calls", len(seen))
	}
}

// SPEC-014 AC-13 and AC-16: ending by number reaches the phone at once, and only the session of that number.
func TestEndSessionByNumberReachesThePhone(t *testing.T) {
	h := newHost(t)
	p := connect(t, h.srv)
	p.authenticate(h.pin)
	p.hold()
	number := h.sessions.Snapshot().Session
	if h.sessions.EndSession(number + 1) {
		t.Fatal("ended the session with another number")
	}
	p.send(protocol.ReleaseAll{Seq: 3}) // the session goes on
	p.expect(protocol.InputAck{LastSeq: 3})

	start := time.Now()
	if !h.sessions.EndSession(number) {
		t.Fatal("EndSession refused the session going on")
	}
	p.expect(protocol.Close{Reason: protocol.CloseEndedByHost})
	p.expectEOF()
	p.waitDone()
	if elapsed := time.Since(start); elapsed >= time.Second {
		t.Fatalf("termination took %s", elapsed)
	}
	h.assertEnded(t)
}

// SPEC-014 AC-2, AC-8, AC-13 and AC-16, with phones over TLS: the window replaces the PIN, changes when it is needed
// and removes the phone of a session.
func TestWindowOrdersOverTLS(t *testing.T) {
	h := newTLSHost(t, false)
	cert := phoneCertificate(t)
	list := func() *authorized.List {
		t.Helper()
		l, err := authorized.Open(h.dir)
		if err != nil {
			t.Fatalf("authorized.Open: %v", err)
		}
		return l
	}

	old := h.pair("Celular pessoal")
	if !h.sessions.NewPIN() {
		t.Fatal("NewPIN refused in Waiting")
	}
	h.refused(&cert, old, protocol.AuthRejectPINInvalid)

	if !h.sessions.RequirePINOnce(list()) {
		t.Fatal("RequirePINOnce refused in Waiting")
	}
	p := h.dial(&cert)
	if !p.authenticate(h.pair("Celular pessoal")).Authorized {
		t.Fatal("the phone was not authorized")
	}
	h.end(p)
	p = h.dial(&cert)
	p.authenticate(protocol.AuthorizedRequest{})
	h.end(p)

	if !h.sessions.RequirePINAlways() {
		t.Fatal("RequirePINAlways refused in Waiting")
	}
	h.refused(&cert, protocol.AuthorizedRequest{}, protocol.AuthRejectPINRequired)
	if !h.sessions.RequirePINOnce(list()) {
		t.Fatal("RequirePINOnce refused the second time")
	}

	p = h.dial(&cert)
	p.authenticate(protocol.AuthorizedRequest{})
	number := h.sessions.Snapshot().Session
	if h.sessions.EndAndRemove(number-1) || len(h.listed()) != 1 {
		t.Fatal("the number of an earlier session removed the phone")
	}
	if !h.sessions.EndAndRemove(number) {
		t.Fatal("EndAndRemove refused the session going on")
	}
	p.expect(protocol.Close{Reason: protocol.CloseEndedByHost})
	p.expectEOF()
	p.waitDone()
	if left := h.listed(); len(left) != 0 {
		t.Fatalf("list = %+v", left)
	}
	h.refused(&cert, protocol.AuthorizedRequest{}, protocol.AuthRejectPINRequired)
}
