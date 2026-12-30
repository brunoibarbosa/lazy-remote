package window

import (
	"errors"
	"strings"
	"testing"
	"time"

	"lazy-remote/host-windows/internal/authorized"
	"lazy-remote/host-windows/internal/session"
	"lazy-remote/host-windows/internal/settings"
)

// SPEC-014 AC-3: a second start of the program only brings the window of the first one to the front.
func TestSecondStartOnlyShowsTheWindow(t *testing.T) {
	h := running(t)
	h.fit(500)
	arranges, views := len(h.shell.arranges), len(h.shell.views)

	h.shell.userMinimizes()
	h.c.OpenRequested()
	h.drain()

	equal(t, "windows opened", len(h.shell.opens), 2)
	if _, visibility := h.shell.Place(); visibility != Shown {
		t.Errorf("visibility = %v", visibility)
	}
	equal(t, "arranges", len(h.shell.arranges), arranges)
	equal(t, "renders", len(h.shell.views), views)
	if len(h.settings.saved)+len(h.sessions.made())+h.shell.closes != 0 {
		t.Errorf("saved %v, calls %v, closes %d", h.settings.saved, h.sessions.made(), h.shell.closes)
	}
}

// SPEC-014 "Abrir e fechar" and -tray: hidden, the program starts with the icon only; the window opens when asked for,
// and reads what Windows says about starting the program then.
func TestHiddenStartShowsOnlyTheIcon(t *testing.T) {
	h := newHarness(t, func(_ *harness, c *Config) { c.Hidden = true })
	h.c.start(h.sessions)
	h.drain()
	equal(t, "windows opened", len(h.shell.opens), 0)
	equal(t, "icon", h.tray().Text, "Lazy Remote: pronto para conectar")
	equal(t, "start with Windows read", h.startup.reads, 0)

	h.startup.on = true
	h.open()
	equal(t, "windows opened", len(h.shell.opens), 1)
	equal(t, "start with Windows", h.view().Waiting.StartWithWindows, true)

	// The window reads it again each time it opens.
	h.userCloses()
	h.startup.on = false
	h.open()
	equal(t, "start with Windows", h.view().Waiting.StartWithWindows, false)
}

// SPEC-014 AC-4 and "Aviso da primeira vez": closing keeps the program and the session, and the notice that tells it
// comes once in the life of the program, also after it is opened again.
func TestClosingTheWindowKeepsTheProgram(t *testing.T) {
	h := running(t)
	h.userCloses()
	equal(t, "quits", h.shell.quit, 0)
	want := Notice{Ref: "run1-closed", Title: "O Lazy Remote continua aberto",
		Text: "Ele fica ao lado do relógio, às vezes dentro da setinha. Para fechar de vez, clique no ícone com o " +
			"botão direito e escolha Sair."}
	notices := h.notices()
	equal(t, "notices", len(notices), 1)
	if notices[0].Ref != want.Ref || notices[0].Title != want.Title || notices[0].Text != want.Text ||
		len(notices[0].Buttons) != 0 {
		t.Errorf("notice = %+v", notices[0])
	}
	equal(t, "remembered", len(h.settings.remembered), 1)
	equal(t, "noted", h.settings.remembered[0].CloseNoticeShown, true)
	equal(t, "options remembered as they were", h.settings.remembered[0].KeepAwake, true)
	equal(t, "saves", len(h.settings.saved), 0)

	h.open()
	h.userCloses()
	equal(t, "notices after closing again", len(h.notices()), 1)

	reopened := running(t, func(_ *harness, c *Config) { c.Initial.CloseNoticeShown = true })
	reopened.userCloses()
	equal(t, "notices of the next run", len(reopened.notices()), 0)

	// The session goes on with the window closed, and the icon tells.
	h.sessions.connect("Celular pessoal", false)
	h.drain()
	h.userCloses()
	equalSlices(t, "calls to the host", h.sessions.made(), nil)
	equal(t, "icon", h.tray().Dot, true)
}

