package icon

import (
	"encoding/binary"
	"image"
)

// sizes are those of the .ico file: the ones that Windows picks at the usual scales of the screen, and 256 for the
// large views of the Explorer.
var sizes = []int{16, 20, 24, 32, 40, 48, 64, 256}

// ICO returns the icon of the program, without the dot, as an .ico file. The image of 256 px is a PNG and the others
// are bitmaps with transparency, which every part of Windows 10 reads.
func ICO() []byte {
	images := make([][]byte, len(sizes))
	for i, size := range sizes {
		if size == 256 {
			images[i] = PNG(size, false)
		} else {
			images[i] = bitmap(Draw(size, false))
		}
	}

	// The header (ICONDIR), one entry (ICONDIRENTRY) for each image, and the images.
	le := binary.LittleEndian
	file := le.AppendUint16(nil, 0)
	file = le.AppendUint16(file, 1) // an icon, not a cursor
	file = le.AppendUint16(file, uint16(len(sizes)))
	offset := len(file) + 16*len(sizes)
	for i, size := range sizes {
		file = append(file, byte(size), byte(size), 0, 0) // width and height, where 256 is written as 0; no palette
		file = le.AppendUint16(file, 1)                   // planes
		file = le.AppendUint16(file, 32)                  // bits per pixel
		file = le.AppendUint32(file, uint32(len(images[i])))
		file = le.AppendUint32(file, uint32(offset))
		offset += len(images[i])
	}
	for _, data := range images {
		file = append(file, data...)
	}
	return file
}

// bitmap returns the image as an .ico file holds a bitmap: a BITMAPINFOHEADER, the pixels of 32 bits and a mask of 1
// bit, both from the bottom line to the top one.
func bitmap(img *image.NRGBA) []byte {
	size := img.Rect.Dx()
	le := binary.LittleEndian
	data := le.AppendUint32(nil, 40) // the size of the header
	data = le.AppendUint32(data, uint32(size))
	data = le.AppendUint32(data, uint32(2*size)) // the height counts the pixels and the mask
	data = le.AppendUint16(data, 1)              // planes
	data = le.AppendUint16(data, 32)             // bits per pixel
	data = append(data, make([]byte, 24)...)     // no compression and nothing else to tell

	for y := size - 1; y >= 0; y-- {
		for x := range size {
			c := img.NRGBAAt(x, y)
			data = append(data, c.B, c.G, c.R, c.A)
		}
	}

	// The mask marks the pixels where nothing shows, for what ignores the transparency of the pixels. Each of its lines
	// takes a multiple of 4 bytes.
	line := make([]byte, (size+31)/32*4)
	for y := size - 1; y >= 0; y-- {
		clear(line)
		for x := range size {
			if img.NRGBAAt(x, y).A == 0 {
				line[x/8] |= 0x80 >> (x % 8)
			}
		}
		data = append(data, line...)
	}
	return data
}
