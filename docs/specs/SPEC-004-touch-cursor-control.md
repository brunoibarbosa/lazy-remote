---
id: SPEC-004
title: Controle de cursor e cliques via toque
status: Implemented
created: 2026-12-09
updated: 2026-12-30
related: [FR-003, NFR-001, RULE-002, ADR-0001, ADR-0002, ADR-0003, ADR-0005, ADR-0006, ADR-0008, ADR-0011, ADR-0012, RES-005, RES-007, SPEC-001, SPEC-002, SPEC-003, SPEC-005, SPEC-006, SPEC-007, SPEC-008, SPEC-009, SPEC-010]
superseded_by:
---

# SPEC-004 — Controle de cursor e cliques via toque

## Resumo

Descreve como o usuário controla o cursor, cliques, rolagem e arrastar na tela do Windows a partir de gestos de toque
no aplicativo Android, nos modos **Trackpad** e **Toque Direto**, incluindo a **pinça como zoom do vídeo** nos dois
modos, conversão de coordenadas sobre o **desktop virtual** (composto ou monitor individual), zoom local,
deslocamento de câmera nas bordas, agrupamento de movimentos, proteção contra botões presos e medição da precisão de
[FR-003](../product/requirements.md) e da latência de entrada de
[NFR-001](../product/requirements.md). O formato binário dos eventos
está em [SPEC-001](SPEC-001-session-protocol.md); a captura multitelas e a transformação da visualização estão em
[SPEC-003](SPEC-003-screen-streaming.md) e [ADR-0008](../architecture/adr/ADR-0008-multi-monitor-capture.md).

## Escopo

**Dentro:**

- Alternância entre modo Trackpad e modo Toque Direto.
- Reconhecimento de gestos no cliente (`:client-core`) e tradução para eventos de baixo nível (`MouseMoveRelative`,
  `MouseMoveAbsolute`, `MouseButton`, `MouseWheel`, `ReleaseAll`).
- Pinça como zoom do vídeo e, com o vídeo ampliado, deslocamento da visualização com dois dedos e acompanhamento
  automático do cursor, nos dois modos de controle e nos dois modos de exibição.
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
- Controles em volta do vídeo, inclusive a área de trackpad, a faixa `"Rolar"` e os botões de clique
  ([SPEC-009](SPEC-009-session-screen.md)).
- Mouse e touchpad ligados ao celular ([SPEC-007](SPEC-007-physical-keyboard-and-mouse.md)).
- Gestos de três ou mais dedos.

## Comportamento

### Natureza do contrato e mecanismos externos

A lógica de reconhecimento de gestos, conversão de coordenadas e rastreamento de estado é própria do projeto e testável
em memória (`:client-core` e `internal/input`). A entrega real se apoia nestes mecanismos do sistema operacional:

