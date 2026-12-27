package window

import (
	"encoding/json"
	"errors"
	"net/netip"
	"strings"
	"testing"
	"time"
	"unicode/utf16"
	"unicode/utf8"

	"lazy-remote/host-windows/internal/authorized"
	"lazy-remote/host-windows/internal/present"
	"lazy-remote/host-windows/internal/session"
	"lazy-remote/host-windows/internal/video"
)

// SPEC-014 AC-1 and "Conectar um celular": the PIN as it is read, for how long it is good, each address as the phone
// takes it and the QR Code without margin, which holds only the addresses.
func TestWaitingShowsPINAddressesAndQR(t *testing.T) {
	h := running(t)

	view := h.view()
	waiting := view.Waiting
	if waiting == nil || view.Session != nil || view.Question != nil {
		t.Fatalf("view = %+v", view)
	}
	equal(t, "PIN", waiting.PIN, "482 913")
	equal(t, "note", waiting.PINNote, "Vale por 9:42")
	equalSlices(t, "addresses", waiting.Addresses,
		[]Address{{Text: "192.168.0.10:47321"}, {Text: "10.0.0.5:47321"}})
	matrix := present.QRMatrix("192.168.0.10/10.0.0.5:47321", false)
	if len(waiting.QR) != len(matrix) {
		t.Fatalf("QR has %d rows, want %d", len(waiting.QR), len(matrix))
	}
	for y, row := range waiting.QR {
		for x, module := range row {
			if (module == '1') != matrix[y][x] || (module != '0' && module != '1') {
				t.Fatalf("QR row %d, column %d = %q", y, x, module)
			}
		}
	}
	equal(t, "PIN every session", waiting.PINEverySession, true)
	equal(t, "note of the switch", waiting.PINEverySessionNote, "Nenhum aparelho entra sem PIN.")
	if waiting.Phones != nil || len(view.Banners) != 0 {
		t.Errorf("phones %v, banners %q", waiting.Phones, view.Banners)
	}
}

// SPEC-014 AC-1: a change of the network reaches the page as soon as it is told, without a new PIN; without a network
// there is no QR Code and no address, which the page tells.
func TestWaitingFollowsTheNetwork(t *testing.T) {
	h := running(t)

	h.c.SetAddresses([]netip.Addr{netip.MustParseAddr("172.16.0.2")})
	h.drain()
	equalSlices(t, "addresses", h.view().Waiting.Addresses, []Address{{Text: "172.16.0.2:47321"}})
	equal(t, "PIN", h.view().Waiting.PIN, "482 913")

	h.c.SetAddresses(nil)
	h.drain()
	view := h.view()
	if view.Waiting.QR != nil || len(view.Waiting.Addresses) != 0 {
		t.Errorf("without a network: %+v", view.Waiting)
	}
	equal(t, "PIN", view.Waiting.PIN, "482 913")
	encoded, err := json.Marshal(view)
	if err != nil {
		t.Fatal(err)
	}
	// The page reads lists, never null, except where null means something.
	for _, want := range []string{`"banners":[]`, `"addresses":[]`, `"qr":null`, `"phones":null`, `"session":null`,
		`"question":null`} {
		if !strings.Contains(string(encoded), want) {
			t.Errorf("view lacks %s: %s", want, encoded)
		}
	}
}

// SPEC-014 AC-1: with the window on the screen everything is computed again every second; minimized or closed, only
// when something changes.
func TestCountdownRunsOnlyWhileTheWindowIsSeen(t *testing.T) {
	h := running(t)
	countdown := func(left time.Duration) {
		h.sessions.mu.Lock()
		h.sessions.snap.PIN.Remaining = left
		h.sessions.mu.Unlock()
	}

	countdown(9*time.Minute + 41*time.Second)
	h.pass(time.Second)
	equal(t, "note", h.view().Waiting.PINNote, "Vale por 9:41")

	renders := len(h.shell.views)
	h.pass(time.Second)
	equal(t, "renders without a change", len(h.shell.views), renders)

	h.shell.userMinimizes()
	countdown(5 * time.Minute)
	h.pass(time.Second)
	equal(t, "renders while minimized", len(h.shell.views), renders)

	h.shell.userRestores()
	h.pass(time.Second)
	equal(t, "note after restoring", h.view().Waiting.PINNote, "Vale por 5:00")

	h.userCloses()
	countdown(time.Minute)
	h.pass(time.Second)
	equal(t, "renders while closed", len(h.shell.views), renders+1)
}

