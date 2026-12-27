// Package console renders the host terminal interface approved in
// docs/specs/SPEC-002 and SPEC-006 and reads the local command R (revoke). It
// also shows the authorized phones and reads the keys that remove them.
package console

import (
	"context"
	"fmt"
	"io"
	"net/netip"
	"regexp"
	"slices"
	"strconv"
	"strings"
	"sync"
	"time"
	"unicode/utf8"

	qrcode "github.com/skip2/go-qrcode"

	"lazy-remote/host-windows/internal/authorized"
	"lazy-remote/host-windows/internal/clock"
	"lazy-remote/host-windows/internal/session"
)

// refresh redraws the screen so that countdowns stay current and an expired PIN
// is replaced on screen (SPEC-002 AC-4).
const refresh = time.Second

// clearScreen needs virtual terminal processing on the Windows console.
const clearScreen = "\x1b[H\x1b[2J"

// Info is the data shown beside the session state.
type Info struct {
	// Addresses are those of the computer on the local network when the host starts, the preferred one first;
	// SetAddresses follows their changes.
	Addresses []netip.Addr

	// Port is the TCP port of the host.
	Port uint16

	// SearchUnavailable tells that the UDP port of the search, of the same number, could not be opened.
	SearchUnavailable bool

	// Fingerprint is the certificate fingerprint in groups of four characters.
	Fingerprint string

	// Video describes the stream of an active session, for example "JPEG 1920×1080".
	Video func() string

	// WindowSize tells how many columns and rows of the terminal the user sees. Without it, or when it returns zeros,
	// everything is shown.
	WindowSize func() (columns, rows int)
}

// Console implements session.Observer for the host terminal. The observer
// methods never write, so a stalled terminal cannot delay the session.
type Console struct {
	info  Info
	dirty chan struct{}

	mu     sync.Mutex
	notice session.Notice
	// listed are the phones numbered on the screen, and asking is the one whose removal awaits an answer. Both are
	// only set while there is no session.
	listed []authorized.Phone
	asking *authorized.Phone
	// addresses are those of the computer now.
	addresses []netip.Addr

	// outMu serializes writes; it is never taken by the observer methods.
	outMu sync.Mutex
	out   io.Writer
	last  string
}

// New creates a Console writing to out.
func New(out io.Writer, info Info) *Console {
	return &Console{out: out, info: info, addresses: info.Addresses, dirty: make(chan struct{}, 1)}
}

// SetAddresses replaces the addresses of the computer and asks for a redraw (SPEC-002 AC-25). The screen is only
// written again if it changed.
func (c *Console) SetAddresses(addresses []netip.Addr) {
	c.mu.Lock()
	c.addresses = slices.Clone(addresses)
	c.mu.Unlock()
	c.poke()
}

// OnStateChange asks for a redraw. A session that starts clears the notice and closes the removal question.
func (c *Console) OnStateChange(s session.Snapshot) {
	if s.State != session.Waiting {
		c.mu.Lock()
		c.notice, c.listed, c.asking = session.NoticeNone, nil, nil
		c.mu.Unlock()
	}
	c.poke()
}

// OnNotice keeps an approved notice above the screen until the next session.
func (c *Console) OnNotice(n session.Notice) {
	c.mu.Lock()
	c.notice = n
	c.mu.Unlock()
	c.poke()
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
	c.follow(s)
	screen := c.fit(s)
	c.outMu.Lock()
	defer c.outMu.Unlock()
	if screen == c.last {
		return
	}
	c.last = screen
	_, _ = io.WriteString(c.out, clearScreen+screen)
}

// fit draws the screen for the window, where whatever is above its first row can't be seen. What gives way first are the
// blank lines, and then the QR Code, whose address is also written out.
func (c *Console) fit(s session.Snapshot) string {
	screen := c.render(s)
	if c.info.WindowSize == nil {
		return screen
	}
	columns, rows := c.info.WindowSize()
	if columns <= 0 || rows <= 0 || height(screen, columns) <= rows {
		return screen
	}
	if screen = tight(screen); height(screen, columns) <= rows {
		return screen
	}
	return tight(c.compose(s, false))
}

