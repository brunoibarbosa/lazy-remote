---
id: SPEC-004
title: Controle de cursor e cliques via toque
status: In Review
created: 2026-12-09
updated: 2026-12-11
related: [FR-003, NFR-001, RULE-002, ADR-0001, ADR-0002, ADR-0003, ADR-0005, ADR-0006, ADR-0008, SPEC-001, SPEC-002, SPEC-003, SPEC-005]
superseded_by:
---

# SPEC-004 — Controle de cursor e cliques via toque

## Resumo

Descreve como o usuário controla o cursor, cliques, rolagem e arrastar na tela do Windows a partir de gestos de toque
no aplicativo Android, nos modos **Trackpad** e **Toque Direto**, incluindo a **pinça como zoom do vídeo** nos dois
modos, conversão de coordenadas sobre o **desktop virtual** (composto ou monitor individual), zoom local,
deslocamento de câmera nas bordas, agrupamento de movimentos, proteção contra botões presos e medição da precisão de
[FR-003](../product/requirements/FR-003-touch-cursor-control.md) e da latência de entrada de
[NFR-001](../product/requirements/NFR-001-interactivity-latency-and-responsiveness.md). O formato binário dos eventos
está em [SPEC-001](SPEC-001-session-protocol.md); a captura multitelas e a transformação da visualização estão em
[SPEC-003](SPEC-003-screen-streaming.md) e [ADR-0008](../architecture/adr/ADR-0008-multi-monitor-capture.md).

## Escopo

**Dentro:**

- Alternância entre modo Trackpad e modo Toque Direto.
- Reconhecimento de gestos no cliente (`:client-core`) e tradução para eventos de baixo nível (`MouseMoveRelative`,
  `MouseMoveAbsolute`, `MouseButton`, `MouseWheel`, `ReleaseAll`).
- Pinça como zoom do vídeo nos dois modos de controle e nos dois modos de exibição, e pan da visualização no modo
  Toque Direto.
- Zoom local e deslocamento de câmera (automático nas bordas e manual quando ampliado) no modo Toque Direto; no modo
  Trackpad, acompanhamento automático do cursor quando o vídeo está ampliado.
- Conversão toque → pixel do quadro (cliente) e pixel do quadro → região capturada → coordenada normalizada
  `0–65535` do desktop virtual (host), nos modos composto e monitor individual, respeitando erro máximo de 5 px em
  1920×1080 a 100% de zoom no modo monitor individual.
- Agrupamento (coalescing) de movimentos consecutivos no cliente e limites de validação.
- Rastreamento e soltura de botões pressionados em queda, encerramento, revogação, troca de modo ou troca de tela.
- Medição de latência de entrada (≤ 50 ms) e perda de eventos (0%).

**Fora:**

- Enquadramento e transporte dos eventos ([SPEC-001](SPEC-001-session-protocol.md)).
- Captura multitelas, transmissão do vídeo, modos de exibição e desenho da posição do cursor
  ([SPEC-003](SPEC-003-screen-streaming.md)).
- Teclado virtual e teclas especiais ([SPEC-005](SPEC-005-virtual-keyboard.md)).
- Gestos de três ou mais dedos e personalização de botões extras do mouse (fora do MVP).

## Comportamento

### Natureza do contrato e mecanismos externos

A lógica de reconhecimento de gestos, conversão de coordenadas e rastreamento de estado é própria do projeto e testável
em memória (`:client-core` e `internal/input`). Os mecanismos do sistema operacional em que a entrega real se apoia são
**documentados**, pendentes de confirmação:

| Mecanismo | Situação | Onde é confirmado |
|---|---|---|
| `SendInput` (`MOUSEINPUT` com `MOUSEEVENTF_MOVE \| MOUSEEVENTF_ABSOLUTE \| MOUSEEVENTF_VIRTUALDESK`) sob DPI por monitor v2 | Documentado ([ADR-0003](../architecture/adr/ADR-0003-input-event-protocol.md)) | Validação manual registrada (`VAL`), pelo gate de operação irreversível ([safety](../governance/safety.md)) |
| `SendInput` para `MOUSEEVENTF_WHEEL` e `MOUSEEVENTF_HWHEEL` (unidades de `WHEEL_DELTA = 120`) | Documentado | Validação manual (`VAL`), pelo gate |
| Limitação de UIPI (janelas elevadas não recebem entrada) e área de trabalho segura | Documentado ([ADR-0003](../architecture/adr/ADR-0003-input-event-protocol.md)) | Validação manual (`VAL`) |
| Zoom e deslocamento aplicados ao conteúdo desenhado na `Surface` (JPEG), com a superfície sempre limitada à área útil; H.264 em `1,0×` | Documentado ([ADR-0006](../architecture/adr/ADR-0006-android-client-architecture.md), [SPEC-003](SPEC-003-screen-streaming.md)) | Pesquisa (`RES`) / validação no aparelho do mantenedor |

### Modo ativo e alternância

- A sessão inicia em modo **Trackpad** (**proposta aguardando aprovação do mantenedor**; facilita apontamento fino na
  tela do celular antes de qualquer zoom).
- O usuário alterna entre **Trackpad** e **Toque Direto** pela barra de ferramentas da tela de sessão.
- Gestos na área de vídeo só geram eventos de protocolo quando a sessão está em `Active`. Em `Reconnecting` ou `Ended`,
  toques na área de vídeo não geram eventos.
