//go:build windows && manual

// Command bench-capture measures the real cost of the host video path: GDI capture,
// scale to the transmitted frame size and JPEG encode (RES-001). It is a manual tool:
// verify.sh never builds or runs it, it is not a test (RULE-002), and it never saves
// captured pixels: only timings and encoded sizes go to the CSV.
//
// Run from host-windows:
//
//	go run -tags manual ./cmd/bench-capture -runs 5 -seconds 60
package main

import (
	"encoding/csv"
	"flag"
	"fmt"
	"math"
	"os"
	"path/filepath"
	"sort"
	"strconv"
	"syscall"
	"time"

	"lazy-remote/host-windows/internal/adapters/gdi"
	"lazy-remote/host-windows/internal/video"
)

var (
	user32              = syscall.NewLazyDLL("user32.dll")
	procGetSystemMetric = user32.NewProc("GetSystemMetrics")
)

const (
	smCXScreen        = 0
	smCYScreen        = 1
	smXVirtualScreen  = 76
	smYVirtualScreen  = 77
	smCXVirtualScreen = 78
	smCYVirtualScreen = 79
)

type sample struct {
	capture, scale, encode time.Duration
	jpegBytes              int
}

type condition struct {
	name    string
	region  video.Rect
	frameW  int
	frameH  int
	samples []sample
}

func main() {
	runs := flag.Int("runs", 5, "runs per condition")
	seconds := flag.Int("seconds", 60, "measured duration per run")
	warmup := flag.Int("warmup", 5, "discarded warm-up seconds per run")
	frameSize := flag.String("frame", "", "force the transmitted frame size, e.g. 1280x720 (default: the product rule)")
	out := flag.String("out", "", "CSV output path (default: a file in the temp directory)")
	flag.Parse()

	forceW, forceH := 0, 0
	if *frameSize != "" {
		if n, err := fmt.Sscanf(*frameSize, "%dx%d", &forceW, &forceH); n != 2 || err != nil || forceW <= 0 || forceH <= 0 {
			fmt.Fprintln(os.Stderr, "bench-capture: -frame must be WxH, e.g. 1280x720")
			os.Exit(1)
		}
	}

	virtual := video.Rect{
		X: metric(smXVirtualScreen), Y: metric(smYVirtualScreen),
		W: metric(smCXVirtualScreen), H: metric(smCYVirtualScreen),
	}
	primary := video.Rect{X: 0, Y: 0, W: metric(smCXScreen), H: metric(smCYScreen)}
	if virtual.Empty() || primary.Empty() {
		fmt.Fprintln(os.Stderr, "bench-capture: could not read the screen geometry")
		os.Exit(1)
	}

	conds := []*condition{
		{name: "individual", region: primary},
		{name: "composite", region: virtual},
	}
	for _, c := range conds {
		w, h, err := video.ComputeFrameSize(c.region.W, c.region.H)
		if err != nil {
			fmt.Fprintf(os.Stderr, "bench-capture: %v\n", err)
			os.Exit(1)
		}
		if forceW > 0 {
			w, h = forceW, forceH
		}
		c.frameW, c.frameH = w, h
	}

	outPath := *out
	if outPath == "" {
		outPath = filepath.Join(os.TempDir(), fmt.Sprintf("res001-%s.csv", time.Now().Format("20060102-150405")))
	}
	f, err := os.Create(outPath)
	if err != nil {
		fmt.Fprintf(os.Stderr, "bench-capture: %v\n", err)
		os.Exit(1)
	}
	defer f.Close()
	w := csv.NewWriter(f)
	defer w.Flush()
	_ = w.Write([]string{"run", "condition", "region_w", "region_h", "frame_w", "frame_h",
		"capture_us", "scale_us", "encode_us", "jpeg_bytes"})

	capturer := gdi.New()
	defer capturer.Close()
	encoder := video.NewJPEGEncoder()
	defer encoder.Close()

	for run := 1; run <= *runs; run++ {
		for _, c := range conds {
			deadline := time.Duration(*seconds+*warmup) * time.Second
			start := time.Now()
			elapsed := time.Duration(0)
			for elapsed < deadline {
				t0 := time.Now()
				frame, err := capturer.Capture(c.region)
				t1 := time.Now()
				if err != nil {
					fmt.Fprintf(os.Stderr, "bench-capture: %v\n", err)
					os.Exit(1)
				}
				elapsed = t1.Sub(start)
				if elapsed < time.Duration(*warmup)*time.Second {
					continue // warm-up: discard
				}
				scaled, err := video.Scale(frame, c.frameW, c.frameH)
				t2 := time.Now()
				if err != nil {
					fmt.Fprintf(os.Stderr, "bench-capture: %v\n", err)
					os.Exit(1)
				}
				data, _, err := encoder.Encode(scaled, true)
				t3 := time.Now()
				if err != nil {
					fmt.Fprintf(os.Stderr, "bench-capture: %v\n", err)
					os.Exit(1)
				}
				s := sample{capture: t1.Sub(t0), scale: t2.Sub(t1), encode: t3.Sub(t2), jpegBytes: len(data)}
				c.samples = append(c.samples, s)
				_ = w.Write([]string{
					strconv.Itoa(run), c.name,
					strconv.Itoa(c.region.W), strconv.Itoa(c.region.H),
					strconv.Itoa(c.frameW), strconv.Itoa(c.frameH),
					strconv.FormatInt(s.capture.Microseconds(), 10),
					strconv.FormatInt(s.scale.Microseconds(), 10),
					strconv.FormatInt(s.encode.Microseconds(), 10),
					strconv.Itoa(s.jpegBytes),
				})
			}
		}
		w.Flush()
	}

	for _, c := range conds {
		summarize(c)
	}
	fmt.Printf("csv: %s\n", outPath)
}

