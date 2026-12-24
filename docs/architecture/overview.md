# Visão da arquitetura

<!-- Documento vivo, sem cabeçalho YAML. Atualizado quando uma decisão muda a estrutura. As decisões ficam nos ADRs
em adr/. -->

## Contexto

O **Lazy Remote** é um sistema cliente-servidor para controle remoto de um computador Windows a partir de um
dispositivo Android na mesma rede local (LAN), sem infraestrutura externa. O host (`host-windows/`) e o aplicativo
(`android-app/`) estão implementados. A versão 0.1.0 e a captura DXGI foram conferidas em computador e aparelho reais
([VAL-001](../quality/validations/VAL-001-mvp-device-validation.md),
[VAL-002](../quality/validations/VAL-002-dxgi-capture-validation.md)); falta conferir o que mudou depois
([pendências](#pendências-de-confirmação)).

## Componentes

| Componente | Responsabilidade | Depende de |
|---|---|---|
| `host-windows/` (Go, um processo, sem CGO) | Servidor TCP/TLS na LAN, pareamento por PIN, celulares autorizados, sessão e revogação, captura e codificação da tela, injeção de mouse e teclado | APIs do Windows por `syscall` (DXGI, GDI, `SendInput`); `ffmpeg`, só com a opção `-codec h264` |
| ↳ núcleo (`internal/protocol`, `pairing`, `session`, `input`, `video`, `clock`) | Regras e cálculos; define as portas `Capturer`, `Encoder`, `Injector`, `Clock`; codifica JPEG em Go puro (`jpegn`) | Nada do Windows ([ADR-0005](adr/ADR-0005-host-boundaries-and-packages.md)) |
| ↳ adaptadores (`internal/server`, `security`, `authorized`, `options`, `console` e `adapters/*`) | Rede, certificado do host, lista de celulares autorizados em arquivo, opções de linha de comando, interface no terminal, monitores, captura DXGI/GDI, H.264 pelo processo `ffmpeg`, `SendInput` | Núcleo e sistema operacional |
| `android-app/` (Kotlin + Jetpack Compose) | Conexão e pareamento, decodificação e exibição do vídeo, gestos, teclado virtual, teclado e mouse ligados ao celular, modo imersivo, configurações e reconexão | Android SDK (`MediaCodec`, `SurfaceView`, câmera, Android Keystore) |
| ↳ `:protocol` e `:client-core` (Kotlin/JVM) | Mensagens do protocolo; sessão, reconexão, disposição e avisos da tela da sessão, gestos, conversão de coordenadas, teclado e mouse ligados ao celular, configurações e computadores conhecidos | Nada do Android ([ADR-0006](adr/ADR-0006-android-client-architecture.md)) |
| ↳ `:app` (Android) | Interface Compose e adaptadores Android (socket TLS, decodificador, câmera com CameraX e ML Kit, teclas e mouse, chaves no Android Keystore, preferências) | `:protocol`, `:client-core`, Android SDK |
| Especificações e contrato de protocolo ([SPEC-001](../specs/SPEC-001-session-protocol.md) a [SPEC-011](../specs/SPEC-011-authorized-phones.md); estado em cada documento) | Formato exato dos quadros e mensagens de controle, vídeo, entrada e tempo, e comportamento funcional do produto | [ADR-0001](adr/ADR-0001-transport-and-session-protocol.md), [ADR-0003](adr/ADR-0003-input-event-protocol.md), [ADR-0012](adr/ADR-0012-physical-keyboard-and-mouse.md), [ADR-0014](adr/ADR-0014-authorized-phones.md) |

## Fronteiras e contratos

- **Rede:** uma conexão TCP por sessão, com TLS 1.3, `TCP_NODELAY` e quadros binários `tipo | flags | tamanho |
  payload`; vídeo, entrada, controle e tempo multiplexados por tipo de mensagem. Somente origens de endereço privado
  ou local são aceitas. ([ADR-0001](adr/ADR-0001-transport-and-session-protocol.md),
  [ADR-0004](adr/ADR-0004-pairing-and-session-security.md))
- **Pareamento:** PIN de 6 dígitos de uso único e validade de 10 min, bloqueio de 5 min por IP após 5 falhas, token
  de sessão em memória para reconexão, certificado do host fixado no cliente após o primeiro pareamento, uma sessão
  ativa por vez. ([ADR-0004](adr/ADR-0004-pairing-and-session-security.md))
- **Celular autorizado:** com a opção `-pin once` do host, o celular que acerta o PIN entra na lista do computador e
  depois começa a sessão sem PIN. Ele é reconhecido por uma chave do Android Keystore, apresentada como certificado do
  cliente no TLS. ([ADR-0014](adr/ADR-0014-authorized-phones.md))
- **Vídeo:** `Capturer` (DXGI Desktop Duplication por saída, com GDI como alternativa para a região) → `Encoder` (JPEG
  em Go puro com SIMD, padrão e sempre disponível; H.264 via `ffmpeg`, só com a opção `-codec h264` ao iniciar o host).
  A região capturada é uma fonte selecionável: o desktop virtual inteiro (composto) ou um monitor.
  ([ADR-0002](adr/ADR-0002-video-pipeline.md), [ADR-0008](adr/ADR-0008-multi-monitor-capture.md),
  [ADR-0009](adr/ADR-0009-video-codec-selection.md), [ADR-0010](adr/ADR-0010-h264-explicit-option.md))
- **Entrada:** eventos de baixo nível com sequência e confirmação; gestos interpretados no cliente; as teclas de um
  teclado ligado ao celular vão pela posição, e o Windows aplica o idioma dele; `Injector` como única saída para
  `SendInput`. ([ADR-0003](adr/ADR-0003-input-event-protocol.md),
  [ADR-0012](adr/ADR-0012-physical-keyboard-and-mouse.md))
- **Isolamento de testes:** só o executável do host importa o adaptador real de `SendInput`; uma verificação em
  `scripts/verify.sh` impede que testes dependam dele. ([ADR-0005](adr/ADR-0005-host-boundaries-and-packages.md),
  [RULE-002](../product/rules.md))

## Fluxo de dados

1. **Conexão e pareamento:** o host exibe `IP:porta` (texto e QR Code) e o PIN. O cliente abre TCP + TLS, troca
   versão e capacidades, envia o PIN pelo canal cifrado e recebe o token de sessão. Um celular autorizado pede para
   entrar sem PIN, e o host confere a chave que ele apresentou no TLS.
2. **Vídeo:** o host captura uma região do desktop virtual em pixels físicos — o desktop virtual inteiro (modo
   composto) ou um monitor (modo individual) —, sem ampliação e até 1920×1080 por fluxo, descarta quadros antes de
   codificar quando o anterior ainda não foi enviado, codifica e envia com carimbo de captura. O cliente decodifica
   o JPEG ou, com H.264, usa o `MediaCodec`, e apresenta sempre o quadro mais recente no `SurfaceView`, ajustado à
   área; a pinça amplia localmente a visualização do JPEG sem alterar o fluxo. A posição do cursor chega em mensagem
   própria, em pixels do quadro exibido, e é desenhada pelo cliente na posição transformada pelo zoom. Quando o Windows
   mostra uma tela protegida, ou quando a captura falha, o host avisa o cliente em vez de enviar quadros.
3. **Entrada:** o cliente converte gestos, teclado virtual e o teclado e o mouse ligados ao celular em eventos de
   movimento, botão, rolagem, tecla, posição de tecla e texto, com número de sequência. O host valida, aplica em ordem
   por um único executor e confirma cumulativamente.
4. **Queda e reconexão:** a conexão é considerada caída depois de 3 s sem tráfego ou quando acaba sem `Close`,
   inclusive no meio de uma mensagem; o host solta teclas e botões presos; o cliente desativa a entrada, descarta
   eventos não confirmados e tenta reconectar com o token, com tentativas limitadas.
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
| [ADR-0009](adr/ADR-0009-video-codec-selection.md) | H.264 via `ffmpeg` opcional e JPEG com SIMD (`jpegn`) sempre disponível | Accepted |
| [ADR-0010](adr/ADR-0010-h264-explicit-option.md) | JPEG como padrão e H.264 só com `-codec h264`, em vez de automático quando há `ffmpeg` (substitui essa condição nos ADRs 0002 e 0009) | Accepted |
| [ADR-0011](adr/ADR-0011-two-finger-pan-when-zoomed.md) | Com zoom, dois dedos movem a imagem nos dois modos de controle (substitui essa regra do modo Trackpad no ADR-0008) | Accepted |
| [ADR-0012](adr/ADR-0012-physical-keyboard-and-mouse.md) | Teclado e mouse ligados ao celular: tecla enviada pela posição, mouse sem captura, protocolo na versão 3 e modo imersivo (amplia a lista de eventos do ADR-0003) | Accepted |
| [ADR-0013](adr/ADR-0013-app-preferences.md) | Escolhas do usuário no aplicativo guardadas em `SharedPreferences`, em arquivo próprio e fora das cópias de segurança | Accepted |
| [ADR-0014](adr/ADR-0014-authorized-phones.md) | O computador escolhe entre PIN em toda sessão e só na primeira vez; o celular autorizado é reconhecido por uma chave do Android Keystore, apresentada no TLS (acrescenta uma segunda forma de começar uma sessão ao ADR-0004) | Accepted |

O mantenedor confirmou, ao aceitar o [ADR-0004](adr/ADR-0004-pairing-and-session-security.md), o risco de interposição
ativa no primeiro pareamento (modelo TOFU) e a restrição de uma sessão ativa por vez. O texto do ADR ainda diz "a
confirmar pelo mantenedor" porque um ADR aceito não é editado.

## Pendências de confirmação

Fatos que ainda precisam de pesquisa (`RES`) ou verificação (`VAL`). Os que envolvem entrada real ou execução no
ambiente do mantenedor passam pelo gate de operação irreversível ([safety](../governance/safety.md)).

| Pendência | Origem |
|---|---|
| Perda da duplicação DXGI por UAC e por troca de modo de vídeo (o bloqueio de tela está confirmado) | [RES-002](../knowledge/research/RES-002-dxgi-capture.md) |
| Latência e fps com um desktop real e pela rede Wi-Fi (a medição existente usou uma animação e cabo USB) | [VAL-002](../quality/validations/VAL-002-dxgi-capture-validation.md) |
| `SendInput` absoluto sob DPI por monitor, `KEYEVENTF_UNICODE`, teclas estendidas, precisão de 5 px | [ADR-0003](adr/ADR-0003-input-event-protocol.md) |
| Entrada com `MOUSEEVENTF_VIRTUALDESK` em monitores com escalas diferentes | [ADR-0008](adr/ADR-0008-multi-monitor-capture.md) |
| Comportamento de monitores desligados, desconectados e em suspensão, e de mudança de escala durante a sessão | [ADR-0008](adr/ADR-0008-multi-monitor-capture.md) |
| Legibilidade de texto de 12 pt a 100% de zoom com H.264 e JPEG | [ADR-0002](adr/ADR-0002-video-pipeline.md) |
| Captura de texto do IME no aparelho, sem perda | [ADR-0006](adr/ADR-0006-android-client-architecture.md) |
| Recusa de um computador com certificado diferente, no aparelho ([SPEC-002](../specs/SPEC-002-connection-pairing-and-session.md) AC-15) | [ADR-0004](adr/ADR-0004-pairing-and-session-security.md) |
| Chave do Android Keystore depois de reiniciar o celular (o uso no TLS 1.3 está confirmado) | [RES-006](../knowledge/research/RES-006-android-keystore-client-key.md) |
| Mouse ou teclado sem fio que dorme: se o Android o informa como desligado | [RES-005](../knowledge/research/RES-005-android-physical-keyboard-and-mouse.md#experimentos), experimento E4 |
| Teclas enviadas pela posição, Num Lock com a marca de tecla estendida, botões laterais, o `Ctrl` que impede os menus e a soltura depois de uma tela protegida | [ADR-0012](adr/ADR-0012-physical-keyboard-and-mouse.md) |
| Tecla solta com uma janela elevada em foco: se ela continuar apertada no Windows, o host passa a soltar de novo quando outra janela receber o foco | [ADR-0012](adr/ADR-0012-physical-keyboard-and-mouse.md) |
| Soltar `Ctrl`+`Alt`+`Shift` sem outra tecla, em um Windows com mais de um idioma de teclado: se trocar o idioma, o host envia antes uma tecla sem função | [ADR-0012](adr/ADR-0012-physical-keyboard-and-mouse.md) |
| Limites de 150 ms e 100 ms da qualidade da conexão, por Wi-Fi | [SPEC-009](../specs/SPEC-009-session-screen.md#qualidade-da-conexão) |
| As cinco velocidades do cursor no uso, no aparelho; os nomes ficam, e só os multiplicadores mudam | [SPEC-010](../specs/SPEC-010-app-settings.md#velocidade-do-cursor) |
| Conferência no aparelho ou no Windows, ainda sem `VAL`: SPEC-002 AC-14 (por QR Code e sem internet) e AC-18 a AC-20; SPEC-003 AC-27 e AC-30; SPEC-004 AC-13 (soltura dos botões depois de uma queda), AC-27 e AC-28; SPEC-005 AC-7, AC-12 e AC-14; SPEC-006 AC-10, AC-11 e AC-12; na SPEC-007 à SPEC-011, todo critério verificado no aparelho ou no Windows | As próprias especificações |
| Margens do app no Android 15 ou mais novo, que desenha os apps por trás das barras do sistema (sem aparelho para conferir) | [Mudanças do Android 15](https://developer.android.com/about/versions/15/behavior-changes-15) |
| Custo isolado do TLS na latência (a latência medida já inclui o TLS) | [ADR-0004](adr/ADR-0004-pairing-and-session-security.md) |
| Aviso do firewall do Windows na primeira execução do host | [ADR-0001](adr/ADR-0001-transport-and-session-protocol.md) |
| Efeito de `KEY_LOW_LATENCY` na decodificação H.264 do aparelho | [ADR-0002](adr/ADR-0002-video-pipeline.md) |
| Banda dos quadros H.264 repetidos com a tela parada | [ADR-0002](adr/ADR-0002-video-pipeline.md) |

## Restrições

- Host Go compatível com `CGO_ENABLED=0` no Windows.
- Aplicativo com `minSdk` 29, a primeira versão do Android com TLS 1.3 nativo.
- Nenhum teste automatizado chama `SendInput` real, abre rede real ou captura a tela do usuário
  ([RULE-002](../product/rules.md)).
- `ffmpeg` nunca é obrigatório nem distribuído com o host.
