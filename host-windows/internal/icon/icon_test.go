package icon

import (
	"bytes"
	"encoding/binary"
	"image"
	"image/color"
	"image/png"
	"os"
	"regexp"
	"slices"
	"testing"
)

// The colors of SPEC-013 and that of the session dot of SPEC-014.
var (
	clearPixel = color.NRGBA{}
	tile       = color.NRGBA{R: 0x24, G: 0x2A, B: 0x2E, A: 0xFF}
	armchair   = color.NRGBA{R: 0x5F, G: 0xD3, B: 0xB2, A: 0xFF}
	pointer    = color.NRGBA{R: 0xE9, G: 0xED, B: 0xEF, A: 0xFF}
	red        = color.NRGBA{R: 0xE5, G: 0x48, B: 0x4D, A: 0xFF}
)

var iconSizes = []int{16, 20, 24, 32, 40, 48, 64, 256}

// SPEC-014 AC-23: the colors, the corners rounded by 22% of the side and the transparency around them.
func TestColorsAtKnownPoints(t *testing.T) {
	cases := []struct {
		name       string
		size, x, y int
		want       color.NRGBA
	}{
		{"outside the corner", 256, 15, 15, clearPixel},
		{"inside the corner", 256, 18, 18, tile},
		{"above the drawing", 256, 128, 8, tile},
		{"round end of the back", 256, 43, 44, armchair},
		{"hollow of the back and the seat", 256, 119, 146, tile},
		{"seat", 256, 167, 177, armchair},
		{"right foot", 256, 199, 210, armchair},
		{"between the feet", 256, 151, 210, tile},
		{"pointer", 256, 111, 66, pointer},
		{"outside the corner, small", 16, 0, 0, clearPixel},
		{"above the drawing, small", 16, 8, 0, tile},
		{"seat, small", 16, 10, 11, armchair},
		{"pointer, small", 16, 7, 4, pointer},
	}
	for _, c := range cases {
		if got := Draw(c.size, false).NRGBAAt(c.x, c.y); got != c.want {
			t.Errorf("%s: %d px at (%d,%d) = %v, want %v", c.name, c.size, c.x, c.y, got, c.want)
		}
	}
}

// SPEC-014 AC-23: at every size the corners are transparent and the square reaches the middle of each side.
func TestSquareWithRoundCornersFillsTheImage(t *testing.T) {
	for _, size := range iconSizes {
		img := Draw(size, false)
		if img.Bounds() != image.Rect(0, 0, size, size) {
			t.Fatalf("%d px: bounds = %v", size, img.Bounds())
		}
		last, middle := size-1, size/2
		for _, corner := range [][2]int{{0, 0}, {last, 0}, {0, last}, {last, last}} {
			if a := img.NRGBAAt(corner[0], corner[1]).A; a != 0 {
				t.Errorf("%d px: corner %v has alpha %d", size, corner, a)
			}
		}
		for _, side := range [][2]int{{middle, 0}, {middle, last}, {0, middle}, {last, middle}} {
			if got := img.NRGBAAt(side[0], side[1]); got != tile {
				t.Errorf("%d px: side %v = %v, want the background", size, side, got)
			}
		}
	}
}

// armchairPieces counts the separate stretches of mostly armchair color in one line of the image.
func armchairPieces(img *image.NRGBA, y int) (pieces int) {
	inside := false
	for x := range img.Bounds().Dx() {
		c := img.NRGBAAt(x, y)
		is := c.A == 0xFF && int(c.G)-int(c.R) > 50
		if is && !inside {
			pieces++
		}
		inside = is
	}
	return pieces
}

// SPEC-014 AC-23: the armchair has its feet only above 24 px. With them, some lines below the seat cross two separate
// pieces of it; without them, every line crosses at most one.
func TestFeetOnlyAbove24Pixels(t *testing.T) {
	for _, size := range []int{16, 20, 24, 25, 32, 40, 48, 64, 256} {
		want := 2
		if size <= 24 {
			want = 1
		}
		img, most := Draw(size, false), 0
		for y := range size {
			most = max(most, armchairPieces(img, y))
		}
		if most != want {
			t.Errorf("%d px: a line crosses %d pieces of the armchair, want %d", size, most, want)
		}
	}
}

// SPEC-014 AC-23: the red dot sits at the bottom right, apart from the drawing by a transparent ring.
func TestSessionDot(t *testing.T) {
	// The approved diameter at each size.
	for size, d := range map[int]float64{16: 7, 20: 8, 24: 10, 32: 13, 40: 17, 48: 20, 64: 27, 256: 108} {
		plain, dotted := Draw(size, false), Draw(size, true)
		center := float64(size) - d/2
		line := int(center)
		if got := dotted.NRGBAAt(line, line); got != red {
			t.Errorf("%d px: the middle of the dot = %v, want %v", size, got, red)
		}
		ring := int(center - d/2 - 1) // the pixel just left of the dot
		if a := dotted.NRGBAAt(ring, line).A; a > 16 {
			t.Errorf("%d px: the ring at (%d,%d) has alpha %d, want none", size, ring, line, a)
		}
		if a := plain.NRGBAAt(ring, line).A; a != 0xFF {
			t.Errorf("%d px: without the dot, (%d,%d) has alpha %d, want the icon", size, ring, line, a)
		}
		// Past the ring the icon is as without the dot: 1 px of it up to 24 px, and in proportion above.
		beyond := ring - 1
		if size > 24 {
			beyond = ring - size/20 - 1
		}
		if got, want := dotted.NRGBAAt(beyond, line), plain.NRGBAAt(beyond, line); got != want {
			t.Errorf("%d px: past the ring, (%d,%d) = %v, want %v", size, beyond, line, got, want)
		}
	}
}

