package console

import (
	"net/netip"
	"strings"
	"testing"
	"time"

	"lazy-remote/host-windows/internal/authorized"
	"lazy-remote/host-windows/internal/pairing"
	"lazy-remote/host-windows/internal/session"
)

// waitingWith is what the host shows with -pin once and so many authorized phones.
func waitingWith(phones int) session.Snapshot {
	return waitingFor("Redmi Note 11", phones)
}

func waitingFor(name string, phones int) session.Snapshot {
	now := time.Date(2026, 12, 24, 14, 32, 0, 0, time.UTC)
	list := &session.ListView{}
	for range phones {
		list.Phones = append(list.Phones, authorized.Phone{Name: name, LastUsed: now})
	}
	return session.Snapshot{
		State: session.Waiting, Now: now, HasPIN: true, List: list,
		PIN: pairing.PINInfo{Digits: "048271", Remaining: 9 * time.Minute},
	}
}

func windowed(columns, rows int) *Console {
	return windowedTo(&output{}, columns, rows)
}

func windowedTo(out *output, columns, rows int) *Console {
	return New(out, windowInfo(columns, rows, ips("192.168.0.10")...))
}

func windowInfo(columns, rows int, addresses ...netip.Addr) Info {
	return Info{
		Addresses:   addresses,
		Port:        47321,
		Fingerprint: "3F2A 91C0 77BE 04D1 A6C3 5E18 20F9 BB47 3F2A 91C0 77BE 04D1 A6C3 5E18 20F9 BB47",
		WindowSize:  func() (int, int) { return columns, rows },
	}
}

// threeAddresses are as long as IPv4 addresses get, so that their QR Code is the largest.
var threeAddresses = ips("192.168.100.100", "192.168.100.101", "192.168.100.102")

// SPEC-002 AC-21: everything has to be in sight, because what is above the first row of the window can't be seen.
func TestScreenFitsTheWindow(t *testing.T) {
	for _, tc := range []struct {
		name                   string
		phones, columns, rows  int
		wantBlanks, wantQRCode bool
	}{
		{"a tall window shows the approved screen", 9, 120, 50, true, true},
		{"the usual window, without phones", 0, 120, 30, true, true},
		{"the usual window, with phones", 2, 120, 30, false, true},
		{"the usual window, with many phones", 9, 120, 30, false, false},
		{"a small window", 2, 80, 25, false, true},
		{"a small window, with one phone too many", 4, 80, 25, false, false},
	} {
		t.Run(tc.name, func(t *testing.T) {
			s := waitingWith(tc.phones)
			screen := windowed(tc.columns, tc.rows).fit(s)
			if got := height(screen, tc.columns); got > tc.rows {
				t.Errorf("takes %d rows of %d:\n%s", got, tc.rows, screen)
			}
			if got := strings.Contains(screen, "\n\n"); got != tc.wantBlanks {
				t.Errorf("blank lines: %v, want %v:\n%s", got, tc.wantBlanks, screen)
			}
			if got := strings.Contains(screen, "▀"); got != tc.wantQRCode {
				t.Errorf("QR Code: %v, want %v:\n%s", got, tc.wantQRCode, screen)
			}
			if got := strings.Contains(screen, "aumente a janela para ver"); got == tc.wantQRCode {
				t.Errorf("tells how to see the QR Code: %v:\n%s", got, screen)
			}
			for _, want := range []string{"aguardando conexão", "192.168.0.10:47321", "048 271", "Certificado:", "Ctrl+C"} {
				if !strings.Contains(screen, want) {
					t.Errorf("lacks %q:\n%s", want, screen)
				}
			}
		})
	}
}

// SPEC-002 AC-21: three addresses, the warning of the UDP port and the longest list that has to fit in the smallest
// window, also while it asks about a phone.
func TestScreenFitsTheSmallestWindowWithTheLongestList(t *testing.T) {
	const columns, rows = 80, 25
	s := waitingFor(strings.Repeat("ã", 50), authorized.MaxPhones)
	out := &output{}
	info := windowInfo(columns, rows, threeAddresses...)
	info.SearchUnavailable = true
	term := New(out, info)
	check := func(asking bool) {
		t.Helper()
		term.draw(s)
		screen := out.screen()
		if got := strings.Contains(screen, "Remover "); got != asking {
			t.Errorf("asks: %v, want %v:\n%s", got, asking, screen)
		}
		if got := height(screen, columns); got > rows {
			t.Errorf("takes %d rows of %d:\n%s", got, rows, screen)
		}
		if got := strings.Count(screen, s.List.Phones[0].Name); got < authorized.MaxPhones {
			t.Errorf("shows %d of %d phones:\n%s", got, authorized.MaxPhones, screen)
		}
		for _, want := range []string{"aguardando conexão", "Endereço:  192.168.100.100:47321",
			"(também: 192.168.100.101:47321)", "(também: 192.168.100.102:47321)", "Aviso: a porta UDP 47321",
			"achar este computador sozinho.", "048 271", "Ctrl+C  sair", "aumente a janela para ver"} {
			if !strings.Contains(screen, want) {
				t.Errorf("lacks %q:\n%s", want, screen)
			}
		}
	}
	check(false)
	term.press('9', &keyLog{})
	check(true)
}

