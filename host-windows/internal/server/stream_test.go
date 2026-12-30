package server

import (
	"bytes"
	"errors"
	"sync"
	"testing"
	"time"

	"lazy-remote/host-windows/internal/fakes"
	"lazy-remote/host-windows/internal/protocol"
	"lazy-remote/host-windows/internal/session"
	"lazy-remote/host-windows/internal/video"
)

// These tests follow what is on the phone's screen: each monitor shows one letter, and the encoded frame is that letter.

const frameInterval = time.Second / 30

// waitUntil polls cond for up to 2 s.
func waitUntil(t *testing.T, what string, cond func() bool) {
	t.Helper()
	deadline := time.Now().Add(2 * time.Second)
	for !cond() {
		if time.Now().After(deadline) {
			t.Fatalf("timeout waiting for %s", what)
		}
		time.Sleep(time.Millisecond)
	}
}

// screen behaves like the DXGI capturer: every frame carries the pixels, and Changed is true only on the first capture
// after the content or the region changed.
type screen struct {
	mu       sync.Mutex
	letters  map[video.Rect]byte
	restless bool // the content changes at every capture
	region   video.Rect
	seen     byte
	pending  bool // captured, and the frame tick has not ended
	ticks    int
}

func (s *screen) Capture(region video.Rect) (video.RawFrame, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.restless {
		s.letters[region]++
	}
	letter := s.letters[region]
	changed := region != s.region || letter != s.seen
	s.region, s.seen, s.pending = region, letter, true
	return video.RawFrame{
		Width: region.W, Height: region.H, Stride: region.W * 4,
		Pixels: bytes.Repeat([]byte{letter}, region.W*region.H*4), Changed: changed,
	}, nil
}

// Cursor is the last thing the capture loop asks for in a frame tick.
func (s *screen) Cursor() (video.CursorState, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.pending {
		s.pending = false
		s.ticks++
	}
	return video.CursorState{}, nil
}

func (*screen) Close() error { return nil }

func (s *screen) show(region video.Rect, letter byte) {
	s.mu.Lock()
	s.letters[region] = letter
	s.mu.Unlock()
}

func (s *screen) ended() int {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.ticks
}

// letterEncoder is a JPEG encoder that refuses a frame without pixels, as the real one does. A test keeps it busy by
// holding its lock.
type letterEncoder struct {
	busy     sync.Mutex
	failNext bool // guarded by busy

	mu      sync.Mutex
	started int
	forced  int
}

func (*letterEncoder) Codec() protocol.Codec { return protocol.CodecJPEG }
func (*letterEncoder) Close() error          { return nil }

func (e *letterEncoder) Encode(frame video.RawFrame, force bool) ([]byte, bool, error) {
	e.mu.Lock()
	e.started++
	if force {
		e.forced++
	}
	e.mu.Unlock()
	e.busy.Lock()
	defer e.busy.Unlock()
	if e.failNext {
		e.failNext = false
		return nil, false, errors.New("encoding failed")
	}
	if len(frame.Pixels) == 0 {
		return nil, false, video.ErrInvalidFrame
	}
	return []byte{frame.Pixels[0]}, true, nil
}

func (e *letterEncoder) calls() int {
	e.mu.Lock()
	defer e.mu.Unlock()
	return e.started
}

// keyframes counts the frames that had to be keyframes.
func (e *letterEncoder) keyframes() int {
	e.mu.Lock()
	defer e.mu.Unlock()
	return e.forced
}

type streamHost struct {
	host
	t       *testing.T
	screen  *screen
	encoder *letterEncoder
	clock   *fakes.FakeClock
}

func newStreamHost(t *testing.T, layout video.Layout, letters map[video.Rect]byte) streamHost {
	t.Helper()
	h := streamHost{host: newHost(t), t: t, screen: &screen{letters: letters}, encoder: &letterEncoder{}}
	h.clock = h.srv.cfg.Clock.(*fakes.FakeClock)
	h.srv.cfg.Displays = fakes.NewFakeDisplays(layout)
	h.srv.cfg.Capturer, h.srv.cfg.Encoder = h.screen, h.encoder
	return h
}

