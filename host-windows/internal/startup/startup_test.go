package startup

import (
	"errors"
	"strings"
	"testing"
)

const (
	program = `C:\Users\João Ávila\Meus Programas\lazyremote-host.exe`
	quoted  = `"` + program + `"`
)

// registry is the entry of Windows kept in memory.
type registry struct {
	command string
	found   bool

	readErr, writeErr, deleteErr error
	writes, deletes              int
}

func (r *registry) Read() (string, bool, error) { return r.command, r.found, r.readErr }

func (r *registry) Write(command string) error {
	if r.writeErr != nil {
		return r.writeErr
	}
	r.command, r.found = command, true
	r.writes++
	return nil
}

func (r *registry) Delete() error {
	if r.deleteErr != nil {
		return r.deleteErr
	}
	r.command, r.found = "", false
	r.deletes++
	return nil
}

func enabled(t *testing.T, e *Entry) bool {
	t.Helper()
	on, err := e.Enabled()
	if err != nil {
		t.Fatalf("Enabled: %v", err)
	}
	return on
}

// SPEC-014 AC-9: turning the option on writes the path in quotes and the arguments; turning it off removes the entry.
func TestSetWritesAndDeletesTheEntry(t *testing.T) {
	r := &registry{}
	e := New(r, program, []string{"-tray", "-port", "5000", "-codec", "h264"})
	if enabled(t, e) {
		t.Fatal("on without an entry")
	}
	if err := e.Set(true); err != nil {
		t.Fatal(err)
	}
	if want := quoted + " -tray -port 5000 -codec h264"; r.command != want {
		t.Fatalf("command = %s, want %s", r.command, want)
	}
	if !enabled(t, e) {
		t.Fatal("off after turning on")
	}
	if err := e.Set(false); err != nil {
		t.Fatal(err)
	}
	if r.found || r.deletes != 1 || enabled(t, e) {
		t.Fatalf("after turning off: %+v", r)
	}
	if err := e.Set(false); err != nil || r.deletes != 1 {
		t.Fatalf("turning off again: %v, %d deletes", err, r.deletes)
	}
}

// Each argument comes back as one: quotes only where Windows needs them.
func TestArgumentsAreQuotedWhereNeeded(t *testing.T) {
	for arg, want := range map[string]string{
		"-tray":      `-tray`,
		`C:\a\`:      `C:\a\`,
		"":           `""`,
		"a b":        `"a b"`,
		"a\tb":       "\"a\tb\"",
		`a"b`:        `"a\"b"`,
		`a\"b`:       `"a\\\"b"`,
		`a\b c`:      `"a\b c"`,
		`my folder\`: `"my folder\\"`,
		"é à":        `"é à"`,
	} {
		r := &registry{}
		if err := New(r, program, []string{arg}).Set(true); err != nil {
			t.Fatal(err)
		}
		if r.command != quoted+" "+want {
			t.Errorf("%q: command = %s, want the argument as %s", arg, r.command, want)
		}
	}
}

// SPEC-014 AC-9: the option shows as on only when the entry opens this same file, however its path is written.
func TestEnabledOnlyForThisFile(t *testing.T) {
	for command, want := range map[string]bool{
		quoted:                     true,
		quoted + " -tray":          true,
		quoted + " -tray -port 1":  true,
		quoted + " something else": true,
		"  " + quoted + " -tray":   true,
		program:                    true,
		program + " -tray":         true,
		program + "\t-tray":        true,
		`"c:\users\joão ávila\meus programas\LAZYREMOTE-HOST.EXE" -tray`: true,
		`C:\USERS\JOÃO ÁVILA\MEUS PROGRAMAS\lazyremote-host.exe`:         true,
		`"C:/Users/João Ávila/Meus Programas/lazyremote-host.exe" -tray`: true,
		`C:/Users/João Ávila/Meus Programas/lazyremote-host.exe -tray`:   true,

		``:   false,
		`""`: false,
		`"C:\Downloads\lazyremote-host.exe" -tray`:                 false,
		`C:\Users\João Ávila\lazyremote-host.exe -tray`:            false,
		`"C:\Users\Joao Avila\Meus Programas\lazyremote-host.exe"`: false,
		program + ".old":                                                 false,
		program + "2 -tray":                                              false,
		`"` + program + `.old" -tray`:                                    false,
		`"C:\Users\João Ávila\Meus Programas" -tray`:                     false,
		`C:\Users\João Ávila\Meus`:                                       false,
		`"C:\Windows\cmd.exe" /c ` + quoted:                              false,
		`C:\Windows\cmd.exe /c ` + program:                               false,
		`"C:\Users\João Ávila\Meus Programas\lazyremote-host.exe -tray`:  false,
		`'C:\Users\João Ávila\Meus Programas\lazyremote-host.exe' -tray`: false,
	} {
		e := New(&registry{command: command, found: true}, program, []string{"-tray"})
		if got := enabled(t, e); got != want {
			t.Errorf("%s: enabled = %v, want %v", command, got, want)
		}
	}
}

