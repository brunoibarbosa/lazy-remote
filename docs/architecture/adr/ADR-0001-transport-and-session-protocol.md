---
id: ADR-0001
title: Transporte e protocolo de sessão entre host e cliente
status: Accepted
created: 2026-12-09
updated: 2026-12-09
related: [FR-001, FR-002, FR-003, FR-004, FR-005, NFR-001, RULE-001, RULE-002, ADR-0002, ADR-0003, ADR-0004]
superseded_by:
---

# ADR-0001 — Transporte e protocolo de sessão entre host e cliente

## Contexto

O host Windows (Go) e o cliente Android (Kotlin) trocam, durante uma sessão, três tipos de tráfego com exigências
diferentes:

- **Vídeo** do host para o cliente: volume alto (centenas de kB a alguns MB por segundo), tolerante a descarte de
  quadros antigos, mas não a atraso acumulado ([FR-002](../../product/requirements/FR-002-screen-transmission-and-visualization.md),
  [NFR-001](../../product/requirements/NFR-001-interactivity-latency-and-responsiveness.md): vídeo ≤ 100 ms, ≥ 20 fps).
- **Entrada** do cliente para o host: volume baixo, sensível a latência (≤ 50 ms) e com perda zero de eventos
  confirmados ([FR-003](../../product/requirements/FR-003-touch-cursor-control.md),
  [FR-004](../../product/requirements/FR-004-virtual-keyboard-and-special-keys.md)).
- **Controle** nos dois sentidos: pareamento, encerramento em até 1 s
  ([FR-005](../../product/requirements/FR-005-session-termination.md)), aviso de revogação
  ([RULE-001](../../product/rules/RULE-001-local-authentication-and-revocation.md)), heartbeat e medição de tempo.

Restrições: somente LAN, sem servidor externo ([FR-001](../../product/requirements/FR-001-local-connection.md));
host em Go sem CGO; endereço informado manualmente ou por QR Code, sem descoberta automática; testes sem rede real
nem entrada real ([RULE-002](../../product/rules/RULE-002-test-input-isolation.md)).

## Problema

Qual transporte e qual enquadramento de mensagens usar entre host e cliente, como multiplexar vídeo, entrada e
controle, e como tratar quedas e reconexão?

## Alternativas consideradas

### A. Uma conexão TCP por sessão, com enquadramento binário próprio

Uma única conexão TCP full-duplex, com `TCP_NODELAY` nos dois lados. Cada mensagem é um quadro
`[tipo:u8][flags:u8][tamanho:u32 big-endian][payload]`. Vídeo, entrada e controle compartilham a conexão,
distinguidos pelo tipo.

- Vantagens: só biblioteca padrão nos dois lados (`net` em Go, `java.net.Socket` no Android); entrega ordenada e
  confiável, o que atende "0% de perda" sem retransmissão própria; a entrada vai no sentido cliente → host e não
  disputa banda com o vídeo, que vai no sentido oposto; uma só conexão para autenticar, cifrar e fechar.
- Desvantagens: bloqueio de cabeça de fila no sentido host → cliente (um quadro grande atrasa mensagens de controle
  enviadas depois dele); perda de pacote no Wi-Fi atrasa tudo o que vem depois até a retransmissão; formato próprio
  precisa de especificação e testes de contrato.

### B. WebSocket (sobre TCP) com mensagens binárias

- Vantagens: enquadramento pronto; bibliotecas maduras no Android (OkHttp); fácil de inspecionar com ferramentas.
- Desvantagens: mesmas limitações de TCP da alternativa A; acrescenta handshake HTTP, mascaramento obrigatório no
  sentido cliente → servidor e uma dependência no host (a biblioteca padrão do Go não tem servidor WebSocket);
  nenhum ganho real, já que não há navegador nem proxy no caminho.

### C. UDP próprio (ou RTP) para vídeo e TCP para controle e entrada

- Vantagens: sem bloqueio de cabeça de fila no vídeo; perda de um pacote não atrasa os quadros seguintes.
- Desvantagens: exige fragmentação, reordenação, controle de congestionamento e recuperação de quadros de
  referência H.264 próprios; duas portas para expor no firewall e duas superfícies para autenticar e cifrar (DTLS);
  complexidade muito maior para um ganho que só aparece com perda relevante, fora da condição de medição de
  NFR-001 (rede sem tráfego concorrente pesado).

### D. WebRTC

- Vantagens: transporte de mídia de baixa latência com controle de congestionamento e cifragem prontos.
- Desvantagens: pilha grande (ICE, DTLS, SRTP, SCTP); no host Go exigiria uma dependência pesada; no Android, a
  biblioteca nativa do WebRTC; muito acima do necessário para LAN com endereço conhecido.

## Decisão

Adotar a **alternativa A**: uma conexão TCP por sessão, protegida por TLS conforme [ADR-0004](ADR-0004-pairing-and-session-security.md),
com enquadramento binário próprio e as regras abaixo. O contrato exato (tipos, campos, códigos de erro) será
especificado em uma `SPEC` de protocolo antes da implementação.

1. **Quadro:** `tipo (u8)`, `flags (u8)`, `tamanho do payload (u32, big-endian)`, `payload`. Tamanho máximo de
   payload fixado na SPEC; quadro acima do máximo encerra a conexão com erro de protocolo.
