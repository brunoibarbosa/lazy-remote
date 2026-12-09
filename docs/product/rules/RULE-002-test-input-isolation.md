---
id: RULE-002
title: Isolamento de entrada real em testes
status: Proposed
created: 2026-12-09
updated: 2026-12-09
related: []
---

# RULE-002 — Isolamento de entrada real em testes

## Regra

Testes automatizados nunca injetam entrada real (mouse, teclado, toque) na sessão interativa do usuário, nem se
comunicam com ambiente real, dados reais ou serviços de produção.

## Motivo

Protege quem está usando o computador contra cliques, digitação e perda de dados inesperados, e mantém os testes
repetíveis e determinísticos. Detalha a política já fixada em `docs/governance/safety.md` (seção Testes) e em
`docs/quality/test-strategy.md`.

## Como aplicar

- Testes de unidade, contrato e integração usam dados de referência, mocks, gravações e estados em memória.
- Testes de interface abrem fora da área visível e sem tomar foco; cliques e capturas são feitos pelo próprio
  aplicativo e o cursor do usuário nunca é movido.
- Nos testes automatizados, a entrada é simulada no limite do aplicativo, nunca no sistema operacional.
- Testes que gravam dados usam pasta temporária e limpam o que criaram, inclusive quando falham.
- Entrada real só acontece em validação manual registrada (`VAL`), liberada pelo gate de operação irreversível.
