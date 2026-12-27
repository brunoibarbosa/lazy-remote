package window

import (
	"encoding/hex"
	"fmt"
	"log"
	"net/netip"
	"slices"
	"strconv"
	"strings"
	"unicode"
	"unicode/utf16"
	"unicode/utf8"

	"lazy-remote/host-windows/internal/authorized"
	"lazy-remote/host-windows/internal/present"
	"lazy-remote/host-windows/internal/session"
	"lazy-remote/host-windows/internal/video"
)

// The texts are those of docs/specs/SPEC-014-windows-window.md, "Estados visíveis" and "Textos visíveis principais".
// The ones without a name, a time or a number that are always on the same screen are in the page.
const (
	captureCompatible = "Captura em modo compatível (mais lento)."
	captureFailing    = "Não foi possível capturar a tela deste computador."
	choiceNotSaved    = "Não foi possível salvar a escolha. Ela vale até o Lazy Remote ser fechado."
	startupNotChanged = "Não foi possível mudar o início com o Windows."
)

// maxText is how many UTF-16 code units Windows takes in the text over the icon. The menu and the notices get the same.
const maxText = 127

// viewOf is what the page draws for the snapshot.
func (c *Controller) viewOf(s session.Snapshot) View {
	view := View{Banners: c.banners(s)}
	switch {
	case c.quit != nil:
		view.Question = quitView(s, c.quit.id)
	case s.State == session.Waiting:
		view.Waiting = c.waitingView(s)
		if c.removing != nil {
			view.Question = removeView(s, *c.removing)
		}
	default:
		view.Session = sessionView(s, c.seenBy(s))
	}
	return view
}

// seenBy is what the phone of the session of s sees. Until the start of that session arrives, what was told is about an
// earlier one.
func (c *Controller) seenBy(s session.Snapshot) video.Viewing {
	if s.Session != c.viewingOf {
		return video.Viewing{}
	}
	return c.viewing
}

// banners are the warnings at the top of the window, in the order of SPEC-014, "Faixas de aviso".
func (c *Controller) banners(s session.Snapshot) []string {
	waiting := s.State == session.Waiting
	// With a PIN in every session the host has no list, and the removals that were not written are only known here.
	listing := s
	if s.List == nil && c.phones != nil {
		listing.List = &session.ListView{Path: c.phones.Path(), Unsaved: c.phones.Unsaved()}
	}
	warnings := present.Warn(listing)
	banners := []string{}
	add := func(shown bool, text string) {
		if shown && text != "" {
			banners = append(banners, text)
		}
	}
	add(waiting, warnings.Unreadable)
	add(waiting, warnings.Refused)
	if waiting && c.config.SearchUnavailable {
		add(true, capitalize(strings.ReplaceAll(present.SearchUnavailable(c.config.Port), "\n", " ")))
	}
	add(!waiting, warnings.Unlisted)
	for _, unsaved := range warnings.Unsaved {
		add(true, unsaved)
	}
	failing := c.seenBy(s).Failing
	add(!waiting && failing, captureFailing)
	add(!waiting && !failing && c.compatible, captureCompatible)
	add(waiting && c.notSaved, choiceNotSaved)
	add(waiting && c.startupRefused, startupNotChanged)
	return banners
}

func (c *Controller) waitingView(s session.Snapshot) *Waiting {
	waiting := &Waiting{
		QR:               qrRows(present.QRContent(c.addresses, c.config.Port)),
		Addresses:        []Address{},
		PINEverySession:  s.List == nil,
		StartWithWindows: c.startup,
		NotifyConnection: c.settings.NotifyConnection,
		KeepAwake:        c.settings.KeepAwake,
	}
	for _, address := range c.addresses {
		text := netip.AddrPortFrom(address, c.config.Port).String()
		waiting.Addresses = append(waiting.Addresses, Address{Text: text, Copied: text == c.copied})
	}
	// Without a list, or with one that could not be read, nobody starts a session without a PIN.
	phones, listing := listed(s)
	switch {
	case s.List == nil:
		waiting.PINEverySessionNote = "Nenhum aparelho entra sem PIN."
	case listing:
		waiting.PINEverySessionNote = "Cada aparelho usa o PIN uma vez e depois entra sem ele."
		waiting.Phones = []Phone{}
	}
	for _, phone := range phones {
		waiting.Phones = append(waiting.Phones, Phone{
			ID:      phoneID(phone.Key),
			Name:    present.Name(phone.Name),
			LastUse: capitalize(present.LastUse(phone.LastUsed, s.Now)),
		})
	}
	if s.HasPIN && len(s.PIN.Digits) == 6 {
		waiting.PIN = s.PIN.Digits[:3] + " " + s.PIN.Digits[3:]
		waiting.PINNote = "Vale por " + present.Countdown(s.PIN.Remaining)
		if listing {
			waiting.PINNote = "Só para um aparelho novo. " + waiting.PINNote
		}
	}
	return waiting
}

// qrRows is the QR Code as the page draws it, without its margin, or nil without an address.
func qrRows(content string) []string {
	var rows []string
	for _, modules := range present.QRMatrix(content, false) {
		row := make([]byte, len(modules))
		for x, black := range modules {
			row[x] = '0'
			if black {
				row[x] = '1'
			}
		}
		rows = append(rows, string(row))
	}
	return rows
}

