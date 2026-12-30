// Package syso writes the resources of the executable of the host as an object file that the linker of Go takes in:
// the icon of the program and the name that Windows shows for it, as in the Task Manager and in the notice of the
// firewall (docs/specs/SPEC-014-windows-window.md, "Ícone do programa"), and its version, which the details of the file
// show. The formats are those that Microsoft documents for PE and COFF files, for their resources and for
// VS_VERSIONINFO.
package syso

import (
	"encoding/binary"
	"fmt"
	"strconv"
	"strings"
	"unicode/utf16"
)

var le = binary.LittleEndian

const (
	// iconGroup is the number of the icon of the program, which Wails and the notices of Windows look for.
	iconGroup = 3
	// name is what Windows calls the program.
	name = "Lazy Remote"
)

// programVersion is the version of the program, the same as versionName of the app and the newest version of
// CHANGELOG.md. scripts/package-release.sh reads this very line and stops when the three differ.
const programVersion = "0.2.0"

// The types of resources.
const (
	typeIcon      = 3
	typeGroupIcon = 14
	typeVersion   = 16
)

type resource struct {
	id   uint32
	data []byte
}

// kind is the resources of one type, in the order of their numbers.
type kind struct {
	id        uint32
	resources []resource
}

// Build returns the object for windows/amd64 with the images of an .ico file as the icon of the program, its name and
// its version. The same file gives the same bytes: there is no date in it.
func Build(ico []byte) []byte {
	images, group := split(ico)
	section, addresses := tree([]kind{
		{typeIcon, images},
		{typeGroupIcon, []resource{{iconGroup, group}}},
		{typeVersion, []resource{{1, version()}}},
	})
	return object(section, addresses)
}

// split turns an .ico file into the resources of Windows: each image alone, numbered from 1, and the group, which
// repeats the directory of the file with the number of each image in place of where it is.
func split(ico []byte) (images []resource, group []byte) {
	group = append(group, ico[:6]...)
	for i := range int(le.Uint16(ico[4:])) {
		entry := ico[6+16*i:]
		size, at := le.Uint32(entry[8:]), le.Uint32(entry[12:])
		images = append(images, resource{uint32(i + 1), ico[at : at+size]})
		group = le.AppendUint16(append(group, entry[:12]...), uint16(i+1))
	}
	return images, group
}

// tree returns the resource section: the table of the types, a table of numbers for each type, a table of languages
// for each resource, the entry of each resource and the data. It also returns where the entries hold an address in the
// section, which the linker turns into an address in the executable.
func tree(kinds []kind) (section []byte, addresses []uint32) {
	const (
		tableSize, lineSize, entrySize = 16, 8, 16
		// subtable marks a line that leads to another table instead of an entry.
		subtable = 1 << 31
		neutral  = 0 // the language of every resource
	)
	count := 0
	for _, k := range kinds {
		count += len(k.resources)
	}
	types := tableSize + lineSize*len(kinds)
	languages := types + tableSize*len(kinds) + lineSize*count
	entries := languages + (tableSize+lineSize)*count
	data := entries + entrySize*count

	table := func(lines int) {
		// No date, version or line with a name instead of a number: only the count of the numbered lines.
		section = le.AppendUint16(append(section, make([]byte, 14)...), uint16(lines))
	}
	line := func(id uint32, target int) {
		section = le.AppendUint32(le.AppendUint32(section, id), uint32(target))
	}

	table(len(kinds))
	at := types
	for _, k := range kinds {
		line(k.id, subtable|at)
		at += tableSize + lineSize*len(k.resources)
	}
	at = languages
	for _, k := range kinds {
		table(len(k.resources))
		for _, r := range k.resources {
			line(r.id, subtable|at)
			at += tableSize + lineSize
		}
	}
	for i := range count {
		table(1)
		line(neutral, entries+entrySize*i)
	}

	var contents []byte
	for _, k := range kinds {
		for _, r := range k.resources {
			addresses = append(addresses, uint32(len(section)))
			section = le.AppendUint32(section, uint32(data+len(contents)))
			section = le.AppendUint32(section, uint32(len(r.data)))
			section = le.AppendUint64(section, 0) // code page and reserved
			contents = pad(append(contents, r.data...), 8)
		}
	}
	return append(section, contents...), addresses
}

