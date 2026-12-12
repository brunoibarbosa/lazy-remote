---
id: FR-003
title: Controle de cursor e cliques via toque
status: Approved
created: 2026-12-09
updated: 2026-12-11
related: [NFR-001, FR-002, ADR-0008]
---

# FR-003 — Controle de cursor e cliques via toque

## Requisito

O produto deve permitir ao usuário controlar o cursor, cliques (esquerdo, direito, duplo) e arrastar por gestos touch
no dispositivo Android, suportando modo Trackpad e modo Toque Direto, conforme definido no glossário, com precisão de
erro máximo de 5 pixels entre o ponto tocado e o pixel clicado no host (medida em resolução 1920×1080 a 100% de zoom,
no modo Monitor individual de um monitor 1920×1080). O controle vale sobre o **desktop virtual** (modo Composto ou
Monitor individual), e a **pinça** deve dar zoom na visualização do vídeo nos dois modos de controle, sem alterar a
resolução do host.

## Motivação

Atende ao objetivo O2 da visão: "Controlar o cursor e os cliques do mouse via gestos de toque (modo trackpad e modo
toque direto)". Este requisito permite que o usuário interaja com a interface do computador usando a tela do celular;
a pinça nos dois modos e o controle sobre o desktop virtual completam o uso com múltiplos monitores.

## Critérios de verificação

### Modo Trackpad
- Deslizar 1 dedo move o cursor relativamente na tela do host, inclusive atravessando monitores no modo Composto.
- Toque simples na tela = clique esquerdo na posição atual do cursor.
- Dois toques rápidos consecutivos (intervalo máximo 300ms) = duplo clique.
- Toque com 2 dedos na tela = clique direito.
- Deslizar com 2 dedos na tela = rolagem (scroll) vertical ou horizontal.
- Pinça com 2 dedos = zoom local da visualização entre 1,0× e 4,0×, sem enviar eventos de entrada ao host.
- Toque longo + deslizar = arrastar (drag) com o cursor.

### Modo Toque Direto
- Toque direto na posição mapeada da tela remota realiza clique esquerdo naquela coordenada.
- Suporte a gesto de pinça para zoom local na visualização (sem alterar a resolução do host).
- Com a visualização ampliada, o toque é convertido considerando o zoom e o deslocamento correntes.
- Suporte a rolar a visualização movendo a câmera quando o cursor chega às bordas da tela exibida.

### Ambos os modos
- A pinça não altera `StreamConfig`, codec, taxa de quadros nem resolução do host.
- No modo Composto, a posição do cursor e o clique usam a geometria do desktop virtual, com origem possivelmente
  negativa.
- Trocar de tela ou de modo durante um arrastar solta o botão esquerdo antes da troca, sem deixar botão preso.

## Observações

- A precisão (erro máximo 5 px) está definida neste FR-003 e é medida no modo Monitor individual de um monitor
  1920×1080 a 100% de zoom; no modo Composto a precisão é proporcional à escala e registrada em validação separada.
- O tempo de resposta dos gestos está definido no NFR-001.
- A ampliação do requisito para pinça nos dois modos e controle sobre o desktop virtual foi aprovada pelo mantenedor em
  2026-12-11, junto com o [ADR-0008](../../architecture/adr/ADR-0008-multi-monitor-capture.md).
