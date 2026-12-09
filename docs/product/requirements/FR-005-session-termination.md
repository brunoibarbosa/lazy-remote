---
id: FR-005
title: Encerramento de sessão remota
status: Proposed
created: 2026-12-09
updated: 2026-12-09
related: [RULE-001]
---

# FR-005 — Encerramento de sessão remota

## Requisito

O produto deve permitir o encerramento explícito da sessão remota tanto pelo cliente Android quanto pelo hospedeiro Windows em até 1 segundo, interrompendo a transmissão, fechando os canais de rede e liberando os recursos de comunicação.

## Motivação

Atende ao objetivo O4 da visão e à regra de segurança RULE-001, garantindo o encerramento seguro da sessão e a liberação de recursos do sistema.

## Critérios de verificação

- O cliente Android possui uma opção para encerrar sessão.
- O hospedeiro Windows aceita comando ou ação local para encerrar sessão remota ativa imediatamente.
- O encerramento pela interface do usuário é processado em até 1 segundo.
- Após o encerramento, a transmissão de tela é interrompida.
- A entrada de teclado e controle do cursor são desativados após encerramento.
- Recursos de rede são liberados: nenhuma conexão ou porta permanece aberta após 1 segundo no host e no cliente.

## Observações

- A autenticação local e revogação imediata são regras que entram em RULE-001.
