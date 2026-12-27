package window

import (
	"encoding/json"
	"io"
	"log"
	"strconv"
	"strings"

	"lazy-remote/host-windows/internal/session"
)

const (
	// maxMessage is the longest message of the page that is read, in bytes.
	maxMessage = 1024

	// maxFit is the widest and the tallest that the page may say that it is.
	maxFit = 10000
)

// parseCommand reads a message of the page: exactly one JSON object, with the fields of Command and no other.
func parseCommand(message string) (Command, bool) {
	if len(message) > maxMessage {
		return Command{}, false
	}
	decoder := json.NewDecoder(strings.NewReader(message))
	decoder.DisallowUnknownFields()
	var command Command
	if decoder.Decode(&command) != nil {
		return Command{}, false
	}
	if _, err := decoder.Token(); err != io.EOF {
		return Command{}, false
	}
	return command, true
}

// parseFit reads the value of CommandFit.
func parseFit(value string) (width, height int, ok bool) {
	before, after, found := strings.Cut(value, "x")
	width, widthErr := strconv.Atoi(before)
	height, heightErr := strconv.Atoi(after)
	if !found || widthErr != nil || heightErr != nil || min(width, height) < 1 || max(width, height) > maxFit {
		return 0, 0, false
	}
	return width, height, true
}

// logIgnored never says what the message held: it may be anything.
func logIgnored() {
	log.Print("window: ignored a message of the page that is not a command")
}

// command acts on a message of the page. A late click, on what is no longer on the screen, does nothing.
func (c *Controller) command(message string) {
	command, ok := parseCommand(message)
	if !ok {
		logIgnored()
		return
	}
	s := c.update()
	switch command.Name {
	case CommandReady:
		c.ready, c.view, c.fitted = true, nil, 0
	case CommandFit:
		width, height, ok := parseFit(command.Value)
		if !ok || command.N < 1 {
			logIgnored()
			return
		}
		if command.N > c.fitted {
			c.fitted = command.N
			c.fit(width, height, command.On)
		}
	case CommandEndSession, CommandEndAndRemove:
		number, err := strconv.ParseUint(command.Value, 10, 64)
		switch {
		case err != nil:
			logIgnored()
		case command.Name == CommandEndSession:
			c.sessions.EndSession(number)
		default:
			c.sessions.EndAndRemove(number)
		}
	case CommandConfirm:
		c.confirm(command.Value)
	case CommandCancel:
		c.cancel(command.Value)
	case CommandCopyAddress, CommandAskRemove, CommandNewPIN, CommandPINEverySession, CommandStartWithWindows,
		CommandNotifyConnection, CommandKeepAwake:
		// All of these only show without a session. A click that arrives late, of whoever now controls the computer,
		// must not change the options or the list.
		if s.State == session.Waiting {
			c.choose(command, s)
		}
	default:
		logIgnored()
	}
}

// choose acts on what only the window without a session offers.
func (c *Controller) choose(command Command, s session.Snapshot) {
	switch command.Name {
	case CommandCopyAddress:
		c.copyAddress(command.Value)
	case CommandAskRemove:
		c.askRemove(command.Value, s)
	case CommandNewPIN:
		c.sessions.NewPIN()
	case CommandPINEverySession:
		c.setPINEverySession(command.On, s)
	case CommandStartWithWindows:
		c.setStartup(command.On)
	case CommandNotifyConnection:
		c.setOption(&c.settings.NotifyConnection, command.On)
	case CommandKeepAwake:
		c.setOption(&c.settings.KeepAwake, command.On)
	}
}

func (c *Controller) confirm(id string) {
	switch {
	case c.quit != nil && c.quit.id == id:
		c.quitNow()
	case c.removing != nil && c.removing.id == id:
		key := c.removing.key
		c.removing = nil
		c.sessions.RemovePhone(key)
	}
}

func (c *Controller) cancel(id string) {
	switch {
	case c.quit != nil && c.quit.id == id:
		c.dismissQuit()
	case c.removing != nil && c.removing.id == id:
		c.removing = nil
	}
}

// copyAddress copies an address that is on the screen, and nothing else.
func (c *Controller) copyAddress(text string) {
	if !showsAddress(c.view, text) {
		return
	}
	if err := c.config.Shell.Copy(text); err != nil {
		log.Printf("window: an address was not copied: %v", err)
		return
	}
	c.copied = text
	c.copiedUntil = c.config.Clock.MonotonicMicros() + uint64(copiedFor.Microseconds())
}

func showsAddress(view *View, text string) bool {
	if view == nil || view.Waiting == nil {
		return false
	}
	for _, address := range view.Waiting.Addresses {
		if address.Text == text {
			return true
		}
	}
	return false
}

// askRemove asks about a phone of the list that is shown.
func (c *Controller) askRemove(id string, s session.Snapshot) {
	phones, _ := listed(s)
	for _, phone := range phones {
		if phoneID(phone.Key) == id {
			c.removing = &removal{id: c.nextQuestion(), key: phone.Key}
			return
		}
	}
}

func (c *Controller) nextQuestion() string {
	c.questions++
	return strconv.Itoa(c.questions)
}

// setPINEverySession changes when a phone needs the PIN. Nothing changes when the host refuses, because a session
// started meanwhile.
func (c *Controller) setPINEverySession(on bool, s session.Snapshot) {
	if on == (s.List == nil) {
		return
	}
	if on {
		if !c.sessions.RequirePINAlways() {
			return
		}
	} else {
		// A removal that was not written only holds in the list the host had: reading the disk again would let that
		// phone in without a PIN (RULE-001).
		phones := c.phones
		if phones == nil || len(phones.Unsaved()) == 0 {
			phones = c.config.OpenList()
		}
		if !c.sessions.RequirePINOnce(phones) {
			return
		}
		c.phones = phones
	}
	c.settings.PINEverySession = on
	c.save()
}

// setOption changes an option that only the window uses.
func (c *Controller) setOption(option *bool, on bool) {
	if *option != on {
		*option = on
		c.save()
	}
}

// save keeps the options for the next time. When that fails, they still hold while the program is open.
func (c *Controller) save() {
	err := c.config.Settings.Save(c.settings)
	if err != nil {
		log.Printf("window: the options were not saved: %v", err)
	}
	c.notSaved = err != nil
}

// setStartup changes whether Windows opens the program, and shows what Windows says afterwards.
func (c *Controller) setStartup(on bool) {
	err := c.config.Startup.Set(on)
	if err != nil {
		log.Printf("window: the start with Windows was not changed: %v", err)
	}
	c.startupRefused = err != nil
	c.readStartup()
}

func (c *Controller) readStartup() {
	on, err := c.config.Startup.Enabled()
	if err != nil {
		log.Printf("window: the start with Windows was not read: %v", err)
	}
	c.startup = on && err == nil
}
