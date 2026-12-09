---
id: FR-004
title: Entrada de texto via teclado virtual e teclas especiais
status: Approved
created: 2026-12-09
updated: 2026-12-09
related: [NFR-001]
---

# FR-004 — Entrada de texto via teclado virtual e teclas especiais

## Requisito

O produto deve permitir ao usuário digitar texto através de um teclado virtual no Android e acionar teclas e modificadores do PC (Ctrl, Alt, Shift, Win, Esc, Tab, Backspace, Enter, Del, setas direcionais e F1–F12).

## Motivação

Atende ao objetivo O3 da visão: "Enviar texto pelo teclado virtual do Android e acionar teclas/atalhos de PC (`Ctrl`, `Alt`, `Win`, `Esc`, `Tab`, setas)". Este requisito permite que o usuário digite texto e use atalhos do teclado no computador host.

## Critérios de verificação

- O cliente Android exibe teclado virtual com letras, números, pontuação e símbolos comuns.
- O teclado virtual transmite caracteres alfanuméricos para o Windows hospedeiro sem perda.
- Modificadores de teclado são suportados: Ctrl, Alt, Shift, Win.
- Teclas especiais obrigatórias são transmitidas: Esc, Tab, Backspace, Enter, Del, setas direcionais (↑, ↓, ←, →).
- Teclas de função F1–F12 são acionadas e transmitidas para o host.
- 100% dos comandos de teclado são confirmados e entregues ao host (0% de perda de eventos).

## Observações

- A entrega de caracteres e combinações sem perda é medição que entra em NFR-001.