// tick runs one frame of the capture loop to its end. The phone must have taken the previous frame, because the host
// captures nothing while one is waiting to be sent.
func (h streamHost) tick() {
	h.t.Helper()
	waitUntil(h.t, "the frame timer", func() bool { return h.clock.Due(frameInterval) })
	before := h.screen.ended()
	h.clock.Advance(frameInterval)
	waitUntil(h.t, "the end of a frame tick", func() bool { return h.screen.ended() > before })
}

// run lets the video go on until cond is true.
func (h streamHost) run(what string, cond func() bool) {
	h.t.Helper()
	stop := pumpClock(h.clock, frameInterval)
	defer stop()
	waitUntil(h.t, what, cond)
}

// choose selects a monitor and waits until the host has read the message. It uses the input sequence number seq.
func (h streamHost) choose(p *peer, source uint8, seq uint32, acknowledged func(uint32) bool) {
	h.t.Helper()
	p.send(protocol.MonitorSelect{Source: source}, protocol.ReleaseAll{Seq: seq})
	waitUntil(h.t, "the selection to be read", func() bool { return acknowledged(seq) })
}

// phone reads everything the host sends, as the app does.
type phone struct {
	mu      sync.Mutex
	configs []protocol.StreamConfig
	frames  []protocol.VideoFrame
	states  []protocol.VideoStateCode
	acked   uint32
}

func (p *peer) watch() *phone {
	seen := &phone{}
	go func() {
		for {
			msg, err := protocol.ReadMessage(p.conn)
			if err != nil {
				return
			}
			seen.mu.Lock()
			switch m := msg.(type) {
			case protocol.StreamConfig:
				seen.configs = append(seen.configs, m)
			case protocol.VideoFrame:
				seen.frames = append(seen.frames, m)
			case protocol.VideoState:
				seen.states = append(seen.states, m.State)
			case protocol.InputAck:
				seen.acked = m.LastSeq
			}
			seen.mu.Unlock()
		}
	}()
	return seen
}

func (v *phone) acknowledged(seq uint32) bool {
	v.mu.Lock()
	defer v.mu.Unlock()
	return v.acked >= seq
}

// config waits for the n-th StreamConfig, counting from 1.
func (v *phone) config(t *testing.T, n int) uint32 {
	t.Helper()
	waitUntil(t, "a StreamConfig", func() bool {
		v.mu.Lock()
		defer v.mu.Unlock()
		return len(v.configs) >= n
	})
	v.mu.Lock()
	defer v.mu.Unlock()
	return v.configs[n-1].ConfigID
}

// letters returns the images received for a configuration.
func (v *phone) letters(config uint32) string {
	v.mu.Lock()
	defer v.mu.Unlock()
	var shown []byte
	for _, frame := range v.frames {
		if frame.ConfigID == config {
			shown = append(shown, frame.Data[0])
		}
	}
	return string(shown)
}

// twins is a pair of monitors with the same size, whose frames cannot be told apart by their dimensions.
func twins() (layout video.Layout, left, right video.Rect) {
	left, right = video.Rect{W: 64, H: 64}, video.Rect{X: 64, W: 64, H: 64}
	return video.Layout{
		Virtual: video.Rect{W: 128, H: 64},
		Monitors: []video.Monitor{
			{Index: 1, Bounds: left, ScalePercent: 100, Primary: true},
			{Index: 2, Bounds: right, ScalePercent: 100},
		},
	}, left, right
}

