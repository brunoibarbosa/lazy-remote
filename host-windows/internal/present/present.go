// Package present holds what the terminal and the window of the host say alike: the warnings about the authorized
// phones and the PIN, the name shown for a phone, the countdowns, the date of the last session and the QR Code.
package present

import (
	"fmt"
	"net/netip"
	"strconv"
	"strings"
	"time"

	qrcode "github.com/skip2/go-qrcode"

	"lazy-remote/host-windows/internal/authorized"
	"lazy-remote/host-windows/internal/session"
)

// Name is the name of a phone as it is shown. It came from the network, so it is cleaned here too, where it would do
// harm.
func Name(name string) string {
	if name = authorized.CleanName(name); name == "" {
		return "Celular sem nome"
	}
	return name
}

// NoticeName is Name as a notice of Windows may show it: without the characters above U+FFFF, which are most of the
// emojis, because the library that sends the notices counts their length wrong and cuts the text (SPEC-014,
// "Casos-limite"). The joiners and variation selectors they would leave behind are already out of a clean name, and the
// spaces left together become one.
func NoticeName(name string) string {
	plain := strings.Map(func(r rune) rune {
		if r > 0xFFFF {
			return -1
		}
		return r
	}, authorized.CleanName(name))
	return Name(strings.Join(strings.Fields(plain), " "))
}

// Countdown formats the time left as m:ss.
func Countdown(left time.Duration) string {
	seconds := int(max(left, 0) / time.Second)
	return fmt.Sprintf("%d:%02d", seconds/60, seconds%60)
}

// LastUse says when a phone last started a session, by the calendar of now. It starts in lower case, to go after the
// name in a line.
func LastUse(used, now time.Time) string {
	used = used.In(now.Location())
	if used.Format(time.DateOnly) == now.Format(time.DateOnly) {
		return "usado hoje às " + used.Format("15:04")
	}
	return "usado em " + used.Format("02/01")
}

// Warnings are what the user of the computer has to know about the authorized phones and the PIN. An empty one has
// nothing to tell. The terminal and the window each put them in their own order.
type Warnings struct {
	// Unreadable tells, while there is no session, that the list could not be read.
	Unreadable string

	// Unsaved has one warning for each removed phone that would be back if the host were started again.
	Unsaved []string

	// Unlisted tells why the phone of the session is not on the list.
	Unlisted string

	// Refused tells, while there is no session, that every PIN is refused for a while.
	Refused string
}

// Warn returns the warnings of a snapshot, in the words of docs/specs/SPEC-011-authorized-phones.md, "Erros".
func Warn(s session.Snapshot) Warnings {
	var w Warnings
	if s.List != nil {
		if s.List.Unreadable && s.State == session.Waiting {
			w.Unreadable = fmt.Sprintf("Não foi possível ler os aparelhos autorizados em %s. Todos vão precisar de um "+
				"PIN. Para começar uma lista nova, apague o arquivo e abra o Lazy Remote de novo.", s.List.Path)
		}
		for _, name := range s.List.Unsaved {
			w.Unsaved = append(w.Unsaved, fmt.Sprintf("%s foi removido, mas a mudança não foi gravada. Se o Lazy "+
				"Remote for reaberto, ele volta a entrar sem PIN. Para evitar, apague %s.", Name(name), s.List.Path))
		}
	}
	switch s.Unlisted {
	case session.UnlistedFull:
		w.Unlisted = fmt.Sprintf("%s entrou, mas não foi autorizado: a lista já tem %d aparelhos. Remova um para "+
			"abrir espaço.", Name(s.Phone), authorized.MaxPhones)
	case session.UnlistedUnsaved:
		w.Unlisted = fmt.Sprintf("%s entrou, mas a autorização não foi gravada. Ele vai precisar de um PIN na próxima "+
			"vez.", Name(s.Phone))
	}
	if s.State == session.Waiting && !s.PINsRefusedUntil.IsZero() {
		w.Refused = fmt.Sprintf("Muitos PINs errados na rede. Novos PINs são recusados até %s. Os aparelhos "+
			"autorizados continuam entrando.", s.PINsRefusedUntil.Format("15:04"))
	}
	return w
}

// SearchUnavailable warns that another program holds the UDP port of the search (SPEC-002, "Host (terminal)"). It
// starts in lower case, and the line break is where the terminal wraps it.
func SearchUnavailable(port uint16) string {
	return fmt.Sprintf("a porta UDP %d está em uso por outro programa. Se o endereço mudar,\n"+
		"o celular não vai achar este computador sozinho.", port)
}

// maxQRAddresses is how many of the addresses go in the QR Code (SPEC-002 AC-22).
const maxQRAddresses = 3

// QRContent is what the QR Code holds, only the addresses (SPEC-002 AC-2): "IP:port" with one; with more, the IPs
// separated by "/" and the port once at the end. It is empty without an address.
func QRContent(addresses []netip.Addr, port uint16) string {
	var ips []string
	for _, address := range addresses[:min(len(addresses), maxQRAddresses)] {
		ips = append(ips, address.String())
	}
	if ips == nil {
		return ""
	}
	return strings.Join(ips, "/") + ":" + strconv.Itoa(int(port))
}

// QRMatrix returns the modules of the QR Code of content, true for black, with or without the quiet zone around them.
// It is nil without content or when encoding fails.
func QRMatrix(content string, quietZone bool) [][]bool {
	if content == "" {
		return nil
	}
	code, err := qrcode.New(content, qrcode.Medium)
	if err != nil {
		return nil
	}
	code.DisableBorder = !quietZone
	return code.Bitmap()
}
