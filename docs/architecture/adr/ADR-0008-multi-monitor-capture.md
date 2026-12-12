---
id: ADR-0008
title: Captura de múltiplos monitores e zoom do vídeo
status: Proposed
created: 2026-12-11
updated: 2026-12-11
related: [FR-002, FR-003, NFR-001, ADR-0002, ADR-0003, ADR-0006, SPEC-001, SPEC-003, SPEC-004]
superseded_by:
---

# ADR-0008 — Captura de múltiplos monitores e zoom do vídeo

## Contexto

O mantenedor pediu, em 2026-12-11, que o vídeo mostre **todas as telas** do Windows, com duas formas de exibição —
todas ao mesmo tempo (composto) ou uma tela individual por vez — e que o cursor possa atravessar de uma tela para
outra. Pediu também que a **pinça** dê zoom no vídeo recebido, e não apenas ajuste as coordenadas do modo Toque
Direto.

Esse pedido contraria decisões em vigor:

- [ADR-0002](ADR-0002-video-pipeline.md), decisão 1, captura "um monitor por vez (o principal no MVP)"; a decisão 4
  dimensiona o quadro a partir da resolução desse monitor; as consequências registram "um único monitor no MVP;
  múltiplos monitores estão fora do escopo da visão".
- [FR-002](../../product/requirements/FR-002-screen-transmission-and-visualization.md) fala em "a tela do computador",
  sem distinguir monitores, e exige 1280×720 no mínimo, 1920×1080 recomendado e texto de 12 pt legível a 100% de zoom.
- [FR-003](../../product/requirements/FR-003-touch-cursor-control.md) prevê a pinça apenas nos critérios do **modo
  Toque Direto**, como "zoom local na visualização".
- [NFR-001](../../product/requirements/NFR-001-interactivity-latency-and-responsiveness.md) mede 20 fps e 100 ms de
  latência em **1920×1080 a 60 Hz**, condição de um monitor.
- A [visão do produto](../../product/vision.md) lista "múltiplos monitores simultâneos" entre os recursos avançados
  "pendentes de especificação futura"; este ADR é essa especificação futura para a captura multitelas.

Restrições que continuam valendo:

- Host Go `windows/amd64` sem CGO; chamadas ao Windows por `syscall`/`golang.org/x/sys/windows`, inclusive COM por
  tabela de métodos.
- JPEG em Go puro sempre disponível; H.264 via `ffmpeg` opcional e ainda não confirmado. O produto não pode depender
  do `ffmpeg`.
- Um único fluxo de vídeo por sessão e uma única `StreamConfig` ativa por vez
  ([SPEC-001](../../specs/SPEC-001-session-protocol.md)).
- Nenhum teste automatizado captura a tela real, abre rede real ou injeta entrada real
  ([RULE-002](../../product/rules/RULE-002-test-input-isolation.md)).
- A precisão de 5 px de FR-003 é medida em 1920×1080 a 100% de zoom; a de NFR-001, em 1920×1080 a 60 Hz.

Fatos **documentados** (não confirmados neste projeto) em que a decisão se apoia:

- As métricas do desktop virtual (`SM_XVIRTUALSCREEN`, `SM_YVIRTUALSCREEN`, `SM_CXVIRTUALSCREEN`,
  `SM_CYVIRTUALSCREEN`) vêm em pixels físicos em um processo DPI-aware por monitor v2, e a origem pode ser negativa
  quando há monitor à esquerda ou acima do principal.
- O Desktop Duplication do DXGI é criado **por saída** (`IDXGIOutput1::DuplicateOutput`); a captura de todas as telas
  exige uma duplicação por monitor e a composição dos quadros em um destino comum.
- O GDI `BitBlt` a partir do DC da tela aceita coordenadas negativas e captura o retângulo do desktop virtual inteiro.
- `GetCursorPos` devolve a posição no desktop virtual, em pixels físicos, possivelmente negativa.
- `SendInput` com `MOUSEEVENTF_VIRTUALDESK` normaliza `0–65535` sobre o **retângulo do desktop virtual**, não sobre um
  monitor isolado.
