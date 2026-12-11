package server

import (
	"net"
	"sync"
	"time"

	"lazy-remote/host-windows/internal/protocol"
)

// closeWriteTimeout bounds the farewell write; a stuck socket is then closed
// by force (SPEC-006 Cenário 6).
const closeWriteTimeout = 200 * time.Millisecond

// outbound owns every write to one connection: a single goroutine drains the
// priority queues (SPEC-001 "Prioridade de envio no host"), so no caller ever
// blocks on the socket.
type outbound struct {
	queue *protocol.PriorityWriter

	// raw is the TCP connection under conn. Closing it never blocks, unlike
	// tls.Conn.Close, which first tries to write an alert.
	raw  net.Conn
	conn net.Conn

	writeTimeout time.Duration

	mu      sync.Mutex
	closing bool

	once  sync.Once
	done  chan struct{}
	wrote chan struct{}
}

func newOutbound(raw, conn net.Conn, writeTimeout time.Duration) *outbound {
	o := &outbound{
		queue:        protocol.NewPriorityWriter(),
		raw:          raw,
		conn:         conn,
		writeTimeout: writeTimeout,
		done:         make(chan struct{}),
		wrote:        make(chan struct{}, 1),
	}
	go o.run()
	return o
}

func (o *outbound) run() {
	defer close(o.done)
	if err := o.queue.Run(o); err != nil {
		// A failed write is a dropped link: closing wakes the reader.
		_ = o.raw.Close()
	}
}

// Write implements io.Writer for the queue goroutine.
func (o *outbound) Write(p []byte) (int, error) {
	o.mu.Lock()
	if !o.closing {
		_ = o.conn.SetWriteDeadline(time.Now().Add(o.writeTimeout))
	}
	o.mu.Unlock()
	n, err := o.conn.Write(p)
	if err == nil {
		select {
		case o.wrote <- struct{}{}:
		default:
		}
	}
	return n, err
}

// send queues a control message. It fails only when the connection is closing,
// in which case there is nobody left to tell.
func (o *outbound) send(msg protocol.Message) {
	_ = o.queue.EnqueueControl(msg)
}

// close writes the queued control messages and then last, within
// closeWriteTimeout, drops any pending video and closes the socket. It is safe
// to call twice; only the first call writes.
func (o *outbound) close(last protocol.Message) {
	o.once.Do(func() {
		if last != nil {
			o.send(last)
		}
		o.queue.Close()

		o.mu.Lock()
		o.closing = true
		_ = o.conn.SetWriteDeadline(time.Now().Add(closeWriteTimeout))
		o.mu.Unlock()

		timer := time.NewTimer(closeWriteTimeout)
		defer timer.Stop()
		select {
		case <-o.done:
		case <-timer.C:
		}
		_ = o.raw.Close()
		<-o.done
	})
}
