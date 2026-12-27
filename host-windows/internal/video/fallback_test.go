package video_test

import (
	"errors"
	"strings"
	"testing"

	"lazy-remote/host-windows/internal/video"
)

// fakeCapturer returns one result per Capture call, then repeats the last one.
type fakeCapturer struct {
	errs      []error
	calls     int
	cursors   int
	cursor    video.CursorState
	cursorErr error
	closed    bool
}

func (f *fakeCapturer) Capture(video.Rect) (video.RawFrame, error) {
	i := f.calls
	f.calls++
	if i >= len(f.errs) {
		i = len(f.errs) - 1
	}
	if i >= 0 && f.errs[i] != nil {
		return video.RawFrame{}, f.errs[i]
	}
	return video.RawFrame{Width: 2, Height: 2, Pixels: []byte{1, 2, 3, 4}, Changed: true}, nil
}

func (f *fakeCapturer) Cursor() (video.CursorState, error) {
	f.cursors++
	if f.cursors == 1 && f.cursorErr != nil {
		return video.CursorState{}, f.cursorErr
	}
	return f.cursor, nil
}

func (f *fakeCapturer) Close() error {
	f.closed = true
	return nil
}

func newFallback(primary, secondary *fakeCapturer) (*video.Fallback, *[]error) {
	var logged []error
	f := &video.Fallback{
		Primary:   primary,
		Secondary: secondary,
		OnFallback: func(err error) {
			logged = append(logged, err)
		},
	}
	return f, &logged
}

// TestFallbackUsesPrimary verifies the primary capturer is the normal path.
func TestFallbackUsesPrimary(t *testing.T) {
	primary, secondary := &fakeCapturer{}, &fakeCapturer{}
	f, logged := newFallback(primary, secondary)
	frame, err := f.Capture(video.Rect{W: 2, H: 2})
	if err != nil || frame.Width != 2 {
		t.Fatalf("Capture = %v, %v", frame, err)
	}
	if secondary.calls != 0 {
		t.Fatalf("secondary called %d times, want 0", secondary.calls)
	}
	if len(*logged) != 0 {
		t.Fatalf("OnFallback called %d times, want 0", len(*logged))
	}
}

// TestFallbackOnPrimaryFailure verifies the secondary captures the region and the
// fallback is announced once per episode (SPEC-003, "Erros").
func TestFallbackOnPrimaryFailure(t *testing.T) {
	primaryErr := errors.New("dxgi: DuplicateOutput: 0x887a0004")
	primary := &fakeCapturer{errs: []error{primaryErr, primaryErr}}
	secondary := &fakeCapturer{}
	f, logged := newFallback(primary, secondary)
	for i := 0; i < 2; i++ {
		if _, err := f.Capture(video.Rect{W: 2, H: 2}); err != nil {
			t.Fatalf("Capture %d: %v", i, err)
		}
	}
	if secondary.calls != 2 {
		t.Fatalf("secondary called %d times, want 2", secondary.calls)
	}
	if len(*logged) != 1 || (*logged)[0] != primaryErr {
		t.Fatalf("OnFallback = %v, want the primary error once", *logged)
	}
}

// TestFallbackNewEpisodeAfterRecovery verifies a later failure is announced again.
func TestFallbackNewEpisodeAfterRecovery(t *testing.T) {
	primaryErr := errors.New("dxgi: no output available")
	primary := &fakeCapturer{errs: []error{primaryErr, nil, primaryErr}}
	secondary := &fakeCapturer{}
	f, logged := newFallback(primary, secondary)
	for i := 0; i < 3; i++ {
		if _, err := f.Capture(video.Rect{W: 2, H: 2}); err != nil {
			t.Fatalf("Capture %d: %v", i, err)
		}
	}
	if len(*logged) != 2 {
		t.Fatalf("OnFallback called %d times, want 2 (one per episode)", len(*logged))
	}
}

