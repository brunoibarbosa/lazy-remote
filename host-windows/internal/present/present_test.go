package present

import (
	"net/netip"
	"slices"
	"strings"
	"testing"
	"time"

	qrcode "github.com/skip2/go-qrcode"

	"lazy-remote/host-windows/internal/authorized"
	"lazy-remote/host-windows/internal/session"
)

// SPEC-014 AC-17 and "Casos-limite": a notice of Windows shows the name without emojis, and without what they leave
// behind; the other places show the whole name.
func TestNoticeNameHasNoEmojis(t *testing.T) {
	for _, tc := range []struct{ why, name, notice string }{
		{"an emoji in the middle", "Celular 😀 pessoal", "Celular pessoal"},
		{"an emoji at the end", "Tablet🎮", "Tablet"},
		{"only emojis", "😀🎮 🚀", "Celular sem nome"},
		{"a family joined by U+200D", "Casa \U0001F468\u200d\U0001F469\u200d\U0001F467 Silva", "Casa Silva"},
		{"a flag", "Celular \U0001F1E7\U0001F1F7", "Celular"},
		{"a skin tone and U+FE0F", "\U0001F44D\U0001F3FD\uFE0F Meu", "Meu"},
		{"no emoji", `Zé & "Ana" <3 ©`, `Zé & "Ana" <3 ©`},
		{"an empty name", "", "Celular sem nome"},
	} {
		if got := NoticeName(tc.name); got != tc.notice {
			t.Errorf("%s: NoticeName(%q) = %q, want %q", tc.why, tc.name, got, tc.notice)
		}
		if got := Name(tc.name); tc.name != "" && got != authorized.CleanName(tc.name) {
			t.Errorf("%s: Name(%q) = %q, which lost part of the name", tc.why, tc.name, got)
		}
	}
}

func TestName(t *testing.T) {
	for name, want := range map[string]string{
		"Celular pessoal":           "Celular pessoal",
		"\x1b[2J\rCelu\u202elar\n ": "[2JCelular",
		" \u200b\x00":               "Celular sem nome",
		"":                          "Celular sem nome",
	} {
		if got := Name(name); got != want {
			t.Errorf("Name(%q) = %q, want %q", name, got, want)
		}
	}
}

func TestCountdown(t *testing.T) {
	for left, want := range map[time.Duration]string{
		-time.Second:                   "0:00",
		0:                              "0:00",
		999 * time.Millisecond:         "0:00",
		27 * time.Second:               "0:27",
		9*time.Minute + 42*time.Second: "9:42",
		10 * time.Minute:               "10:00",
	} {
		if got := Countdown(left); got != want {
			t.Errorf("Countdown(%v) = %q, want %q", left, got, want)
		}
	}
}

// "Today" is the day of the calendar the computer shows, not the one of the instant that was stored.
func TestLastUse(t *testing.T) {
	brasilia := time.FixedZone("BRT", -3*60*60)
	now := time.Date(2026, 12, 24, 0, 10, 0, 0, brasilia)
	for used, want := range map[time.Time]string{
		time.Date(2026, 12, 24, 3, 5, 0, 0, time.UTC):  "usado hoje às 00:05",
		time.Date(2026, 12, 24, 2, 50, 0, 0, time.UTC): "usado em 23/12",
	} {
		if got := LastUse(used, now); got != want {
			t.Errorf("LastUse(%v) = %q, want %q", used, got, want)
		}
	}
}

