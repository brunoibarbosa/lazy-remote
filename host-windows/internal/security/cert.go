// Package security loads or creates the host's self-signed TLS certificate,
// persisted in the user's configuration directory (ADR-0004).
package security

import (
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/sha256"
	"crypto/tls"
	"crypto/x509"
	"crypto/x509/pkix"
	"encoding/pem"
	"errors"
	"fmt"
	"io/fs"
	"math/big"
	"net"
	"os"
	"path/filepath"
	"strings"
	"time"
)

const (
	certFileName = "host-cert.pem"
	keyFileName  = "host-key.pem"
)

// DirName is the folder of the certificate under the user's configuration
// directory (SPEC-002 "Certificado do host").
const DirName = "LazyRemote"

// InvalidCertificateError reports existing certificate files that cannot be
// used. Its message is the terminal text of SPEC-002.
type InvalidCertificateError struct {
	Path string
	Err  error
}

// Error implements the error interface.
func (e *InvalidCertificateError) Error() string {
	return fmt.Sprintf("Não foi possível ler o certificado em %s. Apague host-cert.pem e host-key.pem para criar um novo; celulares já pareados vão precisar parear de novo.", e.Path)
}

// Unwrap returns the underlying cause.
func (e *InvalidCertificateError) Unwrap() error { return e.Err }

// Identity is what the phones know the computer by, in TLS and in the search: the SHA-256 of its certificate in DER
// (ADR-0015). cert is one that LoadOrCreateCertificate returned.
func Identity(cert tls.Certificate) [sha256.Size]byte {
	return sha256.Sum256(cert.Certificate[0])
}

// Fingerprint is the SHA-256 of the DER certificate in groups of four
// hexadecimal characters.
func Fingerprint(cert tls.Certificate) string {
	if len(cert.Certificate) == 0 {
		return ""
	}
	hex := fmt.Sprintf("%X", Identity(cert))
	groups := make([]string, 0, len(hex)/4)
	for i := 0; i < len(hex); i += 4 {
		groups = append(groups, hex[i:i+4])
	}
	return strings.Join(groups, " ")
}

// LoadOrCreateCertificate returns the host certificate, generating and
// persisting a new self-signed one when it does not exist yet.
func LoadOrCreateCertificate(dir string) (tls.Certificate, error) {
	certPath := filepath.Join(dir, certFileName)
	keyPath := filepath.Join(dir, keyFileName)

	// Any existing file is either loaded or reported; neither is ever replaced.
	for _, path := range []string{certPath, keyPath} {
		_, err := os.Stat(path)
		if errors.Is(err, fs.ErrNotExist) {
			continue
		}
		if err != nil {
			return tls.Certificate{}, &InvalidCertificateError{Path: path, Err: err}
		}
		cert, err := tls.LoadX509KeyPair(certPath, keyPath)
		if err != nil {
			return tls.Certificate{}, &InvalidCertificateError{Path: path, Err: err}
		}
		return cert, nil
	}

	if err := os.MkdirAll(dir, 0o700); err != nil {
		return tls.Certificate{}, err
	}
	key, err := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	if err != nil {
		return tls.Certificate{}, err
	}
	serial, err := rand.Int(rand.Reader, new(big.Int).Lsh(big.NewInt(1), 128))
	if err != nil {
		return tls.Certificate{}, err
	}
	now := time.Now()
	tmpl := x509.Certificate{
		SerialNumber:          serial,
		Subject:               pkix.Name{CommonName: "Lazy Remote Host"},
		NotBefore:             now.Add(-time.Hour),
		NotAfter:              now.AddDate(10, 0, 0),
		KeyUsage:              x509.KeyUsageDigitalSignature,
		ExtKeyUsage:           []x509.ExtKeyUsage{x509.ExtKeyUsageServerAuth},
		BasicConstraintsValid: true,
		DNSNames:              []string{"localhost", "lazy-remote-host"},
		IPAddresses:           []net.IP{net.ParseIP("127.0.0.1"), net.ParseIP("::1")},
	}
	der, err := x509.CreateCertificate(rand.Reader, &tmpl, &tmpl, &key.PublicKey, key)
	if err != nil {
		return tls.Certificate{}, err
	}
	keyDER, err := x509.MarshalPKCS8PrivateKey(key)
	if err != nil {
		return tls.Certificate{}, err
	}
	certPEM := pem.EncodeToMemory(&pem.Block{Type: "CERTIFICATE", Bytes: der})
	keyPEM := pem.EncodeToMemory(&pem.Block{Type: "PRIVATE KEY", Bytes: keyDER})

	if err := createFile(keyPath, keyPEM, 0o600); err != nil {
		return tls.Certificate{}, err
	}
	if err := createFile(certPath, certPEM, 0o644); err != nil {
		return tls.Certificate{}, err
	}
	return tls.X509KeyPair(certPEM, keyPEM)
}

// createFile writes a new file and fails if the path already exists.
func createFile(path string, data []byte, mode os.FileMode) (err error) {
	f, err := os.OpenFile(path, os.O_WRONLY|os.O_CREATE|os.O_EXCL, mode)
	if err != nil {
		return err
	}
	defer func() { err = errors.Join(err, f.Close()) }()
	_, err = f.Write(data)
	return err
}
