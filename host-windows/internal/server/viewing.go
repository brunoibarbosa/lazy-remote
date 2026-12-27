package server

import (
	"sync"

	"lazy-remote/host-windows/internal/video"
)

// viewingTold is what Config.OnViewing heard last. A connection that was replaced, or that ended, may still be running
// its capture loop, so nothing more of it is told once a newer one was.
type viewingTold struct {
	mu   sync.Mutex
	conn uint64        // the newest connection told of; the session manager numbers them from 1, in order
	last video.Viewing // what was told of it
}

// viewer is whom the capture loop works for: the connection and its session, as the session manager numbers them.
type viewer struct{ conn, session uint64 }

// tellViewing tells what the phone of a connection sees, unless that is what was last told of it.
func (s *Server) tellViewing(who viewer, now video.Viewing) {
	if s.cfg.OnViewing == nil {
		return
	}
	// The lock is held during the call, so that the calls never overlap nor change order.
	s.viewing.mu.Lock()
	defer s.viewing.mu.Unlock()
	if who.conn < s.viewing.conn || who.conn == s.viewing.conn && now == s.viewing.last {
		return
	}
	s.viewing.conn, s.viewing.last = who.conn, now
	s.cfg.OnViewing(who.session, now)
}
