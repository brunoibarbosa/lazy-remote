package protocol

import "net/netip"

var allowedLANPrefixes = []netip.Prefix{
	netip.MustParsePrefix("10.0.0.0/8"),
	netip.MustParsePrefix("172.16.0.0/12"),
	netip.MustParsePrefix("192.168.0.0/16"),
	netip.MustParsePrefix("169.254.0.0/16"),
	netip.MustParsePrefix("127.0.0.0/8"),
	netip.MustParsePrefix("fc00::/7"),
	netip.MustParsePrefix("fe80::/10"),
	netip.MustParsePrefix("::1/128"),
}

// IsAllowedLANAddr reports whether addr belongs to one of the private or local
// address ranges allowed by the session protocol before TLS handshake.
// IPv4-mapped IPv6 addresses are normalized to IPv4 before checking.
func IsAllowedLANAddr(addr netip.Addr) bool {
	if !addr.IsValid() {
		return false
	}
	addr = addr.Unmap()
	for _, p := range allowedLANPrefixes {
		if p.Contains(addr) {
			return true
		}
	}
	return false
}