// SPEC-014 "Estados visíveis": with the PIN only once, the switch is off, the list is in the order of the host with the
// date of the last use, and the PIN is only for a new phone.
func TestWaitingListsTheAuthorizedPhones(t *testing.T) {
	h := running(t, withPhones(twoPhones()...))

	waiting := h.view().Waiting
	equal(t, "PIN every session", waiting.PINEverySession, false)
	equal(t, "note of the switch", waiting.PINEverySessionNote,
		"Cada aparelho usa o PIN uma vez e depois entra sem ele.")
	equal(t, "note of the PIN", waiting.PINNote, "Só para um aparelho novo. Vale por 9:42")
	equalSlices(t, "phones", waiting.Phones, []Phone{
		{ID: "01" + strings.Repeat("00", 31), Name: "Celular pessoal", LastUse: "Usado hoje às 14:32"},
		{ID: "02" + strings.Repeat("00", 31), Name: "Tablet da sala", LastUse: "Usado em 12/12"},
	})

	empty := running(t, withPhones()).view().Waiting
	if empty.Phones == nil || len(empty.Phones) != 0 {
		t.Errorf("an empty list is shown with nobody, got %#v", empty.Phones)
	}
	equal(t, "note of the PIN", empty.PINNote, "Só para um aparelho novo. Vale por 9:42")
}

// SPEC-014 AC-26: with a list that could not be read, the banner tells that everyone needs a PIN, and the window shows
// neither the list, nor the sentence of the switch, nor that the PIN is only for a new phone.
func TestUnreadableListPromisesNothing(t *testing.T) {
	h := running(t, withPhones(), func(h *harness, _ *Config) { h.sessions.snap.List.Unreadable = true })

	view := h.view()
	equalSlices(t, "banners", view.Banners, []string{
		`Não foi possível ler os aparelhos autorizados em C:\dados\authorized-phones.json. Todos vão precisar de um ` +
			"PIN. Para começar uma lista nova, apague o arquivo e abra o Lazy Remote de novo."})
	equal(t, "PIN every session", view.Waiting.PINEverySession, false)
	equal(t, "note of the switch", view.Waiting.PINEverySessionNote, "")
	equal(t, "note of the PIN", view.Waiting.PINNote, "Vale por 9:42")
	if view.Waiting.Phones != nil {
		t.Errorf("phones = %v", view.Waiting.Phones)
	}

	// The switch turned on ends the banner: nobody needs the list any more.
	h.send(Command{Name: CommandPINEverySession, On: true})
	equal(t, "banners after the switch", len(h.view().Banners), 0)
}

// SPEC-014 AC-26 and "Faixas de aviso": the banners come in the order of the table, several at the same time, and each
// goes when its reason does.
func TestBannersWhileWaiting(t *testing.T) {
	const (
		refused = "Muitos PINs errados na rede. Novos PINs são recusados até 14:37. " +
			"Os aparelhos autorizados continuam entrando."
		search = "A porta UDP 47321 está em uso por outro programa. Se o endereço mudar, " +
			"o celular não vai achar este computador sozinho."
		unsaved = "Celular antigo foi removido, mas a mudança não foi gravada. Se o Lazy Remote for reaberto, ele " +
			`volta a entrar sem PIN. Para evitar, apague C:\dados\authorized-phones.json.`
		notSaved = "Não foi possível salvar a escolha. Ela vale até o Lazy Remote ser fechado."
		startup  = "Não foi possível mudar o início com o Windows."
	)
	logged(t)
	h := running(t, withPhones(), func(h *harness, c *Config) { c.SearchUnavailable = true })
	equalSlices(t, "banners", h.view().Banners, []string{search})

	h.sessions.set(func(s *session.Snapshot) {
		s.PINsRefusedUntil = start.Add(5 * time.Minute)
		s.List.Unsaved = []string{"Celular antigo"}
	})
	h.drain()
	h.settings.saveErr = errors.New("disk full")
	h.startup.setErr = errors.New("access denied")
	h.send(Command{Name: CommandKeepAwake, On: false})
	h.send(Command{Name: CommandStartWithWindows, On: true})
	equalSlices(t, "banners", h.view().Banners, []string{refused, search, unsaved, notSaved, startup})
	equal(t, "switch after Windows refused", h.view().Waiting.StartWithWindows, false)

	// The same action working takes its banner away.
	h.settings.saveErr = nil
	h.send(Command{Name: CommandKeepAwake, On: true})
	equalSlices(t, "banners", h.view().Banners, []string{refused, search, unsaved, startup})
	h.startup.setErr = nil
	h.send(Command{Name: CommandStartWithWindows, On: true})
	equalSlices(t, "banners", h.view().Banners, []string{refused, search, unsaved})

	h.sessions.set(func(s *session.Snapshot) { s.PINsRefusedUntil, s.List.Unsaved = time.Time{}, nil })
	h.drain()
	equalSlices(t, "banners", h.view().Banners, []string{search})

	// Closing the window also takes away the failures to choose.
	h.settings.saveErr, h.startup.setErr = errors.New("disk full"), errors.New("access denied")
	h.send(Command{Name: CommandKeepAwake, On: false})
	h.send(Command{Name: CommandStartWithWindows, On: false})
	equalSlices(t, "banners", h.view().Banners, []string{search, notSaved, startup})
	h.userCloses()
	h.open()
	equalSlices(t, "banners after closing", h.view().Banners, []string{search})
}

