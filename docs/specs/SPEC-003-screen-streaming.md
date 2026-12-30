---
id: SPEC-003
title: Transmissão e visualização da tela
status: Implemented
created: 2026-12-09
updated: 2026-12-30
related: [FR-002, FR-003, NFR-001, RULE-002, ADR-0001, ADR-0002, ADR-0003, ADR-0005, ADR-0006, ADR-0008, ADR-0009, ADR-0010, ADR-0011, RES-001, RES-002, RES-003, RES-004, SPEC-001, SPEC-004, SPEC-005, SPEC-006, SPEC-007, SPEC-008, SPEC-009]
superseded_by:
---

# SPEC-003 — Transmissão e visualização da tela

## Resumo

Descreve como as telas do Windows chegam ao celular durante uma sessão: captura de todos os monitores, geometria do
desktop virtual, modos de exibição composto e monitor individual, resolução enviada, ritmo de quadros, descarte,
codecs, posição do cursor entre telas, zoom e deslocamento da visualização no cliente, pausa, tela protegida do
Windows e como a latência e a taxa de quadros de
[NFR-001](../product/requirements.md) são medidas. As mensagens estão
em [SPEC-001](SPEC-001-session-protocol.md); a decisão estrutural que acrescenta multitelas e zoom de vídeo está em
[ADR-0008](../architecture/adr/ADR-0008-multi-monitor-capture.md).

## Escopo

**Dentro:**

- Captura de todos os monitores e da geometria do desktop virtual, incluindo origem negativa e DPI por monitor.
- Modo **Composto** (todas as telas em um quadro) e modo **Monitor individual** (uma tela por vez), com seleção pelo
  cliente.
- Resolução e proporção de cada modo.
- Codec JPEG (padrão, sempre disponível) e H.264 via `ffmpeg` (só por opção explícita).
- Ritmo de 30 fps, mínimo de 20 fps, descarte antes de codificar, repetição em tela estática.
- Posição do cursor no desktop virtual, travessia entre telas e desenho no cliente.
- Exibição no `SurfaceView`, quadro mais recente, sem buffer.
- Zoom por pinça e deslocamento da visualização no cliente (a transformação; o reconhecimento do gesto fica na
  [SPEC-004](SPEC-004-touch-cursor-control.md)).
- Pausa e retomada da visualização.
- Estado de tela protegida (bloqueio, UAC).
- Condições de medição de latência de vídeo e de fps.

**Fora:**

- Reconhecimento dos gestos de pinça, pan e suas interações com cliques e arrastar (ver
  [SPEC-004](SPEC-004-touch-cursor-control.md)).
- Lugar do vídeo na tela, controles em volta dele e avisos ([SPEC-009](SPEC-009-session-screen.md) e, no modo imersivo,
  [SPEC-008](SPEC-008-immersive-mode.md)).
- Áudio e forma real do cursor.
- Fluxos simultâneos em resolução nativa, um por monitor; troca automática de monitor ao cruzar a borda; streaming de
  região de interesse dentro do composto (evoluções possíveis, ver ADR-0008).
- Media Foundation (evolução por novo ADR).

## Comportamento

### Captura

- O host captura uma **região do desktop virtual**, em pixels físicos (processo DPI-aware por monitor v2), pela porta
  `Capturer` ([ADR-0002](../architecture/adr/ADR-0002-video-pipeline.md),
  [ADR-0005](../architecture/adr/ADR-0005-host-boundaries-and-packages.md),
  [ADR-0008](../architecture/adr/ADR-0008-multi-monitor-capture.md)).
- Geometria do desktop virtual, obtida do Windows:
  - retângulo `(virtual_x, virtual_y, virtual_w, virtual_h)`, em pixels físicos; a origem pode ser negativa quando há
    monitor à esquerda ou acima do principal;
  - para cada monitor: índice, retângulo `(x, y, w, h)`, escala efetiva e indicador de principal.
- **Modo Composto:** a região capturada é o retângulo do desktop virtual inteiro. Regiões do retângulo não cobertas
  por monitor são preenchidas em preto.
- **Modo Monitor individual:** a região capturada é o retângulo do monitor escolhido.
- Implementação principal: DXGI Desktop Duplication, criada **por saída** e composta pelo adaptador para a região
  (no modo individual, só a saída do monitor escolhido). Alternativa: GDI `BitBlt`, usado quando a duplicação não pode
  ser criada, com a origem da região (negativa quando for o caso). As duas estão confirmadas em computador real
  ([RES-001](../knowledge/research/RES-001-jpeg-gdi-1080p-performance.md),
  [RES-002](../knowledge/research/RES-002-dxgi-capture.md),
  [VAL-002](../quality/validations/VAL-002-dxgi-capture-validation.md)); os adaptadores são verificados só por
  validação manual, liberada pelo gate.
- Uma duplicação nova entrega uma superfície preta até a primeira imagem do monitor chegar, o que leva cerca de uma
  atualização dele ([RES-002](../knowledge/research/RES-002-dxgi-capture.md)). O host espera por ela até 250 ms: nenhum
  quadro sai com a área de um monitor da região ainda sem imagem, nem com a imagem de antes de uma perda da duplicação.
  Depois desse prazo, o quadro é capturado por GDI.
- A porta `Capturer` recebe a região e devolve um quadro BGRA dela; enumeração de monitores e geometria ficam fora do
  núcleo, em uma porta própria de fontes de exibição, testável com dados simulados.
