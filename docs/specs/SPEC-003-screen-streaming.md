---
id: SPEC-003
title: Transmissão e visualização da tela
status: In Review
created: 2026-12-09
updated: 2026-12-09
related: [FR-002, FR-003, NFR-001, RULE-002, ADR-0001, ADR-0002, ADR-0003, ADR-0005, ADR-0006, SPEC-001, SPEC-004, SPEC-005, SPEC-006]
superseded_by:
---

# SPEC-003 — Transmissão e visualização da tela

## Resumo

Descreve como a tela do Windows chega ao celular durante uma sessão: captura, resolução enviada, ritmo de quadros,
descarte, codecs, posição do cursor, exibição no cliente, pausa da visualização, tela protegida do Windows e como a
latência e a taxa de quadros de [NFR-001](../product/requirements/NFR-001-interactivity-latency-and-responsiveness.md)
são medidas. As mensagens estão em [SPEC-001](SPEC-001-session-protocol.md).

## Escopo

**Dentro:**

- Captura do monitor principal, resolução e proporção.
- Codec JPEG (sempre disponível) e H.264 via `ffmpeg` (somente depois de confirmado).
- Ritmo de 30 fps, mínimo de 20 fps, descarte antes de codificar, repetição em tela estática.
- Posição do cursor e desenho no cliente.
- Exibição no `SurfaceView`, quadro mais recente, sem buffer.
- Pausa e retomada da visualização.
- Estado de tela protegida (bloqueio, UAC).
- Condições de medição de latência de vídeo e de fps.

**Fora:**

- Zoom e deslocamento da visualização (ver [SPEC-004](SPEC-004-touch-cursor-control.md)).
- Áudio, múltiplos monitores e forma real do cursor (fora do escopo do MVP).
- Media Foundation (evolução por novo ADR).

## Comportamento

### Captura

- O host captura o **monitor principal**, em pixels físicos (processo DPI-aware por monitor v2), pela porta `Capturer`
  ([ADR-0002](../architecture/adr/ADR-0002-video-pipeline.md), [ADR-0005](../architecture/adr/ADR-0005-host-boundaries-and-packages.md)).
- Implementação principal: DXGI Desktop Duplication. Alternativa: GDI `BitBlt`, usada quando a duplicação não pode ser
  criada. **Nenhuma das duas está confirmada**; até a pesquisa registrada, o adaptador é implementado e verificado só
  por validação manual liberada pelo gate.
- Perda da duplicação (troca de modo, tela protegida): o host tenta recriá-la a cada 1 s (**proposto**), no máximo
  enquanto a sessão durar, sem laço sem espera; enquanto não recria, envia `VideoState(3)` se a causa for tela
  protegida, ou mantém o último quadro.

### Resolução e proporção

- Resolução do desktop capturado `desktop_w × desktop_h` = resolução nativa do monitor principal.
- Resolução enviada `frame_w × frame_h`:
  - igual à capturada quando `desktop_w ≤ 1920` e `desktop_h ≤ 1080`;
  - caso contrário, reduzida pelo fator `min(1920 / desktop_w, 1080 / desktop_h)`, arredondando para o número par mais
    próximo (mínimo 2, sem ultrapassar 1920×1080), preservando a proporção com erro máximo de 1 px em cada eixo.
- Monitor menor que 1280×720: transmitido na resolução nativa; o cliente mostra o aviso de resolução abaixo do mínimo
  suportado (ver Erros). [FR-002](../product/requirements/FR-002-screen-transmission-and-visualization.md) exige suporte
  a partir de 1280×720; abaixo disso o comportamento não é garantido.
- Toda mudança de resolução do monitor gera novo `StreamConfig` com `config_id` novo, seguido de quadro-chave.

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

- O host envia `CursorPosition` em pixels do quadro sempre que a posição muda, no máximo uma vez por 8 ms
  (**proposto**, ~120 Hz), e com `visible = 0` quando o cursor está oculto pelo Windows ou fora do monitor capturado.
- O cliente desenha uma seta padrão sobre o vídeo na posição recebida, independentemente da chegada de quadros. A
  forma real do cursor fica fora do MVP.

### Exibição no cliente

- H.264: `MediaCodec` decodificando direto para a `Surface` de um `SurfaceView`, com `KEY_LOW_LATENCY` quando o
  decodificador oferecer (API 30+), cada quadro de saída liberado imediatamente.
- JPEG: decodificado fora da thread da interface e desenhado no mesmo `SurfaceView`.
- O cliente exibe sempre o quadro mais recente; se chegar um quadro enquanto outro JPEG ainda está sendo decodificado, o
  mais antigo não exibido é descartado. Não há buffer de reprodução.