| Mecanismo | Situação | Evidência ou onde é confirmado |
|---|---|---|
| `SendInput` (`MOUSEINPUT` com `MOUSEEVENTF_MOVE \| MOUSEEVENTF_ABSOLUTE \| MOUSEEVENTF_VIRTUALDESK`) sob DPI por monitor v2 | Confirmado com dois monitores, também com origem negativa e com escalas diferentes; precisão de até 1 px em cada um | [RES-007](../knowledge/research/RES-007-real-input-on-windows.md#resultados), experimentos E2, E5 e E20 |
| `SendInput` para `MOUSEEVENTF_WHEEL` e `MOUSEEVENTF_HWHEEL` (unidades de `WHEEL_DELTA = 120`) | Confirmado nos dois eixos | RES-007, experimento E4 |
| Limitação de UIPI (janelas elevadas não recebem entrada) e área de trabalho segura | Confirmado: o Windows ignora até a soltura com uma janela elevada em foco; depois da área de trabalho segura, o host solta o que estava apertado | RES-007, experimentos E18 e E19 |
| Zoom e deslocamento aplicados ao conteúdo desenhado na `Surface` (JPEG), com a superfície sempre limitada à área útil; H.264 em `1,0×` | Confirmado no aparelho com JPEG ([ADR-0006](../architecture/adr/ADR-0006-android-client-architecture.md), [SPEC-003](SPEC-003-screen-streaming.md)) | [VAL-001](../quality/validations/VAL-001-mvp-device-validation.md) |
| Reserva da borda da tela contra o gesto de voltar do Android (`systemGestureExclusion`), até 200 dp de altura por borda, de baixo para cima; o limite não vale com a barra de navegação escondida | Limite documentado ([`View.setSystemGestureExclusionRects`](https://developer.android.com/reference/android/view/View)); por borda e de baixo para cima no código do Android 10, 13 e 15 ([DisplayContent](https://github.com/aosp-mirror/platform_frameworks_base/blob/android-13.0.0_r1/services/core/java/com/android/server/wm/DisplayContent.java)). O HyperOS, da Xiaomi, não respeita a reserva | [RES-005](../knowledge/research/RES-005-android-physical-keyboard-and-mouse.md#experimentos), experimento E13; outros celulares, no aparelho (`VAL`) |

### Modo ativo e alternância

- A sessão inicia em modo **Trackpad**, que facilita o apontamento fino na tela do celular antes de qualquer zoom.
- O usuário alterna entre **Trackpad** e **Toque Direto** pelo botão do
  [modo de controle](SPEC-009-session-screen.md#modo-de-controle) da tela de sessão.
- Gestos na área de vídeo só geram eventos de protocolo quando a sessão está em `Active`. Em `Reconnecting` ou `Ended`,
  toques na área de vídeo não geram eventos.
- No modo Toque Direto o dedo aponta para a imagem, então ele só vale sobre um quadro da `StreamConfig` atual. Entre uma
  nova `StreamConfig` (troca de tela, mudança de resolução ou reconexão) e o primeiro quadro dela, o toque não gera
  evento. O que foi calculado sobre a imagem anterior é descartado, exceto a soltura do botão. O mesmo vale para a
  [falha de captura](SPEC-009-session-screen.md#avisos).
- As bordas laterais da tela são reservadas aos gestos da sessão, até o limite do Android, para que um deslize a partir
  da borda não acione o Voltar. Onde a reserva fica, em cada modo de tela, está na
  [SPEC-009](SPEC-009-session-screen.md#trackpad); no modo imersivo não há reserva
  ([SPEC-008](SPEC-008-immersive-mode.md#toque-durante-o-modo)). No Toque Direto, a parte dela que cobre o vídeo cobre
  só a imagem, porque as barras neutras não têm função. Alguns celulares não respeitam a reserva, e ali um deslize que
  começa na borda aciona o [Voltar](SPEC-009-session-screen.md#voltar-do-android).
- Quando o Android toma um toque já iniciado (no gesto de voltar, por exemplo), o cliente não clica e solta o botão
  esquerdo, se ele estiver pressionado.
- Ao alternar de modo durante um arrastar em andamento, o cliente envia `MouseButton(1, 0)` (solta o botão esquerdo)
  antes de concluir a troca, evitando botão preso.
- O zoom do vídeo vale nos dois modos de controle e nos dois modos de exibição da
  [SPEC-003](SPEC-003-screen-streaming.md). Alternar entre Trackpad e Toque Direto **mantém** o zoom e o deslocamento
  atuais; alternar entre composto e monitor individual **reinicia** o zoom para 100% e centraliza o deslocamento,
  porque a geometria muda. O botão `"100%"` redefine o zoom nos dois modos.
- Trocar de tela durante um arrastar encerra o arrastar: o cliente envia `MouseButton(1, 0)` antes de
  `MonitorSelect`, para não manter botão pressionado atravessando uma mudança de `config_id`.

### Regras comuns aos dois modos

- **Clique só em gesto parado:** um gesto que já moveu o cursor, a imagem ou a página nunca termina em clique.
- **Toques entregues com atraso:** com o celular ocupado, o Android entrega vários toques de uma vez. O cliente usa o
  instante e a posição em que cada um foi registrado, então um deslize rápido entregue com atraso continua sendo
  deslize. Quando o próprio cliente se atrasa, o toque longo só pressiona o botão depois de esperar os toques que
  estavam na fila.
- **Um dedo por arrastar:** só o dedo que pressionou o botão arrasta. Os outros não têm efeito enquanto isso, e quando
  ele sai o botão é solto, mesmo que outro dedo continue na tela.
- **Dedo que só encosta na tela:** um segundo dedo que encosta durante um deslize não muda onde o cursor para.
  - **Espera:** nos primeiros 100 ms com dois dedos na tela, só há pinça ou deslize de dois dedos se cada um se afastou
    8 dp de onde encostou. Até a decisão, nada é enviado.
  - **Decisão:** o movimento feito durante a espera vale uma vez só. Se o gesto é dos dois, ele vai para a imagem ou a
    página, e o cursor fica onde estava. Se um dos dedos sai antes da decisão, e só um dos dois deslizou, ele vai para o
    cursor, que para no mesmo lugar em que pararia sem o outro dedo, mesmo que o deslize tenha saído do vídeo. Se um dos
    dois já levava o cursor antes da espera, o dele sempre conta, e o do outro só conta se é o outro que fica. Se nenhum
    levava e os dois deslizaram, só conta o do que fica.
  - **Dedo que sai e volta:** é um dedo novo. Com a palma parada na tela, cada deslize de menos de 100 ms leva o cursor.
  - **Dedo que fica:** se era ele que deslizava, o deslize segue. Se não era, passa a deslizar quando se afasta 8 dp de
    onde encostou; parado, não leva o cursor até ele. Depois de uma pinça ou de um deslize de dois dedos, ele não tem
    efeito até todos saírem.
  - **Clique direito:** se só um dos dois se afastou 8 dp de onde encostou, o gesto era um deslize, e não um toque com
    dois dedos.
  - **Limites aceitos:** uma pinça de menos de 100 ms com um dos dedos parado vale como deslize do outro. Com um dedo
    apoiado por mais de 100 ms, como a palma da mão, o deslize do outro é um gesto dos dois: o cursor espera parado até
    a decisão, que pede de 12 a 20 dp de deslize, e não se move depois dela.
- **Terceiro dedo:** cancela o gesto em andamento, com o movimento que esperava, exceto o arrastar. Nada mais é enviado
  até todos os dedos saírem.
- **Botão do mouse já apertado:** com um dos [botões de clique](SPEC-009-session-screen.md#botões-de-clique) da tela
  apertado, só o deslize de um dedo tem efeito, e ele arrasta. Com o botão de um mouse ligado ao celular apertado, um
  toque novo é ignorado. Um botão apertado em mais de um lugar só é solto quando todos o soltaram.

### Pinça como zoom do vídeo

- A pinça de dois dedos amplia ou reduz o **vídeo exibido** entre `1,0×` e `4,0×`, nos dois modos de controle e nos
  dois modos de exibição, mantendo o ponto focal estável e sem enviar nenhum evento de entrada. A superfície nativa fica
  sempre limitada à área do vídeo e o zoom é aplicado ao conteúdo: no JPEG, ao desenhar o bitmap no canvas; no H.264, o
  vídeo fica em `1,0×`, porque ampliar exigiria crescer a superfície ou trocar por `SurfaceTexture`/`TextureView` (novo
  ADR). Ver [SPEC-003](SPEC-003-screen-streaming.md).
- "100%" é o quadro ajustado à área de vídeo (fit), definido na [SPEC-003](SPEC-003-screen-streaming.md); não é um
  pixel do quadro por pixel da tela do celular.
- A pinça não altera `StreamConfig`, resolução do host, codec ou taxa de quadros. Ela só muda a transformação local
  usada para desenhar o vídeo, o cursor e converter o toque, descrita na seção de conversão de coordenadas.
- **Desambiguação, nos dois modos:** com dois dedos, o gesto é **pinça** quando a variação da distância entre eles é
  ≥ 12 dp e predomina sobre a translação comum; é **deslize** quando o ponto médio entre os dedos se move ≥ 10 dp; e é
  **clique direito** quando nenhum dos dois acontece e os dedos saem em ≤ 300 ms. A decisão vale enquanto os mesmos dois
  dedos estão na tela: uma pinça não vira rolagem, e um deslize não vira pinça. Se um deles sai e volta, a decisão
  recomeça na nova posição, sem salto da imagem. Com um dos dedos parado, a decisão espera 100 ms, e o deslize do outro
  não vira clique direito (**Dedo que só encosta na tela**, acima).
- **Foco da pinça:** é o ponto médio entre os dedos. Se ele cai nas barras neutras, vale o ponto do vídeo mais próximo.
  Na área de trackpad, os dedos não estão sobre a imagem, e o foco é o cursor
  ([SPEC-009](SPEC-009-session-screen.md#trackpad)).
- **Deslizar dois dedos com `zoom > 1,0×`** move a visualização, nos dois modos: o conteúdo acompanha os dedos, dentro
  dos limites do quadro, e nenhum evento é enviado ao host. Com o vídeo ampliado não há gesto de rolagem
  ([ADR-0011](../architecture/adr/ADR-0011-two-finger-pan-when-zoomed.md)).
- **Deslizar dois dedos em 100%** rola a página no modo Trackpad e não tem efeito no modo Toque Direto.
- **Durante a pinça:** nenhum clique, movimento ou rolagem é emitido; o gesto não termina em clique ao levantar os
  dedos. Durante um arrastar, a pinça é ignorada até o botão ser solto, para não misturar transformação de visualização
  com botão pressionado.
- **Imagem sem quadro novo:** quando a visualização muda com o vídeo pausado ou a tela do computador parada, o último
  quadro JPEG é redesenhado com o novo zoom e deslocamento. A seta e o toque continuam sobre o mesmo ponto da imagem.
- **Acompanhamento do cursor, nos dois modos:** com `zoom > 1,0×`, quando o cursor recebido em `CursorPosition` entra na
  margem de borda da área visível (10% da largura e 10% da altura dela), a visualização se desloca na direção da borda
  até o limite do quadro, para manter o cursor visível ([FR-003](../product/requirements.md)). O deslocamento nunca
  expõe área vazia além do quadro. Vale também em 100%, quando o teclado aberto no
  [modo paisagem](SPEC-009-session-screen.md#modo-paisagem) deixa a imagem maior que a área.
- **Mouse ligado ao celular:** a visualização não acompanha o cursor que ele move; quem a desloca é a borda da área
  ([SPEC-007](SPEC-007-physical-keyboard-and-mouse.md#mouse)).
- **Dedo sobre a imagem no Toque Direto:** a visualização não acompanha o cursor enquanto há um dedo na tela, porque
  mover a imagem mudaria o que está embaixo dele. Quando o dedo sai, ela vai até o cursor, a menos que o usuário tenha
  movido ou ampliado a imagem depois do último movimento do cursor.
- **Cursor invisível** (`visible = 0`, por estar em outra tela ou oculto pelo Windows durante a digitação): a
  visualização fica onde está.

### Modo Trackpad

Todo movimento é relativo e não usa a curva de aceleração do ponteiro do Windows
([ADR-0003](../architecture/adr/ADR-0003-input-event-protocol.md)). O gesto pode começar em qualquer ponto da área de
vídeo, inclusive nas barras neutras em volta do quadro, porque a posição do dedo não aponta para um lugar da tela
remota.

| Gesto | Regra de reconhecimento | Eventos enviados |
|---|---|---|
| Deslizar 1 dedo | Movimento de 1 dedo com deslocamento ≥ 8 dp sem toque longo prévio | `MouseMoveRelative(dx, dy)` contínuo, com a sensibilidade abaixo |
| Toque simples | 1 dedo pressionado e solto em < 350 ms com deslocamento < 8 dp | Imediatamente ao soltar: `MouseButton(1, 1)` seguido de `MouseButton(1, 0)` |
| Duplo clique | Dois toques simples consecutivos, com no máximo 300 ms entre soltar o primeiro e encostar o segundo ([FR-003](../product/requirements.md)) | O 1º toque já enviou o primeiro par `MouseButton(1, 1)` + `MouseButton(1, 0)`; o 2º envia o segundo par ao soltar, totalizando 4 eventos |
| Toque com 2 dedos | 2 dedos pressionados e soltos em ≤ 300 ms, com o ponto médio deslocado < 10 dp e variação de distância < 12 dp, sem que só um deles tenha se afastado 8 dp | `MouseButton(2, 1)` seguido de `MouseButton(2, 0)` (clique direito) |
| Deslizar com 2 dedos em 100% | Ponto médio dos 2 dedos deslocado ≥ 10 dp, sem pinça | `MouseWheel(axis, delta)` vertical (`axis = 0`) ou horizontal (`axis = 1`), conforme a direção predominante quando o deslize é reconhecido, mantida até um dos dedos sair |
| Deslizar com 2 dedos com `zoom > 1,0×` | O mesmo movimento, com o vídeo ampliado | Move a visualização; nenhum evento de entrada |
| Pinça com 2 dedos | Variação da distância entre 2 dedos ≥ 12 dp, predominante sobre a translação comum | Ajusta o zoom do vídeo entre `1,0×` e `4,0×`, mantendo o ponto focal; nenhum evento de entrada |
| Toque longo + deslizar (arrastar) | 1 dedo mantido por ≥ 350 ms com deslocamento < 8 dp | Ao atingir 350 ms: `MouseButton(1, 1)`; durante o arrasto: `MouseMoveRelative(dx, dy)`, com a mesma sensibilidade; ao soltar o dedo: `MouseButton(1, 0)` |

- **Por que o clique simples é enviado imediatamente sem aguardar 300 ms:** aguardar 300 ms para distinguir clique
  simples de duplo clique violaria a latência máxima de entrada de 50 ms de
  [NFR-001](../product/requirements.md). Enviando cada par ao soltar o toque, os dois cliques cumprem ≤ 50 ms. Quem
  junta os dois em um duplo clique é o Windows, quando eles chegam dentro do intervalo do sistema (500 ms por padrão,
  documentado); esse intervalo inclui a duração do segundo toque.
- **Direção da rolagem:** o conteúdo acompanha os dedos, nos dois eixos. Deslizar para cima leva o conteúdo para cima
  (`delta` negativo no eixo vertical do Windows); deslizar para a esquerda leva o conteúdo para a esquerda (`delta`
  positivo no eixo horizontal).
- **Escala da rolagem:** cada 15 dp de deslize valem um passo de `120` unidades de `delta` (o `WHEEL_DELTA` do Windows),
  com `|delta| ≤ 1200` por evento ([SPEC-001](SPEC-001-session-protocol.md)); deslocamentos maiores são divididos em
  eventos consecutivos.
- **Sensibilidade:** cada pixel de deslize do dedo vale 1,6 pixel físico do desktop virtual, multiplicado pela largura
  do desktop virtual em relação a 1920 px (fator entre 1 e 3), para que um mesmo deslize continue atravessando a tela
  toda. A [velocidade do cursor](SPEC-010-app-settings.md#velocidade-do-cursor) escolhida nas configurações multiplica
  esse valor. A mesma sensibilidade vale para mover e para arrastar. A fração de pixel de cada passo é acumulada para o
  seguinte, para que um movimento lento não se perca. Os 8 dp que servem para reconhecer o deslize não movem o cursor.

### Modo Toque Direto

O toque aponta diretamente para a coordenada correspondente na tela remota exibida, já com o zoom e o deslocamento
correntes.

| Gesto | Regra de reconhecimento | Comportamento |
|---|---|---|
| Toque simples na área do vídeo | 1 dedo pressionado e solto em < 350 ms e deslocamento < 8 dp, dentro do retângulo útil do vídeo | `MouseMoveAbsolute(config_id, fx, fy)`, `MouseButton(1, 1)`, `MouseButton(1, 0)` |
| Duplo clique | Dois toques simples consecutivos, com no máximo 300 ms entre soltar o primeiro e encostar o segundo, e distância ≤ 24 dp | O 1º toque envia `MouseMoveAbsolute(fx1, fy1)` + clique esquerdo; o 2º reutiliza `(fx1, fy1)` se dentro da tolerância (evita microdeslocamento do dedo) + clique esquerdo |
| Deslizar 1 dedo | Movimento de 1 dedo com deslocamento ≥ 8 dp sem toque longo prévio, dentro do vídeo | `MouseMoveAbsolute(config_id, fx, fy)` contínuo: o cursor acompanha o dedo, sem clique |
| Toque longo + deslizar (arrastar) | 1 dedo mantido por ≥ 350 ms dentro do vídeo com deslocamento < 8 dp, depois arrastado | Ao atingir 350 ms: `MouseMoveAbsolute(config_id, fx, fy)` + `MouseButton(1, 1)`; quando o dedo se afasta 8 dp do lugar em que pressionou: `MouseMoveAbsolute` contínuo; ao soltar: `MouseButton(1, 0)` |
| Toque com 2 dedos | 2 dedos tocados e soltos em ≤ 300 ms, com o ponto médio dentro do vídeo e deslocado < 10 dp, e variação de distância < 12 dp, sem que só um deles tenha se afastado 8 dp | `MouseMoveAbsolute(config_id, fx, fy)` no ponto médio + `MouseButton(2, 1)` + `MouseButton(2, 0)` (clique direito) |
| Pinça com 2 dedos | Variação da distância entre 2 dedos ≥ 12 dp, predominante sobre a translação comum | Ajusta o zoom do vídeo entre `1,0×` e `4,0×`, mantendo o ponto focal; não altera o host nem envia eventos de entrada |
| Deslizar com 2 dedos com `zoom > 1,0×` | Ponto médio dos 2 dedos deslocado ≥ 10 dp, sem pinça | Move a visualização `(panX, panY)` dentro dos limites do quadro; nenhum evento de entrada |

- **Dedo que treme no toque longo:** até 8 dp do lugar em que pressionou, o cursor não se move, e o botão é solto no
  mesmo pixel. Assim um toque longo não arrasta o item por engano.
- **Gesto que começa fora da área útil do vídeo (barras neutras de proporção):** ignorado; nenhum evento é enviado.
- **Arrastar que sai da área útil do vídeo:** o cursor fica no último ponto válido enquanto o dedo está fora. Ao soltar
  o dedo, em qualquer lugar da tela, o cliente envia `MouseButton(1, 0)`.
- **Toque ou toque longo que escorrega para fora do vídeo** (menos de 8 dp): vale o último ponto dentro dele.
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
   - No eixo em que o quadro é maior que a área do vídeo, o deslocamento é limitado para que ele a cubra toda; no
     outro, o quadro fica centralizado ([SPEC-009](SPEC-009-session-screen.md#imagem-na-área-do-vídeo)).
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
     - Injeta como movimento absoluto com `MOUSEEVENTF_VIRTUALDESK`. Em 1920×1080 o erro de quantização é inferior a
       0,02 px.
     - Se o movimento é recusado, o `MouseButton(b, 1)` que vem logo depois é recusado com o mesmo motivo: o cursor não
       chegou ao lugar daquele clique.
   - Para `MouseMoveRelative(dx, dy)`:
     - Valida `|dx| ≤ 2048` e `|dy| ≤ 2048` (senão `InputRejected(out_of_range)`).
     - Lê a posição real do cursor no desktop virtual (`GetCursorInfo`), soma `(dx, dy)` e limita a
       `[virt_x, virt_x + virt_w - 1]` e `[virt_y, virt_y + virt_h - 1]`. Assim o cursor atravessa monitores e nunca
       sai do desktop virtual.
     - Injeta como movimento absoluto normalizado do desktop virtual via `Injector` (evitando a aceleração do ponteiro
       do Windows, conforme [ADR-0003](../architecture/adr/ADR-0003-input-event-protocol.md)). Se a leitura da posição
       falhar, usa a última posição conhecida e registra o diagnóstico, sem inventar coordenada.
   - **Precisão de 5 px:** medida em 1920×1080 a 100% de zoom no modo **monitor individual** de um monitor 1920×1080.
     No composto, um pixel do quadro cobre mais de um pixel físico; o erro é proporcional à escala e é registrado em
     validação separada, sem alterar o critério de FR-003.

### Agrupamento de movimentos e ordem

O cliente junta movimentos que ainda não saíram, para o cursor não refazer um trajeto antigo depois de uma lentidão da
rede ([ADR-0003](../architecture/adr/ADR-0003-input-event-protocol.md)):

- O cliente agrupa movimentos consecutivos pendentes na fila de saída emitindo no máximo **1 evento de movimento a cada
  8 ms (~120 Hz)**:
  - `MouseMoveRelative` consecutivos têm `dx` e `dy` somados (divididos em múltiplos eventos se a soma exceder ±2048);
  - `MouseMoveAbsolute` consecutivos são substituídos pelo mais recente.
- Antes de enviar qualquer outra mensagem, o cliente **descarrega imediatamente** o movimento pendente no agrupador,
  preservando a ordem exata (por exemplo, o movimento chega antes do clique).
- `MouseButton`, `MouseWheel` e `ReleaseAll` **nunca** são agrupados nem descartados.

### Proteção contra botões presos

- O host mantém o conjunto dos botões que a sessão pressionou, entre os cinco do mouse.
- Na queda de conexão, em `Close`, na revogação local ou ao receber `ReleaseAll`, o host envia soltura (`pressed = 0`)
  apenas para os botões marcados como pressionados e os tira do conjunto. A ordem e o que o Windows recusa soltar seguem
  a [SPEC-007](SPEC-007-physical-keyboard-and-mouse.md#no-host).
- Uma soltura (`MouseButton(b, 0)`) de um botão que a sessão não pressionou é confirmada sem chamar o `Injector`:
  sozinha, ela agiria sobre o que estiver embaixo do cursor, como um menu aberto.
- Em queda de conexão durante um arrastar, o cliente cancela o estado de arrastar localmente e não reenvia eventos não
  confirmados ao reconectar ([ADR-0003](../architecture/adr/ADR-0003-input-event-protocol.md)).

### Medição de latência e precisão

- **Latência de entrada (≤ 50 ms, NFR-001):** em modo instrumentado ([SPEC-003](SPEC-003-screen-streaming.md)), o
  cliente registra `t_touch` (relógio monotônico do cliente) ao reconhecer o evento e associa ao `seq` enviado; ao
  receber `InputAck(last_seq, applied_us)` com `last_seq ≥ seq`, calcula `applied_us` convertido para o relógio do
  cliente (deslocamento pelo menor RTT de `Ping`/`Pong`) menos `t_touch`. Limite de ≤ 50 ms aplicado ao percentil 95 em
  sessão de 60 s na rede de NFR-001.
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

- **Dado** uma sessão `Active` em modo Trackpad com o vídeo em 100%
- **Quando** o usuário faz um toque rápido com 2 dedos e em seguida desliza 2 dedos para cima
- **Então** o toque envia `MouseButton(2, 1)` e `MouseButton(2, 0)`, e o deslize envia eventos `MouseWheel(axis = 0)`
  com `delta` negativo e `|delta| ≤ 1200`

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

### Cenário 7 — Mover a imagem ampliada no modo Trackpad

- **Dado** uma sessão `Active` em modo Trackpad com o vídeo em `2,0×`
- **Quando** o usuário desliza 2 dedos para a esquerda
- **Então** a imagem acompanha os dedos e mostra a parte à direita do quadro, até o limite dele, e nenhum evento é
  enviado ao host

### Cenário 8 — Arrastar no Toque Direto e soltar fora do vídeo

- **Dado** uma sessão `Active` em modo Toque Direto com um arrastar em andamento
- **Quando** o dedo sai da área útil do vídeo e é solto na barra neutra
- **Então** o cursor fica no último ponto válido, o cliente envia `MouseButton(1, 0)` e o próximo deslize só move o
  cursor

### Cenário 9 — Cursor some com o vídeo ampliado

- **Dado** uma sessão `Active` com o vídeo em `2,0×`, centrado no meio do quadro
- **Quando** chega `CursorPosition` com `visible = 0`
- **Então** a visualização continua no mesmo lugar

## Critérios de aceite

| ID | Critério | Requisitos | Verificação |
|---|---|---|---|
| AC-1 | No modo Trackpad em 100%, deslizar 1 dedo, toque simples, 2 toques em ≤ 300 ms, toque com 2 dedos, deslizar com 2 dedos e toque longo + deslizar produzem exatamente as sequências de `MouseMoveRelative`, `MouseButton` e `MouseWheel` especificadas. | FR-003, ADR-0003 | Teste de unidade da máquina de gestos em `:client-core` com relógio simulado |
| AC-2 | No modo Trackpad, o primeiro toque simples emite `MouseButton(1, 1)` e `MouseButton(1, 0)` imediatamente ao soltar o dedo, sem atraso de espera de 300 ms. | FR-003, NFR-001 | Teste de unidade em `:client-core` com relógio simulado |
| AC-3 | No modo Toque Direto, a conversão toque → pixel do quadro → pixel da região → coordenada normalizada `0–65535` do desktop virtual tem erro ≤ 1 px em toda a tela 1920×1080 a 100% de zoom, incluindo telas de celular com barras laterais ou superior/inferior, no modo composto e no modo monitor individual. | FR-003, ADR-0003, ADR-0008 | Teste de unidade em `:client-core` e `internal/input` com pontos de referência |
| AC-4 | Toques nas barras neutras fora da área útil do vídeo no modo Toque Direto e toques na área recortada pelo zoom não geram nenhum evento de entrada. | FR-003, ADR-0008 | Teste de unidade em `:client-core` |
| AC-5 | O gesto de pinça altera apenas o zoom do vídeo entre `1,0×` e `4,0×`, preserva o ponto focal dentro dos limites do quadro e não envia eventos de clique ou movimento ao host, nos modos Trackpad e Toque Direto e nos modos composto e monitor individual. | FR-003, ADR-0006, ADR-0008 | Teste de unidade em `:client-core` |
| AC-6 | Com zoom `> 1,0×`, nos dois modos de controle, quando o cursor visível entra na margem de 10% da borda da área visível, a câmera local desloca na direção correspondente sem ultrapassar os limites do quadro; um cursor com `visible = 0` não move a câmera. | FR-003, ADR-0006, ADR-0008 | Teste de unidade em `:client-core` |
| AC-7 | O host converte `MouseMoveRelative` em movimento absoluto limitado ao retângulo do desktop virtual e chama `Injector` em modo absoluto, sem depender da aceleração do ponteiro do Windows; com monitores lado a lado, o cursor atravessa a fronteira sem parar na borda de um monitor. | FR-003, ADR-0003, ADR-0008 | Teste de integração em `internal/server` com `Injector` simulado |
| AC-8 | O agrupador do cliente emite no máximo 1 movimento por 8 ms e descarrega qualquer movimento pendente antes de enviar `MouseButton` ou `MouseWheel`; nenhum `MouseButton` ou `MouseWheel` é descartado. | NFR-001, ADR-0003 | Teste de unidade em `:client-core` com relógio simulado |
| AC-9 | Alternar modo durante um arrastar envia `MouseButton(1, 0)` antes da troca; queda de conexão ou `ReleaseAll` faz o host soltar todos os botões pressionados pela sessão no `Injector` simulado. | FR-003, ADR-0003 | Cliente: teste de unidade em `:client-core`. Host: teste de integração com `Injector` simulado |
| AC-10 | Eventos com `|dx| > 2048`, `|dy| > 2048`, `|delta| > 1200`, coordenada fora do quadro, `button ∉ {1,2,3,4,5}`, `axis ∉ {0,1}` ou `config_id` obsoleto são rejeitados com `InputRejected` sem chamar o `Injector`. | ADR-0003 | Teste de integração em `internal/server` com `Injector` simulado |
| AC-11 | Nenhum teste automatizado desta especificação chama `SendInput` real ou move o cursor real do usuário. | RULE-002, ADR-0005 | Verificação automática em `scripts/verify.sh` e revisão |
| AC-12 | Em 1920×1080 a 100% de zoom no modo monitor individual, na rede de NFR-001: precisão ponta a ponta ≤ 5 px, latência de entrada ≤ 50 ms (percentil 95) e 0% de perda de eventos em sessão estável ≥ 30 s com ≥ 5 eventos/s. | FR-003, NFR-001, ADR-0008 | Validação manual registrada (`VAL`), liberada pelo gate de operação irreversível |
| AC-13 | `SendInput` absoluto com `MOUSEEVENTF_VIRTUALDESK` sob DPI por monitor e desktop virtual com origem negativa, soltura de botões presos após queda e fluidez da pinça no `SurfaceView` funcionam no Windows e no aparelho do mantenedor, nos dois modos de exibição. | FR-003, ADR-0003, ADR-0006, ADR-0008 | Validação manual registrada (`VAL`), pelo gate |
| AC-14 | Nos dois modos, a pinça (variação de distância ≥ 12 dp predominante) não emite `MouseWheel`, clique direito nem movimento. Um deslize paralelo de 2 dedos emite `MouseWheel` só no modo Trackpad em 100%; com `zoom > 1,0×`, ele move a visualização nos dois modos sem enviar eventos. Um gesto que já moveu o cursor, a imagem ou a página não termina em clique. | FR-003, ADR-0008, ADR-0011 | Teste de unidade da máquina de gestos em `:client-core` com relógio simulado |
| AC-15 | Com um arrastar em andamento, uma pinça é ignorada e nenhum evento de transformação é aplicado até o botão ser solto; trocar de modo ou de tela durante o arrastar envia `MouseButton(1, 0)` antes da mudança. | FR-003, ADR-0008 | Teste de unidade em `:client-core` |
| AC-16 | Alternar entre Trackpad e Toque Direto mantém o zoom e o deslocamento atuais; alternar entre composto e monitor individual redefine o zoom para 100% e centraliza o deslocamento, e o botão "100%" redefine o zoom nos dois modos. | FR-003, ADR-0008 | Teste de unidade em `:client-core` |
| AC-17 | Para geometrias de referência com origem negativa e monitores de tamanhos diferentes, a conversão pixel do quadro → normalizado `0–65535` do desktop virtual e a conversão da posição do cursor no desktop virtual → posição no quadro são exatas (< 1 px) em ambos os modos de exibição. | FR-003, ADR-0003, ADR-0008 | Teste de unidade de `internal/input`, `internal/video` e `:client-core` com geometrias de referência |
| AC-18 | No modo Toque Direto, um arrastar que termina com o dedo fora da área útil do vídeo envia `MouseButton(1, 0)`, com o cursor no último ponto válido; um toque ou toque longo que escorrega para fora também age no último ponto válido. | FR-003 | Teste de unidade em `:client-core` |
| AC-19 | No modo Trackpad, mover e arrastar aplicam a mesma sensibilidade, a soma dos movimentos enviados difere do deslize escalado em menos de 1 px por eixo, por mais lento que ele seja (ao mover, sem os 8 dp que servem para reconhecer o deslize), e cada evento respeita `|dx|, |dy| ≤ 2048`. | FR-003 | Teste de unidade em `:client-core` |
| AC-20 | Um dedo mantido por 350 ms com deslocamento < 8 dp inicia o arrastar mesmo quando chega um movimento no limite do prazo. | FR-003 | Teste de unidade em `:client-core` com tempos simulados |
| AC-21 | No modo Trackpad, um gesto iniciado nas barras neutras move o cursor e clica; no modo Toque Direto, ele não gera evento. | FR-003 | Teste de unidade em `:client-core` |
| AC-22 | A rolagem acompanha os dedos nos dois eixos, com um passo de 120 unidades a cada 15 dp, em qualquer densidade de tela. | FR-003 | Teste de unidade em `:client-core` |
| AC-23 | No modo Toque Direto, os dois toques de um duplo clique usam o mesmo pixel do quadro, mesmo que a imagem ampliada se mova entre eles. O prazo de 300 ms vai do fim do primeiro toque ao começo do segundo. | FR-003 | Teste de unidade em `:client-core` |
| AC-24 | No modo Toque Direto, um toque longo com o dedo tremendo < 8 dp pressiona e solta no mesmo pixel; a partir de 8 dp, o item acompanha o dedo. A imagem ampliada não se move sozinha com um dedo sobre ela e vai até o cursor quando ele sai, salvo se o usuário a moveu ou ampliou. | FR-003 | Teste de unidade em `:client-core` |
| AC-25 | Um deslize entregue com atraso, com várias posições em um só evento, não pressiona o botão; um toque longo cujo temporizador atrasa espera os toques da fila antes de pressionar. | FR-003 | Teste de unidade em `:client-core` com tempos simulados |
| AC-26 | No modo Toque Direto, o toque só vale sobre um quadro da `StreamConfig` atual. No host, o botão pressionado logo depois de um `MouseMoveAbsolute` recusado é recusado com o mesmo motivo, e a soltura de um botão que a sessão não pressionou não chama o `Injector`. | FR-003, ADR-0003 | Cliente: teste de unidade em `:client-core`. Host: teste de integração com `Injector` simulado |
| AC-27 | Com o vídeo pausado ou a tela do computador parada, mudar o zoom ou mover a imagem redesenha o último quadro JPEG: a seta e o toque continuam sobre o mesmo ponto da imagem. | FR-003 | Validação no aparelho (`VAL`) |
| AC-28 | Botões e rolagem vertical e horizontal usam os códigos que o Windows documenta para `MOUSEINPUT`. | FR-003, ADR-0003 | Teste de unidade em `internal/input`; efeito no Windows por validação manual (`VAL`), pelo gate |
| AC-29 | Nos dois modos, um dedo parado que encosta na tela por menos de 100 ms durante um deslize não gera clique direito nem muda onde o cursor para, por mais curto que seja o deslize, saia primeiro quem sair e mesmo que o deslize saia do vídeo; um dedo parado que continua na tela depois do que deslizava não move o cursor nem clica. Dois dedos que se movem juntos agem na hora, e o cursor fica onde estava; quando só um se move, a pinça ou o deslize de dois dedos começa aos 100 ms. O movimento que um só dedo faz na espera não conta duas vezes e só se perde quando um terceiro dedo cancela o gesto ou quando esse dedo sai e o outro já levava o cursor. Com um dedo apoiado que não deslizou, cada novo deslize de menos de 100 ms move o cursor como moveria sozinho. Dois dedos parados que saem um depois do outro em ≤ 300 ms geram o clique direito. | FR-003 | Teste de unidade em `:client-core` com tempos simulados |

## Casos-limite

- **Toque simples em `1920×1080` com `frame_w < desktop_w`** (monitor maior que 1080p, ex. 2560×1440 reduzido para
  1920×1080): a escala no host preserva a proporção com arredondamento ao centro do pixel (`+ 0.5`); o requisito de
  5 px é medido especificamente em 1920×1080 a 100% de zoom ([FR-003](../product/requirements.md)).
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
- **Intervalo de duplo clique do Windows menor que o padrão:** dois toques calmos podem virar dois cliques simples,
  porque o Windows conta o tempo entre os dois cliques, e o segundo só sai ao soltar o toque.
- **Rotação do celular durante zoom > 1,0×:** o cliente recalcula `(vx, vy, vw, vh)` e ajusta `(panX, panY)` para não
  expor área vazia fora do quadro.
- **App enviado para segundo plano durante um arrastar:** o cliente solta o botão antes de pausar/desativar a entrada.
- **Segundo dedo que toca a tela no fim de um deslize, ou dedo que volta logo depois de uma pinça:** nenhum clique.

## Erros

| Situação | O usuário vê | Estado |
|---|---|---|
| Janela elevada no Windows (UIPI) não responde a cliques | Nada automático (o Windows descarta silenciosamente); documentação/ajuda explica a limitação | Sessão permanece `Active`; nenhuma alteração indevida no Windows |
| Tela protegida (UAC, bloqueio) ativa | Aviso de tela protegida de [SPEC-003](SPEC-003-screen-streaming.md) | Sessão permanece `Active`; o Windows não aplica a entrada |
| `InputRejected(stale_config)` após troca de resolução | Nada (recuperação transparente no próximo evento com o novo `config_id`) | Sessão permanece `Active` |
| `InputRejected(out_of_range)` | Nada para o usuário (log de diagnóstico sem dados pessoais) | Evento descartado no host; sessão permanece `Active` |
| Sessão em `Reconnecting` | Controles esmaecidos e sem ação, menos o de encerrar ([SPEC-009](SPEC-009-session-screen.md#fora-de-active)) | Nenhum evento enviado; arrastar em andamento cancelado |

## Interface

- **Aprovação:** aprovado pelo mantenedor em 2026-12-24, com a tela da sessão ([SPEC-009](SPEC-009-session-screen.md)).
- **Referência externa:** documento do OpenPencil do mantenedor, página "App Android".
- **Controles:** o botão do modo de controle, o seletor de telas e o `"100%"` estão na SPEC-009. O `"100%"` aparece com
  `zoom > 1,0×`, nos dois modos de controle, e nenhum deles aparece no modo imersivo.

Retorno visual sobre a área do vídeo:

- **Troca de modo:** aviso discreto no topo por 1,5 s: `"Modo Trackpad"` ou `"Modo Toque direto"`.
- **Zoom por pinça:** o nível atual (`"150%"`) aparece no topo por 1 s ao final do gesto, sem bloquear a área de toque;
  a pinça não desloca o cursor remoto.
- **Arrastar ativo:** anel visível ao redor da seta desenhada pelo cliente (não depende só de cor) enquanto um dedo
  segura o botão esquerdo. O arrastar que começa com um toque longo tem também um retorno tátil curto.
- **Vídeo pausado:** o modo Trackpad continua operando normalmente; no modo Toque Direto, o primeiro toque mostra
  `"Vídeo pausado: a imagem pode estar desatualizada."` ([SPEC-009](SPEC-009-session-screen.md#avisos)).
- **Acessibilidade:** nenhuma indicação depende apenas de cor. Os nomes dos controles estão na SPEC-009.

## Histórico

- 2026-12-11 — Pinça como zoom do vídeo, Conversão de coordenadas, Casos-limite — zoom nos dois modos e várias telas
- 2026-12-12 — Pinça como zoom do vídeo — zoom aplicado ao conteúdo; vídeo ampliado deixa de cobrir a barra
- 2026-12-23 — Pinça como zoom do vídeo, Modo Trackpad, AC-14 — com zoom, dois dedos movem a imagem nos dois modos
- 2026-12-23 — Modo Trackpad, AC-19 a AC-22 — uma só sensibilidade, sem perda no movimento lento; rolagem segue o dedo
- 2026-12-23 — Modo Toque Direto, AC-6, AC-18 — soltar fora do vídeo libera o botão; cursor invisível não move a imagem
- 2026-12-23 — Modo ativo, Interface — regras em uso confirmadas
- 2026-12-23 — Modo Trackpad — duplo clique sem limite de distância, porque o cursor não muda de lugar
- 2026-12-23 — Modo Toque Direto — deslizar um dedo move o cursor sem clicar
- 2026-12-23 — Pinça como zoom do vídeo — margem de 10% por eixo; foco nas barras usa o ponto mais próximo do vídeo
- 2026-12-23 — Modo ativo, Pinça, AC-14, AC-18 — toque tomado pelo Android e gesto que já moveu algo não clicam
- 2026-12-23 — Regras comuns, Toque Direto, AC-23 a AC-25 — a imagem não anda sob o dedo; toque atrasado não arrasta
- 2026-12-23 — Modo ativo, Botões presos, AC-26 — clique não cai em outro lugar quando a imagem ou o movimento é antigo
- 2026-12-23 — Pinça como zoom do vídeo, AC-27, AC-28 — zoom redesenha a imagem parada; rolagem horizontal corrigida
- 2026-12-23 — Modo Trackpad, Modo Toque Direto — clique de dois dedos em até 300 ms, medido pelo ponto médio
- 2026-12-23 — Modo Trackpad, Toque Direto, AC-19, AC-23 — prazo do duplo clique vai do fim de um toque ao outro
- 2026-12-23 — Regras comuns, AC-29 — dedo que só encosta na tela não interrompe o deslize nem vira clique direito
- 2026-12-24 — Regras comuns, Pinça, AC-29 — espera de 100 ms com um dedo parado; deslize de um só dedo nunca clica
- 2026-12-24 — Mecanismos, Modo ativo — celulares que não respeitam a reserva das bordas
- 2026-12-24 — Modo ativo, Regras comuns, Pinça, Verificações, Erros, Interface — controles passam à SPEC-009
- 2026-12-24 — Agrupamento de movimentos — o movimento pendente sai antes de qualquer outra mensagem
- 2026-12-26 — Mecanismos — o que a conferência com entrada real confirmou no Windows
