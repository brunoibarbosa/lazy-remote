// Command generate-resources writes the resources of the executable of the host, its icon, its name and its version, to
// cmd/lazyremote-host/rsrc_windows_amd64.syso, which go build links into it. The file is versioned: run this again
// after changing the icon, the name or the version, from any folder of host-windows:
//
//	go run ./cmd/generate-resources
package main

import (
	"errors"
	"fmt"
	"io/fs"
	"log"
	"os"
	"path/filepath"

	"lazy-remote/host-windows/internal/icon"
	"lazy-remote/host-windows/internal/icon/syso"
)

func main() {
	log.SetFlags(0)
	if err := run(); err != nil {
		log.Fatalf("generate-resources: %v", err)
	}
}

func run() error {
	module, err := moduleDir()
	if err != nil {
		return err
	}
	file := filepath.Join(module, "cmd", "lazyremote-host", "rsrc_windows_amd64.syso")
	if err := os.WriteFile(file, syso.Build(icon.ICO()), 0o644); err != nil {
		return fmt.Errorf("write the resources: %w", err)
	}
	return nil
}

// moduleDir returns the folder of go.mod, at or above the current one, so that go generate, which runs in the folder of
// the file that asks for it, writes to the same place.
func moduleDir() (string, error) {
	dir, err := os.Getwd()
	if err != nil {
		return "", fmt.Errorf("find the current folder: %w", err)
	}
	for {
		_, err := os.Stat(filepath.Join(dir, "go.mod"))
		if err == nil {
			return dir, nil
		}
		if !errors.Is(err, fs.ErrNotExist) || filepath.Dir(dir) == dir {
			return "", fmt.Errorf("find go.mod of host-windows: %w", err)
		}
		dir = filepath.Dir(dir)
	}
}
