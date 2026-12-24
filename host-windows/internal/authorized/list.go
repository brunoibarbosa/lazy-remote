// Package authorized keeps the phones that may start a session without a PIN: the list, the names shown for them and
// the file that holds them between runs of the host.
package authorized

import (
	"crypto/sha256"
	"crypto/x509"
	"errors"
	"slices"
	"time"
)

// MaxPhones is how many phones the list holds.
const MaxPhones = 9

// Key identifies a phone by the SHA-256 of its public key.
type Key [sha256.Size]byte

// KeyOf returns the Key of the certificate a phone presents. Only the public key counts: whoever holds the private one
// can make a certificate with any name and validity.
func KeyOf(cert *x509.Certificate) Key {
	return sha256.Sum256(cert.RawSubjectPublicKeyInfo)
}

// Phone is one phone of the list. Nothing in it lets anyone in.
type Phone struct {
	// Name is the name the phone gave, without control or invisible characters; it may be empty.
	Name string
	Key  Key
	// Added is when the phone was listed, and LastUsed when it last started a session.
	Added    time.Time
	LastUsed time.Time
}

var (
	// ErrFull reports that the list holds MaxPhones already.
	ErrFull = errors.New("authorized: the list is full")

	// ErrUnreadable reports that the stored list could not be read, so nobody is listed and nothing is written.
	ErrUnreadable = errors.New("authorized: the list could not be read")
)

// Store keeps the list between runs of the host.
type Store interface {
	// Save replaces the stored phones. When it fails, the previous ones stay as they were.
	Save([]Phone) error

	// Path is where the phones are stored, for the messages that mention it.
	Path() string
}

// List is the phones that start sessions without a PIN, in the order they were listed. It is not safe for concurrent
// use: the session manager guards it with the lock that decides who may start a session.
type List struct {
	store      Store
	phones     []Phone
	unreadable bool
	// unsaved are the names of the removed phones that the store still holds, because no write worked since.
	unsaved []string
}

// NewList returns the list of the phones kept in store.
func NewList(store Store, phones []Phone) *List {
	l := &List{store: store, phones: slices.Clone(phones)}
	for i := range l.phones {
		l.phones[i].Name = CleanName(l.phones[i].Name)
	}
	return l
}

// NewUnreadableList returns a list that holds nobody and never writes, so that what the store holds is not touched.
func NewUnreadableList(store Store) *List {
	return &List{store: store, unreadable: true}
}

// Path is where the list is stored.
func (l *List) Path() string { return l.store.Path() }

// Readable reports whether the stored list could be read.
func (l *List) Readable() bool { return !l.unreadable }

// Phones returns a copy of the list.
func (l *List) Phones() []Phone { return slices.Clone(l.phones) }

// Find returns the phone with that key.
func (l *List) Find(key Key) (Phone, bool) {
	if i := l.index(key); i >= 0 {
		return l.phones[i], true
	}
	return Phone{}, false
}

// Authorize lists the phone that typed the PIN, or updates the entry it already has with its current name. When the
// list cannot be written, a new phone is not added and a listed one stays listed: Find tells which happened.
func (l *List) Authorize(key Key, name string, now time.Time) error {
	if l.unreadable {
		return ErrUnreadable
	}
	if i := l.index(key); i >= 0 {
		l.phones[i].Name, l.phones[i].LastUsed = CleanName(name), now
		return l.Save()
	}
	if len(l.phones) >= MaxPhones {
		return ErrFull
	}
	l.phones = append(l.phones, Phone{Name: CleanName(name), Key: key, Added: now, LastUsed: now})
	if err := l.Save(); err != nil {
		l.phones = l.phones[:len(l.phones)-1]
		return err
	}
	return nil
}

// Use records that a listed phone started a session. The phone stays listed even when the list cannot be written.
func (l *List) Use(key Key, now time.Time) error {
	i := l.index(key)
	if i < 0 {
		return nil
	}
	l.phones[i].LastUsed = now
	return l.Save()
}

// Remove takes a phone off the list and reports whether it was there. It does not write: the caller ends the session
// of the phone first, which must not wait for a disk, and then calls Save.
func (l *List) Remove(key Key) bool {
	i := l.index(key)
	if i < 0 {
		return false
	}
	l.unsaved = append(l.unsaved, l.phones[i].Name)
	l.phones = slices.Delete(l.phones, i, i+1)
	return true
}

// Save writes the list.
func (l *List) Save() error {
	if l.unreadable {
		return ErrUnreadable
	}
	if err := l.store.Save(l.Phones()); err != nil {
		return err
	}
	l.unsaved = nil
	return nil
}

// Unsaved returns the names of the removed phones that would be back if the host were started again.
func (l *List) Unsaved() []string { return slices.Clone(l.unsaved) }

func (l *List) index(key Key) int {
	return slices.IndexFunc(l.phones, func(p Phone) bool { return p.Key == key })
}
