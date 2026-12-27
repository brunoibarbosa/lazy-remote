package window

import "testing"

// shaped is the window as a test expects it at some corner.
func shaped(x, y, width, height int) Place {
	return Place{X: x, Y: y, Width: width, Height: height}
}

func compactAt(x, y, height int) Place {
	return Place{X: x, Y: y, Width: 420, Height: height, Compact: true}
}

// SPEC-014 "Lugar e tamanho": the window begins in the middle of the screen, 640 wide, and follows the height of the
// page. It only shows once the page told its height, already with it.
func TestWindowFollowsTheHeightOfThePage(t *testing.T) {
	h := running(t)
	equalSlices(t, "opens", h.shell.opens, []Place{{Centered: true, Width: 640, Height: 442}})
	equal(t, "shows before the page tells its height", len(h.shell.shows), 0)

	h.fit(460)
	equalSlices(t, "shows", h.shell.shows, []Place{shaped(100, 50, 640, 460)})
	arranges := len(h.shell.arranges)
	h.fit(460)
	equal(t, "arranges", len(h.shell.arranges), arranges)
	h.fit(500)
	equal(t, "window", h.shell.place, shaped(100, 50, 640, 500))
	equal(t, "shows", len(h.shell.shows), 1)

	// The next window shows too when its height is already right.
	h.userCloses()
	h.open()
	equal(t, "shows before the page tells its height", len(h.shell.shows), 1)
	h.fit(500)
	equal(t, "shows", len(h.shell.shows), 2)
}

// SPEC-014 AC-28: a session that starts, or ends, before a new window shows changes its size, but the window goes on
// waiting for the page to draw in it.
func TestSessionChangesAWindowThatDoesNotShowYet(t *testing.T) {
	h := newHarness(t)
	h.c.start(h.sessions)
	h.sessions.connect("Celular pessoal", false)
	h.drain()
	equal(t, "window", h.shell.place, compactAt(100, 50, 197))
	h.ready()
	h.fits(640, 143, true) // drawn in the width of before
	equal(t, "shows before the page has its width", len(h.shell.shows), 0)
	h.fits(420, 230, true)
	equalSlices(t, "shows", h.shell.shows, []Place{compactAt(100, 50, 230)})

	h.userCloses()
	h.c.OpenRequested()
	h.drain()
	h.sessions.end()
	h.drain()
	h.ready()
	equal(t, "shows before the page tells its height", len(h.shell.shows), 1)
	h.fits(640, 500, false)
	equal(t, "shows", len(h.shell.shows), 2)
	equal(t, "window", h.shell.shows[1], shaped(100, 50, 640, 500))
}

// Each message of the page takes a way of its own, so two heights may arrive in the wrong order: only the last one the
// page told counts. The page of another window counts again from the start.
func TestHeightsOutOfOrder(t *testing.T) {
	h := running(t)
	h.fitsAs(1, 640, 442, false)
	h.fitsAs(3, 640, 560, false)
	h.fitsAs(2, 640, 500, false)
	h.fitsAs(3, 640, 500, false)
	equal(t, "window", h.shell.place, shaped(100, 50, 640, 560))
	h.fitsAs(4, 640, 520, false)
	equal(t, "window", h.shell.place, shaped(100, 50, 640, 520))

	h.userCloses()
	h.open()
	h.fitsAs(1, 640, 480, false)
	equal(t, "window of another page", h.shell.place, shaped(100, 50, 640, 480))
}

// SPEC-014 AC-28: the window of a session is smaller, at the same corner, and without maximize; at the end it goes back
// to where it was and how big it was, also if moved meanwhile.
func TestSessionMakesTheWindowSmallerAndGivesItBack(t *testing.T) {
	h := running(t)
	h.fit(500)
	h.shell.userMoves(300, 200)

	h.sessions.connect("Celular pessoal", false)
	h.drain()
	equal(t, "window", h.shell.place, compactAt(300, 200, 197))
	h.fit(230)
	equal(t, "window", h.shell.place, compactAt(300, 200, 230))

	h.sessions.drop()
	h.sessions.resume()
	h.drain()
	equal(t, "window after a drop", h.shell.place, compactAt(300, 200, 230))

	h.shell.userMoves(800, 400)
	h.sessions.end()
	h.drain()
	equal(t, "window", h.shell.place, shaped(300, 200, 640, 500))

	// The next session uses the height the page told before, until the page tells it again.
	h.sessions.connect("Celular pessoal", false)
	h.drain()
	equal(t, "window", h.shell.place, compactAt(300, 200, 230))
}

