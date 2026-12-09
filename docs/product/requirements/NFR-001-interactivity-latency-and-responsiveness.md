---
id: NFR-001
title: Responsividade e latência interativa na rede local
status: Approved
created: 2026-12-09
updated: 2026-12-09
related: [FR-002, FR-003, FR-004]
---

# NFR-001 — Responsividade e latência interativa na rede local

## Requisito

O produto deve oferecer responsividade e latência interativa adequadas para controle remoto na rede local, com desempenho perceptível e aceitável para o usuário.

## Medida

| Métrica | Condição de medição | Limite |
|---|---|---|
| Latência de vídeo (captura → exibição) | Medição entre captura de tela no host (Windows) e exibição no cliente Android usando timestamps instrumentados; rede LAN com host cabeado ou Wi-Fi 5GHz, cliente Android no mesmo roteador Wi-Fi 5GHz sem tráfego concorrente pesado, resolução 1920×1080 a 60 Hz | ≤ 100 ms |
| Latência de entrada (toque → injeção) | Medição do tempo entre toque/gesto no cliente e injeção de evento no Windows hospedeiro; mesma condição de rede que latência de vídeo | ≤ 50 ms |
| Taxa de quadros de vídeo | Quadro médio exibido por segundo durante transmissão contínua em 1920×1080 | ≥ 20 fps |
| Perda de eventos de entrada | Percentual de eventos de mouse/teclado não confirmados pelo host em sessão estável (duração ≥ 30s, taxa de eventos ≥ 5 eventos/segundo) | 0% |

## Motivação

Atende aos objetivos O1, O2 e O3 da visão, que dependem de interação fluida e responsiva entre o usuário e o computador remoto. Alta latência afeta diretamente a usabilidade do produto.

## Observações

- Estes limites são realistas para uso doméstico em rede LAN.
- Medições devem ser feitas em condições normais de uso, não em cenários de estresse.
