---
id: RES-003
title: Codec de vídeo - H.264 por hardware ou JPEG com SIMD
status: Done
created: 2026-12-15
updated: 2026-12-23
related: [ADR-0002, ADR-0010, SPEC-003, RES-001, RES-002, RES-004, NFR-001, FR-002]
---

# RES-003 — Codec de vídeo: H.264 por hardware ou JPEG com SIMD

## Pergunta

Qual caminho de codec adotar no host: H.264 com encoder de hardware via `ffmpeg` (opcional,
ADR-0002) ou JPEG com kernels SIMD em Go puro? Qual cumpre 30 fps em 1920×1080 e com qual banda?

## Contexto

- O [RES-001](RES-001-jpeg-gdi-1080p-performance.md) mediu o JPEG da biblioteca padrão: ~45 ms por
  quadro 1080p, o gargalo do pipeline (~15 fps).
- O [RES-002](RES-002-dxgi-capture.md) confirmou a captura DXGI em ~5 ms, removendo o custo da captura.
- A [SPEC-003](../../specs/SPEC-003-screen-streaming.md) mantém a qualidade do JPEG e o bitrate do
  H.264 como pendência de pesquisa; o [ADR-0002](../../architecture/adr/ADR-0002-video-pipeline.md)
  prevê H.264 via `ffmpeg` quando confirmado e JPEG em Go puro sempre disponível.

## Método

- Documentação pública dos encoders e das bibliotecas.
- Medição do JPEG SIMD no host: módulo Go temporário **fora do repositório** com `jpegn`
  v0.7.2, imagem sintética 1920×1080 tipo desktop (gradiente, ruído e blocos), qualidade 80,
  10 repetições, pela mesma máquina do host.
- H.264 medido com uma build portátil de `ffmpeg` em `%TEMP%` (o host continua sem `ffmpeg`
  instalado): 120 quadros de `testsrc2` 1080p em BGRA, descontando a linha de base sem encode.

## Resultados

### Documentado

- `ffmpeg` não está instalado no host do mantenedor (`command -v ffmpeg` vazio), então o caminho
  H.264 não pode ser medido ainda.
- Encoders H.264 usuais em `ffmpeg`: `libx264` (software) e `h264_nvenc` (hardware NVIDIA, que a
  RTX 3060 suporta se o build do `ffmpeg` o incluir). Parâmetros de baixa latência: `-tune
  zerolatency`, sem quadros B, GOP curto, sem lookahead (documentação do `ffmpeg`).
- `jpegn` é Go puro com SIMD em assembly (SSE4.1/AVX2 em amd64) e licença MIT, compatível com a
  do projeto.

### Confirmado no host do mantenedor (2026-12-15)

JPEG 1080p, q80 (módulo temporário `jpegbench`):

| Codificador 1080p, q80 | Mediana | p90 | Saída | fps máximo |
|---|---|---|---|---|
| `image/jpeg` (padrão) | 44,3 ms | 45,2 ms | 199 KiB | 22,6 |
| `jpegn` (SIMD, Go puro) | **7,2 ms** | 8,0 ms | 199 KiB | 139,4 |

Ganho de **6,2×** na codificação, com o mesmo tamanho de saída. Conteúdo sintético, não um
desktop real; serve para comparar os dois codificadores nos mesmos pixels.

H.264 1080p, 120 quadros de `testsrc2` em BGRA, `ffmpeg` portátil em `%TEMP%` (não instalado no
sistema), descontando a linha de base de geração/cópia sem encode (914 ms):

| Caminho | Tempo total | Por quadro (delta) | Saída de 4 s | Banda |
|---|---|---|---|---|
| Linha de base (sem encode) | 914 ms | — | — | — |
| `libx264` (`veryfast`, `zerolatency`) | 1 556 ms | ~5,4 ms | 4,96 MB | ~9,9 Mbit/s |
| `h264_nvenc` (`p1`, `ll`) | 1 419 ms | ~4,2 ms | 1,18 MB | ~2,4 Mbit/s |

O NVENC foi medido com as configurações padrão de qualidade/bitrate; os tamanhos não comparam
qualidade entre os codificadores, só ilustram a ordem de grandeza da banda.

**Fim a fim no aparelho (2026-12-15, H.264 via `ffmpeg`):** Redmi Note 11, USB, decodificador de
hardware `OMX.qcom.video.decoder.avc`: **29,0 fps**, latência **p95 71 ms**, decodificação
p95 47 ms (NFR-001: ≥ 20 fps e ≤ 100 ms - atende).

A primeira tentativa não exibia vídeo porque o `libx264` codificava **yuv444p** a partir da entrada
BGRA: nenhum decodificador Android aceita 4:4:4, e o Qualcomm reportava erro de hardware
(`0x80001009`). Com `-pix_fmt yuv420p -profile:v baseline -level 4.1` o fluxo decodifica no
decodificador de hardware. O H.264 gasta mais na decodificação (p95 47 ms contra 22 ms do JPEG),
mas entrega uma ordem de grandeza menos banda.

### Estimativas (não medidas)

- Banda em JPEG a 30 fps: 199 KiB × 30 ≈ 5,8 MB/s ≈ 47 Mbit/s.
- H.264 medido: 2,4–9,9 Mbit/s nesta amostra, uma ordem de grandeza abaixo do JPEG.
- Com DXGI (~5 ms) e `jpegn` (~7 ms), o host ficaria em ~12–15 ms por quadro, até ~60 fps fora a
  rede; com `h264_nvenc` (~4 ms), menos ainda.

## Conclusões

1. **JPEG com SIMD remove o gargalo de codificação** sem dependência externa nem CGO: 7,2 ms por
   quadro 1080p, compatível com 30 fps com folga. O custo é a banda (~47 Mbit/s estimados).
2. **H.264 é mais rápido ainda (4,2 ms no NVENC) e usa uma ordem de grandeza menos banda**
   (2,4–9,9 Mbit/s), mas depende de um `ffmpeg` instalado no host, que hoje não existe.
3. Recomendação para o mantenedor: manter o desenho do ADR-0002 com dois caminhos - H.264 quando
   houver `ffmpeg` utilizável (menor banda, hardware) e JPEG SIMD (`jpegn`, MIT) como alternativa
   sempre disponível. Adotar `jpegn` é decisão de ADR.

## Evidências

- Módulo temporário de medição: `%LOCALAPPDATA%\Temp\jpegbench` (fora do repositório).
- Medição H.264: `%LOCALAPPDATA%\Temp\ffmpeg\bench-h264.sh` e a build portátil em
  `%LOCALAPPDATA%\Temp\ffmpeg` (fora do repositório).
- Integração H.264 no aparelho (2026-12-15), primeira tentativa, superada pela medição em "Fim a fim no
  aparelho": o host codificou e enviou os quadros, mas o `MediaCodec` do cliente não consumiu nenhum buffer
  de entrada (0 de 46 tentativas).
- As medições de H.264 usaram imagens simples. Com texto na tela, a saída do `ffmpeg` chega em pedaços:
  [RES-004](RES-004-ffmpeg-output-framing.md).
- A latência de 71 ms é menor que a real, porque a base de tempo do host está errada
  ([roadmap](../../product/roadmap.md)).
- `jpegn` v0.7.2, MIT: <https://github.com/gen2brain/jpegn>.
- `ffmpeg` ausente no host em 2026-12-15.
- RES-001 (JPEG padrão) e RES-002 (captura DXGI).
