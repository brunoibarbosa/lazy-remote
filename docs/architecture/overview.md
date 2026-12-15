# Visão da arquitetura

<!-- Documento vivo, sem cabeçalho YAML. Atualizado quando uma decisão muda a estrutura. As decisões ficam nos ADRs
em adr/. -->

## Contexto

O **Lazy Remote** é um sistema cliente-servidor para controle remoto de um computador Windows a partir de um
dispositivo Android na mesma rede local (LAN), sem infraestrutura externa. O projeto está em estágio inicial
(pré-implementação dos módulos `host-windows/` e `android-app/`).

As decisões estruturais do MVP estão aceitas nos ADRs 0001 a 0007 (aprovadas pelo mantenedor em 2026-12-09, commits
`c0ce243` e `6a5f6b4`). O [ADR-0007](adr/ADR-0007-client-session-states.md) (`Accepted`) registra a revisão da
decisão 4 de `ADR-0006` sobre os estados da sessão no cliente Android. O
[ADR-0008](adr/ADR-0008-multi-monitor-capture.md) (`Accepted`) propõe a captura de todos os monitores, os modos
composto e monitor individual e o zoom do vídeo por pinça; enquanto não for aceito, a arquitetura em vigor continua
a do ADR-0002 (um monitor). Esta visão descreve a arquitetura em vigor para o MVP e marca o que depende da aprovação.

## Componentes

| Componente | Responsabilidade | Depende de |
|---|---|---|
| `host-windows/` (Go, um processo, sem CGO) | Servidor TCP/TLS na LAN, pareamento por PIN, sessão e revogação, captura e codificação da tela, injeção de mouse e teclado | APIs do Windows por `golang.org/x/sys/windows`/`syscall` (DXGI, GDI, `SendInput`); `ffmpeg` opcional, se instalado |
| ↳ núcleo (`internal/protocol`, `pairing`, `session`, `input`, `video`, `clock`) | Regras e cálculos sem I/O; define as portas `Capturer`, `Encoder`, `Injector`, `Clock` | Nada fora do núcleo ([ADR-0005](adr/ADR-0005-host-boundaries-and-packages.md)) |
| ↳ adaptadores (`internal/server`, `adapters/*`) | Rede, captura DXGI/GDI, codificação JPEG/H.264, `SendInput`, interface no terminal | Núcleo e sistema operacional |
| `android-app/` (Kotlin + Jetpack Compose) | Conexão e pareamento, decodificação e exibição do vídeo, gestos, teclado virtual, reconexão | Android SDK (`MediaCodec`, `SurfaceView`, câmera) |
| ↳ `:protocol` e `:client-core` (Kotlin/JVM) | Mensagens do protocolo; sessão, reconexão, gestos e conversão de coordenadas | Nada do Android ([ADR-0006](adr/ADR-0006-android-client-architecture.md)) |
| ↳ `:app` (Android) | Interface Compose e adaptadores Android (socket TLS, decodificador, câmera, armazenamento) | `:protocol`, `:client-core`, Android SDK |
| Especificações e contrato de protocolo ([SPEC-001](../specs/SPEC-001-session-protocol.md) a [SPEC-006](../specs/SPEC-006-session-termination.md); estado em cada documento) | Formato exato dos quadros e mensagens de controle, vídeo, entrada e tempo, e comportamento funcional do MVP | [ADR-0001](adr/ADR-0001-transport-and-session-protocol.md), [ADR-0003](adr/ADR-0003-input-event-protocol.md) |

## Fronteiras e contratos

- **Rede:** uma conexão TCP por sessão, com TLS 1.3, `TCP_NODELAY` e quadros binários `tipo | flags | tamanho |
  payload`; vídeo, entrada, controle e tempo multiplexados por tipo de mensagem. Somente origens de endereço privado
  ou local são aceitas. ([ADR-0001](adr/ADR-0001-transport-and-session-protocol.md),
  [ADR-0004](adr/ADR-0004-pairing-and-session-security.md))
- **Pareamento:** PIN de 6 dígitos de uso único e validade de 10 min, bloqueio de 5 min por IP após 5 falhas, token
  de sessão em memória para reconexão, certificado do host fixado no cliente após o primeiro pareamento, uma sessão
  ativa por vez. ([ADR-0004](adr/ADR-0004-pairing-and-session-security.md))
- **Vídeo:** `Capturer` (DXGI Desktop Duplication por saída, alternativa GDI) → `Encoder` (H.264 via `ffmpeg`
  quando disponível, alternativa JPEG em Go puro), codec negociado no handshake. A região capturada é uma fonte
  selecionável: o desktop virtual inteiro (composto) ou um monitor
  ([ADR-0008](adr/ADR-0008-multi-monitor-capture.md), aceito). ([ADR-0002](adr/ADR-0002-video-pipeline.md))
