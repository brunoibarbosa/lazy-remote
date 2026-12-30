package authorized

import (
	"errors"
	"slices"
	"strings"
	"testing"
	"time"
)

// memoryStore keeps what the list writes, and fails on demand.
type memoryStore struct {
	saved []Phone
	saves int
	err   error
}

func (s *memoryStore) Save(phones []Phone) error {
	if s.err != nil {
		return s.err
	}
	s.saves++
	s.saved = slices.Clone(phones)
	return nil
}

func (*memoryStore) Path() string { return `C:\config\authorized-phones.json` }

var errDisk = errors.New("disk full")

func at(hour int) time.Time { return time.Date(2026, 12, 24, hour, 0, 0, 0, time.UTC) }

func names(phones []Phone) string {
	var all []string
	for _, p := range phones {
		all = append(all, p.Name)
	}
	return strings.Join(all, ",")
}

// SPEC-011 AC-2 and AC-10: phones are listed in the order they typed the PIN, up to 9, and each is written at once.
func TestAuthorizeListsUpToNine(t *testing.T) {
	store := &memoryStore{}
	list := NewList(store, nil)
	for i := range MaxPhones {
		if err := list.Authorize(Key{byte(i + 1)}, string(rune('a'+i)), at(i)); err != nil {
			t.Fatalf("phone %d: %v", i, err)
		}
	}
	if got := names(store.saved); got != "a,b,c,d,e,f,g,h,i" || names(list.Phones()) != got {
		t.Fatalf("stored %q, listed %q", got, names(list.Phones()))
	}
	saves := store.saves
	if err := list.Authorize(Key{100}, "j", at(10)); !errors.Is(err, ErrFull) {
		t.Fatalf("tenth phone: err = %v, want ErrFull", err)
	}
	if _, ok := list.Find(Key{100}); ok || store.saves != saves {
		t.Fatal("the tenth phone must not be listed nor written")
	}
}

// A listed phone that types the PIN again keeps its place and date, with the current name.
func TestAuthorizeUpdatesAListedPhone(t *testing.T) {
	store := &memoryStore{}
	list := NewList(store, nil)
	_ = list.Authorize(Key{1}, "old", at(1))
	_ = list.Authorize(Key{2}, "other", at(2))
	if err := list.Authorize(Key{1}, "new", at(3)); err != nil {
		t.Fatal(err)
	}
	got, ok := list.Find(Key{1})
	want := Phone{Name: "new", Key: Key{1}, Added: at(1), LastUsed: at(3)}
	if !ok || got != want || names(store.saved) != "new,other" {
		t.Fatalf("entry = %+v, stored %q; want %+v first", got, names(store.saved), want)
	}
}

func TestUseRecordsTheLastSession(t *testing.T) {
	store := &memoryStore{}
	list := NewList(store, []Phone{{Name: "a", Key: Key{1}, Added: at(1), LastUsed: at(1)}})
	if err := list.Use(Key{1}, at(5)); err != nil {
		t.Fatal(err)
	}
	if got := store.saved[0]; got.LastUsed != at(5) || got.Added != at(1) || got.Name != "a" {
		t.Fatalf("stored %+v", got)
	}
	if err := list.Use(Key{9}, at(6)); err != nil || store.saves != 1 {
		t.Fatalf("an unlisted key must write nothing: %v, %d saves", err, store.saves)
	}
}

// SPEC-011 AC-8: a write that fails leaves a new phone out, and a listed one in.
func TestWriteFailures(t *testing.T) {
	store := &memoryStore{}
	list := NewList(store, []Phone{{Name: "a", Key: Key{1}, Added: at(1), LastUsed: at(1)}})
	store.err = errDisk

	if err := list.Authorize(Key{2}, "b", at(2)); !errors.Is(err, errDisk) {
		t.Fatalf("new phone: err = %v", err)
	}
	if _, ok := list.Find(Key{2}); ok || names(list.Phones()) != "a" {
		t.Fatalf("an unwritten phone is listed: %q", names(list.Phones()))
	}
	if err := list.Authorize(Key{1}, "renamed", at(3)); !errors.Is(err, errDisk) {
		t.Fatalf("listed phone: err = %v", err)
	}
	if err := list.Use(Key{1}, at(4)); !errors.Is(err, errDisk) {
		t.Fatalf("use: err = %v", err)
	}
	if got, ok := list.Find(Key{1}); !ok || got.Name != "renamed" || got.LastUsed != at(4) {
		t.Fatalf("listed phone = %+v, %v", got, ok)
	}
}

// A removal holds even when it cannot be written, and the list says which names the file still has until a write works.
func TestRemoveAndUnsavedRemovals(t *testing.T) {
	store := &memoryStore{}
	list := NewList(store, []Phone{{Name: "a", Key: Key{1}}, {Name: "b", Key: Key{2}}, {Name: "c", Key: Key{3}}})
	if list.Remove(Key{9}) {
		t.Fatal("removed a phone that is not listed")
	}
	if !list.Remove(Key{2}) || names(list.Phones()) != "a,c" || store.saves != 0 {
		t.Fatalf("after removing b: %q, %d saves", names(list.Phones()), store.saves)
	}
	store.err = errDisk
	if err := list.Save(); !errors.Is(err, errDisk) {
		t.Fatalf("Save = %v", err)
	}
	if got := list.Unsaved(); !slices.Equal(got, []string{"b"}) {
		t.Fatalf("unsaved = %q, want b", got)
	}
	if !list.Remove(Key{1}) {
		t.Fatal("a was not removed")
	}
	_ = list.Save()
	if got := list.Unsaved(); !slices.Equal(got, []string{"b", "a"}) {
		t.Fatalf("unsaved = %q, want b and a", got)
	}
	store.err = nil
	if err := list.Authorize(Key{4}, "d", at(1)); err != nil {
		t.Fatal(err)
	}
	if got := list.Unsaved(); len(got) != 0 || names(store.saved) != "c,d" {
		t.Fatalf("unsaved = %q after a write that worked, stored %q", got, names(store.saved))
	}
}

// SPEC-011 AC-9: a list that could not be read holds nobody and is never written.
func TestUnreadableList(t *testing.T) {
	store := &memoryStore{}
	list := NewUnreadableList(store)
	if list.Readable() || list.Path() != store.Path() || len(list.Phones()) != 0 {
		t.Fatalf("list = %v %q %v", list.Readable(), list.Path(), list.Phones())
	}
	if err := list.Authorize(Key{1}, "a", at(1)); !errors.Is(err, ErrUnreadable) {
		t.Fatalf("Authorize = %v", err)
	}
	_, found := list.Find(Key{1})
	if found || list.Remove(Key{1}) || list.Use(Key{1}, at(2)) != nil || !errors.Is(list.Save(), ErrUnreadable) ||
		store.saves != 0 {
		t.Fatalf("an unreadable list was used: %v, %d saves", found, store.saves)
	}
}

// Stored names are cleaned on the way in, and the caller cannot change the list through what it got.
func TestNamesAreCleanedAndPhonesAreCopies(t *testing.T) {
	store := &memoryStore{}
	list := NewList(store, []Phone{{Name: "from\x1b file", Key: Key{1}}})
	_ = list.Authorize(Key{2}, "typed\u202e\n", at(1))
	if got := names(list.Phones()); got != "from file,typed" || names(store.saved) != got {
		t.Fatalf("names = %q, stored %q", got, names(store.saved))
	}
	list.Phones()[0].Name = "changed"
	if got, _ := list.Find(Key{1}); got.Name != "from file" {
		t.Fatalf("the list changed through a copy: %+v", got)
	}
}
