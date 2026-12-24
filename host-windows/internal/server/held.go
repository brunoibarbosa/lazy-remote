package server

import (
	"log"
	"slices"
	"sync"
	"time"

	"lazy-remote/host-windows/internal/clock"
	"lazy-remote/host-windows/internal/input"
	"lazy-remote/host-windows/internal/protocol"
)

const (
	// releaseInterval is how often the host looks whether the protected screen is gone, to make the releases that Windows
	// refused.
	releaseInterval = 500 * time.Millisecond

	// releaseAttempts is how many times Windows may refuse a release outside a protected screen before the host leaves it
	// for the next release.
	releaseAttempts = 3
)

// heldTarget is a key or a mouse button.
type heldTarget struct {
	key    input.KeySpec
	button protocol.MouseButtonCode // 0 for a key
}

// same reports whether both are one key, or one button, for Windows.
func (t heldTarget) same(other heldTarget) bool {
	if t.button != 0 || other.button != 0 {
		return t.button == other.button
	}
	if t.key.Position != 0 || other.key.Position != 0 {
		return t.key.Position == other.key.Position
	}
	return t.key.VK == other.key.VK
}

// releaseRank is the place of a target when everything is released: the common keys and the buttons first, so that a
// modifier is never released in the middle of a shortcut or a drag. Ctrl goes last because it keeps Alt and Win from
// opening a menu.
func (t heldTarget) releaseRank() int {
	if t.button != 0 {
		return 0
	}
	switch t.key.Position {
	case input.PositionLeftAlt, input.PositionRightAlt:
		return 1
	case input.PositionLeftWin, input.PositionRightWin:
		return 2
	case input.PositionLeftShift, input.PositionRightShift:
		return 3
	case input.PositionLeftCtrl, input.PositionRightCtrl:
		return 4
	}
	return 0
}

// opensMenu tells the keys that open a menu when they are released alone.
func (t heldTarget) opensMenu() bool {
	rank := t.releaseRank()
	return rank == 1 || rank == 2
}

func (t heldTarget) isCtrl() bool { return t.releaseRank() == 4 }

// holder is one place that holds keys and buttons: the special keys bar and the physical keyboard of a phone send
// different messages, and a connection may still be ending when the next one starts.
type holder struct {
	session uint64
	via     protocol.MessageType
}

// heldEntry is a key or a button that is down in Windows because of this host. Without holders, its release is owed.
type heldEntry struct {
	target   heldTarget
	holders  []holder
	refusals int // in a row, outside a protected screen
}

func (e *heldEntry) owed() bool { return len(e.holders) == 0 }

// heldInput presses and releases keys and buttons for every connection, and knows what is down in Windows because of
// them (docs/specs/SPEC-005 and SPEC-007). It outlives the session, so that a release refused during a protected screen
// is still made afterwards.
type heldInput struct {
	cfg *Config

	mu       sync.Mutex
	entries  []*heldEntry // in the order they were pressed
	watching bool
}

// press presses the target. A repeated press is injected again, like the repetition of a keyboard.
func (h *heldInput) press(target heldTarget, by holder) error {
	h.mu.Lock()
	defer h.mu.Unlock()
	if err := h.inject(target, true); err != nil {
		return err
	}
	e := h.find(target)
	if e == nil {
		e = &heldEntry{target: target}
		h.entries = append(h.entries, e)
	}
	if !slices.Contains(e.holders, by) {
		e.holders = append(e.holders, by)
	}
	return nil
}

// release lets go of the target. It reaches Windows when nobody else holds it. A release without its press would act on
// whatever is under the pointer, or on a key held on the computer's own keyboard, so it does nothing.
func (h *heldInput) release(target heldTarget, by holder) error {
	h.mu.Lock()
	defer h.mu.Unlock()
	e := h.find(target)
	if e == nil || !slices.Contains(e.holders, by) {
		return nil
	}
	e.holders = slices.DeleteFunc(e.holders, func(o holder) bool { return o == by })
	if !e.owed() {
		return nil
	}
	e.refusals = 0
	err := h.letGo(e)
	if err == nil {
		// Windows takes releases again: the ones it refused before go now.
		h.flush()
	}
	h.watch()
	return err
}

