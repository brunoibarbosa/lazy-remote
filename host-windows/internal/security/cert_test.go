package security

import (
	"crypto/sha256"
	"encoding/pem"
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"regexp"
	"strings"
	"testing"
)

func read(t *testing.T, path string) string {
	t.Helper()
	data, err := os.ReadFile(path)
	if err != nil {
		t.Fatalf("read %s: %v", path, err)
	}
	return string(data)
}

// SPEC-002 AC-13.
func TestCertificateIsCreatedOnceAndReused(t *testing.T) {
	dir := filepath.Join(t.TempDir(), DirName)
	first, err := LoadOrCreateCertificate(dir)
	if err != nil {
		t.Fatalf("create: %v", err)
	}
	key := read(t, filepath.Join(dir, keyFileName))
	second, err := LoadOrCreateCertificate(dir)
	if err != nil {
		t.Fatalf("reload: %v", err)
	}
	if Fingerprint(first) != Fingerprint(second) || read(t, filepath.Join(dir, keyFileName)) != key {
		t.Fatal("existing files must be reused")
	}
	if !regexp.MustCompile(`^([0-9A-F]{4} ){15}[0-9A-F]{4}$`).MatchString(Fingerprint(first)) {
		t.Fatalf("fingerprint = %q", Fingerprint(first))
	}
}

// SPEC-012 AC-26: the identity the search answers with is that of the certificate the phone sees in TLS.
func TestIdentityIsTheHashOfTheCertificate(t *testing.T) {
	dir := t.TempDir()
	cert, err := LoadOrCreateCertificate(dir)
	if err != nil {
		t.Fatalf("create: %v", err)
	}
	block, _ := pem.Decode([]byte(read(t, filepath.Join(dir, certFileName))))
	if block == nil || Identity(cert) != sha256.Sum256(block.Bytes) {
		t.Fatalf("identity = %X, not the SHA-256 of the DER in %s", Identity(cert), certFileName)
	}
	if strings.ReplaceAll(Fingerprint(cert), " ", "") != fmt.Sprintf("%X", Identity(cert)) {
		t.Fatalf("the fingerprint %q does not show the identity %X", Fingerprint(cert), Identity(cert))
	}
}

func TestUnusableFilesStopTheHostAndAreKept(t *testing.T) {
	for name, files := range map[string]map[string]string{
		"only key":         {keyFileName: "old key"},
		"only certificate": {certFileName: "old certificate"},
		"both invalid":     {keyFileName: "bad", certFileName: "bad"},
	} {
		t.Run(name, func(t *testing.T) {
			dir := t.TempDir()
			for file, content := range files {
				if err := os.WriteFile(filepath.Join(dir, file), []byte(content), 0o600); err != nil {
					t.Fatal(err)
				}
			}
			_, err := LoadOrCreateCertificate(dir)
			var invalid *InvalidCertificateError
			if !errors.As(err, &invalid) {
				t.Fatalf("err = %v, want InvalidCertificateError", err)
			}
			if !strings.Contains(err.Error(), dir) || !strings.Contains(err.Error(), "Apague host-cert.pem e host-key.pem") {
				t.Fatalf("message = %q", err)
			}
			for _, file := range []string{keyFileName, certFileName} {
				data, readErr := os.ReadFile(filepath.Join(dir, file))
				if want, existed := files[file]; existed && string(data) != want {
					t.Fatalf("%s was changed", file)
				} else if !existed && !errors.Is(readErr, os.ErrNotExist) {
					t.Fatalf("%s was created", file)
				}
			}
		})
	}
}

func TestCreateFileDoesNotOverwrite(t *testing.T) {
	path := filepath.Join(t.TempDir(), "file")
	if err := createFile(path, []byte("one"), 0o600); err != nil {
		t.Fatal(err)
	}
	if err := createFile(path, []byte("two"), 0o600); !errors.Is(err, os.ErrExist) {
		t.Fatalf("err = %v, want ErrExist", err)
	}
	if read(t, path) != "one" {
		t.Fatal("file was overwritten")
	}
}