- O vídeo é ajustado à área disponível **preservando a proporção** (barras laterais ou superior/inferior quando a
  proporção da tela do celular for diferente).
- Erro de decodificação: o cliente envia `KeyframeRequest` e mantém o último quadro exibido até o próximo quadro-chave.
- Rede e decodificação nunca na thread da interface ([ADR-0006](../architecture/adr/ADR-0006-android-client-architecture.md)).

### Pausar e retomar a visualização

[FR-002](../product/requirements/FR-002-screen-transmission-and-visualization.md) pede que o usuário possa iniciar e
interromper a visualização. **Interpretação proposta, aguardando confirmação do mantenedor:** iniciar a visualização é
iniciar a sessão; interromper é pausar o vídeo sem encerrar a sessão.

- "Pausar vídeo" envia `VideoPause`; o host para de capturar e codificar, responde `VideoState(2)` e continua enviando
  `CursorPosition`, aplicando entrada e mantendo o heartbeat.
- "Retomar vídeo" envia `VideoResume`; o host responde `VideoState(1)` e envia quadro-chave.
- Enquanto pausado, o cliente mostra o último quadro esmaecido e o selo de pausa.

### Tela protegida

- Quando a área de trabalho segura (UAC, tela de bloqueio, Ctrl+Alt+Del) está ativa, ela não é capturada nem recebe
  entrada ([ADR-0002](../architecture/adr/ADR-0002-video-pipeline.md), [ADR-0003](../architecture/adr/ADR-0003-input-event-protocol.md)).
- O host envia `VideoState(3)` ao detectar que a captura ficou indisponível por esse motivo, e `VideoState(1)` com
  quadro-chave quando volta. **O mecanismo de detecção no host está pendente de pesquisa**; até lá, o host envia
  `VideoState(3)` quando a captura falha por acesso negado (documentado para Desktop Duplication).

### Medição de NFR-001

Pendência de [ADR-0002](../architecture/adr/ADR-0002-video-pipeline.md): condição de medição de ≥ 20 fps. **Condição
proposta, aguardando aprovação do mantenedor:**

| Métrica | Como é medida |
|---|---|
| Taxa de quadros | Quadros **exibidos** pelo cliente por segundo, média em janela de 60 s, com o monitor do host em 1920×1080 a 60 Hz exibindo conteúdo que muda em todo quadro (vídeo ou animação em tela cheia), na rede de NFR-001. Quadros repetidos de tela estática não entram nesta medição. |
| Latência de vídeo | Para cada quadro exibido: instante de exibição no cliente − `capture_us`, convertido para o relógio do cliente pelo deslocamento estimado com `Ping`/`Pong` (menor RTT da janela). Resultado: percentil 95 em janela de 60 s, na mesma condição. Limite de NFR-001 aplicado ao percentil 95 (**proposto**; NFR-001 não fixa a estatística). |

- O cliente tem um **modo instrumentado**, ativado por opção de desenvolvedor, que registra por quadro `capture_us`,
  instante de recebimento, de decodificação e de exibição, e calcula as métricas. Fora desse modo nada é registrado.
- A medição de NFR-001 é feita por validação registrada (`VAL`), com cada caminho de codec disponível.

## Cenários

### Cenário 1 — Monitor 1920×1080

- **Dado** o monitor principal em 1920×1080
- **Quando** a sessão começa
- **Então** o host envia `StreamConfig` com `frame` e `desktop` iguais a 1920×1080, `target_fps = 30`, e o primeiro
  `VideoFrame` tem `keyframe = 1`

### Cenário 2 — Monitor 2560×1440

- **Dado** o monitor principal em 2560×1440
- **Quando** a sessão começa
- **Então** `StreamConfig` informa `desktop` 2560×1440 e `frame` 1920×1080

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

## Critérios de aceite

