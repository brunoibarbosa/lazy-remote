package lan

import (
	"context"
	"errors"
	"log"
	"net/netip"
	"slices"
	"strings"
	"sync"
	"testing"
	"time"

	"lazy-remote/host-windows/internal/fakes"
)

func ips(list ...string) []netip.Addr {
	addresses := make([]netip.Addr, len(list))
	for i, s := range list {
		addresses[i] = netip.MustParseAddr(s)
	}
	return addresses
}

// SPEC-002 AC-22: the networks with a default route come first, in the order Windows prefers them, which is by the metric
// of the route added to that of its interface. The others follow, in the order given, and none is left out.
func TestAddressesOfDefaultRoutesComeFirstByEffectiveMetric(t *testing.T) {
	up := func(metric uint32, routes []uint32, addresses ...string) Interface {
		return Interface{Up: true, Addresses: ips(addresses...), DefaultRoutes: routes, Metric: metric}
	}
	got := Addresses([]Interface{
		up(5000, nil, "172.20.0.1"),                  // a virtual switch, without a default route
		up(50, []uint32{0}, "192.168.0.10"),          // 50
		up(10, []uint32{30}, "10.0.0.5", "10.0.0.6"), // 40
		up(1, nil, "192.168.137.1"),                  // a hotspot: its small metric alone doesn't count
		up(5, []uint32{100}, "192.168.1.7"),          // 105
		up(25, []uint32{200, 10}, "172.16.0.2"),      // 35, by the best of its two routes
	})
	want := ips("172.16.0.2", "10.0.0.5", "10.0.0.6", "192.168.0.10", "192.168.1.7", "172.20.0.1", "192.168.137.1")
	if !slices.Equal(got, want) {
		t.Errorf("Addresses =\n%v, want\n%v", got, want)
	}
}

// SPEC-002, "Host: inicialização e exibição": only the private IPv4 addresses of the interfaces that are up.
func TestOnlyPrivateIPv4OfActiveInterfaces(t *testing.T) {
	got := Addresses([]Interface{
		{Up: true, Addresses: ips("fe80::1", "169.254.7.7", "8.8.8.8", "fd00::1", "192.168.0.10")},
		{Up: false, Addresses: ips("192.168.0.11"), DefaultRoutes: []uint32{0}},
		{Up: true, Loopback: true, Addresses: ips("127.0.0.1", "10.9.9.9")},
	})
	if want := ips("192.168.0.10"); !slices.Equal(got, want) {
		t.Errorf("Addresses = %v, want %v", got, want)
	}
	if got := Addresses(nil); len(got) != 0 {
		t.Errorf("Addresses of no interface = %v", got)
	}
}

// SPEC-002 AC-25: the interfaces are read again after every Period, and each reading gives its addresses, until the end.
// A reading that fails gives what it could, or nothing, and is logged once in each run of failures.
func TestWatchReadsAfterEveryPeriod(t *testing.T) {
	var logged strings.Builder
	previous := log.Writer()
	log.SetOutput(&logged)
	defer log.SetOutput(previous)

	clk := fakes.NewFakeClock(time.Date(2026, 12, 26, 12, 0, 0, 0, time.UTC))
	wired := []Interface{{Up: true, Addresses: ips("192.168.0.10")}}
	wireless := []Interface{{Up: true, Addresses: ips("10.0.0.5")}}
	failure := errors.New("no routes")

	var mu sync.Mutex
	var next []Interface
	var nextErr error
	reports := make(chan []netip.Addr, 10)
	read := func() ([]Interface, error) {
		mu.Lock()
		defer mu.Unlock()
		return next, nextErr
	}
	ctx, cancel := context.WithCancel(context.Background())
	done := make(chan struct{})
	go func() {
		defer close(done)
		Watch(ctx, clk, read, func(addresses []netip.Addr) { reports <- addresses })
	}()
	defer func() {
		cancel()
		select {
		case <-done:
		case <-time.After(time.Second):
			t.Error("Watch did not end")
		}
	}()

	armed := func() {
		t.Helper()
		deadline := time.Now().Add(2 * time.Second)
		for !clk.Due(Period) {
			if time.Now().After(deadline) {
				t.Fatal("no reading is scheduled within a period")
			}
			time.Sleep(time.Millisecond)
		}
	}
	step := func(interfaces []Interface, err error) {
		t.Helper()
		armed()
		mu.Lock()
		next, nextErr = interfaces, err
		mu.Unlock()
		clk.Advance(Period)
		armed() // the reading and its report are over
	}

	// Nothing is read before the period ends.
	mu.Lock()
	next = wired
	mu.Unlock()
	armed()
	clk.Advance(Period - time.Microsecond)
	if !clk.Due(time.Microsecond) {
		t.Fatal("read before the period")
	}
	clk.Advance(time.Microsecond)
	armed()
	step(nil, failure)
	step([]Interface{}, failure)
	step(wireless, failure)
	step(nil, nil)
	step(nil, failure)

	var got [][]netip.Addr
	for len(reports) > 0 {
		got = append(got, <-reports)
	}
	want := [][]netip.Addr{ips("192.168.0.10"), ips("10.0.0.5"), nil}
	if !slices.EqualFunc(got, want, slices.Equal[[]netip.Addr]) {
		t.Errorf("reports = %v, want %v", got, want)
	}
	if count := strings.Count(logged.String(), "no routes"); count != 2 {
		t.Errorf("logged %d times, want once in each of the 2 runs of failures:\n%s", count, logged.String())
	}
}
