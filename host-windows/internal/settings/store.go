package settings

import (
	"bytes"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"io/fs"
	"os"
	"path/filepath"

	"lazy-remote/host-windows/internal/replace"
)

// fileName is the options inside the configuration folder. It is a JSON document with "version",
// "pin_every_session", "notify_connection", "keep_awake" and "close_notice_shown" (SPEC-014, "O que o programa
// guarda").
const fileName = "settings.json"

// fileVersion changes with the format, so that an older host leaves a newer file alone.
const fileVersion = 1

type fileData struct {
	Version int `json:"version"`
	fileSettings
}

// fileSettings has the fields of Settings, in the same order, so that one converts to the other: a field added to
// Settings and not here stops the build.
type fileSettings struct {
	PINEverySession  bool `json:"pin_every_session"`
	NotifyConnection bool `json:"notify_connection"`
	KeepAwake        bool `json:"keep_awake"`
	CloseNoticeShown bool `json:"close_notice_shown"`
}

// Store keeps the options in a file. It is for a single goroutine.
type Store struct {
	path string

	// unreadable is set while the file found by Open cannot be used and the user has not chosen anything over it.
	unreadable bool

	// write fills the new file and replace puts it in the place of the old one; tests interrupt them.
	write   func(f *os.File, data []byte) error
	replace func(oldPath, newPath string) error
}

// Defaults are the options of a program that was never changed: the safe ones, with a PIN in every session.
func Defaults() Settings {
	return Settings{PINEverySession: true, NotifyConnection: true, KeepAwake: true}
}

// Open reads the options kept in the folder dir; without a file they are the factory ones. When the file cannot be
// used, the options are the factory ones too, the error says why, and the file stays as it is until Save.
func Open(dir string) (*Store, Settings, error) {
	store := &Store{
		path: filepath.Join(dir, fileName),
		write: func(f *os.File, data []byte) error {
			if _, err := f.Write(data); err != nil {
				return err
			}
			// On disk before it takes the place of the old file: a power cut must not leave an empty one.
			return f.Sync()
		},
		replace: replace.File,
	}
	values, err := store.load()
	if err != nil {
		store.unreadable = true
		return store, Defaults(), fmt.Errorf("settings: %s cannot be used: %w", fileName, err)
	}
	return store, values, nil
}

// Save writes what the user chose, also over a file that could not be read. The options go to a new file that then
// takes the place of the old one, so an interrupted write leaves the previous file whole.
func (s *Store) Save(values Settings) error {
	encoded, err := json.MarshalIndent(fileData{Version: fileVersion, fileSettings: fileSettings(values)}, "", "  ")
	if err == nil {
		err = s.replaceFile(encoded)
	}
	if err != nil {
		return fmt.Errorf("settings: saving %s: %w", fileName, err)
	}
	s.unreadable = false
	return nil
}

// Remember writes what the program itself noted. It leaves a file that cannot be read alone and returns nil: only a
// choice of the user replaces such a file.
func (s *Store) Remember(values Settings) error {
	if s.unreadable {
		return nil
	}
	// The file may also have been changed while the program runs.
	if _, err := s.load(); err != nil {
		return nil
	}
	return s.Save(values)
}

// load reads the file, refusing what is not in this format. An option that the file doesn't have keeps its factory
// value, so that a missing one never stops asking for the PIN.
func (s *Store) load() (Settings, error) {
	raw, err := os.ReadFile(s.path)
	if errors.Is(err, fs.ErrNotExist) {
		return Defaults(), nil
	}
	if err != nil {
		return Settings{}, withoutPath(err)
	}
	data := fileData{fileSettings: fileSettings(Defaults())}
	decoder := json.NewDecoder(bytes.NewReader(raw))
	decoder.DisallowUnknownFields()
	if err := decoder.Decode(&data); err != nil {
		return Settings{}, err
	}
	if _, err := decoder.Token(); !errors.Is(err, io.EOF) {
		return Settings{}, errors.New("more than one document")
	}
	if data.Version != fileVersion {
		return Settings{}, fmt.Errorf("unknown version %d", data.Version)
	}
	return Settings(data.fileSettings), nil
}

func (s *Store) replaceFile(data []byte) error {
	dir := filepath.Dir(s.path)
	if err := os.MkdirAll(dir, 0o700); err != nil {
		return withoutPath(err)
	}
	f, err := os.CreateTemp(dir, "settings-*.tmp")
	if err != nil {
		return withoutPath(err)
	}
	err = errors.Join(withoutPath(s.write(f, data)), withoutPath(f.Close()))
	if err == nil {
		err = withoutPath(s.replace(f.Name(), s.path))
	}
	if err != nil {
		return errors.Join(err, withoutPath(os.Remove(f.Name())))
	}
	return nil
}

// withoutPath takes the paths out of an error of the file system: they hold the name of the user, and the error goes to
// the log.
func withoutPath(err error) error {
	var path *fs.PathError
	if errors.As(err, &path) {
		return fmt.Errorf("%s: %w", path.Op, path.Err)
	}
	var link *os.LinkError
	if errors.As(err, &link) {
		return fmt.Errorf("%s: %w", link.Op, link.Err)
	}
	return err
}
