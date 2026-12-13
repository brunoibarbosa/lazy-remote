---
id: ADR-0006
title: Arquitetura do cliente Android
status: Accepted
created: 2026-12-09
updated: 2026-12-12
related: [FR-001, FR-002, FR-003, FR-004, FR-005, NFR-001, RULE-001, RULE-002, ADR-0001, ADR-0002, ADR-0003, ADR-0004]
superseded_by:
---

# ADR-0006 — Arquitetura do cliente Android

## Contexto

O cliente Android (`android-app/`, Kotlin e Jetpack Compose) conecta por `IP:porta` ou QR Code e PIN
([FR-001](../../product/requirements/FR-001-local-connection.md)), exibe o vídeo
([FR-002](../../product/requirements/FR-002-screen-transmission-and-visualization.md)), interpreta gestos nos modos
Trackpad e Toque Direto, incluindo pinça para zoom local e deslocamento da visualização
([FR-003](../../product/requirements/FR-003-touch-cursor-control.md)), oferece teclado virtual e barra de teclas
especiais ([FR-004](../../product/requirements/FR-004-virtual-keyboard-and-special-keys.md)), encerra a sessão em até
1 s ([FR-005](../../product/requirements/FR-005-session-termination.md)) e mostra a sessão encerrada pelo host
([RULE-001](../../product/rules/RULE-001-local-authentication-and-revocation.md)).

Forças:

- Latência ([NFR-001](../../product/requirements/NFR-001-interactivity-latency-and-responsiveness.md)): decodificação
  e exibição dentro do orçamento da [ADR-0002](ADR-0002-video-pipeline.md); entrada ≤ 50 ms.
- Rede e decodificação nunca na thread da interface ([padrões de código](../../governance/coding-standards.md)).
- Testes sem rede real e sem entrada real ([RULE-002](../../product/rules/RULE-002-test-input-isolation.md)); lógica
  testável em JVM, sem emulador.
- Decisões já propostas: TCP + TLS com quadros próprios ([ADR-0001](ADR-0001-transport-and-session-protocol.md),
  [ADR-0004](ADR-0004-pairing-and-session-security.md)); gestos interpretados no cliente e enviados como eventos de
  baixo nível ([ADR-0003](ADR-0003-input-event-protocol.md)); `MediaCodec` para `SurfaceView` (ADR-0002).

## Problema

Como estruturar o cliente Android em módulos e camadas, renderizar o vídeo com baixa latência permitindo zoom e
deslocamento, e tratar perda de conexão e reconexão?

## Alternativas consideradas

### Estrutura

#### S1. Módulo único `:app`

- Vantagens: mais simples de configurar.
- Desvantagens: lógica de protocolo, sessão e gestos fica junto de classes Android; testes tendem a depender de
  Robolectric ou emulador; nada impede a interface de chamar a rede diretamente.

#### S2. Módulos Gradle: `:protocol` e `:client-core` em Kotlin/JVM puro, `:app` como módulo Android

- Vantagens: protocolo, máquina de estados da sessão, reconexão, reconhecimento de gestos e conversão de coordenadas
  são testados em JVM, rápidos e sem aparelho; a fronteira com Android fica explícita no `:app`; o mesmo `:protocol`
  recebe os dados de referência compartilhados com o host.
- Desvantagens: três módulos para configurar desde o início.

#### S3. Modularização por funcionalidade (`:feature:pairing`, `:feature:session`, ...)

- Desvantagens: granularidade acima do necessário para um aplicativo de poucas telas; descartada pelo
  [princípio 12](../../governance/principles.md).

### Renderização

#### R1. `SurfaceView` embutido no Compose (`AndroidView`), zoom e deslocamento pelo tamanho e posição do `SurfaceView`

- Vantagens: caminho de menor latência documentado (ADR-0002).
- Desvantagens: o `SurfaceView` é uma camada separada; transformações de matriz não se aplicam a ele, então zoom e
  deslocamento são feitos mudando tamanho e posição dentro de um contêiner recortado. Comportamento visual durante
  a pinça não foi observado neste projeto.

#### R2. `TextureView` com matriz de transformação

- Vantagens: zoom e deslocamento por matriz, integrados à composição da interface.
- Desvantagens: um quadro a mais de latência e mais consumo (documentado).

## Decisão

1. **Estrutura S2:**
   - `:protocol` (Kotlin/JVM): quadros e mensagens da ADR-0001, sem I/O; bateria de contrato com os mesmos dados de
     referência do host.
   - `:client-core` (Kotlin/JVM): máquina de estados da sessão, política de reconexão, pareamento (PIN, token,
     impressão digital fixada como porta de armazenamento), reconhecimento de gestos dos dois modos, conversão
     toque → pixel do quadro com zoom e deslocamento, curva do trackpad e fila de eventos com sequência. Portas para
     conexão, relógio, armazenamento e decodificador.
   - `:app` (Android): Compose (telas, estados, teclado e barra de teclas especiais), adaptadores de socket TLS,
     `MediaCodec`, `SurfaceView`, câmera para QR Code e armazenamento local da impressão digital.
