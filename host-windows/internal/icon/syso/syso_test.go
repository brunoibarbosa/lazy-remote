package syso

import (
	"bytes"
	"debug/pe"
	"image"
	"image/png"
	"os"
	"testing"

	"lazy-remote/host-windows/internal/icon"
)

const committed = "../../../cmd/lazyremote-host/rsrc_windows_amd64.syso"

// SPEC-014 AC-23: the file that go build links into the program is what the code writes now.
func TestCommittedObjectIsUpToDate(t *testing.T) {
	got, err := os.ReadFile(committed)
	if err != nil {
		t.Fatalf("%v: run go run ./cmd/generate-resources", err)
	}
	// The image of 256 px is compressed, and another release of Go may compress it differently: its pixels are
	// compared, and the rest of the file byte by byte.
	start := bytes.Index(got, []byte("\x89PNG\r\n\x1a\n"))
	end := bytes.Index(got, []byte("IEND\xae\x42\x60\x82")) + 8
	if start < 0 || end < start {
		t.Fatalf("%s has no PNG image", committed)
	}
	img, err := png.Decode(bytes.NewReader(got[start:end]))
	if err != nil {
		t.Fatal(err)
	}
	if nrgba, ok := img.(*image.NRGBA); !ok || !bytes.Equal(nrgba.Pix, icon.Draw(256, false).Pix) {
		t.Fatalf("%s has another drawing: run go run ./cmd/generate-resources", committed)
	}
	ico := icon.ICO()
	last := ico[6+16*(int(le.Uint16(ico[4:]))-1):] // the entry of the 256 px image, which comes last in the file
	at := le.Uint32(last[12:])
	le.PutUint32(last[8:], uint32(end-start))
	if want := Build(append(ico[:at], got[start:end]...)); !bytes.Equal(got, want) {
		t.Fatalf("%s is out of date: run go run ./cmd/generate-resources", committed)
	}
}

// walk reads the resource section as Windows does, from the table of the types, and returns the data of each resource
// by type and number. The numbers of a table must go up, as Windows searches them, and each address must have its
// relocation.
func walk(t *testing.T, section []byte, relocated map[uint32]bool) map[[2]uint32][]byte {
	t.Helper()
	const subtable = 1 << 31
	table := func(at uint32) (lines [][2]uint32) {
		if named := le.Uint16(section[at+12:]); named != 0 {
			t.Fatalf("the table at %d has %d names", at, named)
		}
		for i := range uint32(le.Uint16(section[at+14:])) {
			line := [2]uint32{le.Uint32(section[at+16+8*i:]), le.Uint32(section[at+20+8*i:])}
			if i > 0 && line[0] <= lines[i-1][0] {
				t.Fatalf("the table at %d is out of order", at)
			}
			lines = append(lines, line)
		}
		return lines
	}
	below := func(line [2]uint32) [][2]uint32 {
		if line[1]&subtable == 0 {
			t.Fatalf("line %d leads to an entry, want a table", line[0])
		}
		return table(line[1] &^ subtable)
	}
	found := map[[2]uint32][]byte{}
	for _, typ := range table(0) {
		for _, number := range below(typ) {
			languages := below(number)
			if len(languages) != 1 {
				t.Fatalf("resource %d/%d has %d languages", typ[0], number[0], len(languages))
			}
			entry := languages[0][1]
			if !relocated[entry] {
				t.Errorf("resource %d/%d: no relocation for its address", typ[0], number[0])
			}
			at, size := le.Uint32(section[entry:]), le.Uint32(section[entry+4:])
			found[[2]uint32{typ[0], number[0]}] = section[at : at+size]
		}
	}
	return found
}

