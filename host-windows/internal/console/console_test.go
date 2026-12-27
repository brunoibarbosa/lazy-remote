package console

import (
	"context"
	"net/netip"
	"slices"
	"strings"
	"sync"
	"testing"
	"time"
	"unicode/utf8"

	qrcode "github.com/skip2/go-qrcode"

	"lazy-remote/host-windows/internal/fakes"
	"lazy-remote/host-windows/internal/pairing"
	"lazy-remote/host-windows/internal/session"
)

type output struct {
	mu sync.Mutex
	b  strings.Builder
}

func (o *output) Write(p []byte) (int, error) {
	o.mu.Lock()
	defer o.mu.Unlock()
	return o.b.Write(p)
}

// screen returns what is visible since the last clear.
func (o *output) screen() string {
	o.mu.Lock()
	defer o.mu.Unlock()
	s := o.b.String()
	if i := strings.LastIndex(s, clearScreen); i >= 0 {
		return s[i+len(clearScreen):]
	}
	return s
}

// countingReader makes every generated PIN differ from the previous one.
type countingReader struct{ n byte }

func (r *countingReader) Read(p []byte) (int, error) {
	r.n++
	clear(p)
	p[len(p)-1] = r.n
	return len(p), nil
}

func waitFor(t *testing.T, o *output, want string) {
	t.Helper()
	deadline := time.Now().Add(2 * time.Second)
	for time.Now().Before(deadline) {
		if strings.Contains(o.screen(), want) {
			return
		}
		time.Sleep(5 * time.Millisecond)
	}
	t.Fatalf("screen does not contain %q:\n%s", want, o.screen())
}

// SPEC-002 AC-4: the terminal counts down and shows the PIN that replaces an
// expired one without any session event.
// SPEC-002 AC-1: with a simulated source the PIN shown is the expected one, leading
// zeros included.
func TestRunRefreshesCountdownAndExpiredPIN(t *testing.T) {
	c := fakes.NewFakeClock(time.Date(2026, 12, 9, 14, 32, 0, 0, time.UTC))
	pm, err := pairing.New(c, &countingReader{})
	if err != nil {
		t.Fatalf("pairing.New: %v", err)
	}
	out := &output{}
	term := New(out, Info{Addresses: ips("192.168.0.10", "10.0.0.5"), Port: 47321, Fingerprint: "3F2A 91C0"})
	sm, err := session.New(c, pm, 30*time.Second, term)
	if err != nil {
		t.Fatalf("session.New: %v", err)
	}
	ctx, cancel := context.WithCancel(context.Background())
	done := make(chan struct{})
	go func() {
		defer close(done)
		term.Run(ctx, c, sm.Snapshot)
	}()
	defer func() {
		cancel()
		<-done
	}()

	waitFor(t, out, "PIN:       000 001      válido por 10:00")
	waitFor(t, out, "Endereço:  192.168.0.10:47321\n             (também: 10.0.0.5:47321)")
	waitFor(t, out, "Certificado: 3F2A 91C0 (para conferência)")
	c.Advance(18 * time.Second)
	waitFor(t, out, "válido por 9:42")
	c.Advance(pairing.PINValidity)
	waitFor(t, out, "000 002      válido por 10:00")
}

func TestRenderSessionStatesAndNotices(t *testing.T) {
	term := New(&output{}, Info{Video: func() string { return "JPEG 1920×1080" }})
	peer := netip.MustParseAddr("192.168.0.23")
	since := time.Date(2026, 12, 9, 14, 32, 5, 0, time.UTC)

	for _, tc := range []struct {
		snap session.Snapshot
		want []string
	}{
		{session.Snapshot{State: session.Active, Peer: peer, Since: since}, []string{
			"Lazy Remote — sessão ativa com Celular sem nome (192.168.0.23)", "Desde 14:32. Vídeo: JPEG 1920×1080.",
			"R  encerrar a sessão agora", "Ctrl+C  sair (encerra a sessão)"}},
		{session.Snapshot{State: session.AwaitingReconnect, Peer: peer, ReconnectRemaining: 27 * time.Second}, []string{
			"Conexão com 192.168.0.23 perdida. Aguardando reconexão por 0:27. R encerra agora."}},
		{session.Snapshot{State: session.Waiting}, []string{"Nenhuma rede local encontrada."}},
	} {
		screen := term.render(tc.snap)
		for _, want := range tc.want {
			if !strings.Contains(screen, want) {
				t.Errorf("%s screen lacks %q:\n%s", tc.snap.State, want, screen)
			}
		}
	}

	for notice, want := range map[session.Notice]string{
		session.NoticeEndedByHost:   "Sessão encerrada pelo computador.",
		session.NoticeEndedByClient: "Sessão encerrada pelo celular.",
	} {
		term.OnNotice(notice)
		term.OnStateChange(session.Snapshot{State: session.Waiting})
		if screen := term.render(session.Snapshot{State: session.Waiting}); !strings.Contains(screen, want) {
			t.Errorf("screen lacks %q:\n%s", want, screen)
		}
	}
	term.OnStateChange(session.Snapshot{State: session.Active})
	if screen := term.render(session.Snapshot{State: session.Waiting}); strings.Contains(screen, "encerrada") {
		t.Errorf("a new session must clear the notice:\n%s", screen)
	}
}