2. **Renderização R1:** `SurfaceView` com `MediaCodec` (H.264) ou desenho de bitmap (JPEG), sempre o quadro mais
   recente, sem buffer de reprodução. A superfície fica sempre limitada à área útil do vídeo, abaixo da barra: ela é
   uma camada separada e não é recortada pelos pais. O zoom e o deslocamento são aplicados ao **conteúdo**: no JPEG, o
   bitmap é desenhado no canvas com escala e origem da câmera, recortado pelo canvas; no H.264, o `MediaCodec` desenha
   direto na superfície e o vídeo fica em `1,0×`, porque ampliar exigiria crescer a superfície ou trocar por
   `SurfaceTexture`/`TextureView`. Cursor desenhado pelo cliente sobre o vídeo, a partir da mensagem de posição
   da ADR-0002. A troca por `TextureView` exige novo ADR.
3. **Threads:** corrotinas; leitura e escrita de rede em `Dispatchers.IO`; decodificação em thread própria do
   decodificador; estado exposto à interface por `StateFlow`. A interface nunca faz I/O.
4. **Estados da sessão:** `Idle` → `Connecting` → `Pairing` → `Active` → (`Reconnecting` → `Active`) → `Ended`, com
   motivo de encerramento (pelo usuário, pelo host, falha de pareamento, bloqueio, impressão digital diferente,
   versão incompatível, queda sem reconexão).
5. **Reconexão:** ao detectar queda (heartbeat da ADR-0001), o cliente entra em `Reconnecting`, desativa a entrada,
   descarta eventos não confirmados (ADR-0003) e tenta reconectar com o token, com espera crescente e **número
   limitado de tentativas** dentro da janela de reconexão. Esgotadas as tentativas ou recusado o token, vai para
   `Ended` e o usuário precisa de um novo PIN. Após reconectar, pede quadro-chave.
6. **Encerramento:** o botão de encerrar envia a mensagem de encerramento, fecha o socket, para o decodificador e
   libera a `Surface`, sem esperar resposta do host. Aviso de encerramento ou revogação recebido do host leva a
   `Ended` com o motivo exibido.
7. **Texto e teclas:** texto do teclado do sistema (IME) vira eventos `Text`; a barra de teclas especiais e os
   modificadores viram eventos `Key` (ADR-0003). Como capturar o texto do IME sem perder caracteres (texto em
   composição, sugestões, apagar) é detalhado na SPEC e verificado em teste.
8. **QR Code:** leitura pela câmera somente do conteúdo `IP:porta` (FR-001). A biblioteca de leitura é escolhida e
   avaliada na SPEC ou no plano.

## Justificativa

- S2 separa o que é lógica pura (testável em JVM, compartilhando dados de referência com o host) do que depende do
  Android, com o menor número de módulos que garante essa fronteira.
- R1 favorece a latência, que é a métrica central do produto; R2 continua disponível se a validação mostrar
  problema.
- Reconexão com limite de tentativas segue a política de segurança (nenhuma repetição sem limite) e, junto com o
  descarte de eventos não confirmados, evita ações não intencionais no host.

## Consequências

- `:protocol` e `:client-core` não podem depender de classes Android; isso é verificável pela configuração dos
  módulos como Kotlin/JVM.
- O perfil do projeto precisa registrar, quando `android-app/` for criado, os comandos Gradle de formatação, lint e
  testes e o `minSdk`. Este ADR só exige APIs disponíveis em versões comuns de Android, com `KEY_LOW_LATENCY` usado
  apenas quando existir (API 30 ou superior, documentado). O TLS 1.3 exigido pela ADR-0004 é documentado como nativo
  a partir da API 29; a escolha do `minSdk` precisa considerar isso (elevar o mínimo para 29 ou avaliar um provedor
  TLS de terceiros, como Conscrypt).
- Toda tela e todo texto passam pelo gate de mudança visual: o design é aprovado antes do código, na seção Interface
  da SPEC.
- **Pendente de confirmação** no aparelho do mantenedor (`RES`/`VAL`): latência de decodificação do `MediaCodec`;
  zoom e deslocamento por conteúdo no JPEG e ausência de zoom no H.264; captura de texto do IME usado pelo mantenedor;
  aceitação e fixação do certificado autoassinado com `SSLSocket` (ADR-0004).
- Dependências novas (câmera, leitura de QR Code) entram apenas quando usadas e são avaliadas conforme os padrões
  de código.

## Referências

- [FR-001](../../product/requirements/FR-001-local-connection.md), [FR-002](../../product/requirements/FR-002-screen-transmission-and-visualization.md),
  [FR-003](../../product/requirements/FR-003-touch-cursor-control.md), [FR-004](../../product/requirements/FR-004-virtual-keyboard-and-special-keys.md),
  [FR-005](../../product/requirements/FR-005-session-termination.md), [NFR-001](../../product/requirements/NFR-001-interactivity-latency-and-responsiveness.md),
  [RULE-001](../../product/rules/RULE-001-local-authentication-and-revocation.md), [RULE-002](../../product/rules/RULE-002-test-input-isolation.md).
- [ADR-0001](ADR-0001-transport-and-session-protocol.md), [ADR-0002](ADR-0002-video-pipeline.md),
  [ADR-0003](ADR-0003-input-event-protocol.md), [ADR-0004](ADR-0004-pairing-and-session-security.md).
- Documentação Android: `MediaCodec`, `SurfaceView`, `TextureView`, corrotinas e `StateFlow` (documentado).
