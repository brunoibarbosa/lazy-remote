package window

// The size of the page of the window (docs/specs/SPEC-014-windows-window.md, "Lugar e tamanho da janela"). The page
// says how tall it is; the first heights are used until it does.
const (
	waitingWidth = 640
	compactWidth = 420

	firstWaitingHeight = 442
	firstCompactHeight = 197

	// slack is how many pixels a size may change without anyone changing it: a screen of another scale rounds it.
	slack = 2
)

// open brings the window to the front or, when there is none, creates it where and how the current state has it.
func (c *Controller) open() {
	created := c.follow() == Gone
	c.config.Shell.Open(c.place)
	if created {
		c.ready, c.view, c.unshown = false, nil, true
		c.asked()
		c.readStartup()
	}
}

// forgetWindow drops what only lasts as long as a window.
func (c *Controller) forgetWindow() {
	c.ready, c.view, c.unshown = false, nil, false
	c.copied = ""
	c.notSaved, c.startupRefused = false, false
	c.removing = nil
}

// follow takes in where the user left the window, so that it stays there and comes back there, and tells whether there
// is one and whether he sees it.
func (c *Controller) follow() Visibility {
	place, visibility := c.config.Shell.Place()
	if visibility != Gone {
		c.adopt(place)
	}
	return visibility
}

// adopt keeps the place of the window, as the Shell tells it. A window that still has the shape of the other state says
// nothing about where this one goes.
func (c *Controller) adopt(place Place) {
	if place.Width <= 0 || place.Height <= 0 || c.windowCompact != c.place.Compact {
		return
	}
	c.place.X, c.place.Y, c.place.Centered = place.X, place.Y, false
	if c.place.Compact {
		return // the user cannot change its size
	}
	c.place.Maximized = place.Maximized
	// Only the user gives the window a size that was neither asked for nor made of what was asked. From here on it
	// stays as he leaves it.
	if !nearSize(place, c.requested) && !nearSize(place, c.applied) {
		c.userSized = true
		c.place.Width, c.place.Height = place.Width, place.Height
		c.requested, c.applied = c.place, c.place
	}
}

// setCompact gives the window the shape of a session at the same corner, or gives it back the place, the size and the
// state it had before.
func (c *Controller) setCompact(compact bool, visibility Visibility) {
	if compact == c.place.Compact {
		return
	}
	if compact {
		c.saved = c.place
		c.place = Place{X: c.place.X, Y: c.place.Y, Centered: c.place.Centered,
			Width: compactWidth, Height: c.compactHeight, Compact: true}
	} else {
		c.place = c.saved
	}
	if visibility != Gone {
		c.arrange()
	}
}

// fit takes in the height of what the page drew. The window of a session follows it, and the other one until the user
// chooses its size. The page draws and is resized in its own time, so when a session starts or ends it also tells the
// height of the view before, or of the new one in the width before: both would make the window jump. Neither does the
// height of a page that fills the screen say how tall it is once restored.
func (c *Controller) fit(width, height int, compact bool) {
	if compact != c.place.Compact || !near(width, c.applied.Width) {
		return
	}
	switch {
	case c.place.Compact:
		c.compactHeight, c.place.Height = height, height
	case !c.userSized:
		c.place.Height = height
	}
	if c.unshown {
		c.unshown = false
		c.arrange() // its size first, so that it does not change once seen
		c.config.Shell.Show()
	}
}

// resize asks for the size of the current state when it is not the one last asked for. A maximized window goes on
// filling the screen, and gets it once restored.
func (c *Controller) resize() {
	if !c.place.Maximized && !sameSize(c.place, c.requested) {
		c.arrange()
	}
}

func (c *Controller) arrange() {
	c.config.Shell.Arrange(c.place)
	c.asked()
}

// asked records what was just asked of the Shell, and what it made of it: it keeps a window within the screen.
func (c *Controller) asked() {
	c.requested, c.applied = c.place, c.place
	if applied, visibility := c.config.Shell.Place(); visibility != Gone {
		c.applied, c.windowCompact = applied, c.place.Compact
	}
}

func sameSize(a, b Place) bool {
	return a.Width == b.Width && a.Height == b.Height
}

func nearSize(a, b Place) bool {
	return near(a.Width, b.Width) && near(a.Height, b.Height)
}

func near(a, b int) bool {
	return max(a-b, b-a) <= slack
}