// SPEC-011 "Erros": the words of each warning, and when it has something to tell.
func TestWarn(t *testing.T) {
	refusedUntil := time.Date(2026, 12, 24, 14, 37, 20, 0, time.UTC)
	list := &session.ListView{Path: `C:\dados\authorized-phones.json`, Unreadable: true,
		Unsaved: []string{"Celular antigo", ""}}

	waiting := Warn(session.Snapshot{State: session.Waiting, List: list, PINsRefusedUntil: refusedUntil})
	if !strings.HasPrefix(waiting.Unreadable, `Não foi possível ler os aparelhos autorizados em C:\dados\`) {
		t.Errorf("Unreadable = %q", waiting.Unreadable)
	}
	if want := "Muitos PINs errados na rede. Novos PINs são recusados até 14:37. Os aparelhos autorizados " +
		"continuam entrando."; waiting.Refused != want {
		t.Errorf("Refused = %q, want %q", waiting.Refused, want)
	}
	if len(waiting.Unsaved) != 2 || !strings.HasPrefix(waiting.Unsaved[0], "Celular antigo foi removido,") ||
		!strings.HasPrefix(waiting.Unsaved[1], "Celular sem nome foi removido,") {
		t.Errorf("Unsaved = %q", waiting.Unsaved)
	}

	// The list and the refusal are only told while there is no session; the rest in any state.
	full := Warn(session.Snapshot{State: session.Active, List: list, PINsRefusedUntil: refusedUntil,
		Phone: "Celular pessoal", Unlisted: session.UnlistedFull})
	if full.Unreadable != "" || full.Refused != "" || len(full.Unsaved) != 2 {
		t.Errorf("warnings of a session = %+v", full)
	}
	if want := "Celular pessoal entrou, mas não foi autorizado: a lista já tem 9 aparelhos. Remova um para abrir " +
		"espaço."; full.Unlisted != want {
		t.Errorf("Unlisted = %q, want %q", full.Unlisted, want)
	}
	unwritten := Warn(session.Snapshot{State: session.Active, Unlisted: session.UnlistedUnsaved})
	if want := "Celular sem nome entrou, mas a autorização não foi gravada. Ele vai precisar de um PIN na " +
		"próxima vez."; unwritten.Unlisted != want {
		t.Errorf("Unlisted = %q, want %q", unwritten.Unlisted, want)
	}

	if quiet := Warn(session.Snapshot{List: &session.ListView{}}); quiet.Unreadable != "" || quiet.Unlisted != "" ||
		quiet.Refused != "" || quiet.Unsaved != nil {
		t.Errorf("warnings without a reason: %+v", quiet)
	}
}

// SPEC-002 AC-2 and AC-22: the QR Code holds the first three addresses at most, and the port once.
func TestQRContent(t *testing.T) {
	var addresses []netip.Addr
	for i, want := range []string{"", "10.0.0.1:47321", "10.0.0.1/10.0.0.2:47321",
		"10.0.0.1/10.0.0.2/10.0.0.3:47321", "10.0.0.1/10.0.0.2/10.0.0.3:47321"} {
		if got := QRContent(addresses, 47321); got != want {
			t.Errorf("with %d addresses: %q, want %q", i, got, want)
		}
		addresses = append(addresses, netip.AddrFrom4([4]byte{10, 0, 0, byte(i + 1)}))
	}
}

// The quiet zone is the only difference between the two matrices.
func TestQRMatrix(t *testing.T) {
	const content = "192.168.0.10:47321"
	code, err := qrcode.New(content, qrcode.Medium)
	if err != nil {
		t.Fatalf("qrcode.New: %v", err)
	}
	whole, bare := QRMatrix(content, true), QRMatrix(content, false)
	if !slices.EqualFunc(whole, code.Bitmap(), slices.Equal) {
		t.Error("the matrix with the quiet zone is not that of the content")
	}
	const margin = 4
	if len(whole) != len(bare)+2*margin {
		t.Fatalf("sizes %d and %d, want a margin of %d", len(whole), len(bare), margin)
	}
	for y, row := range bare {
		if !slices.Equal(row, whole[y+margin][margin:len(whole)-margin]) {
			t.Fatalf("row %d differs without the margin", y)
		}
	}
	if !bare[0][0] {
		t.Error("the corner of the matrix without margin is not the black of the finder pattern")
	}
	if QRMatrix("", true) != nil || QRMatrix(strings.Repeat("x", 5000), true) != nil {
		t.Error("a matrix without content, or with more than a QR Code holds")
	}
}