// SPEC-014 AC-23: Windows finds the icon under the number 3, with every image of the .ico file, and the name of the
// program. Its version goes along, as text and as numbers.
func TestObjectHoldsTheIconTheNameAndTheVersion(t *testing.T) {
	ico := icon.ICO()
	object, err := pe.NewFile(bytes.NewReader(Build(ico)))
	if err != nil {
		t.Fatal(err)
	}
	if object.Machine != pe.IMAGE_FILE_MACHINE_AMD64 || len(object.Sections) != 1 {
		t.Fatalf("machine %#x with %d sections", object.Machine, len(object.Sections))
	}
	if sectionName := object.Sections[0].Name; sectionName != ".rsrc" {
		t.Fatalf("the section is %q, want .rsrc", sectionName)
	}
	section, err := object.Sections[0].Data()
	if err != nil {
		t.Fatal(err)
	}
	relocated := map[uint32]bool{}
	for _, r := range object.Sections[0].Relocs {
		if r.Type != 3 || object.COFFSymbols[r.SymbolTableIndex].SectionNumber != 1 {
			t.Errorf("relocation %+v is not relative to the section", r)
		}
		relocated[r.VirtualAddress] = true
	}
	resources := walk(t, section, relocated)

	count := int(le.Uint16(ico[4:]))
	group := resources[[2]uint32{14, 3}]
	if len(resources) != count+2 || len(group) != 6+14*count || !bytes.Equal(group[:6], ico[:6]) {
		t.Fatalf("%d resources, group of %d bytes", len(resources), len(group))
	}
	for i := range count {
		entry, inGroup := ico[6+16*i:], group[6+14*i:]
		size, at := le.Uint32(entry[8:]), le.Uint32(entry[12:])
		number := uint32(le.Uint16(inGroup[12:]))
		if !bytes.Equal(inGroup[:12], entry[:12]) || !bytes.Equal(resources[[2]uint32{3, number}], ico[at:at+size]) {
			t.Errorf("image %d of the group is not that of the .ico file", i)
		}
	}

	version := resources[[2]uint32{16, 1}]
	for key, want := range map[string]string{
		"FileDescription": "Lazy Remote", "ProductName": "Lazy Remote",
		"FileVersion": programVersion, "ProductVersion": programVersion,
	} {
		found := bytes.Index(version, utf16z(key))
		value := (found + len(utf16z(key)) + 3) &^ 3 // the value starts at the next multiple of 4
		if found < 0 || !bytes.HasPrefix(version[value:], utf16z(want)) {
			t.Errorf("%s is not %q", key, want)
		}
	}
	fixed := bytes.Index(version, le.AppendUint32(nil, 0xFEEF04BD)) // the signature of VS_FIXEDFILEINFO
	if fixed < 0 {
		t.Fatal("no VS_FIXEDFILEINFO")
	}
	high, low := fixedVersion(programVersion)
	for at, want := range map[int]uint32{8: high, 12: low, 16: high, 20: low} { // of the file, then of the product
		if got := le.Uint32(version[fixed+at:]); got != want {
			t.Errorf("VS_FIXEDFILEINFO at %d is %#08x, want %#08x", at, got, want)
		}
	}
}

// VS_FIXEDFILEINFO holds x.y.z.0 in two numbers, the first part of each in the high word.
func TestFixedVersion(t *testing.T) {
	for text, want := range map[string][2]uint32{
		"0.1.0":         {0x00000001, 0},
		"2.3.4":         {0x00020003, 0x00040000},
		"65535.10.1234": {0xFFFF000A, 0x04D20000},
	} {
		if high, low := fixedVersion(text); high != want[0] || low != want[1] {
			t.Errorf("fixedVersion(%q) = %#08x, %#08x, want %#08x, %#08x", text, high, low, want[0], want[1])
		}
	}
	for _, text := range []string{"", "1.2", "1.2.3.4", "1.2.x", "1.2.65536"} {
		func() {
			defer func() {
				if recover() == nil {
					t.Errorf("fixedVersion(%q) did not panic", text)
				}
			}()
			fixedVersion(text)
		}()
	}
}
