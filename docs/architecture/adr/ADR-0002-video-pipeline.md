---
id: ADR-0002
title: Pipeline de vídeo do host ao cliente
status: Proposed
created: 2026-12-09
updated: 2026-12-09
related: [FR-002, FR-003, NFR-001, ADR-0001, ADR-0003, ADR-0005, ADR-0006]
superseded_by:
---

# ADR-0002 — Pipeline de vídeo do host ao cliente

## Contexto

[FR-002](../../product/requirements/FR-002-screen-transmission-and-visualization.md) exige transmissão contínua da
tela, ≥ 20 fps, proporção preservada, 1280×720 no mínimo e 1920×1080 recomendado, com texto de 12 pt legível a 100%
de zoom. [NFR-001](../../product/requirements/NFR-001-interactivity-latency-and-responsiveness.md) limita a latência
captura → exibição a 100 ms em 1920×1080 a 60 Hz, na LAN descrita.
[FR-003](../../product/requirements/FR-003-touch-cursor-control.md) exige erro máximo de 5 px entre o ponto tocado e o
pixel clicado, medido em 1920×1080, o que depende de o cliente conhecer a geometria exata do quadro.

Restrições:

- Host Go `windows/amd64` com `CGO_ENABLED=0`: chamadas ao Windows só por `syscall`/`golang.org/x/sys/windows`,
  incluindo chamadas COM por tabela de métodos.
- `ffmpeg` é opcional no host (visão e perfil do projeto); o produto não pode depender dele para funcionar.
- No cliente, a decodificação deve usar recursos do Android (`MediaCodec`) e nunca bloquear a thread da interface.
- Nada do que segue foi confirmado no ambiente do mantenedor. As afirmações sobre APIs abaixo são **documentadas**
  (documentação oficial da Microsoft, do Android ou do FFmpeg), não confirmadas.

Orçamento de latência proposto, como meta a verificar (não é medição): captura ≤ 10 ms, codificação ≤ 20 ms, envio
na LAN ≤ 10 ms, decodificação ≤ 20 ms, apresentação ≤ 17 ms (um vsync a 60 Hz), total ≈ 77 ms, com margem para
os 100 ms.

## Problema

Como capturar, codificar, transportar, decodificar e exibir a tela do Windows no Android cumprindo NFR-001 e FR-002,
sem CGO no host e sem depender de `ffmpeg`?

## Alternativas consideradas

### Captura

#### C1. DXGI Desktop Duplication (`IDXGIOutputDuplication`)

- Vantagens: documentada pela Microsoft como a API de captura de desktop desde o Windows 8; entrega somente quando a
  tela muda, com regiões alteradas; textura na GPU, baixo custo de CPU; posição e forma do cursor vêm separadas.
- Desvantagens: COM/Direct3D 11 chamado por tabela de métodos sem CGO (código inseguro, isolado no adaptador); a
  duplicação é perdida em trocas de modo, tela de bloqueio ou área de trabalho segura (UAC) e precisa ser recriada;
  não captura a área de trabalho segura.

#### C2. GDI (`BitBlt` da tela para um DIB)

- Vantagens: disponível em qualquer Windows; chamadas simples via `user32`/`gdi32` sem COM.
- Desvantagens: cópia completa a cada quadro, custo de CPU maior; desempenho em 1080p a 20–30 fps não foi medido
  neste projeto; não inclui o cursor.

#### C3. Windows.Graphics.Capture (WinRT)

- Vantagens: API moderna, captura de janela ou monitor.
- Desvantagens: WinRT sem CGO é ainda mais trabalhoso que COM; pode exibir borda amarela de captura dependendo da
  versão do Windows (documentado); sem ganho para captura de monitor inteiro frente a C1.

### Codificação no host

#### E1. H.264 via processo `ffmpeg` externo (quando instalado)

Quadros brutos BGRA pelo `stdin`, H.264 Annex B pelo `stdout`, com parâmetros de baixa latência (sem quadros B,
GOP longo com quadro-chave sob demanda, sem lookahead).

- Vantagens: codificação madura, bitrate baixo (alguns Mbit/s em 1080p), acesso a codificadores de hardware que o
  `ffmpeg` do usuário oferecer; sem CGO; o host não distribui o `ffmpeg`, só o executa se existir.