func TestReadCommandsRevokesWithoutEnter(t *testing.T) {
	keys := &keyLog{}
	New(&output{}, Info{}).ReadCommands(strings.NewReader("xrq R\r\n"), keys)
	if want := []string{"remove session", "revoke", "revoke"}; !slices.Equal(keys.calls, want) {
		t.Fatalf("calls = %v, want %v", keys.calls, want)
	}
}

// qrCell is one character of the QR Code: a block drawn with ink over the background of its cell.
type qrCell struct {
	block    rune
	inverted bool
}

// top and bottom say whether each half of the cell is black.
func (c qrCell) top() bool    { return (c.block == '▀') != c.inverted }
func (c qrCell) bottom() bool { return (c.block == '▄') != c.inverted }

// qrCells reads the characters of the QR Code drawn on screen, each with its colors.
func qrCells(t *testing.T, lines []string) [][]qrCell {
	t.Helper()
	var cells [][]qrCell
	for _, line := range lines {
		line, indented := strings.CutPrefix(line, qrIndent)
		line, closed := strings.CutSuffix(line, qrReset)
		if !indented || !closed {
			t.Fatalf("QR line without its margin or with its colors left on: %q", line)
		}
		var row []qrCell
		inverted := false
		for line != "" {
			if rest, ok := strings.CutPrefix(line, qrColors); ok {
				line, inverted = rest, false
				continue
			}
			if rest, ok := strings.CutPrefix(line, qrInverted); ok {
				line, inverted = rest, true
				continue
			}
			block, size := utf8.DecodeRuneInString(line)
			if !strings.ContainsRune("▀▄ ", block) {
				t.Fatalf("unexpected rune %q in QR line", block)
			}
			row, line = append(row, qrCell{block, inverted}), line[size:]
		}
		cells = append(cells, row)
	}
	return cells
}

// decodeQR rebuilds the module matrix from the half blocks drawn on screen.
func decodeQR(t *testing.T, lines []string) [][]bool {
	t.Helper()
	var matrix [][]bool
	for _, row := range qrCells(t, lines) {
		var top, bottom []bool
		for _, cell := range row {
			top, bottom = append(top, cell.top()), append(bottom, cell.bottom())
		}
		matrix = append(matrix, top, bottom)
	}
	return matrix
}

// ips are addresses as the computer would have them.
func ips(addresses ...string) []netip.Addr {
	list := make([]netip.Addr, len(addresses))
	for i, a := range addresses {
		list[i] = netip.MustParseAddr(a)
	}
	return list
}

// holdsQR reports whether screen draws a QR Code with exactly content.
func holdsQR(t *testing.T, screen, content string) bool {
	t.Helper()
	var lines []string
	for _, line := range strings.Split(screen, "\n") {
		if strings.HasPrefix(line, qrIndent+qrColors) {
			lines = append(lines, line)
		}
	}
	code, err := qrcode.New(content, qrcode.Medium)
	if err != nil {
		t.Fatalf("qrcode.New: %v", err)
	}
	return lines != nil && matrixEqual(decodeQR(t, lines), code.Bitmap())
}

// SPEC-002 AC-2 and AC-22: a camera has to read the code in the fonts whose blocks don't fill the character cell. Black
// that goes on from one line of text to the next is the background of both cells, with nothing to show between them.
func TestQRCodeHasNoWhiteLineInsideTheBlack(t *testing.T) {
	for _, content := range []string{"192.168.0.10:47321", "192.168.100.100/172.16.100.100/10.100.100.100:47321"} {
		lines := strings.Split(strings.TrimSuffix(qrLines(content), "\n"), "\n")
		cells, crossed := qrCells(t, lines), 0
		for y := range cells[:len(cells)-1] {
			for x, above := range cells[y] {
				below := cells[y+1][x]
				if !above.bottom() || !below.top() {
					continue
				}
				crossed++
				if !above.inverted || !below.inverted {
					t.Errorf("%s: line %d, column %d: black drawn as a block at the edge of the cell", content, y, x)
				}
			}
		}
		if crossed == 0 {
			t.Errorf("%s: no black crosses two lines, so this test saw nothing", content)
		}
	}
}