// releaseAll lets go of everything a session holds.
func (h *heldInput) releaseAll(session uint64) {
	h.mu.Lock()
	defer h.mu.Unlock()
	for _, e := range h.entries {
		e.holders = slices.DeleteFunc(e.holders, func(o holder) bool { return o.session == session })
	}
	h.flush()
	h.watch()
}

// flush makes every release that is owed, giving a new chance to the ones left aside.
func (h *heldInput) flush() {
	for _, e := range h.entries {
		if e.refusals >= releaseAttempts {
			e.refusals = 0
		}
	}
	h.releaseOwed()
}

func (h *heldInput) releaseOwed() {
	owed := h.pending()
	slices.SortStableFunc(owed, func(a, b *heldEntry) int { return a.target.releaseRank() - b.target.releaseRank() })
	var ctrl *heldEntry
	for _, e := range owed {
		if e.target.opensMenu() && !slices.ContainsFunc(h.entries, func(e *heldEntry) bool { return e.target.isCtrl() }) {
			ctrl = h.pressCtrl()
		}
		_ = h.letGo(e)
	}
	if ctrl != nil {
		_ = h.letGo(ctrl)
	}
}

// pressCtrl holds Ctrl for no session. The common keys and the buttons are already up: with Ctrl, a drag would become a
// copy.
func (h *heldInput) pressCtrl() *heldEntry {
	spec, _ := input.LookupKey(input.KeyCtrl)
	ctrl := &heldEntry{target: heldTarget{key: spec}}
	if h.inject(ctrl.target, true) != nil {
		return nil
	}
	h.entries = append(h.entries, ctrl)
	return ctrl
}

// pending lists the releases still to be made, except the ones left for the next release.
func (h *heldInput) pending() []*heldEntry {
	var owed []*heldEntry
	for _, e := range h.entries {
		if e.owed() && e.refusals < releaseAttempts {
			owed = append(owed, e)
		}
	}
	return owed
}

// letGo releases the target in Windows. A refused release stays owed.
func (h *heldInput) letGo(e *heldEntry) error {
	err := h.inject(e.target, false)
	if err == nil {
		h.entries = slices.DeleteFunc(h.entries, func(o *heldEntry) bool { return o == e })
		return nil
	}
	if !h.protected() {
		e.refusals++
		if e.refusals == releaseAttempts {
			log.Print("server: Windows refused to release a key or a button; trying again at the next release")
		}
	}
	return err
}

// watch follows the protected screen while a release is owed.
func (h *heldInput) watch() {
	if h.watching || len(h.pending()) == 0 {
		return
	}
	h.watching = true
	// The timer starts here, so that the wait counts from the refusal.
	timer := h.cfg.Clock.NewTimer(releaseInterval)
	go func() {
		defer timer.Stop()
		for h.waitAndRetry(timer) {
		}
	}()
}

// waitAndRetry reports whether something is still owed.
func (h *heldInput) waitAndRetry(timer clock.Timer) bool {
	<-timer.C()
	timer.Reset(releaseInterval)
	protected := h.protected()

	h.mu.Lock()
	defer h.mu.Unlock()
	if !protected {
		h.releaseOwed()
	}
	h.watching = len(h.pending()) > 0
	return h.watching
}

func (h *heldInput) protected() bool {
	return h.cfg.ProtectedScreen != nil && h.cfg.ProtectedScreen()
}

func (h *heldInput) find(target heldTarget) *heldEntry {
	for _, e := range h.entries {
		if e.target.same(target) {
			return e
		}
	}
	return nil
}

func (h *heldInput) inject(target heldTarget, pressed bool) error {
	if target.button != 0 {
		return h.cfg.Injector.MouseButton(target.button, pressed)
	}
	return h.cfg.Injector.Key(target.key, pressed)
}
