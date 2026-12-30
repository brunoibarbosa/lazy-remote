package input_test

import (
	"encoding/json"
	"os"
	"path/filepath"
	"strconv"
	"testing"

	"lazy-remote/host-windows/internal/input"
	"lazy-remote/host-windows/internal/protocol"
)

// keyPositions reads the table shared with the Android client.
func keyPositions(t *testing.T) map[uint16]string {
	t.Helper()
	raw, err := os.ReadFile(filepath.Join("..", "..", "..", "testdata", "protocol", "key-positions.json"))
	if err != nil {
		t.Fatal(err)
	}
	var file struct {
		Version uint16
		Keys    []struct{ Key, Position string }
	}
	if err := json.Unmarshal(raw, &file); err != nil {
		t.Fatal(err)
	}
	if file.Version != protocol.Version {
		t.Fatalf("the table is of version %d, want %d", file.Version, protocol.Version)
	}
	positions := make(map[uint16]string, len(file.Keys))
	for _, k := range file.Keys {
		position, err := strconv.ParseUint(k.Position, 0, 16)
		if err != nil {
			t.Fatalf("%s: %v", k.Key, err)
		}
		positions[uint16(position)] = k.Key
	}
	if len(file.Keys) != 107 || len(positions) != 107 {
		t.Fatalf("the table has %d keys in %d positions, want 107", len(file.Keys), len(positions))
	}
	return positions
}

// SPEC-007 AC-1 and AC-2: the host accepts the 107 positions of the shared table and no other value of the field. Each
// one is injected by its scan code, with the extended mark of the 0xE0 prefix. Num Lock and Pause go by virtual key,
// because Windows documents the same scan code for both, and only Num Lock is marked.
func TestLookupPositionIsTheSharedTable(t *testing.T) {
	names := keyPositions(t)
	for value := 0; value <= 0xFFFF; value++ {
		position := uint16(value)
		spec, ok := input.LookupPosition(position)
		name, listed := names[position]
		if ok != listed {
			t.Fatalf("LookupPosition(%#04x) ok = %v, want %v (%q)", position, ok, listed, name)
		}
		if !ok {
			continue
		}
		want := input.KeySpec{Scan: position & 0xFF, Extended: position>>8 == 0xE0, Position: position}
		switch name {
		case "Num Lock":
			want = input.KeySpec{VK: 0x90, Extended: true, Position: position}
		case "Pause":
			want = input.KeySpec{VK: 0x13, Position: position}
		}
		if spec != want {
			t.Errorf("%s: LookupPosition(%#04x) = %+v, want %+v", name, position, spec, want)
		}
	}
}

// SPEC-007 AC-14: a key of the bar and the same key of the physical keyboard are one key for Windows. The host knows it
// by the position, which does not depend on the layout for these keys.
func TestKeysOfTheBarKnowTheirPosition(t *testing.T) {
	names := keyPositions(t)
	for code, want := range map[uint16]string{
		input.KeyCtrl: "Left Ctrl", input.KeyAlt: "Left Alt", input.KeyShift: "Left Shift", input.KeyWin: "Left Win",
		input.KeyEsc: "Esc", input.KeyTab: "Tab", input.KeyBackspace: "Backspace", input.KeyEnter: "Enter",
		input.KeyDel: "Delete", input.KeyUp: "Up", input.KeyDown: "Down", input.KeyLeft: "Left", input.KeyRight: "Right",
		input.KeySpace: "Space", 0x0070: "F1", 0x0079: "F10", 0x007A: "F11", 0x007B: "F12",
	} {
		spec, ok := input.LookupKey(code)
		if !ok || names[spec.Position] != want {
			t.Errorf("LookupKey(%#04x) = %+v, which is %q, want %q", code, spec, names[spec.Position], want)
		}
	}
	// The place of a letter or a digit depends on the layout, so they stay apart from the physical ones.
	for _, code := range []uint16{'A', 'Z', '0', '9'} {
		if spec, ok := input.LookupKey(code); !ok || spec.Position != 0 {
			t.Errorf("LookupKey(%q) = %+v, want no position", rune(code), spec)
		}
	}
}