- Cada monitor tem DPI e escala próprios (`GetDpiForMonitor`); a escala do Windows afeta o tamanho físico dos
  elementos, não a geometria em pixels físicos.

## Problema

Como capturar todas as telas e exibi-las de forma composta ou individual, com o cursor atravessando monitores e com
zoom por pinça no vídeo, mantendo **um único fluxo**, a legibilidade de FR-002, a precisão de FR-003 e o orçamento de
NFR-001?

## Alternativas consideradas

### A. Um fluxo composto do desktop virtual; visão individual por recorte no cliente

O host captura sempre o retângulo do desktop virtual inteiro, reduzido para caber em 1920×1080, e o cliente vê o todo
ou recorta/amplia um monitor localmente.

- Vantagens: nenhuma mudança de protocolo; um único quadro, cursor e mapeamento de entrada uniformes; o cliente já
  sabe desenhar o composto.
- Desvantagens: a redução é global. Com duas telas 1920×1080 lado a lado, cada uma fica com 960×540 no quadro; com
  três, 640×360. O recorte no cliente **não recupera detalhe perdido**, então a visão individual não é legível para
  texto de 12 pt nem atende ao motivo pelo qual o mantenedor pediu a tela individual. Aumentar o quadro composto
  resolveria a legibilidade, mas multiplica a banda e o custo de JPEG, ameaçando NFR-001. Rejeitada.

### B. Um fluxo por monitor, compostos no cliente

O host mantém uma captura e um codificador por monitor; o cliente abre um decodificador por fluxo e monta o composto
na tela, ou mostra um fluxo por vez.

- Vantagens: detalhe nativo em todos os monitores; o composto é só de layout; a troca de monitor é local.
- Desvantagens: N capturas e N codificações simultâneas no host (JPEG em Go puro a 30 fps por monitor é caro),
  N decodificadores e ordenação entre fluxos no cliente, banda multiplicada, cursor e entrada precisam correlacionar
  N configurações. Grande complexidade para o MVP e risco direto a NFR-001. Rejeitada para o MVP; pode voltar como
  evolução se a visão composta em detalhe nativo for necessária.

### C. Um fluxo único com a fonte de captura selecionável

O host captura uma **região** do desktop virtual: o retângulo inteiro (composto) ou o retângulo de um monitor
(individual). O cliente escolhe a fonte e recebe uma nova `StreamConfig` quando ela muda.

- Vantagens: um único codificador, decodificador e fluxo; o composto continua barato; a visão individual usa a
  resolução nativa do monitor (até 1920×1080), preservando a legibilidade de FR-002; o cursor e a entrada usam a
  geometria do desktop virtual, então atravessam monitores naturalmente; a troca é explícita e testável.
- Desvantagens: exige duas mensagens novas no protocolo (lista de monitores e seleção) e uma versão nova do contrato;
  a troca de fonte gera novo `config_id` e quadro-chave; o composto perde detalhe por definição, então a interface
  precisa deixar claro que a visão individual é o caminho para leitura.

### D. Capturar apenas o monitor selecionado, sem composto

- Vantagens: a mais simples; reaproveita o fluxo atual, só muda a origem da captura.
- Desvantagens: não atende a "ver todas ao mesmo tempo". Rejeitada.

## Decisão

Adotar a **alternativa C**: um único fluxo cuja fonte é uma região do desktop virtual, selecionável pelo cliente, com
os modos de exibição **Composto** e **Monitor individual**, mais zoom por pinça no vídeo nos dois modos de controle.

### 1. Fonte de captura e geometria do desktop virtual

