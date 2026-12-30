//go:build windows

package winconsole

import (
	"context"
	"errors"
	"fmt"
	"io"
	"log"
	"os"
	"os/signal"
	"sync"
	"sync/atomic"
	"syscall"
	"time"
	"unicode/utf8"
	"unsafe"
)

var (
	procAllocConsole            = kernel32.NewProc("AllocConsole")
	procSetConsoleTitleW        = kernel32.NewProc("SetConsoleTitleW")
	procSetStdHandle            = kernel32.NewProc("SetStdHandle")
	procSetConsoleCtrlHandler   = kernel32.NewProc("SetConsoleCtrlHandler")
	procFlushConsoleInputBuffer = kernel32.NewProc("FlushConsoleInputBuffer")
	procReadConsoleInputW       = kernel32.NewProc("ReadConsoleInputW")
)

const (
	// The events from this one on (close, logoff and shutdown) end the process when their handler returns.
	ctrlCloseEvent = 2
	// endTimeout is less than the 5 seconds after which Windows ends a process whose window is being closed.
	endTimeout = 4 * time.Second

	keyEvent      = 1
	keyPollMillis = 100
)

var (
	// endAsked is set once the user asks the program to end, which WaitKey must not sit through.
	endAsked atomic.Bool
	// lastKey is set by WaitKey, for what Keys gives to end.
	lastKey atomic.Bool
	// reading is held by whoever reads the terminal, one at a time.
	reading sync.Mutex
)

// Open gives the program a terminal window of its own, with that title, and makes it os.Stdin, os.Stdout, os.Stderr
// and the output of the log. A program built with -H windowsgui starts without one; a program that already has a
// terminal keeps it as it is.
func Open(title string) error {
	name, err := syscall.UTF16PtrFromString(title)
	if err != nil {
		return fmt.Errorf("winconsole: the title: %w", err)
	}
	if ok, _, err := procAllocConsole.Call(); ok == 0 {
		// A process has one console at most: this is how Windows refuses a second one.
		if errors.Is(err, syscall.ERROR_ACCESS_DENIED) {
			return nil
		}
		return fmt.Errorf("winconsole: AllocConsole: %w", err)
	}
	in, err := os.OpenFile("CONIN$", os.O_RDWR, 0)
	if err != nil {
		return fmt.Errorf("winconsole: %w", err)
	}
	out, err := os.OpenFile("CONOUT$", os.O_RDWR, 0)
	if err != nil {
		return fmt.Errorf("winconsole: %w", err)
	}
	os.Stdin, os.Stdout, os.Stderr = in, out, out
	log.SetOutput(out)
	// The handles of the process too: the Go runtime writes the report of a crash to the one of errors.
	handles := map[int]*os.File{syscall.STD_INPUT_HANDLE: in, syscall.STD_OUTPUT_HANDLE: out,
		syscall.STD_ERROR_HANDLE: out}
	for id, f := range handles {
		if ok, _, err := procSetStdHandle.Call(uintptr(id), f.Fd()); ok == 0 {
			log.Printf("winconsole: SetStdHandle: %v", err)
		}
	}
	if ok, _, err := procSetConsoleTitleW.Call(uintptr(unsafe.Pointer(name))); ok == 0 {
		log.Printf("winconsole: SetConsoleTitleW: %v", err)
	}
	// A program started by one that ignores Ctrl+C inherits that: in a terminal of its own, Ctrl+C has to end it.
	if ok, _, err := procSetConsoleCtrlHandler.Call(0, 0); ok == 0 {
		log.Printf("winconsole: SetConsoleCtrlHandler: %v", err)
	}
	return nil
}

// NotifyEnd returns a context that ends with parent and with Ctrl+C, Ctrl+Break, the terminal window being closed or
// the SIGTERM of the Go runtime. Call it once, after Open: the handler that the runtime registered when the process
// started doesn't reach a terminal created later.
//
// Windows ends the process as soon as the handler of a closed window returns, so the handler waits for finished, for 4
// seconds at most. Call finished once the program ended in order and nothing is left to do.
func NotifyEnd(parent context.Context) (ctx context.Context, finished func()) {
	signalled, stop := signal.NotifyContext(parent, os.Interrupt, syscall.SIGTERM)
	ctx, cancel := context.WithCancel(signalled)
	done := make(chan struct{})
	handler := syscall.NewCallback(func(event uint32) uintptr {
		endAsked.Store(true)
		cancel()
		if event >= ctrlCloseEvent {
			select {
			case <-done:
			case <-time.After(endTimeout):
			}
		}
		return 1
	})
	if ok, _, err := procSetConsoleCtrlHandler.Call(handler, 1); ok == 0 {
		log.Printf("winconsole: SetConsoleCtrlHandler: %v", err)
	}
	return ctx, sync.OnceFunc(func() {
		close(done)
		cancel()
		stop()
	})
}

