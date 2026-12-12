---
id: SPEC-001
title: Protocolo de comunicação entre host e cliente
status: Approved
created: 2026-12-09
updated: 2026-12-11
related: [FR-001, FR-002, FR-003, FR-004, FR-005, NFR-001, RULE-001, RULE-002, ADR-0001, ADR-0002, ADR-0003, ADR-0004, ADR-0005, ADR-0006, ADR-0008, SPEC-002, SPEC-003, SPEC-004, SPEC-005, SPEC-006]
superseded_by:
---

# SPEC-001 — Protocolo de comunicação entre host e cliente

## Resumo

Define o contrato binário entre o host Windows e o cliente Android: enquadramento, handshake de versão, famílias e
formatos de mensagem, sequência de uma sessão, heartbeat, encerramento, reconexão e limites. É a "SPEC de protocolo"
prevista em [ADR-0001](../architecture/adr/ADR-0001-transport-and-session-protocol.md) e
[ADR-0003](../architecture/adr/ADR-0003-input-event-protocol.md). O comportamento de cada área funcional que usa este
protocolo está nas demais SPECs:

| Área | Especificação |
|---|---|
| Conexão, pareamento e sessão | [SPEC-002](SPEC-002-connection-pairing-and-session.md) |
| Transmissão e visualização de tela | [SPEC-003](SPEC-003-screen-streaming.md) |
| Controle de cursor por toque | [SPEC-004](SPEC-004-touch-cursor-control.md) |
| Teclado virtual e teclas especiais | [SPEC-005](SPEC-005-virtual-keyboard.md) |
| Encerramento e revogação | [SPEC-006](SPEC-006-session-termination.md) |

## Escopo

**Dentro:**

- Quadro binário, ordem de bytes, codificação de campos e limites de tamanho.
- Handshake de versão e capacidades.
- Catálogo de mensagens de controle, tempo, vídeo e entrada, com campos e direção.
- Sequência de conexão, autenticação, sessão ativa, queda, reconexão e encerramento.
- Heartbeat, timeouts e prioridade de envio no host.
- Códigos de motivo e de erro.
- Dados de referência compartilhados entre as implementações Go e Kotlin.

**Fora:**

- Regras de PIN, bloqueio, token e certificado (ver [SPEC-002](SPEC-002-connection-pairing-and-session.md); aqui só
  o transporte delas).
- Parâmetros de codificação de vídeo (ver [SPEC-003](SPEC-003-screen-streaming.md)).
- Reconhecimento de gestos e teclado (ver [SPEC-004](SPEC-004-touch-cursor-control.md) e
  [SPEC-005](SPEC-005-virtual-keyboard.md)).
- Interface: este contrato não tem parte visível. Os textos mostrados ao usuário para cada motivo estão nas SPECs
  funcionais.

## Comportamento

### Natureza do contrato

O protocolo é próprio do projeto: o formato não vem de um sistema externo e, portanto, não depende de confirmação no
ambiente real. Os mecanismos externos em que ele se apoia são apenas **documentados** até a validação:

| Mecanismo | Situação | Onde é confirmado |
|---|---|---|
| TCP com `TCP_NODELAY` nos dois lados | Documentado | Validação de NFR-001 (`VAL`) |
| TLS 1.3 (`crypto/tls` no Go; `SSLSocket` no Android, nativo a partir da API 29) | Documentado | Pesquisa (`RES`) e validação; ver [SPEC-002](SPEC-002-connection-pairing-and-session.md) |
| Relógio monotônico nos dois lados | Documentado | Testes de unidade com relógio simulado; validação de NFR-001 |

### Transporte

- Uma única conexão TCP por sessão, iniciada pelo cliente, protegida por TLS 1.3
  ([ADR-0004](../architecture/adr/ADR-0004-pairing-and-session-security.md)). Nenhuma mensagem deste protocolo trafega
  fora do canal TLS.
- `TCP_NODELAY` ativado nos dois lados.
- Porta TCP única no host. **Valor padrão proposto: 47321**, configurável por opção de linha de comando do host. O
  valor padrão precisa ser confirmado pelo mantenedor na aprovação desta SPEC.
- Antes do handshake TLS, o host recusa (fecha o socket sem responder) conexões cuja origem não seja endereço privado
  ou local: IPv4 `10.0.0.0/8`, `172.16.0.0/12`, `192.168.0.0/16`, `169.254.0.0/16`, `127.0.0.0/8`; IPv6 `fc00::/7`,
  `fe80::/10`, `::1`.

