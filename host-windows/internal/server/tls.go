package server

import (
	"crypto/tls"

	"lazy-remote/host-windows/internal/authorized"
	"lazy-remote/host-windows/internal/session"
)

// TLSConfig is the TLS of the host: TLS 1.3 with its certificate. The phone is asked for a certificate but not required
// to have one, so that a new phone can pair. Only its public key is used, and the handshake proves that the phone holds
// the private one; no TLS session is resumed, so every connection proves it again.
func TLSConfig(certificate tls.Certificate) *tls.Config {
	return &tls.Config{
		Certificates:           []tls.Certificate{certificate},
		MinVersion:             tls.VersionTLS13,
		ClientAuth:             tls.RequestClientCert,
		SessionTicketsDisabled: true,
	}
}

// presentedClient is the phone as TLS knows it: identified by the key of the certificate it presented, if it did.
func presentedClient(state tls.ConnectionState) session.Client {
	if len(state.PeerCertificates) == 0 {
		return session.Client{}
	}
	return session.Client{Key: authorized.KeyOf(state.PeerCertificates[0]), HasKey: true}
}
