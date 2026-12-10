# Visão da arquitetura

<!-- Documento vivo, sem cabeçalho YAML. Atualizado quando uma decisão muda a estrutura. As decisões ficam nos ADRs
em adr/. -->

## Contexto

O **Lazy Remote** é um sistema cliente-servidor para controle remoto de um computador Windows a partir de um
dispositivo Android na mesma rede local (LAN), sem infraestrutura externa. O projeto está em estágio inicial
(pré-implementação dos módulos `host-windows/` e `android-app/`).

As decisões estruturais do MVP estão aceitas nos ADRs 0001 a 0006 (aprovadas pelo mantenedor em 2026-12-09, commit
`c0ce243`). O [ADR-0007](adr/ADR-0007-client-session-states.md) (`Proposed`) registra a revisão da decisão 4 de
`ADR-0006` sobre os estados da sessão no cliente Android. Esta visão descreve a arquitetura em vigor para o MVP.

## Componentes

| Componente | Responsabilidade | Depende de |
|---|---|---|
| `host-windows/` (Go, um processo, sem CGO) | Servidor TCP/TLS na LAN, pareamento por PIN, sessão e revogação, captura e codificação da tela, injeção de mouse e teclado | APIs do Windows por `golang.org/x/sys/windows`/`syscall` (DXGI, GDI, `SendInput`); `ffmpeg` opcional, se instalado |
| ↳ núcleo (`internal/protocol`, `pairing`, `session`, `input`, `video`, `clock`) | Regras e cálculos sem I/O; define as portas `Capturer`, `Encoder`, `Injector`, `Clock` | Nada fora do núcleo ([ADR-0005](adr/ADR-0005-host-boundaries-and-packages.md)) |
| ↳ adaptadores (`internal/server`, `adapters/*`) | Rede, captura DXGI/GDI, codificação JPEG/H.264, `SendInput`, interface no terminal | Núcleo e sistema operacional |
| `android-app/` (Kotlin + Jetpack Compose) | Conexão e pareamento, decodificação e exibição do vídeo, gestos, teclado virtual, reconexão | Android SDK (`MediaCodec`, `SurfaceView`, câmera) |
| ↳ `:protocol` e `:client-core` (Kotlin/JVM) | Mensagens do protocolo; sessão, reconexão, gestos e conversão de coordenadas | Nada do Android ([ADR-0006](adr/ADR-0006-android-client-architecture.md)) |
| ↳ `:app` (Android) | Interface Compose e adaptadores Android (socket TLS, decodificador, câmera, armazenamento) | `:protocol`, `:client-core`, Android SDK |
| Especificações e contrato de protocolo ([SPEC-001](../specs/SPEC-001-session-protocol.md) a [SPEC-006](../specs/SPEC-006-session-termination.md), em revisão) | Formato exato dos quadros e mensagens de controle, vídeo, entrada e tempo, e comportamento funcional do MVP | [ADR-0001](adr/ADR-0001-transport-and-session-protocol.md), [ADR-0003](adr/ADR-0003-input-event-protocol.md) |

## Fronteiras e contratos

- **Rede:** uma conexão TCP por sessão, com TLS 1.3, `TCP_NODELAY` e quadros binários `tipo | flags | tamanho |
  payload`; vídeo, entrada, controle e tempo multiplexados por tipo de mensagem. Somente origens de endereço privado
  ou local são aceitas. ([ADR-0001](adr/ADR-0001-transport-and-session-protocol.md),
  [ADR-0004](adr/ADR-0004-pairing-and-session-security.md))
- **Pareamento:** PIN de 6 dígitos de uso único e validade de 10 min, bloqueio de 5 min por IP após 5 falhas, token
  de sessão em memória para reconexão, certificado do host fixado no cliente após o primeiro pareamento, uma sessão
  ativa por vez. ([ADR-0004](adr/ADR-0004-pairing-and-session-security.md))
