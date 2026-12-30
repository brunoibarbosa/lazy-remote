package authorized

import (
	"bytes"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"io/fs"
	"os"
	"path/filepath"
	"time"

	"lazy-remote/host-windows/internal/replace"
)

// fileName is the list inside the configuration folder. It is a JSON document with "version" and "phones", each with
// "name", "key_sha256", "authorized_at" and "last_used_at".
const fileName = "authorized-phones.json"

// fileVersion changes with the format, so that an older host leaves a newer file alone.
const fileVersion = 1

type fileData struct {
	Version int         `json:"version"`
	Phones  []filePhone `json:"phones"`
}

type filePhone struct {
	Name     string    `json:"name"`
	Key      string    `json:"key_sha256"`
	Added    time.Time `json:"authorized_at"`
	LastUsed time.Time `json:"last_used_at"`
}

// FileStore keeps the list in a file.
type FileStore struct {
	path string

	// write fills the new file and replace puts it in the place of the old one; tests interrupt them.
	write   func(f *os.File, data []byte) error
	replace func(oldPath, newPath string) error
}

// Open returns the list kept in the folder dir; without a file the list is empty. When the file cannot be used, the
// error says why, and the list returned holds nobody and never touches the file.
func Open(dir string) (*List, error) {
	store := &FileStore{
		path: filepath.Join(dir, fileName),
		write: func(f *os.File, data []byte) error {
			if _, err := f.Write(data); err != nil {
				return err
			}
			// On disk before it takes the place of the old list: a power cut must not leave an empty file.
			return f.Sync()
		},
		replace: replace.File,
	}
	phones, err := store.load()
	if err != nil {
		return NewUnreadableList(store), fmt.Errorf("%w: %w", ErrUnreadable, err)
	}
	return NewList(store, phones), nil
}

// Path implements Store.
func (s *FileStore) Path() string { return s.path }

// Save implements Store. The phones go to a new file that then takes the place of the old one, so an interrupted write
// leaves the previous list whole.
func (s *FileStore) Save(phones []Phone) error {
	data := fileData{Version: fileVersion, Phones: []filePhone{}}
	for _, p := range phones {
		data.Phones = append(data.Phones, filePhone{
			Name: p.Name, Key: hex.EncodeToString(p.Key[:]), Added: p.Added, LastUsed: p.LastUsed,
		})
	}
	encoded, err := json.MarshalIndent(data, "", "  ")
	if err != nil {
		return err
	}
	dir := filepath.Dir(s.path)
	if err := os.MkdirAll(dir, 0o700); err != nil {
		return err
	}
	f, err := os.CreateTemp(dir, "authorized-phones-*.tmp")
	if err != nil {
		return err
	}
	err = errors.Join(s.write(f, encoded), f.Close())
	if err == nil {
		err = s.replace(f.Name(), s.path)
	}
	if err != nil {
		return errors.Join(err, os.Remove(f.Name()))
	}
	return nil
}

// load reads the file, refusing anything that this host did not write in this format.
func (s *FileStore) load() ([]Phone, error) {
	raw, err := os.ReadFile(s.path)
	if errors.Is(err, fs.ErrNotExist) {
		return nil, nil
	}
	if err != nil {
		return nil, err
	}
	var data fileData
	decoder := json.NewDecoder(bytes.NewReader(raw))
	decoder.DisallowUnknownFields()
	if err := decoder.Decode(&data); err != nil {
		return nil, err
	}
	if _, err := decoder.Token(); !errors.Is(err, io.EOF) {
		return nil, errors.New("more than one document")
	}
	if data.Version != fileVersion {
		return nil, fmt.Errorf("unknown version %d", data.Version)
	}
	if len(data.Phones) > MaxPhones {
		return nil, fmt.Errorf("%d phones, more than %d", len(data.Phones), MaxPhones)
	}
	phones := make([]Phone, 0, len(data.Phones))
	seen := make(map[Key]bool)
	for _, p := range data.Phones {
		var key Key
		decoded, err := hex.DecodeString(p.Key)
		if err != nil || len(decoded) != len(key) {
			return nil, errors.New("a key is not a SHA-256 in hexadecimal")
		}
		copy(key[:], decoded)
		if seen[key] {
			return nil, errors.New("a key appears twice")
		}
		seen[key] = true
		if p.Added.IsZero() || p.LastUsed.IsZero() {
			return nil, errors.New("a date is missing")
		}
		phones = append(phones, Phone{Name: p.Name, Key: key, Added: p.Added, LastUsed: p.LastUsed})
	}
	return phones, nil
}
