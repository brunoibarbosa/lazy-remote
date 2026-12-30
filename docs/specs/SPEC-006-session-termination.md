---
id: SPEC-006
title: Encerramento e revogação de sessão
status: Implemented
created: 2026-12-09
updated: 2026-12-30
related: [FR-002, FR-005, FR-010, RULE-001, RULE-002, ADR-0001, ADR-0003, ADR-0004, ADR-0005, ADR-0006, ADR-0007, ADR-0012, ADR-0014, SPEC-001, SPEC-002, SPEC-003, SPEC-005, SPEC-007, SPEC-008, SPEC-009, SPEC-011, SPEC-012]
superseded_by:
---

# SPEC-006 — Encerramento e revogação de sessão

## Resumo

Descreve como uma sessão remota é encerrada explicitamente pelo cliente Android ou revogada imediatamente pelo
usuário no host Windows, bem como o desligamento do processo do host, garantindo processamento em até 1 segundo
([FR-005](../product/requirements.md)), revogação imediata sem confirmação adicional no host
([RULE-001](../product/rules.md)), soltura de teclas/botões presos,
invalidação do token, fechamento dos canais de rede e liberação de recursos nos dois lados. Os códigos de `Close` estão
em [SPEC-001](SPEC-001-session-protocol.md).

## Escopo

**Dentro:**

- Encerramento explícito iniciado pelo cliente Android (em `Active` ou `Reconnecting`) e o Voltar do Android durante a
  sessão.
- Revogação local imediata da sessão no host Windows (host permanece rodando e volta para `Waiting` com novo PIN).
- Finalização do processo do host Windows (`Ctrl+C` / sinal de encerramento), encerrando eventual sessão ativa e
  fechando também a porta de escuta.
- Reação de cada lado ao receber `Close` ou detectar queda durante a revogação.
- Prazo máximo de 1 segundo e liberação de recursos (socket, goroutines, `Capturer`, `Encoder`, `MediaCodec`,
  `Surface`, token em memória).
- Tela `Ended` no cliente Android para todos os motivos de encerramento.
- Comportamento quando o aplicativo Android vai para segundo plano ou é fechado pelo sistema.

**Fora:**

- Queda involuntária seguida de reconexão bem-sucedida ([SPEC-001](SPEC-001-session-protocol.md) e
  [SPEC-002](SPEC-002-connection-pairing-and-session.md)).
- Bloqueio por IP e expiração de PIN ([SPEC-002](SPEC-002-connection-pairing-and-session.md)).
- Volta sem PIN e remoção de um celular autorizado ([SPEC-011](SPEC-011-authorized-phones.md)).

## Comportamento

### Encerramento pelo cliente Android

1. O usuário aciona o botão de encerrar ou usa o Voltar do Android na tela de sessão. O botão é o `"Encerrar"` dos
   modos retrato e paisagem ([SPEC-009](SPEC-009-session-screen.md)) ou o `"Encerrar sessão"` que aparece sobre o vídeo
   na falha de captura e, no modo imersivo, em `Reconnecting` ([SPEC-008](SPEC-008-immersive-mode.md)).
