package noticekeys

import (
	"errors"
	"maps"
	"testing"
)

const (
	program = `C:\Users\João Ávila\Meus Programas\lazyremote-host.exe`
	shared  = `Software\Classes\CLSID\{0F82E845-CB89-4039-BDBF-67CA33254C76}\LocalServer32`
	// own is the key of the notices of this program alone, which stays.
	own = `Software\Classes\CLSID\{11111111-2222-3333-4444-555555555555}\LocalServer32`
)

// registry is the default value of some keys, kept in memory.
type registry struct {
	keys               map[string]string
	readErr, deleteErr error
}

func (r *registry) DefaultValue(key string) (string, bool, error) {
	value, found := r.keys[key]
	return value, found, r.readErr
}

func (r *registry) DeleteKey(key string) error {
	if r.deleteErr != nil {
		return r.deleteErr
	}
	delete(r.keys, key)
	return nil
}

// The key goes away only when it runs this very file: any other value is of another program.
func TestRemoveOnlyTheKeyOfThisProgram(t *testing.T) {
	for value, ours := range map[string]bool{
		program:             true,
		`"` + program + `"`: true,

		``:                                       false,
		`""`:                                     false,
		`"` + program:                            false,
		program + `"`:                            false,
		`"` + program + `" %1`:                   false,
		program + ` -Embedding`:                  false,
		program + `.old`:                         false,
		program[:len(program)-4]:                 false,
		`C:\Other\lazyremote-host.exe`:           false,
		`"C:\Program Files\Another\another.exe"`: false,
	} {
		keys := map[string]string{shared: value, own: `"` + program + `" %1`}
		r := &registry{keys: maps.Clone(keys)}
		if err := Remove(r, program); err != nil {
			t.Fatalf("%s: %v", value, err)
		}
		if ours {
			delete(keys, shared)
		}
		if !maps.Equal(r.keys, keys) {
			t.Errorf("%s: keys = %v, want %v", value, r.keys, keys)
		}
	}
}

func TestNoKey(t *testing.T) {
	r := &registry{keys: map[string]string{}, deleteErr: errors.New("there is nothing to delete")}
	if err := Remove(r, program); err != nil {
		t.Fatal(err)
	}
}

func TestErrors(t *testing.T) {
	denied := errors.New("denied")
	r := &registry{keys: map[string]string{shared: program}, readErr: denied}
	if err := Remove(r, program); !errors.Is(err, denied) || len(r.keys) != 1 {
		t.Errorf("reading: %v, %v", err, r.keys)
	}
	r = &registry{keys: map[string]string{shared: program}, deleteErr: denied}
	if err := Remove(r, program); !errors.Is(err, denied) {
		t.Errorf("deleting: %v", err)
	}
}
