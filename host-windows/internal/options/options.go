// Package options reads the command line of the host.
package options

import (
	"errors"
	"flag"
	"fmt"
	"io"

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
	PIN   PINMode
}

// Parse reads the arguments of the command name. For a command line that cannot be used it writes the message to show
// to output and returns an error; flag.ErrHelp means that the user asked for help, which was written too.
func Parse(name string, args []string, output io.Writer) (Options, error) {
	flags := flag.NewFlagSet(name, flag.ContinueOnError)
	flags.SetOutput(output)
	port := flags.Uint("port", uint(protocol.DefaultPort), "Porta TCP de escuta na rede local")
	codec := flags.String("codec", video.DefaultCodecName, "Codec de vídeo: jpeg ou h264 (h264 exige ffmpeg no PATH)")
	pin := flags.String("pin", string(PINSession),
		"Quando pedir o PIN: session (em toda sessão) ou once (só na primeira vez de cada aparelho)")
	if err := flags.Parse(args); err != nil {
		return Options{}, err
	}

	invalid := func(message string) (Options, error) {
		fmt.Fprintln(output, message)
		return Options{}, errors.New(message)
	}
	if *port == 0 || *port > 65535 {
		return invalid(fmt.Sprintf("Porta inválida: %d (use um valor entre 1 e 65535).", *port))
	}
	mode := PINMode(*pin)
	if mode != PINSession && mode != PINOnce {
		return invalid(fmt.Sprintf("Valor inválido em -pin: %q (use session ou once).", *pin))
	}
	return Options{Port: uint16(*port), Codec: *codec, PIN: mode}, nil
}