// SPEC-014 AC-5: without a session, quitting is at once; during one, the window asks first, and cancelling leaves it as
// it was.
func TestQuitAsksOnlyDuringASession(t *testing.T) {
	h := running(t)
	h.c.QuitRequested()
	h.drain()
	equal(t, "quits", h.shell.quit, 1)

	for _, tc := range []struct {
		name   string
		before func(h *harness)
		check  func(t *testing.T, h *harness)
	}{
		{"with the window shown", func(*harness) {}, func(t *testing.T, h *harness) {
			equal(t, "closes", h.shell.closes, 0)
			equal(t, "minimizes", h.shell.minimizes, 0)
			equal(t, "back to the session", h.view().Session != nil, true)
		}},
		{"with the window minimized", func(h *harness) { h.shell.userMinimizes() }, func(t *testing.T, h *harness) {
			equal(t, "minimizes", h.shell.minimizes, 1)
			if _, visibility := h.shell.Place(); visibility != Minimized {
				t.Errorf("visibility = %v", visibility)
			}
		}},
		{"with the window closed", func(h *harness) { h.userCloses() }, func(t *testing.T, h *harness) {
			equal(t, "closes", h.shell.closes, 1)
			if _, visibility := h.shell.Place(); visibility != Gone {
				t.Errorf("visibility = %v", visibility)
			}
		}},
	} {
		t.Run(tc.name, func(t *testing.T) {
			h := running(t)
			h.sessions.connect("Celular pessoal", false)
			h.drain()
			tc.before(h)
			_, was := h.shell.Place()
			h.c.QuitRequested()
			h.drain()
			if was == Gone {
				h.ready()
			}

			equal(t, "quits", h.shell.quit, 0)
			if _, visibility := h.shell.Place(); visibility != Shown {
				t.Fatalf("visibility = %v", visibility)
			}
			view := h.view()
			if view.Waiting != nil || view.Session != nil || view.Question == nil {
				t.Fatalf("view = %+v", view)
			}
			equal(t, "question", *view.Question, Question{Kind: QuestionQuit, ID: view.Question.ID,
				Title: "Sair do Lazy Remote?",
				Text: "Celular pessoal está controlando este computador. Sair encerra a sessão, e nenhum celular " +
					"conecta até o programa ser aberto de novo.",
				Confirm: "Encerrar e sair"})

			// Asking again keeps the question and how the window was before the first time.
			h.c.QuitRequested()
			h.drain()
			equal(t, "the same question", h.view().Question.ID, view.Question.ID)

			h.send(Command{Name: CommandConfirm, Value: "another"})
			h.send(Command{Name: CommandCancel, Value: "another"})
			equal(t, "quits", h.shell.quit, 0)
			h.send(Command{Name: CommandCancel, Value: view.Question.ID})
			tc.check(t, h)
			equalSlices(t, "calls to the host", h.sessions.made(), nil)

			// The confirmation of a question that was cancelled quits nothing.
			h.send(Command{Name: CommandConfirm, Value: view.Question.ID})
			equal(t, "quits", h.shell.quit, 0)
		})
	}
}