// SPEC-002 AC-2 and AC-22: the QR Code holds only the addresses, without the PIN: "IP:port" with one, and with more the
// first three IPs separated by "/" and the port once at the end. All of them are written out, in their order.
func TestWaitingScreenQRCodeHoldsUpToThreeAddresses(t *testing.T) {
	snapshot := session.Snapshot{State: session.Waiting, HasPIN: true,
		PIN: pairing.PINInfo{Digits: "482913", Remaining: time.Minute}}
	for _, tc := range []struct {
		addresses     []netip.Addr
		port          uint16
		content, text string
	}{
		{ips("192.168.0.10"), 47321, "192.168.0.10:47321",
			"  Endereço:  192.168.0.10:47321\n\n"},
		{ips("192.168.0.10", "10.0.0.5"), 5000, "192.168.0.10/10.0.0.5:5000",
			"  Endereço:  192.168.0.10:5000\n             (também: 10.0.0.5:5000)\n\n"},
		{ips("192.168.0.10", "10.0.0.5", "172.16.0.2"), 47321, "192.168.0.10/10.0.0.5/172.16.0.2:47321",
			"             (também: 10.0.0.5:47321)\n             (também: 172.16.0.2:47321)\n\n"},
		{ips("192.168.0.10", "10.0.0.5", "172.16.0.2", "192.168.56.1"), 47321, "192.168.0.10/10.0.0.5/172.16.0.2:47321",
			"             (também: 172.16.0.2:47321)\n             (também: 192.168.56.1:47321)\n\n"},
	} {
		screen := New(&output{}, Info{Addresses: tc.addresses, Port: tc.port}).render(snapshot)
		if !holdsQR(t, screen, tc.content) {
			t.Errorf("the QR Code does not hold %q:\n%s", tc.content, screen)
		}
		if !strings.Contains(screen, tc.text) {
			t.Errorf("lacks %q:\n%s", tc.text, screen)
		}
	}

	none := New(&output{}, Info{Port: 47321}).render(snapshot)
	if strings.Contains(none, qrColors) || !strings.Contains(none, "  Nenhuma rede local encontrada.\n") {
		t.Errorf("without an address:\n%s", none)
	}
}

// SPEC-002 "Host (terminal)" and SPEC-012 AC-29: with the UDP port in use, Waiting warns below the addresses, in two
// lines of at most 80 columns.
func TestWaitingScreenWarnsThatTheSearchIsUnavailable(t *testing.T) {
	const warning = "  Aviso: a porta UDP 47321 está em uso por outro programa. Se o endereço mudar,\n" +
		"  o celular não vai achar este computador sozinho.\n"
	for _, line := range strings.Split(warning, "\n") {
		if got := width(line); got > 80 {
			t.Errorf("%d columns: %q", got, line)
		}
	}
	info := Info{Addresses: ips("192.168.0.10", "10.0.0.5"), Port: 47321, SearchUnavailable: true}
	waiting := session.Snapshot{State: session.Waiting}

	screen := New(&output{}, info).render(waiting)
	if !strings.Contains(screen, "(também: 10.0.0.5:47321)\n\n"+warning+"\n"+qrIndent+qrColors) {
		t.Errorf("no warning between the addresses and the QR Code:\n%s", screen)
	}
	for _, state := range []session.State{session.Active, session.AwaitingReconnect} {
		if screen := New(&output{}, info).render(session.Snapshot{State: state}); strings.Contains(screen, "UDP") {
			t.Errorf("warns in %s:\n%s", state, screen)
		}
	}
	info.Addresses = nil
	if screen := New(&output{}, info).render(waiting); !strings.Contains(screen,
		"  Nenhuma rede local encontrada.\n\n"+warning) {
		t.Errorf("no warning without a network:\n%s", screen)
	}
	info.SearchUnavailable = false
	if screen := New(&output{}, info).render(waiting); strings.Contains(screen, "UDP") {
		t.Errorf("warns with the search working:\n%s", screen)
	}
}

// matrixEqual compares two matrices; got may carry one padding row when the
// module count is odd.
func matrixEqual(got, want [][]bool) bool {
	if len(got) != len(want) && len(got) != len(want)+1 {
		return false
	}
	for y := range want {
		if len(got[y]) != len(want[y]) {
			return false
		}
		for x := range want[y] {
			if got[y][x] != want[y][x] {
				return false
			}
		}
	}
	return len(got) == len(want) || !slices.Contains(got[len(want)], true)
}
