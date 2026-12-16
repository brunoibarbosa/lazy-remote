---
id: SPEC-003
title: Transmissão e visualização da tela
status: Approved
created: 2026-12-09
updated: 2026-12-15
related: [FR-002, FR-003, NFR-001, RULE-002, ADR-0001, ADR-0002, ADR-0003, ADR-0005, ADR-0006, ADR-0008, SPEC-001, SPEC-004, SPEC-005, SPEC-006]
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
- Codec JPEG (sempre disponível) e H.264 via `ffmpeg` (somente depois de confirmado).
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
  ser criada, com a origem da região (negativa quando for o caso). **Nenhuma das duas está confirmada**; até a
  pesquisa registrada, o adaptador é implementado e verificado só por validação manual liberada pelo gate.
- A porta `Capturer` recebe a região e devolve um quadro BGRA dela; enumeração de monitores e geometria ficam fora do
  núcleo, em uma porta própria de fontes de exibição, testável com dados simulados.
- Perda da duplicação (troca de modo, tela protegida): o host tenta recriá-la a cada 1 s (**proposto**), no máximo
  enquanto a sessão durar, sem laço sem espera; enquanto não recria, envia `VideoState(3)` se a causa for tela
  protegida, ou mantém o último quadro. Falha de uma saída no composto é tratada como em
  [Erros](#erros): o adaptador tenta as demais e/ou o GDI antes de declarar falta de captura.
- Toda mudança que altere a região capturada — troca de modo, troca de monitor, resolução, escala, conexão ou
  desconexão de monitor — gera nova geometria de exibição e, quando a região muda, novo `StreamConfig` com
  `config_id` novo, seguido de quadro-chave. Se apenas outro monitor mudou, a lista de monitores é reenviada sem novo
  `StreamConfig`.

### Lista e seleção de monitores

O protocolo da [SPEC-001](SPEC-001-session-protocol.md) define as mensagens abaixo na versão 2, conforme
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

- **JPEG em Go puro**, sempre disponível.
- **H.264 via `ffmpeg`**: oferecido no `Hello` do host somente quando (1) o uso do `ffmpeg` com os parâmetros desta SPEC
  estiver confirmado em pesquisa registrada e (2) um executável `ffmpeg` utilizável for encontrado. Até a confirmação,
  o host **nunca** executa `ffmpeg` ([safety](../governance/safety.md)).
- Preferência quando os dois são possíveis e o cliente aceita ambos: H.264.
- Parâmetros: qualidade do JPEG e bitrate do H.264 **não são fixados nesta SPEC**; dependem da pesquisa de legibilidade
  e desempenho (ver Pendências). Valores iniciais propostos para a pesquisa: JPEG qualidade 80, subamostragem 4:2:0;
  H.264 perfil baseline ou main sem quadros B, sem lookahead, quadro-chave a cada 10 s e sob demanda, 8 Mbit/s em
  1920×1080.

### Ritmo e descarte

- Ritmo-alvo: **30 fps** (`target_fps = 30` em `StreamConfig`); mínimo exigido: 20 fps.
- O host captura no ritmo-alvo. Se ainda houver um `VideoFrame` codificado pendente na fila de vídeo, o quadro
  capturado é descartado antes de codificar ([SPEC-001](SPEC-001-session-protocol.md)). Com H.264, nenhum quadro
  codificado é descartado.
- Em tela sem mudanças, o host repete o último quadro capturado no ritmo-alvo, para que a taxa entregue não dependa do
  conteúdo ([ADR-0002](../architecture/adr/ADR-0002-video-pipeline.md)). Reduzir quadros em tela estática não faz parte
  do MVP.
- Todo `VideoFrame` carrega `capture_us`, o instante da captura no relógio monotônico do host.
- O host envia quadro-chave: no início do fluxo, a cada `KeyframeRequest`, após troca de `StreamConfig` e, com H.264, no
  intervalo do codificador. Com JPEG todo quadro é `keyframe = 1`.

### Cursor

- O host lê a posição do cursor no **desktop virtual** (`GetCursorPos`, pixels físicos, origem possivelmente
  negativa) e converte para pixels do quadro da região capturada:
  - `fx = floor((cursor_x - região_x) * frame_w / região_w)` e analogamente para `y`, limitados ao quadro;
  - emite `CursorPosition` com `config_id` atual, `x`/`y` no quadro, sempre que a posição muda, no máximo uma vez por
    8 ms (**proposto**, ~120 Hz);
  - `visible = 0` quando o cursor está oculto pelo Windows ou fora da região capturada; nesse caso `x` e `y` são 0 e
    ignorados pelo cliente.
- **Composto:** o cursor atravessa de um monitor para outro sem descontinuidade; a posição no quadro acompanha a
  geometria do desktop virtual.
- **Monitor individual:** o cursor real pode sair para um monitor vizinho; o cliente deixa de desenhá-lo até que
  volte à região. A troca automática de monitor ao cruzar a borda não faz parte do MVP (proposta do ADR-0008).
- O cliente desenha uma seta padrão na posição recebida, transformada pelo zoom e pelo deslocamento da visualização
  (ver [Exibição no cliente](#exibição-no-cliente)), independentemente da chegada de quadros. A seta tem tamanho
  constante na tela: é sobreposição, não parte do vídeo. A forma real do cursor fica fora do MVP.
- Ao trocar de `StreamConfig`, o cliente descarta o cursor da configuração anterior até receber uma posição com o
  `config_id` novo.

### Exibição no cliente

- A superfície nativa (`SurfaceView`) fica sempre limitada à área útil do vídeo, abaixo da barra de ferramentas: ela
  é uma camada separada e **não** é recortada pelos pais. O zoom e o deslocamento são aplicados ao conteúdo desenhado
  na superfície, nunca ao tamanho dela, para que a imagem ampliada não invada a barra.
- H.264: `MediaCodec` decodificando direto para a `Surface` de um `SurfaceView`, com `KEY_LOW_LATENCY` quando o
  decodificador oferecer (API 30+), cada quadro de saída liberado imediatamente. Nesse caminho o vídeo fica em `1,0×`:
  ampliar exigiria crescer a superfície (que voltaria a sobrepor a barra) ou trocar por `SurfaceTexture`/`TextureView`,
  o que exige novo ADR. A limitação está registrada em [Pendências](#pendências).
- JPEG: decodificado fora da thread da interface e desenhado no mesmo `SurfaceView`, com escala uniforme e origem da
  câmera; o próprio canvas recorta o zoom e o deslocamento.
- O cliente exibe sempre o quadro mais recente; se chegar um quadro enquanto outro JPEG ainda está sendo decodificado, o
  mais antigo não exibido é descartado. Não há buffer de reprodução.
- **Modos de exibição:**
  - **Composto** (inicial): o quadro do desktop virtual inteiro é ajustado à área de vídeo, preservando a proporção.
  - **Monitor individual:** o quadro do monitor escolhido é ajustado à mesma área.
  - Com um só monitor, o seletor de telas não aparece e o comportamento é o do composto.
- **Ajuste base (100%):** o quadro é ajustado à área disponível preservando a proporção (barras laterais ou
  superior/inferior quando a proporção do celular for diferente). "100%" significa esse ajuste, não um pixel do
  quadro por pixel da tela do celular (interpretação pendente de confirmação do mantenedor).
- **Zoom por pinça:** a visualização do vídeo pode ser ampliada de `1,0×` a `4,0×` (**proposto**) nos dois modos de
  exibição e nos dois modos de controle (Trackpad e Toque Direto), com o ponto focal estável. Com H.264 o vídeo fica em
  `1,0×` (ver o caminho de exibição acima); com JPEG o zoom é aplicado ao conteúdo desenhado no canvas. A pinça é
  transformação local: não altera resolução, `StreamConfig`, codec ou taxa de quadros e não envia eventos de entrada. O
  reconhecimento do gesto e os limiares ficam na [SPEC-004](SPEC-004-touch-cursor-control.md).
- **Deslocamento (pan):** limitado para nunca expor área vazia além do quadro. No modo Toque Direto, o pan manual por
  dois dedos (quando `zoom > 1,0×`) e o deslocamento automático de borda continuam como na
  [SPEC-004](SPEC-004-touch-cursor-control.md). No modo Trackpad, como dois dedos já significam rolagem ou clique
  direito, a visualização **acompanha o cursor automaticamente** quando `zoom > 1,0×`, mantendo-o visível dentro da
  margem de borda, sem gesto de pan concorrente.
- **Troca de modo de exibição:** a troca é explícita, pelo seletor da barra de ferramentas; redefine o zoom para
  100% e o deslocamento para o centro (**proposto**), porque a geometria anterior não vale para a nova região. Nova
  `StreamConfig` pelo mesmo motivo redefine o zoom; rotação do celular preserva o zoom e reajusta o deslocamento aos
  limites. Enquanto a nova configuração não chega, o cliente mantém o último quadro com o aviso "Trocando de tela…"
  (**proposto**, sujeito ao gate de mudança visual).
- **Seletor de telas:** oferece "Todas as telas" e cada monitor pelo índice, com o principal indicado. A seleção envia
  `MonitorSelect`; o cliente só habilita índices da `MonitorList` mais recente. Fica desabilitado em `Reconnecting`,
  `Ended` e durante a pausa do vídeo.
- Erro de decodificação: o cliente envia `KeyframeRequest` e mantém o último quadro exibido até o próximo quadro-chave.
- Rede e decodificação nunca na thread da interface ([ADR-0006](../architecture/adr/ADR-0006-android-client-architecture.md)).

### Pausar e retomar a visualização

[FR-002](../product/requirements.md) pede que o usuário possa iniciar e
interromper a visualização. **Interpretação proposta, aguardando confirmação do mantenedor:** iniciar a visualização é
iniciar a sessão; interromper é pausar o vídeo sem encerrar a sessão.

- "Pausar vídeo" envia `VideoPause`; o host para de capturar e codificar, responde `VideoState(2)` e continua enviando
  `CursorPosition`, aplicando entrada e mantendo o heartbeat. O seletor de telas fica desabilitado; uma seleção
  recebida durante a pausa é recusada, conforme a seção de lista e seleção.
- "Retomar vídeo" envia `VideoResume`; o host responde `VideoState(1)` e envia quadro-chave da fonte atual.
- Enquanto pausado, o cliente mostra o último quadro esmaecido e o selo de pausa.

### Tela protegida

- Quando a área de trabalho segura (UAC, tela de bloqueio, Ctrl+Alt+Del) está ativa, ela não é capturada nem recebe
  entrada ([ADR-0002](../architecture/adr/ADR-0002-video-pipeline.md), [ADR-0003](../architecture/adr/ADR-0003-input-event-protocol.md)).
- O host envia `VideoState(3)` ao detectar que a captura ficou indisponível por esse motivo, e `VideoState(1)` com
  quadro-chave quando volta. A detecção implementada usa dois sinais documentados: `E_ACCESSDENIED` ao criar a
  duplicação (a Microsoft documenta que só um processo LOCAL_SYSTEM acessa o desktop seguro) e o nome do desktop de
  entrada diferente de `Default` (`OpenInputDesktop`/`GetUserObjectInformationW`). O bloqueio de tela foi
  confirmado no VAL-002; UAC e troca de modo ainda não foram exercitados, e a primeira fase da tela de bloqueio,
  antes do pedido de senha, continua sendo capturada.

### Medição de NFR-001

Pendência de [ADR-0002](../architecture/adr/ADR-0002-video-pipeline.md): condição de medição de ≥ 20 fps. **Condição
proposta, aguardando aprovação do mantenedor:**

| Métrica | Como é medida |
|---|---|
| Taxa de quadros | Quadros **exibidos** pelo cliente por segundo, média em janela de 60 s, no modo **monitor individual** de um monitor 1920×1080 a 60 Hz exibindo conteúdo que muda em todo quadro (vídeo ou animação em tela cheia), na rede de NFR-001. Quadros repetidos de tela estática não entram nesta medição. |
| Latência de vídeo | Para cada quadro exibido: instante de exibição no cliente − `capture_us`, convertido para o relógio do cliente pelo deslocamento estimado com `Ping`/`Pong` (menor RTT da janela). Resultado: percentil 95 em janela de 60 s, na mesma condição. Limite de NFR-001 aplicado ao percentil 95 (**proposto**; NFR-001 não fixa a estatística). |
| Composto e outros monitores | **Condição adicional proposta, aguardando aprovação do mantenedor:** repetir a medição no modo composto e no modo individual de cada monitor disponível, registrando as métricas alcançadas. NFR-001 não fixa limite para essas condições; o resultado entra na validação, sem alterar os limites do requisito. |

- O cliente tem um **modo instrumentado**, ativado por opção de desenvolvedor, que registra por quadro `capture_us`,
  instante de recebimento, de decodificação e de exibição, e calcula as métricas. Fora desse modo nada é registrado.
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

### Cenário 6 — Sem `ffmpeg` confirmado

- **Dado** o caminho H.264 ainda não confirmado em pesquisa
- **Quando** o host inicia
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
| AC-4 | O primeiro `VideoFrame` de um fluxo, o seguinte a um `KeyframeRequest`, o seguinte a um novo `StreamConfig` e o primeiro após `MonitorSelect` têm `keyframe = 1`. | FR-002, ADR-0002, ADR-0008 | Teste de integração |
| AC-5 | Sem confirmação registrada do caminho `ffmpeg` (configuração desligada por padrão), o host não oferece H.264 e não cria processo externo. | ADR-0002 | Teste de unidade da composição com executor de processo simulado |
| AC-6 | `CursorPosition` é emitido a cada mudança de posição, no máximo um a cada 8 ms, com a posição convertida do desktop virtual para o quadro da região atual; `visible = 0` quando o cursor está oculto ou fora da região, inclusive em monitor individual quando o cursor está em outra tela. | FR-002, FR-003, ADR-0002, ADR-0008 | Teste de unidade com fonte de cursor simulada |
| AC-7 | O cliente ajusta o quadro à área de exibição preservando a proporção, para combinações de referência de quadro e tela, e aplica zoom e deslocamento sem expor área vazia. | FR-002, ADR-0006, ADR-0008 | Teste de unidade da geometria em `:client-core` |
| AC-8 | No cliente, com quadros chegando mais rápido do que a decodificação, só o mais recente é exibido e a fila nunca passa de um quadro aguardando. | NFR-001, ADR-0002, ADR-0006 | Teste de `:client-core` com decodificador simulado |
| AC-9 | Após erro de decodificação, o cliente envia `KeyframeRequest` uma vez e mantém o último quadro exibido. | FR-002, ADR-0002, ADR-0006 | Teste de `:client-core` |
| AC-10 | `VideoPause` faz o host parar de chamar o `Capturer` e responder `VideoState(2)`, mantendo `CursorPosition`, entrada e heartbeat, e recusar `MonitorSelect`; `VideoResume` volta a capturar a fonte atual e envia quadro-chave. | FR-002, ADR-0008 | Teste de integração |
| AC-11 | Com o `Capturer` simulado sinalizando acesso negado, o host envia `VideoState(3)` e tenta recriar a captura a cada 1 s; ao recuperar, envia `VideoState(1)` e quadro-chave. | FR-002, ADR-0002 | Teste com relógio simulado |
| AC-12 | O modo instrumentado calcula fps e percentil 95 de latência a partir de registros de referência, usando o deslocamento de relógio do menor RTT. | NFR-001, ADR-0002 | Teste de unidade com registros de referência |
| AC-13 | Em 1920×1080 a 60 Hz com conteúdo em movimento, no modo monitor individual e na rede de NFR-001: ≥ 20 fps exibidos e latência de vídeo ≤ 100 ms (percentil 95), para cada codec disponível. | FR-002, NFR-001, ADR-0008 | Validação registrada (`VAL`) |
| AC-14 | Texto de 12 pt é legível no cliente com o Windows em escala de 100%, no modo monitor individual de um monitor 1920×1080 e no ajuste base sem zoom local, para cada codec disponível. | FR-002, ADR-0008 | Validação registrada (`VAL`) |
| AC-15 | Captura DXGI, alternativa GDI e recuperação após perda funcionam no Windows e na GPU do mantenedor, para o composto e para cada monitor. | FR-002, ADR-0002, ADR-0008 | Pesquisa (`RES`) e validação (`VAL`), pelo gate |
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
- Um único monitor: composto e individual são equivalentes; `source` é 0, o seletor não aparece e o comportamento é o
  atual.
- Composto com quadro abaixo de 1280×720 por monitor: permitido como visão geral; o cliente mostra o aviso e indica o
  seletor de telas. O modo individual mantém a garantia de FR-002.
- Monitor em orientação retrato (por exemplo, 1080×1920) no modo individual: a regra de redução vale igual; como a
  altura passa de 1080, o fator é 0,5625 e o quadro enviado é 608×1080. **Observação:** em retrato, a resolução
  enviada fica abaixo de 1280×720 por causa do limite de 1920×1080; o mantenedor deve confirmar se o limite vale por
  eixo ou por orientação (pendência).
- Arredondamento do composto: lados arredondados para o par mais próximo, mínimo 2, sem ultrapassar 1920×1080 e com
  erro de proporção ≤ 1 px por eixo; o quadro nunca é ampliado.
- Monitor desligado no Windows ou em suspensão: tratado como desconexão se sair da lista; se continuar listado mas não
  puder ser capturado, vale a falha de captura da seção Erros.
- Cursor fora da região no modo individual: `visible = 0`; a seta não é desenhada até o cursor voltar. O cursor real
  continua no desktop virtual e a entrada não é bloqueada.
- Seleção de tela durante a pausa: recusada; a fonte efetiva volta em `MonitorList` e o seletor fica desabilitado.
- Seleção de tela durante um arrastar: o cliente solta o botão esquerdo antes de enviar `MonitorSelect`
  ([SPEC-004](SPEC-004-touch-cursor-control.md)), evitando botão preso na troca de geometria.
- Celular girado durante a sessão: o cliente refaz o ajuste de proporção e reajusta o zoom e o deslocamento, sem pedir
  quadro-chave.
- App do cliente vai para segundo plano: o decodificador e a `Surface` são liberados; ao voltar, o cliente recria o
  decodificador e envia `KeyframeRequest`. O que acontece com a sessão em segundo plano é pendência de
  [SPEC-006](SPEC-006-session-termination.md).
- Codificação mais lenta que 33 ms: o descarte antes de codificar mantém a latência estável; a taxa entregue cai e é
  observada na validação.

## Erros

| Situação | O usuário vê | Estado |
|---|---|---|
| Duplicação DXGI não pode ser criada para uma saída | Nada novo; host usa GDI para a região e informa no terminal "Captura em modo compatível (mais lento)." | Sessão continua |
| Nem DXGI nem GDI funcionam | Cliente: "Não foi possível capturar a tela do computador." Host: mensagem com o erro | Sessão continua sem vídeo; usuário pode encerrar |
| Tela protegida | Aviso de tela protegida sobre o último quadro | Entrada continua sendo enviada, mas o Windows não a aplica na área segura; documentado, a validar |
| Erro de decodificação | Nada, se o quadro-chave chegar em até 1 s; depois disso, "Recuperando vídeo…" sobre o último quadro | Sessão ativa |
| Monitor abaixo de 1280×720 | Selo de aviso com dica "A tela do computador está abaixo de 1280×720; a imagem pode ficar pouco nítida." | Sessão ativa |
| Composto com monitores abaixo de 1280×720 | Aviso "O modo todas as telas é uma visão geral. Para ler com nitidez, escolha uma tela." | Sessão ativa |
| Monitor escolhido é desconectado ou desligado | "A tela selecionada foi desconectada. Mostrando todas as telas." | Sessão ativa no composto |
| Seleção de tela obsoleta (corrida com mudança de monitores) | Nada; a lista de telas é atualizada | Sessão ativa; fonte atual mantida |
| Seleção de tela durante a pausa | Seletor desabilitado | Sessão ativa; pausa continua |
| `ffmpeg` encontrado mas falha durante a sessão | Host volta a JPEG, envia novo `StreamConfig`; terminal informa | Sessão ativa com JPEG |

## Interface

> **Aprovado pelo mantenedor em 2026-12-11** (seletor de telas, selo da fonte, estado "Trocando de tela", aviso de
> composto e botão "100%"). A implementação do T10 segue este design; a conferência contra ele fica no T11.

**Tela de sessão** (`Active`): o vídeo ocupa toda a área útil, com barras neutras nas sobras de proporção. Uma barra de
ferramentas compacta, recolhível, no topo, com (da esquerda para a direita):

| Controle | Ícone e rótulo para leitor de tela | Ação |
|---|---|---|
| Modo de controle | "Trackpad" / "Toque direto" (alternância) | [SPEC-004](SPEC-004-touch-cursor-control.md) |
| Telas | Ícone de monitores, "Mostrar todas as telas" / "Mostrar tela 2 de 3" | Abre a lista "Todas as telas" e cada monitor; envia `MonitorSelect`. Oculto com um só monitor; desabilitado em `Reconnecting`, `Ended` e na pausa |
| Teclado | Ícone de teclado, "Mostrar teclado" | [SPEC-005](SPEC-005-virtual-keyboard.md) |
| Vídeo | Ícone pausa/play, "Pausar vídeo" / "Retomar vídeo" | Pausa e retomada |
| Encerrar | Ícone de sair, "Encerrar sessão" | [SPEC-006](SPEC-006-session-termination.md) |

O controle "100%" e o gesto de pinça são descritos na [SPEC-004](SPEC-004-touch-cursor-control.md); o botão aparece
quando o zoom está acima de 100% e agora vale nos dois modos de controle e de exibição.

Estados da área de vídeo:

| Estado | Apresentação |
|---|---|
| Carregando (antes do primeiro quadro) | Fundo neutro com indicador de progresso e "Recebendo a tela do computador…" |
| Transmitindo | Vídeo e cursor; selo discreto com o nome da fonte ("Todas as telas" ou "Tela N") quando há mais de um monitor |
| Trocando de tela | Último quadro esmaecido com "Trocando de tela…" até o primeiro quadro da nova configuração |
| Pausado | Último quadro esmaecido; selo de pausa com dica "Vídeo pausado. O controle continua ativo."; botão "Retomar vídeo" no centro |
| Tela protegida | Último quadro esmaecido; ícone de aviso e "O Windows está mostrando uma tela protegida (bloqueio ou permissão de administrador). Ela não pode ser vista nem controlada pelo celular." |
| Recuperando | Último quadro; texto discreto "Recuperando vídeo…" |
| Sem captura | Fundo neutro; "Não foi possível capturar a tela do computador." e ação "Encerrar sessão" |

A barra recolhida deixa uma alça pequena no topo para reabrir. O cursor é uma seta preta com contorno branco, desenhada
sobre o vídeo, na posição transformada pelo zoom e pelo deslocamento. O aviso de composto abaixo do mínimo usa o selo
de aviso com dica, sem depender só de cor.

> **Mudança visual aprovada em 2026-12-11:** o seletor de telas, o selo da fonte, o estado "Trocando de tela" e o aviso
> de composto valem como descritos acima.

## Pendências

| Pendência | Origem | Encaminhamento |
|---|---|---|
| Condição de medição de ≥ 20 fps e estatística da latência (proposta acima), agora no modo individual; condições adicionais para composto e outros monitores | [ADR-0002](../architecture/adr/ADR-0002-video-pipeline.md), NFR-001, ADR-0008 | Aprovação do mantenedor |
| Interpretação de "100% de zoom" como quadro ajustado à área (fit), e faixa de pinça de 1,0×–4,0× | FR-002, FR-003, ADR-0008 | Confirmação do mantenedor |
| Interpretação de "12 pt a 100% de zoom" (proposta: escala do Windows 100%, modo monitor individual de 1920×1080 e ajuste base) | FR-002 | Escalada ao mantenedor |
| Interpretação de "iniciar e interromper a visualização" como pausa do vídeo | FR-002 | Confirmação do mantenedor |
| Qualidade do JPEG e bitrate do H.264; legibilidade de 12 pt com cada codec | ADR-0002, FR-002 | Pesquisa (`RES`) antes de fixar valores nesta SPEC |
| Desempenho de GDI e de `image/jpeg` em 1080p e no composto multitelas; se JPEG não atingir 20 fps, reduzir a resolução enviada ou exigir H.264 (novo ADR) | ADR-0002, ADR-0008 | Pesquisa (`RES`) |
| Duplicação DXGI por saída e composição sem CGO; `BitBlt` do desktop virtual com origem negativa; DPI por monitor; `GetCursorPos` e `SendInput` com `MOUSEEVENTF_VIRTUALDESK` em multitelas | ADR-0008 | Pesquisa (`RES`) e validação (`VAL`), pelo gate |
| Comportamento de monitores desligados, desconectados, em suspensão e mudança de escala durante a sessão | ADR-0008 | Pesquisa (`RES`) / validação (`VAL`) |
| Disponibilidade e parâmetros do `ffmpeg` | ADR-0002 | Pesquisa (`RES`) pelo gate |
| Detecção da tela protegida no host | ADR-0002 | Pesquisa (`RES`): o bloqueio de tela foi confirmado (VAL-002); faltam UAC e troca de modo |
| Latência do `MediaCodec` e `KEY_LOW_LATENCY` no aparelho do mantenedor | ADR-0002, ADR-0006 | Pesquisa (`RES`) |
| Zoom local no H.264 mantido em `1,0×`: ampliar sem crescer a `Surface` exigiria `SurfaceTexture`/`TextureView`, que exige novo ADR | ADR-0006, ADR-0008, FR-003 | Decisão do mantenedor na aprovação; validação no aparelho |
| Monitor em retrato: limite de 1920×1080 por eixo ou por área | FR-002, ADR-0002 | Escalada ao mantenedor |
| Repetição de quadro com H.264 em tela estática: confirmar o custo de banda | ADR-0002 | Pesquisa (`RES`) |
| Design do seletor de telas, do selo da fonte e do estado "Trocando de tela" | ADR-0008, [ui-standards](../governance/ui-standards.md) | Aprovado em 2026-12-11; falta a conferência da implementação (PLAN-001/T11) |
| Troca automática de monitor ao cruzar a borda e zoom no composto acima de 4× | ADR-0008 | Evolução futura, se o uso justificar |

## Histórico

| Data | Mudança | Motivo |
|---|---|---|
| 2026-12-11 | Captura de todos os monitores, modos composto e monitor individual, `MonitorList`/`MonitorSelect`, cursor no desktop virtual e zoom por pinça no vídeo | Pedido do mantenedor de 2026-12-11; [ADR-0008](../architecture/adr/ADR-0008-multi-monitor-capture.md) |
| 2026-12-12 | Superfície limitada à área útil abaixo da barra; zoom e pan aplicados ao conteúdo (JPEG) e H.264 em `1,0×` | Correção da sobreposição da barra superior com o vídeo ampliado; limitação do H.264 registrada |
| 2026-12-15 | Detecção da tela protegida por acesso negado à duplicação e pelo desktop de entrada; fallback GDI para a região quando a duplicação não pode ser criada | Implementação validada no bloqueio de tela (VAL-002); UAC e troca de modo pendentes |