// SPEC-014 AC-5: in AwaitingReconnect the question says so; it follows a session that drops or comes back, and the end
// of the session or closing the window cancels it.
func TestQuitQuestionFollowsTheSession(t *testing.T) {
	const (
		waitingFor = "O Lazy Remote está esperando Celular pessoal voltar. "
		control    = "Celular pessoal está controlando este computador. "
		rest       = "Sair encerra a sessão, e nenhum celular conecta até o programa ser aberto de novo."
	)
	h := running(t)
	h.sessions.connect("Celular pessoal", false)
	h.sessions.drop()
	h.drain()
	h.c.QuitRequested()
	h.drain()
	equal(t, "text", h.view().Question.Text, waitingFor+rest)
	id := h.view().Question.ID
	h.sessions.resume()
	h.drain()
	equal(t, "text once back", h.view().Question.Text, control+rest)
	equal(t, "the same question", h.view().Question.ID, id)
	h.sessions.drop()
	h.drain()
	equal(t, "text after a drop", h.view().Question.Text, waitingFor+rest)

	h.sessions.end()
	h.drain()
	if view := h.view(); view.Question != nil || view.Waiting == nil {
		t.Errorf("after the end: %+v", view)
	}
	h.send(Command{Name: CommandConfirm, Value: id})
	equal(t, "quits", h.shell.quit, 0)

	// Another session is not the one the question was about, even if Run saw no gap between them.
	h.sessions.connect("Celular pessoal", false)
	h.drain()
	h.c.QuitRequested()
	h.drain()
	id = h.view().Question.ID
	h.sessions.end()
	h.sessions.connect("Tablet da sala", false)
	h.drain()
	if view := h.view(); view.Question != nil || view.Session == nil {
		t.Errorf("after another session: %+v", view)
	}

	h.c.QuitRequested()
	h.drain()
	if h.view().Question.ID == id {
		t.Error("the new question has the ID of the old one")
	}
	id = h.view().Question.ID
	h.userCloses()
	h.open()
	if h.view().Question != nil {
		t.Error("closing the window did not cancel the question")
	}
	h.send(Command{Name: CommandConfirm, Value: id})
	equal(t, "quits", h.shell.quit, 0)
}

// SPEC-014 AC-5: confirming quits, and nothing else changes on the way out.
func TestConfirmingQuits(t *testing.T) {
	h := running(t)
	h.sessions.connect("Celular pessoal", false)
	h.drain()
	h.c.QuitRequested()
	h.drain()
	id := h.view().Question.ID
	views, arranges := len(h.shell.views), len(h.shell.arranges)

	h.send(Command{Name: CommandConfirm, Value: id})
	equal(t, "quits", h.shell.quit, 1)
	// The host stops without telling the observer, and a tick must not turn the window back into the one that waits.
	h.sessions.mu.Lock()
	h.sessions.snap = session.Snapshot{State: session.Waiting}
	h.sessions.mu.Unlock()
	h.pass(time.Second)
	equal(t, "renders", len(h.shell.views), views)
	equal(t, "arranges", len(h.shell.arranges), arranges)
	equalSlices(t, "calls to the host", h.sessions.made(), nil)
}

// SPEC-014 AC-11: only a phone that is on the list shown is removed, and only once confirmed.
func TestRemovingAPhoneAsksFirst(t *testing.T) {
	h := running(t, withPhones(twoPhones()...))
	id := h.view().Waiting.Phones[1].ID

	h.send(Command{Name: CommandAskRemove, Value: "03" + id[2:]})
	if h.view().Question != nil {
		t.Fatal("asked about a phone that is not listed")
	}
	h.send(Command{Name: CommandAskRemove, Value: id})
	view := h.view()
	if view.Waiting == nil || view.Question == nil {
		t.Fatalf("view = %+v", view)
	}
	equal(t, "question", *view.Question, Question{Kind: QuestionRemove, ID: view.Question.ID,
		Title: "Remover Tablet da sala?", Text: "Para voltar, ele vai precisar de um PIN.", Confirm: "Remover"})

	h.send(Command{Name: CommandCancel, Value: view.Question.ID})
	if h.view().Question != nil {
		t.Error("the question stayed")
	}
	h.send(Command{Name: CommandConfirm, Value: view.Question.ID})
	equalSlices(t, "calls", h.sessions.made(), nil)

	h.send(Command{Name: CommandAskRemove, Value: id})
	h.send(Command{Name: CommandConfirm, Value: h.view().Question.ID})
	equalSlices(t, "calls", h.sessions.made(), []string{"remove 2"})
	view = h.view()
	if view.Question != nil || len(view.Waiting.Phones) != 1 {
		t.Errorf("after removing: %+v", view)
	}
}