- Perda da duplicação (troca de modo, tela protegida): o adaptador DXGI tenta recriá-la no máximo uma vez por segundo,
  enquanto a sessão durar. Enquanto não recria, valem a [tela protegida](#tela-protegida) ou a
  [falha de captura](#falha-de-captura), conforme a causa. Falha de uma saída no composto é tratada como em
  [Erros](#erros): o adaptador tenta as demais e/ou o GDI antes de declarar falta de captura.
- O DXGI só enxerga os monitores ligados à placa de vídeo padrão. No modo individual, um monitor de outra placa é
  capturado por GDI; no composto, a área dele fica preta
  ([roadmap](../product/roadmap.md#diferenças-entre-o-código-e-as-especificações)).
- Toda mudança que altere a região capturada — troca de modo, troca de monitor, resolução, escala, conexão ou
  desconexão de monitor — gera nova geometria de exibição e, quando a região muda, novo `StreamConfig` com
  `config_id` novo, seguido de quadro-chave. Se apenas outro monitor mudou, a lista de monitores é reenviada sem novo
  `StreamConfig`.

### Lista e seleção de monitores

A [SPEC-001](SPEC-001-session-protocol.md) define as mensagens abaixo, conforme o
[ADR-0008](../architecture/adr/ADR-0008-multi-monitor-capture.md). Esta SPEC descreve o comportamento que as usa.

- **`MonitorList` (H→C):** `virtual_x i32`, `virtual_y i32`, `virtual_w u16`, `virtual_h u16`,
  `monitor_count u8`, `source u8` (0 = composto; 1–`monitor_count` = índice do monitor de mesmo valor) e, para cada
  monitor, `index u8` (1 a `monitor_count`), `x i32`, `y i32`, `w u16`, `h u16`, `scale u16` (percentual) e
  `primary u8`.
- **`MonitorSelect` (C→H):** `source u8`, com o mesmo significado. Não tem número de sequência: não é um evento de
  entrada e não é confirmado por `InputAck`.
- O host envia `MonitorList` depois de `SessionAccepted` e antes do primeiro `StreamConfig`, e novamente sempre que a
  geometria de exibição mudar. Os índices valem apenas para a lista mais recente.
- Seleção igual à fonte atual não gera novo fluxo. Seleção de um índice que não existe na lista atual (corrida com
  conexão/desconexão de monitor) é ignorada: o host mantém a fonte atual e reenvia `MonitorList`. A sessão não cai.
- Seleção válida e diferente da fonte atual produz nova `StreamConfig` (novo `config_id`) e quadro-chave.
- Com um único monitor, os modos são equivalentes; `source` é sempre 0 (composto) e o cliente não mostra o seletor.
- Enquanto o vídeo está pausado, o host recusa `MonitorSelect` mantendo a fonte atual e reenvia `MonitorList` com a
  fonte efetiva; o cliente desabilita o seletor na pausa.

### Resolução e proporção

- A região capturada tem `desktop_w × desktop_h` iguais ao tamanho da região (desktop virtual no composto, monitor no
  individual).
- **Modo Monitor individual:** resolução enviada `frame_w × frame_h`:
  - igual à capturada quando `desktop_w ≤ 1920` e `desktop_h ≤ 1080`;
  - caso contrário, reduzida pelo fator `min(1920 / desktop_w, 1080 / desktop_h)`, arredondando para o número par mais
    próximo (mínimo 2, sem ultrapassar 1920×1080), preservando a proporção com erro máximo de 1 px em cada eixo.
- **Modo Composto:** resolução enviada sem ampliação:
  - igual à do desktop virtual quando `desktop_w ≤ 1920` e `desktop_h ≤ 1080`;
  - caso contrário, reduzida pela mesma regra, com ambos os lados ≤ 1920×1080 e números pares.
  - O composto é visão geral: com mais de um monitor, cada monitor pode ficar abaixo de 1280×720 **dentro do quadro
    composto**. A garantia de FR-002 (1280×720 no mínimo, 1920×1080 recomendado) é medida **por monitor no modo
    individual**, com a resolução nativa do monitor quando ela couber no limite.
- Não há ampliação em nenhum modo. O zoom da pinça é local no cliente e não altera `frame_w × frame_h`.
- Monitor menor que 1280×720 no modo individual: transmitido na resolução nativa; o cliente mostra o aviso de
  resolução abaixo do mínimo suportado (ver [Erros](#erros)).
  [FR-002](../product/requirements.md) exige suporte a partir de
  1280×720; abaixo disso o comportamento não é garantido.
- No modo composto, quando a redução deixar a menor dimensão de algum monitor abaixo de 1280×720, o cliente mostra o
  aviso de que o composto é uma visão geral e indica o modo monitor individual para leitura (texto na Interface).

### Codec

- **JPEG em Go puro** é o padrão e está sempre disponível: qualidade 80, subamostragem 4:2:0
  ([ADR-0009](../architecture/adr/ADR-0009-video-codec-selection.md)).
- **H.264 via `ffmpeg`** é opcional: o host só o usa quando é iniciado com `-codec h264`. Ter o `ffmpeg` instalado não
  muda o codec ([ADR-0010](../architecture/adr/ADR-0010-h264-explicit-option.md)).
- Sem a opção, o `Hello` do host lista só JPEG e o host não executa nenhum processo externo.
- Com a opção, o host procura o executável `ffmpeg` no `PATH`; se não o encontra, não inicia e diz por quê (ver
  [Erros](#erros)). O `Hello` lista H.264 e JPEG: o host usa H.264 quando o cliente aceita, e JPEG quando o cliente não
  aceita ou quando o `ffmpeg` falha durante a sessão.
- Parâmetros do H.264: `libx264` com `veryfast` e `zerolatency`, `yuv420p` (o único formato aceito pelos decodificadores
  do Android), perfil baseline, nível 4.1, sem quadros B, quadro-chave a cada 30 quadros (1 s) e sem bitrate fixo.

### Ritmo e descarte

- Ritmo-alvo: **30 fps** (`target_fps = 30` em `StreamConfig`); mínimo exigido: 20 fps.
- O host captura no ritmo-alvo. Se ainda houver um `VideoFrame` codificado pendente na fila de vídeo, o quadro
  capturado é descartado antes de codificar ([SPEC-001](SPEC-001-session-protocol.md)). Nenhum quadro codificado é
  descartado.
- Em tela sem mudanças, o host repete o último quadro capturado no ritmo-alvo, para que a taxa entregue não dependa do
  conteúdo ([ADR-0002](../architecture/adr/ADR-0002-video-pipeline.md)).
- Todo `VideoFrame` carrega `capture_us`, o instante da captura no relógio monotônico do host.
- O host envia quadro-chave: no início do fluxo, a cada `KeyframeRequest`, inclusive com a tela parada, após troca de
  `StreamConfig` e, com H.264, no intervalo do codificador. Com JPEG todo quadro é `keyframe = 1`. Com H.264, um
  `KeyframeRequest` é atendido no intervalo seguinte do codificador, em até 1 s, sem reiniciar o `ffmpeg`.

### Cursor

- O host lê a posição do cursor no **desktop virtual** (`GetCursorInfo`, pixels físicos, origem possivelmente
  negativa) e converte para pixels do quadro da região capturada:
  - `fx = floor((cursor_x - região_x) * frame_w / região_w)` e analogamente para `y`, limitados ao quadro;
  - emite `CursorPosition` com `config_id` atual, `x`/`y` no quadro, sempre que a posição muda, no máximo uma vez por
    8 ms (~120 Hz), sem depender do ritmo do vídeo;
  - `visible = 0` quando o cursor está oculto pelo Windows ou fora da região capturada; nesse caso `x` e `y` são 0 e
    ignorados pelo cliente.
- **Composto:** o cursor atravessa de um monitor para outro sem descontinuidade; a posição no quadro acompanha a
  geometria do desktop virtual.
- **Monitor individual:** o cursor real pode sair para um monitor vizinho; o cliente deixa de desenhá-lo até que
  volte à região. O host não troca de monitor sozinho quando o cursor cruza a borda.
- O cliente desenha uma seta padrão na posição recebida, transformada pelo zoom e pelo deslocamento da visualização
  (ver [Exibição no cliente](#exibição-no-cliente)), independentemente da chegada de quadros. A seta tem tamanho
  constante na tela: é sobreposição, não parte do vídeo. A forma real do cursor não é reproduzida.
- A seta só aparece sobre uma imagem atual. Ela some antes do primeiro quadro, durante a troca de tela, na tela
  protegida, na falha de captura e em `Reconnecting`; com o vídeo pausado, continua.
- Ao trocar de `StreamConfig`, o cliente descarta o cursor da configuração anterior até receber uma posição com o
  `config_id` novo.
- Com um mouse ligado ao celular, a seta segue primeiro o ponteiro dele
  ([SPEC-007](SPEC-007-physical-keyboard-and-mouse.md#mouse)).

### Exibição no cliente

- A superfície nativa (`SurfaceView`) fica sempre limitada à área do vídeo, que a [SPEC-009](SPEC-009-session-screen.md)
  e a [SPEC-008](SPEC-008-immersive-mode.md) definem: ela é uma camada separada e **não** é recortada pelos pais. O zoom
  e o deslocamento são aplicados ao conteúdo desenhado na superfície, nunca ao tamanho dela, para que a imagem ampliada
  não invada os controles.
- H.264: `MediaCodec` decodificando direto para a `Surface` de um `SurfaceView`, com `KEY_LOW_LATENCY` quando o
  decodificador oferecer (API 30+), cada quadro de saída liberado imediatamente. Nesse caminho o vídeo fica em `1,0×`:
  ampliar exigiria crescer a superfície (que sobreporia os controles) ou trocar por `SurfaceTexture`/`TextureView`, o
  que exige novo ADR.
- JPEG: decodificado fora da thread da interface e desenhado no mesmo `SurfaceView`, com escala uniforme e origem da
  câmera; o próprio canvas recorta o zoom e o deslocamento. A imagem é redimensionada com filtro de suavização, para o
  texto pequeno não ficar serrilhado. Quando o zoom ou o deslocamento muda sem chegar quadro novo, o último quadro é
  desenhado de novo ([SPEC-004](SPEC-004-touch-cursor-control.md)).
- A tela do celular não apaga por inatividade enquanto a tela de sessão está aberta, inclusive em `Reconnecting` e com o
  vídeo pausado. Fora dela vale o tempo configurado no aparelho.
- O cliente exibe sempre o quadro mais recente; se chegar um quadro enquanto outro JPEG ainda está sendo decodificado, o
  mais antigo não exibido é descartado. Não há buffer de reprodução.
- **Modos de exibição:**
  - **Composto** (inicial, também depois de uma reconexão): o quadro do desktop virtual inteiro é ajustado à área de
    vídeo, preservando a proporção.
  - **Monitor individual:** o quadro do monitor escolhido é ajustado à mesma área.
  - Com um só monitor, o seletor de telas não aparece e o comportamento é o do composto.
- **Ajuste base (100%):** o quadro é ajustado à área disponível preservando a proporção (barras laterais ou
  superior/inferior quando a proporção do celular for diferente). "100%" significa esse ajuste, não um pixel do
  quadro por pixel da tela do celular. Com o teclado aberto no modo paisagem, 100% continua sendo o tamanho de antes
  ([SPEC-009](SPEC-009-session-screen.md#modo-paisagem)).
- **Zoom por pinça:** a visualização do vídeo pode ser ampliada de `1,0×` a `4,0×` nos dois modos de exibição e nos
  dois modos de controle (Trackpad e Toque Direto), com o ponto focal estável. Com H.264 o vídeo fica em
  `1,0×` (ver o caminho de exibição acima); com JPEG o zoom é aplicado ao conteúdo desenhado no canvas. A pinça é
  transformação local: não altera resolução, `StreamConfig`, codec ou taxa de quadros e não envia eventos de entrada. O
  reconhecimento do gesto e os limiares ficam na [SPEC-004](SPEC-004-touch-cursor-control.md).
- **Deslocamento (pan):** limitado para nunca expor área vazia além do quadro no eixo em que a imagem é maior que a
  área; no outro, ela fica centralizada ([SPEC-009](SPEC-009-session-screen.md#imagem-na-área-do-vídeo)). Com
  `zoom > 1,0×`, deslizar dois dedos move a imagem nos dois modos de controle
  ([ADR-0011](../architecture/adr/ADR-0011-two-finger-pan-when-zoomed.md)), e a visualização também **acompanha o
  cursor**, mantendo-o dentro da margem de borda enquanto ele estiver visível. Um cursor com `visible = 0` não move a
  visualização, nem um movido por um mouse ligado ao celular
  ([SPEC-007](SPEC-007-physical-keyboard-and-mouse.md#mouse)). Os gestos estão na
  [SPEC-004](SPEC-004-touch-cursor-control.md).
- **Troca de modo de exibição:** a troca é explícita, pelo seletor de telas; redefine o zoom para 100% e o deslocamento
  para o centro, porque a geometria anterior não vale para a nova região. Nova `StreamConfig` pelo mesmo motivo redefine
  o zoom; rotação do celular preserva o zoom e reajusta o deslocamento aos limites. Enquanto a nova configuração não
  chega, o cliente mantém o último quadro com o aviso "Trocando de tela…".
- **Seletor de telas:** é a [lista de telas](SPEC-009-session-screen.md#lista-de-telas-e-pausa) da sessão, com "Todas as
  telas" e cada monitor pelo índice, com o principal indicado. A seleção envia `MonitorSelect`; o cliente só habilita
  índices da `MonitorList` mais recente. Fica desabilitado em `Reconnecting` e durante a pausa do vídeo.
- Erro de decodificação: o cliente envia `KeyframeRequest` e mantém o último quadro exibido até o próximo quadro-chave.
- Rede e decodificação nunca na thread da interface ([ADR-0006](../architecture/adr/ADR-0006-android-client-architecture.md)).

### Pausar e retomar a visualização

[FR-002](../product/requirements.md) pede que o usuário possa iniciar e interromper a visualização: iniciar é começar a
sessão; interromper é pausar o vídeo sem encerrar a sessão.

- "Pausar vídeo" envia `VideoPause`; o host para de capturar e codificar, responde `VideoState(2)` e continua enviando
  `CursorPosition`, aplicando entrada e mantendo o heartbeat. O seletor de telas fica desabilitado; uma seleção
  recebida durante a pausa é recusada, conforme a seção de lista e seleção.
- "Retomar vídeo" envia `VideoResume`; o host responde `VideoState(1)` e envia quadro-chave da fonte atual.
- Enquanto pausado, o cliente mostra o último quadro esmaecido e o aviso de
  [vídeo pausado](SPEC-009-session-screen.md#estados-visíveis).
- A pausa feita pelo usuário continua até ele retomar, inclusive depois de uma reconexão. O host começa cada conexão
  enviando vídeo; o cliente mostra a primeira imagem dela e envia `VideoPause` de novo. Uma pausa pedida antes da
  primeira imagem também espera por ela. Uma sessão nova começa sem pausa.

### Tela protegida

- Quando a área de trabalho segura (UAC, tela de bloqueio, Ctrl+Alt+Del) está ativa, ela não é capturada nem recebe
  entrada ([ADR-0002](../architecture/adr/ADR-0002-video-pipeline.md), [ADR-0003](../architecture/adr/ADR-0003-input-event-protocol.md)).
- O host envia `VideoState(3)` ao detectar que a captura ficou indisponível por esse motivo, e `VideoState(1)` com
  quadro-chave quando volta. A detecção usa dois sinais documentados: `E_ACCESSDENIED` ao criar a duplicação (a
  Microsoft documenta que só um processo LOCAL_SYSTEM acessa o desktop seguro) e o nome do desktop de entrada diferente
  de `Default` (`OpenInputDesktop`/`GetUserObjectInformationW`). O bloqueio de tela está confirmado
  ([VAL-002](../quality/validations/VAL-002-dxgi-capture-validation.md)); a detecção no UAC é só documentada.
- A primeira fase da tela de bloqueio, antes do pedido de senha, continua sendo capturada: o Windows só troca de desktop
  ao pedir a senha.

### Falha de captura

- Quando a captura falha por outro motivo durante 2 segundos seguidos, o host envia `VideoState(4)` uma vez e continua
  tentando. Vale também para o início da sessão, se o Windows não informar nenhum monitor. Quando ela volta, o host
  envia `VideoState(1)` com quadro-chave.
- Uma falha mais curta não é avisada, porque o DXGI tenta de novo a cada segundo: o cliente mantém o último quadro.
- Pausar o vídeo não muda isso: se a falha avisada continua quando ele é retomado, o host avisa de novo sem esperar.

### Medição de NFR-001

As métricas de [NFR-001](../product/requirements.md) são medidas assim:

| Métrica | Como é medida |
|---|---|
| Taxa de quadros | Quadros **exibidos** pelo cliente por segundo, média em janela de 60 s, no modo **monitor individual** de um monitor 1920×1080 a 60 Hz exibindo conteúdo que muda em todo quadro (vídeo ou animação em tela cheia), na rede de NFR-001. Quadros repetidos de tela estática não entram nesta medição. |
| Latência de vídeo | Para cada quadro exibido: instante de exibição no cliente − `capture_us`, convertido para o relógio do cliente pelo deslocamento estimado com `Ping`/`Pong` (menor RTT da janela). Resultado: percentil 95 em janela de 60 s, na mesma condição. O limite de NFR-001 é aplicado ao percentil 95. |
| Composto e outros monitores | Repetir a medição no modo composto e no modo individual de cada monitor disponível, registrando as métricas alcançadas. NFR-001 não fixa limite para essas condições; o resultado entra na validação, sem alterar os limites do requisito. |

- O cliente tem um **modo instrumentado**, ativado por opção de desenvolvedor. Ele acompanha, em cada quadro,
  `capture_us` e os instantes de recebimento, decodificação e exibição, e grava no log do aparelho um resumo por
  segundo. Fora desse modo nada é registrado.
- A medição de NFR-001 é feita por validação registrada (`VAL`), com cada caminho de codec disponível e nos modos de
  exibição descritos acima.

## Cenários

### Cenário 1 — Um monitor 1920×1080

- **Dado** um único monitor em 1920×1080
- **Quando** a sessão começa
- **Então** o host envia `MonitorList` com um monitor e fonte composta, `StreamConfig` com `frame` e `desktop` iguais
  a 1920×1080, `target_fps = 30`, e o primeiro `VideoFrame` tem `keyframe = 1`; o seletor de telas não aparece no
  cliente

### Cenário 2 — Monitor 2560×1440 no modo individual

- **Dado** um monitor 2560×1440
- **Quando** o usuário seleciona esse monitor
- **Então** o host envia nova `StreamConfig` com `desktop` 2560×1440, `frame` 1920×1080 e `config_id` novo, seguida
  de quadro-chave

### Cenário 3 — Fila de vídeo ocupada

- **Dado** um `VideoFrame` ainda pendente de envio
- **Quando** chega o momento de capturar o próximo quadro
- **Então** o quadro é descartado antes de codificar e nenhum quadro codificado é descartado

### Cenário 4 — Pausa

- **Dado** uma sessão ativa transmitindo
- **Quando** o usuário toca em "Pausar vídeo"
- **Então** o host para de capturar, responde `VideoState(2)`, e o cursor e a entrada continuam funcionando

### Cenário 5 — UAC

- **Dado** uma sessão ativa
- **Quando** o Windows mostra a confirmação de administrador
- **Então** o cliente mostra o aviso de tela protegida sobre o último quadro, e volta ao vídeo ao receber
  `VideoState(1)` e quadro-chave

### Cenário 6 — `ffmpeg` instalado sem a opção de H.264

- **Dado** um computador com o `ffmpeg` no `PATH`
- **Quando** o host é iniciado sem `-codec h264`
- **Então** o `Hello` do host lista só JPEG e o host não executa nenhum processo externo

### Cenário 7 — Duas telas lado a lado no composto

- **Dado** dois monitores 1920×1080 lado a lado, com o desktop virtual em 3840×1080
- **Quando** a sessão começa no modo composto
- **Então** `MonitorList` informa os dois retângulos, o desktop virtual e a fonte composta; `StreamConfig` informa
  `desktop` 3840×1080 e `frame` 1920×540; o cliente mostra as duas telas e o aviso de que o composto é visão geral

### Cenário 8 — Troca para uma tela individual

- **Dado** uma sessão no modo composto com dois monitores
- **Quando** o usuário escolhe a tela 2 no seletor
- **Então** o cliente envia `MonitorSelect(2)`, recebe nova `StreamConfig` com `desktop` igual ao retângulo da tela 2
  e `config_id` novo, recebe quadro-chave e redefine o zoom para 100%; eventos de entrada em voo com o `config_id`
  anterior são rejeitados com `stale_config`

### Cenário 9 — Cursor atravessa telas no composto

- **Dado** o modo composto com duas telas lado a lado
- **Quando** o cursor passa da tela 1 para a tela 2
- **Então** `CursorPosition` continua no mesmo `config_id` e a posição no quadro varia de forma contínua, sem
  `visible = 0` na fronteira

### Cenário 10 — Pinça no modo Trackpad

- **Dado** uma sessão ativa em modo Trackpad, com o vídeo em 100%
- **Quando** o usuário faz pinça para ampliar até 2,0×
- **Então** somente a visualização é ampliada, nenhum evento de entrada é enviado, o ponto focal é preservado e, com o
  cursor se movendo, a visualização acompanha o cursor sem expor área vazia

### Cenário 11 — Pinça e toque no modo Toque Direto

- **Dado** uma sessão ativa em modo Toque Direto com o vídeo em 100%
- **Quando** o usuário amplia para 2,5× e toca em um ponto do vídeo
- **Então** o toque é convertido com o zoom e o deslocamento atuais e o cursor é posicionado no pixel correspondente
  do quadro, sem clique durante a pinça

### Cenário 12 — Monitor desconectado

- **Dado** uma sessão no modo individual da tela 2
- **Quando** a tela 2 é desconectada
- **Então** o host volta ao composto, envia `MonitorList`, nova `StreamConfig` e quadro-chave; o cliente mostra "A tela
  selecionada foi desconectada. Mostrando todas as telas." e mantém a sessão

## Critérios de aceite

| ID | Critério | Requisitos | Verificação |
|---|---|---|---|
| AC-1 | No modo monitor individual, para monitores de referência (1280×720, 1366×768, 1920×1080, 2560×1440, 3840×2160, 3440×1440), a resolução enviada segue a regra de redução, com ambos os lados ≤ 1920×1080, números pares quando reduzida e proporção preservada com erro ≤ 1 px por eixo. | FR-002, ADR-0002, ADR-0008 | Teste de unidade do `video` |
| AC-2 | Com relógio simulado, o pipeline solicita captura a 30 fps; com um quadro pendente, o quadro capturado não é passado ao `Encoder`; nenhum quadro codificado é descartado. | FR-002, NFR-001, ADR-0001, ADR-0002 | Teste de unidade com `Capturer`, `Encoder` e fila simulados |
| AC-3 | Com `Capturer` simulado que não reporta mudanças, o host continua enviando quadros a 30 fps. | FR-002, ADR-0002 | Teste de unidade com relógio simulado |
| AC-4 | O primeiro `VideoFrame` de um fluxo, o seguinte a um `KeyframeRequest`, o seguinte a um novo `StreamConfig` e o primeiro após `MonitorSelect` têm `keyframe = 1`; com H.264, o quadro-chave de um `KeyframeRequest` chega em até 30 quadros. | FR-002, ADR-0002, ADR-0008 | Teste de integração |
| AC-5 | Sem a opção `-codec h264`, mesmo com o `ffmpeg` no `PATH`, o host não oferece H.264 e não cria processo externo. | ADR-0002, ADR-0010 | Teste de unidade da escolha do codec em `internal/video`, com iniciador de H.264 simulado |
| AC-6 | `CursorPosition` é emitido a cada mudança de posição, no máximo um a cada 8 ms, com a posição convertida do desktop virtual para o quadro da região atual; `visible = 0` quando o cursor está oculto ou fora da região, inclusive em monitor individual quando o cursor está em outra tela. | FR-002, FR-003, ADR-0002, ADR-0008 | Teste de unidade com fonte de cursor simulada |
| AC-7 | O cliente ajusta o quadro à área de exibição preservando a proporção, para combinações de referência de quadro e tela, e aplica zoom e deslocamento sem expor área vazia. | FR-002, ADR-0006, ADR-0008 | Teste de unidade da geometria em `:client-core` |
| AC-8 | No cliente, com quadros chegando mais rápido do que a decodificação, só o mais recente é exibido e a fila nunca passa de um quadro aguardando. | NFR-001, ADR-0002, ADR-0006 | Teste de unidade em `:client-core` |
| AC-9 | Após erro de decodificação, o cliente envia `KeyframeRequest` uma vez e mantém o último quadro exibido. O aviso só aparece se o quadro-chave demorar mais de 1 s, e some quando ele chega. | FR-002, ADR-0002, ADR-0006 | Teste de unidade em `:client-core` com relógio simulado |
| AC-10 | `VideoPause` faz o host parar de chamar o `Capturer` e responder `VideoState(2)`, mantendo `CursorPosition`, entrada e heartbeat, e recusar `MonitorSelect`; `VideoResume` volta a capturar a fonte atual e envia quadro-chave. | FR-002, ADR-0008 | Teste de integração |
| AC-11 | Com a captura negada, o host envia `VideoState(3)` uma vez e continua tentando; ao recuperar, envia `VideoState(1)` e quadro-chave. O adaptador DXGI recria a duplicação no máximo uma vez por segundo. | FR-002, ADR-0002 | Servidor: teste com `Capturer` e relógio simulados. Intervalo do adaptador: validação registrada (`VAL`) |
| AC-12 | O modo instrumentado calcula fps e percentil 95 de latência a partir de registros de referência, usando o deslocamento de relógio do menor RTT. | NFR-001, ADR-0002 | Teste de unidade com registros de referência |
| AC-13 | Em 1920×1080 a 60 Hz com conteúdo em movimento, no modo monitor individual e na rede de NFR-001: ≥ 20 fps exibidos e latência de vídeo ≤ 100 ms (percentil 95), para cada codec disponível. | FR-002, NFR-001, ADR-0008 | Validação registrada (`VAL`) |
| AC-14 | Texto de 12 pt é legível no cliente com o Windows em escala de 100%, no modo monitor individual de um monitor 1920×1080 e no ajuste base sem zoom local, para cada codec disponível. | FR-002, ADR-0008 | Validação registrada (`VAL`) |
| AC-15 | Captura DXGI, alternativa GDI e recuperação após perda funcionam no Windows e na GPU do mantenedor, para o composto e para cada monitor. O primeiro quadro de cada fonte já traz a imagem dela. | FR-002, ADR-0002, ADR-0008 | Pesquisa (`RES`) e validação (`VAL`), pelo gate |
| AC-16 | Nenhum teste automatizado desta especificação captura a tela real do usuário, abre rede real, executa `ffmpeg` externo real ou chama o `Injector` real. | RULE-002, ADR-0005 | Verificação automática de dependências de teste em `scripts/verify.sh` e revisão |
| AC-17 | `MonitorList` informa o retângulo do desktop virtual, todos os monitores com retângulo, escala e principal, e a fonte ativa; com layouts simulados de um a quatro monitores, inclusive origem negativa e monitores de alturas diferentes, a lista corresponde à geometria fornecida. | FR-002, ADR-0008 | Teste de unidade de `internal/video` ou das fontes de exibição simuladas |
| AC-18 | No modo composto, para desktops virtuais de referência (1920×1080; 3840×1080; 5120×1440; 5760×1080; 3000×1920), o quadro enviado não amplia, tem ambos os lados ≤ 1920×1080, números pares quando reduzido e proporção preservada com erro ≤ 1 px por eixo. | FR-002, NFR-001, ADR-0008 | Teste de unidade do `video` |
| AC-19 | Selecionar um monitor válido e diferente da fonte atual envia nova `StreamConfig` com `config_id` novo, `desktop` igual ao retângulo do monitor e quadro-chave; selecionar a fonte atual não gera novo fluxo; selecionar índice inexistente mantém a fonte e reenvia `MonitorList`, sem encerrar a sessão. | FR-002, ADR-0008, SPEC-001 | Teste de integração com servidor, capturador e fonte de exibição simulados |
| AC-20 | A conversão da posição do cursor do desktop virtual para o quadro, e de pixel do quadro para coordenada normalizada do desktop virtual, é exata (< 1 px) para o composto e para cada monitor, incluindo origem negativa e monitores fora da origem. | FR-002, FR-003, ADR-0003, ADR-0008 | Teste de unidade com geometrias de referência |
| AC-21 | No modo Trackpad, a pinça altera apenas o zoom local entre `1,0×` e `4,0×`, preserva o ponto focal, não envia eventos de entrada e mantém o cursor visível com o acompanhamento automático da visualização. | FR-002, FR-003, ADR-0006, ADR-0008 | Teste de unidade em `:client-core` |
| AC-22 | No modo Toque Direto, após a pinça, um toque é convertido com o zoom e o deslocamento correntes para o pixel correto do quadro (< 1 px), e nenhum clique é emitido durante a pinça. | FR-003, ADR-0008 | Teste de unidade em `:client-core` |
| AC-23 | Trocar de modo de exibição redefine o zoom para 100% e o deslocamento para o centro; girar o celular preserva o zoom, reajusta o deslocamento dentro dos limites e nunca expõe área vazia. | FR-002, FR-003, ADR-0008 | Teste de unidade em `:client-core` |
| AC-24 | Com a fonte individual ativa, a desconexão do monitor faz o host voltar ao composto, reenviar `MonitorList`, nova `StreamConfig` e quadro-chave, e o cliente exibir o aviso correspondente. | FR-002, ADR-0008 | Teste com fonte de exibição simulada |
| AC-25 | A `MonitorList` reenviada após mudança de geometria invalida os índices anteriores; uma seleção obsoleta não gera fluxo com geometria errada nem encerra a sessão. | FR-002, ADR-0008 | Teste de unidade do servidor com relógio e fonte simulados |
| AC-26 | No modo composto e em monitores diferentes de 1920×1080, fps e latência são registrados em validação separada, sem alterar os limites de NFR-001. | NFR-001, ADR-0008 | Validação registrada (`VAL`) |
| AC-27 | Com a tela de sessão aberta e sem toque, a tela do celular continua ligada além do tempo configurado no aparelho; ao sair dela, volta a apagar normalmente. | FR-002 | Validação no aparelho (`VAL`) |
| AC-28 | A pausa feita pelo usuário continua depois de o app ir para segundo plano e voltar e depois de uma reconexão, na qual o cliente mostra a primeira imagem e só então envia `VideoPause`; nenhuma mensagem de pausa ou retomada é repetida. Uma sessão nova começa sem pausa. | FR-002 | Teste de unidade em `:client-core` |
| AC-29 | Com a captura falhando por 2 s seguidos sem tela protegida, o host envia `VideoState(4)` uma vez e continua tentando; ao recuperar, envia `VideoState(1)` e quadro-chave. Uma falha mais curta não é avisada. | FR-002 | Teste de integração com `Capturer` e relógio simulados |
| AC-30 | Ao voltar do segundo plano, a imagem aparece sozinha em todas as vezes e, com JPEG, também com o vídeo pausado. O cliente só entrega a `Surface` ao Android depois do desenho em andamento e não desenha sem ela. | FR-002, ADR-0006 | Teste de unidade em `:client-core` e validação no aparelho (`VAL`) |

## Casos-limite

- Mudança de resolução, de escala ou de monitor durante a sessão: novo `MonitorList`; se a região capturada mudou,
  novo `StreamConfig` e quadro-chave; eventos `MouseMoveAbsolute` com o `config_id` antigo são rejeitados com
  `stale_config` ([SPEC-001](SPEC-001-session-protocol.md)).
- Desktop virtual com origem negativa (monitor à esquerda ou acima): as conversões de cursor e de entrada somam a
  origem negativa e funcionam sem caso especial; um erro de sinal deslocaria todos os cliques e é coberto por AC-20.
- Monitores de alturas diferentes ou com vãos (layout em L): o composto usa o retângulo delimitador e preenche em preto
  as áreas não cobertas; o cursor continua contínuo nas coordenadas do desktop virtual.
- Monitores com DPI diferente: cada retângulo é usado em pixels físicos; a escala do Windows não é aplicada de novo.
  O texto pode ter tamanho físico diferente de um monitor para outro, como no próprio Windows.
- Um único monitor: composto e individual são equivalentes; `source` é 0 e o seletor não aparece.
- Composto com quadro abaixo de 1280×720 por monitor: permitido como visão geral; o cliente mostra o aviso e indica o
  seletor de telas. O modo individual mantém a garantia de FR-002.
- Monitor em orientação retrato (por exemplo, 1080×1920) no modo individual: a regra de redução vale igual; como a
  altura passa de 1080, o fator é 0,5625 e o quadro enviado é 608×1080. O limite de 1920×1080 vale por eixo, sem
  considerar a orientação.
- Arredondamento do composto: lados arredondados para o par mais próximo, mínimo 2, sem ultrapassar 1920×1080 e com
  erro de proporção ≤ 1 px por eixo; o quadro nunca é ampliado.
- Monitor desligado no Windows ou em suspensão: tratado como desconexão se sair da lista; se continuar listado mas não
  puder ser capturado, vale a falha de captura da seção Erros.
- Cursor fora da região no modo individual: `visible = 0`; a seta não é desenhada até o cursor voltar. O cursor real
  continua no desktop virtual e a entrada não é bloqueada.
- Seleção de tela durante a pausa: recusada; a fonte efetiva volta em `MonitorList` e o seletor fica desabilitado.
- Seleção de tela durante um arrastar: o cliente solta o botão esquerdo antes de enviar `MonitorSelect`
  ([SPEC-004](SPEC-004-touch-cursor-control.md)), evitando botão preso na troca de geometria.
- Celular girado durante a sessão: o cliente refaz o ajuste de proporção e reajusta o zoom e o deslocamento, sem
  recriar a tela nem pedir outro quadro.
- App do cliente vai para segundo plano: o decodificador e a `Surface` são liberados, depois do desenho que estiver em
  andamento; ao voltar, o cliente recria o decodificador, mostra de novo a última imagem e pede uma atual. Um quadro
  H.264 sozinho não refaz a imagem: ela volta com o próximo quadro-chave e, com o vídeo pausado, só ao retomar. O que
  acontece com a sessão em segundo plano está na [SPEC-006](SPEC-006-session-termination.md).
- Codificação mais lenta que 33 ms: o descarte antes de codificar mantém a latência estável; a taxa entregue cai e é
  observada na validação.

## Erros

| Situação | O usuário vê | Estado |
|---|---|---|
| Duplicação DXGI não pode ser criada para uma saída, ou não entrega a primeira imagem no prazo | Nada novo; host usa GDI para a região e informa no terminal "Captura em modo compatível (mais lento):", seguido do erro | Sessão continua |
| Nem DXGI nem GDI funcionam | Cliente: "Não foi possível capturar a tela do computador." Host: mensagem com o erro | Sessão continua sem vídeo; usuário pode encerrar |
| Tela protegida | Aviso de tela protegida sobre o último quadro | Entrada continua sendo enviada, mas o Windows não a aplica na área segura (documentado) |
| Erro de decodificação | Nada, se o quadro-chave chegar em até 1 s; depois disso, "Recuperando vídeo…" sobre o último quadro, até ele chegar | Sessão ativa |
| Monitor abaixo de 1280×720 | Aviso "A tela do computador está abaixo de 1280×720; a imagem pode ficar pouco nítida." | Sessão ativa |
| Composto com monitores abaixo de 1280×720 | Aviso "O modo todas as telas é uma visão geral. Para ler com nitidez, escolha uma tela." | Sessão ativa |
| Monitor escolhido é desconectado ou desligado | "A tela selecionada foi desconectada. Mostrando todas as telas." | Sessão ativa no composto |
| Seleção de tela obsoleta (corrida com mudança de monitores) | Nada; a lista de telas é atualizada | Sessão ativa; fonte atual mantida |
| Seleção de tela durante a pausa | Seletor desabilitado | Sessão ativa; pausa continua |
| Host iniciado com `-codec h264` sem `ffmpeg` no `PATH` | Terminal: "Codec H.264 pedido, mas o ffmpeg não foi encontrado no PATH." | Host não inicia |
| `ffmpeg` falha durante a sessão | Host volta a JPEG, envia novo `StreamConfig`; terminal informa | Sessão ativa com JPEG |

## Interface

- **Aprovação:** aprovado pelo mantenedor em 2026-12-24, com a tela da sessão ([SPEC-009](SPEC-009-session-screen.md)).
- **Referência externa:** documento do OpenPencil do mantenedor, página "App Android".
- **Controles, avisos e estados da área do vídeo:** na [SPEC-009](SPEC-009-session-screen.md#interface) e, no modo
  imersivo, na [SPEC-008](SPEC-008-immersive-mode.md#interface). O gesto de pinça e o botão "100%" estão na
  [SPEC-004](SPEC-004-touch-cursor-control.md).
- **Cursor:** seta preta com contorno branco, desenhada sobre o vídeo na posição transformada pelo zoom e pelo
  deslocamento.

## Histórico

- 2026-12-11 — Captura, Lista e seleção de monitores, Cursor, Exibição no cliente — várias telas e zoom por pinça
- 2026-12-12 — Exibição no cliente — vídeo ampliado deixa de cobrir a barra; H.264 fica sem zoom
- 2026-12-15 — Captura, Tela protegida, Erros — GDI como alternativa da região e detecção da tela protegida
- 2026-12-23 — Codec, Ritmo e descarte, Cenário 6, AC-4, AC-5, Erros — H.264 só por opção explícita; parâmetros em uso
- 2026-12-23 — Exibição no cliente — com zoom, dois dedos movem a imagem nos dois modos
- 2026-12-23 — Captura, Pausar e retomar, Casos-limite — regras em uso confirmadas
- 2026-12-23 — Exibição no cliente, AC-27 — tela do celular ligada na sessão e imagem com filtro de suavização
- 2026-12-23 — Captura, Casos-limite, Critérios de aceite, Interface — limites conhecidos e verificações reais
- 2026-12-23 — Medição de NFR-001 — o modo instrumentado grava um resumo por segundo, e não cada quadro
- 2026-12-23 — Pausar e retomar, AC-9, AC-28, Erros — a pausa continua depois de reconectar; fim do aviso de recuperação
- 2026-12-24 — Falha de captura, AC-29 — o cliente fica sabendo quando o host não consegue capturar
- 2026-12-24 — Casos-limite, AC-30 — volta do segundo plano sem perder a imagem
- 2026-12-24 — Cursor, Exibição no cliente, Verificações, Erros, Interface — controles e avisos passam à SPEC-009
- 2026-12-24 — Captura, AC-15, Erros — o primeiro quadro de uma fonte não sai mais preto nem antigo
