---
id: ADR-0011
title: Dois dedos movem a imagem ampliada nos dois modos de controle
status: Accepted
created: 2026-12-23
updated: 2026-12-24
related: [ADR-0008, SPEC-003, SPEC-004, FR-003]
superseded_by:
---

# ADR-0011 — Dois dedos movem a imagem ampliada nos dois modos de controle

## Contexto

O [ADR-0008](ADR-0008-multi-monitor-capture.md) (decisão 6) reserva os dois dedos do modo Trackpad para a rolagem e o
clique direito. Com zoom, a imagem só se move para acompanhar o cursor, "em vez de criar um gesto de pan concorrente".

Desde 2026-12-12 (commit `b516137`), o aplicativo faz diferente: com a imagem ampliada, deslizar dois dedos move a
imagem também no modo Trackpad. [FR-003](../../product/requirements.md),
[SPEC-003](../../specs/SPEC-003-screen-streaming.md) e [SPEC-004](../../specs/SPEC-004-touch-cursor-control.md) já
descrevem esse comportamento.

## Problema

Com a imagem ampliada no modo Trackpad, o que faz deslizar dois dedos?

## Alternativas consideradas

### A. Rolar a página, como em 100% (texto do ADR-0008)

- Vantagens: o gesto é o mesmo com ou sem zoom.
- Desvantagens: para ver outra parte da imagem é preciso levar o cursor do computador até lá, o que pode acionar menus
  e dicas no caminho.

### B. Mover a imagem, nos dois modos

- Vantagens: a mesma regra nos dois modos; o usuário vê qualquer parte da tela sem mexer no computador.
- Desvantagens: com zoom não há gesto de rolagem no modo Trackpad.

### C. Rolar com dois dedos e mover a imagem com três

- Vantagens: mantém as duas funções.
- Desvantagens: gesto difícil de descobrir e de fazer na tela do celular.

## Decisão

Adotar a **alternativa B**:

1. Com zoom acima de 100%, deslizar dois dedos move a imagem nos dois modos de controle, sem enviar nada ao computador.
2. Em 100%, deslizar dois dedos rola a página no modo Trackpad e não tem efeito no modo Toque Direto.
3. O toque curto com dois dedos continua sendo o clique direito, com ou sem zoom.
4. A imagem ampliada continua acompanhando o cursor, como diz o ADR-0008.

Esta decisão substitui apenas a frase da decisão 6 do ADR-0008 sobre os dois dedos no modo Trackpad. O restante continua
em vigor.

## Justificativa

- Quem amplia a imagem quer ler ou acertar um alvo pequeno, e precisa escolher a parte visível sem mover o cursor.
- Uma regra só para os dois modos é mais fácil de aprender.
- O comportamento está em uso desde 2026-12-12.

## Consequências

- Mais simples: o mesmo gesto move a imagem ampliada nos dois modos.
- Mais difícil: para rolar uma página ampliada no modo Trackpad é preciso voltar a 100% (botão `"100%"`) ou usar as
  setas do teclado.
- Com H.264 não há zoom ([SPEC-003](../../specs/SPEC-003-screen-streaming.md)), então dois dedos sempre rolam no modo
  Trackpad e não têm efeito no Toque Direto.

## Referências

- [ADR-0008](ADR-0008-multi-monitor-capture.md), decisão 6.
- [FR-003](../../product/requirements.md), [SPEC-004](../../specs/SPEC-004-touch-cursor-control.md) (AC-14).