- Ao alternar de modo durante um arrastar em andamento, o cliente envia `MouseButton(1, 0)` (solta o botão esquerdo)
  antes de concluir a troca, evitando botão preso.
- O zoom do vídeo vale nos dois modos de controle e nos dois modos de exibição da
  [SPEC-003](SPEC-003-screen-streaming.md). Alternar entre Trackpad e Toque Direto **mantém** o zoom e o deslocamento
  atuais; alternar entre composto e monitor individual **reinicia** o zoom para 100% e centraliza o deslocamento
  (proposta do [ADR-0008](../architecture/adr/ADR-0008-multi-monitor-capture.md), porque a geometria muda). O botão
  `"100%"` permanece disponível para redefinir o zoom nos dois modos (**proposta aguardando aprovação do mantenedor**).
- Trocar de tela durante um arrastar encerra o arrastar: o cliente envia `MouseButton(1, 0)` antes de
  `MonitorSelect`, para não manter botão pressionado atravessando uma mudança de `config_id`.

### Pinça como zoom do vídeo

- A pinça de dois dedos amplia ou reduz o **vídeo exibido** entre `1,0×` e `4,0×` (**proposto**), nos dois modos de
  controle e nos dois modos de exibição, mantendo o ponto focal estável e sem enviar nenhum evento de entrada. A
  superfície nativa fica sempre limitada à área útil abaixo da barra e o zoom é aplicado ao conteúdo: no JPEG, ao
  desenhar o bitmap no canvas; no H.264, o vídeo fica em `1,0×`, porque ampliar exigiria crescer a superfície ou trocar
  por `SurfaceTexture`/`TextureView` (novo ADR). Ver [SPEC-003](SPEC-003-screen-streaming.md).
- "100%" é o quadro ajustado à área de vídeo (fit), definido na [SPEC-003](SPEC-003-screen-streaming.md); não é um
  pixel do quadro por pixel da tela do celular. A interpretação está pendente de confirmação do mantenedor.
- A pinça não altera `StreamConfig`, resolução do host, codec ou taxa de quadros. Ela só muda a transformação local
  usada para desenhar o vídeo, o cursor e converter o toque, descrita na seção de conversão de coordenadas.
- **Desambiguação no modo Trackpad:** dois dedos já significam rolagem (movimento paralelo) e clique direito (toque
  curto). O gesto é pinça quando a **variação da distância** entre os dois dedos é ≥ 12 dp (proposto) e predomina
  sobre a translação comum; nesse caso não há `MouseWheel`, clique direito nem outro evento. Um deslize paralelo
  continua sendo rolagem, inclusive com `zoom > 1,0×`.
- **Desambiguação no modo Toque Direto:** a pinça tem precedência sobre o toque com dois dedos (clique direito) quando
  a variação de distância atinge o limiar; um toque curto sem variação continua sendo clique direito, e um deslize
  paralelo com `zoom > 1,0×` desloca a visualização.
- **Durante a pinça:** nenhum clique, movimento ou rolagem é emitido; o gesto não termina em clique ao levantar os
  dedos. Se um arrastar estiver em andamento, a pinça é ignorada até o botão ser solto (proposta), para não misturar
  transformação de visualização com botão pressionado.
- **Acompanhamento no modo Trackpad:** como não há gesto de pan livre nesse modo, quando `zoom > 1,0×` a visualização
  desloca automaticamente para manter o cursor visível, usando a mesma margem de borda da seção do modo Toque Direto.
- **No modo Toque Direto:** o pan manual de dois dedos com `zoom > 1,0×` e o deslocamento automático de borda seguem
  como descritos abaixo.

### Modo Trackpad

Todo movimento é relativo e não usa a curva de aceleração do ponteiro do Windows
([ADR-0003](../architecture/adr/ADR-0003-input-event-protocol.md)). Valores de limiar abaixo que não constam de
[FR-003](../product/requirements/FR-003-touch-cursor-control.md) são **propostas aguardando aprovação do mantenedor**.

| Gesto | Regra de reconhecimento | Eventos enviados |
|---|---|---|
| Deslizar 1 dedo | Movimento de 1 dedo com deslocamento ≥ 8 dp (proposto) sem toque longo prévio | `MouseMoveRelative(dx, dy)` contínuo, com curva de sensibilidade do cliente |
| Toque simples | 1 dedo pressionado e solto em < 350 ms (proposto) com deslocamento < 8 dp | Imediatamente ao soltar: `MouseButton(1, 1)` seguido de `MouseButton(1, 0)` |
| Duplo clique | Dois toques simples consecutivos com intervalo ≤ 300 ms ([FR-003](../product/requirements/FR-003-touch-cursor-control.md)) e distância ≤ 24 dp (proposto) | O 1º toque já enviou o primeiro par `MouseButton(1, 1)` + `MouseButton(1, 0)`; o 2º envia imediatamente o segundo par, totalizando 4 eventos dentro da janela de duplo clique |
| Toque com 2 dedos | 2 dedos pressionados e soltos em < 300 ms (proposto) com deslocamento < 10 dp cada e variação de distância < 12 dp | `MouseButton(2, 1)` seguido de `MouseButton(2, 0)` (clique direito) |
| Deslizar com 2 dedos | 2 dedos movendo-se juntos com deslocamento ≥ 10 dp (proposto) e variação de distância < 12 dp | `MouseWheel(axis, delta)` vertical (`axis = 0`) ou horizontal (`axis = 1`), conforme direção predominante |
| Pinça com 2 dedos | Variação da distância entre 2 dedos ≥ 12 dp (proposto), predominante sobre a translação comum | Ajusta o zoom do vídeo entre `1,0×` e `4,0×`, mantendo o ponto focal; nenhum evento de entrada |
| Toque longo + deslizar (arrastar) | 1 dedo mantido parado por ≥ 350 ms (proposto) com deslocamento < 8 dp | Ao atingir 350 ms: `MouseButton(1, 1)`; durante o arrasto: `MouseMoveRelative(dx, dy)`; ao soltar o dedo: `MouseButton(1, 0)` |

