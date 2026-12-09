---
id: RULE-001
title: Autenticação local obrigatória e revogação imediata
status: Proposed
created: 2026-12-09
updated: 2026-12-09
related: [FR-001, FR-005]
---

# RULE-001 — Autenticação local obrigatória e revogação imediata

## Regra

O produto deve exigir autenticação local no momento do pareamento entre o cliente e o hospedeiro, e o usuário do computador Windows deve poder revogar/interromper a sessão remota imediatamente através de ação local no hospedeiro.

## Motivo

Protege o usuário contra acesso não autorizado ao computador e garante controle total pelo proprietário do host. Como o produto é para uso doméstico/pessoal, a segurança depende da autenticação local.

## Como aplicar

- O pareamento só é concluído quando o cliente informa o PIN numérico de 6 dígitos gerado e exibido pelo hospedeiro.
- Ao revogar/encerrar, o hospedeiro interrompe imediatamente a aceitação de novos comandos/transmissão.
- O hospedeiro envia aviso de encerramento quando o canal ainda permitir, e fecha a conexão.
- O cliente exibe estado de sessão encerrada ao receber o aviso ou detectar a queda do canal.
- A capacidade de encerramento (FR-005) permite ao usuário do hospedeiro enviar um comando local para revogar a sessão; a revogação é imediata, sem confirmação adicional além da ação do usuário no host.