- **Entrada:** eventos de baixo nível com sequência e confirmação; gestos interpretados no cliente; `Injector` como
  única saída para `SendInput`. ([ADR-0003](adr/ADR-0003-input-event-protocol.md))
- **Isolamento de testes:** só o executável do host importa o adaptador real de `SendInput`; uma verificação em
  `scripts/verify.sh` impede que testes dependam dele. ([ADR-0005](adr/ADR-0005-host-boundaries-and-packages.md),
  [RULE-002](../product/rules.md))

## Fluxo de dados

1. **Conexão e pareamento:** o host exibe `IP:porta` (texto e QR Code) e o PIN. O cliente abre TCP + TLS, troca
   versão e capacidades, envia o PIN pelo canal cifrado e recebe o token de sessão.
2. **Vídeo:** o host captura uma região do desktop virtual em pixels físicos — o desktop virtual inteiro (modo
   composto) ou um monitor (modo individual) —, sem ampliação e até 1920×1080 por fluxo, descarta quadros antes de
   codificar quando o anterior ainda não foi enviado, codifica e envia com carimbo de captura. O cliente decodifica
   com `MediaCodec` (ou o JPEG) e apresenta sempre o quadro mais recente no `SurfaceView`, ajustado à área; a pinça
   amplia localmente a visualização sem alterar o fluxo. A posição do cursor chega em mensagem própria, no desktop
   virtual, e é desenhada pelo cliente na posição transformada pelo zoom. Com a arquitetura em vigor até a aprovação
   do [ADR-0008](adr/ADR-0008-multi-monitor-capture.md), a captura continua restrita ao monitor principal.
3. **Entrada:** o cliente converte gestos e teclado em eventos de movimento, botão, rolagem, tecla e texto, com
   número de sequência. O host valida, aplica em ordem por um único executor e confirma cumulativamente.
4. **Queda e reconexão:** sem tráfego por 3 s, a conexão é considerada caída; o host solta teclas e botões presos; o
   cliente desativa a entrada, descarta eventos não confirmados e tenta reconectar com o token, com tentativas
   limitadas.
5. **Encerramento e revogação:** o lado que encerra envia aviso e fecha a conexão sem esperar resposta; a revogação
   no host invalida o token e interrompe a aplicação de entrada imediatamente.

## Decisões

| ADR | Decisão | Estado |
|---|---|---|
| [ADR-0001](adr/ADR-0001-transport-and-session-protocol.md) | Uma conexão TCP por sessão, quadros binários próprios, prioridade de controle sobre vídeo, heartbeat e reconexão por token | Accepted |
| [ADR-0002](adr/ADR-0002-video-pipeline.md) | Captura DXGI (alternativa GDI), H.264 via `ffmpeg` opcional e JPEG em Go puro, `MediaCodec` + `SurfaceView`, cursor em mensagem separada | Accepted |
| [ADR-0003](adr/ADR-0003-input-event-protocol.md) | Eventos de baixo nível com sequência e confirmação, gestos no cliente, texto Unicode, sem reenvio após queda, soltura de teclas presas | Accepted |
| [ADR-0004](adr/ADR-0004-pairing-and-session-security.md) | TLS 1.3 com certificado autoassinado fixado após o primeiro pareamento, PIN dentro do canal, bloqueio por IP, token em memória, uma sessão por vez | Accepted |
| [ADR-0005](adr/ADR-0005-host-boundaries-and-packages.md) | Host em um processo, núcleo portável com portas, adaptadores Windows isolados por build tag, injeção real só no executável | Accepted |
| [ADR-0006](adr/ADR-0006-android-client-architecture.md) | Módulos `:protocol`, `:client-core` (JVM) e `:app` (Android), `SurfaceView`, máquina de estados da sessão e reconexão limitada | Accepted |
| [ADR-0007](adr/ADR-0007-client-session-states.md) | Revisão dos estados da sessão no cliente Android (`Idle` → `Pairing` → `Connecting` → `Active`/`Ended`, substituindo a decisão 4 de `ADR-0006`) | Accepted |
| [ADR-0008](adr/ADR-0008-multi-monitor-capture.md) | Captura de todos os monitores como região do desktop virtual selecionável (composto ou monitor individual), cursor e entrada sobre o desktop virtual e pinça como zoom do vídeo nos dois modos | Accepted |
| [ADR-0009](adr/ADR-0009-video-codec-selection.md) | H.264 via `ffmpeg` quando disponível e JPEG com SIMD (`jpegn`) como alternativa sempre disponível | Accepted |

## Pendências de confirmação

Fatos apenas documentados, que precisam de pesquisa (`RES`) ou validação (`VAL`) antes de o produto depender deles.
Os que envolvem entrada real ou execução no ambiente do mantenedor passam pelo gate de operação irreversível
([safety](../governance/safety.md)).