- **Por que o clique simples é enviado imediatamente sem aguardar 300 ms:** aguardar 300 ms para distinguir clique
  simples de duplo clique violaria a latência máxima de entrada de 50 ms de
  [NFR-001](../product/requirements/NFR-001-interactivity-latency-and-responsiveness.md). Enviando o primeiro par no
  primeiro toque e o segundo par no segundo toque (≤ 300 ms depois), ambos os cliques cumprem ≤ 50 ms e o Windows
  reconhece o duplo clique dentro do intervalo padrão do sistema (500 ms, documentado).
- **Direção da rolagem:** **proposta** de rolagem natural de touch (deslizar dois dedos para cima desloca o conteúdo
  para cima, enviando `delta` negativo no eixo vertical do Windows). **Aguarda confirmação do mantenedor.**
- **Escala da rolagem:** cada passo de rolagem equivale a `120` unidades de `delta` (equivalente a `WHEEL_DELTA` do
  Windows), com `|delta| ≤ 1200` por evento ([SPEC-001](SPEC-001-session-protocol.md)); deslocamentos maiores são
  divididos em eventos consecutivos.
- **Sensibilidade com multitelas (proposta):** como `MouseMoveRelative` usa pixels físicos do desktop virtual, o
  cliente escala a curva do trackpad pelo tamanho do desktop virtual em relação a 1920 px de largura, para que um
  mesmo deslize continue atravessando a tela toda. A escala é limitada a uma faixa a definir na validação.

### Modo Toque Direto

O toque aponta diretamente para a coordenada correspondente na tela remota exibida, já com o zoom e o deslocamento
correntes.

| Gesto | Regra de reconhecimento | Comportamento |
|---|---|---|
| Toque simples na área do vídeo | 1 dedo pressionado e solto em < 350 ms e deslocamento < 8 dp, dentro do retângulo útil do vídeo | `MouseMoveAbsolute(config_id, fx, fy)`, `MouseButton(1, 1)`, `MouseButton(1, 0)` |
| Duplo clique | Dois toques simples consecutivos com intervalo ≤ 300 ms e distância ≤ 24 dp | O 1º toque envia `MouseMoveAbsolute(fx1, fy1)` + clique esquerdo; o 2º reutiliza `(fx1, fy1)` se dentro da tolerância (evita microdeslocamento do dedo) + clique esquerdo |
| Toque longo + deslizar (arrastar) | 1 dedo mantido ≥ 350 ms dentro do vídeo, depois arrastado | Ao atingir 350 ms: `MouseMoveAbsolute(config_id, fx, fy)` + `MouseButton(1, 1)`; durante arrasto: `MouseMoveAbsolute`; ao soltar: `MouseButton(1, 0)` |
| Toque com 2 dedos (**proposta**) | 2 dedos tocados e soltos em < 300 ms, deslocamento < 10 dp e variação de distância < 12 dp, ponto médio dentro do vídeo | `MouseMoveAbsolute(config_id, fx, fy)` no ponto médio + `MouseButton(2, 1)` + `MouseButton(2, 0)` (clique direito). **Aguarda decisão do mantenedor.** |
| Pinça com 2 dedos | Variação da distância entre 2 dedos ≥ 12 dp (proposto), com o ponto médio dentro do vídeo | Ajusta o zoom do vídeo entre `1,0×` e `4,0×`, mantendo o ponto focal; não altera o host nem envia eventos de entrada |
| Deslizar com 2 dedos com zoom > 1,0× (**proposta**) | Movimento paralelo de 2 dedos quando `z > 1,0×` e variação de distância < 12 dp | Desloca a câmera local `(panX, panY)` dentro dos limites do quadro, sem enviar `MouseWheel`. **Aguarda decisão do mantenedor.** |

- **Toque fora da área útil do vídeo (barras neutras de proporção):** ignorado; nenhum evento é enviado.
- **Deslocamento automático da câmera nas bordas (FR-003):** quando `z > 1,0×` e a posição do cursor (recebida em
  `CursorPosition` ou durante arrastar) entra na margem de borda da área visível (**proposta: 10% da menor dimensão da
  área visível**), o cliente desloca `(panX, panY)` na direção da borda até o limite do quadro, mantendo o cursor
  visível. O deslocamento nunca expõe área vazia além das bordas do quadro.