// SPEC-014 AC-28: a session does not open a closed window nor raise a minimized one; opened, moved and closed in the
// middle of it, it still goes back to where it was before.
func TestSessionNeverShowsTheWindow(t *testing.T) {
	h := running(t)
	h.fit(500)
	h.shell.userMoves(300, 200)
	h.userCloses()
	arranges := len(h.shell.arranges)

	h.sessions.connect("Celular pessoal", false)
	h.drain()
	equal(t, "opens", len(h.shell.opens), 1)
	equal(t, "arranges", len(h.shell.arranges), arranges)

	h.open()
	equal(t, "window opened during the session", h.shell.opens[1], compactAt(300, 200, 197))
	h.fit(230)
	h.shell.userMoves(800, 400)
	h.userCloses()
	h.open()
	equal(t, "window opened again", h.shell.opens[2], compactAt(800, 400, 230))
	h.userCloses()
	h.sessions.end()
	h.drain()
	h.open()
	equal(t, "window after the session", h.shell.opens[3], shaped(300, 200, 640, 500))

	h.shell.userMinimizes()
	h.sessions.connect("Celular pessoal", false)
	h.drain()
	if _, visibility := h.shell.Place(); visibility != Minimized {
		t.Errorf("visibility = %v", visibility)
	}
	equal(t, "opens", len(h.shell.opens), 4)
	equal(t, "minimized window", h.shell.place, compactAt(300, 200, 230))
}

// SPEC-014 AC-28: when a session starts or ends, the page still tells the height of the view before, and that of the
// new one before the window has its width. Neither makes the window jump.
func TestHeightsOfTheWindowBeforeAreIgnored(t *testing.T) {
	h := running(t)
	h.fit(500)
	h.sessions.connect("Celular pessoal", false)
	h.drain()
	h.fits(420, 812, false)
	h.fits(640, 143, true)
	equal(t, "window as the session starts", h.shell.place, compactAt(100, 50, 197))
	h.fits(420, 168, true)
	equal(t, "window of the session", h.shell.place, compactAt(100, 50, 168))

	h.sessions.end()
	h.drain()
	h.fits(640, 143, true)
	h.fits(420, 812, false)
	equal(t, "window as the session ends", h.shell.place, shaped(100, 50, 640, 500))
	h.fits(640, 520, false)
	equal(t, "window", h.shell.place, shaped(100, 50, 640, 520))
}

// SPEC-014 AC-28 and "Casos-limite": a maximized window takes the size of the session and is maximized again at the
// end. While maximized it keeps filling the screen, and takes the new height once restored.
func TestMaximizedWindow(t *testing.T) {
	h := running(t)
	h.fit(500)
	h.shell.userMaximizes()
	h.pass(1e9)

	h.sessions.connect("Celular pessoal", false)
	h.drain()
	equal(t, "window of the session", h.shell.place, compactAt(100, 50, 197))
	h.sessions.end()
	h.drain()
	maximized := shaped(100, 50, 640, 500)
	maximized.Maximized = true
	equal(t, "window", h.shell.place, maximized)

	// What fills the screen may be shorter than in the width it goes back to, where the page tells its height again.
	arranges := len(h.shell.arranges)
	h.fit(420)
	equal(t, "arranges while maximized", len(h.shell.arranges), arranges)
	h.shell.userRestores()
	h.pass(1e9)
	equal(t, "window", h.shell.place, shaped(100, 50, 640, 500))
	h.fit(520)
	equal(t, "window", h.shell.place, shaped(100, 50, 640, 520))

	// Opened again, it is still hidden, in the size it goes back to, when the page tells its first height.
	h.shell.userMaximizes()
	h.userCloses()
	h.open()
	maximized = shaped(100, 50, 640, 520)
	maximized.Maximized = true
	equal(t, "window opened again", h.shell.opens[1], maximized)
	shows := len(h.shell.shows)
	h.fits(640, 520, false)
	equalSlices(t, "shows", h.shell.shows[shows:], []Place{maximized})
}

