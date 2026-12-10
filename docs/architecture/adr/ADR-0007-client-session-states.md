---
id: ADR-0007
title: Estados da sessão e tratamento de falhas de pareamento no cliente Android
status: Proposed
created: 2026-12-09
updated: 2026-12-09
related: [FR-001, FR-005, RULE-001, ADR-0001, ADR-0004, ADR-0006, SPEC-001, SPEC-002, SPEC-006]
superseded_by:
---

# ADR-0007 — Estados da sessão e tratamento de falhas de pareamento no cliente Android

## Contexto

A decisão 4 de [ADR-0006](ADR-0006-android-client-architecture.md) (`Accepted`) definiu a máquina de estados do
cliente Android como `Idle` → `Connecting` → `Pairing` → `Active` → (`Reconnecting` → `Active`) → `Ended`, incluindo
falha de pareamento, bloqueio e impressão digital diferente entre os motivos de `Ended`.

Durante a especificação do protocolo e do pareamento ([SPEC-001](../../specs/SPEC-001-session-protocol.md) e
[SPEC-002](../../specs/SPEC-002-connection-pairing-and-session.md)), surgiram duas forças conflitantes com aquela
ordem:

- **Prazo curto de handshake no host:** [SPEC-001](../../specs/SPEC-001-session-protocol.md) limita a 10 s o tempo
  entre a aceitação TCP e a conclusão da autenticação (`SessionAccepted` ou `AuthRejected`), evitando manter sockets
  TCP/TLS abertos enquanto o usuário olha o computador e digita os 6 dígitos do PIN
  ([FR-001](../../product/requirements/FR-001-local-connection.md)).
- **Fluxo de interface para falhas recuperáveis:** ao errar o PIN (`pin_invalid`), usar PIN expirado (`pin_expired`)
  ou sofrer bloqueio por IP (`locked_out`), o usuário precisa permanecer na tela de PIN (com mensagem de erro ou
  contagem regressiva) para corrigir ou aguardar, sem encerrar para uma tela de sessão terminada. Da mesma forma, ao
  detectar impressão digital diferente ([ADR-0004](ADR-0004-pairing-and-session-security.md)), o cliente interrompe a
  conexão antes de enviar `Hello` ou PIN e exibe um diálogo acionável (`"Cancelar"` ou `"Esquecer e parear de novo"`).

Em 2026-12-09, o mantenedor decidiu adotar a ordem `Idle` → `Pairing` → `Connecting` → `Active`/`Ended` e manter
falhas de pareamento, bloqueio e divergência de impressão digital fora de `Ended`. Como um ADR aceito nunca é editado
para alterar uma decisão ([artifacts.md](../../governance/artifacts.md)), esta mudança é registrada neste ADR,
**substituindo exclusivamente a decisão 4 de [ADR-0006](ADR-0006-android-client-architecture.md)**. As demais decisões
de `ADR-0006` (estrutura S2, renderização R1, threads, reconexão, encerramento, texto/teclas e QR Code) permanecem
inalteradas.

## Problema

Em que ordem devem ocorrer a entrada do PIN e a conexão de rede na máquina de estados do cliente Android, e quais
falhas devem levar ao estado `Ended`?

## Alternativas consideradas

### A. Manter a decisão 4 de `ADR-0006` (`Idle` → `Connecting` → `Pairing` → `Active` e falhas de pareamento em `Ended`)

O cliente abre TCP, TLS e `Hello` assim que o usuário confirma o endereço (`Connecting`), e só então abre a tela de
PIN (`Pairing`) com a conexão já aberta; qualquer falha de PIN, bloqueio ou divergência de impressão digital transita
para `Ended`.

- **Vantagens:** preserva `ADR-0006` sem novo ADR; detecta host desligado, versão incompatível ou certificado
  divergente antes de o usuário digitar o PIN.
- **Desvantagens:** mantém uma conexão TCP/TLS aberta aguardando entrada humana, conflitando com o prazo de handshake
  de 10 s de `SPEC-001` (ou obrigando o host a tolerar conexões ociosas pré-autenticação); empurra o usuário para a
  tela `Ended` a cada erro de digitação de PIN ou bloqueio temporário, quebrando o fluxo natural de correção; força
  divergência de impressão digital para `Ended` mesmo quando o diálogo oferece retorno direto ou re-pareamento.

### B. Adotar `Idle` → `Pairing` → `Connecting` → `Active`/`Ended`, reservando `Ended` para encerramentos e incompatibilidades fatais

O usuário informa endereço (`Idle`) e digita o PIN (`Pairing`) antes de qualquer tráfego de rede; ao confirmar os 6
dígitos do PIN, o cliente entra em `Connecting` e executa TCP, TLS 1.3, conferência de impressão digital, `Hello` e
`PairRequest` em sequência imediata. Erros recuperáveis de PIN/bloqueio retornam a `Pairing`; erro de rede,
`session_busy` ou divergência de impressão digital retornam a `Idle` (este último exibindo diálogo com opções).

- **Vantagens:** a rede só é aberta quando o cliente já tem endereço e PIN prontos, concluindo todo o handshake com
  folga dentro dos 10 s e sem sockets ociosos no host; `pin_invalid`, `pin_expired` e `locked_out` exibem feedback e
  contagem regressiva diretamente na tela de PIN; divergência de impressão digital bloqueia qualquer envio e apresenta
  diálogo claro com `"Cancelar"` e `"Esquecer e parear de novo"`; cada estado corresponde a uma tela ou estado visual
  inequívoco na interface.
