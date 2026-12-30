# Host Windows (`host-windows`)

Módulo Go (`CGO_ENABLED=0`) do agente Windows do **Lazy Remote**, estruturado conforme o
[ADR-0005](../docs/architecture/adr/ADR-0005-host-boundaries-and-packages.md).

O programa é um só. Aberto sem opções, mostra a janela, com o ícone ao lado do relógio e os avisos
([SPEC-014](../docs/specs/SPEC-014-windows-window.md),
[ADR-0016](../docs/architecture/adr/ADR-0016-windows-window.md)). Com `-terminal`, funciona só no terminal, para
diagnóstico. Abrir de novo, sem `-terminal`, só traz para a frente a janela que já está aberta.

## Estrutura

```text
host-windows/
  cmd/lazyremote-host/        Ponto de entrada e composição do executável
  cmd/generate-resources/     Gera o .syso com o ícone, o nome e a versão do programa
  internal/
    protocol/                 Enquadramento binário, mensagens, filtro LAN e escritor prioritário
    clock/                    Porta de relógio monotônico e temporizadores
    pairing/                  PIN, bloqueio por IP e token
    session/                  Estados da sessão, revogação e encerramento
    authorized/               Celulares que entram sem PIN e o arquivo que os guarda
    options/                  Leitura da linha de comando
    lan/                      Endereços do computador na rede local, na ordem de preferência, e as mudanças deles
    search/                   Resposta, em UDP, aos celulares que procuram o computador
    server/                   TLS, handshake, sessão autenticada, fila de envio e vídeo
    console/                  Interface de terminal, para diagnóstico
    window/                   O que a janela, o ícone, o menu e os avisos mostram e o que cada clique faz
      page/                   Telas da janela em HTML, CSS e JavaScript, embutidas no executável
    present/                  Frases e QR Code iguais no terminal e na janela
    settings/                 Opções da janela guardadas em settings.json
    startup/                  Início com o Windows
    noticekeys/               Apaga uma chave do registro criada pelos avisos, se for a deste programa
    icon/                     Desenho do ícone do programa; syso/ escreve o arquivo de recursos
    security/                 Certificado do host
    video/                    Portas Capturer, DisplaySource e Encoder, geometria de quadro e do desktop virtual
    input/                    Porta Injector e tabela fechada de teclas do protocolo
    fakes/                    Implementações simuladas das portas para testes
    adapters/
      computername/           Nome que o Windows dá ao computador, GetComputerNameExW (//go:build windows)
      display/                Enumeração de monitores, EnumDisplayMonitors (//go:build windows)
      dxgi/                   Captura pela GPU, Desktop Duplication, com uma duplicação por monitor (//go:build windows)
      ffmpegenc/              Codificador H.264 pelo processo ffmpeg, só com a opção -codec h264
      gdi/                    Adaptador de captura GDI de uma região do desktop virtual (//go:build windows)
      messagebox/             Mensagens do Windows sem a janela e página aberta no navegador (//go:build windows)
      network/                Interfaces de rede e rotas padrão do Windows, e porta UDP da procura (//go:build windows)
      power/                  Pede ao Windows para não suspender nem apagar a tela (//go:build windows)
      sendinput/              Adaptador real SendInput (//go:build windows; nunca importado em testes)
      wailsui/                Janela, ícone e avisos pelo Wails; o único pacote que o importa
      winconsole/             Modo do console, DPI awareness e janela de terminal (//go:build windows)
      winregistry/            Registro do usuário: início com o Windows e chave dos avisos (//go:build windows)
```

Pacotes do núcleo (`internal/protocol`, `clock`, `pairing`, `session`, `video`, `input`, `lan`, `window`, `present`,
`settings`, `startup`, `noticekeys`, `icon`) não usam build tags nem importam adaptadores ou APIs do Windows. Só
`adapters/wailsui` importa o Wails. Os vetores de contrato compartilhados com o cliente Android ficam em
[`testdata/protocol/`](../testdata/protocol/README.md).

## Opções do executável

| Opção | Valores | Padrão |
|---|---|---|
| `-terminal` | Troca a janela pelo terminal, para diagnóstico: sem a janela do programa, ícone nem avisos, e sem ler o que a janela guarda | Desligada |
| `-tray` | Abre só com o ícone ao lado do relógio, sem mostrar a janela; é como o Windows abre o programa sozinho. Não muda nada com `-terminal` | Desligada |
| `-port` | Porta, de 1 a 65535, em que o host escuta na rede local: em TCP, as conexões; em UDP, a procura dos celulares ([SPEC-012](../docs/specs/SPEC-012-known-computers.md#procura-na-rede)) | `47321` |
| `-codec` | `jpeg` ou `h264`; `h264` exige o `ffmpeg` no `PATH` ([ADR-0010](../docs/architecture/adr/ADR-0010-h264-explicit-option.md)) | `jpeg` |
| `-pin` | Só com `-terminal`; sem ele, o programa não abre. `session` pede o PIN em toda sessão; `once`, só na primeira vez de cada aparelho, que entra na lista em `%APPDATA%\LazyRemote\authorized-phones.json` ([SPEC-011](../docs/specs/SPEC-011-authorized-phones.md)). Na janela, é a chave do PIN | `session` |

As opções escolhidas na janela ficam em `%APPDATA%\LazyRemote\settings.json`. O WebView2 guarda os arquivos dele em
`%LOCALAPPDATA%\LazyRemote\WebView2`. O início com o Windows e o que os avisos pedem ficam no registro do usuário. O
programa distribuído não escreve no `cmd` ou PowerShell que o chama: `-terminal` abre uma janela própria, e o comando
não espera o programa terminar.

## Comandos

```sh
# Formatação
gofmt -w .

# Lint
go vet -tags production ./...

# Dependências de teste (sem adaptadores, rede real, pasta nem registro do usuário) e o Wails só no adaptador dele;
# também roda em scripts/verify.sh
sh ../scripts/check-test-deps.sh

# Testes (sem rede real nem entrada real)
CGO_ENABLED=0 go test ./...

# Execução no desenvolvimento
go run -tags production ./cmd/lazyremote-host

# Build do executável Windows, como é distribuído
CGO_ENABLED=0 GOOS=windows GOARCH=amd64 go build -tags production -trimpath -ldflags "-s -w -H windowsgui" \
  ./cmd/lazyremote-host

# Depois de mudar o ícone, o nome ou a versão do programa: gera de novo o .syso, que é versionado
go run ./cmd/generate-resources
```