### Quadro

```
+--------+--------+--------------------------+-------------------+
| tipo   | flags  | tamanho do payload       | payload           |
| u8     | u8     | u32, big-endian          | `tamanho` bytes   |
+--------+--------+--------------------------+-------------------+
```

- **Tamanho máximo de payload: 4 MiB (4 194 304 bytes).** Proposta inicial, dimensionada para um quadro JPEG de
  1920×1080 de alta qualidade; confirmar após a pesquisa de codificação de [SPEC-003](SPEC-003-screen-streaming.md).
- Quadro com tamanho acima do máximo: o receptor não lê o payload, envia `Close(protocol_error)` quando puder e fecha a
  conexão.
- `flags`: na versão 1 todos os bits são reservados e enviados como `0`. Receber `flags ≠ 0` é erro de protocolo.
- Tipo desconhecido para a versão negociada é erro de protocolo.
- Payload com tamanho diferente do esperado para o tipo (campos fixos), `str16` com UTF-8 inválido ou comprimento além
  do payload é erro de protocolo. Valores fora do domínio em eventos de entrada (`button`, `axis`, `pressed`,
  coordenadas, `delta`, `key`, `config_id`, tamanho ou caracteres de controle em `Text`) seguem a regra de rejeição de
  [Entrada](#entrada).

### Codificação dos campos

- Inteiros sem sinal (`u8`, `u16`, `u32`, `u64`) e com sinal (`i16`, `i32`, complemento de dois) em big-endian.
- `bytes[n]`: sequência de tamanho fixo `n`.
- `str16`: `u16` com o tamanho em bytes seguido de UTF-8 válido. UTF-8 inválido é erro de protocolo.
- `tail`: os bytes restantes do payload (usado só no último campo).
- Carimbos de tempo são microssegundos do relógio monotônico de quem os gera (`u64`). Nunca usam relógio de parede.

### Catálogo de mensagens

Direção: H→C (host para cliente), C→H (cliente para host), ↔ (ambos).

#### Controle (`0x01`–`0x1F`)

| Tipo | Nome | Dir. | Payload | Quando |
|---|---|---|---|---|
| `0x01` | `Hello` | ↔ | `version u16`, `role u8` (1 = host, 2 = cliente), `codec_count u8`, `codecs u8[codec_count]` | Primeira mensagem de cada lado |
| `0x02` | `PairRequest` | C→H | `pin bytes[6]` (dígitos ASCII `0`–`9`) | Pareamento com PIN |
| `0x03` | `ResumeRequest` | C→H | `token bytes[32]` | Reconexão com token |
| `0x04` | `SessionAccepted` | H→C | `token bytes[32]`, `heartbeat_ms u16`, `timeout_ms u16`, `reconnect_window_ms u32` | Autenticação aceita |
| `0x05` | `AuthRejected` | H→C | `reason u8`, `retry_after_ms u32` | Autenticação recusada; o host fecha a conexão em seguida |
| `0x06` | `Close` | ↔ | `reason u8` | Encerramento explícito; quem envia fecha o socket sem esperar resposta |

#### Tempo (`0x20`–`0x2F`)

| Tipo | Nome | Dir. | Payload | Quando |
|---|---|---|---|---|
| `0x20` | `Ping` | ↔ | `sent_us u64` | Heartbeat e estimativa de relógio |
| `0x21` | `Pong` | ↔ | `echo_us u64`, `responder_us u64` | Resposta imediata a `Ping` |

#### Vídeo (`0x30`–`0x3F`)

| Tipo | Nome | Dir. | Payload | Quando |
|---|---|---|---|---|
| `0x30` | `StreamConfig` | H→C | `config_id u32`, `codec u8`, `frame_w u16`, `frame_h u16`, `desktop_w u16`, `desktop_h u16`, `target_fps u8` | Início do fluxo e toda mudança de geometria ou codec |
| `0x31` | `VideoFrame` | H→C | `config_id u32`, `capture_us u64`, `keyframe u8` (0/1), `data tail` | Cada quadro codificado |
| `0x32` | `KeyframeRequest` | C→H | vazio | Após reconexão ou erro de decodificação |
| `0x33` | `CursorPosition` | H→C | `config_id u32`, `x i32`, `y i32`, `visible u8` (0/1) | Mudança de posição do cursor, em pixels do quadro |
| `0x34` | `VideoState` | H→C | `state u8` (1 = transmitindo, 2 = pausado, 3 = tela protegida indisponível) | Mudança de estado do fluxo |
| `0x35` | `VideoPause` | C→H | vazio | Usuário interrompe a visualização ([SPEC-003](SPEC-003-screen-streaming.md)) |
| `0x36` | `VideoResume` | C→H | vazio | Usuário retoma a visualização |
| `0x37` | `MonitorList` | H→C | `virtual_x i32`, `virtual_y i32`, `virtual_w u16`, `virtual_h u16`, `monitor_count u8`, `source u8`, e `monitor_count` entradas | Depois de `SessionAccepted` e sempre que a geometria de exibição mudar |
| `0x38` | `MonitorSelect` | C→H | `source u8` | Cliente escolhe a fonte de captura (composto ou monitor) |

Cada entrada de monitor em `MonitorList` tem, nesta ordem: `index u8` (1 a `monitor_count`), `x i32`, `y i32`,
`w u16`, `h u16`, `scale u16` (percentual, ex.: 100, 150), `primary u8` (0/1). O `virtual_*` descreve o retângulo do
desktop virtual em pixels físicos; a origem pode ser negativa. Em `MonitorList` e `MonitorSelect`, `source = 0`
significa o modo composto (todas as telas) e `source = n`, com `1 ≤ n ≤ monitor_count`, o monitor de índice `n`.
`monitor_count` é sempre ≥ 1; uma lista sem monitores é erro de protocolo.

Codecs (`codec`, `codecs[]`): `1` = H.264 Annex B (uma unidade de acesso por `VideoFrame`), `2` = JPEG (uma imagem
completa por `VideoFrame`).

#### Entrada (`0x40`–`0x4F`)

Todo evento C→H começa com `seq u32`, exceto `MonitorSelect`, que não é evento de entrada (ver
[SPEC-003](SPEC-003-screen-streaming.md)).

| Tipo | Nome | Dir. | Payload depois de `seq` | Limites |
|---|---|---|---|---|
| `0x40` | `MouseMoveRelative` | C→H | `dx i16`, `dy i16` (pixels do desktop capturado) | `|dx|, |dy| ≤ 2048` |
| `0x41` | `MouseMoveAbsolute` | C→H | `config_id u32`, `x u16`, `y u16` (pixels do quadro) | `x < frame_w`, `y < frame_h` da configuração citada |
| `0x42` | `MouseButton` | C→H | `button u8` (1 = esquerdo, 2 = direito, 3 = meio), `pressed u8` (0/1) | — |
| `0x43` | `MouseWheel` | C→H | `axis u8` (0 = vertical, 1 = horizontal), `delta i16` (unidades de 1/120 de "dente") | `|delta| ≤ 1200` |
| `0x44` | `Key` | C→H | `key u16` (tabela de [SPEC-005](SPEC-005-virtual-keyboard.md)), `pressed u8` (0/1) | Tecla do conjunto fechado |
| `0x45` | `Text` | C→H | `text str16` | 1 a 1024 bytes UTF-8, sem caracteres de controle (U+0000–U+001F, U+007F) |
| `0x46` | `ReleaseAll` | C→H | vazio | — |
| `0x47` | `InputAck` | H→C | `last_seq u32`, `applied_us u64` (sem `seq` próprio) | Confirmação cumulativa |
| `0x48` | `InputRejected` | H→C | `seq u32`, `reason u8` (sem `seq` próprio) | Evento recusado pela validação |

### Handshake de versão

- Versão deste documento: **2**.
- O cliente envia `Hello` logo após o handshake TLS (e, no primeiro pareamento, depois da conferência de certificado
  de [SPEC-002](SPEC-002-connection-pairing-and-session.md)). O host responde com o seu `Hello`.
- Cada lado declara em `Hello.version` a maior versão que implementa. **Não há negociação para baixo:** versões
  diferentes resultam em `Close(version_incompatible)` e fechamento, antes de qualquer pareamento. Um cliente v2 não
  fala com um host v1, e vice-versa; a atualização dos dois lados é coordenada.
- O cliente lista os codecs que aceita; o host lista os que pode usar naquele momento (H.264 só quando o caminho
  `ffmpeg` estiver confirmado e disponível, ver [SPEC-003](SPEC-003-screen-streaming.md)). O codec usado é informado em
  `StreamConfig`.
- Versão diferente: o host envia `Close(version_incompatible)` e fecha, antes de qualquer pareamento. O cliente que
  recebe `Hello` com versão diferente faz o mesmo.
- Nenhum codec em comum: o host envia `Close(no_common_codec)` e fecha.
- A autenticação (`PairRequest` ou `ResumeRequest`) é a primeira mensagem do cliente depois do `Hello`. Qualquer outra
  mensagem antes de `SessionAccepted`, exceto `Ping`/`Pong` e `Close`, é erro de protocolo.
- **Prazo do handshake: 10 s** (proposta) desde a aceitação TCP até `SessionAccepted` ou `AuthRejected`. Excedido, o
  host fecha a conexão sem resposta.

### Sequência de uma sessão

```
Cliente                                   Host
   |---- TCP connect ----------------------->|  origem não local: fecha
   |<=== TLS 1.3 handshake ================>|
   |  (cliente confere impressão digital)    |
   |---- Hello(v2, cliente, [JPEG,H264]) --->|
   |<--- Hello(v2, host, [JPEG]) ------------|
   |---- PairRequest(PIN) ou ResumeRequest ->|
   |<--- SessionAccepted(token, tempos) -----|  ou AuthRejected(motivo) + fechamento
   |<--- MonitorList ------------------------|
   |<--- StreamConfig -----------------------|
   |<--- VideoFrame(keyframe) ---------------|
   |<--- CursorPosition ---------------------|
   |---- MonitorSelect --------------------->|  opcional, a qualquer momento após SessionAccepted
   |---- eventos de entrada (seq 1, 2, ...) >|
   |<--- InputAck(last_seq) -----------------|
   |<--> Ping / Pong ----------------------->|
   |---- Close(motivo) ou Close <------------|  fechamento imediato
```

### Prioridade de envio no host

- O escritor do host mantém duas filas: **controle** (todas as mensagens que não são `VideoFrame`, nunca descartadas,
  sempre drenadas primeiro) e **vídeo** (capacidade de um `VideoFrame` codificado pendente).
- Com um `VideoFrame` pendente, o próximo quadro é descartado **antes de codificar** (ver
  [SPEC-003](SPEC-003-screen-streaming.md)). Um quadro já codificado nunca é descartado.
- `CursorPosition` e `InputAck` vão na fila de controle.

### Entrada

- `seq` começa em 1 em cada conexão autenticada e cresce de 1 em 1. Um evento com `seq` diferente do esperado é erro
  de protocolo (o TCP garante ordem; uma lacuna indica defeito).
- O host processa os eventos em ordem, por um único executor. Cada evento é **aplicado** ou **rejeitado**:
  - rejeitado quando viola os limites da tabela acima ou quando `config_id` não é o atual; o host não o aplica e envia
    `InputRejected(seq, motivo)`;
  - a conexão continua após uma rejeição.
- `InputAck(last_seq, applied_us)` confirma cumulativamente todos os eventos até `last_seq`, aplicados ou rejeitados.
  `applied_us` é o instante, no relógio monotônico do host, em que `last_seq` foi processado. O host envia `InputAck`
  em até 10 ms depois de processar um evento, podendo agrupar vários em uma confirmação.
- Um evento é **perdido**, para NFR-001, quando o cliente o enviou e não recebeu confirmação cobrindo o seu `seq` até o
  fim da sessão estável.
- Movimentos consecutivos podem ser agrupados pelo cliente; botões, rolagem, teclas, texto e `ReleaseAll` nunca são
  agrupados nem descartados ([ADR-0003](../architecture/adr/ADR-0003-input-event-protocol.md)).
- Depois de `Close`, revogação ou queda detectada, nenhum evento recebido é aplicado.
- `MonitorSelect` não é um evento de entrada: não tem `seq`, não entra na ordem de `seq` nem é confirmado por
  `InputAck`. Sua validação e os efeitos da seleção estão em [SPEC-003](SPEC-003-screen-streaming.md).

### Heartbeat e queda

Valores propostos ([ADR-0001](../architecture/adr/ADR-0001-transport-and-session-protocol.md)), enviados pelo host em
`SessionAccepted` para que o cliente use os mesmos:

| Parâmetro | Valor proposto |
|---|---|
| `heartbeat_ms`: cada lado envia `Ping` se não enviou nada nesse intervalo | 1000 |
| `timeout_ms`: sem receber nenhum quadro nesse intervalo, a conexão é considerada caída | 3000 |
| `reconnect_window_ms`: tempo, contado da detecção da queda no host, em que o token aceita reconexão | 30000 |

- Qualquer quadro recebido conta como sinal de vida.
- `Pong` é respondido imediatamente, pela fila de controle.
- Queda detectada pelo host: solta teclas e botões presos (`ReleaseAll` interno), para o fluxo de vídeo e mantém a
  sessão em espera de reconexão até o fim de `reconnect_window_ms`. Fim da janela: o token é invalidado e a sessão
  termina.
- Queda detectada pelo cliente: segue a reconexão de [SPEC-002](SPEC-002-connection-pairing-and-session.md).

### Reconexão

- O cliente abre nova conexão TCP + TLS, troca `Hello` e envia `ResumeRequest(token)`.
- Token válido: o host responde `SessionAccepted` com o **mesmo** token e os mesmos tempos, envia `StreamConfig` e um
  quadro-chave. `seq` recomeça em 1.
- Token inválido, expirado ou de sessão encerrada: `AuthRejected(token_invalid)` e fechamento.
- **Token válido com a conexão anterior ainda considerada ativa** (pendência de
  [ADR-0001](../architecture/adr/ADR-0001-transport-and-session-protocol.md) e
  [ADR-0004](../architecture/adr/ADR-0004-pairing-and-session-security.md)). **Proposta:** o host substitui a conexão
  antiga: executa `ReleaseAll` interno, envia `Close(replaced)` na conexão antiga quando possível, fecha-a e aceita a
  nova. Só uma conexão por token fica ativa em qualquer instante. Justificativa: só o cliente que recebeu o token o
  conhece (canal TLS), e esperar o timeout de 3 s atrasaria a recuperação sem ganho de segurança. **Aguarda decisão do
  mantenedor.**
- Eventos não confirmados antes da queda não são reenviados
  ([ADR-0003](../architecture/adr/ADR-0003-input-event-protocol.md)).

### Encerramento

- `Close(reason)` é enviado pela fila de controle; em seguida o remetente fecha o socket sem esperar resposta nem
  drenar a fila de vídeo. Quem recebe fecha o seu lado.
- `Close` enviado pelo host por encerramento ou revogação invalida o token. `Close` enviado pelo cliente também.
- Detalhes de prazo e liberação de recursos em [SPEC-006](SPEC-006-session-termination.md).

### Códigos

`AuthRejected.reason`:

| Código | Nome | Significado | `retry_after_ms` |
|---|---|---|---|
| 1 | `pin_invalid` | PIN diferente do atual | 0 |
| 2 | `pin_expired` | Não há PIN válido (expirou ou já foi usado) | 0 |
| 3 | `locked_out` | IP de origem bloqueado | Tempo restante de bloqueio |
| 4 | `session_busy` | Já existe sessão ativa ou em espera de reconexão | 0 |
| 5 | `token_invalid` | Token desconhecido, expirado ou invalidado | 0 |

`Close.reason`:

| Código | Nome | Significado |
|---|---|---|
| 1 | `ended_by_client` | Usuário encerrou no cliente |
| 2 | `ended_by_host` | Usuário encerrou ou revogou no host |
| 3 | `host_shutdown` | O host está sendo finalizado |
| 4 | `protocol_error` | Mensagem malformada, tipo desconhecido, sequência inválida ou quadro acima do máximo |
| 5 | `version_incompatible` | Versões de protocolo diferentes |
| 6 | `no_common_codec` | Nenhum codec em comum |
| 7 | `replaced` | Conexão substituída por reconexão com o mesmo token |

`InputRejected.reason`:

| Código | Nome | Significado |
|---|---|---|
| 1 | `out_of_range` | Coordenada, `delta`, `button`, `axis`, `pressed` ou tamanho de `Text` fora do limite/domínio |
| 2 | `unknown_key` | Código `key` fora da tabela fechada de [SPEC-005](SPEC-005-virtual-keyboard.md) |
| 3 | `stale_config` | `config_id` diferente da configuração de vídeo atual |
| 4 | `invalid_text` | `Text` contém caractere de controle (U+0000–U+001F ou U+007F) |

### Dados de referência

- Para cada tipo de mensagem há ao menos um quadro de referência em bytes (hex) com o valor decodificado esperado,
  guardado como dado de referência compartilhado entre o host (Go) e o `:protocol` (Kotlin), conforme a
  [estratégia de testes](../quality/test-strategy.md). Os mesmos arquivos alimentam a bateria de contrato dos dois
  lados.
- Há também casos inválidos de referência: tamanho acima do máximo, `flags ≠ 0`, tipo desconhecido, payload truncado,
  UTF-8 inválido.

## Cenários

### Cenário 1 — Sessão nova com PIN

- **Dado** um host sem sessão ativa e com PIN válido `482913`
- **Quando** o cliente conecta, troca `Hello` v2 e envia `PairRequest("482913")`
- **Então** o host responde `SessionAccepted` com token de 32 bytes, `heartbeat_ms = 1000`, `timeout_ms = 3000`,
  `reconnect_window_ms = 30000`, seguido de `MonitorList`, de `StreamConfig` e de um `VideoFrame` com `keyframe = 1`

### Cenário 2 — Versão incompatível

- **Dado** um cliente que envia `Hello` com `version = 3`
- **Quando** o host recebe o `Hello`
- **Então** o host envia `Close(version_incompatible)` e fecha a conexão, sem avaliar PIN nem alterar o contador de
  falhas do IP. O mesmo acontece com um cliente v1 diante de um host v2.

### Cenário 3 — Quadro acima do máximo

- **Dado** uma sessão ativa
- **Quando** o host recebe um cabeçalho com `tamanho = 4 194 305`
- **Então** o host não lê o payload, executa `ReleaseAll` interno, envia `Close(protocol_error)`, fecha a conexão e
  invalida o token

### Cenário 4 — Evento fora do limite

- **Dado** uma sessão ativa com `frame_w = 1920` e `frame_h = 1080`
- **Quando** o cliente envia `MouseMoveAbsolute(seq = 7, x = 1920, y = 500)`
- **Então** o host não move o cursor, envia `InputRejected(7, out_of_range)` e, depois, `InputAck` com `last_seq ≥ 7`; a
  sessão continua

### Cenário 5 — Queda e reconexão

- **Dado** uma sessão ativa com a tecla Ctrl pressionada no host
- **Quando** nenhum quadro chega ao host por 3 s
- **Então** o host solta Ctrl, para o vídeo e aceita `ResumeRequest` com o mesmo token por 30 s; após reconexão, envia
  `StreamConfig` e quadro-chave, e o `seq` recomeça em 1

### Cenário 6 — Reconexão com conexão anterior ainda ativa (proposta)

- **Dado** uma sessão ativa cuja conexão ainda não atingiu o timeout no host
- **Quando** chega nova conexão com `ResumeRequest` contendo o token válido
- **Então** o host executa `ReleaseAll` interno, envia `Close(replaced)` à conexão antiga, fecha-a e aceita a nova

### Cenário 7 — Seleção de fonte válida

- **Dado** uma sessão ativa no modo composto com `MonitorList` de dois monitores, `source = 0`
- **Quando** o cliente envia `MonitorSelect(source = 2)`
- **Então** o host mantém a sessão, passa a capturar o retângulo do monitor 2 e envia nova `StreamConfig` com
  `config_id` novo, `desktop_w × desktop_h` iguais ao retângulo do monitor e quadro-chave

### Cenário 8 — Seleção de fonte inexistente

- **Dado** uma sessão ativa com `MonitorList` de `monitor_count = 2`
- **Quando** o cliente envia `MonitorSelect(source = 5)`
- **Então** o host ignora a seleção, mantém a fonte atual e reenvia `MonitorList`; a sessão continua e nenhum
  `StreamConfig` é gerado pela seleção inválida

## Critérios de aceite

| ID | Critério | Requisitos | Verificação |
|---|---|---|---|
| AC-1 | Para cada tipo de mensagem, Go e Kotlin codificam o valor de referência exatamente nos bytes de referência e decodificam os bytes de referência no valor de referência. | ADR-0001, ADR-0003 | Teste de contrato com dados de referência compartilhados (host e `:protocol`) |
| AC-2 | Quadro com `tamanho` > 4 194 304, `flags ≠ 0`, tipo desconhecido, payload truncado ou UTF-8 inválido resulta em `Close(protocol_error)` e fechamento, sem aplicar nenhum efeito do quadro. | ADR-0001, ADR-0003 | Teste de integração com `net.Pipe` e fluxo em memória |
| AC-3 | `Hello` com versão diferente resulta em `Close(version_incompatible)` antes de qualquer avaliação de PIN, e o contador de falhas do IP não muda. | FR-001, ADR-0001 | Teste de integração com relógio simulado |
| AC-4 | Mensagem diferente de `PairRequest`, `ResumeRequest`, `Ping`, `Pong` ou `Close` antes de `SessionAccepted` resulta em `Close(protocol_error)`. | RULE-001, ADR-0001, ADR-0004 | Teste de integração |
| AC-5 | Sem `SessionAccepted` ou `AuthRejected` em 10 s desde a aceitação TCP, o host fecha a conexão. | ADR-0001 | Teste com relógio simulado |
| AC-6 | Com um `VideoFrame` pendente na fila de vídeo, `CursorPosition`, `InputAck`, `Pong` e `Close` são escritos antes dele, e nenhuma mensagem de controle é descartada. | FR-005, NFR-001, ADR-0001 | Teste de unidade do escritor com fila simulada |
| AC-7 | Cada evento recebido é aplicado ou rejeitado na ordem de `seq`, por um único executor; cada rejeição gera `InputRejected` com o motivo da tabela; `InputAck.last_seq` cobre todos os eventos processados. | FR-003, FR-004, NFR-001, ADR-0003 | Teste de integração com `Injector` simulado |
| AC-8 | `InputAck` cobrindo um evento é enviado em até 10 ms após o processamento desse evento. | NFR-001, ADR-0001, ADR-0003 | Teste com relógio simulado |
| AC-9 | Evento com `seq` fora da sequência resulta em `Close(protocol_error)`. | NFR-001, ADR-0001, ADR-0003 | Teste de integração |
| AC-10 | Cada lado envia `Ping` quando não enviou nada por 1000 ms e responde `Pong` imediatamente; sem receber nada por 3000 ms, considera a conexão caída. | ADR-0001 | Teste com relógio simulado (host e `:client-core`) |
| AC-11 | Na queda detectada pelo host, o `Injector` simulado registra a soltura de todas as teclas e botões pressionados, e nenhum evento posterior da conexão caída é aplicado. | ADR-0003 | Teste de integração com `Injector` simulado |
| AC-12 | `ResumeRequest` com token válido dentro de 30 s da queda é aceito com o mesmo token, seguido de `StreamConfig` e `VideoFrame` com `keyframe = 1`; depois de 30 s é recusado com `token_invalid`. | ADR-0001, ADR-0004 | Teste com relógio simulado |
| AC-13 | Após `Close` enviado ou recebido por qualquer lado, o token é recusado com `token_invalid`. | FR-005, RULE-001, ADR-0001, ADR-0004 | Teste de integração |
| AC-14 | Conexão cuja origem não esteja nas faixas privadas ou locais listadas é fechada antes do handshake TLS. | FR-001, ADR-0004 | Teste de unidade do filtro de origem com endereços de referência |
| AC-15 | Nenhum teste deste contrato abre socket de rede real nem usa o `Injector` real. | RULE-002, ADR-0005 | Verificação automática de dependências de teste em `scripts/verify.sh` ([ADR-0005](../architecture/adr/ADR-0005-host-boundaries-and-packages.md)) e revisão |
| AC-16 | `MonitorList` e `MonitorSelect` codificam e decodificam os valores de referência exatamente nos bytes de referência; uma `MonitorList` com `monitor_count = 0`, contagem diferente das entradas ou payload truncado é erro de protocolo. | ADR-0008, SPEC-003 | Teste de contrato com dados de referência compartilhados (host e `:protocol`) |
| AC-17 | `MonitorSelect` não consome `seq` e não é confirmado por `InputAck`; seleção igual à fonte atual não gera `StreamConfig`, e seleção de índice inexistente mantém a fonte e reenvia `MonitorList` sem encerrar a sessão. | ADR-0008, SPEC-003 | Teste de integração com servidor e fonte de exibição simulados e teste de unidade do `:protocol` |

## Casos-limite

- `Text` com exatamente 1024 bytes é aceito; com 1025 é rejeitado (`out_of_range`). O cliente divide texto maior em
  vários eventos `Text`, preservando a ordem e sem dividir um caractere UTF-8 ([SPEC-005](SPEC-005-virtual-keyboard.md)).
- `MouseMoveAbsolute` com `config_id` anterior, enviado logo depois de uma troca de `StreamConfig`: rejeitado com
  `stale_config`; o cliente passa a usar a nova configuração.
- `Hello` é a primeira mensagem de cada lado; antes dele nada é aceito. Depois do `Hello` e antes da
  autenticação, `Ping` e `Pong` são permitidos e contam como sinal de vida.
- `Close` recebido durante o handshake TLS ou antes do `Hello`: a conexão é fechada sem efeito.
- Dois `Close` cruzados (os dois lados encerram ao mesmo tempo): cada lado fecha o seu socket; nenhum erro é exibido
  além do motivo do primeiro `Close` recebido ou enviado.
- `seq` chegando a `2³² − 1`: o cliente encerra a sessão com `Close(protocol_error)` antes de reutilizar um número.
  Na taxa de NFR-001 isso não acontece em uso real; o caso existe para não haver comportamento indefinido.
- Reconexão com `codecs` diferentes do `Hello` anterior: o host escolhe o codec de novo e envia novo `StreamConfig`.
- Desktop virtual com origem negativa: `MonitorList.virtual_x`/`virtual_y` e `MonitorList` de cada monitor podem ser
  negativos; a codificação é `i32` e os índices continuam válidos apenas para a lista mais recente.
- `MonitorSelect` recebido durante a pausa do vídeo, com índice inexistente ou antes de a primeira `MonitorList` ser
  enviada: o host mantém a fonte atual e reenvia `MonitorList`; não é erro de protocolo e não encerra a sessão.
- `MonitorList` com mais de 255 monitores: não ocorre em uso real; a contagem é `u8` e o host limita a lista ao
  domínio válido antes de enviar.

## Erros

| Situação | Comportamento esperado | Estado do sistema |
|---|---|---|
| Quadro malformado, tipo desconhecido, `flags ≠ 0`, `seq` fora de ordem | `Close(protocol_error)` e fechamento | Host solta teclas presas; token invalidado; cliente em `Ended` com motivo de erro de comunicação ([SPEC-002](SPEC-002-connection-pairing-and-session.md)) |
| Versão incompatível | `Close(version_incompatible)` antes do pareamento | Nenhum PIN consumido; cliente em `Ended` |
| Nenhum codec em comum | `Close(no_common_codec)` | Nenhum PIN consumido; cliente em `Ended` |
| Handshake não termina em 10 s | Host fecha sem resposta | Cliente vê falha de conexão |
| Evento fora dos limites | `InputRejected`; sessão continua | Nada aplicado no Windows |
| `MonitorSelect` com índice inexistente, durante a pausa ou antes da primeira lista | Ignorado; host mantém a fonte e reenvia `MonitorList` | Sessão continua; nenhum `StreamConfig` gerado pela seleção |
| `MonitorList` malformada recebida pelo cliente | Erro de protocolo (`Close(protocol_error)` quando possível) | Igual a quadro malformado |
| Origem fora da LAN | Socket fechado antes do TLS | Nada registrado além de log local sem dados pessoais |
| Escrita no socket falha | Tratado como queda | Igual a [Heartbeat e queda](#heartbeat-e-queda) |

## Interface

Não se aplica: o protocolo não tem parte visível. Os textos exibidos para cada motivo estão nas seções Interface de
[SPEC-002](SPEC-002-connection-pairing-and-session.md), [SPEC-003](SPEC-003-screen-streaming.md) e
[SPEC-006](SPEC-006-session-termination.md).

## Pendências

| Pendência | Origem | Encaminhamento |
|---|---|---|
| Token válido com conexão anterior ainda ativa: proposta "substituir a antiga" | [ADR-0001](../architecture/adr/ADR-0001-transport-and-session-protocol.md), [ADR-0004](../architecture/adr/ADR-0004-pairing-and-session-security.md) | Decisão do mantenedor na aprovação |
| Valores de heartbeat (1 s), timeout (3 s), janela de reconexão (30 s), prazo de handshake (10 s), porta padrão (47321) e payload máximo (4 MiB) | ADR-0001 | Confirmação do mantenedor na aprovação; ajuste após validação de NFR-001 |
| Payload truncado (`truncated_payload`: a conexão acaba no meio de um quadro): o host trata como erro de protocolo (`Close(protocol_error)` quando possível, token invalidado) e o cliente Android trata como queda (reconexão com o token). O fim do fluxo no meio de um quadro é, na prática, uma queda de rede; alinhar exige escolher um dos dois comportamentos | Revisão final (PLAN-001/T7), sugestão 4 | Decisão do mantenedor; proposta: o host também tratar como queda (preserva o token); não alterado |
| Custo do TLS na latência com o fluxo de vídeo | ADR-0004 | Medição na validação de NFR-001 |

## Histórico

| Data | Mudança | Motivo |
|---|---|---|
| 2026-12-11 | Versão 2 do protocolo com `MonitorList` (0x37) e `MonitorSelect` (0x38); ordem `SessionAccepted` → `MonitorList` → `StreamConfig`; versões diferentes continuam incompatíveis, sem negociação para baixo | Multitelas e seleção de fonte aprovadas no [ADR-0008](../architecture/adr/ADR-0008-multi-monitor-capture.md) |
