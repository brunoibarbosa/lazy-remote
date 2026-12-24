package console

import (
	"context"
	"fmt"
	"io"
	"net/netip"
	"slices"
	"strings"
	"testing"
	"time"
	"unicode"

	"lazy-remote/host-windows/internal/authorized"
	"lazy-remote/host-windows/internal/fakes"
	"lazy-remote/host-windows/internal/pairing"
	"lazy-remote/host-windows/internal/session"
)

// keyLog records what the keys asked for.
type keyLog struct{ calls []string }

func (k *keyLog) Revoke() bool {
	k.calls = append(k.calls, "revoke")
	return true
}

func (k *keyLog) RemovePhone(key authorized.Key) bool {
	k.calls = append(k.calls, fmt.Sprintf("remove %d", key[0]))
	return true
}

func (k *keyLog) RemoveSessionPhone() bool {
	k.calls = append(k.calls, "remove session")
	return true
}

var (
	today = time.Date(2026, 12, 24, 15, 0, 0, 0, time.UTC)
	phone = netip.MustParseAddr("192.168.0.23")
)

func listedPhone(n byte, name string, lastUsed time.Time) authorized.Phone {
	return authorized.Phone{Name: name, Key: authorized.Key{n}, Added: lastUsed, LastUsed: lastUsed}
}

// waiting is a Waiting screen with the PIN only once and these phones listed.
func waiting(phones ...authorized.Phone) session.Snapshot {
	return session.Snapshot{
		State: session.Waiting, Now: today, HasPIN: true,
		PIN:  pairing.PINInfo{Digits: "482913", Remaining: 9*time.Minute + 42*time.Second},
		List: &session.ListView{Phones: phones, Path: `C:\dados\authorized-phones.json`},
	}
}

func twoPhones() session.Snapshot {
	return waiting(
		listedPhone(1, "Celular pessoal", time.Date(2026, 12, 24, 14, 32, 0, 0, time.UTC)),
		listedPhone(2, "Tablet da sala", time.Date(2026, 12, 12, 20, 0, 0, 0, time.UTC)))
}

func active(name string, listed bool) session.Snapshot {
	return session.Snapshot{
		State: session.Active, Now: today, Peer: phone, Phone: name, PhoneListed: listed,
		Since: time.Date(2026, 12, 24, 14, 32, 5, 0, time.UTC),
	}
}

func expectEnd(t *testing.T, screen, want string) {
	t.Helper()
	if !strings.HasSuffix(screen, want) {
		t.Errorf("screen does not end with:\n%s\ngot:\n%s", want, screen)
	}
}

// SPEC-011 AC-7: the Waiting screen numbers the authorized phones and says which keys remove them.
func TestWaitingScreenListsTheAuthorizedPhones(t *testing.T) {
	term := New(&output{}, Info{Fingerprint: "3F2A 91C0 7B4E"})

	expectEnd(t, term.render(twoPhones()), ""+
		"  PIN:       482 913      válido por 9:42      só para um aparelho novo\n"+
		"\n"+
		"  Aparelhos autorizados (entram sem PIN):\n"+
		"    1  Celular pessoal      usado hoje às 14:32\n"+
		"    2  Tablet da sala       usado em 12/12\n"+
		"\n"+
		"  Certificado: 3F2A 91C0 7B4E (para conferência)\n"+
		"\n"+
		"  1 a 2   remover um aparelho\n"+
		"  Ctrl+C  sair\n")

	// "Today" is the day of the calendar the computer shows, and a long name keeps the dates aligned.
	brasilia := time.FixedZone("BRT", -3*60*60)
	s := waiting(
		listedPhone(1, "Celular de trabalho da Maria", time.Date(2026, 12, 24, 2, 50, 0, 0, time.UTC)),
		listedPhone(2, "Tablet", time.Date(2026, 12, 24, 3, 5, 0, 0, time.UTC)))
	s.Now = time.Date(2026, 12, 24, 0, 10, 0, 0, brasilia)
	screen := term.render(s)
	for _, want := range []string{
		"    1  Celular de trabalho da Maria  usado em 23/12\n",
		"    2  Tablet                        usado hoje às 00:05\n",
	} {
		if !strings.Contains(screen, want) {
			t.Errorf("screen lacks %q:\n%s", want, screen)
		}
	}

	expectEnd(t, term.render(waiting(listedPhone(1, "Tablet", today))),
		"\n  1       remover um aparelho\n  Ctrl+C  sair\n")
}

