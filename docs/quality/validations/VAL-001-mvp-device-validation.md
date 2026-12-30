---
id: VAL-001
title: Validação do MVP no Windows e no aparelho Android
type: real-environment
created: 2026-12-13
updated: 2026-12-23
related: [SPEC-001, SPEC-002, SPEC-003, SPEC-004, SPEC-005, SPEC-006]
---

# VAL-001 — Validação do MVP no Windows e no aparelho Android

## Objetivo

Registrar a conferência do MVP em ambiente real: host Windows (`lazyremote-host.exe`) e cliente Android
(`app-debug.apk`), cobrindo conexão, pareamento, vídeo, modo composto, zoom/pan e comportamento dos modificadores.

## Ambiente

- Host: Windows, executável Go `dist/lazyremote-host.exe`, porta padrão 47321, dois monitores (composto
  1920×540 após redução).
- Cliente: Redmi Note 11 (`2201117TL`, `spes`), Android 13 (API 33), APK de debug, mesma rede local,
  conectado por USB para instalação e inspeção via `adb`.
- Versão: branch `prod-requirements` (código do MVP), sem release publicada.

## Procedimento

1. Executar o host no Windows e abrir o app Android.
2. Informar `IP:porta` e o PIN de 6 dígitos exibido pelo host.
3. Confirmar a sessão, o vídeo, o modo "Todas as telas" e o modo de monitor individual.
4. Pinçar para ampliar, deslocar com dois dedos e reduzir, conferindo que o vídeo permanece abaixo da barra.
5. Usar os modificadores da barra especial (`Win`, `Shift`, `Ctrl`, `Alt`).

## Resultados

| Critério | Resultado | Observação |
|---|---|---|
| Conexão e pareamento por PIN (SPEC-002) | aprovado | Pareamento concluído; host exibiu `Session active`. |
| Vídeo ao vivo (SPEC-003) | aprovado | Conferido por captura do aparelho: a faixa do vídeo muda entre quadros (≈24% dos pixels em 2 s). |
| Modo composto "Todas as telas" (ADR-0008) | aprovado | Host enviando JPEG 1920×540 de 2 telas. |
| Monitor individual | aprovado | Conferido pelo mantenedor. |
| Zoom por pinça e pan (SPEC-004) | aprovado | Após as correções de sobreposição e de superfície; conferido pelo mantenedor. |
| Modificadores (SPEC-005) | aprovado | Comportamento one-shot/travado mantido por decisão do mantenedor. |
| Interface (SPEC-002/003/006) | aprovado | Design aprovado e telas conferidas no aparelho. |

## Conclusão

O MVP foi aprovado no ambiente real conforme os critérios acima. Não foi publicada versão e permanecem fora desta
validação as pesquisas (`RES`) já registradas nas SPECs/ADRs (desempenho de JPEG em 1080p, custo de TLS,
`MediaCodec`, legibilidade de 12 pt, IME) e as pendências de decisão do mantenedor documentadas no roadmap.