- **Desvantagens:** falhas de rede (host desligado/IP incorreto), incompatibilidade de versão ou divergência de
  certificado só aparecem depois que o usuário digita o PIN e toca em `"Conectar"`, em vez de logo após informar o
  endereço; substitui parcialmente um ADR aceito, exigindo referência cruzada entre `ADR-0006`, `ADR-0007`,
  `overview.md`, `SPEC-002` e `SPEC-006`.

## Decisão

Adotar a **alternativa B**, substituindo exclusivamente a **decisão 4 ("Estados da sessão")** de
[ADR-0006](ADR-0006-android-client-architecture.md):

1. **Ordem dos estados da sessão no cliente Android:**
   `Idle` → `Pairing` → `Connecting` → `Active` → (`Reconnecting` → `Active`) → `Ended`.
2. **`Pairing` (antes da rede):** o cliente entra em `Pairing` ao confirmar um endereço válido (`IP:porta` manual ou
   via QR Code) e exibe a tela de PIN sem abrir socket de rede.
3. **`Connecting` (sequência de rede):** ao confirmar os 6 dígitos do PIN, o cliente entra em `Connecting`, exibe
   estado visual próprio com opção `"Cancelar"` e executa TCP, TLS 1.3, conferência da impressão digital fixada,
   `Hello` e `PairRequest` dentro do prazo de handshake de [SPEC-001](../../specs/SPEC-001-session-protocol.md).
4. **Falhas que não encerram sessão (fora de `Ended`):**
   - `pin_invalid`, `pin_expired` e `locked_out` retornam de `Connecting` para `Pairing`, mantendo o usuário na tela
     de PIN (com mensagem de erro ou contagem regressiva de bloqueio);
   - cancelamento pelo usuário em `Connecting` interrompe a tentativa e retorna para `Pairing` mantendo o endereço;
   - cancelamento ou volta a partir de `Pairing` retorna para `Idle` mantendo o endereço preenchido;
   - falha de conexão de rede ou `session_busy` retorna de `Connecting` para `Idle` com o endereço preenchido;
   - divergência de impressão digital (em `Connecting` ou `Reconnecting`) fecha a conexão antes de enviar `Hello` ou
     PIN (e descarta o token na reconexão), retorna para `Idle` e exibe o diálogo `"Computador diferente do esperado"`
     com `"Cancelar"` e `"Esquecer e parear de novo"`.
5. **Motivos que levam a `Ended`:** apenas encerramento explícito pelo usuário (`ended_by_client`), encerramento ou
   revogação pelo host (`ended_by_host`, [FR-005](../../product/requirements/FR-005-session-termination.md),
   [RULE-001](../../product/rules/RULE-001-local-authentication-and-revocation.md)), desligamento do host
   (`host_shutdown`), erro de protocolo (`protocol_error`), versão incompatível (`version_incompatible`), nenhum codec
   em comum (`no_common_codec`) e queda sem reconexão (`token_invalid`, tentativas esgotadas ou teto de 30 s atingido).

## Justificativa

- Abrir o socket apenas após a confirmação do PIN concilia o prazo de handshake de 10 s com o tempo humano de leitura
  e digitação do PIN sem deixar conexões pré-autenticação pendentes no host.
- Manter erros de PIN e bloqueio na tela de PIN e divergência de certificado em diálogo sobre `Idle` evita telas
  `Ended` artificiais para uma sessão que não chegou a ser iniciada e alinha a máquina de estados de `:client-core` à
  experiência de uso definida pelo mantenedor.
- A substituição parcial via ADR dedicado preserva a imutabilidade de `ADR-0006` e mantém explícita a rastreabilidade
  da mudança estrutural.

## Consequências

- **Fica mais fácil:** implementar a máquina de estados em `:client-core` com correspondência 1:1 para as telas e
  diálogos de [SPEC-002](../../specs/SPEC-002-connection-pairing-and-session.md) e
  [SPEC-006](../../specs/SPEC-006-session-termination.md), e cumprir o prazo de handshake de 10 s de
  [SPEC-001](../../specs/SPEC-001-session-protocol.md) sem manter sockets ociosos.
- **Fica mais difícil:** erros de rede (IP incorreto ou host fechado) ou divergência de certificado só são descobertos
  depois de o usuário digitar os 6 dígitos do PIN.
- **Impacto em artefatos existentes:**
  - [ADR-0006](ADR-0006-android-client-architecture.md) permanece `Accepted` e não é editado; suas decisões 1–3 e 5–8
    continuam em vigor, enquanto sua decisão 4 passa a ser substituída por este ADR assim que `ADR-0007` for aceito.
  - [SPEC-002](../../specs/SPEC-002-connection-pairing-and-session.md) e
    [SPEC-006](../../specs/SPEC-006-session-termination.md) referenciam `ADR-0007` e dependem da sua aceitação pelo
    mantenedor antes de passarem a `Approved`.
  - [Visão da arquitetura](../overview.md) lista `ADR-0007` na tabela de decisões e será atualizada para `Accepted`
    quando o mantenedor aprovar este ADR.

## Referências

- [FR-001](../../product/requirements/FR-001-local-connection.md), [FR-005](../../product/requirements/FR-005-session-termination.md),
  [RULE-001](../../product/rules/RULE-001-local-authentication-and-revocation.md).
- [ADR-0001](ADR-0001-transport-and-session-protocol.md), [ADR-0004](ADR-0004-pairing-and-session-security.md),
  [ADR-0006](ADR-0006-android-client-architecture.md).
- [SPEC-001](../../specs/SPEC-001-session-protocol.md), [SPEC-002](../../specs/SPEC-002-connection-pairing-and-session.md),
  [SPEC-006](../../specs/SPEC-006-session-termination.md).
