//go:build windows && manual

// Command bench-dxgi measures the real cost of DXGI Desktop Duplication on one
// output, without CGO, for RES-002: time per AcquireNextFrame, dirty-rect area and
// the behaviour on duplication loss. It is a manual tool: verify.sh never builds or
// runs it, it is not a test (RULE-002), and it never saves captured pixels.
//
// Run from host-windows:
//
//	go run -tags manual ./cmd/bench-dxgi -seconds 10 -timeout 16
package main

import (
	"flag"
	"fmt"
	"os"
	"sort"
	"time"

	"lazy-remote/host-windows/internal/adapters/dxgi"
)

func main() {
	seconds := flag.Int("seconds", 10, "measured duration")
	timeout := flag.Int("timeout", 16, "AcquireNextFrame timeout in ms (0 = measure the pure cost)")
	read := flag.Bool("read", false, "also copy the desktop image to CPU memory (MapDesktopSurface)")
	flag.Parse()

	result, err := dxgi.Probe(time.Duration(*seconds)*time.Second, uintptr(*timeout), *read)
	if err != nil {
		fmt.Fprintf(os.Stderr, "bench-dxgi: %v\n", err)
		os.Exit(1)
	}
	if result.Delivered == 0 {
		fmt.Printf("no frame delivered in %d s (timeouts %d, access lost %d)\n",
			*seconds, result.Timeouts, result.Lost)
		return
	}

	acquires := append([]time.Duration(nil), result.Acquires...)
	sort.Slice(acquires, func(i, j int) bool { return acquires[i] < acquires[j] })
	fmt.Printf("frames delivered %d, timeouts %d, access lost %d (recaptured in %s)\n",
		result.Delivered, result.Timeouts, result.Lost, result.Recapture.Round(time.Millisecond))
	fmt.Printf("acquire median %6d us  p95 %6d us\n",
		percentile(acquires, 0.5).Microseconds(), percentile(acquires, 0.95).Microseconds())
	fmt.Printf("dirty rects per frame %.1f, dirty area per frame %.0f px\n",
		float64(result.DirtyRects)/float64(result.Delivered),
		float64(result.DirtyArea)/float64(result.Delivered))
	fmt.Printf("effective %.1f fps over %d s\n",
		float64(result.Delivered)/float64(*seconds), *seconds)
	if *read {
		if len(result.Read) == 0 {
			fmt.Printf("pixel read failed (%d frames) %s\n", result.MapUnsupported, result.ReadErr)
			return
		}
		reads := append([]time.Duration(nil), result.Read...)
		sort.Slice(reads, func(i, j int) bool { return reads[i] < reads[j] })
		fmt.Printf("cpu read median %6d us  p95 %6d us (staging texture, %d frames, %d failed)\n",
			percentile(reads, 0.5).Microseconds(), percentile(reads, 0.95).Microseconds(),
			len(reads), result.MapUnsupported)
	}
}

// percentile uses the nearest-rank convention: the value at index ceil(n*p)-1.
func percentile(sorted []time.Duration, p float64) time.Duration {
	idx := int(float64(len(sorted))*p) - 1
	if idx < 0 {
		idx = 0
	}
	if idx >= len(sorted) {
		idx = len(sorted) - 1
	}
	return sorted[idx]
}
