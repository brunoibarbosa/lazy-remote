package settings

import (
	"encoding/json"
	"errors"
	"io/fs"
	"maps"
	"os"
	"path/filepath"
	"slices"
	"strings"
	"testing"
	"time"
)

const goodFile = `{"version":1,"pin_every_session":false,"notify_connection":false,"keep_awake":false,` +
	`"close_notice_shown":true}`

// chosen is what goodFile holds: every option away from its factory value.
var chosen = Settings{CloseNoticeShown: true}

func open(t *testing.T, dir string) (*Store, Settings) {
	t.Helper()
	store, values, err := Open(dir)
	if err != nil {
		t.Fatalf("Open: %v", err)
	}
	return store, values
}

func put(t *testing.T, path, content string) {
	t.Helper()
	if err := os.WriteFile(path, []byte(content), 0o600); err != nil {
		t.Fatal(err)
	}
}

func read(t *testing.T, path string) string {
	t.Helper()
	data, err := os.ReadFile(path)
	if err != nil {
		t.Fatal(err)
	}
	return string(data)
}

func files(t *testing.T, dir string) []string {
	t.Helper()
	entries, err := os.ReadDir(dir)
	if err != nil {
		t.Fatal(err)
	}
	var names []string
	for _, e := range entries {
		names = append(names, e.Name())
	}
	return names
}

// SPEC-014 AC-7: the factory options ask for a PIN in every session, notify and keep the computer awake, and the notice
// of the first close was not shown yet. Opening writes nothing.
func TestDefaultsWithoutAFile(t *testing.T) {
	want := Settings{PINEverySession: true, NotifyConnection: true, KeepAwake: true, CloseNoticeShown: false}
	if Defaults() != want {
		t.Fatalf("Defaults() = %+v, want %+v", Defaults(), want)
	}
	dir := filepath.Join(t.TempDir(), "LazyRemote")
	if _, values := open(t, dir); values != want {
		t.Fatalf("without a folder: %+v", values)
	}
	if _, err := os.Stat(dir); !errors.Is(err, fs.ErrNotExist) {
		t.Fatalf("Open made the folder: %v", err)
	}
}

// SPEC-014 AC-7: each option is still there when the program opens again, in a folder with spaces and accents too.
func TestOptionsSurviveReopening(t *testing.T) {
	dir := filepath.Join(t.TempDir(), "João Ávila", "Área de trabalho")
	store, values := open(t, dir)
	for name, change := range map[string]func(*Settings){
		"PIN only once":     func(s *Settings) { s.PINEverySession = false },
		"no notice":         func(s *Settings) { s.NotifyConnection = false },
		"may sleep":         func(s *Settings) { s.KeepAwake = false },
		"first notice told": func(s *Settings) { s.CloseNoticeShown = true },
		"PIN every session": func(s *Settings) { s.PINEverySession = true },
	} {
		change(&values)
		if err := store.Save(values); err != nil {
			t.Fatalf("%s: %v", name, err)
		}
		if _, got := open(t, dir); got != values {
			t.Fatalf("%s: after reopening %+v, want %+v", name, got, values)
		}
	}
	if got := files(t, dir); !slices.Equal(got, []string{"settings.json"}) {
		t.Fatalf("folder holds %q, want only the options", got)
	}
}

func TestFileFormat(t *testing.T) {
	dir := t.TempDir()
	store, _ := open(t, dir)
	if err := store.Save(Settings{PINEverySession: true, KeepAwake: true}); err != nil {
		t.Fatal(err)
	}
	var stored map[string]any
	if err := json.Unmarshal([]byte(read(t, filepath.Join(dir, "settings.json"))), &stored); err != nil {
		t.Fatal(err)
	}
	want := map[string]any{
		"version": 1.0, "pin_every_session": true, "notify_connection": false, "keep_awake": true,
		"close_notice_shown": false,
	}
	if !maps.Equal(stored, want) {
		t.Fatalf("file = %v, want %v", stored, want)
	}
}

// A file without one of the options keeps the factory value of that one: it never stops asking for the PIN.
func TestMissingOptionKeepsTheFactoryValue(t *testing.T) {
	for content, want := range map[string]Settings{
		`{"version":1}`:                    Defaults(),
		`{"version":1,"keep_awake":false}`: {PINEverySession: true, NotifyConnection: true},
		`{"version":1,"pin_every_session":null,"notify_connection":false}`: {PINEverySession: true, KeepAwake: true},
	} {
		dir := t.TempDir()
		put(t, filepath.Join(dir, "settings.json"), content)
		if _, got := open(t, dir); got != want {
			t.Errorf("%s: %+v, want %+v", content, got, want)
		}
	}
}