// SPEC-014 AC-11: a session that starts closes the question without removing, also one that ends before Run looks; so
// do closing the window and a list that is no longer shown.
func TestQuestionAboutRemovalClosesByItself(t *testing.T) {
	ask := func(h *harness) string {
		h.send(Command{Name: CommandAskRemove, Value: h.view().Waiting.Phones[0].ID})
		return h.view().Question.ID
	}
	for name, close := range map[string]func(h *harness){
		"a session starts": func(h *harness) { h.sessions.connect("Tablet da sala", true) },
		"a session starts and ends before Run looks": func(h *harness) {
			h.sessions.connect("Tablet da sala", true)
			h.sessions.end()
		},
		"the window closes": func(h *harness) {
			h.userCloses()
			h.open()
		},
		"the list is no longer shown": func(h *harness) { h.sessions.RequirePINAlways() },
	} {
		h := running(t, withPhones(twoPhones()...))
		id := ask(h)
		close(h)
		h.drain()
		h.send(Command{Name: CommandConfirm, Value: id})
		for _, call := range h.sessions.made() {
			if strings.HasPrefix(call, "remove") {
				t.Errorf("%s: %v", name, h.sessions.made())
			}
		}
		if view := h.view(); view.Question != nil {
			t.Errorf("%s: the question stayed: %+v", name, view)
		}
	}
}

// SPEC-014 AC-7: each option takes effect when it changes and is saved, with the others as they are.
func TestOptionsTakeEffectAndAreSaved(t *testing.T) {
	h := running(t)
	h.send(Command{Name: CommandNotifyConnection, On: false})
	h.send(Command{Name: CommandKeepAwake, On: false})
	equalSlices(t, "saved", h.settings.saved, []settings.Settings{
		{PINEverySession: true, KeepAwake: true}, {PINEverySession: true}})
	equal(t, "notify on the page", h.view().Waiting.NotifyConnection, false)
	equal(t, "keep awake on the page", h.view().Waiting.KeepAwake, false)

	// Asking for what already is changes nothing.
	h.send(Command{Name: CommandKeepAwake, On: false})
	h.send(Command{Name: CommandPINEverySession, On: true})
	equal(t, "saves", len(h.settings.saved), 2)
	equalSlices(t, "calls", h.sessions.made(), nil)

	// The list is read again when the switch is turned off.
	h.store.phones = twoPhones()
	h.send(Command{Name: CommandPINEverySession, On: false})
	equalSlices(t, "calls", h.sessions.made(), []string{"require PIN once"})
	equal(t, "saved", h.settings.saved[2], settings.Settings{})
	equal(t, "phones on the page", len(h.view().Waiting.Phones), 2)
	h.send(Command{Name: CommandPINEverySession, On: true})
	equalSlices(t, "calls", h.sessions.made(), []string{"require PIN once", "require PIN always"})
	equal(t, "saved", h.settings.saved[3], settings.Settings{PINEverySession: true})
	if h.view().Waiting.Phones != nil {
		t.Error("the list stayed")
	}

	// The host refuses when a session has just started: nothing changes, and nothing is saved.
	h.sessions.refuse = true
	h.send(Command{Name: CommandPINEverySession, On: false})
	equal(t, "saves", len(h.settings.saved), 4)
	equal(t, "switch", h.view().Waiting.PINEverySession, true)
	h.sessions.refuse = false
	h.send(Command{Name: CommandPINEverySession, On: false})
	h.sessions.refuse = true
	h.send(Command{Name: CommandPINEverySession, On: true})
	equal(t, "saves", len(h.settings.saved), 5)
	equal(t, "switch", h.view().Waiting.PINEverySession, false)

	// The new PIN is asked of the host.
	h.send(Command{Name: CommandNewPIN})
	equal(t, "PIN", h.view().Waiting.PIN, "111 222")
}

// SPEC-014 "Erros": a choice that is not saved holds while the program is open.
func TestUnsavedChoiceStillHolds(t *testing.T) {
	logged(t)
	h := running(t)
	h.settings.saveErr = errors.New("disk full")
	h.send(Command{Name: CommandNotifyConnection, On: false})
	equal(t, "switch", h.view().Waiting.NotifyConnection, false)
	equalSlices(t, "banners", h.view().Banners,
		[]string{"Não foi possível salvar a escolha. Ela vale até o Lazy Remote ser fechado."})
	h.sessions.connect("Celular pessoal", false)
	h.drain()
	equal(t, "notices", len(h.notices()), 0)
}

