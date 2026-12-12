// Package console renders the host terminal interface approved in
// docs/specs/SPEC-002 and SPEC-006 and reads the local command R (revoke).
package console

import (
	"context"
	"fmt"
	"io"
	"strings"
	"sync"
	"time"

	qrcode "github.com/skip2/go-qrcode"

	"lazy-remote/host-windows/internal/clock"
	"lazy-remote/host-windows/internal/session"
)

// refresh redraws the screen so that countdowns stay current and an expired PIN
// is replaced on screen (SPEC-002 AC-4).
const refresh = time.Second

// clearScreen needs virtual terminal processing on the Windows console.
const clearScreen = "\x1b[H\x1b[2J"

// Info is the fixed data shown beside the session state.
type Info struct {
	// Addresses are the "IP:port" pairs of the LAN, the main one first.
	Addresses []string

	// Fingerprint is the certificate fingerprint in groups of four characters.
	Fingerprint string

	// Video describes the stream of an active session, for example "JPEG 1920×1080".
	Video func() string
}

// Console implements session.Observer for the host terminal. The observer
// methods never write, so a stalled terminal cannot delay the session.
type Console struct {
	info  Info
	dirty chan struct{}

	mu     sync.Mutex
	notice session.Notice

	// outMu serializes writes; it is never taken by the observer methods.
	outMu sync.Mutex
	out   io.Writer
	last  string
}

// New creates a Console writing to out.
func New(out io.Writer, info Info) *Console {
	return &Console{out: out, info: info, dirty: make(chan struct{}, 1)}
}

// OnStateChange asks for a redraw.
func (c *Console) OnStateChange(s session.Snapshot) {
	if s.State != session.Waiting {
		c.setNotice(session.NoticeNone)
	}
	c.poke()
}

// OnNotice keeps an approved notice above the screen until the next session.
func (c *Console) OnNotice(n session.Notice) {
	c.setNotice(n)
	c.poke()
}

func (c *Console) setNotice(n session.Notice) {
	c.mu.Lock()
	c.notice = n
	c.mu.Unlock()
}

func (c *Console) poke() {
	select {
	case c.dirty <- struct{}{}:
	default:
	}
}

// Run draws the screen on every change and every second until ctx is done.
func (c *Console) Run(ctx context.Context, clk clock.Clock, snapshot func() session.Snapshot) {
	timer := clk.NewTimer(refresh)
	defer timer.Stop()
	for ctx.Err() == nil {
		c.draw(snapshot())
		select {
		case <-ctx.Done():
		case <-c.dirty:
		case <-timer.C():
			timer.Reset(refresh)
		}
	}
}

// Closing prints the shutdown message of SPEC-006.
func (c *Console) Closing() {
	c.outMu.Lock()
	defer c.outMu.Unlock()
	fmt.Fprintln(c.out, "\nEncerrando o Lazy Remote…")
}

func (c *Console) draw(s session.Snapshot) {
	screen := c.render(s)
	c.outMu.Lock()
	defer c.outMu.Unlock()
	if screen == c.last {
		return
	}
	c.last = screen
	_, _ = io.WriteString(c.out, clearScreen+screen)
}

func (c *Console) render(s session.Snapshot) string {
	var b strings.Builder
	line := func(format string, args ...any) { fmt.Fprintf(&b, format+"\n", args...) }

	c.mu.Lock()
	notice := c.notice
	c.mu.Unlock()
	switch notice {
	case session.NoticeEndedByHost:
		line("Sessão encerrada pelo computador.\n")
	case session.NoticeEndedByClient:
		line("Sessão encerrada pelo celular.\n")
	}

	switch s.State {
	case session.Waiting:
		line("Lazy Remote — aguardando conexão\n")
		if len(c.info.Addresses) == 0 {
			line("  Nenhuma rede local encontrada.")
		} else {
			line("  Endereço:  %s", c.info.Addresses[0])
			for _, other := range c.info.Addresses[1:] {
				line("             (também: %s)", other)
			}
		}
		line("")
		if qr := c.qrLines(); qr != "" {
			b.WriteString(qr)
			line("")
		}
		if s.HasPIN && len(s.PIN.Digits) == 6 {
			line("  PIN:       %s %s      válido por %s\n", s.PIN.Digits[:3], s.PIN.Digits[3:], minutes(s.PIN.Remaining))
		}
		line("  Certificado: %s (para conferência)\n", c.info.Fingerprint)
		line("  Ctrl+C  sair")
	case session.Active:
		line("Lazy Remote — sessão ativa com %s\n", s.Peer)
		video := ""
		if c.info.Video != nil {
			video = fmt.Sprintf(" Vídeo: %s.", c.info.Video())
		}
		line("  Desde %s.%s\n", s.Since.Format("15:04"), video)
		line("  R  encerrar a sessão agora")
		line("  Ctrl+C  sair (encerra a sessão)")
	case session.AwaitingReconnect:
		line("Conexão com %s perdida. Aguardando reconexão por %s. R encerra agora.\n",
			s.Peer, minutes(s.ReconnectRemaining))
		line("  Ctrl+C  sair (encerra a sessão)")
	}
	return b.String()
}

// qrLines renders the QR Code of the main address, which holds only "IP:port"
// (SPEC-002 AC-2). It is empty without a LAN address or when encoding fails.
func (c *Console) qrLines() string {
	if len(c.info.Addresses) == 0 {
		return ""
	}
	code, err := qrcode.New(c.info.Addresses[0], qrcode.Medium)
	if err != nil {
		return ""
	}
	return renderQR(code.Bitmap())
}

// Terminal colors that keep the code readable on any theme: black modules on a
// white background, which includes the quiet zone of the bitmap.
const (
	qrColors = "\x1b[30;47m"
	qrReset  = "\x1b[0m"
	qrIndent = "  "
)

// renderQR draws two matrix rows per text line with half blocks.
func renderQR(matrix [][]bool) string {
	var b strings.Builder
	for y := 0; y < len(matrix); y += 2 {
		b.WriteString(qrIndent + qrColors)
		for x := range matrix[y] {
			top := matrix[y][x]
			bottom := y+1 < len(matrix) && matrix[y+1][x]
			switch {
			case top && bottom:
				b.WriteString("█")
			case top:
				b.WriteString("▀")
			case bottom:
				b.WriteString("▄")
			default:
				b.WriteString(" ")
			}
		}
		b.WriteString(qrReset + "\n")
	}
	return b.String()
}

// minutes formats a countdown as m:ss.
func minutes(d time.Duration) string {
	seconds := int(max(d, 0) / time.Second)
	return fmt.Sprintf("%d:%02d", seconds/60, seconds%60)
}

// ReadCommands calls revoke for every R read from r, with or without Enter,
// depending on the terminal mode. Ctrl+C is handled by the signal handler.
func (c *Console) ReadCommands(r io.Reader, revoke func()) {
	buf := make([]byte, 64)
	for {
		n, err := r.Read(buf)
		for _, key := range buf[:n] {
			if key == 'r' || key == 'R' {
				revoke()
			}
		}
		if err != nil {
			return
		}
	}
}