- **Toque após a pinça:** usa a transformação vigente; um toque fora do quadro visível (na área recortada) é ignorado
  como toque nas barras.
- **Cursor fora da região no modo monitor individual:** a seta não é desenhada (`visible = 0`); o toque continua
  mapeando para o monitor exibido.

### Conversão de coordenadas e precisão (≤ 5 px)

1. **Cliente (`:client-core`) — toque `(tx, ty)` → pixel do quadro `(fx, fy)`:**
   - Seja `(vx, vy, vw, vh)` o retângulo do **quadro inteiro projetado na tela do celular**, já aplicados o ajuste base
     de proporção ([SPEC-003](SPEC-003-screen-streaming.md)), o zoom `z` (1,0×–4,0×) e o deslocamento
     `(panX, panY)`; `vw = fit_w × z` e `vh = fit_h × z`.
   - O quadro pode ser maior que a área visível do vídeo; a área visível é o recorte. Se `tx`/`ty` estiverem fora da
     área visível, o toque é descartado.
   - Caso contrário:
     - `fx = clamp(floor((tx - vx) * frame_w / vw), 0, frame_w - 1)`
     - `fy = clamp(floor((ty - vy) * frame_h / vh), 0, frame_h - 1)`
   - O deslocamento é limitado para que o quadro cubra toda a área visível quando `vw ≥ área` e `vh ≥ área`; quando o
     quadro é menor que a área em um eixo, ele fica centrado nesse eixo (`pan` zero). Assim nunca aparece área vazia.
   - O mesmo cálculo, aplicado à posição do cursor recebida, define onde a seta é desenhada.
   - O evento enviado carrega o `config_id` da `StreamConfig` atualmente exibida.
2. **Host (`internal/input`) — pixel do quadro → região capturada → `SendInput`:**
   - Seja `(rx, ry, rw, rh)` o retângulo da região capturada em pixels físicos do desktop virtual: no modo composto,
     o retângulo do desktop virtual; no individual, o retângulo do monitor; e seja `(virt_x, virt_y, virt_w, virt_h)`
     o retângulo do desktop virtual.
   - Para `MouseMoveAbsolute(config_id, fx, fy)`:
     - Valida `config_id == current_config_id` (senão `InputRejected(stale_config)`) e `0 ≤ fx < frame_w`,
       `0 ≤ fy < frame_h` (senão `InputRejected(out_of_range)`).
     - Converte para pixel físico da região:
       `px = rx + floor((fx + 0.5) * rw / frame_w)` e `py = ry + floor((fy + 0.5) * rh / frame_h)`.
     - Converte para coordenada normalizada `0–65535` do desktop virtual:
       `norm_x = round((px - virt_x + 0.5) * 65535 / virt_w)` e
       `norm_y = round((py - virt_y + 0.5) * 65535 / virt_h)`.
     - Injeta como movimento absoluto com `MOUSEEVENTF_VIRTUALDESK`. Com um monitor em `(0, 0)`, sem redução e
       `runtime == desktop`, o resultado é idêntico ao comportamento anterior; em 1920×1080 o erro de quantização é
       inferior a 0,02 px.
   - Para `MouseMoveRelative(dx, dy)`:
     - Valida `|dx| ≤ 2048` e `|dy| ≤ 2048` (senão `InputRejected(out_of_range)`).
     - Lê a posição real do cursor no desktop virtual (`GetCursorPos`), soma `(dx, dy)` e limita a
       `[virt_x, virt_x + virt_w - 1]` e `[virt_y, virt_y + virt_h - 1]`. Assim o cursor atravessa monitores e nunca
       sai do desktop virtual.
     - Injeta como movimento absoluto normalizado do desktop virtual via `Injector` (evitando a aceleração do ponteiro
       do Windows, conforme [ADR-0003](../architecture/adr/ADR-0003-input-event-protocol.md)). Se a leitura da posição
       falhar, usa a última posição conhecida e registra o diagnóstico, sem inventar coordenada.
   - **Precisão de 5 px:** medida em 1920×1080 a 100% de zoom no modo **monitor individual** de um monitor 1920×1080,
     condição equivalente à atual. No composto, um pixel do quadro cobre mais de um pixel físico; o erro é
     proporcional à escala e é registrado em validação separada, sem alterar o critério de FR-003.

### Agrupamento de movimentos e ordem

Pendência de [ADR-0003](../architecture/adr/ADR-0003-input-event-protocol.md) (taxa de agrupamento). **Proposta
aguardando aprovação do mantenedor:**

- O cliente agrupa movimentos consecutivos pendentes na fila de saída emitindo no máximo **1 evento de movimento a cada
  8 ms (~120 Hz)**:
  - `MouseMoveRelative` consecutivos têm `dx` e `dy` somados (divididos em múltiplos eventos se a soma exceder ±2048);
  - `MouseMoveAbsolute` consecutivos são substituídos pelo mais recente.
- Antes de enviar qualquer `MouseButton`, `MouseWheel`, `Key`, `Text` ou `ReleaseAll`, o cliente **descarrega
  imediatamente** qualquer movimento pendente no agrupador, preservando a ordem exata (por exemplo, o movimento chega
  antes do clique).
- `MouseButton`, `MouseWheel` e `ReleaseAll` **nunca** são agrupados nem descartados.

