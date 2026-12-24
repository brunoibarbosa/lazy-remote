---
id: ADR-0010
title: H.264 só por opção explícita, com JPEG como padrão
status: Accepted
created: 2026-12-23
updated: 2026-12-24
related: [ADR-0002, ADR-0009, SPEC-001, SPEC-003, RES-003, RES-004, FR-002, NFR-001]
superseded_by:
---

# ADR-0010 — H.264 só por opção explícita, com JPEG como padrão

## Contexto

O [ADR-0002](ADR-0002-video-pipeline.md) (decisão 3) e o [ADR-0009](ADR-0009-video-codec-selection.md) dizem que o host
usa H.264 sempre que encontra um `ffmpeg` utilizável e o cliente aceita. O programa entregue faz diferente: envia JPEG
e só usa H.264 quando é iniciado com `-codec h264`.

Os dados disponíveis:

- **JPEG com `jpegn`:** 7,2 ms por quadro 1080p, com banda estimada em 47 Mbit/s a 30 fps
  ([RES-003](../../knowledge/research/RES-003-video-codec-choice.md)). No aparelho, 29,6 fps em 1080p, por USB
  ([VAL-002](../../quality/validations/VAL-002-dxgi-capture-validation.md)). A medição pela rede Wi-Fi ainda não foi
  feita.
- **H.264 com `libx264`:** cerca de 5,4 ms por quadro e 9,9 Mbit/s (RES-003), com 29,0 fps no aparelho. Essas medições
  usaram imagens simples.
- **Latência:** os valores registrados (42 ms com JPEG e 71 ms com H.264) são menores que os reais e não são comparáveis
  entre si, porque o host conta a captura e o relógio de referência a partir de instantes diferentes
  ([roadmap](../../product/roadmap.md)). Eles não entram nesta decisão.
- **H.264 com texto na tela:** com um `ffmpeg` real e imagens sintéticas em 1920×1080, os quadros grandes chegam em
  pedaços, e o adaptador do host trata cada pedaço como um quadro
  ([RES-004](../../knowledge/research/RES-004-ffmpeg-output-framing.md)):

| Conteúdo | Resultado |
|---|---|
| Cores planas | 300 quadros, sem problema |
| Janela de documento com 34 linhas de texto | 119 pedaços soltos em 600 pacotes, cerca de 4 s de atraso acumulado |
| Tela cheia de texto | O vídeo travou no 14º quadro |

O `ffmpeg` é instalado por muitos programas. Com a regra escrita, instalá-lo por outro motivo mudaria o vídeo do Lazy
Remote sem aviso.

## Problema

Quando o host deve usar H.264: sempre que houver `ffmpeg` no computador ou só quando o usuário pedir?

## Alternativas consideradas

### A. Automático quando houver `ffmpeg` (texto dos ADRs 0002 e 0009)

- Vantagens: menor banda sem configurar nada.
- Desvantagens: o codec depende de um programa que o usuário pode ter instalado por outro motivo; hoje levaria ao
  caminho que falha com texto; o zoom deixa de funcionar, porque com H.264 a imagem fica em 1,0×.

### B. Só por opção explícita, com JPEG como padrão

- Vantagens: o mesmo resultado em qualquer computador; o caminho padrão é o que está em uso e validado no aparelho
  (VAL-002); nenhum processo externo sem pedido.
- Desvantagens: quem precisa de menos banda tem de conhecer a opção.

### C. Remover o H.264

- Vantagens: um só caminho a manter.
- Desvantagens: perde a única saída se a rede Wi-Fi não sustentar a banda do JPEG, o que ainda não foi medido.

## Decisão

Adotar a **alternativa B**:

1. JPEG é o codec padrão e está sempre disponível.
2. O host só procura e executa o `ffmpeg` quando é iniciado com `-codec h264`. A presença do `ffmpeg` no computador não
   muda o codec.
3. Com a opção, o host anuncia H.264 e JPEG: usa H.264 quando o cliente aceita, e JPEG quando o cliente não aceita ou
   quando o `ffmpeg` falha.

Esta decisão substitui apenas a condição de uso do H.264 na decisão 3 do [ADR-0002](ADR-0002-video-pipeline.md) e na
decisão do [ADR-0009](ADR-0009-video-codec-selection.md). O restante dos dois continua em vigor.

## Justificativa

- Na medição que existe, por USB e com uma animação de cores planas, o JPEG ficou em cerca de 30 fps no aparelho
  ([VAL-002](../../quality/validations/VAL-002-dxgi-capture-validation.md)), sem instalar nada. Falta medir com um
  desktop real e pela rede Wi-Fi.
- O caminho H.264 ainda falha com o conteúdo mais comum, texto. Como opção, ele fica disponível para teste e correção
  sem afetar quem não pediu.
- Manter o H.264 preserva a alternativa de menor banda até a medição pela rede Wi-Fi.

## Consequências

- Mais simples: o vídeo não depende do que está instalado no computador, e o padrão tem um só caminho a validar.
- Mais difícil: a menor banda exige que o usuário conheça a opção e tenha o `ffmpeg` no `PATH`.
- O H.264 só pode ser recomendado depois de corrigir a separação dos quadros e a volta para JPEG quando o `ffmpeg` falha
  ([roadmap](../../product/roadmap.md)).
- Tornar o H.264 automático no futuro exige novo ADR, com medição de conteúdo real e pela rede Wi-Fi.
- [SPEC-001](../../specs/SPEC-001-session-protocol.md) e [SPEC-003](../../specs/SPEC-003-screen-streaming.md) descrevem
  o comportamento, e a [visão da arquitetura](../overview.md) lista esta decisão.

## Referências

- [FR-002](../../product/requirements.md), [NFR-001](../../product/requirements.md).
- [ADR-0002](ADR-0002-video-pipeline.md), [ADR-0009](ADR-0009-video-codec-selection.md).
- [RES-003](../../knowledge/research/RES-003-video-codec-choice.md),
  [RES-004](../../knowledge/research/RES-004-ffmpeg-output-framing.md),
  [VAL-002](../../quality/validations/VAL-002-dxgi-capture-validation.md).
