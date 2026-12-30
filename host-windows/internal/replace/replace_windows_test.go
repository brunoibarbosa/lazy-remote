package replace

import (
	"errors"
	"io/fs"
	"os"
	"path/filepath"
	"testing"
	"time"
)

func files(t *testing.T) (newPath, path string) {
	t.Helper()
	dir := t.TempDir()
	newPath, path = filepath.Join(dir, "new.tmp"), filepath.Join(dir, "list.json")
	for name, content := range map[string]string{newPath: "new", path: "old"} {
		if err := os.WriteFile(name, []byte(content), 0o600); err != nil {
			t.Fatal(err)
		}
	}
	return newPath, path
}

func content(t *testing.T, path string) string {
	t.Helper()
	data, err := os.ReadFile(path)
	if err != nil {
		t.Fatal(err)
	}
	return string(data)
}

// A program that has one of the two files open for a moment only delays the change (SPEC-011 AC-8, SPEC-014 AC-7).
func TestFileWaitsForTheProgramThatReads(t *testing.T) {
	for name, pick := range map[string]func(newPath, path string) string{
		"the old file": func(_, path string) string { return path },
		"the new file": func(newPath, _ string) string { return newPath },
	} {
		t.Run(name, func(t *testing.T) {
			newPath, path := files(t)
			reader, err := os.Open(pick(newPath, path))
			if err != nil {
				t.Fatal(err)
			}
			defer reader.Close()
			waits := 0
			err = file(newPath, path, func(time.Duration) {
				if waits++; waits == 3 {
					reader.Close()
				}
			})
			if err != nil || waits != 3 {
				t.Fatalf("file = %v after %d waits, want nil after 3", err, waits)
			}
			if got := content(t, path); got != "new" {
				t.Fatalf("the file holds %q", got)
			}
			if _, err := os.Stat(newPath); !errors.Is(err, fs.ErrNotExist) {
				t.Fatalf("the new file is still there: %v", err)
			}
		})
	}
}

// A file that stays open is given up on in less than a second, and both files stay whole.
func TestFileGivesUp(t *testing.T) {
	newPath, path := files(t)
	reader, err := os.Open(path)
	if err != nil {
		t.Fatal(err)
	}
	defer reader.Close()
	var waited time.Duration
	err = file(newPath, path, func(wait time.Duration) { waited += wait })
	if !errors.Is(err, fs.ErrPermission) {
		t.Fatalf("file = %v, want a refusal", err)
	}
	if waited < 500*time.Millisecond || waited > time.Second {
		t.Fatalf("waited %v", waited)
	}
	if content(t, path) != "old" || content(t, newPath) != "new" {
		t.Fatal("a file changed")
	}
}
