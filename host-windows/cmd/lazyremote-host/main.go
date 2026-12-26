// Command lazyremote-host is the Windows host executable entry point for Lazy Remote.
// It composes the portable core with platform adapters (never imported by automated tests).
package main

import (
	"context"
	"crypto/rand"
	"errors"
	"flag"
	"fmt"
	"log"
	"net"
	"os"
	"os/signal"
	"path/filepath"
	"syscall"
	"time"

	"lazy-remote/host-windows/internal/adapters/computername"
	"lazy-remote/host-windows/internal/adapters/display"
	"lazy-remote/host-windows/internal/adapters/dxgi"
	"lazy-remote/host-windows/internal/adapters/ffmpegenc"
	"lazy-remote/host-windows/internal/adapters/gdi"
	"lazy-remote/host-windows/internal/adapters/network"
	"lazy-remote/host-windows/internal/adapters/sendinput"
	"lazy-remote/host-windows/internal/adapters/winconsole"
	"lazy-remote/host-windows/internal/authorized"
	"lazy-remote/host-windows/internal/clock"
	"lazy-remote/host-windows/internal/console"
	"lazy-remote/host-windows/internal/lan"
	"lazy-remote/host-windows/internal/options"
	"lazy-remote/host-windows/internal/pairing"
	"lazy-remote/host-windows/internal/protocol"
	"lazy-remote/host-windows/internal/search"
	"lazy-remote/host-windows/internal/security"
	"lazy-remote/host-windows/internal/server"
	"lazy-remote/host-windows/internal/session"
	"lazy-remote/host-windows/internal/video"
)

func main() {
	os.Exit(run())
}

