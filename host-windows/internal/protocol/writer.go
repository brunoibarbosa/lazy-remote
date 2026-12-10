package protocol

import (
	"errors"
	"io"
	"sync"
)

// ErrWriterClosed indicates an attempt to enqueue a message after the PriorityWriter closed.
var ErrWriterClosed = errors.New("protocol: priority writer closed")

// PriorityWriter implements the host's two-queue outbound scheduler:
// an unbounded control queue (never dropped, always drained first) and a
// single-slot video queue for encoded VideoFrame messages.
type PriorityWriter struct {
	mu           sync.Mutex
	cond         *sync.Cond
	controlQueue [][]byte
	pendingVideo []byte
	closed       bool
}

// NewPriorityWriter creates a ready-to-use PriorityWriter.
func NewPriorityWriter() *PriorityWriter {
	pw := &PriorityWriter{}
	pw.cond = sync.NewCond(&pw.mu)
	return pw
}

// EnqueueControl encodes and appends a non-video message to the priority control queue.
// Control messages are never dropped and are always drained before any pending VideoFrame.
func (pw *PriorityWriter) EnqueueControl(msg Message) error {
	if !IsControlMessage(msg.Type()) {
		return wrapError(ErrInvalidFieldValue, "video frame must be enqueued via EnqueueVideo")
	}
	raw, err := EncodeMessage(msg)
	if err != nil {
		return err
	}
	pw.mu.Lock()
	defer pw.mu.Unlock()
	if pw.closed {
		return ErrWriterClosed
	}
	pw.controlQueue = append(pw.controlQueue, raw)
	pw.cond.Signal()
	return nil
}

// HasPendingVideo reports whether an encoded VideoFrame is currently waiting to be written.
// The capture pipeline uses this to drop newly captured frames before encoding.
func (pw *PriorityWriter) HasPendingVideo() bool {
	pw.mu.Lock()
	defer pw.mu.Unlock()
	return pw.pendingVideo != nil
}

// EnqueueVideo places an encoded VideoFrame into the single-slot video queue.
// It returns accepted=false without overwriting if a video frame is already pending,
// ensuring an already-encoded frame is never discarded.
func (pw *PriorityWriter) EnqueueVideo(frame VideoFrame) (bool, error) {
	raw, err := EncodeMessage(frame)
	if err != nil {
		return false, err
	}
	pw.mu.Lock()
	defer pw.mu.Unlock()
	if pw.closed {
		return false, ErrWriterClosed
	}
	if pw.pendingVideo != nil {
		return false, nil
	}
	pw.pendingVideo = raw
	pw.cond.Signal()
	return true, nil
}

// Close marks the writer closed and wakes any goroutine blocked in WriteNext or Run.
func (pw *PriorityWriter) Close() {
	pw.mu.Lock()
	pw.closed = true
	pw.cond.Broadcast()
	pw.mu.Unlock()
}

// WriteNext writes the single highest-priority queued frame to w.
// It blocks until a message is available or the writer is closed.
// Returns io.EOF when the writer is closed and all queued control frames have been drained.
func (pw *PriorityWriter) WriteNext(w io.Writer) error {
	pw.mu.Lock()
	for len(pw.controlQueue) == 0 && pw.pendingVideo == nil && !pw.closed {
		pw.cond.Wait()
	}

	var raw []byte
	switch {
	case len(pw.controlQueue) > 0:
		raw = pw.controlQueue[0]
		pw.controlQueue = pw.controlQueue[1:]
	case pw.closed:
		pw.mu.Unlock()
		return io.EOF
	default:
		raw = pw.pendingVideo
		pw.pendingVideo = nil
	}
	pw.mu.Unlock()

	_, err := w.Write(raw)
	return err
}

// Run continuously drains frames to w until an I/O error occurs or the writer is closed.
func (pw *PriorityWriter) Run(w io.Writer) error {
	for {
		if err := pw.WriteNext(w); err != nil {
			if errors.Is(err, io.EOF) {
				return nil
			}
			return err
		}
	}
}
