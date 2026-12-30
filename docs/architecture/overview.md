# Visão da arquitetura

<!-- Documento vivo, sem cabeçalho YAML. Atualizado quando uma decisão muda a estrutura. As decisões ficam nos ADRs
em adr/. -->

## Contexto

O **Lazy Remote** é um sistema cliente-servidor para controle remoto de um computador Windows a partir de um
dispositivo Android na mesma rede local (LAN), sem infraestrutura externa. O host (`host-windows/`) e o aplicativo
(`android-app/`) estão implementados. No Windows, o host tem uma janela, um ícone ao lado do relógio e avisos
([SPEC-014](../specs/SPEC-014-windows-window.md)); o terminal fica para diagnóstico. A versão 0.1.0 e a captura DXGI
foram conferidas em computador e aparelho reais
([VAL-001](../quality/validations/VAL-001-mvp-device-validation.md),
[VAL-002](../quality/validations/VAL-002-dxgi-capture-validation.md)). O aplicativo do protocolo 3 foi conferido no
aparelho ([VAL-003](../quality/validations/VAL-003-protocol-3-app-on-device.md)), e a entrada real, no Windows
([VAL-004](../quality/validations/VAL-004-real-input-on-windows.md)). O do protocolo 4 também foi conferido no aparelho
([VAL-005](../quality/validations/VAL-005-known-computers-on-device.md)), e a janela do host, no computador
([VAL-007](../quality/validations/VAL-007-windows-window-on-computer.md)). O que falta está nas
[pendências](#pendências-de-confirmação).

## Componentes

| Componente | Responsabilidade | Depende de |
|---|---|---|
| `host-windows/` (Go, um processo, sem CGO) | Servidor TCP/TLS na LAN, pareamento por PIN, celulares autorizados, sessão e revogação, captura e codificação da tela, injeção de mouse e teclado, e a janela, o ícone ao lado do relógio e os avisos | APIs do Windows por `syscall` (DXGI, GDI, `SendInput`, registro); Wails 3 e WebView2, na janela; `ffmpeg`, só com a opção `-codec h264` |
| ↳ núcleo (`internal/protocol`, `pairing`, `session`, `input`, `video`, `lan`, `clock`) | Regras e cálculos; define as portas `Capturer`, `Encoder`, `Injector`, `Clock`; codifica JPEG em Go puro (`jpegn`) | Nada do Windows ([ADR-0005](adr/ADR-0005-host-boundaries-and-packages.md)) |
| ↳ janela (`internal/window`, `window/page`, `present`, `settings`, `replace`, `startup`, `noticekeys`, `icon`) | O que a janela, o ícone, o menu e os avisos mostram e o que cada clique faz; as telas em HTML, CSS e JavaScript; o que o terminal e a janela dizem igual; as opções guardadas; a troca de um arquivo que outro programa pode estar lendo, usada também na lista de celulares; o início com o Windows, a limpeza de uma chave dos avisos e o desenho do ícone | Núcleo; nada do Windows nem do Wails ([ADR-0016](adr/ADR-0016-windows-window.md)) |
| ↳ adaptadores (`internal/server`, `search`, `security`, `authorized`, `options`, `console` e `adapters/*`) | Rede, resposta à procura dos celulares, nome e interfaces de rede do computador, certificado do host, lista de celulares autorizados em arquivo, opções de linha de comando, interface no terminal, monitores, captura DXGI/GDI, H.264 pelo processo `ffmpeg`, `SendInput`, janela, ícone e avisos pelo Wails (só `adapters/wailsui`), registro do usuário, pedido para manter o computador acordado, mensagens do Windows e janela de terminal | Núcleo, janela e sistema operacional |
| WebView2 (Microsoft Edge, instalado no Windows e atualizado pela Microsoft) | Mostra a janela, em processos próprios, e guarda os arquivos de trabalho dele em `%LOCALAPPDATA%\LazyRemote\WebView2` | A página que vai dentro do programa |
| `android-app/` (Kotlin + Jetpack Compose) | Procura dos computadores conhecidos, conexão e pareamento, decodificação e exibição do vídeo, gestos, teclado virtual, teclado e mouse ligados ao celular, modo imersivo, configurações e reconexão | Android SDK (`MediaCodec`, `SurfaceView`, câmera, Android Keystore) |
| ↳ `:protocol` e `:client-core` (Kotlin/JVM) | Mensagens do protocolo e da procura; computadores conhecidos e situação de cada um, caminho da primeira tela até a sessão, escolha da conexão que segue e da rede por onde sai, reconexão; disposição e avisos da tela da sessão, gestos, conversão de coordenadas, teclado e mouse ligados ao celular e configurações | Nada do Android ([ADR-0006](adr/ADR-0006-android-client-architecture.md)) |
| ↳ `:app` (Android) | Interface Compose e adaptadores Android (socket TLS, procura em UDP, redes do celular, decodificador, câmera com CameraX e ZXing, teclas e mouse, chaves no Android Keystore, preferências) | `:protocol`, `:client-core`, Android SDK |
| Especificações e contrato de protocolo ([SPEC-001](../specs/SPEC-001-session-protocol.md) a [SPEC-014](../specs/SPEC-014-windows-window.md); estado em cada documento) | Formato exato dos quadros e mensagens de controle, vídeo, entrada e tempo, e comportamento funcional do produto | [ADR-0001](adr/ADR-0001-transport-and-session-protocol.md), [ADR-0003](adr/ADR-0003-input-event-protocol.md), [ADR-0012](adr/ADR-0012-physical-keyboard-and-mouse.md), [ADR-0014](adr/ADR-0014-authorized-phones.md) |

## Fronteiras e contratos

- **Rede:** uma conexão TCP por sessão, com TLS 1.3, `TCP_NODELAY` e quadros binários `tipo | flags | tamanho |
  payload`; vídeo, entrada, controle e tempo multiplexados por tipo de mensagem. Somente origens de endereço privado
  ou local são aceitas. ([ADR-0001](adr/ADR-0001-transport-and-session-protocol.md),
  [ADR-0004](adr/ADR-0004-pairing-and-session-security.md))
- **Procura:** o host responde em UDP, na porta de mesmo número, a quem pergunta por ele na rede local, com a porta e a
  impressão digital do certificado. Ele nunca se anuncia, e a resposta não prova nada: a identidade é conferida no TLS.
  O aplicativo pergunta com a tela inicial à vista e em cada conexão com um computador conhecido.
  ([ADR-0015](adr/ADR-0015-computer-identity-and-search.md))
- **Computador conhecido:** o aplicativo o reconhece pela impressão digital do certificado, e não pelo endereço. A
  chave do celular, o PIN e o token só saem pela conexão que segue, escolhida depois de o computador provar a
  identidade no TLS. ([ADR-0015](adr/ADR-0015-computer-identity-and-search.md))
- **Pareamento:** PIN de 6 dígitos de uso único e validade de 10 min, bloqueio de 5 min por IP após 5 falhas, token
  de sessão em memória para reconexão, certificado do host fixado no cliente após o primeiro pareamento, uma sessão
  ativa por vez. ([ADR-0004](adr/ADR-0004-pairing-and-session-security.md))
- **Celular autorizado:** com o PIN só na primeira vez (chave da janela, ou `-pin once` no terminal), o celular que
  acerta o PIN entra na lista do computador e depois começa a sessão sem PIN. Ele é reconhecido por uma chave do Android
  Keystore, apresentada como certificado do cliente no TLS. ([ADR-0014](adr/ADR-0014-authorized-phones.md))
- **Vídeo:** `Capturer` (DXGI Desktop Duplication por saída, com GDI como alternativa para a região) → `Encoder` (JPEG
  em Go puro com SIMD, padrão e sempre disponível; H.264 via `ffmpeg`, só com a opção `-codec h264` ao iniciar o host).
  A região capturada é uma fonte selecionável: o desktop virtual inteiro (composto) ou um monitor.
  ([ADR-0002](adr/ADR-0002-video-pipeline.md), [ADR-0008](adr/ADR-0008-multi-monitor-capture.md),
  [ADR-0009](adr/ADR-0009-video-codec-selection.md), [ADR-0010](adr/ADR-0010-h264-explicit-option.md))
- **Entrada:** eventos de baixo nível com sequência e confirmação; gestos interpretados no cliente; as teclas de um
  teclado ligado ao celular vão pela posição, e o Windows aplica o idioma dele; `Injector` como única saída para
  `SendInput`. ([ADR-0003](adr/ADR-0003-input-event-protocol.md),
  [ADR-0012](adr/ADR-0012-physical-keyboard-and-mouse.md))
- **Janela:** o que a janela, o ícone, o menu e os avisos mostram é calculado em Go (`internal/window`), sem Windows e
  sem Wails. Só `adapters/wailsui` importa o Wails: ele entrega o estado à página e recebe dela uma lista fechada de
  comandos, só da própria página. A página não decide nada sobre PIN, sessão ou autorização, não carrega nada de fora do
  programa e não recebe nenhuma permissão do navegador. A janela não abre nenhuma porta.
  ([ADR-0016](adr/ADR-0016-windows-window.md), [SPEC-014](../specs/SPEC-014-windows-window.md#segurança))
- **Terminal:** com `-terminal`, o mesmo programa funciona só em uma janela de terminal, sem a janela do programa, o
  ícone e os avisos, para diagnóstico. ([ADR-0016](adr/ADR-0016-windows-window.md))
- **Isolamento de testes:** só o executável do host importa o adaptador real de `SendInput`; uma verificação em
  `scripts/verify.sh` impede que testes dependam dele. A mesma verificação impede que o Wails saia do adaptador dele e
  que um teste use a pasta ou o registro do usuário. ([ADR-0005](adr/ADR-0005-host-boundaries-and-packages.md),
  [ADR-0016](adr/ADR-0016-windows-window.md), [RULE-002](../product/rules.md))

## Fluxo de dados

1. **Conexão e pareamento:** o host exibe os endereços do computador (em texto e, até três, no QR Code) e o PIN, e
   acompanha as mudanças da rede. O cliente abre TCP + TLS com todos os endereços que tem ao mesmo tempo, os guardados e
   os da procura ou os digitados e lidos, e segue pela primeira conexão em que o computador certo prova quem é. Nela,
   troca versão e capacidades, envia o PIN pelo canal cifrado e recebe o token de sessão e o nome do computador. Um
   celular autorizado pede para entrar sem PIN, e o host confere a chave que ele apresentou no TLS.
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
   eventos não confirmados e tenta reconectar com o token, com tentativas limitadas, nos endereços guardados e nos que
   a procura achar. Sem rede local no celular, ele espera a rede voltar, dentro do mesmo prazo.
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
| [ADR-0015](adr/ADR-0015-computer-identity-and-search.md) | O computador é reconhecido pela impressão digital do certificado, e não pelo endereço; o app o procura na rede local por UDP; o QR Code leva até três endereços; protocolo na versão 4 com o nome do computador (altera pontos dos ADRs 0001, 0004, 0006, 0007 e 0014) | Accepted |
| [ADR-0016](adr/ADR-0016-windows-window.md) | Janela do programa do Windows em HTML, com o Wails 3 e o WebView2, no mesmo programa em Go; o terminal fica para diagnóstico (a regra 7 do ADR-0005 passa a valer só para ele) | Accepted |
| [ADR-0017](adr/ADR-0017-release-distribution.md) | Versões na página do GitHub: o APK, assinado com a chave que só o mantenedor tem, e um ZIP com o programa do Windows, sem assinatura, a licença e o aviso de terceiros | Accepted |

O mantenedor confirmou, ao aceitar o [ADR-0004](adr/ADR-0004-pairing-and-session-security.md), o risco de interposição
ativa no primeiro pareamento (modelo TOFU) e a restrição de uma sessão ativa por vez. O texto do ADR ainda diz "a
confirmar pelo mantenedor" porque um ADR aceito não é editado.

## Pendências de confirmação

Fatos que ainda precisam de pesquisa (`RES`) ou verificação (`VAL`). Os que envolvem entrada real ou execução no
ambiente do mantenedor passam pelo gate de operação irreversível ([safety](../governance/safety.md)).

| Pendência | Origem |
|---|---|
| Perda da duplicação DXGI por UAC e por troca de modo de vídeo (o bloqueio de tela está confirmado) | [RES-002](../knowledge/research/RES-002-dxgi-capture.md) |
| Primeira imagem de cada fonte na troca de tela, vista no aparelho, e depois de uma perda de verdade, como a de um monitor que muda de lugar (SPEC-003 AC-15) | [VAL-002](../quality/validations/VAL-002-dxgi-capture-validation.md#primeira-imagem-de-cada-fonte-2026-12-24) |
| Latência e fps com um desktop real e pela rede Wi-Fi (a medição existente usou uma animação e cabo USB), com H.264, que não foi medido, e em um monitor que não seja de 1920×1080 (SPEC-003 AC-13 e AC-26) | [VAL-002](../quality/validations/VAL-002-dxgi-capture-validation.md) |
| Comportamento de monitores desligados, desconectados e em suspensão, e de mudança de escala durante a sessão | [ADR-0008](adr/ADR-0008-multi-monitor-capture.md) |
| Legibilidade de texto de 12 pt a 100% de zoom com H.264 e JPEG (SPEC-003 AC-14) | [ADR-0002](adr/ADR-0002-video-pipeline.md) |
| Mouse ou teclado sem fio que dorme: se o Android o informa como desligado | [RES-005](../knowledge/research/RES-005-android-physical-keyboard-and-mouse.md#experimentos), experimento E4 |
| Tecla solta com uma janela elevada em foco continua apertada no Windows ([VAL-004](../quality/validations/VAL-004-real-input-on-windows.md), E19). Falta decidir se o host passa a soltar de novo quando outra janela receber o foco | [ADR-0012](adr/ADR-0012-physical-keyboard-and-mouse.md) |
| Soltar `Ctrl`+`Alt`+`Shift` sem outra tecla, em um Windows com mais de um idioma de teclado: se trocar o idioma, o host envia antes uma tecla sem função. Entre dois teclados do mesmo idioma, não troca | [ADR-0012](adr/ADR-0012-physical-keyboard-and-mouse.md) |
| Procura e conexão com o celular como ponto de acesso, com e sem o Wi-Fi dele ligado, com o computador no Wi-Fi e com uma VPN ligada no celular (SPEC-012 AC-36) | [RES-008](../knowledge/research/RES-008-finding-the-computer-on-the-local-network.md#experimentos), experimentos E9 e E10 |
| Limites de 150 ms e 100 ms da qualidade da conexão, por Wi-Fi | [SPEC-009](../specs/SPEC-009-session-screen.md#qualidade-da-conexão) |
| As cinco velocidades do cursor no uso, no aparelho; os nomes ficam, e só os multiplicadores mudam | [SPEC-010](../specs/SPEC-010-app-settings.md#velocidade-do-cursor) |
| Entrada real no Windows, o que ficou em parte: latência medida pelo app (SPEC-004 AC-12, SPEC-005 AC-10 e SPEC-007 AC-17), perda nos movimentos por toque (SPEC-004 AC-12) e um teclado físico (SPEC-007 AC-17) | [VAL-004](../quality/validations/VAL-004-real-input-on-windows.md#conclusão) |
| App com o vídeo em H.264; no aparelho, só o JPEG foi conferido (SPEC-003 AC-30 e SPEC-009 AC-13) | [VAL-003](../quality/validations/VAL-003-protocol-3-app-on-device.md) e [VAL-005](../quality/validations/VAL-005-known-computers-on-device.md) |
| App do protocolo 4, o que ficou em parte no aparelho: leitura do QR Code sem internet (SPEC-002 AC-26), Voltar em duas telas de PIN (SPEC-002 AC-18), `"Conectar de novo"` com o computador em outro endereço e a lista de celulares do computador (SPEC-011 AC-18), dois desconhecidos no primeiro pareamento (SPEC-012 AC-6) e Wi-Fi sem internet (SPEC-012 AC-35) | [VAL-005](../quality/validations/VAL-005-known-computers-on-device.md#conclusão) |
| Leitura do QR Code no Windows Terminal e em outros celulares; só o `conhost` e um celular foram conferidos | [RES-009](../knowledge/research/RES-009-open-source-qr-reader.md) |
| App em outros aparelhos: outras versões do Android, navegação por botões, outros teclados de tela, bordas reservadas (SPEC-009 AC-25) e outros mouses que se apresentam como teclado (SPEC-008 AC-20) | [VAL-003](../quality/validations/VAL-003-protocol-3-app-on-device.md) e [VAL-005](../quality/validations/VAL-005-known-computers-on-device.md) |
| Margens do app no Android 15 ou mais novo, que desenha os apps por trás das barras do sistema (sem aparelho para conferir) | [Mudanças do Android 15](https://developer.android.com/about/versions/15/behavior-changes-15) |
| Custo isolado do TLS na latência (a latência medida já inclui o TLS) | [ADR-0004](adr/ADR-0004-pairing-and-session-security.md) |
| Aviso do firewall do Windows na primeira execução do host e quando o executável muda de nome ou de pasta | [ADR-0001](adr/ADR-0001-transport-and-session-protocol.md), [ADR-0016](adr/ADR-0016-windows-window.md) |
| Efeito de `KEY_LOW_LATENCY` na decodificação H.264 do aparelho | [ADR-0002](adr/ADR-0002-video-pipeline.md) |
| Banda dos quadros H.264 repetidos com a tela parada | [ADR-0002](adr/ADR-0002-video-pipeline.md) |
| Janela em outra escala de tela e no Windows 11 | [ADR-0016](adr/ADR-0016-windows-window.md), por `VAL` quando houver onde |
| Tecla Windows, `Alt`+`Tab`, mouse e teclado pela janela, vídeo pela rede e janela grande, antes do papel de controlador | [ADR-0016](adr/ADR-0016-windows-window.md) |

## Restrições

- Host Go compatível com `CGO_ENABLED=0` no Windows. O Go mínimo é o de `host-windows/go.mod`, hoje 1.26, que o Wails
  pede.
- A janela usa o Wails 3.2.0, com a versão fixa no `go.mod`, sem a ferramenta de linha de comando dele, e o programa é
  compilado sempre com `-tags production` ([ADR-0016](adr/ADR-0016-windows-window.md)).
- A janela precisa do Microsoft Edge WebView2, que falta em poucos computadores com Windows 10. Sem ele, uma mensagem
  diz o que falta e o programa não abre; com `-terminal`, ele funciona.
- Aplicativo com `minSdk` 29, a primeira versão do Android com TLS 1.3 nativo.
- Nenhum teste automatizado chama `SendInput` real, abre rede real, captura a tela, abre janela ou aviso, nem usa o
  registro ou a pasta de configuração do usuário ([RULE-002](../product/rules.md)).
- `ffmpeg` nunca é obrigatório nem distribuído com o host.
