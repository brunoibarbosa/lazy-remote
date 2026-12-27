package main

import (
	"context"
	"crypto/rand"
	"crypto/tls"
	"errors"
	"fmt"
	"log"
	"net"
	"net/netip"
	"os"
	"path/filepath"

	"lazy-remote/host-windows/internal/adapters/computername"
	"lazy-remote/host-windows/internal/adapters/display"
	"lazy-remote/host-windows/internal/adapters/dxgi"
	"lazy-remote/host-windows/internal/adapters/ffmpegenc"
	"lazy-remote/host-windows/internal/adapters/gdi"
	"lazy-remote/host-windows/internal/adapters/network"
	"lazy-remote/host-windows/internal/adapters/sendinput"
	"lazy-remote/host-windows/internal/clock"
	"lazy-remote/host-windows/internal/lan"
	"lazy-remote/host-windows/internal/options"
	"lazy-remote/host-windows/internal/pairing"
	"lazy-remote/host-windows/internal/present"
	"lazy-remote/host-windows/internal/protocol"
	"lazy-remote/host-windows/internal/search"
	"lazy-remote/host-windows/internal/security"
	"lazy-remote/host-windows/internal/server"
	"lazy-remote/host-windows/internal/session"
	"lazy-remote/host-windows/internal/video"
)

// host is what the two faces of the program run: the port, the capture and the sessions.
type host struct {
	clock     clock.Clock
	configDir string
	cert      tls.Certificate
	displays  *display.Source
	capturer  video.Capturer
	encoder   video.Encoder
	codecs    []protocol.Codec
	pins      *pairing.Manager
	listener  net.Listener

	// addresses are those of the computer on the local network as the host opens, and searching tells that the phones
	// can look for it there.
	addresses []netip.Addr
	searching bool
	// stopSearch ends the answers to the phones that look for the computer.
	stopSearch context.CancelFunc

	// sessions and server come with start.
	sessions *session.Manager
	server   *server.Server
}

// captureReport is how each face tells that the screen is captured in the slower, compatible way.
type captureReport struct {
	// unavailable is told, while the host opens, that DXGI cannot be used at all.
	unavailable func(error)

	// slower is told, while the host serves, that DXGI stopped working, and restored, which may be nil, that it works
	// again. Both come from inside the capture, so they return at once.
	slower   func(error)
	restored func()
}

// startFailure is why the host did not open: what to tell the user, and the exit code of the program.
type startFailure struct {
	text string
	code int
}

// failed is a start failure with the exit code of nearly all of them.
func failed(text string) *startFailure {
	return &startFailure{text: text, code: 1}
}

// openHost does all that asks nothing of a face: the certificate, the capture, the screens, the encoder, the PIN, the
// port and the search, which goes on until ctx is done or the host is closed. Nothing is served before start.
func openHost(ctx context.Context, opts options.Options, report captureReport) (*host, *startFailure) {
	h := &host{clock: clock.NewRealClock(), displays: display.New()}
	if failure := h.open(ctx, opts, report); failure != nil {
		h.close()
		return nil, failure
	}
	return h, nil
}

