---
id: FR-001
title: Conexão local na LAN
status: Proposed
created: 2026-12-09
updated: 2026-12-09
related: [RULE-001]
---

# FR-001 — Conexão local na LAN

## Requisito

O produto deve permitir que o cliente Android se conecte ao servidor Windows hospedeiro na mesma rede local (LAN) por IP/porta informado manualmente ou lendo um QR Code contendo o endereço de conexão, com pareamento por PIN numérico de 6 dígitos gerado e exibido pelo hospedeiro. O PIN tem validade de 10 minutos ou até a primeira conexão bem-sucedida. O bloqueio após falhas é específico por endereço IP do cliente.

## Motivação

Atende ao objetivo O4 da visão: "Conectar de forma simples e segura na rede local usando pareamento por PIN sem servidor externo". Este requisito é fundamental para estabelecer a conexão inicial entre os dispositivos de forma autônoma.

## Critérios de verificação

- O hospedeiro Windows gera e exibe um PIN numérico de 6 dígitos e o endereço de conexão local (IP:porta em texto).
- O hospedeiro Windows opcionalmente exibe QR Code contendo apenas o endereço de conexão local (IP:porta), sem o PIN.
- O cliente Android permite inserção manual do endereço de conexão (IP:porta) ou leitura do QR Code para obter o endereço.
- O cliente Android exibe campo para informar o PIN de 6 dígitos recebido do hospedeiro.
- A conexão só é estabelecida quando o PIN informado pelo cliente é igual ao PIN do hospedeiro.
- Após 5 tentativas inválidas consecutivas, o hospedeiro bloqueia novas tentativas por 5 minutos; o bloqueio é específico por endereço IP do cliente; após 5 minutos, o host zera o contador de tentativas falhas daquele IP.
- Um PIN expirado (mais de 10 minutos desde a geração) ou já usado em uma conexão bem-sucedida é recusado em uma nova tentativa.
- A conexão funciona exclusivamente via rede local (sem dependência de internet ou serviços externos).
- O processo de pareamento não requer cadastro ou autenticação prévia em servidores externos.

## Observações

- O QR Code contém apenas endereço/identificador de conexão na LAN; o PIN é informado separadamente pelo usuário.
- O PIN serve apenas para autenticação no momento do pareamento.
- O PIN expira 10 minutos após ser gerado ou imediatamente após a primeira conexão bem-sucedida; depois disso, o hospedeiro precisa gerar um novo PIN.