2. Em `Active`, o botão pede confirmação (conforme [padrões de interface](../governance/ui-standards.md#ações)); em
   `Reconnecting`, encerra imediatamente ao tocar. O Voltar do Android fecha primeiro o que estiver aberto e sai do modo
   imersivo ([SPEC-009](SPEC-009-session-screen.md#voltar-do-android)). Sem nada disso, pede confirmação nos dois
   estados, porque o gesto pode ser acidental, e nunca sai da tela de sessão sem ela. Com a confirmação aberta, o Voltar
   equivale a `"Cancelar"`.
3. A partir da confirmação ou do toque sem confirmação em `Reconnecting`, o cliente conclui em **≤ 1 segundo**:
   - desativa imediatamente controle de cursor, gestos e teclado virtual, e recolhe o teclado do sistema;
   - cancela a reconexão: a tentativa em andamento, a próxima já marcada e a espera pela rede;
   - envia `Close(ended_by_client)` pela fila de controle se o socket ainda estiver aberto, com prazo de escrita de
     200 ms e sem esperar resposta do host;
   - fecha o socket TCP/TLS, interrompe o decodificador (`MediaCodec` ou decodificador JPEG), libera a `Surface` e
     remove o token da memória;
   - transiciona a sessão para `Ended` com o motivo `ended_by_client` (textos na [Interface](#cliente-android)).

### Reação do host ao `Close(ended_by_client)`

Ao receber `Close(ended_by_client)`, o host conclui em **≤ 1 segundo**:

1. Marca a sessão como encerrada e invalida o token em memória (impedindo qualquer reconexão).
2. Interrompe imediatamente a aplicação de eventos de entrada no executor e executa `ReleaseAll` interno para soltar
   todas as teclas e botões pressionados pela sessão ([ADR-0003](../architecture/adr/ADR-0003-input-event-protocol.md)).
   O que o Windows recusar nessa hora é solto depois ([SPEC-007](SPEC-007-physical-keyboard-and-mouse.md#no-host)).
3. Para o pipeline de vídeo (`Capturer` e `Encoder`).
4. Sinaliza o fim da sessão e fecha o socket da conexão da sessão (sem aguardar drenagem da fila de vídeo).
5. Aguarda o término das goroutines da sessão (leitura, escrita, vídeo, executor de entrada) dentro do prazo de 1 s e
   retorna ao estado `Waiting`, gerando e exibindo um novo PIN ([SPEC-002](SPEC-002-connection-pairing-and-session.md)).

### Revogação imediata no host Windows (sessão encerrada, host continua ativo)

Conforme [RULE-001](../product/rules.md), a revogação é **imediata, sem
confirmação adicional além da ação local do usuário no host**:

- Ação local no terminal do host: tecla `R` (maiúscula ou minúscula), como em
  [SPEC-002](SPEC-002-connection-pairing-and-session.md). Com um celular autorizado, há também a tecla `X`, que faz o
  mesmo e o tira da lista ([SPEC-011](SPEC-011-authorized-phones.md#remover-um-celular-no-computador)).
- Funciona tanto em `Active` quanto em `AwaitingReconnect` (neste caso, invalida imediatamente o token pendente sem
  esperar o fim da janela de 30 s).
- A partir do acionamento, o host conclui em **≤ 1 segundo**:
  1. Marca a sessão como encerrada e invalida o token em memória.
  2. Interrompe imediatamente a aceitação e a aplicação de novos eventos de entrada no executor, e executa `ReleaseAll`
     interno para soltar quaisquer teclas ou botões pressionados pela sessão.
  3. Para o pipeline de vídeo (`Capturer` e `Encoder`).
  4. Se a conexão da sessão ainda estiver aberta, enfileira `Close(ended_by_host)` na fila de controle (sem drenar a
     fila de vídeo) e tenta escrever com prazo de 200 ms, sem aguardar resposta.
  5. Sinaliza o fim da sessão e fecha o socket da conexão da sessão.
  6. Encerra todas as goroutines da sessão e retorna a `Waiting`, gerando e exibindo um novo PIN.
- **Portas e conexões após a revogação (FR-005):** na revogação da sessão (`R`), a conexão ativa da sessão (socket
  TCP/TLS aceito) é fechada em ≤ 1 s e nenhum canal da sessão permanece aberto; conforme
  [FR-005](../product/requirements.md), a porta de escuta TCP do host permanece aberta em
  `Waiting` para aceitar novo pareamento com o novo PIN sem reiniciar o processo. Ao encerrar o processo do host
  (`Ctrl+C`), a porta de escuta também é fechada em ≤ 1 s.

### Finalização do processo do host Windows (`Ctrl+C` / sinal de parada)

- Ao receber `Ctrl+C` (`SIGINT` ou `SIGTERM`):
  - se houver sessão em `Active` ou `AwaitingReconnect`, executa a mesma sequência da revogação usando
    `Close(host_shutdown)` em vez de `Close(ended_by_host)`;
  - fecha também o listener TCP (porta de escuta), libera `Capturer` e `Encoder` (incluindo o processo `ffmpeg`, quando
    o host foi iniciado com `-codec h264`) e finaliza o processo sem gerar novo PIN, tudo em **≤ 1 segundo**.

### Reação do cliente ao encerramento ou revogação pelo host

- Ao receber `Close(ended_by_host)` ou `Close(host_shutdown)`:
  - desativa imediatamente cursor, gestos e teclado virtual;
  - fecha o socket, para o decodificador, libera a `Surface` e limpa o token da memória;
  - **não tenta reconectar** (encerramento explícito invalida a sessão);
  - transiciona para `Ended` exibindo o motivo correspondente.
- **Quando o aviso `Close` se perde na rede durante a revogação:** o cliente detecta a queda (EOF/erro de socket ou
  timeout de 3 s) e entra em `Reconnecting`. Se o host continua rodando, responde `AuthRejected(token_invalid)` à
  primeira tentativa, e o cliente vai a `Ended`. Se o host foi finalizado, a conexão é recusada: é uma tentativa que
  falhou, e o cliente segue a política de [SPEC-002](SPEC-002-connection-pairing-and-session.md) até esgotá-la.
- `Close(replaced)` não encerra a sessão: o cliente o trata como queda ([SPEC-001](SPEC-001-session-protocol.md)).

### Aplicativo Android em segundo plano ou fechado pelo sistema

O vídeo é pausado como em [SPEC-003](SPEC-003-screen-streaming.md) e a sessão continua enquanto o Android permitir:

- **App vai para segundo plano (`onStop`):** o cliente solta eventual arrastar/modificadores ativos (`ReleaseAll`),
  envia `VideoPause`, libera `MediaCodec` e `Surface`, e mantém o canal de controle enquanto o Android permitir. Ao
  voltar ao primeiro plano com a sessão ainda ativa, recria `MediaCodec`/`Surface` e envia `VideoResume` +
  `KeyframeRequest`. Uma pausa feita pelo usuário continua até ele retomar ([SPEC-003](SPEC-003-screen-streaming.md)).
  Se o sistema suspender a rede em segundo plano, o timeout de 3 s dispara o fluxo normal de queda/reconexão. Uma
  conexão que volta com o app ainda em segundo plano é pausada na hora.
- **App encerrado pelo usuário na lista de recentes (`onDestroy`):** envia `Close(ended_by_client)` em melhor esforço e
  fecha o socket imediatamente.

## Cenários

### Cenário 1 — Encerramento pelo cliente Android

- **Dado** uma sessão `Active` com transmissão de vídeo e controle ativos
- **Quando** o usuário toca em `"Encerrar"` e confirma no diálogo
- **Então** em até 1 segundo o cliente desativa a entrada, envia `Close(ended_by_client)`, fecha o socket, libera o
  decodificador e a `Surface`, descarta o token e mostra a tela `"Sessão encerrada"`; o host solta teclas/botões
  presos, para o vídeo, invalida o token, fecha o socket da sessão e volta a `Waiting` com novo PIN

### Cenário 2 — Revogação imediata no host Windows com tecla presa

- **Dado** uma sessão `Active` com a tecla `Ctrl` pressionada e um `VideoFrame` pendente na fila de vídeo do host
- **Quando** o usuário pressiona `R` no terminal do host
- **Então** sem pedir confirmação, em até 1 segundo o host invalida o token, impede a aplicação de qualquer evento
  recebido depois, solta `Ctrl`, para o vídeo, envia `Close(ended_by_host)` antes da fila de vídeo, fecha o socket da
  sessão e volta a `Waiting` com novo PIN; o cliente exibe `"Sessão encerrada pelo computador"` e não tenta reconectar

### Cenário 3 — Revogação no host durante `AwaitingReconnect`

- **Dado** o host em `AwaitingReconnect` (faltando 20 s na janela de reconexão)
- **Quando** o usuário pressiona `R` no terminal do host
- **Então** o host invalida imediatamente o token e volta a `Waiting` com novo PIN; uma tentativa subsequente de
  `ResumeRequest` com o token antigo recebe `AuthRejected(token_invalid)`

### Cenário 4 — Finalização do host com `Ctrl+C`

- **Dado** uma sessão `Active` no host
- **Quando** o usuário pressiona `Ctrl+C` no terminal do host
- **Então** em até 1 segundo o host solta teclas/botões presos, envia `Close(host_shutdown)`, fecha a conexão da sessão
  e a porta de escuta TCP, libera os adaptadores e encerra o processo; o cliente exibe `"Computador desconectado"`

### Cenário 5 — Encerramento simultâneo nos dois lados

- **Dado** uma sessão `Active`
- **Quando** o cliente confirma `"Encerrar sessão"` e o usuário no host pressiona `R` no mesmo instante
- **Então** ambos os lados encerram em até 1 segundo sem erro adicional, liberam seus recursos, invalidam o token e o
  host volta a `Waiting` com novo PIN

### Cenário 6 — Revogação com escrita bloqueada na rede

- **Dado** uma sessão `Active` cujo socket de rede do cliente parou de responder (escrita bloqueada)
- **Quando** o usuário pressiona `R` no terminal do host
- **Então** o host invalida o token, solta teclas presas e interrompe a entrada imediatamente, aguarda no máximo 200 ms
  para enviar `Close(ended_by_host)`, fecha o socket à força e conclui o encerramento em menos de 1 segundo

### Cenário 7 — Voltar do Android durante a sessão

- **Dado** uma sessão `Active`, no modo retrato e sem nada aberto sobre a tela
- **Quando** o usuário usa o Voltar do Android
- **Então** o diálogo `"Encerrar sessão?"` aparece e a sessão continua; outro Voltar fecha o diálogo, e só
  `"Encerrar sessão"` encerra

## Critérios de aceite

| ID | Critério | Requisitos | Verificação |
|---|---|---|---|
| AC-1 | Ao encerrar no cliente, o envio de `Close(ended_by_client)`, fechamento do socket, desativação de entrada, liberação do decodificador/`Surface`, descarte do token e transição para `Ended` concluem em ≤ 1 s. | FR-005, ADR-0001, ADR-0006 | Prazo do `Close`: teste de `:client-core`. Restante: validação no aparelho (`VAL`), até existir teste ([roadmap](../product/roadmap.md#diferenças-entre-o-código-e-as-especificações)) |
| AC-2 | Ao acionar a revogação no host (`R`), sem confirmação adicional: o token é invalidado, nenhum evento de entrada posterior é aplicado no `Injector`, todas as teclas e botões pressionados são soltos, `Close(ended_by_host)` é enviado pela fila de controle antes da fila de vídeo, o socket da sessão fecha e todas as goroutines terminam em ≤ 1 s, retornando o host a `Waiting` com novo PIN. | FR-005, RULE-001, ADR-0001, ADR-0003, ADR-0004, ADR-0005 | Teste de integração no host com `net.Pipe`, relógio e `Injector` simulados |
| AC-3 | Ao acionar `R` durante `AwaitingReconnect`, o token é invalidado imediatamente e `ResumeRequest` subsequente recebe `AuthRejected(token_invalid)`. | RULE-001, ADR-0004 | Teste de integração no host |
| AC-4 | Ao receber `Close(ended_by_client)`, o host invalida o token, solta teclas/botões presos, para o vídeo, fecha o socket da sessão e retorna a `Waiting` com novo PIN em ≤ 1 s. | FR-005, ADR-0001, ADR-0003 | Teste de integração no host |
| AC-5 | Ao finalizar o host (`Ctrl+C`), o host envia `Close(host_shutdown)`, fecha a conexão da sessão, fecha a porta de escuta TCP e libera todos os adaptadores em ≤ 1 s. | FR-005, ADR-0005 | Teste de integração do ciclo de vida do servidor em `host-windows` |
| AC-6 | Ao receber `Close(ended_by_host)` ou `Close(host_shutdown)`, o cliente desativa entrada, fecha socket, libera recursos, limpa o token, não tenta reconectar e entra em `Ended` com o motivo correto. | FR-005, RULE-001, ADR-0006 | Estado e token: teste de unidade em `:client-core`. Motivo, entrada e recursos: revisão do código, até existir teste ([roadmap](../product/roadmap.md#diferenças-entre-o-código-e-as-especificações)) |
| AC-7 | Com escrita no socket travada (simulada bloqueando além de 200 ms), o encerramento/revogação ainda conclui, fecha o socket e libera os recursos em ≤ 1 s. | FR-005, ADR-0001 | Teste com conexão simulada bloqueante, no host e em `:client-core` |
| AC-8 | Dois `Close` cruzados encerram os dois lados em ≤ 1 s sem erro espúrio nem vazamento de goroutines/corrotinas. | FR-005, ADR-0001 | Teste de integração com `net.Pipe` |
| AC-9 | Nenhum teste automatizado desta especificação usa rede real ou `SendInput` real. | RULE-002, ADR-0005 | Verificação automática em `scripts/verify.sh` e revisão |
| AC-10 | Encerramento pelo cliente, revogação imediata no host (`R`) e finalização do host (`Ctrl+C`) funcionam em ≤ 1 s no ambiente real do mantenedor, sem deixar conexões ou portas indevidas abertas. | FR-005, RULE-001 | Validação manual registrada (`VAL`) |
| AC-11 | O Voltar do Android na tela de sessão, sem nada aberto e fora do modo imersivo, abre a confirmação em `Active` e em `Reconnecting`, sem encerrar nem sair da tela; com a confirmação aberta, equivale a `"Cancelar"`; em `Ended`, volta à tela inicial sem conectar. | FR-005 | Teste de unidade da decisão em `:client-core` e validação no aparelho (`VAL`) |
| AC-12 | Com o app em segundo plano, o vídeo fica pausado, inclusive na conexão que volta nesse período. Ao voltar ao primeiro plano, o cliente envia `VideoResume` e `KeyframeRequest`, salvo se a pausa for do usuário. | FR-002, ADR-0006 | Teste de unidade em `:client-core`; recursos liberados, no aparelho (`VAL`) |
| AC-13 | Nas telas de fim de sessão, um computador com nome aparece por ele no lugar do endereço; sem nome, pelo endereço. | FR-005 | Teste de unidade da escolha do texto em `:client-core` e validação no aparelho (`VAL`) |
| AC-14 | `"Conectar de novo"` com um computador conhecido que autorizou o celular vai direto a `"Conectando"`; com um que não autorizou, abre a tela de PIN. Sem computador conhecido, abre `"Digitar endereço"` com o endereço preenchido. | FR-001, FR-010 | Teste de unidade da decisão em `:client-core` e validação no aparelho (`VAL`) |

## Casos-limite

- **Eventos de entrada já em trânsito no buffer TCP quando o host revoga:** assim que a revogação marca a sessão como
  encerrada, o executor de entrada descarta qualquer evento ainda na fila sem chamar `Injector`.
- **`R` e pedido de reconexão ao mesmo tempo:** a revogação vence; o pedido recebe `token_invalid`.
- **Pressionar `R` no terminal do host quando está em `Waiting` (sem sessão):** ignorado sem efeito e sem trocar o PIN
  atual.
- **Cancelar pelo cliente durante `Pairing` ou `Connecting`:** em `Pairing`, volta a `Idle`; em `Connecting`, cancela
  a tentativa de conexão imediatamente e retorna a `Pairing` mantendo o endereço (sem entrar em `Ended`), conforme
  [ADR-0007](../architecture/adr/ADR-0007-client-session-states.md) e
  [SPEC-002](SPEC-002-connection-pairing-and-session.md). Em uma entrada sem PIN, retorna a `Idle`
  ([SPEC-011](SPEC-011-authorized-phones.md#entrar-sem-pin)).
- **Botão de encerrar durante `Reconnecting`:** interrompe imediatamente o laço de tentativas de reconexão, também
  durante a espera pela rede, limpa o token e vai para `Ended` sem pedir confirmação.
- **Reconexão concluída com a confirmação aberta:** o diálogo continua aberto e vale para a sessão retomada.
- **Voltar do Android em `Ended`:** volta à tela inicial, sem conectar de novo.
- **Voltar com o teclado do celular aberto:** o Android usa o primeiro Voltar para recolher o teclado
  ([SPEC-005](SPEC-005-virtual-keyboard.md#ocultar-o-teclado)); o seguinte abre a confirmação.
- **Perda do quadro `Close(ended_by_host)` por queda simultânea da rede:** o cliente percebe a queda e, ao tentar
  reconectar com o token já invalidado, recebe `token_invalid` e vai a `Ended`.
- **Processo `ffmpeg` travado durante `Ctrl+C` (host iniciado com `-codec h264`):** o host fecha o `stdin` do processo
  e, se ele não encerrar em 300 ms, força o término para respeitar o limite total de 1 s.

## Erros

| Situação | O usuário vê | Estado |
|---|---|---|
| Falha ao enviar `Close` (socket já caído ou timeout de 200 ms) | Nenhum erro técnico; fluxo normal de encerramento | Socket fechado à força; token invalidado; recursos liberados em ≤ 1 s |
| Erro ao liberar `MediaCodec` no Android | Nenhum erro técnico; registrado em log local sem dados pessoais | Cliente em `Ended`; socket fechado e token limpo |
| Revogação no host com `Close` perdido na rede | Cliente tenta reconectar uma vez, recebe token inválido e mostra `"A conexão com o computador caiu. Peça um novo PIN no computador para conectar de novo."` ou, com um celular autorizado, o texto da [SPEC-011](SPEC-011-authorized-phones.md#aplicativo) | Cliente em `Ended`; host já em `Waiting` com novo PIN |
| Erro de protocolo que força encerramento ([SPEC-001](SPEC-001-session-protocol.md)) | Cliente: `"A sessão foi encerrada por uma falha de comunicação. Tente conectar de novo."` | Cliente em `Ended`; ambos fecham socket, invalidam token e soltam teclas presas |

## Interface

- **Aprovação:** terminal do host aprovado pelo mantenedor em 2026-12-09; telas do aplicativo, em 2026-12-24; o nome do
  computador no lugar do endereço e o destino de `"Conectar de novo"` com um computador conhecido, em 2026-12-26.
- **Referência externa:** documento do OpenPencil do mantenedor, página "App Android".

### Host (terminal)

Consistente com [SPEC-002](SPEC-002-connection-pairing-and-session.md):

- Em `Active`: exibe `R  encerrar a sessão agora` e `Ctrl+C  sair (encerra a sessão)`. Com um celular autorizado, o
  texto de `R` muda e aparece `X` ([SPEC-011](SPEC-011-authorized-phones.md#terminal-do-host)).
- Em `AwaitingReconnect`: exibe `R encerra agora` e `Ctrl+C  sair (encerra a sessão)`.
- Ao pressionar `R` (sem pergunta de confirmação, por `RULE-001`): exibe `"Sessão encerrada pelo computador."` e em
  seguida passa à visualização `Waiting` com o novo PIN.
- Ao receber encerramento do cliente: exibe `"Sessão encerrada pelo celular."` e passa à visualização `Waiting` com o
  novo PIN.
- Ao pressionar `Ctrl+C`: exibe `"Encerrando o Lazy Remote…"` e finaliza o processo.

### Cliente (Android)

**Diálogo de confirmação de encerramento** (aberto pelo botão de encerrar em `Active` ou pelo Voltar do Android; segue
os [padrões de interface](../governance/ui-standards.md#ações)):

- Título: `"Encerrar sessão?"`
- Texto: `"A visualização da tela e o controle do computador serão interrompidos. Para voltar, será preciso usar um novo
  PIN."` Com um celular autorizado, vale o texto da [SPEC-011](SPEC-011-authorized-phones.md#aplicativo).
- Ação secundária: `"Cancelar"`
- Ação primária/destrutiva: `"Encerrar sessão"`

**Tela `"Sessão encerrada"` (`Ended`):**

- Ícone neutro (quando encerrada pelo usuário) ou ícone de aviso (quando encerrada pelo host, erro ou queda).
- Título e texto conforme o motivo:

| Motivo | Título | Texto | Ação primária |
|---|---|---|---|
| `ended_by_client` | `"Sessão encerrada"` | `"Você encerrou a conexão com 192.168.0.10:47321."` | `"Conectar de novo"` |
| `ended_by_host` | `"Sessão encerrada pelo computador"` | `"A sessão foi encerrada diretamente no computador 192.168.0.10:47321."` | `"Conectar de novo"` |
| `host_shutdown` | `"Computador desconectado"` | `"O Lazy Remote foi fechado no computador 192.168.0.10:47321."` | `"Conectar de novo"` |
| Queda sem reconexão / `token_invalid` | `"Conexão perdida"` | `"A conexão com o computador caiu. Peça um novo PIN no computador para conectar de novo."` ou, com um celular autorizado, os textos da [SPEC-011](SPEC-011-authorized-phones.md#aplicativo) | `"Conectar de novo"` |
| `protocol_error` | `"Erro de comunicação"` | `"A sessão foi encerrada por uma falha de comunicação. Tente conectar de novo."` | `"Conectar de novo"` |
| `version_incompatible` | `"Versões incompatíveis"` | `"O Lazy Remote do computador e o do celular são de versões diferentes. Atualize os dois."` | `"Voltar ao início"` |
| `no_common_codec` | `"Formato de vídeo incompatível"` | `"O computador e o celular não encontraram um formato de vídeo em comum."` | `"Voltar ao início"` |

- Um computador com nome aparece por ele nesses textos, no lugar do endereço: `"Você encerrou a conexão com
  DESKTOP-SALA."` Com dois computadores de mesmo nome, vale a
  [SPEC-012](SPEC-012-known-computers.md#nome-do-computador).
- Uma conexão com um certificado diferente do esperado é fechada sem enviar nada do protocolo. Quando cabe o aviso
  `"Computador diferente do esperado"` da [SPEC-002](SPEC-002-connection-pairing-and-session.md#cliente-android), o
  cliente volta a `Idle`, sem entrar em `Ended`, conforme
  [ADR-0007](../architecture/adr/ADR-0007-client-session-states.md). Na reconexão, o aviso só vem quando as tentativas
  terminam.
- `"Conectar de novo"` com um computador conhecido é como escolhê-lo na lista
  ([SPEC-012](SPEC-012-known-computers.md#conectar-a-um-computador-conhecido)): vai direto a `"Conectando"` se ele
  autorizou o celular e, se não, abre a tela de PIN. Sem computador conhecido, abre `"Digitar endereço"` com o endereço
  preenchido.
- `"Voltar ao início"` e o Voltar do Android abrem a tela inicial
  ([SPEC-012](SPEC-012-known-computers.md#tela-inicial)).
- **Acessibilidade:** foco inicial no título do diálogo/tela; áreas de toque ≥ 48 dp; ícones com texto alternativo;
  nenhuma diferenciação de motivo depende só de cor.

## Histórico

- 2026-12-23 — Encerramento pelo cliente, Cenário 7, AC-11, Casos-limite — o Voltar do Android abre a confirmação
- 2026-12-23 — Encerramento, Revogação, Segundo plano — prazos e comportamento em uso confirmados
- 2026-12-23 — Reação do cliente, AC-1, Casos-limite — host fechado segue as tentativas; `R` vence a reconexão
- 2026-12-23 — Segundo plano, AC-12 — conexão que volta em segundo plano é pausada na hora
- 2026-12-24 — Encerramento, Revogação, Cenário 7, AC-11, Casos-limite, Interface — telas novas e volta sem PIN
- 2026-12-26 — Encerramento pelo cliente, Casos-limite — encerrar também cancela a espera pela rede
- 2026-12-26 — Interface, AC-13, AC-14 — nome do computador no fim, volta a um conhecido e aviso na reconexão
