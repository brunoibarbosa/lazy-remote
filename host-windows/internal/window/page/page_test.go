package page_test

import (
	"encoding/xml"
	"errors"
	"io"
	"io/fs"
	"reflect"
	"regexp"
	"slices"
	"strings"
	"testing"

	"lazy-remote/host-windows/internal/window"
	"lazy-remote/host-windows/internal/window/page"
)

// policy is the one of ADR-0016, without frame-ancestors, which a meta element does not take.
const policy = "default-src 'none'; script-src 'self'; style-src 'self'; img-src 'self'; " +
	"form-action 'none'; base-uri 'none'"

func read(t *testing.T, name string) string {
	t.Helper()
	data, err := page.Files.ReadFile(name)
	if err != nil {
		t.Fatalf("ReadFile(%q): %v", name, err)
	}
	return string(data)
}

// element is one element of index.html, with all the text inside it.
type element struct {
	name  string
	attrs map[string]string
	text  string
}

// elements parses index.html, which is written so that an XML decoder reads it.
func elements(t *testing.T) []*element {
	t.Helper()
	decoder := xml.NewDecoder(strings.NewReader(read(t, "index.html")))
	decoder.Strict = false
	decoder.AutoClose = xml.HTMLAutoClose
	decoder.Entity = xml.HTMLEntity
	var all, open []*element
	for {
		token, err := decoder.Token()
		if errors.Is(err, io.EOF) {
			break
		}
		if err != nil {
			t.Fatalf("parse index.html: %v", err)
		}
		switch token := token.(type) {
		case xml.StartElement:
			e := &element{name: token.Name.Local, attrs: map[string]string{}}
			for _, a := range token.Attr {
				e.attrs[a.Name.Local] = a.Value
			}
			all, open = append(all, e), append(open, e)
		case xml.EndElement:
			open = open[:len(open)-1]
		case xml.CharData:
			for _, e := range open {
				e.text += string(token)
			}
		}
	}
	for _, e := range all {
		e.text = strings.Join(strings.Fields(e.text), " ")
	}
	return all
}

// matches returns the first group of every match of the expression in the script.
func matches(t *testing.T, expression string) []string {
	t.Helper()
	var found []string
	for _, m := range regexp.MustCompile(expression).FindAllStringSubmatch(read(t, "app.js"), -1) {
		found = append(found, m[1])
	}
	return found
}

// SPEC-014 AC-18: the page loads only the files that go inside the program, under the policy of ADR-0016.
func TestPageLoadsOnlyItsOwnFiles(t *testing.T) {
	names, err := fs.Glob(page.Files, "*")
	if err != nil || !slices.Equal(names, []string{"app.css", "app.js", "index.html"}) {
		t.Fatalf("embedded files = %v, %v", names, err)
	}

	policyAt, loadsAt := -1, -1
	for i, e := range elements(t) {
		switch e.name {
		case "a", "form", "iframe", "frame", "object", "embed", "img", "base", "style", "audio", "video":
			t.Errorf("element <%s> is not allowed", e.name)
		case "script", "link":
			if loadsAt < 0 {
				loadsAt = i
			}
			if e.name == "script" && (e.attrs["src"] != "app.js" || e.text != "") {
				t.Errorf("script %v with %q: only app.js, never code in the page", e.attrs, e.text)
			}
			if e.name == "link" && (e.attrs["rel"] != "stylesheet" || e.attrs["href"] != "app.css") {
				t.Errorf("link %v: only app.css", e.attrs)
			}
		case "meta":
			switch e.attrs["http-equiv"] {
			case "":
			case "Content-Security-Policy":
				policyAt = i
				if content := strings.Join(strings.Fields(e.attrs["content"]), " "); content != policy {
					t.Errorf("policy = %q, want %q", content, policy)
				}
			default:
				t.Errorf("meta %v is not allowed", e.attrs)
			}
		}
		for name, value := range e.attrs {
			if name == "style" || strings.HasPrefix(name, "on") {
				t.Errorf("<%s> has the attribute %s", e.name, name)
			}
			if (name == "src" || name == "href") && value != "app.js" && value != "app.css" {
				t.Errorf("<%s> loads %q", e.name, value)
			}
			if strings.Contains(value, "data:") || strings.Contains(value, "//") {
				t.Errorf("<%s> points outside: %s=%q", e.name, name, value)
			}
		}
	}
	if policyAt < 0 || policyAt > loadsAt {
		t.Error("the policy must be there, before what it rules")
	}

	forbidden := map[string][]string{
		"app.css": {"url(", "@import", "http:", "https:", "data:"},
		"app.js": {"innerHTML", "outerHTML", "insertAdjacentHTML", "document.write", "eval(", "new Function",
			"setTimeout", "setInterval", "DOMParser", "createContextualFragment", "srcdoc", ".style", "http:",
			"https:", "data:", "fetch(", "XMLHttpRequest", "WebSocket", "EventSource", "sendBeacon", "window.open",
			"location", "import(", "localStorage", "sessionStorage", "document.cookie"},
	}
	for name, parts := range forbidden {
		content := read(t, name)
		for _, part := range parts {
			if strings.Contains(content, part) {
				t.Errorf("%s has %q", name, part)
			}
		}
	}
}