// tight leaves out the blank lines and the last line break, which would take a row for itself.
func tight(screen string) string {
	lines := strings.Split(screen, "\n")
	return strings.Join(slices.DeleteFunc(lines, func(line string) bool { return line == "" }), "\n")
}

// escapes are the changes of color, which take no room.
var escapes = regexp.MustCompile("\x1b\\[[0-9;]*m")

// height is how many rows the screen takes in a window with so many columns, with the one where the cursor stays.
func height(screen string, columns int) int {
	rows := 0
	for line := range strings.SplitSeq(escapes.ReplaceAllString(screen, ""), "\n") {
		rows += max(1, (width(line)+columns-1)/columns)
	}
	return rows
}

// width is how many columns a line takes at most. The characters that may take two, like the Chinese ones, begin at
// U+1100. After it there are also narrow ones, which only make the screen tighter than it had to be.
func width(line string) int {
	columns := 0
	for _, r := range line {
		columns++
		if r >= 0x1100 {
			columns++
		}
	}
	return columns
}

// follow keeps what the keys act on in step with the screen that is drawn.
func (c *Console) follow(s session.Snapshot) {
	c.mu.Lock()
	defer c.mu.Unlock()
	c.listed = nil
	switch {
	case s.State != session.Waiting:
		c.asking = nil
	case s.List != nil:
		c.listed = s.List.Phones
	}
}

// render is the whole screen, as if the window had room for it.
func (c *Console) render(s session.Snapshot) string {
	return c.compose(s, true)
}

// compose writes the screen. Without room for the QR Code, a line tells how to see it.
func (c *Console) compose(s session.Snapshot, hasRoomForQR bool) string {
	var b strings.Builder
	line := func(format string, args ...any) { fmt.Fprintf(&b, format+"\n", args...) }

	c.mu.Lock()
	notice, asking, addresses := c.notice, c.asking, c.addresses
	c.mu.Unlock()
	switch notice {
	case session.NoticeEndedByHost:
		line("Sessão encerrada pelo computador.\n")
	case session.NoticeEndedByClient:
		line("Sessão encerrada pelo celular.\n")
	}
	for _, warning := range warnings(s) {
		line("%s\n", warning)
	}

	switch s.State {
	case session.Waiting:
		line("Lazy Remote — aguardando conexão\n")
		if len(addresses) == 0 {
			line("  Nenhuma rede local encontrada.")
		} else {
			line("  Endereço:  %s", netip.AddrPortFrom(addresses[0], c.info.Port))
			for _, other := range addresses[1:] {
				line("             (também: %s)", netip.AddrPortFrom(other, c.info.Port))
			}
		}
		line("")
		if c.info.SearchUnavailable {
			line("  Aviso: a porta UDP %d está em uso por outro programa. Se o endereço mudar,\n"+
				"  o celular não vai achar este computador sozinho.\n", c.info.Port)
		}
		switch qr := qrLines(qrContent(addresses, c.info.Port)); {
		case qr == "":
		case hasRoomForQR:
			b.WriteString(qr)
			line("")
		default:
			line("  QR Code:   aumente a janela para ver.")
		}
		// Without a list, or with one that could not be read, nobody starts a session without a PIN.
		listing := s.List != nil && !s.List.Unreadable
		if s.HasPIN && len(s.PIN.Digits) == 6 {
			onlyNew := ""
			if listing {
				onlyNew = "      só para um aparelho novo"
			}
			line("  PIN:       %s %s      válido por %s%s\n",
				s.PIN.Digits[:3], s.PIN.Digits[3:], minutes(s.PIN.Remaining), onlyNew)
		}
		if listing {
			line("%s", phoneList(s.List.Phones, s.Now))
		}
		line("  Certificado: %s (para conferência)\n", c.info.Fingerprint)
		if listing && len(s.List.Phones) > 0 {
			line("%s", removalLine(len(s.List.Phones), asking))
		}
		line("  Ctrl+C  sair")
	case session.Active:
		line("Lazy Remote — sessão ativa com %s (%s)\n", shownName(s.Phone), s.Peer)
		video := ""
		if c.info.Video != nil {
			video = fmt.Sprintf(" Vídeo: %s.", c.info.Video())
		}
		line("  Desde %s.%s\n", s.Since.Format("15:04"), video)
		if s.PhoneListed {
			line("  R  encerrar a sessão agora (o aparelho pode voltar sem PIN)")
			line("  X  encerrar e remover o aparelho (para voltar, só com um PIN)")
		} else {
			line("  R  encerrar a sessão agora")
		}
		line("  Ctrl+C  sair (encerra a sessão)")
	case session.AwaitingReconnect:
		line("Conexão com %s perdida. Aguardando reconexão por %s. R encerra agora.\n",
			s.Peer, minutes(s.ReconnectRemaining))
		if s.PhoneListed {
			line("  X  encerrar e remover o aparelho (para voltar, só com um PIN)")
		}
		line("  Ctrl+C  sair (encerra a sessão)")
	}
	return b.String()
}