- Desvantagens: processo externo com parâmetros ainda não confirmados (pela [política de segurança](../../governance/safety.md),
  só pode ser usado após experimento registrado); cópia de ~8 MB por quadro 1080p pelo pipe; latência interna do
  codificador depende da construção do `ffmpeg` do usuário.

#### E2. H.264 via Media Foundation (COM, sem CGO)

- Vantagens: sem dependência externa; pode usar codificador de hardware do Windows.
- Desvantagens: integração COM extensa e difícil de testar; comportamento varia por driver; custo de implementação
  alto para o MVP.

#### E3. JPEG por quadro em Go puro (`image/jpeg`)

- Vantagens: só biblioteca padrão; cada quadro é independente (descarte e reconexão triviais); decodificação simples
  no Android.
- Desvantagens: bitrate alto (ordem de dezenas de Mbit/s em 1080p a 20 fps, estimativa a medir); custo de CPU da
  codificação em Go puro a 1080p não medido, pode limitar a taxa de quadros; artefatos em texto pequeno com
  qualidade baixa.

#### E4. Codificador H.264 escrito em Go

- Desvantagens: não há implementação madura conhecida; escrever uma está fora do escopo. Descartada.

### Decodificação e exibição no cliente

#### D1. `MediaCodec` decodificando direto para a `Surface` de um `SurfaceView`

- Vantagens: caminho de menor latência documentado pelo Android; sem cópia para a memória da aplicação; suporta
  `KEY_LOW_LATENCY` a partir da API 30, quando o decodificador oferecer.
- Desvantagens: transformações de zoom e deslocamento precisam ser feitas no layout do `SurfaceView` (ver
  [ADR-0006](ADR-0006-android-client-architecture.md)).

#### D2. `MediaCodec` para `TextureView` ou OpenGL

- Vantagens: transformações de matriz livres.
- Desvantagens: composição extra e, no caso do `TextureView`, um quadro a mais de latência (documentado); OpenGL
  acrescenta complexidade.

## Decisão

1. **Captura:** interface `Capturer` no host ([ADR-0005](ADR-0005-host-boundaries-and-packages.md)) com duas
   implementações: **DXGI Desktop Duplication** como principal e **GDI `BitBlt`** como alternativa quando a
   duplicação não puder ser criada. Captura de um monitor por vez (o principal no MVP), na resolução nativa.
2. **Processo DPI-aware:** o host declara reconhecimento de DPI por monitor (v2) para que captura e injeção usem
   pixels físicos e a mesma geometria ([ADR-0003](ADR-0003-input-event-protocol.md)).
3. **Codificação:** interface `Encoder` com duas implementações no MVP:
   - **H.264 via `ffmpeg` externo**, usada quando um `ffmpeg` utilizável for encontrado e o cliente aceitar H.264;
   - **JPEG em Go puro**, sempre disponível, usada como alternativa.
   O codec é negociado no handshake ([ADR-0001](ADR-0001-transport-and-session-protocol.md)). Media Foundation fica
   como evolução possível, em novo ADR.
4. **Resolução enviada:** a nativa do monitor até 1920×1080; acima disso, reduzida preservando a proporção. A
   largura e a altura do quadro enviado e a do desktop capturado são informadas na configuração do fluxo.
5. **Ritmo e descarte:** meta de 30 fps, mínimo de 20 fps. O host captura no ritmo-alvo e **descarta antes de
   codificar** quando ainda há quadro codificado pendente de envio (fila de vídeo de um quadro, ADR-0001). Com H.264,
   um quadro nunca é descartado depois de codificado. O cliente pode pedir quadro-chave (após reconexão ou erro de
   decodificação). O ritmo-alvo é mantido também com a tela sem mudanças (o último quadro capturado é repetido),
   para que a taxa entregue não dependa do conteúdo. Reduzir quadros em tela estática para economizar banda só
   poderá ser adotado depois que a SPEC fixar a condição de medição de ≥ 20 fps de NFR-001 (transmissão contínua
   com mudanças de tela).
6. **Cursor:** o host envia a posição do cursor como mensagem própria, frequente e pequena; o cliente desenha o
   cursor sobre o vídeo. No MVP o cliente desenha uma seta padrão; reproduzir a forma real do cursor fica para
   especificação futura.