// SPEC-003 AC-3: a host too slow to encode every frame drops some of them, but never the last state of the screen.
func TestLastChangeSurvivesABusyEncoder(t *testing.T) {
	layout := singleLayout(64, 64)
	h := newStreamHost(t, layout, map[video.Rect]byte{layout.Virtual: 'A'})
	p := connect(t, h.srv)
	p.authenticate(h.pin)
	app := p.watch()
	config := app.config(t, 1)

	h.encoder.busy.Lock()
	h.tick()
	waitUntil(t, "the first encode", func() bool { return h.encoder.calls() == 1 })
	h.screen.show(layout.Virtual, 'B')
	h.tick() // waits for the encoder
	h.screen.show(layout.Virtual, 'C')
	h.tick() // dropped, and the screen does not change again
	h.encoder.busy.Unlock()

	h.run("the last change on the phone", func() bool { return bytes.HasSuffix([]byte(app.letters(config)), []byte("CC")) })
}

// SPEC-003 AC-4: a keyframe asked for while the encoder is busy is not lost with the frame that was to carry it.
func TestKeyframeRequestSurvivesABusyEncoder(t *testing.T) {
	layout := singleLayout(64, 64)
	h := newStreamHost(t, layout, map[video.Rect]byte{layout.Virtual: 'A'})
	p := connect(t, h.srv)
	p.authenticate(h.pin)
	app := p.watch()

	h.encoder.busy.Lock()
	h.tick() // the keyframe that starts the stream
	waitUntil(t, "the first encode", func() bool { return h.encoder.keyframes() == 1 })
	h.tick() // waits for the encoder
	p.send(protocol.KeyframeRequest{}, protocol.ReleaseAll{Seq: 1})
	waitUntil(t, "the request to be read", func() bool { return app.acknowledged(1) })
	h.tick() // dropped, with the request
	h.encoder.busy.Unlock()

	h.run("the requested keyframe", func() bool { return h.encoder.keyframes() == 2 })
}

// SPEC-003 AC-19: the image of the previous monitor never goes out as if it were the chosen one. In Direct mode the user
// would click on something else.
func TestSwitchNeverShowsThePreviousMonitor(t *testing.T) {
	layout, left, right := twins()
	h := newStreamHost(t, layout, map[video.Rect]byte{layout.Virtual: 'V', left: '1', right: '2'})
	p := connect(t, h.srv)
	p.authenticate(h.pin)
	app := p.watch()
	app.config(t, 1)

	h.encoder.busy.Lock()
	h.choose(p, 1, 1, app.acknowledged)
	h.tick()
	waitUntil(t, "the first encode", func() bool { return h.encoder.calls() == 1 })
	h.screen.show(left, 'a')
	h.tick() // waits for the encoder
	h.choose(p, 2, 2, app.acknowledged)
	h.tick() // the first image of the right monitor is dropped
	chosen := app.config(t, 3)
	h.encoder.busy.Unlock()

	h.run("the chosen monitor on the phone", func() bool { return len(app.letters(chosen)) >= 5 })
	if shown := app.letters(chosen); shown[:5] != "22222" {
		t.Fatalf("images sent as monitor 2: %q, want only its own", shown)
	}
}

// SPEC-003 AC-19: the chosen monitor shows up even when its screen is still and the phone was receiving another frame.
func TestSwitchToAStillMonitorGetsAnImage(t *testing.T) {
	layout, left, right := twins()
	h := newStreamHost(t, layout, map[video.Rect]byte{layout.Virtual: 'V', left: '1', right: '2'})
	p := connect(t, h.srv)
	p.authenticate(h.pin)
	p.nextStreamConfig()
	acknowledged := func(seq uint32) bool {
		p.readUntil(func(msg protocol.Message) bool {
			ack, ok := msg.(protocol.InputAck)
			return ok && ack.LastSeq == seq
		})
		return true
	}

	h.encoder.busy.Lock()
	h.choose(p, 1, 1, acknowledged)
	h.tick()
	p.nextStreamConfig()
	waitUntil(t, "the first encode", func() bool { return h.encoder.calls() == 1 })
	h.screen.show(left, 'a')
	h.tick() // waits for the encoder
	h.choose(p, 2, 2, acknowledged)
	h.tick() // the first image of the right monitor is dropped
	h.encoder.busy.Unlock()
	// Both images of the left monitor are encoded before the phone reads anything else.
	waitUntil(t, "the second encode", func() bool { return h.encoder.calls() == 2 })
	h.encoder.busy.Lock()
	h.encoder.busy.Unlock() // waits for the encode under way

	app := p.watch()
	chosen := app.config(t, 1)
	h.run("the chosen monitor on the phone", func() bool { return len(app.letters(chosen)) >= 1 })
	if shown := app.letters(chosen); shown[0] != '2' {
		t.Fatalf("images sent as monitor 2: %q, want only its own", shown)
	}
}

