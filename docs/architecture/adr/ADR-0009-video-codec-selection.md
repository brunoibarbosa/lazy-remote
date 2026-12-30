---
id: ADR-0009
title: Codec de vídeo - H.264 opcional e JPEG com SIMD
status: Accepted
created: 2026-12-15
updated: 2026-12-15
related: [ADR-0002, SPEC-003, RES-003, FR-002, NFR-001]
superseded_by:
---

# ADR-0009 — Codec de vídeo: H.264 opcional e JPEG com SIMD

## Contexto

O [ADR-0002](ADR-0002-video-pipeline.md) decidiu dois caminhos de codificação: H.264 via
`ffmpeg` externo, quando disponível, e JPEG em Go puro, sempre disponível. A qualidade do JPEG e
o bitrate do H.264 ficaram pendentes de pesquisa.

A [RES-003](../../knowledge/research/RES-003-video-codec-choice.md) mediu no host do mantenedor
(1080p, 120 quadros sintéticos ou uma imagem tipo desktop):

- `image/jpeg` padrão: 44,3 ms por quadro (~22 fps).
- `jpegn` (SIMD em Go puro, MIT): 7,2 ms por quadro, mesmo tamanho de saída (~199 KiB).
- `libx264` (`veryfast`, `zerolatency`): ~5,4 ms por quadro, ~9,9 Mbit/s.
- `h264_nvenc` (`p1`, `ll`): ~4,2 ms por quadro, ~2,4 Mbit/s (configuração padrão).

A captura DXGI já foi confirmada em ~5 ms ([RES-002](../../knowledge/research/RES-002-dxgi-capture.md)).
O `ffmpeg` não está instalado no host do mantenedor; as medições H.264 usaram uma build portátil.

## Problema

Qual codificador usar como padrão de cada caminho, agora que a codificação deixou de ser o
gargalo?

## Alternativas consideradas

### A. Manter os dois caminhos do ADR-0002, trocando o JPEG pelo SIMD

- H.264 via `ffmpeg` quando houver um executável utilizável (hardware quando o build oferecer);
  JPEG com `jpegn` como alternativa sempre disponível.
- Vantagens: menor banda quando há `ffmpeg`, sem depender dele; o produto continua funcionando
  sem nada instalado; nenhuma mudança de arquitetura (as portas `Encoder` já existem).
- Desvantagens: dois codificadores a manter; uma dependência nova (`jpegn`).

### B. Só JPEG com SIMD

- Vantagens: uma dependência, sem processo externo, ~7 ms por quadro.
- Desvantagens: banda de ~47 Mbit/s a 30 fps, uma ordem de grandeza acima do H.264; sem uso do
  encoder de hardware; pior em redes mais fracas.

### C. Só H.264 via `ffmpeg`

- Vantagens: menor banda e o menor tempo de encode (hardware).
- Desvantagens: o produto passaria a depender de um `ffmpeg` instalado, contra a visão do projeto
  ("o produto não pode depender dele"); sem ele não há vídeo.

### D. Continuar com `image/jpeg` padrão

- Desvantagens: 44 ms por quadro, abaixo dos 30 fps e no limite dos 20 fps; já medido como gargalo.

## Decisão

Proposta: **alternativa A**. O caminho H.264 (via `ffmpeg`) continua opcional e é preferido quando
o executável existir e o cliente aceitar; o caminho JPEG passa a usar `jpegn` em vez de
`image/jpeg`. A banda e a qualidade finais por caminho são fixadas na SPEC-003 com base na
RES-003.

## Justificativa

- O produto não pode depender do `ffmpeg`, então o JPEG precisa ser bom o bastante sozinho; com
  SIMD ele cabe nos 30 fps com folga.
- Quando há `ffmpeg`, o H.264 reduz a banda em uma ordem de grandeza e usa hardware: é o melhor
  dos dois mundos sem mudar as portas.
- `jpegn` é Go puro com SIMD, sem CGO, licença MIT compatível com a do projeto.

## Consequências

- Nova dependência de terceiros `jpegn` (MIT), avaliada conforme os padrões de código; o
  `jpegn` só tem kernels SIMD em amd64/arm64 e cai para Go puro nos demais.
- O caminho H.264 continua não utilizável até um `ffmpeg` ser confirmado no ambiente do usuário;
  o host não o distribui.
- Testes: a troca do codificador JPEG é coberta pela bateria de contrato da porta `Encoder` e
  pelos testes de integração existentes; nenhum teste depende do ambiente real.
- A RES-003 fica como evidência; a SPEC-003 atualiza os parâmetros de qualidade quando a decisão
  for aceita.

## Referências

- [ADR-0002](ADR-0002-video-pipeline.md), [SPEC-003](../../specs/SPEC-003-screen-streaming.md),
  [RES-003](../../knowledge/research/RES-003-video-codec-choice.md).
- `jpegn`: <https://github.com/gen2brain/jpegn>.
