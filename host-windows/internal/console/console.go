// Package console renders the host terminal interface approved in
// docs/specs/SPEC-002 and SPEC-006, and reads the local commands R (revoke)
// and Q (quit).
package console

import (
	"bufio"
	"fmt"
	"io"
	"strings"
	"sync"
	"time"

	"lazy-remote/host-windows/internal/session"
)

// Console implements session.Observer for the host terminal.
type Console struct {
	out io.Writer
	mu  sync.Mutex
}

// New creates a Console writing to out.
func New(out io.Writer) *Console {
	return &Console{out: out}
}

// OnStateChange renders the current session state on a single rewritten line.
func (c *Console) OnStateChange(s session.Snapshot) {
	c.mu.Lock()
	defer c.mu.Unlock()
	switch s.State {
	case session.Waiting:
		if s.HasPIN {
			remaining := s.PIN.Remaining.Round(time.Second)
			if remaining < 0 {
				remaining = 0
			}
			fmt.Fprintf(c.out, "\r\x1b[2KWaiting for client  PIN: %s  (expira em %s)\n", s.PIN.Digits, remaining)
		} else {
			fmt.Fprint(c.out, "\r\x1b[2KWaiting for client\n")
		}
	case session.Active:
		fmt.Fprintf(c.out, "\r\x1b[2KSession active with %s since %s\n", s.Peer, s.Since.Format("15:04:05"))
	case session.AwaitingReconnect:
		until := ""
		if !s.ReconnectUntil.IsZero() {
			until = " until " + s.ReconnectUntil.Format("15:04:05")
		}
		fmt.Fprintf(c.out, "\r\x1b[2KWaiting for reconnect%s\n", until)
	default:
		fmt.Fprintf(c.out, "\r\x1b[2KState %s\n", s.State)
	}
}

// OnNotice renders an approved terminal notice.
func (c *Console) OnNotice(n session.Notice) {
	c.mu.Lock()
	defer c.mu.Unlock()
	switch n {
	case session.NoticeEndedByHost:
		fmt.Fprint(c.out, "\r\x1b[2KSession ended by host.\n")
	case session.NoticeEndedByClient:
		fmt.Fprint(c.out, "\r\x1b[2KSession ended by client.\n")
	}
}

// ReadCommands reads lines from r: "R" revokes the session and "Q" quits.
// Ctrl+C is handled by the process signal handler.
func (c *Console) ReadCommands(r io.Reader, revoke, quit func()) {
	scanner := bufio.NewScanner(r)
	for scanner.Scan() {
		switch strings.ToUpper(strings.TrimSpace(scanner.Text())) {
		case "R":
			if revoke != nil {
				revoke()
			}
		case "Q":
			if quit != nil {
				quit()
			}
			return
		}
	}
}
