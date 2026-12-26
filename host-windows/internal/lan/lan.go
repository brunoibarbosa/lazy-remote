// Package lan tells which addresses the computer has on the local network, in the order of
// docs/specs/SPEC-002-connection-pairing-and-session.md, and follows their changes. An adapter reads the interfaces.
package lan

import (
	"cmp"
	"context"
	"log"
	"net/netip"
	"slices"
	"time"

	"lazy-remote/host-windows/internal/clock"
)

// Period is how often the interfaces are read, so that a change reaches the screen within the 5 s of SPEC-002.
const Period = 2 * time.Second

// Interface is a network interface as the system describes it.
type Interface struct {
	Up, Loopback bool
	Addresses    []netip.Addr

	// DefaultRoutes are the metrics of the IPv4 default routes that leave by the interface, and Metric is the metric of
	// the interface itself, which Windows adds to each of them.
	DefaultRoutes []uint32
	Metric        uint32
}

// Addresses are the private IPv4 addresses of the interfaces that are up. Those of the interfaces with a default route
// come first, the one Windows prefers, of the smallest effective metric, at the top. The others follow, as given.
func Addresses(interfaces []Interface) []netip.Addr {
	ordered := slices.Clone(interfaces)
	slices.SortStableFunc(ordered, preferred)
	var addresses []netip.Addr
	for _, i := range ordered {
		if !i.Up || i.Loopback {
			continue
		}
		for _, a := range i.Addresses {
			if a.Is4() && a.IsPrivate() {
				addresses = append(addresses, a)
			}
		}
	}
	return addresses
}

// preferred compares two interfaces for Addresses.
func preferred(a, b Interface) int {
	aRouted, bRouted := len(a.DefaultRoutes) > 0, len(b.DefaultRoutes) > 0
	switch {
	case aRouted && bRouted:
		return cmp.Compare(effectiveMetric(a), effectiveMetric(b))
	case aRouted:
		return -1
	case bRouted:
		return 1
	}
	return 0
}

// effectiveMetric is that of the best default route of the interface: the route's plus the interface's.
func effectiveMetric(i Interface) uint64 {
	return uint64(slices.Min(i.DefaultRoutes)) + uint64(i.Metric)
}

// Watch reads the interfaces every Period and reports their addresses, until ctx is done. A reading that fails reports
// what it could still read, and nothing when it read no interface.
func Watch(ctx context.Context, clk clock.Clock, read func() ([]Interface, error), report func([]netip.Addr)) {
	timer := clk.NewTimer(Period)
	defer timer.Stop()
	failed := false
	for {
		select {
		case <-ctx.Done():
			return
		case <-timer.C():
		}
		interfaces, err := read()
		// Once for each run of failures: a line at every reading would garble the terminal.
		if err != nil && !failed {
			log.Printf("lan: reading the network interfaces: %v", err)
		}
		failed = err != nil
		if err == nil || len(interfaces) > 0 {
			report(Addresses(interfaces))
		}
		timer.Reset(Period)
	}
}
