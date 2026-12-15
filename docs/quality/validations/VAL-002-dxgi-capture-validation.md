---
id: VAL-002
title: Captura DXGI validada no Windows e no aparelho Android
created: 2026-12-15
updated: 2026-12-15
related: [SPEC-003, RES-002, ADR-0002, ADR-0008, NFR-001]
---

# VAL-002 — Captura DXGI validada no Windows e no aparelho Android

## Objetivo

Conferir no produto a captura DXGI (ADR-0002, ADR-0008) no host Windows e no cliente Android:
fps e latência de [NFR-001](../../product/requirements.md) no modo composto e no monitor
individual ([SPEC-003](../../specs/SPEC-003-screen-streaming.md) AC-13 e AC-26), e a troca de
fonte pelo seletor de telas. Complementa o [VAL-001](VAL-001-mvp-device-validation.md), feito com
captura GDI.

## Ambiente

- Host: Windows 10 Pro, AMD Ryzen 5 3600, NVIDIA GeForce RTX 3060, dois monitores 1920×1080 a
  ~75 Hz (desktop virtual 3840×1080, origem negativa em −1920), `lazyremote-host.exe` do commit
  `dacfc0f` com o capturador DXGI (`internal/adapters/dxgi`); o log do host não trouxe a mensagem
  de fallback para GDI.
- Cliente: Redmi Note 11 (`2201117TL`, `spes`), Android 13, APK de debug do mesmo commit, modo
  instrumentado ligado (`--ez instrumented true`), métricas no Logcat (tag `LazyRemoteMetrics`).
- Rede: USB (`adb reverse`), não Wi-Fi.
- Conteúdo: animação de cores planas em tela cheia mudando a cada quadro, não um desktop real.

## Procedimento

1. Executar o host e conectar o app pelo endereço e pelo PIN de 6 dígitos.
2. No modo composto ("Todas as telas"), rodar a animação por 60 s e ler fps e latência p95.
3. Selecionar "Tela 1" no seletor de telas, repetir a animação por 60 s e ler as métricas.

## Resultados

| Critério | Resultado | Observação |
|---|---|---|
| SPEC-003 AC-13 / NFR-001 no composto (fps ≥ 20 e p95 ≤ 100 ms) | aprovado | 29,5 fps e p95 de 55 ms |
| SPEC-003 AC-13 / NFR-001 no monitor individual 1920×1080 | aprovado no limite | 26,7 fps e p95 de 100 ms |
| AC-26 (composto e outros monitores registrados sem alterar os limites) | aprovado | Composto medido; individual de 1920×1080 medido |
| Seletor de telas (`MonitorList`/`MonitorSelect`) | aprovado | Troca para "Tela 1" concluída, vídeo retomado com quadro-chave |
| Captura DXGI em uso (sem fallback GDI) | aprovado | Ausência da mensagem de fallback no log do host |

Referência da mesma metodologia com captura GDI ([RES-001](../../knowledge/research/RES-001-jpeg-gdi-1080p-performance.md)):
23,4 fps / 82 ms no composto e 26,1 fps / 103 ms no individual. A captura DXGI melhorou o composto
e deixou o individual no limite, porque em 1920×1080 o gargalo passa a ser a codificação JPEG.

### Rodadas com o codec JPEG SIMD (ADR-0009, 2026-12-15)

Procedimento idêntico (animação, USB, modo instrumentado), agora com o `jpegn` no host. Antes
destas rodadas o medidor passou a ser zerado a cada `StreamConfig` novo: com o host reiniciado, o
deslocamento de relógio da sessão anterior gerava um p95 inválido.

| Condição | fps | Latência p95 | Decodificação p95 | NFR-001 |
|---|---|---|---|---|
| Composto | 29,5 | 50 ms | 23 ms | atende |
| Monitor individual 1920×1080 | 29,6 | 42 ms | 22 ms | atende |

As duas condições ficam no teto de 30 fps. Evolução no mesmo aparelho e método:

| Condição | GDI + JPEG padrão | DXGI + JPEG padrão | DXGI + JPEG SIMD |
|---|---|---|---|
| Composto | 23,4 fps / 82 ms | 29,5 fps / 55 ms | 29,5 fps / 50 ms |
| Individual 1080p | 26,1 fps / 103 ms | 26,7 fps / 100 ms | 29,6 fps / 42 ms |

## Conclusão

A captura DXGI e o codec JPEG SIMD atendem a NFR-001 com folga nas duas condições medidas no
aparelho (30 fps é o teto configurado, e ambas ficam nele). Com o encode fora do caminho, a
decodificação (~22 ms) e a rede passam a ser a maior parte da latência.

Pendente: repetir com um desktop real e Wi-Fi (a condição de NFR-001), provocar a perda da
duplicação (UAC, troca de modo, bloqueio de tela) e registrar a recriação, e confirmar o
comportamento de monitores desconectados.