// SPEC-014 AC-7: a file that cannot be used gives the factory options and says why; only a choice of the user replaces
// it, and after that the program writes what it notes again.
func TestUnusableFile(t *testing.T) {
	for name, tc := range map[string]struct{ content, reason string }{
		"empty":           {"", "EOF"},
		"not JSON":        {"opções", "invalid character"},
		"cut":             {goodFile[:len(goodFile)/2], "unexpected EOF"},
		"an array":        {"[" + goodFile + "]", "cannot unmarshal"},
		"null":            {"null", "unknown version 0"},
		"wrong type":      {`{"version":1,"keep_awake":"no"}`, "cannot unmarshal"},
		"unknown field":   {`{"version":1,"pin_every_session":false,"theme":"dark"}`, `unknown field "theme"`},
		"no version":      {`{"pin_every_session":false}`, "unknown version 0"},
		"newer version":   {`{"version":2,"pin_every_session":false}`, "unknown version 2"},
		"two documents":   {goodFile + goodFile, "more than one document"},
		"something after": {goodFile + "x", "more than one document"},
	} {
		t.Run(name, func(t *testing.T) {
			dir := t.TempDir()
			path := filepath.Join(dir, "settings.json")
			put(t, path, tc.content)
			store, values, err := Open(dir)
			if err == nil || !strings.Contains(err.Error(), tc.reason) || strings.Contains(err.Error(), dir) {
				t.Fatalf("err = %v, want one that says %q and not where the file is", err, tc.reason)
			}
			if store == nil || values != Defaults() {
				t.Fatalf("Open = %v, %+v; want a store and the factory options", store, values)
			}

			values.CloseNoticeShown = true
			if err := store.Remember(values); err != nil {
				t.Fatalf("Remember: %v", err)
			}
			if after := read(t, path); after != tc.content {
				t.Fatalf("Remember changed the file to %q", after)
			}

			values.KeepAwake = false
			if err := store.Save(values); err != nil {
				t.Fatalf("Save: %v", err)
			}
			if _, got := open(t, dir); got != values {
				t.Fatalf("after Save: %+v, want %+v", got, values)
			}
			values.NotifyConnection = false
			if err := store.Remember(values); err != nil {
				t.Fatalf("Remember after Save: %v", err)
			}
			if _, got := open(t, dir); got != values {
				t.Fatalf("after Remember: %+v, want %+v", got, values)
			}
		})
	}
}

// SPEC-014 AC-7: a file that the system cannot read is unusable too, and the error, which goes to the log, has no path.
func TestReadError(t *testing.T) {
	dir := t.TempDir()
	path := filepath.Join(dir, "settings.json")
	if err := os.Mkdir(path, 0o700); err != nil {
		t.Fatal(err)
	}
	store, values, err := Open(dir)
	if err == nil || strings.Contains(err.Error(), dir) || values != Defaults() {
		t.Fatalf("Open = %+v, %v", values, err)
	}
	if err := store.Remember(values); err != nil {
		t.Fatalf("Remember: %v", err)
	}
	// Nothing can take the place of a folder: the choice fails to be written, and the file is still not the program's.
	if err := store.Save(values); err == nil || strings.Contains(err.Error(), dir) {
		t.Fatalf("Save = %v, want an error without the folder", err)
	}
	if err := store.Remember(values); err != nil {
		t.Fatalf("Remember after a failed Save: %v", err)
	}
	if got := files(t, dir); !slices.Equal(got, []string{"settings.json"}) {
		t.Fatalf("folder holds %q, want no leftover", got)
	}
}

func TestSaveWhenTheFolderCannotBeMade(t *testing.T) {
	dir := filepath.Join(t.TempDir(), "LazyRemote")
	store, values := open(t, dir)
	put(t, dir, "a file where the folder should be")
	for name, write := range map[string]func(Settings) error{"Save": store.Save, "Remember": store.Remember} {
		// On some systems Remember already finds that the file cannot be read, and leaves it alone.
		err := write(values)
		if err == nil && name == "Save" {
			t.Fatalf("%s: no error", name)
		}
		if err != nil && strings.Contains(err.Error(), filepath.Dir(dir)) {
			t.Fatalf("%s: the error has the path: %v", name, err)
		}
	}
}