### Proteção contra botões presos

- O host mantém o conjunto de botões pressionados pela sessão (`esquerdo`, `direito`, `meio`).
- Na queda de conexão, em `Close`, na revogação local ou ao receber `ReleaseAll`, o host envia soltura (`pressed = 0`)
  apenas para os botões marcados como pressionados e limpa o conjunto.
- Em queda de conexão durante um arrastar, o cliente cancela o estado de arrastar localmente e não reenvia eventos não
  confirmados ao reconectar ([ADR-0003](../architecture/adr/ADR-0003-input-event-protocol.md)).

### Medição de latência e precisão

- **Latência de entrada (≤ 50 ms, NFR-001):** em modo instrumentado ([SPEC-003](SPEC-003-screen-streaming.md)), o
  cliente registra `t_touch` (relógio monotônico do cliente) ao reconhecer o evento e associa ao `seq` enviado; ao
  receber `InputAck(last_seq, applied_us)` com `last_seq ≥ seq`, calcula `applied_us` convertido para o relógio do
  cliente (deslocamento pelo menor RTT de `Ping`/`Pong`) menos `t_touch`. Limite de ≤ 50 ms aplicado ao percentil 95 em
  sessão de 60 s na rede de NFR-001 (**proposta**; NFR-001 não fixa a estatística).
- **Perda de eventos (0%, NFR-001):** em sessão estável ≥ 30 s com taxa ≥ 5 eventos/s, 100% dos eventos enviados devem
  ser cobertos por `InputAck`.
- **Precisão (≤ 5 px, FR-003):** cálculo verificado por testes de unidade (erro ≤ 1 px) e medição ponta a ponta em
  1920×1080 a 100% de zoom por validação manual (`VAL`), comparando ponto tocado com o pixel clicado no host.

## Cenários

### Cenário 1 — Deslizar e clicar no modo Trackpad

- **Dado** uma sessão `Active` em modo Trackpad com o cursor do host em `(500, 400)` em um monitor 1920×1080
- **Quando** o usuário desliza 1 dedo gerando `dx = 120, dy = -40` e faz um toque simples
- **Então** o cliente envia `MouseMoveRelative(120, -40)` seguido imediatamente de `MouseButton(1, 1)` e
  `MouseButton(1, 0)`; o host move o cursor para `(620, 360)` sem aceleração do Windows, executa o clique esquerdo e
  envia `InputAck` cobrindo os 3 eventos

### Cenário 2 — Duplo clique no modo Trackpad

- **Dado** uma sessão `Active` em modo Trackpad
- **Quando** o usuário realiza dois toques simples separados por 180 ms (≤ 300 ms)
- **Então** o primeiro toque envia imediatamente `MouseButton(1, 1)` e `MouseButton(1, 0)` (sem esperar 300 ms), e o
  segundo envia imediatamente novo `MouseButton(1, 1)` e `MouseButton(1, 0)`, produzindo um duplo clique no host

### Cenário 3 — Clique direito e rolagem com 2 dedos no modo Trackpad

- **Dado** uma sessão `Active` em modo Trackpad
- **Quando** o usuário faz um toque rápido com 2 dedos e em seguida desliza 2 dedos verticalmente
- **Então** o toque envia `MouseButton(2, 1)` e `MouseButton(2, 0)`, e o deslize envia eventos `MouseWheel(axis = 0)`
  com `|delta| ≤ 1200`

### Cenário 4 — Arrastar interrompido por queda de conexão

- **Dado** uma sessão `Active` em modo Trackpad com um arrastar em andamento (`MouseButton(1, 1)` aplicado no host)
- **Quando** a conexão cai sem `Close`
- **Então** o cliente cancela o arrastar localmente e entra em `Reconnecting`; o host detecta a queda após 3 s e solta
  o botão esquerdo via `ReleaseAll` interno; após reconectar, o arrastar não é retomado

### Cenário 5 — Toque Direto com precisão em 1920×1080

- **Dado** uma sessão `Active` em modo Toque Direto com `StreamConfig` 1920×1080 e zoom 100%
- **Quando** o usuário toca exatamente no ponto correspondente ao pixel `(960, 540)` da área útil do vídeo
- **Então** o cliente envia `MouseMoveAbsolute(config_id, 960, 540)`, `MouseButton(1, 1)` e `MouseButton(1, 0)`, e o
  host injeta o clique na coordenada normalizada correspondente a `(960, 540)` com erro ≤ 1 px no cálculo

### Cenário 6 — Pinça para zoom local e acompanhamento de borda no modo Toque Direto

- **Dado** uma sessão `Active` em modo Toque Direto com zoom `1,0×`
- **Quando** o usuário faz pinça ampliando para `2,5×` e move o cursor até a borda direita visível
- **Então** nenhum `StreamConfig` é alterado no host, nenhum clique é enviado durante a pinça, e o cliente desloca a
  câmera local para a direita mantendo o cursor visível até atingir a borda do quadro

## Critérios de aceite

