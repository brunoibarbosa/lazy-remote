package video

// Viewing is what the phone of the session sees, for whoever shows it on the computer
// (docs/specs/SPEC-014-windows-window.md, "Sessão ativa").
type Viewing struct {
	// Monitors is how many monitors the computer has, or zero when that could not be read.
	Monitors int

	// Source is the number of the monitor that is shown, or zero for all of them.
	Source int

	// Paused reports that the phone paused the video.
	Paused bool

	// Failing reports that the screen could not be captured for so long that the phone was told.
	Failing bool
}
