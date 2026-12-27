package icon

import (
	"cmp"
	"image/color"
	"math"
	"slices"
	"strconv"
	"strings"
)

// The icon is filled one line of samples at a time: each shape tells which parts of the line are inside it, and the
// shapes are painted one over the other.

// arcStep is the largest turn of each straight segment that stands for an arc: even at 256 px the segments stray less
// than a tenth of a pixel from the circle.
const arcStep = math.Pi / 36

type point struct{ x, y float64 }

// outline is what a path of SVG draws: closed contours of straight segments.
type outline [][]point

// span is the part of a line from one abscissa to another.
type span struct{ from, to float64 }

var separateCommands = strings.NewReplacer("M", " M ", "L", " L ", "A", " A ", "Z", " Z ")

// parse reads the data of an SVG path. It knows only what the approved drawing uses: M, L and Z, and A for arcs of
// circles. The paths are constants of this package, so anything else is a mistake in it.
func parse(d string) outline {
	var o outline
	fields := strings.Fields(separateCommands.Replace(d))
	for i := 0; i < len(fields); {
		command := fields[i]
		var args []float64
		for i++; i < len(fields); i++ {
			value, err := strconv.ParseFloat(fields[i], 64)
			if err != nil {
				break // the next command
			}
			args = append(args, value)
		}
		switch {
		case command == "M" && len(args) == 2:
			o = append(o, []point{{args[0], args[1]}})
		case command == "L" && len(args) == 2:
			o[len(o)-1] = append(o[len(o)-1], point{args[0], args[1]})
		case command == "A" && len(args) == 7 && args[0] == args[1] && args[2] == 0:
			o[len(o)-1] = arc(o[len(o)-1], args[0], args[3] == 1, args[4] == 1, point{args[5], args[6]})
		case command == "Z" && len(args) == 0: // every contour is filled as closed
		default:
			panic("icon: unsupported path command " + command)
		}
	}
	return o
}

// arc adds to the contour the circular arc of radius r from its last point to end, as the command A of SVG draws it
// (SVG 1.1, F.6.5).
func arc(contour []point, r float64, large, sweep bool, end point) []point {
	start := contour[len(contour)-1]
	// The center is away from the middle of the chord, to the side that the two flags pick.
	hx, hy := (start.x-end.x)/2, (start.y-end.y)/2
	half := math.Hypot(hx, hy)
	r = max(r, half)
	away := math.Sqrt(r*r-half*half) / half
	if large == sweep {
		away = -away
	}
	cx, cy := (start.x+end.x)/2+away*hy, (start.y+end.y)/2-away*hx

	from := math.Atan2(start.y-cy, start.x-cx)
	turn := math.Atan2(end.y-cy, end.x-cx) - from
	if sweep && turn < 0 {
		turn += 2 * math.Pi
	} else if !sweep && turn > 0 {
		turn -= 2 * math.Pi
	}
	steps := int(math.Ceil(math.Abs(turn) / arcStep))
	for i := 1; i < steps; i++ {
		angle := from + turn*float64(i)/float64(steps)
		contour = append(contour, point{cx + r*math.Cos(angle), cy + r*math.Sin(angle)})
	}
	return append(contour, end)
}

// scaled moves the outline to the pixels of an icon whose corner is at (left, top), with scale pixels for each unit.
func (o outline) scaled(left, top, scale float64) outline {
	moved := make(outline, len(o))
	for i, contour := range o {
		for _, p := range contour {
			moved[i] = append(moved[i], point{(p.x - left) * scale, (p.y - top) * scale})
		}
	}
	return moved
}

// spans returns the parts of the line at height y that are inside the outline, by the non-zero rule of SVG.
func (o outline) spans(y float64) []span {
	type cut struct {
		x    float64
		turn int // whether the contour goes down or up there
	}
	var cuts []cut
	for _, contour := range o {
		for i, a := range contour {
			b := contour[(i+1)%len(contour)]
			if (a.y <= y) == (b.y <= y) {
				continue
			}
			turn := 1
			if b.y < a.y {
				turn = -1
			}
			cuts = append(cuts, cut{a.x + (y-a.y)*(b.x-a.x)/(b.y-a.y), turn})
		}
	}
	slices.SortFunc(cuts, func(a, b cut) int { return cmp.Compare(a.x, b.x) })

	var inside []span
	winding, from := 0, 0.0
	for _, c := range cuts {
		if winding == 0 {
			from = c.x
		}
		winding += c.turn
		if winding == 0 {
			inside = append(inside, span{from, c.x})
		}
	}
	return inside
}

// square returns the part of the line at height y inside the square of that side, from the origin, whose corners have
// that radius.
func square(y, side, radius float64) span {
	depth := max(radius-y, y-(side-radius), 0) // how far into the height of the corners
	inset := radius - math.Sqrt(radius*radius-depth*depth)
	return span{inset, side - inset}
}

// disc returns the part of the line at height y inside the circle, which is empty when the line misses it.
func disc(y, cx, cy, r float64) span {
	dy := y - cy
	if math.Abs(dy) >= r {
		return span{}
	}
	half := math.Sqrt(r*r - dy*dy)
	return span{cx - half, cx + half}
}

// paint gives the color to the samples of the line whose centers are inside the spans.
func paint(line []color.NRGBA, c color.NRGBA, spans ...span) {
	for _, s := range spans {
		from := max(int(math.Ceil(s.from*samples-0.5)), 0)
		to := min(int(math.Ceil(s.to*samples-0.5)), len(line))
		for i := from; i < to; i++ {
			line[i] = c
		}
	}
}
