package console

import (
	"context"
	"io"
	"strings"
	"sync"
	"testing"
	"time"

	"lazy-remote/host-windows/internal/fakes"
	"lazy-remote/host-windows/internal/lan"
	"lazy-remote/host-windows/internal/pairing"
	"lazy-remote/host-windows/internal/session"
)

// computer has the interfaces that lan.Watch reads in a test.
type computer struct {
	mu         sync.Mutex
	interfaces []lan.Interface
}

func (c *computer) set(interfaces ...lan.Interface) {
	c.mu.Lock()
	defer c.mu.Unlock()
	c.interfaces = interfaces
}

func (c *computer) read() ([]lan.Interface, error) {
	c.mu.Lock()
	defer c.mu.Unlock()
	return c.interfaces, nil
}

// up is an interface that is up with this address, and with a default route when its metric is given.
func up(address string, defaultRoutes ...uint32) lan.Interface {
	return lan.Interface{Up: true, Addresses: ips(address), DefaultRoutes: defaultRoutes, Metric: 25}
}

func (o *output) writes() int {
	o.mu.Lock()
	defer o.mu.Unlock()
	return strings.Count(o.b.String(), clearScreen)
}

// armed waits until the watcher of the network waits for its next reading, which has to come within d.
func armed(t *testing.T, clk *fakes.FakeClock, d time.Duration) {
	t.Helper()
	deadline := time.Now().Add(2 * time.Second)
	for !clk.Due(d) {
		if time.Now().After(deadline) {
			t.Fatalf("no reading of the network within %v", d)
		}
		time.Sleep(time.Millisecond)
	}
}

// inBackground runs f until the test ends.
func inBackground(t *testing.T, f func(context.Context)) {
	t.Helper()
	ctx, cancel := context.WithCancel(context.Background())
	done := make(chan struct{})
	go func() {
		defer close(done)
		f(ctx)
	}()
	t.Cleanup(func() {
		cancel()
		<-done
	})
}

// SPEC-002 AC-25 and Cenário 9: with the Waiting screen up, a change of the network reaches the text and the QR Code
// within 5 s, with the same PIN; without a network it says so, and the addresses come back with it.
func TestWaitingScreenFollowsTheNetwork(t *testing.T) {
	start := time.Date(2026, 12, 26, 14, 32, 0, 0, time.UTC)
	clk, networkClock := fakes.NewFakeClock(start), fakes.NewFakeClock(start)
	pm, err := pairing.New(clk, &countingReader{})
	if err != nil {
		t.Fatalf("pairing.New: %v", err)
	}
	machine := &computer{}
	machine.set(up("192.168.0.10", 0))
	first, _ := machine.read()
	out := &output{}
	term := New(out, Info{Addresses: lan.Addresses(first), Port: 47321})
	sm, err := session.New(clk, pm, 30*time.Second, term)
	if err != nil {
		t.Fatalf("session.New: %v", err)
	}
	// Only the clock of the network moves from here on, so what changes on the screen was asked by SetAddresses.
	inBackground(t, func(ctx context.Context) { term.Run(ctx, clk, sm.Snapshot) })
	inBackground(t, func(ctx context.Context) { lan.Watch(ctx, networkClock, machine.read, term.SetAddresses) })
	waitFor(t, out, "Endereço:  192.168.0.10:47321\n\n")

	for _, step := range []struct {
		name          string
		interfaces    []lan.Interface
		text, content string
	}{
		{"a cable is plugged in, with a virtual network",
			[]lan.Interface{up("172.20.0.1"), up("192.168.0.10", 30), up("192.168.0.20", 0)},
			"Endereço:  192.168.0.20:47321\n             (também: 192.168.0.10:47321)\n" +
				"             (também: 172.20.0.1:47321)\n\n",
			"192.168.0.20/192.168.0.10/172.20.0.1:47321"},
		{"the network is gone", nil, "Nenhuma rede local encontrada.\n\n", ""},
		{"the network is back", []lan.Interface{up("10.0.0.5", 0)}, "Endereço:  10.0.0.5:47321\n\n", "10.0.0.5:47321"},
	} {
		machine.set(step.interfaces...)
		armed(t, networkClock, 5*time.Second)
		networkClock.Advance(5 * time.Second)
		waitFor(t, out, step.text)
		screen := out.screen()
		if step.content == "" && strings.Contains(screen, qrColors) {
			t.Errorf("%s: a QR Code without an address:\n%s", step.name, screen)
		}
		if step.content != "" && !holdsQR(t, screen, step.content) {
			t.Errorf("%s: the QR Code does not hold %q:\n%s", step.name, step.content, screen)
		}
		if !strings.Contains(screen, "PIN:       000 001      válido por 10:00") {
			t.Errorf("%s: the PIN changed:\n%s", step.name, screen)
		}
	}
}

// SPEC-002 Cenário 9: addresses read again and unchanged do not write the screen again, which would make it blink.
func TestUnchangedAddressesDoNotWriteTheScreen(t *testing.T) {
	out := &output{}
	term := New(out, Info{Addresses: ips("192.168.0.10"), Port: 47321})
	s := session.Snapshot{State: session.Waiting}
	term.draw(s)
	for range 3 {
		term.SetAddresses(ips("192.168.0.10"))
		term.draw(s)
	}
	if got := out.writes(); got != 1 {
		t.Fatalf("wrote the screen %d times without a change", got)
	}
	term.SetAddresses(ips("192.168.0.20"))
	term.draw(s)
	if got := out.writes(); got != 2 {
		t.Fatalf("wrote the screen %d times, want 2 after one change", got)
	}
}

// SPEC-002 AC-25: the interfaces are read apart from the screen and from the keys, which a slow reading does not hold.
func TestSlowReadingOfTheNetworkHoldsNeitherScreenNorKeys(t *testing.T) {
	clk, networkClock := fakes.NewFakeClock(today), fakes.NewFakeClock(today)
	reading, release := make(chan struct{}, 1), make(chan struct{})
	stuck := func() ([]lan.Interface, error) {
		reading <- struct{}{}
		<-release
		return nil, nil
	}
	out := &output{}
	term := New(out, Info{Addresses: ips("192.168.0.10"), Port: 47321})
	inBackground(t, func(ctx context.Context) { term.Run(ctx, clk, twoPhones) })
	inBackground(t, func(ctx context.Context) { lan.Watch(ctx, networkClock, stuck, term.SetAddresses) })
	t.Cleanup(func() { close(release) }) // runs before the watcher is waited for

	waitFor(t, out, "remover um aparelho")
	armed(t, networkClock, lan.Period)
	networkClock.Advance(lan.Period)
	select {
	case <-reading:
	case <-time.After(2 * time.Second):
		t.Fatal("the network was not read")
	}

	keys, typed := io.Pipe()
	t.Cleanup(func() { _ = typed.Close() })
	go term.ReadCommands(keys, &keyLog{})
	if _, err := typed.Write([]byte("1")); err != nil {
		t.Fatal(err)
	}
	waitFor(t, out, "Remover Celular pessoal?")
}