// inputRecord mirrors INPUT_RECORD, with names only for what a key uses.
type inputRecord struct {
	eventType uint16
	_         uint16
	keyDown   int32
	_         uint16 // the repeat count
	key       uint16 // the virtual-key code
	_         uint16 // the scan code
	char      uint16
	_         uint32 // the control keys
}

var _ [20]byte = [unsafe.Sizeof(inputRecord{})]byte{}

// Keys gives what the user types in the terminal, without Enter, and ends when WaitKey is called. A stdin that is not a
// terminal is given as it is.
//
// Reading os.Stdin instead would leave a read waiting, and Windows hands the next key to it even after CancelIoEx ended
// that read: the first key would be lost for WaitKey.
func Keys() io.Reader {
	input, ok := terminalInput()
	if !ok {
		return os.Stdin
	}
	return &keys{input: input}
}

type keys struct {
	input syscall.Handle
	left  []byte // of the last key, what didn't fit in the read
}

func (k *keys) Read(p []byte) (int, error) {
	if len(p) == 0 {
		return 0, nil
	}
	reading.Lock()
	defer reading.Unlock()
	for len(k.left) == 0 {
		key, ok := nextKey(k.input, &lastKey)
		if !ok {
			return 0, io.EOF
		}
		if key.char != 0 {
			k.left = utf8.AppendRune(nil, rune(key.char))
		}
	}
	n := copy(p, k.left)
	k.left = k.left[n:]
	return n, nil
}

// WaitKey waits for any key, without Enter; nothing else reads the terminal from then on. It returns at once without a
// terminal, and also when the user asks the program to end, which Ctrl+C and closing the window do without any key.
func WaitKey() {
	input, ok := terminalInput()
	if !ok {
		return
	}
	// Whoever was reading lets go within keyPollMillis. A key pressed until then was not meant for what the user is only
	// starting to read: it doesn't count.
	lastKey.Store(true)
	reading.Lock()
	defer reading.Unlock()
	if ok, _, err := procFlushConsoleInputBuffer.Call(uintptr(input)); ok == 0 {
		log.Printf("winconsole: FlushConsoleInputBuffer: %v", err)
	}
	for {
		if key, ok := nextKey(input, &endAsked); !ok || !modifier(key.key) {
			return
		}
	}
}

// terminalInput returns the input of the terminal, unless stdin is something else.
func terminalInput() (input syscall.Handle, ok bool) {
	input = syscall.Handle(os.Stdin.Fd())
	var mode uint32
	return input, syscall.GetConsoleMode(input, &mode) == nil
}

// nextKey takes the next key that is pressed. It reports false once stop is set, or when Windows gives no more keys. Its
// caller holds reading, so that nothing empties the input between the wait and the read, which would then wait for
// another event without looking at stop.
func nextKey(input syscall.Handle, stop *atomic.Bool) (key inputRecord, ok bool) {
	for {
		event, err := syscall.WaitForSingleObject(input, keyPollMillis)
		if stop.Load() {
			return inputRecord{}, false
		}
		if event == uint32(syscall.WAIT_TIMEOUT) {
			continue
		}
		if err != nil {
			log.Printf("winconsole: WaitForSingleObject: %v", err)
			return inputRecord{}, false
		}
		var record inputRecord
		var read uint32
		if ok, _, err := procReadConsoleInputW.Call(uintptr(input), uintptr(unsafe.Pointer(&record)), 1,
			uintptr(unsafe.Pointer(&read))); ok == 0 {
			log.Printf("winconsole: ReadConsoleInputW: %v", err)
			return inputRecord{}, false
		}
		if record.eventType == keyEvent && record.keyDown != 0 {
			return record, true
		}
	}
}

// modifier reports whether a key only changes what others do: Shift, Ctrl, Alt, the Windows keys and the locks.
// Pressing one to switch to another window, or to take a picture of the message, must not close it.
func modifier(key uint16) bool {
	switch key {
	case 0x10, 0x11, 0x12, 0x14, 0x5B, 0x5C, 0x90, 0x91:
		return true
	}
	return false
}
