// Package search answers the phones that look for the computer on the local network
// (docs/specs/SPEC-012-known-computers.md, "Procura na rede"). It only answers: it never announces the host.
package search

import (
	"context"
	"errors"
	"log"
	"net"
	"net/netip"
	"slices"
	"time"

	"lazy-remote/host-windows/internal/clock"
	"lazy-remote/host-windows/internal/protocol"
)

const (
	// maxAnswers and answerWindow are the limit of SPEC-012, for all the senders together.
	maxAnswers   = 20
	answerWindow = time.Second
	// retryPause keeps a socket whose reads fail at once from spinning the processor.
	retryPause = 100 * time.Millisecond
	// readBuffer holds the largest datagram: a longer one than a question is read whole, neither taken for one nor,
	// as Windows does with a short buffer, turned into a failed read.
	readBuffer = 1 << 16
)

// Socket is what the search needs of a UDP socket; *net.UDPConn is one.
type Socket interface {
	ReadFromUDPAddrPort(p []byte) (int, netip.AddrPort, error)
	WriteToUDPAddrPort(p []byte, to netip.AddrPort) (int, error)
	Close() error
}

// Start opens the socket and answers on it, in the background, until ctx ends. It reports whether the computer can be
// found: when the socket cannot be opened, as with the port in use by another program, the host goes on without it.
func Start(ctx context.Context, open func() (Socket, error), clk clock.Clock, port uint16, identity [32]byte) bool {
	socket, err := open()
	if err != nil {
		log.Printf("search: the computer will not be found on the network: %v", err)
		return false
	}
	go Serve(ctx, socket, clk, port, identity)
	return true
}

// Serve answers the questions that arrive on socket with the TCP port and the identity of the host, until ctx ends or
// the socket is closed. It closes the socket.
func Serve(ctx context.Context, socket Socket, clk clock.Clock, port uint16, identity [32]byte) {
	stop := context.AfterFunc(ctx, func() { _ = socket.Close() })
	defer stop()
	defer socket.Close()

	datagram := make([]byte, readBuffer)
	var answered []uint64 // when each answer of the last window was sent, in monotonic microseconds
	for ctx.Err() == nil {
		n, from, err := socket.ReadFromUDPAddrPort(datagram)
		if errors.Is(err, net.ErrClosed) {
			return
		}
		if err != nil {
			// The next read may work: Windows, for one, can fail the read that follows an answer to a closed port.
			select {
			case <-ctx.Done():
			case <-clk.After(retryPause):
			}
			continue
		}
		// Anything else is ignored without a trace, so that nothing on the network can fill the log.
		question, ok := protocol.DecodeSearchQuestion(datagram[:n])
		if !ok || !protocol.IsAllowedLANAddr(from.Addr()) {
			continue
		}
		now := clk.MonotonicMicros()
		answered = slices.DeleteFunc(answered, func(at uint64) bool {
			return now-at >= uint64(answerWindow.Microseconds())
		})
		if len(answered) >= maxAnswers {
			continue
		}
		answer, err := protocol.EncodeSearchAnswer(
			protocol.SearchAnswer{Nonce: question.Nonce, Port: port, Fingerprint: identity})
		if err != nil {
			log.Printf("search: %v", err)
			return
		}
		answered = append(answered, now)
		// A phone that has gone makes the send fail; it asks again if it comes back.
		_, _ = socket.WriteToUDPAddrPort(answer, from)
	}
}
