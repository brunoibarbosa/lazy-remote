package present

import "fmt"

// What keeps the host from opening, or ends it on its own, is worded here. The terminal prints it and the window shows
// it in a message of Windows: in the words of docs/specs/SPEC-014-windows-window.md, "Erros", where it has them, and
// otherwise in those the terminal always used.

// PressKeyToClose goes under the reason on the terminal of a host that could not start, or stopped on its own.
const PressKeyToClose = "Aperte uma tecla para fechar."

// MissingWebView2 asks whether to open WebView2Page, to install the WebView2 that shows the window.
const MissingWebView2 = "O Lazy Remote precisa do Microsoft Edge WebView2, que falta neste computador. Abrir a " +
	"página da Microsoft para instalá-lo?"

// WebView2Page is the page of Microsoft from which whoever uses a program gets the WebView2 (SPEC-014, "Casos-limite").
const WebView2Page = "https://developer.microsoft.com/microsoft-edge/webview2/consumer/"

// MissingFFmpeg is why -codec h264 cannot be used on a computer without ffmpeg.
const MissingFFmpeg = "Codec H.264 pedido, mas o ffmpeg não foi encontrado no PATH."

// PortUnavailable tells that the TCP port could not be opened, which is nearly always another program holding it.
// Only the terminal also says what the system answered, and that -port chooses another one.
func PortUnavailable(port uint16, terminal bool, cause error) string {
	if terminal {
		return fmt.Sprintf("Não foi possível escutar na porta %d: %v\n"+
			"Feche o programa que a usa ou escolha outra com -port.", port, cause)
	}
	return fmt.Sprintf("Não foi possível abrir a porta %d. Feche o programa que a usa e abra o Lazy Remote de novo.",
		port)
}

// Certificate is why the certificate of the host cannot be had. The error of a file that cannot be read already says
// what to do, in the words of SPEC-002.
func Certificate(cause error) string {
	return cause.Error()
}

// NoConfigFolder tells that the folder of what the host keeps could not be found.
func NoConfigFolder(cause error) string {
	return fmt.Sprintf("Não foi possível localizar a pasta de configuração: %v", cause)
}

// NoScreenSize tells that the screens of the computer could not be read.
func NoScreenSize(cause error) string {
	return fmt.Sprintf("Não foi possível ler o tamanho da tela: %v", cause)
}

// UnknownCodec refuses a value of -codec.
func UnknownCodec(name string) string {
	return fmt.Sprintf("Codec desconhecido: %s (use jpeg ou h264).", name)
}

// BadFrameSize tells that the desktop has a size that no video frame can have.
func BadFrameSize(cause error) string {
	return fmt.Sprintf("Tamanho de quadro inválido: %v", cause)
}

// NoH264Encoder tells that ffmpeg did not start.
func NoH264Encoder(cause error) string {
	return fmt.Sprintf("Não foi possível iniciar o codificador H.264: %v", cause)
}

// NoPIN tells that the first PIN could not be drawn.
func NoPIN(cause error) string {
	return fmt.Sprintf("Não foi possível gerar o PIN inicial: %v", cause)
}

// NoSession tells that the sessions could not be set up.
func NoSession(cause error) string {
	return fmt.Sprintf("Não foi possível iniciar a sessão: %v", cause)
}

// NoServer tells that the server could not be set up.
func NoServer(cause error) string {
	return fmt.Sprintf("Não foi possível iniciar o servidor: %v", cause)
}

// ServerStopped tells that the server stopped on its own.
func ServerStopped(cause error) string {
	return fmt.Sprintf("Servidor encerrado com erro: %v", cause)
}

// WindowStopped tells that the window, the icon or what decides what they show failed, which ends the program. cause
// is an error, or what a panic carried.
func WindowStopped(cause any) string {
	return fmt.Sprintf("Janela encerrada com erro: %v", cause)
}

// NoTerminal tells that -terminal got no terminal.
func NoTerminal(cause error) string {
	return fmt.Sprintf("Não foi possível abrir o terminal: %v", cause)
}

// NoProgramFile tells that the program could not find its own file, which the start with Windows has to name.
func NoProgramFile(cause error) string {
	return fmt.Sprintf("Não foi possível localizar o arquivo do programa: %v", cause)
}