- **Vídeo:** `Capturer` (DXGI Desktop Duplication, alternativa GDI) → `Encoder` (H.264 via `ffmpeg` quando
  disponível, alternativa JPEG em Go puro), codec negociado no handshake. ([ADR-0002](adr/ADR-0002-video-pipeline.md))
- **Entrada:** eventos de baixo nível com sequência e confirmação; gestos interpretados no cliente; `Injector` como
  única saída para `SendInput`. ([ADR-0003](adr/ADR-0003-input-event-protocol.md))
- **Isolamento de testes:** só o executável do host importa o adaptador real de `SendInput`; uma verificação em
  `scripts/verify.sh` impede que testes dependam dele. ([ADR-0005](adr/ADR-0005-host-boundaries-and-packages.md),
  [RULE-002](../product/rules/RULE-002-test-input-isolation.md))

## Fluxo de dados

1. **Conexão e pareamento:** o host exibe `IP:porta` (texto e QR Code) e o PIN. O cliente abre TCP + TLS, troca
   versão e capacidades, envia o PIN pelo canal cifrado e recebe o token de sessão.
2. **Vídeo:** o host captura o monitor principal na resolução nativa (até 1920×1080; acima disso, reduzida com a
   mesma proporção), descarta quadros antes de codificar quando o anterior ainda não foi enviado, codifica e envia com
   carimbo de captura. O cliente decodifica com `MediaCodec` (ou decodifica o JPEG) e apresenta sempre o quadro mais
   recente no `SurfaceView`; a posição do cursor chega em mensagem própria e é desenhada pelo cliente.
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
| [ADR-0007](adr/ADR-0007-client-session-states.md) | Revisão dos estados da sessão no cliente Android (`Idle` → `Pairing` → `Connecting` → `Active`/`Ended`, substituindo a decisão 4 de `ADR-0006`) | Proposed |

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

Pendências de especificação (`SPEC`):

- condição de medição de ≥ 20 fps (transmissão contínua com mudanças de tela) e se o host pode reduzir quadros em
  tela estática ([ADR-0002](adr/ADR-0002-video-pipeline.md));
- token válido apresentado enquanto a conexão anterior ainda é considerada ativa (antes do timeout de 3 s): fechar
  a antiga ou recusar até o timeout, garantindo uma única conexão por token
  ([ADR-0001](adr/ADR-0001-transport-and-session-protocol.md), [ADR-0004](adr/ADR-0004-pairing-and-session-security.md),
  [ADR-0006](adr/ADR-0006-android-client-architecture.md));
- ciclo de vida do PIN após expiração ou primeiro uso, e comportamento da fixação do certificado quando o IP do host
  muda ([ADR-0004](adr/ADR-0004-pairing-and-session-security.md)).

Decisões confirmadas pelo mantenedor na aprovação dos ADRs (2026-12-09, commit `c0ce243`): modelo TOFU (risco aceito
de interposição ativa no primeiro pareamento) e restrição de uma sessão ativa por vez
([ADR-0004](adr/ADR-0004-pairing-and-session-security.md)).

Valores iniciais de heartbeat, timeout e janela de reconexão
([ADR-0001](adr/ADR-0001-transport-and-session-protocol.md)) permanecem propostos em
[SPEC-001](../specs/SPEC-001-session-protocol.md) para confirmação do mantenedor na aprovação da especificação.

## Restrições

- Host Go compatível com `CGO_ENABLED=0` no Windows.
- Nenhum teste automatizado chama `SendInput` real, abre rede real ou captura a tela do usuário
  ([RULE-002](../product/rules/RULE-002-test-input-isolation.md)).
- `ffmpeg` nunca é obrigatório nem distribuído com o host.
- O formato exato do protocolo está especificado em [SPEC-001](../specs/SPEC-001-session-protocol.md) (aguardando
  aprovação antes da implementação).
- Os comandos finais de build, lint e teste do módulo Android, o `minSdk` e o build com `GOOS=windows` dos
  adaptadores do host serão registrados no [perfil do projeto](../governance/project-profile.md) quando
  `android-app/` e `host-windows/` forem criados.