// SPEC-014 AC-18: a file or an address dropped on the window is refused.
func TestPageRefusesDrops(t *testing.T) {
	js := read(t, "app.js")
	for _, want := range []string{"'dragover'", "'drop'", "event.preventDefault();"} {
		if !strings.Contains(js, want) {
			t.Errorf("app.js lacks %s", want)
		}
	}
}

// SPEC-014 AC-17: a name reaches the screen only as text or as the value of a label, and never as a shortcut.
func TestReceivedTextStaysText(t *testing.T) {
	js := read(t, "app.js")
	attributes := matches(t, `setAttribute\('([^']*)'`)
	if len(attributes) != strings.Count(js, "setAttribute(") {
		t.Error("an attribute has a name that is not written in the script")
	}
	for _, name := range attributes {
		if !slices.Contains([]string{"aria-label", "aria-checked", "viewBox", "d"}, name) {
			t.Errorf("the script sets the attribute %q", name)
		}
	}
	for _, name := range matches(t, `createElement\(([^)]*)\)`) {
		if name != "'wbr'" {
			t.Errorf("the script creates %s: elements come from the templates", name)
		}
	}
	if strings.Contains(js, "accessKey") || strings.Contains(read(t, "index.html"), "accesskey") {
		t.Error("the page has a shortcut key")
	}
}

// ADR-0016: the page only asks for the commands of the contract, can ask for each of them, and posts them through one
// function, the only part tied to a web view.
func TestPageSendsOnlyTheCommandsOfTheContract(t *testing.T) {
	js := read(t, "app.js")
	var asked []string
	for _, name := range matches(t, `\bsend\(([^,)]*)`) {
		switch {
		case strings.HasPrefix(name, "'"):
			asked = append(asked, strings.Trim(name, "'"))
		case name != "button.dataset.command" && name != "command": // the switches, and send itself
			t.Errorf("send(%s): the command is not one that can be checked", name)
		}
	}
	for _, e := range elements(t) {
		if command := e.attrs["data-command"]; command != "" {
			asked = append(asked, command)
		}
	}
	contract := []string{window.CommandReady, window.CommandFit, window.CommandCopyAddress, window.CommandAskRemove,
		window.CommandNewPIN, window.CommandPINEverySession, window.CommandStartWithWindows,
		window.CommandNotifyConnection, window.CommandKeepAwake, window.CommandEndSession, window.CommandEndAndRemove,
		window.CommandConfirm, window.CommandCancel}
	slices.Sort(contract)
	slices.Sort(asked)
	if asked = slices.Compact(asked); !slices.Equal(asked, contract) {
		t.Errorf("commands of the page = %v, want %v", asked, contract)
	}

	if strings.Count(js, "post(") != 2 || strings.Count(js, ".postMessage(") != 2 {
		t.Error("only send may call post, and only post may talk to the web view")
	}
	for _, want := range []string{"window.chrome.webview.postMessage(",
		"window.webkit.messageHandlers.external.postMessage(", "JSON.stringify({ command, value, on, n })"} {
		if !strings.Contains(js, want) {
			t.Errorf("app.js lacks %s", want)
		}
	}
}

// ADR-0016: the page draws every field of the view, by its name in the contract, and none that is not there.
func TestPageReadsTheViewOfTheContract(t *testing.T) {
	found := map[string]bool{}
	expression := regexp.MustCompile(`\b(view|waiting|session|question|address|phone)\.[A-Za-z]+`)
	for _, name := range expression.FindAllString(read(t, "app.js"), -1) {
		found[name] = true
	}
	for variable, typ := range map[string]reflect.Type{
		"view": reflect.TypeFor[window.View](), "waiting": reflect.TypeFor[window.Waiting](),
		"session": reflect.TypeFor[window.Session](), "question": reflect.TypeFor[window.Question](),
		"address": reflect.TypeFor[window.Address](), "phone": reflect.TypeFor[window.Phone](),
	} {
		for i := range typ.NumField() {
			field, _, _ := strings.Cut(typ.Field(i).Tag.Get("json"), ",")
			if name := variable + "." + field; !found[name] {
				t.Errorf("the page does not read %s", name)
			} else {
				delete(found, name)
			}
		}
	}
	for name := range found {
		t.Errorf("the page reads %s, which is not in the contract", name)
	}
}