// SPEC-014 AC-26 and "Faixas de aviso": what only a session has is only shown during it, also in the order of the
// table.
func TestBannersDuringASession(t *testing.T) {
	const (
		full = "Celular pessoal entrou, mas não foi autorizado: a lista já tem 9 aparelhos. " +
			"Remova um para abrir espaço."
		unwritten = "Celular pessoal entrou, mas a autorização não foi gravada. Ele vai precisar de um PIN na " +
			"próxima vez."
		unsaved = "Celular antigo foi removido, mas a mudança não foi gravada. Se o Lazy Remote for reaberto, ele " +
			`volta a entrar sem PIN. Para evitar, apague C:\dados\authorized-phones.json.`
		compatible = "Captura em modo compatível (mais lento)."
		failing    = "Não foi possível capturar a tela deste computador."
	)
	h := running(t, withPhones(), func(h *harness, c *Config) { c.SearchUnavailable = true })
	h.c.SetCompatibleCapture(true)
	h.drain()
	equal(t, "banners without a session", len(h.view().Banners), 1) // only the one of the search

	h.sessions.connect("Celular pessoal", false)
	h.drain()
	h.sessions.set(func(s *session.Snapshot) {
		s.Unlisted = session.UnlistedFull
		s.List = &session.ListView{Path: h.store.Path(), Unsaved: []string{"Celular antigo"}}
	})
	h.drain()
	equalSlices(t, "banners", h.view().Banners, []string{full, unsaved, compatible})

	h.c.SetViewing(1, video.Viewing{Monitors: 2, Failing: true})
	h.drain()
	equalSlices(t, "banners", h.view().Banners, []string{full, unsaved, failing})

	h.c.SetViewing(1, video.Viewing{Monitors: 2})
	h.sessions.set(func(s *session.Snapshot) { s.Unlisted = session.UnlistedUnsaved })
	h.drain()
	equalSlices(t, "banners", h.view().Banners, []string{unwritten, unsaved, compatible})

	h.c.SetCompatibleCapture(false)
	h.drain()
	equalSlices(t, "banners once capture is back", h.view().Banners, []string{unwritten, unsaved})

	// The removal that was not written is told in every state, until a write of the list works. The waiting window has
	// no capture banner, and what failed in one session is not told in the next one.
	h.c.SetViewing(1, video.Viewing{Failing: true})
	h.c.SetCompatibleCapture(true)
	h.sessions.end()
	h.drain()
	equalSlices(t, "banners after the session", h.view().Banners[1:], []string{unsaved})
	h.sessions.set(func(s *session.Snapshot) { s.List = &session.ListView{Path: h.store.Path()} })
	h.drain()
	equal(t, "banners once the list is written", len(h.view().Banners), 1)
	h.sessions.connect("Celular pessoal", false)
	h.drain()
	equalSlices(t, "banners of the next session", h.view().Banners, []string{compatible})
}

