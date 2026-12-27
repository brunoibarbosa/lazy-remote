// Package startup is the option to open the host when the user signs in to Windows. The option lives in Windows: the
// entry of Lazy Remote among the programs that it opens for this user (docs/specs/SPEC-014-windows-window.md, "Opções
// da janela"). Nothing here depends on the system it runs on: the paths are read as Windows reads them.
package startup

import (
	"fmt"
	"strings"
	"unicode/utf16"
)

// maxCommandLength is the longest command line, in UTF-16 code units, that an entry of the Run key may hold
// (https://learn.microsoft.com/en-us/windows/win32/setupapi/run-and-runonce-registry-keys).
const maxCommandLength = 260

// Registry is the entry of Lazy Remote in the list of programs that Windows opens for the current user.
type Registry interface {
	// Read gives the command line of the entry; found is false when there is no entry.
	Read() (command string, found bool, err error)

	// Write creates the entry, or replaces the one there is.
	Write(command string) error

	// Delete removes the entry.
	Delete() error
}

// Entry turns the option on and off for one program file.
type Entry struct {
	registry   Registry
	executable string
	command    string
}

// New returns the option for the program in the file executable, whose entry opens it with args.
func New(registry Registry, executable string, args []string) *Entry {
	// The path is always quoted: it may have spaces, and a file name cannot have a quote.
	command := `"` + executable + `"`
	for _, arg := range args {
		command += " " + quote(arg)
	}
	return &Entry{registry: registry, executable: executable, command: command}
}

// Enabled reports whether Windows opens this same file when the user signs in, with any arguments. An entry that opens
// a copy of the program in another place counts as off.
func (e *Entry) Enabled() (bool, error) {
	command, found, err := e.registry.Read()
	if err != nil {
		return false, fmt.Errorf("startup: reading the entry: %w", err)
	}
	return found && e.opens(command), nil
}

// Set turns the option on or off. Turning it on also replaces an entry that opens another file; turning it off only
// removes one that opens this file. A command too long for Windows is an error, and the entry stays as it was: written,
// it would show the option on for a program that Windows may not open.
func (e *Entry) Set(on bool) error {
	if on {
		if length := len(utf16.Encode([]rune(e.command))); length > maxCommandLength {
			return fmt.Errorf("startup: the command has %d characters, more than the %d that Windows takes",
				length, maxCommandLength)
		}
		if err := e.registry.Write(e.command); err != nil {
			return fmt.Errorf("startup: writing the entry: %w", err)
		}
		return nil
	}
	enabled, err := e.Enabled()
	if err != nil || !enabled {
		return err
	}
	if err := e.registry.Delete(); err != nil {
		return fmt.Errorf("startup: deleting the entry: %w", err)
	}
	return nil
}

// opens reports whether the command runs this file: its path first, quoted or not, and then any arguments. Windows
// ignores the case of a path and takes both slashes.
func (e *Entry) opens(command string) bool {
	normalize := func(s string) string { return strings.ToLower(strings.ReplaceAll(s, "/", `\`)) }
	command, program := normalize(strings.TrimSpace(command)), normalize(e.executable)
	if quoted, found := strings.CutPrefix(command, `"`); found {
		path, _, _ := strings.Cut(quoted, `"`)
		return path == program
	}
	// Without quotes the path may have spaces, so the first one does not end it.
	rest, found := strings.CutPrefix(command, program)
	return found && (rest == "" || rest[0] == ' ' || rest[0] == '\t')
}

// quote writes an argument so that Windows reads it back as one: in quotes only if it has to, with a backslash before
// each quote that is part of it, and with the backslashes before a quote doubled.
func quote(arg string) string {
	if arg != "" && !strings.ContainsAny(arg, " \t\"") {
		return arg
	}
	var b strings.Builder
	b.WriteByte('"')
	backslashes := 0
	for _, r := range arg {
		switch r {
		case '\\':
			backslashes++
		case '"':
			b.WriteString(strings.Repeat(`\`, backslashes+1))
			backslashes = 0
		default:
			backslashes = 0
		}
		b.WriteRune(r)
	}
	b.WriteString(strings.Repeat(`\`, backslashes))
	b.WriteByte('"')
	return b.String()
}