// SPEC-014 AC-7: a program that reads the file for a moment, like an antivirus, doesn't lose what the user chose.
func TestOptionIsWrittenAfterAnotherProgramReadsTheFile(t *testing.T) {
	dir := t.TempDir()
	path := filepath.Join(dir, "settings.json")
	put(t, path, goodFile)
	store, values := open(t, dir)
	reader, err := os.Open(path)
	if err != nil {
		t.Fatal(err)
	}
	defer reader.Close()
	replace := store.replace
	store.replace = func(newPath, path string) error {
		time.AfterFunc(20*time.Millisecond, func() { reader.Close() }) // so the first try finds the file open
		return replace(newPath, path)
	}
	values.KeepAwake = true
	if err := store.Save(values); err != nil {
		t.Fatalf("Save while the file is being read: %v", err)
	}
	if _, got := open(t, dir); got != values {
		t.Fatalf("after reopening %+v, want %+v", got, values)
	}
}

// SPEC-014 AC-7: a write that stops halfway, or before the new file takes the place of the old one, leaves the previous
// file whole and nothing beside it.
func TestInterruptedWriteKeepsThePreviousFile(t *testing.T) {
	powerCut := errors.New("power cut")
	for name, interrupt := range map[string]func(*Store){
		"halfway through the new file": func(s *Store) {
			s.write = func(f *os.File, data []byte) error {
				if _, err := f.Write(data[:len(data)/2]); err != nil {
					return err
				}
				return powerCut
			}
		},
		"before the swap": func(s *Store) {
			s.replace = func(string, string) error { return powerCut }
		},
	} {
		for method, write := range map[string]func(*Store, Settings) error{
			"Save": (*Store).Save, "Remember": (*Store).Remember,
		} {
			t.Run(name+", "+method, func(t *testing.T) {
				dir := t.TempDir()
				path := filepath.Join(dir, "settings.json")
				put(t, path, goodFile)
				store, _ := open(t, dir)
				interrupt(store)
				if err := write(store, Defaults()); !errors.Is(err, powerCut) {
					t.Fatalf("err = %v, want the interruption", err)
				}
				if after := read(t, path); after != goodFile {
					t.Fatalf("the file changed: %s", after)
				}
				if got := files(t, dir); !slices.Equal(got, []string{"settings.json"}) {
					t.Fatalf("folder holds %q, want only the options", got)
				}
				if _, got := open(t, dir); got != chosen {
					t.Fatalf("the previous options read as %+v", got)
				}
			})
		}
	}
}

// A choice that could not be written over an unusable file does not turn that file into the program's.
func TestInterruptedSaveKeepsAnUnusableFileAlone(t *testing.T) {
	dir := t.TempDir()
	path := filepath.Join(dir, "settings.json")
	put(t, path, "broken")
	store, values, err := Open(dir)
	if err == nil {
		t.Fatal("Open: no error")
	}
	powerCut := errors.New("power cut")
	store.replace = func(string, string) error { return powerCut }
	if err := store.Save(values); !errors.Is(err, powerCut) {
		t.Fatalf("Save = %v", err)
	}
	store.replace = os.Rename
	if err := store.Remember(values); err != nil || read(t, path) != "broken" {
		t.Fatalf("Remember = %v, file %q", err, read(t, path))
	}
}

// SPEC-014 AC-7: the file may be swapped while the program runs. What the program notes never replaces one that cannot
// be used, nor one that is there in place of an unusable one; only a choice of the user does.
func TestFileSwappedWhileTheProgramRuns(t *testing.T) {
	dir := t.TempDir()
	path := filepath.Join(dir, "settings.json")
	const newer = `{"version":2}`

	store, values := open(t, dir)
	put(t, path, newer)
	if err := store.Remember(values); err != nil || read(t, path) != newer {
		t.Fatalf("Remember = %v, file %q", err, read(t, path))
	}
	if err := store.Save(chosen); err != nil {
		t.Fatal(err)
	}
	if _, got := open(t, dir); got != chosen {
		t.Fatalf("after Save: %+v", got)
	}

	put(t, path, newer)
	unusable, values, err := Open(dir)
	if err == nil {
		t.Fatal("Open: no error")
	}
	put(t, path, goodFile)
	if err := unusable.Remember(values); err != nil || read(t, path) != goodFile {
		t.Fatalf("Remember = %v, file %q", err, read(t, path))
	}
}

// A power cut leaves the unfinished new file behind, and the options are still read.
func TestLeftoverOfAnInterruptedWriteIsIgnored(t *testing.T) {
	dir := t.TempDir()
	put(t, filepath.Join(dir, "settings.json"), goodFile)
	put(t, filepath.Join(dir, "settings-123.tmp"), goodFile[:10])
	if _, got := open(t, dir); got != chosen {
		t.Fatalf("options = %+v", got)
	}
}