// SPEC-014 AC-1, AC-12 and the states of the specification: the texts that are not in the view, letter by letter.
func TestPageHasTheFixedTexts(t *testing.T) {
	texts := map[string]bool{}
	for _, e := range elements(t) {
		texts[e.text] = true
	}
	js := read(t, "app.js")
	for _, want := range []string{
		"Conectar um celular",
		"Abra o Lazy Remote no celular, leia o QR Code e digite o PIN.",
		"Gerar outro PIN",
		"Copiar",
		"Copiado",
		"O QR Code aparece quando a rede voltar.",
		"Nenhuma rede local encontrada. Confira o cabo ou o Wi-Fi deste computador.",
		"Pedir o PIN em toda sessão",
		"Iniciar com o Windows",
		"Abre sem a janela, só com o ícone ao lado do relógio.",
		"Avisar quando um aparelho conectar",
		"Manter o computador acordado durante a sessão",
		"Aparelhos autorizados",
		"Nenhum ainda. O próximo aparelho que usar o PIN entra aqui.",
		"Remover",
		"Cancelar",
		"Encerrar sessão",
		"Encerrar e remover o aparelho",
		"Ele pode voltar sem PIN. Se for removido, só volta com um PIN novo.",
		"Encerrar e sair",
	} {
		if !texts[want] && !strings.Contains(js, "'"+want+"'") {
			t.Errorf("the page lacks the text %q", want)
		}
	}
}

// SPEC-014 AC-20: every control has a name for a screen reader, keeps the order of the keyboard and shows the focus.
func TestPageControlsHaveNames(t *testing.T) {
	all, js, css := elements(t), read(t, "app.js"), read(t, "app.css")
	ids := map[string]*element{}
	for _, e := range all {
		if id := e.attrs["id"]; id != "" {
			if ids[id] != nil {
				t.Errorf("two elements with the id %q", id)
			}
			ids[id] = e
		}
	}
	for _, e := range all {
		role, label, by := e.attrs["role"], e.attrs["aria-label"], e.attrs["aria-labelledby"]
		// A title that comes with the view is empty in the file, and the script writes it.
		labelled := by != "" && ids[by] != nil && (ids[by].text != "" || strings.Contains(js, "byID('"+by+"')"))
		switch {
		case e.name == "button" && e.text == "" && label == "" && !labelled:
			t.Errorf("button %v has no name", e.attrs)
		case (e.name == "dialog" || role == "alertdialog") && !labelled:
			t.Errorf("question %v has no name", e.attrs)
		case e.name == "svg" && e.attrs["aria-hidden"] != "true" && (role != "img" || label == ""):
			t.Errorf("drawing %v is neither hidden nor described", e.attrs)
		}
		if role == "switch" && (!labelled || e.attrs["aria-checked"] == "") {
			t.Errorf("switch %v lacks its name or its state", e.attrs)
		}
		if _, ok := e.attrs["tabindex"]; ok {
			t.Errorf("%v changes the order of the keyboard", e.attrs)
		}
	}
	if ids["banners"] == nil || ids["banners"].attrs["aria-live"] != "polite" {
		t.Error("the banners are not announced")
	}
	// The buttons of each address and of each phone say which one, and Esc answers a question.
	for _, want := range []string{"`Remover ${phone.name}`", "o endereço ${address.text}`", "'Escape'"} {
		if !strings.Contains(js, want) {
			t.Errorf("app.js lacks %s", want)
		}
	}
	for _, want := range []string{"button:focus-visible", "@media (forced-colors: active)"} {
		if !strings.Contains(css, want) {
			t.Errorf("app.css lacks %s", want)
		}
	}
}

// What the script looks for is in the page: a wrong name would only fail with the window open.
func TestPageScriptFindsItsElements(t *testing.T) {
	ids, classes := map[string]bool{}, map[string]bool{}
	for _, e := range elements(t) {
		ids[e.attrs["id"]] = true
		for _, class := range strings.Fields(e.attrs["class"]) {
			classes[class] = true
		}
	}
	for _, id := range append(matches(t, `byID\('([^']+)'\)`), matches(t, `'([a-z]+-(?:template|cancel|confirm))'`)...) {
		if !ids[id] {
			t.Errorf("index.html has no id %q", id)
		}
	}
	for _, class := range matches(t, `(?:querySelector|querySelectorAll|closest)\('\.([a-z-]+)'\)`) {
		if !classes[class] {
			t.Errorf("index.html has no class %q", class)
		}
	}
}