2. **Handshake de versão:** a primeira mensagem de cada lado declara a versão do protocolo e as capacidades
   (codecs de vídeo aceitos, conforme [ADR-0002](ADR-0002-video-pipeline.md)). Versão incompatível encerra a conexão
   com motivo explícito, antes de qualquer pareamento.
3. **Famílias de mensagens:** controle (handshake, pareamento, token, encerramento, erro), vídeo (configuração do
   fluxo, quadro, pedido de quadro-chave, posição do cursor), entrada (conforme [ADR-0003](ADR-0003-input-event-protocol.md)),
   tempo (ping/pong com carimbos de relógio monotônico).
4. **Prioridade no envio do host:** o escritor do host mantém duas filas — controle (sem limite prático, sempre
   drenada primeiro) e vídeo (capacidade de um quadro codificado pendente). Quando há quadro de vídeo pendente, o
   próximo é descartado antes da codificação, conforme ADR-0002. Mensagens de controle nunca são descartadas.
5. **Entrada sem descarte:** eventos de entrada têm número de sequência; o host confirma cumulativamente o último
   número aplicado. A confirmação é a base da medição de perda de NFR-001.
6. **Heartbeat:** cada lado envia ping a cada 1 s quando não enviou nada no intervalo; sem receber nada por 3 s, a
   conexão é considerada caída. Valores podem ser ajustados na SPEC.
7. **Encerramento:** encerramento explícito envia a mensagem de encerramento com motivo e fecha o socket sem
   esperar resposta; o lado que recebe fecha o seu. A meta de 1 s de FR-005 é atendida porque não há espera por
   confirmação nem por drenagem da fila de vídeo.
8. **Reconexão:** uma queda (sem mensagem de encerramento) permite ao cliente reabrir a conexão e apresentar o token
   de sessão de ADR-0004, sem novo PIN, dentro de uma janela de reconexão. Encerramento explícito ou revogação
   invalida o token e impede reconexão. Eventos de entrada não confirmados antes da queda **não são reenviados**
   (ver ADR-0003).
9. **Porta:** uma única porta TCP no host, com valor padrão definido na SPEC e configurável. O endereço exibido e
   codificado no QR Code é `IP:porta`.

## Justificativa

- TCP com enquadramento próprio é o mínimo que atende os requisitos usando só bibliotecas padrão nos dois lados, o
  que mantém o host sem CGO e sem dependências de rede.
- O sentido crítico para a latência de entrada (cliente → host) não compete com o vídeo, então o bloqueio de cabeça
  de fila do TCP afeta só o vídeo e as mensagens de controle do host, e é contido pela fila de vídeo com capacidade
  de um quadro.
- A confiabilidade do TCP dá "0% de perda" com sessão estável sem retransmissão própria; a confirmação por
  sequência permite medir isso.
- UDP e WebRTC resolvem um problema (perda alta em rede congestionada) que está fora da condição de medição do MVP,
  a um custo de complexidade e dependências desproporcional.
- WebSocket não traz benefício em LAN sem navegador e acrescenta dependência no host.

## Consequências

- Fica mais fácil: uma conexão para autenticar, cifrar, monitorar e fechar; testes de contrato do protocolo rodam
  com `net.Pipe` (Go) e fluxos em memória (Kotlin), sem rede real.
- Fica mais difícil: em Wi-Fi com perda, o vídeo pode acumular atraso por retransmissão TCP; a mitigação é a fila de
  vídeo de um quadro e o descarte antes da codificação. Se a validação mostrar que isso não basta, um novo ADR pode
  separar o vídeo em UDP sem mudar as mensagens de entrada e controle.
- O formato binário próprio precisa de uma `SPEC` de protocolo e de uma bateria de testes de contrato aplicada às
  implementações Go e Kotlin, com dados de referência gravados (bytes de quadros) compartilhados entre as duas.
- **Pendente de SPEC:** o que o host faz quando um cliente apresenta um token válido enquanto a conexão
  anterior com o mesmo token ainda é considerada ativa (antes do timeout de 3 s): fechar a antiga e aceitar a nova,
  ou recusar até o timeout. Em qualquer caso, só uma conexão por token fica ativa ([ADR-0004](ADR-0004-pairing-and-session-security.md)).
- Valores numéricos deste ADR (heartbeat, timeout, janela de reconexão, tamanho máximo de quadro, porta padrão) são
  propostas iniciais a fixar na SPEC.
- Na primeira execução, o Windows pode pedir ao usuário que libere a porta no firewall. O comportamento exato do
  aviso não foi observado neste projeto e deve ser registrado na validação.

## Referências

- [FR-001](../../product/requirements/FR-001-local-connection.md), [FR-002](../../product/requirements/FR-002-screen-transmission-and-visualization.md),
  [FR-003](../../product/requirements/FR-003-touch-cursor-control.md), [FR-004](../../product/requirements/FR-004-virtual-keyboard-and-special-keys.md),
  [FR-005](../../product/requirements/FR-005-session-termination.md), [NFR-001](../../product/requirements/NFR-001-interactivity-latency-and-responsiveness.md),
  [RULE-001](../../product/rules/RULE-001-local-authentication-and-revocation.md), [RULE-002](../../product/rules/RULE-002-test-input-isolation.md).
- [ADR-0002](ADR-0002-video-pipeline.md), [ADR-0003](ADR-0003-input-event-protocol.md), [ADR-0004](ADR-0004-pairing-and-session-security.md).
- RFC 9293 (TCP) e o algoritmo de Nagle, desativado por `TCP_NODELAY` (documentado).