func run() int {
	opts, err := options.Parse(os.Args[0], os.Args[1:], os.Stderr)
	if errors.Is(err, flag.ErrHelp) {
		return 0
	}
	if err != nil {
		return 2
	}

	if err := winconsole.EnableDPIAwareness(); err != nil {
		fmt.Fprintf(os.Stderr, "Aviso: sem suporte a DPI por monitor; com escala diferente de 100%% o toque pode errar o alvo. %v\n", err)
	}

	configBase, err := os.UserConfigDir()
	if err != nil {
		fmt.Fprintf(os.Stderr, "Não foi possível localizar a pasta de configuração: %v\n", err)
		return 1
	}
	configDir := filepath.Join(configBase, security.DirName)
	cert, err := security.LoadOrCreateCertificate(configDir)
	if err != nil {
		fmt.Fprintln(os.Stderr, err)
		return 1
	}

	// DXGI Desktop Duplication is the primary capture (ADR-0002); GDI is the
	// alternative for the region when a duplication cannot be created
	// (SPEC-003, "Erros"), announced in the terminal.
	gdiCapturer := gdi.New()
	var capturer video.Capturer
	if d, err := dxgi.New(); err == nil {
		capturer = &video.Fallback{
			Primary:   d,
			Secondary: gdiCapturer,
			OnFallback: func(err error) {
				fmt.Fprintf(os.Stderr, "Captura em modo compatível (mais lento): %v\n", err)
			},
		}
	} else {
		fmt.Fprintf(os.Stderr, "Captura em modo compatível (mais lento): DXGI indisponível (%v).\n", err)
		capturer = gdiCapturer
	}
	defer capturer.Close()
	displays := display.New()
	layout, err := displays.Layout()
	if err != nil {
		fmt.Fprintf(os.Stderr, "Não foi possível ler o tamanho da tela: %v\n", err)
		return 1
	}

	// The codec is chosen when the host starts: the server offers what the
	// encoder produces, and the client must accept it (ADR-0002, ADR-0009).
	encoder, codecs, err := video.SelectEncoder(opts.Codec, func() (video.Encoder, error) {
		return startH264(layout.Virtual)
	})
	if errors.Is(err, video.ErrUnknownCodec) {
		fmt.Fprintf(os.Stderr, "Codec desconhecido: %s (use jpeg ou h264).\n", opts.Codec)
		return 2
	}
	if err != nil {
		fmt.Fprintln(os.Stderr, err)
		return 1
	}
	defer encoder.Close()
	codecName := "JPEG"
	if opts.Codec == "h264" {
		codecName = "H.264"
	}

	realClock := clock.NewRealClock()
	pairingManager, err := pairing.New(realClock, rand.Reader)
	if err != nil {
		fmt.Fprintf(os.Stderr, "Não foi possível gerar o PIN inicial: %v\n", err)
		return 1
	}

	listener, err := net.Listen("tcp", fmt.Sprintf(":%d", opts.Port))
	if err != nil {
		fmt.Fprintf(os.Stderr, "Não foi possível escutar na porta %d: %v\n"+
			"Feche o programa que a usa ou escolha outra com -port.\n", opts.Port, err)
		return 1
	}
	defer listener.Close()

	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()

	// Phones look for the computer on the UDP port of the same number, for as long as the host runs (SPEC-012).
	searching := search.Start(ctx, func() (search.Socket, error) { return network.ListenUDP(opts.Port) },
		realClock, opts.Port, security.Identity(cert))

	interfaces, err := network.Interfaces()
	if err != nil {
		log.Printf("host: reading the network interfaces: %v", err)
	}
	terminal := console.New(os.Stdout, console.Info{
		Addresses:         lan.Addresses(interfaces),
		Port:              opts.Port,
		SearchUnavailable: !searching,
		Fingerprint:       security.Fingerprint(cert),
		Video: func() string {
			layout, err := displays.Layout()
			if err != nil {
				return codecName
			}
			w, h, err := video.ComputeFrameSize(layout.Virtual.W, layout.Virtual.H)
			if err != nil {
				return codecName
			}
			if len(layout.Monitors) > 1 {
				return fmt.Sprintf("%s %d×%d (%d telas)", codecName, w, h, len(layout.Monitors))
			}
			return fmt.Sprintf("%s %d×%d", codecName, w, h)
		},
		WindowSize: winconsole.WindowSize,
	})
	// With a PIN in every session the list of authorized phones is neither read nor written.
	var sessionOptions []session.Option
	if opts.PIN == options.PINOnce {
		// There is always a list: one that could not be read holds nobody, and the terminal says so.
		phones, err := authorized.Open(configDir)
		if err != nil {
			log.Print(err)
		}
		sessionOptions = append(sessionOptions, session.PINOnce(phones))
	}
	sessionManager, err := session.New(realClock, pairingManager, protocol.DefaultReconnectWindow, terminal,
		sessionOptions...)
	if err != nil {
		fmt.Fprintf(os.Stderr, "Não foi possível iniciar a sessão: %v\n", err)
		return 1
	}

	// Read once: a computer renamed while the host runs keeps the old name until the host starts again.
	computerName, err := computername.Read()
	if err != nil {
		log.Printf("host: reading the computer name: %v", err)
	}
	srv, err := server.New(server.Config{
		Listener:        listener,
		TLSConfig:       server.TLSConfig(cert),
		Pairing:         pairingManager,
		Session:         sessionManager,
		Injector:        sendinput.New(),
		ProtectedScreen: dxgi.ProtectedScreen,
		Clock:           realClock,
		Displays:        displays,
		Capturer:        capturer,
		Codecs:          codecs,
		Encoder:         encoder,
		ComputerName:    computerName,
	})
	if err != nil {
		fmt.Fprintf(os.Stderr, "Não foi possível iniciar o servidor: %v\n", err)
		return 1
	}

	restore := winconsole.Setup()
	defer restore()

	drawn := make(chan struct{})
	go func() {
		defer close(drawn)
		terminal.Run(ctx, realClock, sessionManager.Snapshot)
		terminal.Closing()
	}()
	go terminal.ReadCommands(os.Stdin, sessionManager)
	// The addresses on the screen and in the QR Code follow the network (SPEC-002 AC-25).
	go lan.Watch(ctx, realClock, network.Interfaces, terminal.SetAddresses)

	// Serve closes the listener and ends the session as soon as ctx is cancelled.
	if err := srv.Serve(ctx); err != nil {
		fmt.Fprintf(os.Stderr, "Servidor encerrado com erro: %v\n", err)
		return 1
	}
	// A console frozen by a text selection must not hold the process.
	select {
	case <-drawn:
	case <-time.After(50 * time.Millisecond):
	}
	return 0
}

// startH264 starts the optional ffmpeg encoder for the whole virtual desktop. Its
// errors are the messages shown to the user.
func startH264(desktop video.Rect) (video.Encoder, error) {
	path, found := ffmpegenc.Available()
	if !found {
		return nil, errors.New("Codec H.264 pedido, mas o ffmpeg não foi encontrado no PATH.")
	}
	w, h, err := video.ComputeFrameSize(desktop.W, desktop.H)
	if err != nil {
		return nil, fmt.Errorf("Tamanho de quadro inválido: %w", err)
	}
	encoder, err := ffmpegenc.New(path, w, h)
	if err != nil {
		return nil, fmt.Errorf("Não foi possível iniciar o codificador H.264: %w", err)
	}
	return encoder, nil
}
