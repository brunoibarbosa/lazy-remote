// Package replace puts a new file in the place of an old one, also while another program is reading them.
package replace

import (
	"os"
	"time"
)

// The wait before each new try doubles, from the first to the last: a little over half a second in all.
const (
	firstWait = 10 * time.Millisecond
	lastWait  = 320 * time.Millisecond
)

// File puts the file newPath in the place of path, as os.Rename does. Windows refuses it while another program, like an
// antivirus or a backup, has one of them open. That takes a moment, so File tries again before it gives up. The refusal
// comes with more than one error, also used when waiting doesn't help: File doesn't try to tell them apart.
func File(newPath, path string) error {
	return file(newPath, path, time.Sleep)
}

func file(newPath, path string, sleep func(time.Duration)) error {
	err := os.Rename(newPath, path)
	for wait := firstWait; err != nil && wait <= lastWait; wait *= 2 {
		sleep(wait)
		err = os.Rename(newPath, path)
	}
	return err
}
