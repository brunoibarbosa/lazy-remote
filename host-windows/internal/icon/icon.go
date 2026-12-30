// Package icon draws the icon of the program: the pointer resting in the armchair of the app for Android
// (docs/specs/SPEC-013-app-icon.md), in a square with round corners, with a red dot while there is a session
// (docs/specs/SPEC-014-windows-window.md, "Ícone do programa" and "Ícone ao lado do relógio").
package icon

import (
	"bytes"
	"fmt"
	"image"
	"image/color"
	"image/png"
	"math"
)

var (
	tileColor    = color.NRGBA{R: 0x24, G: 0x2A, B: 0x2E, A: 0xFF}
	chairColor   = color.NRGBA{R: 0x5F, G: 0xD3, B: 0xB2, A: 0xFF}
	pointerColor = color.NRGBA{R: 0xE9, G: 0xED, B: 0xEF, A: 0xFF}
	dotColor     = color.NRGBA{R: 0xE5, G: 0x48, B: 0x4D, A: 0xFF}
)

const (
	// smallSize is the largest icon without the feet of the armchair, which would not be legible (SPEC-014).
	smallSize = 24
	// cornerRadius is that of the square, as a share of its side.
	cornerRadius = 0.22
	// samples is how many samples each pixel takes along each axis, for smooth edges.
	samples = 8
)

// The approved paths, in the viewport of 108 units of the icon of Android. Those with the feet are the ones of the app.
const (
	chairWithFeet = "M29.22 37.97A5.88 5.88 0 0 1 32.4 30.28L32.42 30.27A5.88 5.88 0 0 1 40.11 33.46L49.18 55.35" +
		"A5.67 5.67 0 0 0 54.41 58.85L73.75 58.85A5.88 5.88 0 0 1 79.63 64.73L79.63 64.75" +
		"A5.88 5.88 0 0 1 73.75 70.63L54.41 70.63A17.45 17.45 0 0 1 38.29 59.86Z" +
		"M49.84 66.52L47.64 76.02A2.3 2.3 0 0 1 43.16 74.98L45.36 65.48Z" +
		"M73.24 65.48L75.44 74.98A2.3 2.3 0 0 1 70.96 76.02L68.76 66.52Z"
	pointerWithFeet = "M42.95 30.31A1.06 1.06 0 0 1 44.33 28.93L65.76 37.81A1.68 1.68 0 0 1 65.69 40.95L63.14 41.87" +
		"A1.06 1.06 0 0 0 62.74 43.61L68.59 49.46A2.71 2.71 0 0 1 68.59 53.29L67.32 54.57" +
		"A2.71 2.71 0 0 1 63.49 54.57L57.63 48.72A1.06 1.06 0 0 0 55.89 49.11L54.98 51.66" +
		"A1.68 1.68 0 0 1 51.84 51.74Z"
	chairWithoutFeet = "M27.19 40.95A6.29 6.29 0 0 1 30.59 32.72L30.61 32.71A6.29 6.29 0 0 1 38.84 36.12L48.54 59.54" +
		"A6.07 6.07 0 0 0 54.14 63.29L74.83 63.29A6.29 6.29 0 0 1 81.12 69.58L81.12 69.6" +
		"A6.29 6.29 0 0 1 74.83 75.89L54.14 75.89A18.67 18.67 0 0 1 36.89 64.37Z"
	pointerWithoutFeet = "M41.88 32.75A1.13 1.13 0 0 1 43.35 31.28L66.28 40.78A1.8 1.8 0 0 1 66.21 44.14L63.48 45.12" +
		"A1.13 1.13 0 0 0 63.05 46.98L69.31 53.24A2.9 2.9 0 0 1 69.31 57.34L67.95 58.71" +
		"A2.9 2.9 0 0 1 63.85 58.71L57.58 52.45A1.13 1.13 0 0 0 55.72 52.87L54.75 55.6" +
		"A1.8 1.8 0 0 1 51.39 55.68Z"
)

// artwork is the armchair with the pointer, and the square of the viewport that the icon shows.
type artwork struct {
	left, top, side float64
	chair, pointer  outline
}

var (
	withFeet = artwork{
		left: 22.17, top: 20.3, side: 64,
		chair: parse(chairWithFeet), pointer: parse(pointerWithFeet),
	}
	// withoutFeet also has a thicker armchair, for the small sizes.
	withoutFeet = artwork{
		left: 19.9, top: 20.64, side: 68,
		chair: parse(chairWithoutFeet), pointer: parse(pointerWithoutFeet),
	}
)

// Draw returns the icon in a square of size pixels, from 16 to 256, transparent outside its round corners. With dot it
// has the red dot of a session at the bottom right.
func Draw(size int, dot bool) *image.NRGBA {
	// gap is the transparent ring that separates the dot from the drawing: 1 px in the small icons, and in proportion
	// to the icon above them.
	art, gap := &withFeet, float64(size)/20
	if size <= smallSize {
		art, gap = &withoutFeet, 1
	}
	side := float64(size)
	chair := art.chair.scaled(art.left, art.top, side/art.side)
	pointer := art.pointer.scaled(art.left, art.top, side/art.side)
	radius := dotDiameter(size) / 2
	center := side - radius

	img := image.NewNRGBA(image.Rect(0, 0, size, size))
	line := make([]color.NRGBA, size*samples) // one line of samples
	pixels := make([]mix, size)
	for row := range size {
		clear(pixels)
		for sample := range samples {
			y := float64(row) + (float64(sample)+0.5)/samples
			clear(line)
			paint(line, tileColor, square(y, side, cornerRadius*side))
			paint(line, chairColor, chair.spans(y)...)
			paint(line, pointerColor, pointer.spans(y)...)
			if dot {
				// The ring cuts through the square too, so that the dot stands apart on any background.
				paint(line, color.NRGBA{}, disc(y, center, center, radius+gap))
				paint(line, dotColor, disc(y, center, center, radius))
			}
			for i, c := range line {
				pixels[i/samples].add(c)
			}
		}
		for x, p := range pixels {
			img.SetNRGBA(x, row, p.color())
		}
	}
	return img
}

// dotDiameter is the size of the session dot, in pixels, as approved for each size.
func dotDiameter(size int) float64 {
	switch size {
	case 16:
		return 7
	case 20:
		return 8
	case 24:
		return 10
	}
	return math.Round(float64(size) * 0.42)
}

// PNG returns Draw as a PNG file.
func PNG(size int, dot bool) []byte {
	var file bytes.Buffer
	if err := png.Encode(&file, Draw(size, dot)); err != nil {
		// Writing to memory only fails for a size that no PNG holds, which is a mistake in the program.
		panic(fmt.Sprintf("icon: PNG of %d px: %v", size, err))
	}
	return file.Bytes()
}

// mix adds up the samples of one pixel, each of them opaque or transparent.
type mix struct{ r, g, b, opaque int }

func (m *mix) add(c color.NRGBA) {
	if c.A != 0 {
		m.r, m.g, m.b, m.opaque = m.r+int(c.R), m.g+int(c.G), m.b+int(c.B), m.opaque+1
	}
}

// color is the average color of what covers the pixel, as opaque as the part of the pixel that it covers.
func (m mix) color() color.NRGBA {
	if m.opaque == 0 {
		return color.NRGBA{}
	}
	const all = samples * samples
	half := m.opaque / 2
	return color.NRGBA{
		R: uint8((m.r + half) / m.opaque),
		G: uint8((m.g + half) / m.opaque),
		B: uint8((m.b + half) / m.opaque),
		A: uint8((m.opaque*255 + all/2) / all),
	}
}