| ID | Critério | Requisitos | Verificação |
|---|---|---|---|
| AC-1 | Para desktops de referência (1280×720, 1366×768, 1920×1080, 2560×1440, 3840×2160, 3440×1440), a resolução enviada segue a regra de redução, com ambos os lados ≤ 1920×1080, números pares e proporção preservada com erro ≤ 1 px por eixo. | FR-002, ADR-0002 | Teste de unidade do `video` |
| AC-2 | Com relógio simulado, o pipeline solicita captura a 30 fps; com um quadro pendente, o quadro capturado não é passado ao `Encoder`; nenhum quadro codificado é descartado. | FR-002, NFR-001, ADR-0001, ADR-0002 | Teste de unidade com `Capturer`, `Encoder` e fila simulados |
| AC-3 | Com `Capturer` simulado que não reporta mudanças, o host continua enviando quadros a 30 fps. | FR-002, ADR-0002 | Teste de unidade com relógio simulado |
| AC-4 | O primeiro `VideoFrame` de um fluxo, o seguinte a um `KeyframeRequest` e o seguinte a um novo `StreamConfig` têm `keyframe = 1`. | FR-002, ADR-0002 | Teste de integração |
| AC-5 | Sem confirmação registrada do caminho `ffmpeg` (configuração desligada por padrão), o host não oferece H.264 e não cria processo externo. | ADR-0002 | Teste de unidade da composição com executor de processo simulado |
| AC-6 | `CursorPosition` é emitido a cada mudança de posição, no máximo um a cada 8 ms, com `visible = 0` quando o cursor está oculto ou fora do monitor. | FR-002, FR-003, ADR-0002 | Teste de unidade com fonte de cursor simulada |
| AC-7 | O cliente ajusta o quadro à área de exibição preservando a proporção, para combinações de referência de quadro e tela. | FR-002, ADR-0006 | Teste de unidade da geometria em `:client-core` |
| AC-8 | No cliente, com quadros chegando mais rápido do que a decodificação, só o mais recente é exibido e a fila nunca passa de um quadro aguardando. | NFR-001, ADR-0002, ADR-0006 | Teste de `:client-core` com decodificador simulado |
| AC-9 | Após erro de decodificação, o cliente envia `KeyframeRequest` uma vez e mantém o último quadro exibido. | FR-002, ADR-0002, ADR-0006 | Teste de `:client-core` |
| AC-10 | `VideoPause` faz o host parar de chamar o `Capturer` e responder `VideoState(2)`, mantendo `CursorPosition`, entrada e heartbeat; `VideoResume` volta a capturar e envia quadro-chave. | FR-002 | Teste de integração |
| AC-11 | Com o `Capturer` simulado sinalizando acesso negado, o host envia `VideoState(3)` e tenta recriar a captura a cada 1 s; ao recuperar, envia `VideoState(1)` e quadro-chave. | FR-002, ADR-0002 | Teste com relógio simulado |
| AC-12 | O modo instrumentado calcula fps e percentil 95 de latência a partir de registros de referência, usando o deslocamento de relógio do menor RTT. | NFR-001, ADR-0002 | Teste de unidade com registros de referência |
| AC-13 | Em 1920×1080 a 60 Hz com conteúdo em movimento, na rede de NFR-001: ≥ 20 fps exibidos e latência de vídeo ≤ 100 ms (percentil 95), para cada codec disponível. | FR-002, NFR-001 | Validação registrada (`VAL`) |
| AC-14 | Texto de 12 pt é legível no cliente com o Windows em escala de 100% e o cliente sem zoom local (ver pendência de interpretação), para cada codec disponível. | FR-002 | Validação registrada (`VAL`) |
| AC-15 | Captura DXGI, alternativa GDI e recuperação após perda funcionam no Windows e na GPU do mantenedor. | FR-002, ADR-0002 | Pesquisa (`RES`) e validação (`VAL`), pelo gate |
| AC-16 | Nenhum teste automatizado desta especificação captura a tela real do usuário, abre rede real, executa `ffmpeg` externo real ou chama o `Injector` real. | RULE-002, ADR-0005 | Verificação automática de dependências de teste em `scripts/verify.sh` e revisão |

## Casos-limite

- Mudança de resolução durante a sessão: novo `StreamConfig`; eventos `MouseMoveAbsolute` com o `config_id` antigo são
  rejeitados com `stale_config` ([SPEC-001](SPEC-001-session-protocol.md)).
- Monitor em orientação retrato (por exemplo, 1080×1920): a regra de redução vale igual; como a altura passa de 1080, o
  fator é 0,5625 e o quadro enviado é 608×1080. **Observação:** em retrato, a resolução enviada fica abaixo de 1280×720
  por causa do limite de 1920×1080; o mantenedor deve confirmar se o limite vale por eixo ou por orientação
  (pendência).
- Celular girado durante a sessão: o cliente refaz o ajuste de proporção sem pedir quadro-chave.
- App do cliente vai para segundo plano: o decodificador e a `Surface` são liberados; ao voltar, o cliente recria o
  decodificador e envia `KeyframeRequest`. O que acontece com a sessão em segundo plano é pendência de
  [SPEC-006](SPEC-006-session-termination.md).
- Codificação mais lenta que 33 ms: o descarte antes de codificar mantém a latência estável; a taxa entregue cai e é
  observada na validação.

## Erros