func metric(index uintptr) int {
	v, _, _ := procGetSystemMetric.Call(index)
	return int(int32(v))
}

func summarize(c *condition) {
	if len(c.samples) == 0 {
		return
	}
	captures := make([]time.Duration, len(c.samples))
	scales := make([]time.Duration, len(c.samples))
	encodes := make([]time.Duration, len(c.samples))
	totals := make([]time.Duration, len(c.samples))
	sizes := make([]int, len(c.samples))
	for i, s := range c.samples {
		captures[i], scales[i], encodes[i] = s.capture, s.scale, s.encode
		totals[i] = s.capture + s.scale + s.encode
		sizes[i] = s.jpegBytes
	}
	totalMedian := percentile(totals, 0.5)
	totalP95 := percentile(totals, 0.95)
	fmt.Printf("%s: region %dx%d -> frame %dx%d, %d frames\n",
		c.name, c.region.W, c.region.H, c.frameW, c.frameH, len(c.samples))
	fmt.Printf("  capture  median %6.1f ms  p95 %6.1f ms\n", ms(percentile(captures, 0.5)), ms(percentile(captures, 0.95)))
	fmt.Printf("  scale    median %6.1f ms  p95 %6.1f ms\n", ms(percentile(scales, 0.5)), ms(percentile(scales, 0.95)))
	fmt.Printf("  encode   median %6.1f ms  p95 %6.1f ms\n", ms(percentile(encodes, 0.5)), ms(percentile(encodes, 0.95)))
	fmt.Printf("  total    median %6.1f ms  p95 %6.1f ms -> max %.1f fps (median) / %.1f fps (p95)\n",
		ms(totalMedian), ms(totalP95),
		1000.0/ms(totalMedian), 1000.0/ms(totalP95))
	fmt.Printf("  jpeg     median %6.1f KiB\n", float64(percentileInt(sizes, 0.5))/1024)
}

func percentile(d []time.Duration, p float64) time.Duration {
	sorted := append([]time.Duration(nil), d...)
	sort.Slice(sorted, func(i, j int) bool { return sorted[i] < sorted[j] })
	idx := int(math.Ceil(p*float64(len(sorted)))) - 1
	return sorted[max(idx, 0)]
}

func percentileInt(d []int, p float64) int {
	sorted := append([]int(nil), d...)
	sort.Ints(sorted)
	idx := int(math.Ceil(p*float64(len(sorted)))) - 1
	return sorted[max(idx, 0)]
}

func ms(d time.Duration) float64 { return float64(d.Microseconds()) / 1000 }