// SPEC-014 AC-13: while there is a session, its options and list are not shown, and a late click of the person who is
// now controlling the computer does not change them.
func TestOptionsDoNotChangeDuringASession(t *testing.T) {
	h := running(t, withPhones(twoPhones()...))
	id := h.view().Waiting.Phones[0].ID
	h.sessions.connect("Tablet da sala", true)
	h.drain()
	for _, command := range []Command{
		{Name: CommandPINEverySession, On: true}, {Name: CommandStartWithWindows, On: true},
		{Name: CommandNotifyConnection}, {Name: CommandKeepAwake}, {Name: CommandNewPIN},
		{Name: CommandAskRemove, Value: id}, {Name: CommandCopyAddress, Value: "192.168.0.10:47321"},
	} {
		h.send(command)
	}
	equalSlices(t, "calls", h.sessions.made(), nil)
	equalSlices(t, "startup", h.startup.sets, nil)
	equalSlices(t, "copies", h.shell.copies, nil)
	equal(t, "saves", len(h.settings.saved), 0)
}

// SPEC-014 AC-13: ending is at once, without asking, from the window, the menu and the notice; the button of the second
// kind does what X does.
func TestEndingTheSession(t *testing.T) {
	h := running(t)
	for _, tc := range []struct {
		name string
		end  func()
		want string
	}{
		{"window", func() { h.send(Command{Name: CommandEndSession, Value: "1"}) }, "end 1"},
		{"end and remove", func() { h.send(Command{Name: CommandEndAndRemove, Value: "2"}) }, "end and remove 2"},
		{"menu", func() { h.c.EndRequested(); h.drain() }, "end 3"},
		{"notice", func() { h.c.NoticeClicked("run1-4", ActionEndSession); h.drain() }, "end 4"},
	} {
		h.sessions.connect("Celular pessoal", true)
		h.drain()
		before := len(h.sessions.made())
		tc.end()
		equalSlices(t, tc.name, h.sessions.made()[before:], []string{tc.want})
		if h.view().Waiting == nil || h.tray().Dot {
			t.Errorf("%s: the session goes on", tc.name)
		}
	}

	// Without a session the menu has nothing to end.
	before := len(h.sessions.made())
	h.c.EndRequested()
	h.drain()
	equal(t, "calls", len(h.sessions.made()), before)
}

// SPEC-014 AC-13 and AC-16, Cenário 5: the button of an old notice does not end the session that goes on; the text of a
// notice opens the window.
func TestNoticeOnlyEndsItsOwnSession(t *testing.T) {
	h := running(t)
	h.sessions.connect("Celular pessoal", false)
	h.sessions.end()
	h.sessions.connect("Tablet da sala", false)
	h.drain()
	h.userCloses()
	notices := h.notices()
	equal(t, "notices", len(notices), 3) // two connections and the close of the window

	h.c.NoticeClicked(notices[0].Ref, ActionEndSession)
	h.c.NoticeClicked("run0-2", ActionEndSession)
	h.c.NoticeClicked(notices[1].Ref, ActionDismiss)
	h.c.NoticeClicked("run0-2", ActionDismiss)
	h.drain()
	equalSlices(t, "calls", h.sessions.made(), []string{"end 1"})
	equal(t, "session goes on", h.tray().Dot, true)
	equal(t, "windows opened", len(h.shell.opens), 1)

	h.c.NoticeClicked(notices[0].Ref, "")
	h.drain()
	equal(t, "windows opened", len(h.shell.opens), 2)
	h.userCloses()
	h.c.NoticeClicked("run0-9", "")
	h.drain()
	equal(t, "windows opened", len(h.shell.opens), 3)

	h.c.NoticeClicked(notices[1].Ref, ActionEndSession)
	h.drain()
	equal(t, "session ended", h.tray().Dot, false)
}