// listed returns the authorized phones that the window shows, and whether it shows the list at all: only without a
// session, with the PIN only once and a list that could be read.
func listed(s session.Snapshot) ([]authorized.Phone, bool) {
	if s.State != session.Waiting || s.List == nil || s.List.Unreadable {
		return nil, false
	}
	return s.List.Phones, true
}

// listedPhone returns the phone with that key, when the window shows it.
func listedPhone(s session.Snapshot, key authorized.Key) (authorized.Phone, bool) {
	phones, _ := listed(s)
	i := slices.IndexFunc(phones, func(p authorized.Phone) bool { return p.Key == key })
	if i < 0 {
		return authorized.Phone{}, false
	}
	return phones[i], true
}

// phoneID is how the page names a phone of the list.
func phoneID(key authorized.Key) string {
	return hex.EncodeToString(key[:])
}

func removeView(s session.Snapshot, asked removal) *Question {
	phone, _ := listedPhone(s, asked.key)
	return &Question{
		Kind:    QuestionRemove,
		ID:      asked.id,
		Title:   "Remover " + present.Name(phone.Name) + "?",
		Text:    "Para voltar, ele vai precisar de um PIN.",
		Confirm: "Remover",
	}
}

func quitView(s session.Snapshot, id string) *Question {
	going := present.Name(s.Phone) + " está controlando este computador."
	if s.State == session.AwaitingReconnect {
		going = "O Lazy Remote está esperando " + present.Name(s.Phone) + " voltar."
	}
	return &Question{
		Kind:    QuestionQuit,
		ID:      id,
		Title:   "Sair do Lazy Remote?",
		Text:    going + " Sair encerra a sessão, e nenhum celular conecta até o programa ser aberto de novo.",
		Confirm: "Encerrar e sair",
	}
}

func sessionView(s session.Snapshot, viewing video.Viewing) *Session {
	name := present.Name(s.Phone)
	view := &Session{ID: strconv.FormatUint(s.Session, 10), Listed: s.PhoneListed}
	if s.State == session.AwaitingReconnect {
		view.Title = "A conexão com " + name + " caiu"
		view.Detail = fmt.Sprintf("Esperando ele voltar. A sessão termina sozinha em %s.",
			present.Countdown(s.ReconnectRemaining))
		return view
	}
	view.Title = name + " está controlando este computador"
	view.Detail = "Desde " + s.Since.Format("15:04") + seen(viewing) + "."
	return view
}

// seen is what the phone sees, when there is something to tell: with one monitor, or with their number unknown, only
// that the video is paused.
func seen(v video.Viewing) string {
	switch {
	case v.Paused:
		return ", com o vídeo pausado"
	case v.Monitors < 2:
		return ""
	case v.Source == 0:
		return ", vendo todas as telas"
	}
	return fmt.Sprintf(", vendo a Tela %d", v.Source)
}

// trayOf is the icon beside the clock, the text over it and the first line of its menu, which all say the same
// (SPEC-014 AC-15).
func trayOf(s session.Snapshot) Tray {
	const program = "Lazy Remote: "
	name := present.Name(s.Phone)
	switch s.State {
	case session.Active:
		since := " conectado desde " + s.Since.Format("15:04")
		return Tray{Dot: true, CanEnd: true,
			Text:   withName(program, name, since),
			Status: withName("", name, since)}
	case session.AwaitingReconnect:
		return Tray{Dot: true, CanEnd: true,
			Text:   withName(program+"esperando ", name, " voltar"),
			Status: withName("Esperando ", name, " voltar")}
	}
	return Tray{Text: program + "pronto para conectar", Status: "Pronto para conectar"}
}

// withName puts the name of a phone in a sentence, cut with an ellipsis, at the end of a character, when the sentence
// is longer than Windows takes.
func withName(before, name, after string) string {
	text := before + name + after
	for runes := []rune(name); len(runes) > 0 && len(utf16.Encode([]rune(text))) > maxText; {
		runes = runes[:len(runes)-1]
		text = before + string(runes) + "…" + after
	}
	return text
}

// tellConnected shows the notice of a session that started, whose button only ends that one.
func (c *Controller) tellConnected(s session.Snapshot) {
	ref := c.config.RunID + "-" + strconv.FormatUint(s.Session, 10)
	c.notices[ref] = s.Session
	c.config.Shell.Notify(Notice{
		Ref:   ref,
		Title: withName("", present.NoticeName(s.Phone), " conectou"),
		Text:  "Ele vê a tela e pode usar o mouse e o teclado.",
		Buttons: []NoticeButton{
			{Action: ActionEndSession, Label: "Encerrar sessão"},
			{Action: ActionDismiss, Label: "Dispensar"},
		},
	})
}

// tellStillOpen says, once in the life of the program, that closing the window does not end it.
func (c *Controller) tellStillOpen() {
	if c.settings.CloseNoticeShown {
		return
	}
	c.config.Shell.Notify(Notice{
		Ref:   c.config.RunID + "-closed",
		Title: "O Lazy Remote continua aberto",
		Text: "Ele fica ao lado do relógio, às vezes dentro da setinha. Para fechar de vez, clique no ícone com o " +
			"botão direito e escolha Sair.",
	})
	c.settings.CloseNoticeShown = true
	if err := c.config.Settings.Remember(c.settings); err != nil {
		log.Printf("window: that the close notice was shown was not saved: %v", err)
	}
}

// capitalize makes a sentence that the terminal writes in the middle of a line start one.
func capitalize(text string) string {
	first, size := utf8.DecodeRuneInString(text)
	return string(unicode.ToUpper(first)) + text[size:]
}
