---
id: FR-003
title: Controle de cursor e cliques via toque
status: Approved
created: 2026-12-09
updated: 2026-12-09
related: [NFR-001]
---

# FR-003 — Controle de cursor e cliques via toque

## Requisito

O produto deve permitir ao usuário controlar o cursor, cliques (esquerdo, direito, duplo) e arrastar por gestos touch no dispositivo Android, suportando modo Trackpad e modo Toque Direto, conforme definido no glossário, com precisão de erro máximo de 5 pixels entre o ponto tocado e o pixel clicado no host (medida em resolução 1920×1080 a 100% de zoom).

## Motivação

Atende ao objetivo O2 da visão: "Controlar o cursor e os cliques do mouse via gestos de toque (modo trackpad e modo toque direto)". Este requisito permite que o usuário interaja com a interface do computador usando a tela do celular.

## Critérios de verificação

### Modo Trackpad
- Deslizar 1 dedo move o cursor relativamente na tela do host.
- Toque simples na tela = clique esquerdo na posição atual do cursor.
- Dois toques rápidos consecutivos (intervalo máximo 300ms) = duplo clique.
- Toque com 2 dedos na tela = clique direito.
- Deslizar com 2 dedos na tela = rolagem (scroll) vertical ou horizontal.
- Toque longo + deslizar = arrastar (drag) com o cursor.

### Modo Toque Direto
- Toque direto na posição mapeada da tela remota realiza clique esquerdo naquela coordenada.
- Suporte a gesto de pinça para zoom local na visualização (sem alterar a resolução do host).
- Suporte a rolar a visualização movendo a câmera quando o cursor chega às bordas da tela exibida.

## Observações

- A precisão (erro máximo 5 px) está definida neste FR-003.
- O tempo de resposta dos gestos está definido no NFR-001.