// TestFallbackKeepsProtectedScreen verifies a protected screen is not captured by
// the secondary: it becomes VideoState(3), not a frame (SPEC-003, "Tela protegida").
func TestFallbackKeepsProtectedScreen(t *testing.T) {
	primary := &fakeCapturer{errs: []error{video.ErrProtectedScreen}}
	secondary := &fakeCapturer{}
	f, _ := newFallback(primary, secondary)
	_, err := f.Capture(video.Rect{W: 2, H: 2})
	if !errors.Is(err, video.ErrProtectedScreen) {
		t.Fatalf("Capture error = %v, want ErrProtectedScreen", err)
	}
	if secondary.calls != 0 {
		t.Fatalf("secondary called %d times, want 0 for a protected screen", secondary.calls)
	}
}

// TestFallbackBothFail verifies neither capturer working is reported with both reasons.
func TestFallbackBothFail(t *testing.T) {
	primary := &fakeCapturer{errs: []error{errors.New("dxgi: lost")}}
	secondary := &fakeCapturer{errs: []error{errors.New("gdi: BitBlt failed")}}
	f, _ := newFallback(primary, secondary)
	_, err := f.Capture(video.Rect{W: 2, H: 2})
	if err == nil {
		t.Fatal("Capture succeeded, want an error")
	}
	for _, want := range []string{"dxgi: lost", "gdi: BitBlt failed"} {
		if !strings.Contains(err.Error(), want) {
			t.Fatalf("Capture error %q does not mention %q", err, want)
		}
	}
}

// TestFallbackCursorAndClose verifies the cursor falls back too and both are closed.
func TestFallbackCursorAndClose(t *testing.T) {
	primary := &fakeCapturer{cursorErr: errors.New("dxgi: GetCursorInfo")}
	secondary := &fakeCapturer{cursor: video.CursorState{X: 7, Y: 9, Visible: true}}
	f, _ := newFallback(primary, secondary)
	cursor, err := f.Cursor()
	if err != nil || cursor.X != 7 || cursor.Y != 9 {
		t.Fatalf("Cursor = %v, %v; want the secondary's cursor", cursor, err)
	}
	if err := f.Close(); err != nil {
		t.Fatalf("Close: %v", err)
	}
	if !primary.closed || !secondary.closed {
		t.Fatal("Close did not close both capturers")
	}
}

// SPEC-014 AC-26: the window takes its warning away when the normal capture works again: once for each episode that was
// announced, and never without one.
func TestFallbackAnnouncesTheRecovery(t *testing.T) {
	broken := errors.New("dxgi: no output available")
	protected := video.ErrProtectedScreen
	cases := []struct {
		name               string
		primary, secondary []error
		want               []string // after each capture: the calls made so far
	}{
		{"never failed", []error{nil, nil}, []error{nil}, []string{"", ""}},
		{"one episode", []error{broken, broken, nil, nil}, []error{nil}, []string{"F", "F", "FR", "FR"}},
		{"two episodes", []error{broken, nil, broken, nil}, []error{nil}, []string{"F", "FR", "FRF", "FRFR"}},
		{"protected screen in the episode", []error{broken, protected, nil}, []error{nil}, []string{"F", "F", "FR"}},
		{"protected screen only", []error{protected, nil}, []error{nil}, []string{"", ""}},
		{"nothing worked", []error{broken, nil}, []error{broken}, []string{"", ""}},
	}
	for _, tc := range cases {
		calls := ""
		f := &video.Fallback{
			Primary:    &fakeCapturer{errs: tc.primary},
			Secondary:  &fakeCapturer{errs: tc.secondary},
			OnFallback: func(error) { calls += "F" },
			OnRecovery: func() { calls += "R" },
		}
		for i, want := range tc.want {
			_, _ = f.Capture(video.Rect{W: 2, H: 2})
			if calls != want {
				t.Errorf("%s, capture %d: calls = %q, want %q", tc.name, i+1, calls, want)
			}
		}
	}
}