// SPEC-014 AC-12: the window of a session names the phone, says since when and what it sees, also after it changes, and
// shows neither PIN, QR Code, list nor options.
func TestSessionViewFollowsWhatThePhoneSees(t *testing.T) {
	h := running(t, withPhones(twoPhones()...))
	h.sessions.connect("Celular pessoal", true)
	h.drain()

	view := h.view()
	if view.Waiting != nil || view.Question != nil || view.Session == nil {
		t.Fatalf("view = %+v", view)
	}
	equal(t, "ID", view.Session.ID, "1")
	equal(t, "title", view.Session.Title, "Celular pessoal está controlando este computador")
	equal(t, "listed", view.Session.Listed, true)

	for _, tc := range []struct {
		viewing video.Viewing
		detail  string
	}{
		{video.Viewing{Monitors: 2}, "Desde 14:32, vendo todas as telas."},
		{video.Viewing{Monitors: 2, Source: 1}, "Desde 14:32, vendo a Tela 1."},
		{video.Viewing{Monitors: 3, Source: 3}, "Desde 14:32, vendo a Tela 3."},
		{video.Viewing{Monitors: 2, Source: 1, Paused: true}, "Desde 14:32, com o vídeo pausado."},
		{video.Viewing{Monitors: 1}, "Desde 14:32."},
		{video.Viewing{Monitors: 1, Paused: true}, "Desde 14:32, com o vídeo pausado."},
		{video.Viewing{}, "Desde 14:32."},
	} {
		h.c.SetViewing(1, tc.viewing)
		h.drain()
		equal(t, "detail of "+tc.detail, h.view().Session.Detail, tc.detail)
	}
}

// SPEC-014 AC-12 and AC-26: what the phone of one session sees is not shown in the next, not even when it is told after
// the next one started, and what arrives after the start of the new one is not lost, even when the window saw the
// session before its start arrived.
func TestViewingBelongsToItsSession(t *testing.T) {
	h := running(t)
	h.sessions.connect("Celular pessoal", false)
	h.c.SetViewing(1, video.Viewing{Monitors: 2, Paused: true, Failing: true})
	h.drain()
	equal(t, "detail", h.view().Session.Detail, "Desde 14:32, com o vídeo pausado.")

	// A new session takes the place of the other without the host ever waiting, and the connection before it takes a
	// moment to end.
	h.sessions.connect("Celular pessoal", false)
	h.drain()
	equal(t, "detail of the next session", h.view().Session.Detail, "Desde 14:32.")
	equal(t, "banners of the next session", len(h.view().Banners), 0)
	h.c.SetViewing(1, video.Viewing{Monitors: 2, Source: 1, Failing: true})
	h.drain()
	equal(t, "detail after the one before spoke", h.view().Session.Detail, "Desde 14:32.")
	equal(t, "banners after the one before spoke", len(h.view().Banners), 0)
	h.c.SetViewing(2, video.Viewing{Monitors: 2})
	h.drain()
	equal(t, "detail", h.view().Session.Detail, "Desde 14:32, vendo todas as telas.")

	h.sessions.connect("Celular pessoal", false)
	h.c.SetViewing(3, video.Viewing{Monitors: 2, Source: 2})
	h.c.tick()
	equal(t, "detail before the start arrives", h.view().Session.Detail, "Desde 14:32.")
	h.drain()
	equal(t, "detail", h.view().Session.Detail, "Desde 14:32, vendo a Tela 2.")

	// Coming back after a drop is the same session.
	h.sessions.drop()
	h.sessions.resume()
	h.drain()
	equal(t, "detail after a drop", h.view().Session.Detail, "Desde 14:32, vendo a Tela 2.")
}

// SPEC-014 AC-14 and "Estados visíveis": while the host waits for the phone, the window counts the time left.
func TestAwaitingReconnectCountsDown(t *testing.T) {
	h := running(t)
	h.sessions.connect("Celular pessoal", false)
	h.drain()
	h.sessions.drop()
	h.drain()

	view := h.view().Session
	equal(t, "title", view.Title, "A conexão com Celular pessoal caiu")
	equal(t, "detail", view.Detail, "Esperando ele voltar. A sessão termina sozinha em 0:27.")
	equal(t, "ID", view.ID, "1")
	equal(t, "listed", view.Listed, false)

	h.sessions.mu.Lock()
	h.sessions.snap.ReconnectRemaining = 26 * time.Second
	h.sessions.mu.Unlock()
	h.pass(time.Second)
	equal(t, "detail", h.view().Session.Detail, "Esperando ele voltar. A sessão termina sozinha em 0:26.")
}