// object wraps the section in a COFF object for amd64, with one relocation for each address and the symbol of the
// section, which the addresses are relative to.
func object(section []byte, addresses []uint32) []byte {
	const (
		amd64        = 0x8664
		headersSize  = 20 + 40 // the file and the only section
		readOnlyData = 0x40000040
		addr32NB     = 3 // the relocation of an address relative to the start of the executable
		static       = 3
		sectionName  = ".rsrc\x00\x00\x00"
	)
	relocations := headersSize + len(section)
	symbols := relocations + 10*len(addresses)

	file := le.AppendUint16(nil, amd64)
	file = le.AppendUint16(file, 1) // sections
	file = le.AppendUint32(file, 0) // date
	file = le.AppendUint32(file, uint32(symbols))
	file = le.AppendUint32(file, 1) // symbols
	file = le.AppendUint32(file, 0) // no optional header and no flags

	file = append(file, sectionName...)
	file = le.AppendUint64(file, 0) // size and address in memory, which only an executable has
	file = le.AppendUint32(file, uint32(len(section)))
	file = le.AppendUint32(file, headersSize)
	file = le.AppendUint32(file, uint32(relocations))
	file = le.AppendUint32(file, 0) // line numbers
	file = le.AppendUint16(file, uint16(len(addresses)))
	file = le.AppendUint16(file, 0) // line numbers
	file = le.AppendUint32(file, readOnlyData)

	file = append(file, section...)
	for _, at := range addresses {
		file = le.AppendUint32(file, at)
		file = le.AppendUint32(file, 0) // the symbol of the section
		file = le.AppendUint16(file, addr32NB)
	}

	file = append(file, sectionName...)
	file = le.AppendUint32(file, 0) // value
	file = le.AppendUint16(file, 1) // section
	file = le.AppendUint16(file, 0) // type
	file = append(file, static, 0)
	return le.AppendUint32(file, 4) // an empty table of long names: only its own size
}

// fixedVersion returns the version x.y.z as the two numbers that VS_FIXEDFILEINFO holds it in: x and y, then z and
// zero, the first of each pair in the high word. It panics on a text of another shape: the program only gives it
// programVersion, a constant that the tests build with.
func fixedVersion(text string) (high, low uint32) {
	parts := strings.Split(text, ".")
	if len(parts) != 3 {
		panic(fmt.Sprintf("syso: version %q is not x.y.z", text))
	}
	var numbers [3]uint32
	for i, part := range parts {
		number, err := strconv.ParseUint(part, 10, 16)
		if err != nil {
			panic(fmt.Sprintf("syso: version %q: %v", text, err))
		}
		numbers[i] = uint32(number)
	}
	return numbers[0]<<16 | numbers[1], numbers[2] << 16
}

// version returns the VS_VERSIONINFO resource with the name and the version of the program.
func version() []byte {
	// The product has the version of the file: the program is the whole product on Windows.
	high, low := fixedVersion(programVersion)
	fixed := make([]byte, 52)
	le.PutUint32(fixed, 0xFEEF04BD)     // signature
	le.PutUint32(fixed[4:], 0x00010000) // version of the structure
	le.PutUint32(fixed[8:], high)       // of the file
	le.PutUint32(fixed[12:], low)
	le.PutUint32(fixed[16:], high) // of the product
	le.PutUint32(fixed[20:], low)
	le.PutUint32(fixed[24:], 0x3F)       // which flags are valid; none is set
	le.PutUint32(fixed[32:], 0x00040004) // for Windows NT
	le.PutUint32(fixed[36:], 1)          // an application

	// Brazilian Portuguese (0x0416) in Unicode (0x04B0).
	const language = "041604B0"
	translation := le.AppendUint32(nil, 0x04B00416)
	text := func(key, value string) []byte {
		units := utf16z(value)
		return block(key, true, len(units)/2, units)
	}
	return block("VS_VERSION_INFO", false, len(fixed), fixed,
		block("StringFileInfo", true, 0, nil,
			block(language, true, 0, nil,
				text("FileDescription", name),
				// Without this one, the reader of .NET, which PowerShell uses, shows none of the others.
				text("FileVersion", programVersion),
				text("ProductName", name),
				text("ProductVersion", programVersion))),
		block("VarFileInfo", true, 0, nil,
			block("Translation", false, len(translation), translation)))
}

// block returns one of the nested blocks of the version resource: its length, that of its value (in characters when it
// is text), whether it is text, its key, the value and the blocks inside, each of these at a multiple of 4 bytes.
func block(key string, text bool, valueLength int, value []byte, inside ...[]byte) []byte {
	b := append(make([]byte, 6), utf16z(key)...)
	b = append(pad(b, 4), value...)
	for _, child := range inside {
		b = append(pad(b, 4), child...)
	}
	le.PutUint16(b, uint16(len(b)))
	le.PutUint16(b[2:], uint16(valueLength))
	if text {
		le.PutUint16(b[4:], 1)
	}
	return b
}

// utf16z returns the text in UTF-16, with its final zero.
func utf16z(text string) []byte {
	var b []byte
	for _, unit := range utf16.Encode([]rune(text)) {
		b = le.AppendUint16(b, unit)
	}
	return le.AppendUint16(b, 0)
}

// pad adds zeros up to a multiple of n bytes.
func pad(b []byte, n int) []byte {
	for len(b)%n != 0 {
		b = append(b, 0)
	}
	return b
}
