---
id: FR-002
title: Transmissão e visualização de tela contínua
status: Approved
created: 2026-12-09
updated: 2026-12-09
related: [NFR-001]
---

# FR-002 — Transmissão e visualização de tela contínua

## Requisito

O produto deve transmitir a tela do computador hospedeiro Windows em tempo real para o cliente Android, permitindo visualização da tela do host com ≥ 20 fps durante a sessão ativa, preservando a proporção original da tela (aspect ratio) e suportando resoluções de tela padrão no mínimo 1280×720, com suporte a 1920×1080 recomendado.

## Motivação

Atende ao objetivo O1 da visão: "Visualizar a tela do computador Windows em tempo real no aplicativo Android na rede local (LAN)". Esta funcionalidade é o núcleo do produto, permitindo ao usuário ver o que está sendo exibido no computador.

## Critérios de verificação

- A tela do Windows é transmitida para o Android enquanto a sessão está ativa (≥ 20 fps conforme NFR-001).
- A transmissão ocorre exclusivamente na rede local (LAN).
- O usuário pode iniciar e interromper a visualização da tela.
- A proporção original da tela (aspect ratio) é preservada na visualização.
- A transmissão suporta resoluções de tela padrão: 1280×720 como mínimo, com 1920×1080 recomendado.
- Texto, ícones e elementos da interface são visíveis (ler texto de 12pt a 100% de zoom com sucesso).

## Observações

- A latência e taxa de atualização são medições que entram em NFR-001.