// SPEC-014 AC-16: the notice of a connection comes once for each session, not when the phone comes back after a drop,
// not with the option off, and with a Ref that no other run repeats.
func TestConnectionNotice(t *testing.T) {
	h := running(t)
	h.sessions.connect("Celular pessoal", false)
	h.drain()
	h.sessions.drop()
	h.sessions.resume()
	h.pass(time.Second)
	notices := h.notices()
	equal(t, "notices", len(notices), 1)
	equal(t, "Ref", notices[0].Ref, "run1-1")
	equal(t, "title", notices[0].Title, "Celular pessoal conectou")
	equal(t, "text", notices[0].Text, "Ele vê a tela e pode usar o mouse e o teclado.")
	equalSlices(t, "buttons", notices[0].Buttons, []NoticeButton{
		{Action: ActionEndSession, Label: "Encerrar sessão"}, {Action: ActionDismiss, Label: "Dispensar"}})

	h.sessions.end()
	h.drain()
	h.send(Command{Name: CommandNotifyConnection, On: false})
	h.sessions.connect("Celular pessoal", false)
	h.drain()
	equal(t, "notices with the option off", len(h.notices()), 1)
}

// SPEC-014 AC-10: the computer is only held awake during an active session with the option on, and released when the
// session ends, while the host waits for the phone and when Run ends.
func TestAwakeOnlyDuringAnActiveSession(t *testing.T) {
	h := running(t)
	equal(t, "held while waiting", h.awake.held, false)
	h.sessions.connect("Celular pessoal", false)
	h.drain()
	equal(t, "held in Active", h.awake.held, true)
	h.pass(time.Second)
	equal(t, "holds", h.awake.holds, 1)
	h.sessions.drop()
	h.drain()
	equal(t, "held while waiting for the phone", h.awake.held, false)
	h.sessions.resume()
	h.drain()
	equal(t, "held again", h.awake.held, true)
	h.sessions.end()
	h.drain()
	equal(t, "held after the end", h.awake.held, false)
	h.sessions.connect("Celular pessoal", false)
	h.drain()
	releases := h.awake.releases
	h.c.stop()
	equal(t, "released when Run ends", h.awake.releases, releases+1)

	off := running(t)
	off.send(Command{Name: CommandKeepAwake, On: false})
	off.sessions.connect("Celular pessoal", false)
	off.drain()
	equal(t, "holds with the option off", off.awake.holds, 0)
}

// SPEC-014 AC-10: a failure to hold the computer awake is logged once for each session.
func TestAwakeFailureIsLoggedOncePerSession(t *testing.T) {
	log := logged(t)
	h := running(t)
	h.awake.err = errors.New("refused")
	for range 2 {
		h.sessions.connect("Celular pessoal", false)
		h.drain()
		h.pass(time.Second)
		h.sessions.drop()
		h.sessions.resume()
		h.drain()
		h.sessions.end()
		h.drain()
	}
	equal(t, "failures logged", strings.Count(log.String(), "may sleep"), 2)
}

// SPEC-014 AC-27: "Copiar" puts that address in the clipboard and says "Copiado" for two seconds.
func TestCopyingAnAddress(t *testing.T) {
	h := running(t)
	const address = "10.0.0.5:47321"
	copied := func() []bool {
		var marks []bool
		for _, a := range h.view().Waiting.Addresses {
			marks = append(marks, a.Copied)
		}
		return marks
	}

	// Nothing is on the screen before the page draws.
	early := newHarness(t)
	early.c.start(early.sessions)
	early.send(Command{Name: CommandCopyAddress, Value: address})
	equalSlices(t, "copies before the page is ready", early.shell.copies, nil)

	h.send(Command{Name: CommandCopyAddress, Value: address})
	equalSlices(t, "copies", h.shell.copies, []string{address})
	equalSlices(t, "Copiado", copied(), []bool{false, true})
	equal(t, "wait", h.c.wait(), time.Second)
	h.pass(1500 * time.Millisecond)
	equal(t, "wait", h.c.wait(), 500*time.Millisecond)
	h.clock.Advance(time.Second)
	equal(t, "wait once it is due", h.c.wait(), 0)
	h.clock.Advance(-time.Second)
	equalSlices(t, "Copiado after 1.5 s", copied(), []bool{false, true})
	h.pass(500 * time.Millisecond)
	equalSlices(t, "Copiado after 2 s", copied(), []bool{false, false})

	// Only an address on the screen is copied.
	for _, text := range []string{"8.8.8.8:47321", "10.0.0.5", "", "482 913"} {
		h.send(Command{Name: CommandCopyAddress, Value: text})
	}
	equalSlices(t, "copies", h.shell.copies, []string{address})

	// The minimized window also has its "Copiado" taken away.
	h.send(Command{Name: CommandCopyAddress, Value: address})
	h.shell.userMinimizes()
	h.pass(2 * time.Second)
	equalSlices(t, "Copiado while minimized", copied(), []bool{false, false})

	logged(t)
	h.shell.copyErr = errors.New("clipboard busy")
	h.send(Command{Name: CommandCopyAddress, Value: address})
	equalSlices(t, "Copiado after a failure", copied(), []bool{false, false})
}