// SPEC-014 AC-9: an entry of the program in another folder counts as off and is left alone; turning the option on makes
// it open this file.
func TestEntryOfAnotherFolder(t *testing.T) {
	const other = `"C:\Downloads\lazyremote-host.exe" -tray`
	r := &registry{command: other, found: true}
	e := New(r, program, []string{"-tray"})
	if enabled(t, e) {
		t.Fatal("on with the entry of another file")
	}
	if err := e.Set(false); err != nil || r.command != other || r.deletes != 0 || r.writes != 0 {
		t.Fatalf("turning off: %v, %+v", err, r)
	}
	if err := e.Set(true); err != nil || r.command != quoted+" -tray" || !enabled(t, e) {
		t.Fatalf("turning on: %v, command %s", err, r.command)
	}
}

// An entry written by a run with other options still counts as on, and turning it on again takes those of this run.
func TestTurningOnAgainTakesTheArgumentsOfThisRun(t *testing.T) {
	r := &registry{command: quoted + " -tray -port 5000", found: true}
	e := New(r, program, []string{"-tray"})
	if !enabled(t, e) {
		t.Fatal("off with other arguments")
	}
	if err := e.Set(true); err != nil || r.command != quoted+" -tray" {
		t.Fatalf("Set: %v, command %s", err, r.command)
	}
}

// SPEC-014 AC-9: Windows takes up to 260 UTF-16 units in the command of the entry. A longer one is refused, and the
// entry there was stays as it was.
func TestCommandTooLongForWindows(t *testing.T) {
	// A path of that many UTF-16 units, which are neither its bytes nor its characters: "é" is two bytes and one unit,
	// and U+20000 is one character and two units. The command adds eight: the quotes and " -tray".
	path := func(units int) string { return `C:\` + strings.Repeat("é", units-9) + "\U00020000.exe" }
	const old = `"C:\Downloads\lazyremote-host.exe" -tray`

	r := &registry{command: old, found: true}
	e := New(r, path(252), []string{"-tray"})
	if err := e.Set(true); err != nil || r.command != `"`+path(252)+`" -tray` || !enabled(t, e) {
		t.Fatalf("260 units: %v, %d writes", err, r.writes)
	}

	r = &registry{command: old, found: true}
	err := New(r, path(253), []string{"-tray"}).Set(true)
	if err == nil || strings.Contains(err.Error(), path(253)) {
		t.Fatalf("261 units: err = %v, want one without the path", err)
	}
	if r.command != old || !r.found || r.writes != 0 || r.deletes != 0 {
		t.Fatalf("261 units changed the entry: %+v", r)
	}
}

// The window shows that Windows refused the change, and nothing is removed without knowing whose entry it is.
func TestErrorsOfWindows(t *testing.T) {
	refused := errors.New("refused")
	r := &registry{command: quoted, found: true, readErr: refused}
	e := New(r, program, nil)
	if on, err := e.Enabled(); on || !errors.Is(err, refused) {
		t.Errorf("Enabled = %v, %v", on, err)
	}
	if err := e.Set(false); !errors.Is(err, refused) || r.deletes != 0 {
		t.Errorf("Set(false) without reading: %v, %d deletes", err, r.deletes)
	}

	r = &registry{writeErr: refused}
	if err := New(r, program, nil).Set(true); !errors.Is(err, refused) {
		t.Errorf("Set(true) = %v", err)
	}

	r = &registry{command: quoted, found: true, deleteErr: refused}
	if err := New(r, program, nil).Set(false); !errors.Is(err, refused) || !r.found {
		t.Errorf("Set(false) = %v, %+v", err, r)
	}
}