// SPEC-014 "Lugar e tamanho": once the user changes the size, the window stays as he left it, also after a session; the
// window of a session goes on following the page.
func TestSizeChosenByTheUserStays(t *testing.T) {
	h := running(t)
	h.fit(500)
	h.shell.userResizes(700, 600)
	h.pass(1e9)
	arranges := len(h.shell.arranges)
	h.fit(450)
	equal(t, "arranges", len(h.shell.arranges), arranges)

	h.sessions.connect("Celular pessoal", false)
	h.drain()
	h.fit(230)
	equal(t, "window of the session", h.shell.place, compactAt(100, 50, 230))
	h.sessions.end()
	h.drain()
	equal(t, "window", h.shell.place, shaped(100, 50, 700, 600))
	h.fit(450)
	equal(t, "window", h.shell.place, shaped(100, 50, 700, 600))
	h.userCloses()
	h.open()
	equal(t, "window opened again", h.shell.opens[1], shaped(100, 50, 700, 600))
}

// SPEC-014 "Lugar e tamanho": a resize seen only as the window closes is kept too.
func TestSizeChosenJustBeforeClosing(t *testing.T) {
	h := running(t)
	h.fit(500)
	h.shell.userResizes(640, 650)
	h.userCloses()
	h.open()
	h.fit(450)
	equal(t, "window", h.shell.place, shaped(100, 50, 640, 650))
}

// A window that the Shell keeps within a small screen, or that it changes in its own time, was not resized by the user,
// and goes on following the page.
func TestSizeGivenByTheShellIsNotTheUsers(t *testing.T) {
	h := running(t)
	h.shell.screenHeight = 600
	h.fit(800)
	equal(t, "height", h.shell.place.Height, 600)
	h.pass(1e9)
	h.fit(500)
	equal(t, "height", h.shell.place.Height, 500)

	h.shell.later = true
	h.fit(550)
	h.pass(1e9)
	h.shell.applyArrange()
	h.pass(1e9)
	h.fit(560)
	h.shell.applyArrange()
	equal(t, "height", h.shell.place.Height, 560)

	// A screen of another scale rounds the size.
	h.shell.later = false
	h.shell.userResizes(641, 559)
	h.pass(1e9)
	h.fit(570)
	equal(t, "window", h.shell.place, shaped(100, 50, 640, 570))
}

// SPEC-014 "Lugar e tamanho": hidden from the start and opened during a session, the window of the session is in the
// middle of the screen, and the other one too at the end.
func TestWindowFirstOpenedDuringASession(t *testing.T) {
	h := newHarness(t, func(_ *harness, c *Config) { c.Hidden = true })
	h.c.start(h.sessions)
	h.sessions.connect("Celular pessoal", false)
	h.drain()
	h.open()
	equalSlices(t, "opens", h.shell.opens, []Place{{Centered: true, Width: 420, Height: 197, Compact: true}})
	h.fit(230)
	h.sessions.end()
	h.drain()
	last := h.shell.arranges[len(h.shell.arranges)-1]
	if last.Width != 640 || last.Height != 442 || last.Compact {
		t.Errorf("window after the session = %+v", last)
	}
}

// SPEC-014 AC-28: a window closed just as the session ends, or starts, still has the shape of the other state when the
// Controller hears of it, and must not be taken for a size that the user chose.
func TestClosingJustAsTheSessionEndsOrStarts(t *testing.T) {
	h := running(t)
	h.fit(500)
	h.shell.userMoves(300, 200)
	h.sessions.connect("Celular pessoal", false)
	h.drain()
	h.shell.userMoves(800, 400)

	h.sessions.end()
	h.userCloses()
	h.open()
	equal(t, "window after the session", h.shell.opens[1], shaped(300, 200, 640, 500))
	h.fit(520)
	equal(t, "window goes on following the page", h.shell.place, shaped(300, 200, 640, 520))

	h.sessions.connect("Celular pessoal", false)
	h.userCloses()
	h.open()
	equal(t, "window of the session", h.shell.opens[2], compactAt(300, 200, 197))
}