| ID | Critério | Requisitos | Verificação |
|---|---|---|---|
| AC-1 | No modo Trackpad, deslizar 1 dedo, toque simples, 2 toques em ≤ 300 ms, toque com 2 dedos, deslizar com 2 dedos e toque longo + deslizar produzem exatamente as sequências de `MouseMoveRelative`, `MouseButton` e `MouseWheel` especificadas. | FR-003, ADR-0003 | Teste de unidade da máquina de gestos em `:client-core` com relógio simulado |
| AC-2 | No modo Trackpad, o primeiro toque simples emite `MouseButton(1, 1)` e `MouseButton(1, 0)` imediatamente ao soltar o dedo, sem atraso de espera de 300 ms. | FR-003, NFR-001 | Teste de unidade em `:client-core` com relógio simulado |
| AC-3 | No modo Toque Direto, a conversão toque → pixel do quadro → pixel da região → coordenada normalizada `0–65535` do desktop virtual tem erro ≤ 1 px em toda a tela 1920×1080 a 100% de zoom, incluindo telas de celular com barras laterais ou superior/inferior, no modo composto e no modo monitor individual. | FR-003, ADR-0003, ADR-0008 | Teste de unidade em `:client-core` e `internal/input` com pontos de referência |
| AC-4 | Toques nas barras neutras fora da área útil do vídeo no modo Toque Direto e toques na área recortada pelo zoom não geram nenhum evento de entrada. | FR-003, ADR-0008 | Teste de unidade em `:client-core` |
| AC-5 | O gesto de pinça altera apenas o zoom do vídeo entre `1,0×` e `4,0×`, preserva o ponto focal dentro dos limites do quadro e não envia eventos de clique ou movimento ao host, nos modos Trackpad e Toque Direto e nos modos composto e monitor individual. | FR-003, ADR-0006, ADR-0008 | Teste de unidade em `:client-core` |
| AC-6 | Com zoom `> 1,0×`, quando o cursor entra na margem de 10% da borda visível no modo Toque Direto, a câmera local desloca na direção correspondente sem ultrapassar os limites do quadro; no modo Trackpad, a visualização acompanha o cursor automaticamente mantendo-o visível. | FR-003, ADR-0006, ADR-0008 | Teste de unidade em `:client-core` |
| AC-7 | O host converte `MouseMoveRelative` em movimento absoluto limitado ao retângulo do desktop virtual e chama `Injector` em modo absoluto, sem depender da aceleração do ponteiro do Windows; com monitores lado a lado, o cursor atravessa a fronteira sem parar na borda de um monitor. | FR-003, ADR-0003, ADR-0008 | Teste de unidade de `internal/input` com `Injector` simulado |
| AC-8 | O agrupador do cliente emite no máximo 1 movimento por 8 ms e descarrega qualquer movimento pendente antes de enviar `MouseButton` ou `MouseWheel`; nenhum `MouseButton` ou `MouseWheel` é descartado. | NFR-001, ADR-0003 | Teste de unidade em `:client-core` com relógio simulado |
| AC-9 | Alternar modo durante um arrastar envia `MouseButton(1, 0)` antes da troca; queda de conexão ou `ReleaseAll` faz o host soltar todos os botões pressionados pela sessão no `Injector` simulado. | FR-003, ADR-0003 | Teste de integração com `Injector` simulado |
| AC-10 | Eventos com `|dx| > 2048`, `|dy| > 2048`, `|delta| > 1200`, coordenada fora do quadro, `button ∉ {1,2,3}`, `axis ∉ {0,1}` ou `config_id` obsoleto são rejeitados com `InputRejected` sem chamar o `Injector`. | ADR-0003 | Teste de unidade de `internal/input` |
| AC-11 | Nenhum teste automatizado desta especificação chama `SendInput` real ou move o cursor real do usuário. | RULE-002, ADR-0005 | Verificação automática em `scripts/verify.sh` e revisão |
| AC-12 | Em 1920×1080 a 100% de zoom no modo monitor individual, na rede de NFR-001: precisão ponta a ponta ≤ 5 px, latência de entrada ≤ 50 ms (percentil 95) e 0% de perda de eventos em sessão estável ≥ 30 s com ≥ 5 eventos/s. | FR-003, NFR-001, ADR-0008 | Validação manual registrada (`VAL`), liberada pelo gate de operação irreversível |
| AC-13 | `SendInput` absoluto com `MOUSEEVENTF_VIRTUALDESK` sob DPI por monitor e desktop virtual com origem negativa, soltura de botões presos após queda e fluidez da pinça no `SurfaceView` funcionam no Windows e no aparelho do mantenedor, nos dois modos de exibição. | FR-003, ADR-0003, ADR-0006, ADR-0008 | Validação manual registrada (`VAL`), pelo gate |
| AC-14 | No modo Trackpad, a pinça (variação de distância ≥ 12 dp predominante) não emite `MouseWheel`, clique direito nem movimento; um deslize paralelo de 2 dedos continua emitindo `MouseWheel`, inclusive com `zoom > 1,0×`. | FR-003, ADR-0008 | Teste de unidade da máquina de gestos em `:client-core` com relógio simulado |
| AC-15 | Com um arrastar em andamento, uma pinça é ignorada e nenhum evento de transformação é aplicado até o botão ser solto; trocar de modo ou de tela durante o arrastar envia `MouseButton(1, 0)` antes da mudança. | FR-003, ADR-0008 | Teste de unidade em `:client-core` |
| AC-16 | Alternar entre Trackpad e Toque Direto mantém o zoom e o deslocamento atuais; alternar entre composto e monitor individual redefine o zoom para 100% e centraliza o deslocamento, e o botão "100%" redefine o zoom nos dois modos. | FR-003, ADR-0008 | Teste de unidade em `:client-core` |
| AC-17 | Para geometrias de referência com origem negativa e monitores de tamanhos diferentes, a conversão pixel do quadro → normalizado `0–65535` do desktop virtual e a conversão de `GetCursorPos` → posição no quadro são exatas (< 1 px) em ambos os modos de exibição. | FR-003, ADR-0003, ADR-0008 | Teste de unidade de `internal/input` e `:client-core` com geometrias de referência |

