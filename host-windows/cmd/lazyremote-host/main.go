// Command lazyremote-host is the Windows host executable entry point for Lazy Remote.
// It composes the portable core with platform adapters (never imported by automated tests).
package main

import (
	"context"
	"crypto/rand"
	"crypto/tls"
	"flag"
	"fmt"
	"net"
	"os"
	"os/signal"
	"path/filepath"
	"syscall"
	"time"

	"lazy-remote/host-windows/internal/adapters/gdi"
	"lazy-remote/host-windows/internal/adapters/sendinput"
	"lazy-remote/host-windows/internal/clock"
	"lazy-remote/host-windows/internal/console"
	"lazy-remote/host-windows/internal/pairing"
	"lazy-remote/host-windows/internal/protocol"
	"lazy-remote/host-windows/internal/security"
	"lazy-remote/host-windows/internal/server"
	"lazy-remote/host-windows/internal/session"
	"lazy-remote/host-windows/internal/video"
)

func main() {
	os.Exit(run())
}

func run() int {
	port := flag.Uint("port", uint(protocol.DefaultPort), "Porta TCP de escuta na rede local")
	flag.Parse()

	if *port == 0 || *port > 65535 {
		fmt.Fprintf(os.Stderr, "Porta inválida: %d (use um valor entre 1 e 65535).\n", *port)
		return 2
	}

	configBase, err := os.UserConfigDir()
	if err != nil {
		fmt.Fprintf(os.Stderr, "Não foi possível localizar a pasta de configuração: %v\n", err)
		return 1
	}
	cert, err := security.LoadOrCreateCertificate(filepath.Join(configBase, "lazy-remote"))
	if err != nil {
		fmt.Fprintf(os.Stderr, "Não foi possível carregar o certificado do host: %v\n", err)
		return 1
	}

	realClock := clock.NewRealClock()
	pairingManager, err := pairing.New(realClock, rand.Reader)
	if err != nil {
		fmt.Fprintf(os.Stderr, "Não foi possível gerar o PIN inicial: %v\n", err)
		return 1
	}

	terminal := console.New(os.Stdout)
	sessionManager, err := session.New(realClock, pairingManager, protocol.DefaultReconnectWindow, terminal)
	if err != nil {
		fmt.Fprintf(os.Stderr, "Não foi possível iniciar a sessão: %v\n", err)
		return 1
	}

	listener, err := net.Listen("tcp", fmt.Sprintf(":%d", *port))
	if err != nil {
		fmt.Fprintf(os.Stderr, "Não foi possível escutar na porta %d: %v\n", *port, err)
		return 1
	}
	defer listener.Close()

	capturer := gdi.New()
	defer capturer.Close()
	desktopSize := func() (int, int, error) {
		w, h, err := capturer.DesktopSize()
		if err != nil {
			return 1920, 1080, nil
		}
		return w, h, nil
	}

	srv, err := server.New(server.Config{
		Listener:    listener,
		TLSConfig:   &tls.Config{Certificates: []tls.Certificate{cert}, MinVersion: tls.VersionTLS13},
		Pairing:     pairingManager,
		Session:     sessionManager,
		Injector:    sendinput.New(),
		Clock:       realClock,
		DesktopSize: desktopSize,
		Capturer:    capturer,
		Encoder:     video.NewJPEGEncoder(),
	})
	if err != nil {
		fmt.Fprintf(os.Stderr, "Não foi possível iniciar o servidor: %v\n", err)
		return 1
	}

	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()

	signals := make(chan os.Signal, 1)
	signal.Notify(signals, os.Interrupt, syscall.SIGTERM)
	defer signal.Stop(signals)
	go func() {
		<-signals
		sessionManager.Shutdown()
		// Give the session loop a moment to send Close(host_shutdown) before closing the listener.
		time.Sleep(time.Second)
		cancel()
	}()
	go terminal.ReadCommands(os.Stdin, func() { sessionManager.Revoke() }, func() {
		sessionManager.Shutdown()
		cancel()
	})

	fmt.Printf("Lazy Remote host ouvindo na porta %d. R revoga a sessão; Ctrl+C encerra.\n", *port)
	if err := srv.Serve(ctx); err != nil {
		fmt.Fprintf(os.Stderr, "Servidor encerrado com erro: %v\n", err)
		return 1
	}
	return 0
}
