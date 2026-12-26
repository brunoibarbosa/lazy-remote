# Host Windows (`host-windows`)

Módulo Go (`CGO_ENABLED=0`) do agente Windows do **Lazy Remote**, estruturado conforme o
[ADR-0005](../docs/architecture/adr/ADR-0005-host-boundaries-and-packages.md).

## Estrutura

```text
host-windows/
  cmd/lazyremote-host/        Ponto de entrada e composição do executável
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
    console/                  Interface de terminal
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
      network/                Interfaces de rede e rotas padrão do Windows, e porta UDP da procura (//go:build windows)
      sendinput/              Adaptador real SendInput (//go:build windows; nunca importado em testes)
      winconsole/             Modo do console e DPI awareness (//go:build windows)
```

Pacotes do núcleo (`internal/protocol`, `clock`, `pairing`, `session`, `video`, `input`, `lan`) não usam build tags nem
importam adaptadores ou APIs do Windows. Os vetores de contrato compartilhados com o cliente Android ficam em
[`testdata/protocol/`](../testdata/protocol/README.md).

## Opções do executável

| Opção | Valores | Padrão |
|---|---|---|
| `-port` | Porta, de 1 a 65535, em que o host escuta na rede local: em TCP, as conexões; em UDP, a procura dos celulares ([SPEC-012](../docs/specs/SPEC-012-known-computers.md#procura-na-rede)) | `47321` |
| `-codec` | `jpeg` ou `h264`; `h264` exige o `ffmpeg` no `PATH` ([ADR-0010](../docs/architecture/adr/ADR-0010-h264-explicit-option.md)) | `jpeg` |
| `-pin` | `session` pede o PIN em toda sessão; `once`, só na primeira vez de cada aparelho, que entra na lista em `%APPDATA%\LazyRemote\authorized-phones.json` ([SPEC-011](../docs/specs/SPEC-011-authorized-phones.md)) | `session` |

## Comandos

```sh
# Formatação
gofmt -w .

# Lint
go vet ./...

# Dependências de teste (sem adaptadores nem rede real); também roda em scripts/verify.sh
sh ../scripts/check-test-deps.sh

# Testes (sem rede real nem entrada real)
CGO_ENABLED=0 go test ./...

# Build do executável Windows
CGO_ENABLED=0 GOOS=windows GOARCH=amd64 go build ./cmd/lazyremote-host
```
