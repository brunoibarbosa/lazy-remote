---
id: FR-002
title: Transmissão e visualização de tela contínua
status: Approved
created: 2026-12-09
updated: 2026-12-11
related: [NFR-001, FR-003, ADR-0008]
---

# FR-002 — Transmissão e visualização de tela contínua

## Requisito

O produto deve transmitir as telas do computador hospedeiro Windows em tempo real para o cliente Android, permitindo
visualizar todas as telas ao mesmo tempo (**modo Composto**) ou uma tela individual por vez (**modo Monitor
individual**), com ≥ 20 fps durante a sessão ativa, preservando a proporção original da região transmitida. No modo
Monitor individual, a transmissão deve suportar resoluções de tela padrão de no mínimo 1280×720, com suporte a
1920×1080 recomendado por monitor. O cursor deve acompanhar o **desktop virtual**, podendo atravessar de uma tela para
outra.

## Motivação

Atende ao objetivo O1 da visão: "Visualizar a tela do computador Windows em tempo real no aplicativo Android na rede
local (LAN)". Esta funcionalidade é o núcleo do produto, permitindo ao usuário ver o que está sendo exibido no
computador. O modo Composto mostra o layout de todas as telas; o modo Monitor individual preserva a legibilidade de
texto e a precisão de controle ao usar a resolução nativa da tela escolhida.

## Critérios de verificação

- As telas do Windows são transmitidas para o Android enquanto a sessão está ativa (≥ 20 fps conforme NFR-001).
- A transmissão ocorre exclusivamente na rede local (LAN).
- O usuário pode iniciar e interromper a visualização da tela.
- O modo Composto mostra todas as telas em um único quadro, preservando a posição relativa do desktop virtual e
  preenchendo em preto as áreas sem monitor.
- O modo Monitor individual mostra a tela escolhida, com seleção explícita pelo cliente.
- A proporção original da região transmitida (aspect ratio) é preservada na visualização.
- No modo Monitor individual, a transmissão suporta resoluções de tela padrão: 1280×720 como mínimo e 1920×1080
  recomendado, por monitor.
- No modo Composto, a imagem é uma visão geral e não é ampliada além da resolução do desktop virtual; quando o quadro
  composto ficar abaixo de 1280×720 por monitor, a interface informa que o modo individual é o caminho para leitura.
- Texto, ícones e elementos da interface são visíveis no modo Monitor individual de um monitor 1920×1080, com o Windows
  em escala 100% e sem zoom local (ler texto de 12 pt a 100% de zoom com sucesso).
- O cursor recebido atravessa as telas no modo Composto, sem sumir na fronteira entre monitores.

## Observações

- A latência e taxa de atualização são medições que entram em NFR-001.
- "100% de zoom" significa o quadro ajustado à área de vídeo (fit), conforme registrado no
  [ADR-0008](../../architecture/adr/ADR-0008-multi-monitor-capture.md); o zoom local por pinça é de 1,0× a 4,0× e não
  altera a resolução transmitida.
- A interpretação multitelas e a medição por monitor no modo individual foram aprovadas pelo mantenedor em 2026-12-11,
  junto com o [ADR-0008](../../architecture/adr/ADR-0008-multi-monitor-capture.md).
