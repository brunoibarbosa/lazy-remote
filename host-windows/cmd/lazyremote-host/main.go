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
	"net/netip"
	"os"
	"os/signal"
	"path/filepath"
	"slices"
	"strconv"
	"syscall"
	"time"

	"lazy-remote/host-windows/internal/adapters/display"
	"lazy-remote/host-windows/internal/adapters/dxgi"
	"lazy-remote/host-windows/internal/adapters/ffmpegenc"
	"lazy-remote/host-windows/internal/adapters/gdi"
	"lazy-remote/host-windows/internal/adapters/sendinput"
	"lazy-remote/host-windows/internal/adapters/winconsole"
	"lazy-remote/host-windows/internal/authorized"
	"lazy-remote/host-windows/internal/clock"
	"lazy-remote/host-windows/internal/console"
	"lazy-remote/host-windows/internal/options"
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

	terminal := console.New(os.Stdout, console.Info{
		Addresses:   lanAddresses(opts.Port),
		Fingerprint: security.Fingerprint(cert),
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
	})
	if err != nil {
		fmt.Fprintf(os.Stderr, "Não foi possível iniciar o servidor: %v\n", err)
		return 1
	}

	restore := winconsole.Setup()
	defer restore()

	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()

	drawn := make(chan struct{})
	go func() {
		defer close(drawn)
		terminal.Run(ctx, realClock, sessionManager.Snapshot)
		terminal.Closing()
	}()
	go terminal.ReadCommands(os.Stdin, sessionManager)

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

// lanAddresses lists "IP:port" for every active interface with a private IPv4
// address, the one on the default route first (SPEC-002).
func lanAddresses(port uint16) []string {
	var addrs []netip.Addr
	interfaces, err := net.Interfaces()
	if err != nil {
		return nil
	}
	for _, iface := range interfaces {
		if iface.Flags&net.FlagUp == 0 || iface.Flags&net.FlagLoopback != 0 {
			continue
		}
		list, err := iface.Addrs()
		if err != nil {
			continue
		}
		for _, a := range list {
			prefix, err := netip.ParsePrefix(a.String())
			if err == nil && prefix.Addr().Is4() && prefix.Addr().IsPrivate() {
				addrs = append(addrs, prefix.Addr())
			}
		}
	}

	// Connecting a UDP socket sends nothing; it only asks the routing table which
	// local address the default route uses. The target is a documentation range.
	if conn, err := net.Dial("udp4", "192.0.2.1:9"); err == nil {
		if local, ok := conn.LocalAddr().(*net.UDPAddr); ok {
			primary := local.AddrPort().Addr().Unmap()
			if i := slices.Index(addrs, primary); i > 0 {
				addrs = slices.Insert(slices.Delete(addrs, i, i+1), 0, primary)
			}
		}
		_ = conn.Close()
	}

	out := make([]string, len(addrs))
	for i, a := range addrs {
		out[i] = net.JoinHostPort(a.String(), strconv.Itoa(int(port)))
	}
	return out
}