// SPEC-002 AC-21: the QR Code of three addresses, larger than that of one, also gives way to a line when it does not
// fit.
func TestQRCodeOfThreeAddressesFitsOrGivesWay(t *testing.T) {
	const content = "192.168.100.100/192.168.100.101/192.168.100.102:47321"
	for _, tc := range []struct {
		columns, rows int
		want          bool
	}{{120, 40, true}, {80, 30, true}, {80, 25, false}} {
		screen := New(&output{}, windowInfo(tc.columns, tc.rows, threeAddresses...)).fit(waitingWith(0))
		if got := holdsQR(t, screen, content); got != tc.want {
			t.Errorf("%d×%d: QR Code %v, want %v:\n%s", tc.columns, tc.rows, got, tc.want, screen)
		}
		if got := strings.Contains(screen, "aumente a janela para ver"); got == tc.want {
			t.Errorf("%d×%d: tells how to see it: %v:\n%s", tc.columns, tc.rows, got, screen)
		}
		if got := height(screen, tc.columns); got > tc.rows {
			t.Errorf("takes %d rows of %d:\n%s", got, tc.rows, screen)
		}
	}
}

// SPEC-002 AC-21: a name in characters that take two columns makes the question longer than the window.
func TestScreenFitsTheWindowWithAWideName(t *testing.T) {
	s := waitingWith(1)
	s.List.Phones[0].Name = strings.Repeat("漢", 21)
	term := windowed(120, 30)
	term.draw(s) // the number is on the screen before its key works
	term.press('1', &keyLog{})
	screen := term.fit(s)
	if !strings.Contains(screen, "Remover 漢") {
		t.Fatalf("lacks the question:\n%s", screen)
	}
	if strings.Contains(screen, "\n\n") {
		t.Errorf("keeps the blank lines, and the title leaves the window:\n%s", screen)
	}
}

// SPEC-002 AC-21: long lines take more than one row, and colors take none.
func TestHeight(t *testing.T) {
	for _, tc := range []struct {
		screen  string
		columns int
		want    int
	}{
		{"", 10, 1},
		{"one\n", 10, 2},
		{"exactly 10\nand 11 here", 10, 3},
		{qrColors + "çãé 567890" + qrReset, 10, 1},
		{"漢字漢字漢字", 10, 2},
	} {
		if got := height(tc.screen, tc.columns); got != tc.want {
			t.Errorf("height(%q, %d) = %d, want %d", tc.screen, tc.columns, got, tc.want)
		}
	}
}

// SPEC-002 AC-21: a terminal whose size is unknown, like a file, gets everything.
func TestUnknownWindowShowsEverything(t *testing.T) {
	want := windowed(0, 0).render(waitingWith(9))
	if got := windowed(0, 0).fit(waitingWith(9)); got != want {
		t.Errorf("got:\n%s", got)
	}
	term := New(&output{}, Info{Addresses: ips("192.168.0.10"), Port: 47321})
	if got := term.fit(waitingWith(9)); !strings.Contains(got, "▀") {
		t.Errorf("no QR Code:\n%s", got)
	}
}

// SPEC-006: while the host waits for the phone to come back, X works, so it has to be on the screen.
func TestRemovalIsShownWhileWaitingForThePhone(t *testing.T) {
	const want = "  X  encerrar e remover o aparelho (para voltar, só com um PIN)"
	s := session.Snapshot{State: session.AwaitingReconnect, Peer: netip.MustParseAddr("192.168.0.23"), PhoneListed: true}
	term := New(&output{}, Info{})
	if got := term.render(s); !strings.Contains(got, want) {
		t.Errorf("lacks %q:\n%s", want, got)
	}
	s.PhoneListed = false
	if got := term.render(s); strings.Contains(got, want) {
		t.Errorf("offers what does nothing:\n%s", got)
	}
}