## Casos-limite

- **Toque simples em `1920×1080` com `frame_w < desktop_w`** (monitor maior que 1080p, ex. 2560×1440 reduzido para
  1920×1080): a escala no host preserva a proporção com arredondamento ao centro do pixel (`+ 0.5`); o requisito de
  5 px é medido especificamente em 1920×1080 a 100% de zoom ([FR-003](../product/requirements/FR-003-touch-cursor-control.md)).
- **Mudança de resolução ou troca de tela durante um arrastar no modo Toque Direto:** eventos `MouseMoveAbsolute`
  enviados com o `config_id` antigo são rejeitados com `stale_config`; o cliente solta o botão antes de
  `MonitorSelect` e atualiza para o novo `StreamConfig`, continuando o arrastar com o novo `config_id` só se o usuário
  recomeçar o gesto.
- **Cursor atingindo as bordas do desktop virtual no modo Trackpad:** `pos + delta` é limitado ao retângulo do
  desktop virtual; nas fronteiras entre monitores o cursor continua e atravessa, sem parar na borda de um monitor.
- **Modo monitor individual com o cursor em outra tela:** o cursor real sai da região capturada; a seta deixa de ser
  desenhada (`visible = 0`) e volta a aparecer quando o cursor retorna. Um toque no modo Toque Direto continua mapeando
  para o monitor exibido.
- **Desktop virtual com origem negativa:** a conversão para normalizado soma `virt_x`/`virt_y` negativos; nenhum
  deslocamento de sinal é necessário no cliente, e um erro de sinal deslocaria todos os cliques (coberto por AC-17).
- **Segundo toque longo sem movimento (pressionar ≥ 350 ms e soltar no mesmo lugar):** envia `MouseButton(1, 1)` ao
  completar 350 ms e `MouseButton(1, 0)` ao soltar, sem ficar preso.
- **Botão já pressionado recebendo outro `pressed = 1`, ou botão já solto recebendo `pressed = 0`:** o host mantém o
  estado consistente sem duplicar solturas nem encerrar a sessão.
- **Intervalo de duplo clique customizado no Windows menor que 300 ms:** se o usuário configurou o Windows para exigir
  menos de 300 ms, dois toques separados por 250 ms podem ser interpretados pelo Windows como dois cliques simples.
- **Rotação do celular durante zoom > 1,0×:** o cliente recalcula `(vx, vy, vw, vh)` e ajusta `(panX, panY)` para não
  expor área vazia fora do quadro.
- **App enviado para segundo plano durante um arrastar:** o cliente envia `MouseButton(1, 0)` antes de pausar/desativar
  a entrada.

## Erros

| Situação | O usuário vê | Estado |
|---|---|---|
| Janela elevada no Windows (UIPI) não responde a cliques | Nada automático (o Windows descarta silenciosamente); documentação/ajuda explica a limitação | Sessão permanece `Active`; nenhuma alteração indevida no Windows |
| Tela protegida (UAC, bloqueio) ativa | Aviso de tela protegida de [SPEC-003](SPEC-003-screen-streaming.md) | Sessão permanece `Active`; o Windows não aplica a entrada |
| `InputRejected(stale_config)` após troca de resolução | Nada (recuperação transparente no próximo evento com o novo `config_id`) | Sessão permanece `Active` |
| `InputRejected(out_of_range)` | Nada para o usuário (log de diagnóstico sem dados pessoais) | Evento descartado no host; sessão permanece `Active` |
| Sessão em `Reconnecting` | Controles de modo e área de toque esmaecidos e bloqueados ([SPEC-002](SPEC-002-connection-pairing-and-session.md)) | Nenhum evento enviado; arrastar em andamento cancelado |

## Interface