// SPEC-014 AC-23: above 24 px the drawing is that of the app for Android, path by path.
func TestDrawingIsThatOfTheAndroidIcon(t *testing.T) {
	const drawable = "../../../android-app/app/src/main/res/drawable/ic_launcher_foreground.xml"
	data, err := os.ReadFile(drawable)
	if err != nil {
		t.Fatal(err)
	}
	var paths []string
	for _, match := range regexp.MustCompile(`android:pathData="([^"]*)"`).FindAllStringSubmatch(string(data), -1) {
		paths = append(paths, match[1])
	}
	if !slices.Equal(paths, []string{chairWithFeet, pointerWithFeet}) {
		t.Fatalf("the paths of %s are not those of the program:\n%q", drawable, paths)
	}
}

// decode reads a PNG file that keeps the transparency apart from the colors, as the icon does.
func decode(t *testing.T, data []byte) *image.NRGBA {
	t.Helper()
	img, err := png.Decode(bytes.NewReader(data))
	if err != nil {
		t.Fatal(err)
	}
	nrgba, ok := img.(*image.NRGBA)
	if !ok {
		t.Fatalf("the PNG is a %T, want *image.NRGBA", img)
	}
	return nrgba
}

// SPEC-014 AC-23: the PNG has the pixels of the drawing, also those of the dot and of the ring around it.
func TestPNG(t *testing.T) {
	for _, dot := range []bool{false, true} {
		got := decode(t, PNG(32, dot))
		if want := Draw(32, dot); got.Rect != want.Rect || !bytes.Equal(got.Pix, want.Pix) {
			t.Errorf("dot %v: the PNG is not the drawing", dot)
		}
	}
}

// SPEC-014 AC-23: the .ico file has the sizes that Windows asks for, the largest as PNG and the others as bitmaps of
// 32 bits, with the pixels of the drawing without the dot.
func TestICO(t *testing.T) {
	le := binary.LittleEndian
	ico := ICO()
	if le.Uint16(ico) != 0 || le.Uint16(ico[2:]) != 1 || int(le.Uint16(ico[4:])) != len(iconSizes) {
		t.Fatalf("header = % x", ico[:6])
	}
	end := 6 + 16*len(iconSizes) // where the next image begins
	for i, size := range iconSizes {
		entry := ico[6+16*i:]
		if entry[0] != byte(size) || entry[1] != byte(size) || le.Uint16(entry[6:]) != 32 {
			t.Fatalf("entry %d is not of %d px and 32 bits: % x", i, size, entry[:16])
		}
		length, offset := int(le.Uint32(entry[8:])), int(le.Uint32(entry[12:]))
		if offset != end || offset+length > len(ico) {
			t.Fatalf("%d px: at %d with %d bytes, want at %d", size, offset, length, end)
		}
		end += length
		data, want := ico[offset:offset+length], Draw(size, false)
		if size == 256 {
			if !bytes.Equal(decode(t, data).Pix, want.Pix) {
				t.Errorf("%d px: the PNG is not the drawing", size)
			}
			continue
		}
		checkBitmap(t, data, want)
	}
	if end != len(ico) {
		t.Errorf("the file has %d bytes past the last image", len(ico)-end)
	}
}

// checkBitmap reads a bitmap of an .ico file back: BGRA from the bottom line up, followed by the mask.
func checkBitmap(t *testing.T, data []byte, want *image.NRGBA) {
	t.Helper()
	le := binary.LittleEndian
	size := want.Rect.Dx()
	maskLine := (size + 31) / 32 * 4
	if len(data) != 40+4*size*size+maskLine*size || le.Uint32(data) != 40 || int(le.Uint32(data[4:])) != size ||
		int(le.Uint32(data[8:])) != 2*size || le.Uint16(data[14:]) != 32 || le.Uint32(data[16:]) != 0 {
		t.Fatalf("%d px: %d bytes with header % x", size, len(data), data[:40])
	}
	for y := range size {
		for x := range size {
			p := data[40+4*((size-1-y)*size+x):]
			got := color.NRGBA{R: p[2], G: p[1], B: p[0], A: p[3]}
			masked := data[40+4*size*size+(size-1-y)*maskLine+x/8]&(0x80>>(x%8)) != 0
			if w := want.NRGBAAt(x, y); got != w || masked != (w.A == 0) {
				t.Fatalf("%d px at (%d,%d) = %v, mask %v; want %v", size, x, y, got, masked, w)
			}
		}
	}
}
