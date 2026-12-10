// Command lazyremote-host is the Windows host executable entry point for Lazy Remote.
// It composes the portable core with platform adapters (never imported by automated tests).
package main

import (
	"flag"
	"fmt"
	"os"

	"lazy-remote/host-windows/internal/protocol"
)

func main() {
	port := flag.Uint("port", uint(protocol.DefaultPort), "Porta TCP de escuta na rede local")
	flag.Parse()

	if *port == 0 || *port > 65535 {
		fmt.Fprintf(os.Stderr, "Porta inválida: %d (use um valor entre 1 e 65535).\n", *port)
		os.Exit(2)
	}

	fmt.Printf("Lazy Remote host (protocolo v%d, porta padrão %d) — composição do servidor pendente.\n", protocol.Version, *port)
}