// warnings are what the user of the computer has to know about the authorized phones and the PIN.
func warnings(s session.Snapshot) []string {
	var list []string
	say := func(format string, args ...any) { list = append(list, fmt.Sprintf(format, args...)) }
	if s.List != nil {
		if s.List.Unreadable && s.State == session.Waiting {
			say("Não foi possível ler os aparelhos autorizados em %s. Todos vão precisar de um PIN. "+
				"Para começar uma lista nova, apague o arquivo e abra o Lazy Remote de novo.", s.List.Path)
		}
		for _, name := range s.List.Unsaved {
			say("%s foi removido, mas a mudança não foi gravada. Se o Lazy Remote for reaberto, "+
				"ele volta a entrar sem PIN. Para evitar, apague %s.", shownName(name), s.List.Path)
		}
	}
	switch s.Unlisted {
	case session.UnlistedFull:
		say("%s entrou, mas não foi autorizado: a lista já tem %d aparelhos. Remova um para abrir espaço.",
			shownName(s.Phone), authorized.MaxPhones)
	case session.UnlistedUnsaved:
		say("%s entrou, mas a autorização não foi gravada. Ele vai precisar de um PIN na próxima vez.",
			shownName(s.Phone))
	}
	if s.State == session.Waiting && !s.PINsRefusedUntil.IsZero() {
		say("Muitos PINs errados na rede. Novos PINs são recusados até %s. "+
			"Os aparelhos autorizados continuam entrando.", s.PINsRefusedUntil.Format("15:04"))
	}
	return list
}

// nameColumn is the width of the names in the list; a longer name widens it, so that the dates stay aligned.
const nameColumn = 21

// phoneList is the numbered list of the authorized phones, ending in a line break.
func phoneList(phones []authorized.Phone, now time.Time) string {
	if len(phones) == 0 {
		return "  Aparelhos autorizados: nenhum ainda.\n"
	}
	names := make([]string, len(phones))
	width := nameColumn
	for i, p := range phones {
		names[i] = shownName(p.Name)
		width = max(width, utf8.RuneCountInString(names[i])+2)
	}
	var b strings.Builder
	b.WriteString("  Aparelhos autorizados (entram sem PIN):\n")
	for i, p := range phones {
		fmt.Fprintf(&b, "    %d  %-*s%s\n", i+1, width, names[i], lastUse(p.LastUsed, now))
	}
	return b.String()
}

// lastUse says when a phone last started a session, by the calendar of now.
func lastUse(used, now time.Time) string {
	used = used.In(now.Location())
	if used.Format(time.DateOnly) == now.Format(time.DateOnly) {
		return "usado hoje às " + used.Format("15:04")
	}
	return "usado em " + used.Format("02/01")
}

// removalLine says which keys remove a phone or, after one of them, asks to confirm.
func removalLine(phones int, asking *authorized.Phone) string {
	if asking != nil {
		return fmt.Sprintf("  Remover %s? Para voltar, ele vai precisar de um PIN. S remove; outra tecla cancela.",
			shownName(asking.Name))
	}
	keys := "1"
	if phones > 1 {
		keys = fmt.Sprintf("1 a %d", phones)
	}
	return fmt.Sprintf("  %-8s%s", keys, "remover um aparelho")
}

