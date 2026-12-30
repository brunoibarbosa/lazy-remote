// Package options reads the command line of the host.
package options

import (
	"errors"
	"flag"
	"fmt"
	"io"
	"slices"
	"strconv"
	"strings"

	"lazy-remote/host-windows/internal/protocol"
	"lazy-remote/host-windows/internal/video"
)

// PINMode is when a phone needs the PIN.
type PINMode string

const (
	// PINSession asks for a PIN in every new session.
	PINSession PINMode = "session"

	// PINOnce asks for a PIN only the first time: a listed phone starts later sessions without it.
	PINOnce PINMode = "once"
)

// Options are the choices made when the host starts.
type Options struct {
	Port  uint16
	Codec string

	// PIN is only chosen in the terminal: in the window, it is a switch kept with the other options.
	PIN PINMode

	// Terminal runs the host in a terminal instead of the window (SPEC-014, "Opções da linha de comando").
	Terminal bool

	// Tray opens the window program with only the icon beside the clock. It means nothing with Terminal.
	Tray bool

	// portWritten and codecWritten tell that the option was in the command line, even with its default value.
	portWritten, codecWritten bool
}

// StartupArgs are the arguments of the entry that opens the host with Windows: -tray, and -port and -codec when they
// were written in the command line of this run (SPEC-014 AC-9).
func (o Options) StartupArgs() []string {
	args := []string{"-tray"}
	if o.portWritten {
		args = append(args, "-port", strconv.Itoa(int(o.Port)))
	}
	if o.codecWritten {
		args = append(args, "-codec", o.Codec)
	}
	return args
}

// Parse reads the arguments of the command name. For a command line that cannot be used it writes the message to show
// to output and returns an error; flag.ErrHelp means that the user asked for help, which was written too. What Windows
// adds to the command line when an old notice opens the program is ignored.
func Parse(name string, args []string, output io.Writer) (Options, error) {
	flags := flag.NewFlagSet(name, flag.ContinueOnError)
	flags.SetOutput(output)
	port := flags.Uint("port", uint(protocol.DefaultPort), "Porta TCP de escuta na rede local")
	codec := flags.String("codec", video.DefaultCodecName, "Codec de vídeo: jpeg ou h264 (h264 exige ffmpeg no PATH)")
	pin := flags.String("pin", string(PINSession),
		"Só com -terminal. Quando pedir o PIN: session (em toda sessão) ou once (só na primeira vez de cada aparelho)")
	terminal := flags.Bool("terminal", false, "Funciona em um terminal, sem a janela, para diagnóstico")
	tray := flags.Bool("tray", false,
		"Abre só com o ícone ao lado do relógio, sem mostrar a janela (não muda nada com -terminal)")
	if err := flags.Parse(slices.DeleteFunc(slices.Clone(args), addedByWindows)); err != nil {
		return Options{}, err
	}
	written := map[string]bool{}
	flags.Visit(func(f *flag.Flag) { written[f.Name] = true })

	invalid := func(message string) (Options, error) {
		fmt.Fprintln(output, message)
		return Options{}, errors.New(message)
	}
	if *port == 0 || *port > 65535 {
		return invalid(fmt.Sprintf("Porta inválida: %d (use um valor entre 1 e 65535).", *port))
	}
	// Before the value of -pin is checked: without -terminal, fixing it would not help.
	if written["pin"] && !*terminal {
		return invalid("A opção -pin só vale com -terminal. Na janela, use a chave Pedir o PIN em toda sessão.")
	}
	mode := PINMode(*pin)
	if mode != PINSession && mode != PINOnce {
		return invalid(fmt.Sprintf("Valor inválido em -pin: %q (use session ou once).", *pin))
	}
	return Options{
		Port: uint16(*port), Codec: *codec, PIN: mode, Terminal: *terminal, Tray: *tray,
		portWritten: written["port"], codecWritten: written["codec"],
	}, nil
}

// addedByWindows reports an argument that Windows puts in the command line when an old notice opens the program: the
// mark of a COM server, and the %1 of the command registered for the notices, which arrives as written
// (docs/knowledge/research/RES-010-windows-window-toolkit.md, "Avisos do Windows").
func addedByWindows(arg string) bool {
	return arg == "%1" || strings.EqualFold(arg, "-Embedding") || strings.EqualFold(arg, "/Embedding")
}