- O host enumera os monitores e mantém a geometria do desktop virtual:
  - retângulo do desktop virtual `(vx, vy, vw, vh)` = `SM_XVIRTUALSCREEN`, `SM_YVIRTUALSCREEN`,
    `SM_CXVIRTUALSCREEN`, `SM_CYVIRTUALSCREEN`, em pixels físicos; `vx`/`vy` podem ser negativos;
  - para cada monitor, `(mx, my, mw, mh)` = `MONITORINFO.rcMonitor`, o indicador de principal e a escala efetiva
    (`GetDpiForMonitor`).
- **Composto:** a região é `(vx, vy, vw, vh)`. Áreas do retângulo não cobertas por monitor (layouts em L ou com
  vãos) são preenchidas em preto.
- **Monitor individual:** a região é o retângulo do monitor escolhido.
- A porta `Capturer` passa a receber a região e devolve um quadro BGRA dessa região, sem conhecer monitores:
  - GDI: `BitBlt` do DC da tela com origem `(vx, vy)` ou `(mx, my)`, inclusive negativa;
  - DXGI: uma duplicação por saída, com o conteúdo de cada saída copiado para o retângulo correspondente do destino
    (no modo individual, basta a duplicação do monitor escolhido). A composição é responsabilidade do adaptador, não
    do núcleo.
- A troca de monitor, a mudança de resolução, a conexão/desconexão de monitor e a mudança de escala geram nova
  geometria. O host reenvia a lista de monitores e, se a região capturada mudou, uma nova `StreamConfig` com
  `config_id` novo, seguida de quadro-chave.

### 2. Tamanho do quadro

A regra de dimensionamento de [ADR-0002](ADR-0002-video-pipeline.md) e da SPEC-003 é mantida, aplicada à **região**:

- **Monitor individual:** resolução nativa do monitor quando `mw ≤ 1920` e `mh ≤ 1080`; acima disso, reduzida por
  `min(1920 / mw, 1080 / mh)`, arredondada para o par mais próximo, sem ultrapassar 1920×1080 e preservando a
  proporção com erro ≤ 1 px por eixo. É esse modo que carrega a garantia de FR-002: 1280×720 no mínimo e 1920×1080
  recomendado, por monitor, com texto de 12 pt legível a 100% de zoom (ver a interpretação em "Impacto nos
  requisitos").
- **Composto:** o retângulo do desktop virtual, sem ampliação. Se `vw ≤ 1920` e `vh ≤ 1080`, o quadro é nativo;
  caso contrário, reduzido pela mesma regra, com ambos os lados ≤ 1920×1080. O composto é uma **visão geral**: com
  mais de um monitor, cada monitor pode ficar abaixo de 1280×720 dentro do quadro composto, e isso é aceito porque a
  leitura detalhada acontece no modo individual. A interface informa a resolução efetiva quando o composto ficar
  abaixo do mínimo de FR-002.
- Não há ampliação em nenhum modo; o zoom da pinça é local no cliente e não altera `frame_w × frame_h` nem a
  resolução do host.
- O limite de 1920×1080 é por fluxo. A alternativa de orçamento por área (por exemplo, 2560×720 para duas telas lado
  a lado) foi descartada para não ampliar a banda nem a condição de NFR-001 sem medição.

### 3. Protocolo

O contrato continua com **um fluxo de vídeo por sessão**. Duas mensagens novas são necessárias (a
[SPEC-001](../../specs/SPEC-001-session-protocol.md) será atualizada e a versão do protocolo passará a 2 antes da
implementação; esta tarefa não edita a SPEC-001):

- **`MonitorList` (H→C):** retângulo do desktop virtual, contagem e, para cada monitor, índice, retângulo, escala e
  indicador de principal, além da fonte ativa.
- **`MonitorSelect` (C→H):** fonte desejada — composto ou um índice da lista recebida. Seleção válida e diferente da
  atual produz nova `StreamConfig` e quadro-chave; seleção igual é inócua; índice que não existe na lista atual
  (corrida com conexão/desconexão de monitor) é ignorado, o host mantém a fonte e reenvia `MonitorList`.
- `StreamConfig` **não muda de formato**: `desktop_w × desktop_h` passa a ser o tamanho da região capturada (desktop
  virtual no composto, monitor no individual) e `frame_w × frame_h` o tamanho enviado. `config_id` muda em toda troca
  de fonte ou geometria.
- Ordem ao autenticar: `SessionAccepted`, `MonitorList`, `StreamConfig`, primeiro `VideoFrame` com `keyframe = 1`.
- `CursorPosition` e `MouseMoveAbsolute` continuam referenciando `config_id` e pixels do quadro atual; eventos com
  `config_id` antigo são rejeitados com `stale_config`.

### 4. Cursor entre telas

- O host lê `GetCursorPos` no desktop virtual e converte para pixels do quadro da região atual. Emite
  `CursorPosition` com `visible = 0` quando o cursor está fora da região capturada ou oculto pelo Windows.
- **Composto:** o cursor atravessa de um monitor para outro sem descontinuidade no quadro; é o modo que realiza
  diretamente o pedido de "cursor podendo atravessar".
- **Monitor individual:** a injeção continua acontecendo no desktop virtual, então o cursor real pode sair para um
  monitor vizinho; ele deixa de ser desenhado (`visible = 0`) até voltar. A troca automática de monitor ao cruzar a
  borda **não faz parte do MVP** (proposta): evita novas `StreamConfig` e quadros-chave durante um movimento rápido.
  O usuário troca de monitor pelo seletor. Se o uso mostrar necessidade, a troca automática volta como evolução.
- O cliente desenha a seta na posição transformada pelo zoom e pelo deslocamento da visualização, com tamanho
  constante (a seta é sobreposição, não parte do vídeo).

### 5. Modos de exibição do cliente

- **Composto:** mostra o quadro inteiro ajustado à área do vídeo. É o modo inicial e o único com uma tela só (nele, o
  seletor de telas fica oculto).
- **Monitor individual:** mostra o monitor escolhido, ajustado à área do vídeo.
- A troca é explícita, pelo seletor da barra de ferramentas. Enquanto a nova configuração não chega, o cliente mantém
  o último quadro com o aviso "Trocando de tela…" (proposto; sujeito ao gate de mudança visual).
- Trocar de fonte redefine o zoom para 100% e o deslocamento para o centro (proposto): a geometria anterior não faz
  sentido na nova região. Uma nova `StreamConfig` pelo mesmo motivo redefine o zoom; rotação do celular preserva o
  zoom e apenas reajusta o deslocamento aos limites.

### 6. Pinça e deslocamento do vídeo

- A pinça dá zoom **no vídeo** entre `1,0×` e `4,0×` (proposto), com o ponto focal estável, nos **dois modos de
  controle** e nos **dois modos de exibição**. Nenhum evento de entrada é enviado durante a pinça.
- "100%" significa o quadro ajustado à área de vídeo (fit), não um pixel do quadro por pixel da tela do celular.
  Essa definição vale para a precisão de FR-003 e para a legibilidade de FR-002 e precisa ser confirmada pelo
  mantenedor.
- O deslocamento (`pan`) é limitado para nunca expor área vazia além do quadro. O deslocamento manual por dois dedos
  continua no modo Toque Direto, como já especificado. No modo Trackpad, dois dedos já significam rolagem ou clique
  direito; por isso o vídeo com zoom **acompanha o cursor automaticamente**, mantendo-o visível com a margem de borda
  já proposta na SPEC-004, em vez de criar um gesto de pan concorrente.
- No modo Toque Direto, a conversão do toque usa a mesma transformação de zoom e deslocamento; a borda continua
  deslocando a câmera para manter o cursor visível durante o arrastar (FR-003).
- A pinça não altera resolução, `StreamConfig`, codec ou taxa de quadros; é transformação local da visualização.

### 7. Entrada e precisão

- `MouseMoveAbsolute`: pixel do quadro → pixel da região (escala do quadro) → coordenada normalizada `0–65535` do
  **desktop virtual** (`MOUSEEVENTF_VIRTUALDESK`), somando a origem da região e subtraindo a origem do desktop
  virtual. Com um monitor em `(0, 0)` e sem redução, o resultado é idêntico ao atual.
- `MouseMoveRelative`: o host parte da posição real do cursor (`GetCursorPos`) no desktop virtual, soma o delta e
  limita ao retângulo do desktop virtual, permitindo atravessar monitores. A sensibilidade do trackpad no cliente é
  escalada pelo tamanho do desktop virtual (proposto), para que um mesmo deslize continue atravessando a tela toda.
- A precisão de 5 px de FR-003 continua medida em 1920×1080 a 100% de zoom, agora no modo **monitor individual** de
  um monitor 1920×1080 (equivalente à condição atual). No composto, um pixel do quadro cobre mais de um pixel físico;
  a precisão é proporcional à escala e será registrada em validação separada, sem alterar o critério de FR-003.
- O host valida `config_id`, limites do quadro e índices de fonte; nada é aplicado sem passar pela porta `Injector`.

### 8. DPI por monitor

- O processo continua DPI-aware por monitor v2 e trabalha em pixels físicos. A escala de cada monitor não é aplicada
  pelo host: ela já está refletida no tamanho físico com que o Windows desenha o conteúdo. O composto usa uma única
  escala global sobre os retângulos físicos, então monitores com DPI diferente mantêm a proporção física entre si.
- Em monitor individual, a escala do Windows não altera a conversão quadro → desktop: ambos estão em pixels físicos.

### 9. Falhas e mudanças de configuração de tela

- Monitor desconectado ou desligado: o host atualiza a lista; se era a fonte atual, volta ao composto, envia
  `MonitorList`, nova `StreamConfig` e quadro-chave, e o cliente mostra o aviso "A tela selecionada foi desconectada.
  Mostrando todas as telas."
- Falha de uma duplicação DXGI: o adaptador tenta as demais saídas e/ou o GDI para a região; se nem o composto nem o
  monitor puderem ser capturados, vale o comportamento atual de "sem captura".
- Captura pausada: a seleção de tela fica desabilitada; ao retomar, vale a fonte escolhida antes da pausa.

## Justificativa

- Um único fluxo mantém o custo de codificação, a banda e a latência dentro do que já foi orçado e testado para
  JPEG; multiplicar fluxos por monitor (alternativa B) colocaria NFR-001 em risco sem medição.
- Uma região selecionável resolve a tensão entre "ver todas" e "ler uma": o composto é barato e mostra o layout; o
  monitor individual usa a resolução nativa e preserva FR-002.
- A geometria do desktop virtual é a mesma que o Windows usa para o cursor e para `SendInput` com
  `MOUSEEVENTF_VIRTUALDESK`; usá-la no host evita conversões por monitor e faz o cursor atravessar naturalmente.
- A pinça como transformação local do vídeo é independente do modo de controle e não mexe no host, o que a mantém
  testável em JVM e compatível com qualquer codec.
- O composto sem ampliação e limitado a 1920×1080 preserva a condição de medição de NFR-001 e evita que a banda cresça
  com o número de monitores.

## Consequências

- **ADR-0002 substituído em parte:** quando este ADR for aceito, a decisão 1 (um monitor por vez) e a consequência de
  "um único monitor no MVP" deixam de valer; as demais decisões (captura DXGI/GDI, codecs, ritmo, cursor, cliente,
  medição) continuam. O ADR-0002 permanece `Accepted` até a aprovação deste; a mudança de estado será registrada
  pelo mantenedor em commit próprio. O texto de um ADR aceito não é editado.
- **SPEC-001 precisa de uma versão 2** com `MonitorList` e `MonitorSelect`; não foi editada nesta tarefa. Enquanto
  isso, SPEC-003 e SPEC-004 descrevem o comportamento esperado e a extensão necessária.
- **Requisitos que precisam de decisão do mantenedor** (não editados nesta tarefa, conforme o processo):
  - FR-003: a pinça deve valer nos dois modos de controle, não só no Toque Direto; o requisito aprovado precisa ser
    ampliado.
  - FR-002: confirmar a interpretação de que a transmissão cobre todas as telas, que 1280×720/1920×1080 e a
    legibilidade de 12 pt se medem **por monitor no modo individual** e que o composto é visão geral. Se o mantenedor
    quiser legibilidade garantida também no composto, será preciso um critério novo (e o custo de banda correspondente).
  - NFR-001: os limites não mudam; faltam condições de medição para o composto e para o modo individual em monitores
    diferentes de 1920×1080. Proposta: medir o individual 1920×1080 na condição atual e registrar o composto em
    validação separada.
  - Visão do produto: o item "múltiplos monitores simultâneos" estava adiado; este ADR o especifica. A visão pode ser
    atualizada pelo mantenedor, mas nenhuma edição é obrigatória para a decisão valer.
- O host ganha enumeração de monitores, geometria do desktop virtual, composição DXGI por saída, captura GDI da
  região, conversão de cursor e de entrada sobre o desktop virtual, tratamento de mudança de tela e uma tabela de
  monitores testável com fonte simulada. O cliente ganha o seletor de telas, a transformação de zoom/pan compartilhada
  pelos dois modos, o cursor transformado e a pinça no Trackpad.
- O composto perde detalhe proporcionalmente ao número de monitores; a interface precisa tornar a troca para o
  monitor individual fácil e explícita, senão o usuário conclui que a imagem "piorou".
- A troca de fonte gera quadro-chave e `config_id` novo; eventos de entrada em voo com o `config_id` antigo são
  rejeitados e o cliente se recupera no próximo evento. Trocar de fonte durante um arrastar encerra o arrastar antes
  da troca (SPEC-004), para não deixar botão preso.
- A lista de monitores pode mudar no meio da sessão; o protocolo trata seleção obsoleta sem derrubar a sessão.
- **Pendente de confirmação** (`RES`/`VAL`, pelo gate quando tocar o ambiente real): duplicação DXGI por saída e
  composição sem CGO; `BitBlt` do desktop virtual com origem negativa; geometria e DPI por monitor no Windows do
  mantenedor; `GetCursorPos` e `SendInput` com `MOUSEEVENTF_VIRTUALDESK` em desktop virtual multi-monitor; custo de
  captura e codificação do composto em JPEG; comportamento de monitores desligados, desconectados e em suspensão;
  precisão e legibilidade percebidas nos dois modos.
- **Fora do MVP:** fluxos simultâneos em resolução nativa para todos os monitores (alternativa B), troca automática de
  monitor ao cruzar a borda, streaming de região de interesse dentro do composto e zoom além de 4×.

## Referências

- [FR-002](../../product/requirements/FR-002-screen-transmission-and-visualization.md),
  [FR-003](../../product/requirements/FR-003-touch-cursor-control.md),
  [NFR-001](../../product/requirements/NFR-001-interactivity-latency-and-responsiveness.md).
- [ADR-0002](ADR-0002-video-pipeline.md), [ADR-0003](ADR-0003-input-event-protocol.md),
  [ADR-0006](ADR-0006-android-client-architecture.md).
- [SPEC-001](../../specs/SPEC-001-session-protocol.md), [SPEC-003](../../specs/SPEC-003-screen-streaming.md),
  [SPEC-004](../../specs/SPEC-004-touch-cursor-control.md).
- [Visão do produto](../../product/vision.md), [política de segurança](../../governance/safety.md),
  [RULE-002](../../product/rules/RULE-002-test-input-isolation.md).
- Documentação Microsoft: virtual screen metrics, `EnumDisplayMonitors`, `MONITORINFO`, `GetCursorPos`, `BitBlt`,
  `SendInput`/`MOUSEEVENTF_VIRTUALDESK`, DPI awareness por monitor, Desktop Duplication API (documentado).