// shownName is the name of a phone as the terminal may print it. It came from the network, so it is cleaned here too,
// where it would do harm.
func shownName(name string) string {
	if name = authorized.CleanName(name); name == "" {
		return "Celular sem nome"
	}
	return name
}

// maxQRAddresses is how many of the addresses go in the QR Code (SPEC-002 AC-22).
const maxQRAddresses = 3

// qrContent is what the QR Code holds, only the addresses (SPEC-002 AC-2): "IP:port" with one; with more, the IPs
// separated by "/" and the port once at the end. It is empty without an address.
func qrContent(addresses []netip.Addr, port uint16) string {
	var ips []string
	for _, address := range addresses[:min(len(addresses), maxQRAddresses)] {
		ips = append(ips, address.String())
	}
	if ips == nil {
		return ""
	}
	return strings.Join(ips, "/") + ":" + strconv.Itoa(int(port))
}

// qrLines renders the QR Code of content. It is empty without content or when encoding fails.
func qrLines(content string) string {
	if content == "" {
		return ""
	}
	code, err := qrcode.New(content, qrcode.Medium)
	if err != nil {
		return ""
	}
	return renderQR(code.Bitmap())
}

// Terminal colors that keep the code readable on any theme: black modules on a white background, which includes the
// quiet zone of the bitmap. The second pair draws the same with the colors changed over.
const (
	qrColors   = "\x1b[30;47m"
	qrInverted = "\x1b[37;40m"
	qrReset    = "\x1b[0m"
	qrIndent   = "  "
)

// renderQR draws two matrix rows per text line with half blocks. In some fonts a block doesn't reach the end of its
// character cell, but the background does. So where black goes on into the next line it is always background: a block
// would leave a white line across the code, which a camera with too much light makes wider.
func renderQR(matrix [][]bool) string {
	black := func(y, x int) bool { return y >= 0 && y < len(matrix) && matrix[y][x] }
	var b strings.Builder
	for y := 0; y < len(matrix); y += 2 {
		b.WriteString(qrIndent)
		colors := ""
		for x := range matrix[y] {
			want, block := qrColors, " "
			switch top, bottom := matrix[y][x], black(y+1, x); {
			case top && bottom:
				want = qrInverted
			case top && black(y-1, x):
				want, block = qrInverted, "▄"
			case top:
				block = "▀"
			case bottom && black(y+2, x):
				want, block = qrInverted, "▀"
			case bottom:
				block = "▄"
			}
			if want != colors {
				b.WriteString(want)
				colors = want
			}
			b.WriteString(block)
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

// Commands are what the keys ask of the host.
type Commands interface {
	Revoke() bool
	RemovePhone(key authorized.Key) bool
	RemoveSessionPhone() bool
}

// ReadCommands acts on each key read from r: R ends the session, X ends it and removes its phone, and in Waiting the
// number of a phone asks whether to remove it. Keys work with or without Enter, depending on the terminal mode. Ctrl+C
// is handled by the signal handler.
func (c *Console) ReadCommands(r io.Reader, commands Commands) {
	buf := make([]byte, 64)
	for {
		n, err := r.Read(buf)
		for _, key := range buf[:n] {
			c.press(key, commands)
		}
		if err != nil {
			return
		}
	}
}

// press acts on one key. While a removal awaits its answer, S removes the phone and any other key gives up. Enter is
// ignored, because some terminals only deliver a key after it.
func (c *Console) press(key byte, commands Commands) {
	if key == '\r' || key == '\n' {
		return
	}
	c.mu.Lock()
	asked, opened := c.asking, false
	c.asking = nil
	if asked == nil && key >= '1' && key <= '9' && int(key-'1') < len(c.listed) {
		phone := c.listed[key-'1']
		c.asking, opened = &phone, true
	}
	c.mu.Unlock()

	// The commands are called without the lock: they tell the console about the change before they return.
	switch {
	case opened:
	case asked != nil:
		if key == 's' || key == 'S' {
			commands.RemovePhone(asked.Key)
		}
	case key == 'r' || key == 'R':
		commands.Revoke()
	case key == 'x' || key == 'X':
		commands.RemoveSessionPhone()
	}
	// A question that opened or closed has to show, whether or not the host changed anything.
	if opened || asked != nil {
		c.poke()
	}
}