7. **Cliente:** H.264 decodificado por `MediaCodec` direto na `Surface` de um `SurfaceView`, com `KEY_LOW_LATENCY`
   quando disponível e liberação imediata de cada quadro de saída; JPEG decodificado fora da thread da interface e
   desenhado no mesmo `SurfaceView`. O cliente sempre exibe o quadro mais recente e não mantém buffer de reprodução.
8. **Medição:** cada quadro carrega o carimbo de captura no relógio monotônico do host; o cliente estima a diferença
   de relógio pelo ping/pong de ADR-0001. Em modo instrumentado, o cliente registra a latência captura → exibição
   para a validação de NFR-001.

## Justificativa

- DXGI Desktop Duplication é a API documentada de menor custo para captura de monitor inteiro e expõe o cursor
  separadamente; GDI cobre os casos em que ela falha, com código simples.
- O host não pode depender de `ffmpeg` (é opcional), então precisa de um caminho em Go puro: JPEG é o único viável
  com biblioteca padrão. Com `ffmpeg` disponível, H.264 reduz a banda em uma ordem de grandeza e tende a cumprir
  NFR-001 com folga.
- Media Foundation evita a dependência externa, mas o custo de integração COM e a variação por driver não cabem no
  MVP; a interface `Encoder` permite acrescentá-lo depois sem mudar o resto.
- Descartar antes de codificar mantém a cadeia de referência H.264 íntegra e impede atraso acumulado.
- Cursor em mensagem separada dá resposta visual ao trackpad independente da taxa de quadros e evita custo de
  desenhar o cursor no quadro.
- `SurfaceView` com `MediaCodec` é o caminho de menor latência documentado no Android.

## Consequências

- O host tem dois codificadores e dois capturadores a manter, todos atrás de interfaces com bateria de contrato e
  implementações simuladas para teste.
- **Pendente de confirmação** (pesquisa `RES` e, quando tocar o ambiente real, gate de operação irreversível):
  - criação e uso da duplicação DXGI sem CGO na versão do Windows e na GPU do mantenedor, e o comportamento ao
    perder a duplicação;
  - desempenho da captura GDI e da codificação `image/jpeg` em 1920×1080 (fps e latência por quadro);
  - existência de `ffmpeg` no ambiente, codificadores H.264 disponíveis e parâmetros de baixa latência; até ser
    confirmado, o caminho `ffmpeg` não é usado pelo produto;
  - latência do `MediaCodec` e suporte a `KEY_LOW_LATENCY` no aparelho do mantenedor;
  - se o caminho JPEG atinge ≥ 20 fps em 1080p; se não atingir, a resolução enviada no caminho JPEG pode ser
    reduzida (com impacto na precisão de FR-003, a avaliar) ou o caminho H.264 passa a ser obrigatório, por novo ADR;
  - legibilidade de texto de 12 pt a 100% de zoom (FR-002) com H.264 e com JPEG, nos parâmetros de qualidade e
    bitrate propostos.
- Qualidade do JPEG, bitrate do H.264 e a condição de medição da taxa de quadros são fixados na SPEC, com base nas
  pesquisas acima.
- O host não distribui `ffmpeg`; a licença do `ffmpeg` instalado pelo usuário não afeta a do projeto, desde que ele
  não seja empacotado. Empacotar exigiria novo ADR e aviso de terceiros.
- A área de trabalho segura (UAC, tela de bloqueio) não é capturada; o cliente precisa exibir esse estado de forma
  clara, conforme a SPEC.
- Um único monitor no MVP; múltiplos monitores estão fora do escopo da visão.

## Referências

- [FR-002](../../product/requirements/FR-002-screen-transmission-and-visualization.md), [FR-003](../../product/requirements/FR-003-touch-cursor-control.md),
  [NFR-001](../../product/requirements/NFR-001-interactivity-latency-and-responsiveness.md).
- [ADR-0001](ADR-0001-transport-and-session-protocol.md), [ADR-0003](ADR-0003-input-event-protocol.md),
  [ADR-0005](ADR-0005-host-boundaries-and-packages.md), [ADR-0006](ADR-0006-android-client-architecture.md).
- Documentação Microsoft: Desktop Duplication API; `BitBlt`; DPI awareness por monitor (documentado).
- Documentação Android: `MediaCodec`, `MediaFormat.KEY_LOW_LATENCY`, `SurfaceView` e `TextureView` (documentado).
- Documentação FFmpeg: entrada `rawvideo` e codificadores H.264 (documentado).