| Situação | O usuário vê | Estado |
|---|---|---|
| Duplicação DXGI não pode ser criada | Nada novo; host usa GDI e informa no terminal "Captura em modo compatível (mais lento)." | Sessão continua |
| Nem DXGI nem GDI funcionam | Cliente: "Não foi possível capturar a tela do computador." Host: mensagem com o erro | Sessão continua sem vídeo; usuário pode encerrar |
| Tela protegida | Aviso de tela protegida sobre o último quadro | Entrada continua sendo enviada, mas o Windows não a aplica na área segura; documentado, a validar |
| Erro de decodificação | Nada, se o quadro-chave chegar em até 1 s; depois disso, "Recuperando vídeo…" sobre o último quadro | Sessão ativa |
| Monitor abaixo de 1280×720 | Selo de aviso com dica "A tela do computador está abaixo de 1280×720; a imagem pode ficar pouco nítida." | Sessão ativa |
| `ffmpeg` encontrado mas falha durante a sessão | Host volta a JPEG, envia novo `StreamConfig`; terminal informa | Sessão ativa com JPEG |

## Interface

> **Proposta aguardando aprovação do mantenedor.** Este design não vale até a aprovação ser registrada aqui, com data,
> pelo mantenedor.

**Tela de sessão** (`Active`): o vídeo ocupa toda a área útil, com barras neutras nas sobras de proporção. Uma barra de
ferramentas compacta, recolhível, no topo, com (da esquerda para a direita):

| Controle | Ícone e rótulo para leitor de tela | Ação |
|---|---|---|
| Modo de controle | "Trackpad" / "Toque direto" (alternância) | [SPEC-004](SPEC-004-touch-cursor-control.md) |
| Teclado | Ícone de teclado, "Mostrar teclado" | [SPEC-005](SPEC-005-virtual-keyboard.md) |
| Vídeo | Ícone pausa/play, "Pausar vídeo" / "Retomar vídeo" | Pausa e retomada |
| Encerrar | Ícone de sair, "Encerrar sessão" | [SPEC-006](SPEC-006-session-termination.md) |

Estados da área de vídeo:

| Estado | Apresentação |
|---|---|
| Carregando (antes do primeiro quadro) | Fundo neutro com indicador de progresso e "Recebendo a tela do computador…" |
| Transmitindo | Vídeo e cursor |
| Pausado | Último quadro esmaecido; selo de pausa com dica "Vídeo pausado. O controle continua ativo."; botão "Retomar vídeo" no centro |
| Tela protegida | Último quadro esmaecido; ícone de aviso e "O Windows está mostrando uma tela protegida (bloqueio ou permissão de administrador). Ela não pode ser vista nem controlada pelo celular." |
| Recuperando | Último quadro; texto discreto "Recuperando vídeo…" |
| Sem captura | Fundo neutro; "Não foi possível capturar a tela do computador." e ação "Encerrar sessão" |

A barra recolhida deixa uma alça pequena no topo para reabrir. O cursor é uma seta preta com contorno branco, desenhada
sobre o vídeo.

## Pendências

| Pendência | Origem | Encaminhamento |
|---|---|---|
| Condição de medição de ≥ 20 fps e estatística da latência (proposta acima) | [ADR-0002](../architecture/adr/ADR-0002-video-pipeline.md), NFR-001 | Aprovação do mantenedor |
| Qualidade do JPEG e bitrate do H.264; legibilidade de 12 pt com cada codec | ADR-0002, FR-002 | Pesquisa (`RES`) antes de fixar valores nesta SPEC |
| Interpretação de "12 pt a 100% de zoom" (proposta: escala do Windows 100% e cliente sem zoom local; em tela de celular, 12 pt de 1920×1080 pode ficar pequeno demais sem zoom) | FR-002 | Escalada ao mantenedor |
| Interpretação de "iniciar e interromper a visualização" como pausa do vídeo | FR-002 | Confirmação do mantenedor |
| Desempenho de GDI e de `image/jpeg` em 1080p; se JPEG não atingir 20 fps, reduzir a resolução enviada ou exigir H.264 (novo ADR) | ADR-0002 | Pesquisa (`RES`) |
| Disponibilidade e parâmetros do `ffmpeg` | ADR-0002 | Pesquisa (`RES`) pelo gate |
| Detecção da tela protegida no host | ADR-0002 | Pesquisa (`RES`) |
| Latência do `MediaCodec` e `KEY_LOW_LATENCY` no aparelho do mantenedor | ADR-0002, ADR-0006 | Pesquisa (`RES`) |
| Monitor em retrato: limite de 1920×1080 por eixo ou por área | FR-002, ADR-0002 | Escalada ao mantenedor |
| Repetição de quadro com H.264 em tela estática: confirmar o custo de banda | ADR-0002 | Pesquisa (`RES`) |