// SPEC-014 AC-15: the icon, its text and the first line of the menu tell the same state, and the dot marks a session,
// active or waiting for the phone. The icon is only set when it changes.
func TestTrayTellsTheState(t *testing.T) {
	h := running(t)
	ready := Tray{Text: "Lazy Remote: pronto para conectar", Status: "Pronto para conectar"}
	equal(t, "tray", h.tray(), ready)

	h.sessions.connect("Celular pessoal", false)
	h.drain()
	equal(t, "tray", h.tray(), Tray{Dot: true, CanEnd: true,
		Text:   "Lazy Remote: Celular pessoal conectado desde 14:32",
		Status: "Celular pessoal conectado desde 14:32"})

	h.sessions.drop()
	h.drain()
	equal(t, "tray", h.tray(), Tray{Dot: true, CanEnd: true,
		Text: "Lazy Remote: esperando Celular pessoal voltar", Status: "Esperando Celular pessoal voltar"})

	h.sessions.end()
	h.drain()
	equal(t, "tray", h.tray(), ready)
	equal(t, "times set", len(h.shell.trays), 4)

	h.pass(time.Second)
	equal(t, "times set after a tick", len(h.shell.trays), 4)
}

// SPEC-014 AC-17: a name with characters that mean something elsewhere, or as long as the protocol takes, is the same
// in every place; the name is only cut where Windows would not take the whole text.
func TestNamesAreTheSameEverywhere(t *testing.T) {
	for _, name := range []string{`A&B <b> "C"`, strings.Repeat("n", 64)} {
		h := running(t, withPhones(phone(1, name, start)))
		equal(t, "name in the list", h.view().Waiting.Phones[0].Name, name)
		h.send(Command{Name: CommandAskRemove, Value: h.view().Waiting.Phones[0].ID})
		equal(t, "name in the question", h.view().Question.Title, "Remover "+name+"?")

		h.sessions.connect(name, true)
		h.drain()
		equal(t, "name in the window", h.view().Session.Title, name+" está controlando este computador")
		equal(t, "name over the icon", h.tray().Text, "Lazy Remote: "+name+" conectado desde 14:32")
		equal(t, "name in the menu", h.tray().Status, name+" conectado desde 14:32")
		equal(t, "name in the notice", h.notices()[0].Title, name+" conectou")
		h.c.QuitRequested()
		h.drain()
		if text := h.view().Question.Text; !strings.HasPrefix(text, name+" está controlando") {
			t.Errorf("name in the question about quitting: %q", text)
		}
	}
}

// SPEC-014 AC-17: a text longer than Windows takes is cut with an ellipsis, without splitting a character, and the
// window keeps the whole name.
func TestLongNameIsCutWhereWindowsNeedsIt(t *testing.T) {
	name := strings.Repeat("😀é", 60)
	h := running(t)
	h.sessions.connect(name, false)
	h.drain()

	equal(t, "name in the window", h.view().Session.Title, name+" está controlando este computador")
	tray := h.tray()
	for what, text := range map[string]string{"icon": tray.Text, "menu": tray.Status} {
		length := len(utf16.Encode([]rune(text)))
		if length > maxText || length < maxText-2 || !utf8.ValidString(text) || !strings.Contains(text, "…") ||
			!strings.HasSuffix(text, "conectado desde 14:32") {
			t.Errorf("%s: %d units: %q", what, length, text)
		}
	}
	h.sessions.drop()
	h.drain()
	if text := h.tray().Text; len(utf16.Encode([]rune(text))) > maxText || !strings.HasSuffix(text, "… voltar") {
		t.Errorf("waiting for the phone: %q", text)
	}

	long := strings.Repeat("x", 200)
	h.sessions.end()
	h.sessions.connect(long, false)
	h.drain()
	title := h.notices()[1].Title
	if len(utf16.Encode([]rune(title))) != maxText || !strings.HasSuffix(title, "x… conectou") {
		t.Errorf("notice: %q", title)
	}
}