> **Design aprovado pelo mantenedor em 2026-12-09** ([ui-standards](../governance/ui-standards.md#aprovação)).
>
> **Mudanças visuais pendentes de aprovação (2026-12-11):** o botão "100%" passa a valer também no modo Trackpad
> (antes só aparecia no Toque Direto), e o seletor de telas, o selo da fonte, o estado "Trocando de tela" e o aviso de
> composto estão propostos na [SPEC-003](SPEC-003-screen-streaming.md). Nada disso vale antes da aprovação do
> mantenedor com data registrada aqui.

Controles integrados à barra de ferramentas da tela de sessão ([SPEC-003](SPEC-003-screen-streaming.md)):

| Elemento | Estados | Texto visível / acessibilidade |
|---|---|---|
| Alternador de modo | Normal (Trackpad selecionado), Normal (Toque direto selecionado), Pressionado, Desabilitado (`Reconnecting`/`Ended`) | Rótulo `"Trackpad"` ou `"Toque direto"` + ícone distinto; leitor de tela: `"Modo de controle: Trackpad. Toque para mudar para Toque direto"` |
| Seletor de telas | Normal, Aberto, Desabilitado (`Reconnecting`, `Ended`, pausa) | Rótulo `"Mostrar todas as telas"` / `"Mostrar tela 2 de 3"`; leitor de tela: `"Tela exibida: Tela 2 de 3. Toque para escolher outra tela"` |
| Botão de zoom (visível quando `zoom > 100%`, nos dois modos) | Normal, Pressionado, Desabilitado | Texto `"100%"`; leitor de tela: `"Redefinir zoom para 100%"` |

Feedback visual sobre a área de vídeo:

- **Troca de modo:** aviso discreto no topo da área de vídeo por 1,5 s: `"Modo Trackpad"` ou `"Modo Toque direto"`.
- **Zoom por pinça:** o nível atual (`"150%"`) aparece por 1 s ao final do gesto, sem bloquear a área de toque; a
  pinça não desloca o cursor remoto.
- **Arrastar ativo:** anel visível ao redor da seta do cursor desenhada pelo cliente (não depende só de cor) enquanto o
  botão esquerdo está segurado, acompanhado de retorno tátil curto ao iniciar o arrastar.
- **Vídeo pausado ([SPEC-003](SPEC-003-screen-streaming.md)):** o modo Trackpad continua operando normalmente; no modo
  Toque Direto, o selo de pausa exibe a dica `"Vídeo pausado: a imagem pode estar desatualizada."`.
- **Acessibilidade:** áreas de toque de no mínimo 48 dp na barra; nenhuma indicação depende apenas de cor; foco
  visível em todos os controles da barra.

## Pendências

| Pendência | Origem | Encaminhamento |
|---|---|---|
| Aceitação do [ADR-0008](../architecture/adr/ADR-0008-multi-monitor-capture.md) e revisão desta SPEC | ADR-0008, FR-002, FR-003 | Revisão por outro contribuidor e aprovação do mantenedor |
| Pinça nos dois modos de controle: o requisito aprovado só a prevê no Toque Direto | [FR-003](../product/requirements/FR-003-touch-cursor-control.md), ADR-0008 | Aprovação do mantenedor (o requisito não foi editado) |
| Limiares de desambiguação da pinça no Trackpad (12 dp de variação de distância, predomínio sobre a translação) e comportamento durante arrastar | FR-003, ADR-0008 | Decisão do mantenedor na aprovação |
| Escala da sensibilidade do trackpad pelo tamanho do desktop virtual e faixa resultante | FR-003, ADR-0008 | Decisão do mantenedor na aprovação |
| Modo inicial ao abrir sessão (`Trackpad`), limiares de gesto (350 ms, 8 dp, 10 dp, 24 dp), curva de sensibilidade do trackpad e direção de rolagem (natural vs clássica) | [FR-003](../product/requirements/FR-003-touch-cursor-control.md) | Decisão do mantenedor na aprovação |
| Faixa de zoom local (`1,0×`–`4,0×`), margem de borda de 10%, clique direito e pan com 2 dedos no modo Toque Direto, manutenção do zoom ao trocar de modo de controle e reinício ao trocar de tela | FR-003, ADR-0008 | Decisão do mantenedor na aprovação |
| Taxa de agrupamento de movimentos (1 evento a cada 8 ms) e estatística de latência de entrada (percentil 95) | [ADR-0003](../architecture/adr/ADR-0003-input-event-protocol.md), [NFR-001](../product/requirements/NFR-001-interactivity-latency-and-responsiveness.md) | Confirmação do mantenedor na aprovação |
| `SendInput` absoluto com `MOUSEEVENTF_VIRTUALDESK` sob DPI por monitor e origem negativa, soltura de botões presos após queda e precisão de 5 px no ambiente real | ADR-0003, FR-003, ADR-0008 | Validação manual registrada (`VAL`), pelo gate de operação irreversível |
| Zoom no H.264 mantido em `1,0×` e comportamento visual do zoom/pan por conteúdo no JPEG no aparelho do mantenedor | [ADR-0006](../architecture/adr/ADR-0006-android-client-architecture.md), [SPEC-003](SPEC-003-screen-streaming.md) | Validação (`VAL`) no aparelho; ampliar o H.264 exigiria `SurfaceTexture`/`TextureView`, que exige novo ADR |
| Design do botão "100%" nos dois modos, do seletor de telas e do indicador de zoom | ADR-0008, [ui-standards](../governance/ui-standards.md) | Gate de mudança visual: aprovação do mantenedor |

## Histórico

| Data | Mudança | Motivo |
|---|---|---|
| 2026-12-11 | Pinça como zoom do vídeo nos dois modos de controle e de exibição, conversão sobre o desktop virtual com origem negativa, travessia de cursor entre telas e troca de tela com soltura de botão | Pedido do mantenedor de 2026-12-11; [ADR-0008](../architecture/adr/ADR-0008-multi-monitor-capture.md) |
| 2026-12-12 | Superfície limitada à área útil, zoom/pan no conteúdo (JPEG), H.264 em `1,0×` e coerência entre desenho, cursor e toque | Correção da sobreposição da barra superior com o vídeo ampliado |
