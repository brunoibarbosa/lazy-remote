---
id: RES-003
title: Codec de vídeo - H.264 por hardware ou JPEG com SIMD
status: In Progress
created: 2026-12-15
updated: 2026-12-15
related: [ADR-0002, SPEC-003, RES-001, RES-002, NFR-001, FR-002]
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
- H.264 **não medido**: o `ffmpeg` não está instalado no host.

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

| Codificador 1080p, q80 | Mediana | p90 | Saída | fps máximo |
|---|---|---|---|---|
| `image/jpeg` (padrão) | 44,3 ms | 45,2 ms | 199 KiB | 22,6 |
| `jpegn` (SIMD, Go puro) | **7,2 ms** | 8,0 ms | 199 KiB | 139,4 |

Ganho de **6,2×** na codificação, com o mesmo tamanho de saída. Conteúdo sintético, não um
desktop real; serve para comparar os dois codificadores nos mesmos pixels.

### Estimativas (não medidas)

- Banda em JPEG a 30 fps: 199 KiB × 30 ≈ 5,8 MB/s ≈ 47 Mbit/s.
- H.264 em 1080p30: ordem de 8 Mbit/s ([ADR-0002](../../architecture/adr/ADR-0002-video-pipeline.md)).
- Com DXGI (~5 ms) e `jpegn` (~7 ms), o host ficaria em ~12–15 ms por quadro, até ~60 fps fora a
  rede.

## Conclusões

1. **JPEG com SIMD remove o gargalo de codificação** sem dependência externa nem CGO: 7,2 ms por
   quadro 1080p, compatível com 30 fps com folga. O custo é a banda (~47 Mbit/s estimados).
2. **H.264 continua sem medição**, mas é o único caminho que reduz a banda em cerca de 6× e usa
   hardware. A decisão entre os dois não pode ser fechada até o `ffmpeg` ser medido.
3. Recomendação para o mantenedor: adotar `jpegn` como dependência (decisão de ADR, licença MIT
   compatível) como próximo passo medido, mantendo o H.264 como caminho de banda quando houver
   `ffmpeg` para confirmar.

## Evidências

- Módulo temporário de medição: `%LOCALAPPDATA%\Temp\jpegbench` (fora do repositório).
- `jpegn` v0.7.2, MIT: <https://github.com/gen2brain/jpegn>.
- `ffmpeg` ausente no host em 2026-12-15.
- RES-001 (JPEG padrão) e RES-002 (captura DXGI).