| Pendência | ADR |
|---|---|
| Desktop Duplication sem CGO na versão do Windows e GPU do mantenedor; recriação após perda | [ADR-0002](adr/ADR-0002-video-pipeline.md) |
| Desempenho de GDI e de `image/jpeg` em 1920×1080 (fps e latência) | [ADR-0002](adr/ADR-0002-video-pipeline.md) |
| Disponibilidade de `ffmpeg`, codificadores H.264 e parâmetros de baixa latência | [ADR-0002](adr/ADR-0002-video-pipeline.md) |
| `SendInput` absoluto sob DPI por monitor, `KEYEVENTF_UNICODE`, teclas estendidas, precisão de 5 px | [ADR-0003](adr/ADR-0003-input-event-protocol.md) |
| Custo de TLS na latência; aceitação e fixação do certificado no `SSLSocket` do Android | [ADR-0004](adr/ADR-0004-pairing-and-session-security.md) |
| Legibilidade de texto de 12 pt a 100% de zoom com H.264 e JPEG; qualidade e bitrate a fixar na SPEC | [ADR-0002](adr/ADR-0002-video-pipeline.md) |
| TLS 1.3 nativo no Android só a partir da API 29 (documentado); `minSdk` não fixado — elevar para 29 ou avaliar Conscrypt | [ADR-0004](adr/ADR-0004-pairing-and-session-security.md), [ADR-0006](adr/ADR-0006-android-client-architecture.md) |
| Latência do `MediaCodec`, zoom e deslocamento do `SurfaceView`, captura de texto do IME no aparelho do mantenedor | [ADR-0006](adr/ADR-0006-android-client-architecture.md) |
| Duplicação DXGI por saída e composição sem CGO; `BitBlt` do desktop virtual com origem negativa; DPI por monitor; `GetCursorPos` e `SendInput` com `MOUSEEVENTF_VIRTUALDESK` em multitelas; custo de JPEG no composto | [ADR-0008](adr/ADR-0008-multi-monitor-capture.md) |
| Comportamento de monitores desligados, desconectados e em suspensão, e de mudança de escala durante a sessão | [ADR-0008](adr/ADR-0008-multi-monitor-capture.md) |

Pendências de especificação (`SPEC`):

- condição de medição de ≥ 20 fps (transmissão contínua com mudanças de tela) e se o host pode reduzir quadros em
  tela estática ([ADR-0002](adr/ADR-0002-video-pipeline.md));
- token válido apresentado enquanto a conexão anterior ainda é considerada ativa (antes do timeout de 3 s): fechar
  a antiga ou recusar até o timeout, garantindo uma única conexão por token
  ([ADR-0001](adr/ADR-0001-transport-and-session-protocol.md), [ADR-0004](adr/ADR-0004-pairing-and-session-security.md),
  [ADR-0006](adr/ADR-0006-android-client-architecture.md));
- ciclo de vida do PIN após expiração ou primeiro uso, e comportamento da fixação do certificado quando o IP do host
  muda ([ADR-0004](adr/ADR-0004-pairing-and-session-security.md));
- versão 2 do protocolo com `MonitorList` e `MonitorSelect`, necessária para selecionar a fonte de captura
  ([ADR-0008](adr/ADR-0008-multi-monitor-capture.md)).

Decisões confirmadas pelo mantenedor na aprovação dos ADRs (2026-12-09, commit `c0ce243`): modelo TOFU (risco aceito
de interposição ativa no primeiro pareamento) e restrição de uma sessão ativa por vez
([ADR-0004](adr/ADR-0004-pairing-and-session-security.md)). O texto do ADR-0004 ainda diz "a confirmar pelo mantenedor" porque um ADR aceito não é editado; a aceitação fica registrada aqui.

Valores iniciais de heartbeat, timeout e janela de reconexão
([ADR-0001](adr/ADR-0001-transport-and-session-protocol.md)) estão especificados em
[SPEC-001](../specs/SPEC-001-session-protocol.md), aprovada pelo mantenedor em 2026-12-09.

## Restrições

- Host Go compatível com `CGO_ENABLED=0` no Windows.
- Nenhum teste automatizado chama `SendInput` real, abre rede real ou captura a tela do usuário
  ([RULE-002](../product/rules.md)).
- `ffmpeg` nunca é obrigatório nem distribuído com o host.
- O formato exato do protocolo está especificado em [SPEC-001](../specs/SPEC-001-session-protocol.md) (aprovada em
  2026-12-09).
- Os comandos finais de build, lint e teste do módulo Android, o `minSdk` e o build com `GOOS=windows` dos
  adaptadores do host serão registrados no [perfil do projeto](../governance/project-profile.md) quando
  `android-app/` e `host-windows/` forem criados.