// SPEC-003 AC-19: the same, when the first image of the chosen monitor cannot be encoded.
func TestFailedEncodeDoesNotBringBackThePreviousMonitor(t *testing.T) {
	layout, left, right := twins()
	h := newStreamHost(t, layout, map[video.Rect]byte{layout.Virtual: 'V', left: '1', right: '2'})
	captureLog(t) // the failure is logged
	p := connect(t, h.srv)
	p.authenticate(h.pin)
	app := p.watch()
	h.choose(p, 1, 1, app.acknowledged)
	h.run("the left monitor on the phone", func() bool { return len(app.letters(app.config(t, 2))) >= 1 })

	h.encoder.busy.Lock()
	encoded := h.encoder.calls()
	h.choose(p, 2, 2, app.acknowledged)
	h.tick()
	waitUntil(t, "the first encode of the right monitor", func() bool { return h.encoder.calls() == encoded+1 })
	h.tick() // the screen is still: nothing to encode, and it waits behind the one that will fail
	h.encoder.failNext = true
	h.encoder.busy.Unlock()

	chosen := app.config(t, 3)
	h.run("the chosen monitor on the phone", func() bool { return len(app.letters(chosen)) >= 5 })
	if shown := app.letters(chosen); shown[:5] != "22222" {
		t.Fatalf("images sent as monitor 2: %q, want only its own", shown)
	}
}

// SPEC-001 AC-12 and SPEC-003 AC-4, with the default codec: a still screen reports no change to the new connection, and
// the phone gets its image all the same.
func TestStillScreenIsSentAgainAfterAReconnection(t *testing.T) {
	layout := singleLayout(64, 64)
	h := newStreamHost(t, layout, map[video.Rect]byte{layout.Virtual: 'A'})
	first := connect(t, h.srv)
	accepted := first.authenticate(h.pin)
	app := first.watch()
	h.run("the image of the first connection", func() bool { return len(app.letters(app.config(t, 1))) >= 2 })
	_ = first.conn.Close()
	first.waitDone()
	waitForState(t, h.sessions, session.AwaitingReconnect)

	second := connect(t, h.srv)
	second.authenticate(protocol.ResumeRequest{Token: accepted.Token})
	app = second.watch()
	config := app.config(t, 1)
	h.run("the image of the second connection", func() bool { return len(app.letters(config)) >= 1 })
	if shown := app.letters(config); shown[0] != 'A' {
		t.Fatalf("image after the reconnection = %q, want A", shown)
	}
}

// SPEC-001 AC-6 and SPEC-003 AC-2: with a frame still waiting to be sent, nothing else is encoded, even if the screen
// changes all the time.
func TestPendingVideoSkipsEncoding(t *testing.T) {
	layout := singleLayout(64, 64)
	h := newStreamHost(t, layout, map[video.Rect]byte{layout.Virtual: 'A'})
	h.screen.restless = true
	p := connect(t, h.srv)
	p.authenticate(h.pin)
	p.streamConfig()

	for range 12 { // the client never reads
		waitUntil(t, "the frame timer", func() bool { return h.clock.Due(frameInterval) })
		time.Sleep(10 * time.Millisecond)
		h.clock.Advance(frameInterval)
	}
	// One waits, another may already be in the socket, and one more may have been captured before the last was ready.
	if got := h.encoder.calls(); got < 1 || got > 3 {
		t.Fatalf("encoded %d frames for a client that reads nothing, want at most 3", got)
	}
}
