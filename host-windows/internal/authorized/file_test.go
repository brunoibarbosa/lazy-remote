package authorized

import (
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/sha256"
	"crypto/x509"
	"crypto/x509/pkix"
	"encoding/hex"
	"encoding/json"
	"errors"
	"math/big"
	"os"
	"path/filepath"
	"slices"
	"strings"
	"testing"
	"time"
)

func open(t *testing.T, dir string) *List {
	t.Helper()
	list, err := Open(dir)
	if err != nil {
		t.Fatalf("Open: %v", err)
	}
	return list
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

func sameEntries(a, b []Phone) bool {
	return slices.EqualFunc(a, b, func(x, y Phone) bool {
		return x.Name == y.Name && x.Key == y.Key && x.Added.Equal(y.Added) && x.LastUsed.Equal(y.LastUsed)
	})
}

// SPEC-011 AC-8: the list is still there after the host starts again, with its order and its dates.
func TestListSurvivesRestarting(t *testing.T) {
	dir := filepath.Join(t.TempDir(), "LazyRemote")
	first := open(t, dir) // neither the folder nor the file exist yet
	if len(first.Phones()) != 0 || first.Path() != filepath.Join(dir, "authorized-phones.json") {
		t.Fatalf("new list = %v at %q", first.Phones(), first.Path())
	}
	zone := time.FixedZone("BRT", -3*60*60)
	if err := first.Authorize(Key{1}, "Celular pessoal", time.Date(2026, 12, 24, 14, 32, 5, 7, zone)); err != nil {
		t.Fatal(err)
	}
	if err := first.Authorize(Key{2}, "Tablet da sala", at(9)); err != nil {
		t.Fatal(err)
	}
	if err := first.Use(Key{2}, at(11)); err != nil {
		t.Fatal(err)
	}

	second := open(t, dir)
	if !sameEntries(second.Phones(), first.Phones()) {
		t.Fatalf("after restarting: %+v, want %+v", second.Phones(), first.Phones())
	}
	if !second.Remove(Key{1}) {
		t.Fatal("remove")
	}
	if err := second.Save(); err != nil {
		t.Fatal(err)
	}
	if third := open(t, dir); names(third.Phones()) != "Tablet da sala" {
		t.Fatalf("after removing: %q", names(third.Phones()))
	}
	if got := files(t, dir); !slices.Equal(got, []string{"authorized-phones.json"}) {
		t.Fatalf("folder holds %q, want only the list", got)
	}
}

// The file holds the name, the hash of the key and two dates, and nothing that lets anyone in.
func TestFileHoldsOnlyWhatTheListNeeds(t *testing.T) {
	dir := t.TempDir()
	key := Key(sha256.Sum256([]byte("public key")))
	if err := open(t, dir).Authorize(key, "Celular", at(14)); err != nil {
		t.Fatal(err)
	}
	var stored struct {
		Version int              `json:"version"`
		Phones  []map[string]any `json:"phones"`
	}
	if err := json.Unmarshal([]byte(read(t, filepath.Join(dir, "authorized-phones.json"))), &stored); err != nil {
		t.Fatal(err)
	}
	want := map[string]any{
		"name": "Celular", "key_sha256": hex.EncodeToString(key[:]),
		"authorized_at": "2026-12-24T14:00:00Z", "last_used_at": "2026-12-24T14:00:00Z",
	}
	if stored.Version != 1 || len(stored.Phones) != 1 {
		t.Fatalf("file = %+v", stored)
	}
	for field, value := range want {
		if stored.Phones[0][field] != value {
			t.Errorf("%s = %v, want %v", field, stored.Phones[0][field], value)
		}
	}
	if len(stored.Phones[0]) != len(want) {
		t.Errorf("entry has other fields: %v", stored.Phones[0])
	}
}

// SPEC-011 AC-8: a program that reads the list for a moment, like an antivirus, doesn't keep a new phone out of it.
func TestListIsWrittenAfterAnotherProgramReadsIt(t *testing.T) {
	dir := t.TempDir()
	list := open(t, dir)
	if err := list.Authorize(Key{1}, "a", at(1)); err != nil {
		t.Fatal(err)
	}
	reader, err := os.Open(list.Path())
	if err != nil {
		t.Fatal(err)
	}
	defer reader.Close()
	store := list.store.(*FileStore)
	replace := store.replace
	store.replace = func(newPath, path string) error {
		time.AfterFunc(20*time.Millisecond, func() { reader.Close() }) // so the first try finds the file open
		return replace(newPath, path)
	}
	if err := list.Authorize(Key{2}, "b", at(2)); err != nil {
		t.Fatalf("Authorize while the list is being read: %v", err)
	}
	if got := open(t, dir).Phones(); !sameEntries(got, list.Phones()) || len(got) != 2 {
		t.Fatalf("after restarting: %+v, want %+v", got, list.Phones())
	}
}

// SPEC-011 AC-8: a write that stops halfway, or before the new file takes the place of the old one, leaves the previous
// list whole.
func TestInterruptedWriteKeepsThePreviousList(t *testing.T) {
	powerCut := errors.New("power cut")
	for name, interrupt := range map[string]func(*FileStore){
		"halfway through the new file": func(s *FileStore) {
			s.write = func(f *os.File, data []byte) error {
				if _, err := f.Write(data[:len(data)/2]); err != nil {
					return err
				}
				return powerCut
			}
		},
		"before the swap": func(s *FileStore) {
			s.replace = func(string, string) error { return powerCut }
		},
	} {
		t.Run(name, func(t *testing.T) {
			dir := t.TempDir()
			path := filepath.Join(dir, "authorized-phones.json")
			list := open(t, dir)
			if err := list.Authorize(Key{1}, "a", at(1)); err != nil {
				t.Fatal(err)
			}
			before := read(t, path)
			interrupt(list.store.(*FileStore))
			if err := list.Authorize(Key{2}, "b", at(2)); !errors.Is(err, powerCut) {
				t.Fatalf("err = %v, want the interruption", err)
			}
			if after := read(t, path); after != before {
				t.Fatalf("the list changed:\n%s", after)
			}
			if got := files(t, dir); !slices.Equal(got, []string{"authorized-phones.json"}) {
				t.Fatalf("folder holds %q, want only the list", got)
			}
			if names(open(t, dir).Phones()) != "a" {
				t.Fatal("the previous list cannot be read")
			}
		})
	}
}

// SPEC-011 AC-8: a power cut leaves the unfinished new file behind, and the host still reads the list.
func TestLeftoverOfAnInterruptedWriteIsIgnored(t *testing.T) {
	dir := t.TempDir()
	if err := open(t, dir).Authorize(Key{1}, "a", at(1)); err != nil {
		t.Fatal(err)
	}
	half := []byte(`{"version":1,"pho`)
	if err := os.WriteFile(filepath.Join(dir, "authorized-phones-123.tmp"), half, 0o600); err != nil {
		t.Fatal(err)
	}
	if got := names(open(t, dir).Phones()); got != "a" {
		t.Fatalf("list = %q", got)
	}
}

// SPEC-011 AC-9: a file that cannot be used gives a list that holds nobody, says where the file is and leaves it alone.
func TestUnusableFileIsReportedAndKept(t *testing.T) {
	entry := func(key byte) string {
		k := Key{key}
		return `{"name":"a","key_sha256":"` + hex.EncodeToString(k[:]) +
			`","authorized_at":"2026-12-24T14:00:00Z","last_used_at":"2026-12-24T14:00:00Z"}`
	}
	ten := make([]string, 0, MaxPhones+1)
	for i := range MaxPhones + 1 {
		ten = append(ten, entry(byte(i+1)))
	}
	list := func(entries ...string) string { return `{"version":1,"phones":[` + strings.Join(entries, ",") + `]}` }
	for name, content := range map[string]string{
		"empty":           "",
		"not JSON":        "lista",
		"cut":             `{"version":1,"phones":[`,
		"no version":      `{"phones":[]}`,
		"newer version":   `{"version":2,"phones":[]}`,
		"unknown field":   `{"version":1,"phones":[],"pin":"123456"}`,
		"two documents":   list() + list(),
		"ten phones":      list(ten...),
		"the same key":    list(entry(1), entry(1)),
		"short key":       strings.Replace(list(entry(1)), "0100", "01", 1),
		"key not hex":     strings.Replace(list(entry(1)), "0100", "zz00", 1),
		"no dates":        `{"version":1,"phones":[{"name":"a","key_sha256":"` + strings.Repeat("ab", 32) + `"}]}`,
		"unreadable date": strings.Replace(list(entry(1)), "2026-12-24T14:00:00Z", "ontem", 1),
	} {
		t.Run(name, func(t *testing.T) {
			dir := t.TempDir()
			path := filepath.Join(dir, "authorized-phones.json")
			if err := os.WriteFile(path, []byte(content), 0o600); err != nil {
				t.Fatal(err)
			}
			got, err := Open(dir)
			if !errors.Is(err, ErrUnreadable) || got == nil || got.Readable() {
				t.Fatalf("Open = %+v, %v; want an unreadable list", got, err)
			}
			if got.Path() != path || len(got.Phones()) != 0 {
				t.Fatalf("path %q, phones %v", got.Path(), got.Phones())
			}
			_ = got.Authorize(Key{1}, "b", at(1))
			_ = got.Use(Key{1}, at(1))
			got.Remove(Key{1})
			_ = got.Save()
			if after := read(t, path); after != content {
				t.Fatalf("the file was changed to %q", after)
			}
		})
	}
	t.Run("a folder in its place", func(t *testing.T) {
		dir := t.TempDir()
		if err := os.Mkdir(filepath.Join(dir, "authorized-phones.json"), 0o700); err != nil {
			t.Fatal(err)
		}
		if got, err := Open(dir); !errors.Is(err, ErrUnreadable) || got.Readable() {
			t.Fatalf("Open = %+v, %v", got, err)
		}
	})
}

// SPEC-011 AC-3 and AC-4: a phone is its public key; the name and the validity of the certificate do not count.
func TestKeyOfIsThePublicKey(t *testing.T) {
	private, err := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	if err != nil {
		t.Fatal(err)
	}
	certificate := func(name string, serial int64) *x509.Certificate {
		tmpl := &x509.Certificate{
			SerialNumber: big.NewInt(serial), Subject: pkix.Name{CommonName: name},
			NotBefore: at(0).AddDate(-9, 0, 0), NotAfter: at(0).AddDate(-8, 0, 0),
		}
		der, err := x509.CreateCertificate(rand.Reader, tmpl, tmpl, &private.PublicKey, private)
		if err != nil {
			t.Fatal(err)
		}
		cert, err := x509.ParseCertificate(der)
		if err != nil {
			t.Fatal(err)
		}
		return cert
	}
	public, err := x509.MarshalPKIXPublicKey(&private.PublicKey)
	if err != nil {
		t.Fatal(err)
	}
	want := Key(sha256.Sum256(public))
	if first, second := KeyOf(certificate("a", 1)), KeyOf(certificate("b", 2)); first != want || second != want {
		t.Fatalf("keys = %x and %x, want %x", first, second, want)
	}
}
