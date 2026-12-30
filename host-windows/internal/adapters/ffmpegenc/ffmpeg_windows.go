//go:build windows

// Package ffmpegenc encodes H.264 with an external ffmpeg process (ADR-0002,
// ADR-0009). ffmpeg is optional: the host never distributes it and only uses it
// when an executable is found. Like every adapter, it is verified by manual
// validation, never by an automated test (ADR-0005 rule 6).
package ffmpegenc

import (
	"errors"
	"fmt"
	"io"
	"os/exec"
	"sync"
	"syscall"

	"lazy-remote/host-windows/internal/protocol"
	"lazy-remote/host-windows/internal/video"
)

// createNoWindow is CREATE_NO_WINDOW of processthreadsapi.h.
const createNoWindow = 0x08000000

// Encoder implements video.Encoder by piping BGRA frames to ffmpeg and reading
// the H.264 Annex B packets back.
type Encoder struct {
	mu     sync.Mutex
	path   string
	width  int
	height int
	cmd    *exec.Cmd
	stdin  io.WriteCloser
	done   chan struct{}
	// packets carries one encoded packet per input frame; closed when ffmpeg exits.
	packets chan []byte
	closed  bool
	first   bool
}

// New starts an ffmpeg process at path for frames of width x height.
func New(path string, width, height int) (*Encoder, error) {
	e := &Encoder{path: path}
	if err := e.start(width, height); err != nil {
		return nil, err
	}
	return e, nil
}

// Available reports the ffmpeg executable found on PATH, if any.
func Available() (string, bool) {
	path, err := exec.LookPath("ffmpeg")
	return path, err == nil
}

// Codec returns the H.264 codec identifier.
func (*Encoder) Codec() protocol.Codec { return protocol.CodecH264 }

// Encode writes one frame and returns the next encoded packet. A frame size
// change restarts ffmpeg. A requested keyframe does not: the -g 30 GOP already
// emits an IDR every second, and restarting the process on every request would
// churn when a client retries after a decode error.
func (e *Encoder) Encode(frame video.RawFrame, forceKeyframe bool) ([]byte, bool, error) {
	e.mu.Lock()
	defer e.mu.Unlock()
	if e.closed {
		return nil, false, errors.New("ffmpegenc: encoder closed")
	}
	if len(frame.Pixels) != frame.Width*frame.Height*4 {
		return nil, false, video.ErrInvalidFrame
	}
	if frame.Width != e.width || frame.Height != e.height {
		if err := e.restart(frame.Width, frame.Height); err != nil {
			return nil, false, err
		}
	}
	if _, err := e.stdin.Write(frame.Pixels); err != nil {
		return nil, false, fmt.Errorf("ffmpegenc: write: %w", err)
	}
	packet, ok := <-e.packets
	if !ok {
		return nil, false, errors.New("ffmpegenc: ffmpeg exited")
	}
	keyframe := e.first || video.IsKeyframe(packet)
	e.first = false
	return packet, keyframe, nil
}

// Close stops the ffmpeg process.
func (e *Encoder) Close() error {
	e.mu.Lock()
	defer e.mu.Unlock()
	if e.closed {
		return nil
	}
	e.closed = true
	return e.stop()
}

// start launches ffmpeg for the given frame size.
func (e *Encoder) start(width, height int) error {
	cmd := exec.Command(e.path,
		"-hide_banner", "-loglevel", "error",
		"-f", "rawvideo", "-pix_fmt", "bgra",
		"-s", fmt.Sprintf("%dx%d", width, height), "-r", "30",
		"-i", "pipe:0",
		"-c:v", "libx264", "-preset", "veryfast", "-tune", "zerolatency",
		// Android decoders only take 8-bit 4:2:0; without this x264 picks
		// yuv444p for the BGRA input and the codec refuses the stream (RES-003).
		"-pix_fmt", "yuv420p", "-profile:v", "baseline", "-level", "4.1",
		"-x264-params", "repeat-headers=1:annexb=1:aud=0",
		"-g", "30", "-bf", "0", "-flush_packets", "1",
		"-f", "h264", "pipe:1",
	)
	// ffmpeg is a console program: Windows would open a terminal for it beside a host that has none.
	cmd.SysProcAttr = &syscall.SysProcAttr{CreationFlags: createNoWindow}
	stdin, err := cmd.StdinPipe()
	if err != nil {
		return err
	}
	stdout, err := cmd.StdoutPipe()
	if err != nil {
		return err
	}
	if err := cmd.Start(); err != nil {
		return fmt.Errorf("ffmpegenc: start: %w", err)
	}
	e.cmd, e.stdin = cmd, stdin
	e.width, e.height = width, height
	e.done = make(chan struct{})
	e.packets = make(chan []byte, 2)
	e.first = true
	done := e.done
	packets := e.packets
	go func() {
		defer close(packets)
		buf := make([]byte, 1<<20)
		for {
			n, err := stdout.Read(buf)
			if n > 0 {
				packet := append([]byte(nil), buf[:n]...)
				select {
				case packets <- packet:
				case <-done:
					return
				}
			}
			if err != nil {
				return
			}
		}
	}()
	return nil
}

// restart stops the process and starts a new one.
func (e *Encoder) restart(width, height int) error {
	if err := e.stop(); err != nil {
		return err
	}
	return e.start(width, height)
}

// stop ends the process and waits for it.
func (e *Encoder) stop() error {
	if e.cmd == nil {
		return nil
	}
	close(e.done)
	_ = e.stdin.Close()
	err := e.cmd.Wait()
	e.cmd, e.stdin = nil, nil
	if err != nil {
		var exit *exec.ExitError
		if errors.As(err, &exit) {
			return nil // ffmpeg ended after its pipe closed
		}
		return err
	}
	return nil
}
