package present

import (
	"errors"
	"testing"

	"lazy-remote/host-windows/internal/security"
)

// SPEC-014 AC-22 and "Erros": what the user reads when the host does not open, and what to do about it. The port has a
// text for each face, because only the terminal takes another port on the spot.
func TestStartFailures(t *testing.T) {
	cause := errors.New("motivo")
	certificate := &security.InvalidCertificateError{Path: `C:\dados\host-cert.pem`, Err: cause}
	for _, tc := range []struct{ why, got, want string }{
		{"a port in use, in the window", PortUnavailable(47321, false, cause),
			"Não foi possível abrir a porta 47321. Feche o programa que a usa e abra o Lazy Remote de novo."},
		{"a port in use, in the terminal", PortUnavailable(47322, true, cause),
			"Não foi possível escutar na porta 47322: motivo\nFeche o programa que a usa ou escolha outra com -port."},
		// The words of SPEC-002, "Erros".
		{"an unreadable certificate", Certificate(certificate),
			`Não foi possível ler o certificado em C:\dados\host-cert.pem. Apague host-cert.pem e host-key.pem para ` +
				"criar um novo; celulares já pareados vão precisar parear de novo."},
		{"a certificate that could not be made", Certificate(cause), "motivo"},
		{"no WebView2", MissingWebView2, "O Lazy Remote precisa do Microsoft Edge WebView2, que falta neste " +
			"computador. Abrir a página da Microsoft para instalá-lo?"},
		{"the page of the WebView2", WebView2Page, "https://developer.microsoft.com/microsoft-edge/webview2/consumer/"},
		{"under the reason on a terminal", PressKeyToClose, "Aperte uma tecla para fechar."},
		{"no configuration folder", NoConfigFolder(cause),
			"Não foi possível localizar a pasta de configuração: motivo"},
		{"no screen", NoScreenSize(cause), "Não foi possível ler o tamanho da tela: motivo"},
		{"an unknown codec", UnknownCodec("vp9"), "Codec desconhecido: vp9 (use jpeg ou h264)."},
		{"no ffmpeg", MissingFFmpeg, "Codec H.264 pedido, mas o ffmpeg não foi encontrado no PATH."},
		{"a bad frame size", BadFrameSize(cause), "Tamanho de quadro inválido: motivo"},
		{"ffmpeg that does not start", NoH264Encoder(cause),
			"Não foi possível iniciar o codificador H.264: motivo"},
		{"no PIN", NoPIN(cause), "Não foi possível gerar o PIN inicial: motivo"},
		{"no session", NoSession(cause), "Não foi possível iniciar a sessão: motivo"},
		{"no server", NoServer(cause), "Não foi possível iniciar o servidor: motivo"},
		{"a server that stopped", ServerStopped(cause), "Servidor encerrado com erro: motivo"},
		{"a window that failed", WindowStopped(cause), "Janela encerrada com erro: motivo"},
		{"a panic of the window", WindowStopped("índice fora"), "Janela encerrada com erro: índice fora"},
		{"no terminal", NoTerminal(cause), "Não foi possível abrir o terminal: motivo"},
		{"no program file", NoProgramFile(cause), "Não foi possível localizar o arquivo do programa: motivo"},
	} {
		if tc.got != tc.want {
			t.Errorf("%s: %q, want %q", tc.why, tc.got, tc.want)
		}
	}
}