// SPEC-011 AC-2: without phones there is nothing to remove, and with a PIN in every session no list is shown.
func TestWaitingScreenWithoutPhonesAndWithoutAList(t *testing.T) {
	term := New(&output{}, Info{Fingerprint: "3F2A"})

	expectEnd(t, term.render(waiting()), ""+
		"  PIN:       482 913      válido por 9:42      só para um aparelho novo\n"+
		"\n"+
		"  Aparelhos autorizados: nenhum ainda.\n"+
		"\n"+
		"  Certificado: 3F2A (para conferência)\n"+
		"\n"+
		"  Ctrl+C  sair\n")

	s := waiting()
	s.List = nil
	expectEnd(t, term.render(s), ""+
		"  PIN:       482 913      válido por 9:42\n"+
		"\n"+
		"  Certificado: 3F2A (para conferência)\n"+
		"\n"+
		"  Ctrl+C  sair\n")
}

// SPEC-011 AC-7: an active session names its phone; X is offered only for an authorized one.
func TestActiveScreenNamesThePhone(t *testing.T) {
	term := New(&output{}, Info{Video: func() string { return "JPEG 1920×1080" }})

	want := "" +
		"Lazy Remote — sessão ativa com Celular pessoal (192.168.0.23)\n" +
		"\n" +
		"  Desde 14:32. Vídeo: JPEG 1920×1080.\n" +
		"\n" +
		"  R  encerrar a sessão agora (o aparelho pode voltar sem PIN)\n" +
		"  X  encerrar e remover o aparelho (para voltar, só com um PIN)\n" +
		"  Ctrl+C  sair (encerra a sessão)\n"
	if got := term.render(active("Celular pessoal", true)); got != want {
		t.Errorf("screen of an authorized phone:\n%s\nwant:\n%s", got, want)
	}

	want = "" +
		"Lazy Remote — sessão ativa com Celular pessoal (192.168.0.23)\n" +
		"\n" +
		"  Desde 14:32. Vídeo: JPEG 1920×1080.\n" +
		"\n" +
		"  R  encerrar a sessão agora\n" +
		"  Ctrl+C  sair (encerra a sessão)\n"
	if got := term.render(active("Celular pessoal", false)); got != want {
		t.Errorf("screen of a phone that is not authorized:\n%s\nwant:\n%s", got, want)
	}
}

// SPEC-011 AC-11: the terminal never receives a control or invisible character from the name of a phone, and a name
// with nothing to show has a text of its own.
func TestNamesCannotReachTheTerminal(t *testing.T) {
	const hostile = "\x1b[2J\rCelu\x07lar\u202e \u200bpes\nsoal\t\u009b\ufeff\u3164"

	for _, tc := range []struct{ name, shown string }{
		{hostile, "[2JCelular pessoal"},
		{"\x00\u200b \r\n", "Celular sem nome"},
		{"", "Celular sem nome"},
	} {
		term := New(&output{}, Info{})
		list := waiting(listedPhone(1, tc.name, today))
		list.List.Unsaved = []string{tc.name}
		term.draw(list)
		term.press('1', &keyLog{})
		full := active(tc.name, true)
		full.Unlisted = session.UnlistedFull
		unwritten := active(tc.name, false)
		unwritten.Unlisted = session.UnlistedUnsaved

		for _, screen := range []struct {
			text  string
			wants []string
		}{
			{term.render(list), []string{
				"    1  " + tc.shown, "Remover " + tc.shown + "?", tc.shown + " foi removido"}},
			{term.render(full), []string{"com " + tc.shown + " (", tc.shown + " entrou, mas não foi autorizado"}},
			{term.render(unwritten), []string{"com " + tc.shown + " (", tc.shown + " entrou, mas a autorização"}},
		} {
			for _, want := range screen.wants {
				if !strings.Contains(screen.text, want) {
					t.Errorf("name %q: screen lacks %q:\n%s", tc.name, want, screen.text)
				}
			}
			if i := strings.IndexFunc(screen.text, func(r rune) bool {
				return r != '\n' && (!unicode.IsGraphic(r) || unicode.In(r, unicode.Other_Default_Ignorable_Code_Point))
			}); i >= 0 {
				t.Errorf("name %q: a hidden character reaches the terminal at byte %d: %q", tc.name, i, screen.text)
			}
		}
	}
}