// SPEC-014 AC-18: the program only takes the messages of the contract, as strict JSON of up to 1 KiB, and the log never
// repeats what a message held.
func TestOnlyTheCommandsOfTheContractAreTaken(t *testing.T) {
	log := logged(t)
	h := running(t)
	messages := []string{
		"", "{", "null", "42", `"ready"`, `["new-pin"]`, `{"command":"new-pin"} {}`, `{"command":"new-pin"}x`,
		`{"command":"new-pin","extra":"secret-word"}`, `{"command":42}`, `{"command":"new-pin","on":"yes"}`,
		`{"command":"secret-word"}`, `{"command":"new-pin","value":"` + strings.Repeat("x", maxMessage) + `"}`,
		`{"command":"fit","n":1}`, `{"command":"fit","n":1,"value":"640x0"}`, `{"command":"fit","n":1,"value":"0x442"}`,
		`{"command":"fit","n":1,"value":"640x10001"}`, `{"command":"fit","n":1,"value":"640x-1"}`,
		`{"command":"fit","n":1,"value":"442"}`, `{"command":"fit","n":1,"value":"640x12.5"}`,
		`{"command":"fit","n":1,"value":"640x442x1"}`, `{"command":"fit","n":1,"value":"secret-word"}`,
		`{"command":"fit","value":"640x442"}`, `{"command":"fit","n":0,"value":"640x442"}`,
		`{"command":"fit","n":-1,"value":"640x442"}`, `{"command":"fit","n":"1","value":"640x442"}`,
		`{"command":"end-session","value":"secret-word"}`,
	}
	for _, message := range messages {
		h.c.PageMessage(message)
	}
	h.drain()
	equalSlices(t, "calls", h.sessions.made(), nil)
	equal(t, "saves", len(h.settings.saved), 0)
	equal(t, "arranges", len(h.shell.arranges), 0)
	equal(t, "messages logged as ignored", strings.Count(log.String(), "ignored a message of the page"), len(messages))
	if strings.Contains(log.String(), "secret-word") || strings.Contains(log.String(), "xxxx") {
		t.Errorf("the log repeats a message:\n%s", log)
	}

	// Spaces and line breaks around the object are JSON too, and the limits of the height are taken.
	h.c.PageMessage(" {\"command\":\"new-pin\"}\n")
	h.drain()
	equalSlices(t, "calls", h.sessions.made(), []string{"new pin"})
	h.fit(1)
	equal(t, "height", h.shell.place.Height, 1)
	h.fit(maxFit)
	equal(t, "height", h.shell.place.Height, maxFit)
}

// SPEC-014 AC-7: the options read when the program opens are those shown.
func TestOptionsComeFromTheOnesRead(t *testing.T) {
	h := running(t, func(_ *harness, c *Config) {
		c.Initial = settings.Settings{PINEverySession: true}
		c.OpenList = func() *authorized.List { panic("the list is only read when the switch is turned off") }
	})
	waiting := h.view().Waiting
	equal(t, "notify", waiting.NotifyConnection, false)
	equal(t, "keep awake", waiting.KeepAwake, false)
	h.sessions.connect("Celular pessoal", false)
	h.drain()
	equal(t, "notices", len(h.notices()), 0)
	equal(t, "holds", h.awake.holds, 0)
}