// SPEC-014 AC-17 and "Casos-limite": only the notice loses the emojis, also in a name made only of them.
func TestOnlyTheNoticeLosesTheEmojis(t *testing.T) {
	for _, tc := range []struct{ name, notice string }{
		{"Celular 😀 da Ana", "Celular da Ana conectou"},
		{"😀🎉", "Celular sem nome conectou"},
	} {
		h := running(t)
		h.sessions.connect(tc.name, false)
		h.drain()
		equal(t, "notice", h.notices()[0].Title, tc.notice)
		equal(t, "window", h.view().Session.Title, tc.name+" está controlando este computador")
		equal(t, "menu", h.tray().Status, tc.name+" conectado desde 14:32")
	}
}

// SPEC-014 "Casos-limite": a phone without a name is told the same way everywhere.
func TestPhoneWithoutAName(t *testing.T) {
	h := running(t, withPhones(phone(1, "", start)))
	equal(t, "list", h.view().Waiting.Phones[0].Name, "Celular sem nome")
	h.sessions.connect("", false)
	h.drain()
	equal(t, "title", h.view().Session.Title, "Celular sem nome está controlando este computador")
	equal(t, "menu", h.tray().Status, "Celular sem nome conectado desde 14:32")
	equal(t, "notice", h.notices()[0].Title, "Celular sem nome conectou")
}

// SPEC-014 AC-19: the PIN is only in the view: not in the log, over the icon, in the menu or in a notice, also while
// things fail.
func TestPINIsOnlyInTheView(t *testing.T) {
	log := logged(t)
	h := running(t)
	h.settings.saveErr, h.settings.rememberErr = errors.New("disk full"), errors.New("disk full")
	h.startup.setErr, h.startup.readErr = errors.New("access denied"), errors.New("access denied")
	h.awake.err, h.shell.copyErr = errors.New("refused"), errors.New("clipboard busy")
	h.send(Command{Name: CommandCopyAddress, Value: "192.168.0.10:47321"})
	h.send(Command{Name: CommandStartWithWindows, On: true})
	h.send(Command{Name: CommandNotifyConnection, On: false})
	h.send(Command{Name: CommandNotifyConnection, On: true})
	for _, message := range []string{
		`{"command":"482913"}`, `{"482913":1}`, `482913`, `{"command":"fit","value":"482 913"}`,
	} {
		h.c.PageMessage(message)
	}
	h.drain()
	h.userCloses()
	h.sessions.connect("Celular pessoal", false)
	h.drain()
	h.c.QuitRequested()
	h.drain()

	said := log.String()
	for _, notice := range h.notices() {
		said += notice.Title + notice.Text + notice.Ref
	}
	for _, tray := range h.shell.trays {
		said += tray.Text + tray.Status
	}
	for _, digits := range []string{"482913", "482 913"} {
		if strings.Contains(said, digits) {
			t.Errorf("the PIN is said outside the view:\n%s", said)
		}
	}
	for _, expected := range []string{"not saved", "start with Windows", "not copied", "may sleep", "ignored a message",
		"close notice"} {
		if !strings.Contains(log.String(), expected) {
			t.Errorf("the log lacks %q, so this test saw less than it should:\n%s", expected, log)
		}
	}
}

// SPEC-011 AC-7: the list keeps the order of the host even when the newest phone was used before the others.
func TestListKeepsTheOrderOfTheHost(t *testing.T) {
	phones := []authorized.Phone{phone(3, "Terceiro", start.Add(-time.Hour)), phone(1, "Primeiro", start)}
	h := running(t, withPhones(phones...))
	listed := h.view().Waiting.Phones
	equal(t, "first", listed[0].Name, "Terceiro")
	equal(t, "second", listed[1].Name, "Primeiro")
}

// Each CommandReady is answered with a Render, also when nothing changed: the page that sends it has nothing drawn.
func TestEveryReadyGetsTheView(t *testing.T) {
	h := running(t)
	renders := len(h.shell.views)
	h.ready()
	equal(t, "renders", len(h.shell.views), renders+1)

	h.userCloses()
	h.c.OpenRequested()
	h.drain()
	equal(t, "renders before the new page is ready", len(h.shell.views), renders+1)
	h.ready()
	equal(t, "renders", len(h.shell.views), renders+2)
}