// open fills h as openHost says. What it opened before a failure stays in h, to be closed.
func (h *host) open(ctx context.Context, opts options.Options, report captureReport) *startFailure {
	configBase, err := os.UserConfigDir()
	if err != nil {
		return failed(present.NoConfigFolder(err))
	}
	h.configDir = filepath.Join(configBase, security.DirName)
	if h.cert, err = security.LoadOrCreateCertificate(h.configDir); err != nil {
		return failed(present.Certificate(err))
	}

	// DXGI Desktop Duplication is the primary capture (ADR-0002); GDI is the alternative for the region when a
	// duplication cannot be created (SPEC-003, "Erros").
	gdiCapturer := gdi.New()
	if d, err := dxgi.New(); err == nil {
		h.capturer = &video.Fallback{
			Primary:    d,
			Secondary:  gdiCapturer,
			OnFallback: report.slower,
			OnRecovery: report.restored,
		}
	} else {
		report.unavailable(err)
		h.capturer = gdiCapturer
	}
	layout, err := h.displays.Layout()
	if err != nil {
		return failed(present.NoScreenSize(err))
	}

	// The codec is chosen when the host starts: the server offers what the encoder produces, and the client must accept
	// it (ADR-0002, ADR-0009).
	h.encoder, h.codecs, err = video.SelectEncoder(opts.Codec, func() (video.Encoder, error) {
		return startH264(layout.Virtual)
	})
	if errors.Is(err, video.ErrUnknownCodec) {
		return &startFailure{text: present.UnknownCodec(opts.Codec), code: 2}
	}
	if err != nil {
		return failed(err.Error())
	}

	if h.pins, err = pairing.New(h.clock, rand.Reader); err != nil {
		return failed(present.NoPIN(err))
	}
	if h.listener, err = net.Listen("tcp", fmt.Sprintf(":%d", opts.Port)); err != nil {
		return failed(present.PortUnavailable(opts.Port, opts.Terminal, err))
	}

	// Phones look for the computer on the UDP port of the same number, for as long as the host runs (SPEC-012).
	searching, stopSearch := context.WithCancel(ctx)
	h.stopSearch = stopSearch
	h.searching = search.Start(searching, func() (search.Socket, error) { return network.ListenUDP(opts.Port) },
		h.clock, opts.Port, security.Identity(h.cert))
	interfaces, err := network.Interfaces()
	if err != nil {
		log.Printf("host: reading the network interfaces: %v", err)
	}
	h.addresses = lan.Addresses(interfaces)
	return nil
}

// start sets up the sessions and the server. observer is told of the sessions and viewing, which may be nil, of what
// the phone of the session sees.
func (h *host) start(observer session.Observer, viewing func(uint64, video.Viewing),
	choices ...session.Option) *startFailure {
	var err error
	h.sessions, err = session.New(h.clock, h.pins, protocol.DefaultReconnectWindow, observer, choices...)
	if err != nil {
		return failed(present.NoSession(err))
	}

	// Read once: a computer renamed while the host runs keeps the old name until the host starts again.
	computerName, err := computername.Read()
	if err != nil {
		log.Printf("host: reading the computer name: %v", err)
	}
	h.server, err = server.New(server.Config{
		Listener:        h.listener,
		TLSConfig:       server.TLSConfig(h.cert),
		Pairing:         h.pins,
		Session:         h.sessions,
		Injector:        sendinput.New(),
		ProtectedScreen: dxgi.ProtectedScreen,
		Clock:           h.clock,
		Displays:        h.displays,
		Capturer:        h.capturer,
		Codecs:          h.codecs,
		Encoder:         h.encoder,
		ComputerName:    computerName,
		OnViewing:       viewing,
	})
	if err != nil {
		return failed(present.NoServer(err))
	}
	return nil
}

// serve answers the phones until ctx is done, which also ends the session, and meanwhile tells addresses when those of
// the computer change (SPEC-002 AC-25). It is called after start.
func (h *host) serve(ctx context.Context, addresses func([]netip.Addr)) error {
	go lan.Watch(ctx, h.clock, network.Interfaces, addresses)
	// Serve closes the listener and ends the session as soon as ctx is cancelled.
	return h.server.Serve(ctx)
}

// close ends the search and frees the port, the encoder and the capture, those that were opened.
func (h *host) close() {
	if h.stopSearch != nil {
		h.stopSearch()
	}
	if h.listener != nil {
		_ = h.listener.Close() // Serve has closed it already, when it ran.
	}
	if h.encoder != nil {
		if err := h.encoder.Close(); err != nil {
			log.Printf("host: closing the encoder: %v", err)
		}
	}
	if h.capturer != nil {
		if err := h.capturer.Close(); err != nil {
			log.Printf("host: closing the capture: %v", err)
		}
	}
}

// startH264 starts the optional ffmpeg encoder for the whole virtual desktop. Its errors are the messages shown to the
// user.
func startH264(desktop video.Rect) (video.Encoder, error) {
	path, found := ffmpegenc.Available()
	if !found {
		return nil, errors.New(present.MissingFFmpeg)
	}
	w, h, err := video.ComputeFrameSize(desktop.W, desktop.H)
	if err != nil {
		return nil, errors.New(present.BadFrameSize(err))
	}
	encoder, err := ffmpegenc.New(path, w, h)
	if err != nil {
		return nil, errors.New(present.NoH264Encoder(err))
	}
	return encoder, nil
}
