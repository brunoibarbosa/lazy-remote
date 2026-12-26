//go:build windows

// Package network reads the network interfaces of Windows and their IPv4 default routes, for internal/lan, and opens the
// UDP port of internal/search. Only cmd/lazyremote-host may import it.
package network

import (
	"context"
	"errors"
	"fmt"
	"net"
	"net/netip"
	"syscall"
	"unsafe"

	"lazy-remote/host-windows/internal/lan"
)

var (
	iphlpapi = syscall.NewLazyDLL("iphlpapi.dll")

	procGetIpForwardTable2  = iphlpapi.NewProc("GetIpForwardTable2")
	procGetIpInterfaceEntry = iphlpapi.NewProc("GetIpInterfaceEntry")
	procFreeMibTable        = iphlpapi.NewProc("FreeMibTable")
)

// ipForwardRow is MIB_IPFORWARD_ROW2 of netioapi.h, with names only for what is used.
type ipForwardRow struct {
	interfaceLUID  uint64
	interfaceIndex uint32
	_              [28]byte // the destination address
	prefixLength   uint8    // of the destination: 0 in a default route
	_              [43]byte // the next hop, the site prefix length and the lifetimes
	metric         uint32   // of the route, without that of the interface
	_              [16]byte // the protocol, flags, age and origin
}

// ipForwardTable is MIB_IPFORWARD_TABLE2; its rows are aligned to 8 bytes.
type ipForwardTable struct {
	numEntries uint32
	_          [4]byte
	rows       [1]ipForwardRow
}

// ipInterfaceRow is MIB_IPINTERFACE_ROW of netioapi.h.
type ipInterfaceRow struct {
	family uint16
	_      [6]byte
	luid   uint64
	index  uint32
	_      [128]byte // from MaxReassemblySize to SitePrefixLength
	metric uint32
	_      [16]byte // NlMtu and what follows it
}

// The sizes netioapi.h gives to the structures: with other ones, Windows and the host would not read the same fields.
var (
	_ [104]byte = [unsafe.Sizeof(ipForwardRow{})]byte{}
	_ [168]byte = [unsafe.Sizeof(ipInterfaceRow{})]byte{}
)

// Interfaces returns every interface of the computer with its addresses and default routes. What cannot be read is left
// out, and the error comes with the rest.
func Interfaces() ([]lan.Interface, error) {
	system, err := net.Interfaces()
	if err != nil {
		return nil, fmt.Errorf("network: %w", err)
	}
	routes, failures := defaultRoutes()
	interfaces := make([]lan.Interface, 0, len(system))
	for _, s := range system {
		i := lan.Interface{Up: s.Flags&net.FlagUp != 0, Loopback: s.Flags&net.FlagLoopback != 0}
		addresses, err := s.Addrs()
		if err != nil {
			failures = errors.Join(failures, fmt.Errorf("network: %w", err))
			continue
		}
		for _, a := range addresses {
			if prefix, err := netip.ParsePrefix(a.String()); err == nil {
				i.Addresses = append(i.Addresses, prefix.Addr())
			}
		}
		if metrics := routes[uint32(s.Index)]; len(metrics) > 0 {
			metric, err := interfaceMetric(uint32(s.Index))
			if err != nil {
				failures = errors.Join(failures, err)
			} else {
				i.DefaultRoutes, i.Metric = metrics, metric
			}
		}
		interfaces = append(interfaces, i)
	}
	return interfaces, failures
}

// ListenUDP opens a UDP port on every IPv4 address of the computer. The socket receives broadcasts and cannot send them,
// which Go allows to any other: the origin of a question can be forged, and its answer must not reach the whole network.
func ListenUDP(port uint16) (*net.UDPConn, error) {
	config := net.ListenConfig{Control: func(_, _ string, raw syscall.RawConn) error {
		var failure error
		err := raw.Control(func(socket uintptr) {
			failure = syscall.SetsockoptInt(syscall.Handle(socket), syscall.SOL_SOCKET, syscall.SO_BROADCAST, 0)
		})
		return errors.Join(err, failure)
	}}
	conn, err := config.ListenPacket(context.Background(), "udp4", fmt.Sprintf(":%d", port))
	if err != nil {
		return nil, fmt.Errorf("network: %w", err)
	}
	return conn.(*net.UDPConn), nil
}

// defaultRoutes are the metrics of the IPv4 default routes of each interface, by its index (GetIpForwardTable2).
func defaultRoutes() (map[uint32][]uint32, error) {
	var table *ipForwardTable
	if status, _, _ := procGetIpForwardTable2.Call(syscall.AF_INET, uintptr(unsafe.Pointer(&table))); status != 0 {
		return nil, fmt.Errorf("network: GetIpForwardTable2: %w", syscall.Errno(status))
	}
	defer procFreeMibTable.Call(uintptr(unsafe.Pointer(table)))

	routes := make(map[uint32][]uint32)
	for _, row := range unsafe.Slice(&table.rows[0], table.numEntries) {
		if row.prefixLength == 0 {
			routes[row.interfaceIndex] = append(routes[row.interfaceIndex], row.metric)
		}
	}
	return routes, nil
}

// interfaceMetric is the IPv4 metric of the interface (GetIpInterfaceEntry).
func interfaceMetric(index uint32) (uint32, error) {
	row := ipInterfaceRow{family: syscall.AF_INET, index: index}
	if status, _, _ := procGetIpInterfaceEntry.Call(uintptr(unsafe.Pointer(&row))); status != 0 {
		return 0, fmt.Errorf("network: GetIpInterfaceEntry: %w", syscall.Errno(status))
	}
	return row.metric, nil
}