// SPEC-011 AC-9, AC-10, AC-17: what the user of the computer has to know is said above the screen, in the approved
// words.
func TestWarningsAboutTheListAndThePIN(t *testing.T) {
	unreadable := waiting()
	unreadable.List.Unreadable = true
	full := active("Celular pessoal", false)
	full.Unlisted = session.UnlistedFull
	unwritten := active("Celular pessoal", false)
	unwritten.Unlisted = session.UnlistedUnsaved
	dropped := session.Snapshot{State: session.AwaitingReconnect, Peer: phone, Phone: "Celular pessoal",
		Unlisted: session.UnlistedFull, ReconnectRemaining: 27 * time.Second}
	removed := twoPhones()
	removed.List.Unsaved = []string{"Celular antigo"}
	refusing := twoPhones()
	refusing.PINsRefusedUntil = time.Date(2026, 12, 24, 14, 37, 20, 0, time.UTC)

	const fullText = "Celular pessoal entrou, mas não foi autorizado: a lista já tem 9 aparelhos. " +
		"Remova um para abrir espaço."
	for name, tc := range map[string]struct {
		snap session.Snapshot
		want string
	}{
		"unreadable list": {unreadable, "Não foi possível ler os aparelhos autorizados em " +
			`C:\dados\authorized-phones.json. Todos vão precisar de um PIN. Para começar uma lista nova, apague o ` +
			"arquivo e abra o Lazy Remote de novo."},
		"full list":          {full, fullText},
		"full list, dropped": {dropped, fullText},
		"unwritten phone": {unwritten, "Celular pessoal entrou, mas a autorização não foi gravada. " +
			"Ele vai precisar de um PIN na próxima vez."},
		"unwritten removal": {removed, "Celular antigo foi removido, mas a mudança não foi gravada. Se o Lazy " +
			`Remote for reaberto, ele volta a entrar sem PIN. Para evitar, apague C:\dados\authorized-phones.json.`},
		"too many wrong PINs": {refusing, "Muitos PINs errados na rede. Novos PINs são recusados até 14:37. " +
			"Os aparelhos autorizados continuam entrando."},
	} {
		screen := New(&output{}, Info{}).render(tc.snap)
		if !strings.HasPrefix(screen, tc.want+"\n\n") {
			t.Errorf("%s: screen does not start with %q:\n%s", name, tc.want, screen)
		}
	}

	// Nobody starts a session without a PIN from a list that could not be read, so none is offered.
	screen := New(&output{}, Info{}).render(unreadable)
	for _, absent := range []string{"Aparelhos autorizados (", "nenhum ainda", "só para um aparelho novo", "remover"} {
		if strings.Contains(screen, absent) {
			t.Errorf("unreadable list: screen has %q:\n%s", absent, screen)
		}
	}
	quiet := New(&output{}, Info{}).render(twoPhones())
	if !strings.HasPrefix(quiet, "Lazy Remote — aguardando conexão\n") {
		t.Errorf("warnings without a reason:\n%s", quiet)
	}
}

// SPEC-011 AC-7: the number of a phone asks, S removes it, another key cancels and Enter is ignored; R and X act on
// the session.
func TestRemovalKeys(t *testing.T) {
	const question = "  Remover Tablet da sala? Para voltar, ele vai precisar de um PIN. S remove; outra tecla " +
		"cancela.\n  Ctrl+C  sair\n"
	term := New(&output{}, Info{})
	keys := &keyLog{}
	press := func(typed string) string {
		for _, key := range []byte(typed) {
			term.press(key, keys)
		}
		term.draw(twoPhones())
		return term.render(twoPhones())
	}
	term.draw(twoPhones())

	for _, cancel := range []string{"n", "x", "r", "1", "\x1b", " "} {
		expectEnd(t, press("2"), question)
		if screen := press(cancel); strings.Contains(screen, "Remover") {
			t.Errorf("%q did not cancel the question:\n%s", cancel, screen)
		}
	}
	press("s") // the question is closed
	if len(keys.calls) != 0 {
		t.Fatalf("cancelled questions acted: %v", keys.calls)
	}

	expectEnd(t, press("2\r\n"), question)
	press("s")
	press("1\rS")
	for _, unlisted := range []string{"3s", "9s", "0s"} {
		if screen := press(unlisted); strings.Contains(screen, "Remover") {
			t.Errorf("%q asked about a phone that is not listed:\n%s", unlisted, screen)
		}
	}
	press("xXrR")
	want := []string{"remove 2", "remove 1", "remove session", "remove session", "revoke", "revoke"}
	if !slices.Equal(keys.calls, want) {
		t.Fatalf("calls = %v, want %v", keys.calls, want)
	}
}

