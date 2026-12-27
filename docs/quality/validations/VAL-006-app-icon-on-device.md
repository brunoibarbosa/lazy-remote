---
id: VAL-006
title: Ícone do aplicativo conferido no aparelho
type: manual
created: 2026-12-27
updated: 2026-12-27
related: [FR-012, SPEC-013, VAL-003]
---

# VAL-006 — Ícone do aplicativo conferido no aparelho

## Objetivo

Conferir no celular do mantenedor o que a [SPEC-013](../../specs/SPEC-013-app-icon.md) deixa para o aparelho: o ícone na
tela inicial, na lista de aplicativos e na tela de abertura (AC-5).

## Ambiente

- **Celular:** o da [VAL-003](VAL-003-protocol-3-app-on-device.md), um Redmi Note 11 com Android 13 e HyperOS.
- **App:** APK de debug do código `77504dd` com o ícone, instalado como atualização, com a liberação do mantenedor.

## Procedimento

1. O APK foi instalado por `adb`, por cima da versão anterior. O arquivo no celular tem o mesmo SHA-256 do compilado.
2. O mantenedor olhou o ícone na tela inicial, na lista de aplicativos e ao abrir o aplicativo.

## Resultados

| Critério | Resultado | Observação |
|---|---|---|
| SPEC-013 AC-5 | aprovado | O mantenedor aprovou o ícone nos três lugares |

## Conclusão

SPEC-013 AC-5 fica **aprovado**, e nada fica pendente.