// SPEC-011 AC-7: a session that starts closes the question without removing, and an S given before the question
// closes still removes.
func TestSessionStartClosesTheRemovalQuestion(t *testing.T) {
	for name, start := range map[string]func(*Console){
		"told by the session": func(term *Console) { term.OnStateChange(active("Celular pessoal", true)) },
		"seen when drawing":   func(term *Console) { term.draw(active("Celular pessoal", true)) },
	} {
		term := New(&output{}, Info{})
		keys := &keyLog{}
		term.draw(twoPhones())
		term.press('1', keys)
		start(term)
		term.press('s', keys)
		term.press('1', keys) // no number is on the screen of a session
		term.press('s', keys)
		if len(keys.calls) != 0 {
			t.Errorf("%s: calls after the session started = %v", name, keys.calls)
		}
		term.press('x', keys)
		if want := []string{"remove session"}; !slices.Equal(keys.calls, want) {
			t.Errorf("%s: calls = %v, want %v", name, keys.calls, want)
		}
		if screen := term.render(twoPhones()); strings.Contains(screen, "Remover") {
			t.Errorf("%s: the question came back:\n%s", name, screen)
		}
	}

	// A change that is not the start of a session, such as wrong PINs, leaves the question open.
	term := New(&output{}, Info{})
	keys := &keyLog{}
	term.draw(twoPhones())
	term.press('1', keys)
	term.OnStateChange(twoPhones())
	term.draw(twoPhones())
	term.press('S', keys)
	if want := []string{"remove 1"}; !slices.Equal(keys.calls, want) {
		t.Errorf("calls = %v, want %v", keys.calls, want)
	}
}

// SPEC-011 AC-7: the keys remove phones from the running host, and the screen follows without any other event.
func TestKeysRemovePhonesOfTheHost(t *testing.T) {
	clk := fakes.NewFakeClock(time.Date(2026, 12, 24, 14, 32, 0, 0, time.UTC))
	pm, err := pairing.New(clk, &countingReader{})
	if err != nil {
		t.Fatalf("pairing.New: %v", err)
	}
	dir := t.TempDir()
	list, err := authorized.Open(dir)
	if err != nil {
		t.Fatalf("authorized.Open: %v", err)
	}
	for n, name := range []string{"Celular pessoal", "Tablet da sala"} {
		if err := list.Authorize(authorized.Key{byte(n + 1)}, name, clk.Now()); err != nil {
			t.Fatalf("Authorize: %v", err)
		}
	}
	out := &output{}
	term := New(out, Info{})
	sm, err := session.New(clk, pm, 30*time.Second, term, session.PINOnce(list))
	if err != nil {
		t.Fatalf("session.New: %v", err)
	}
	ctx, cancel := context.WithCancel(context.Background())
	drawn, read := make(chan struct{}), make(chan struct{})
	keys, keyboard := io.Pipe()
	go func() {
		defer close(drawn)
		term.Run(ctx, clk, sm.Snapshot)
	}()
	go func() {
		defer close(read)
		term.ReadCommands(keys, sm)
	}()
	defer func() {
		cancel()
		_ = keyboard.Close()
		<-drawn
		<-read
	}()
	typeKeys := func(typed string) {
		if _, err := io.WriteString(keyboard, typed); err != nil {
			t.Fatalf("typing %q: %v", typed, err)
		}
	}

	waitFor(t, out, "    1  Celular pessoal      usado hoje às 14:32")
	typeKeys("1")
	waitFor(t, out, "Remover Celular pessoal?")
	typeKeys("\r")
	typeKeys("s")
	waitFor(t, out, "    1  Tablet da sala       usado hoje às 14:32\n\n")
	typeKeys("1")
	waitFor(t, out, "Remover Tablet da sala?")
	typeKeys("n")
	waitFor(t, out, "  1       remover um aparelho")
	typeKeys("1S")
	waitFor(t, out, "Aparelhos autorizados: nenhum ainda.")

	reopened, err := authorized.Open(dir)
	if err != nil {
		t.Fatalf("authorized.Open: %v", err)
	}
	if phones := reopened.Phones(); len(phones) != 0 {
		t.Errorf("the removals were not written: %v", phones)
	}
}
