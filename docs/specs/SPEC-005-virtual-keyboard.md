---
id: SPEC-005
title: Teclado virtual e teclas especiais
status: In Review
created: 2026-12-09
updated: 2026-12-09
related: [FR-004, NFR-001, RULE-002, ADR-0001, ADR-0003, ADR-0005, ADR-0006, SPEC-001, SPEC-003]
superseded_by:
---

# SPEC-005 — Teclado virtual e teclas especiais

## Resumo

Descreve a digitação de texto via teclado virtual do Android e o acionamento de modificadores (`Ctrl`, `Alt`, `Shift`,
`Win`), teclas especiais (`Esc`, `Tab`, `Backspace`, `Enter`, `Del`, setas) e teclas de função (`F1`–`F12`), incluindo
a tabela fechada de códigos de tecla do protocolo (`Key`), a captura sem perda do IME Android, a injeção via
`KEYEVENTF_UNICODE` e códigos virtuais do Windows, e o controle contra teclas presas. As mensagens binárias estão em
[SPEC-001](SPEC-001-session-protocol.md).

## Escopo

**Dentro:**

- Tabela fechada de códigos `key u16` do protocolo e seu mapeamento para códigos virtuais do Windows (`VK_*`) e flag de
  tecla estendida (`KEYEVENTF_EXTENDEDKEY`).
- Captura de texto do teclado virtual do Android (IME) sem perda e envio via eventos `Text` (UTF-8 → UTF-16 com
  `KEYEVENTF_UNICODE`).
- Barra de teclas especiais e modificadores no cliente Android (estados inativo, ativo para a próxima tecla e travado).
- Combinações de modificadores com letras, números, teclas especiais e cliques de mouse.
- Rastreamento e soltura de teclas pressionadas no host (`ReleaseAll`, queda, encerramento e revogação).
- Limitações conhecidas do Windows (`Ctrl+Alt+Del`, UIPI, atalhos reservados).

**Fora:**

- Enquadramento binário e confirmações (`InputAck`/`InputRejected`), definidos em
  [SPEC-001](SPEC-001-session-protocol.md).
- Macros graváveis, teclado físico Bluetooth acoplado ao celular ou suporte a teclas multimídia (fora do MVP).
- Layout de teclado personalizado desenhado do zero no Android (o texto comum usa o teclado virtual do sistema).

## Comportamento

### Natureza do contrato e mecanismos externos

A tabela de códigos `key u16` e o protocolo `Key`/`Text` são próprios do projeto. Os mecanismos do Windows e do Android
abaixo são **documentados**, pendentes de confirmação no ambiente do mantenedor:

| Mecanismo | Situação | Onde é confirmado |
|---|---|---|
| `SendInput` com `KEYEVENTF_UNICODE` para UTF-16 (incluindo pares substitutos) | Documentado ([ADR-0003](../architecture/adr/ADR-0003-input-event-protocol.md)) | Validação manual (`VAL`), pelo gate de operação irreversível ([safety](../governance/safety.md)) |
| Códigos virtuais (`VK_*`) e `KEYEVENTF_EXTENDEDKEY` para setas, `Del` e `Win` | Documentado (ADR-0003) | Validação manual (`VAL`), pelo gate |
| Atalhos reservados pelo Windows (combinações com `Win`) e restrição de `Ctrl+Alt+Del` / UIPI | Documentado (ADR-0003) | Validação manual (`VAL`) |
| Captura de texto do IME usado no aparelho do mantenedor (composição, acentos, sugestões, apagar) | Documentado ([ADR-0006](../architecture/adr/ADR-0006-android-client-architecture.md)) | Pesquisa (`RES`) / validação (`VAL`) no aparelho do mantenedor |

### Tabela fechada de teclas (`Key.key u16`)

Contrato compartilhado entre `:protocol` / `:client-core` e `internal/protocol` / `internal/input`. Qualquer código
fora desta tabela é rejeitado pelo host com `InputRejected(seq, unknown_key)` ([SPEC-001](SPEC-001-session-protocol.md)).

| Faixa / Código | Tecla | Código virtual Windows (documentado) | `KEYEVENTF_EXTENDEDKEY` |
|---|---|---|---|
| `0x0001` | `Ctrl` | `VK_LCONTROL` (`0xA2`) | Não |
| `0x0002` | `Alt` | `VK_LMENU` (`0xA4`) | Não |
| `0x0003` | `Shift` | `VK_LSHIFT` (`0xA0`) | Não |
| `0x0004` | `Win` | `VK_LWIN` (`0x5B`) | Sim |
| `0x0010` | `Esc` | `VK_ESCAPE` (`0x1B`) | Não |
| `0x0011` | `Tab` | `VK_TAB` (`0x09`) | Não |
| `0x0012` | `Backspace` | `VK_BACK` (`0x08`) | Não |
| `0x0013` | `Enter` | `VK_RETURN` (`0x0D`) | Não |
| `0x0014` | `Del` | `VK_DELETE` (`0x2E`) | Sim |
| `0x0015` | `Up` (`↑`) | `VK_UP` (`0x26`) | Sim |
| `0x0016` | `Down` (`↓`) | `VK_DOWN` (`0x28`) | Sim |
| `0x0017` | `Left` (`←`) | `VK_LEFT` (`0x25`) | Sim |
| `0x0018` | `Right` (`→`) | `VK_RIGHT` (`0x27`) | Sim |
| `0x0020` | `Space` | `VK_SPACE` (`0x20`) | Não |
| `0x0030`–`0x0039` | `0`–`9` (para atalhos) | `0x30`–`0x39` | Não |
| `0x0041`–`0x005A` | `A`–`Z` (para atalhos) | `0x41`–`0x5A` | Não |
| `0x0070`–`0x007B` | `F1`–`F12` | `VK_F1` (`0x70`)–`VK_F12` (`0x7B`) | Não |

### Captura de texto via teclado virtual do Android (IME)

O cliente mantém um campo de entrada dedicado conectado ao teclado virtual do sistema (IME), configurado sem
autocorreção agressiva quando o IME respeitar (`TYPE_TEXT_FLAG_NO_SUGGESTIONS`), com um caractere sentinela inicial
para que a tecla Backspace do IME continue gerando eventos mesmo sem texto pendente:

1. **Sem modificador `Ctrl`, `Alt` ou `Win` ativo:**
   - Texto em composição (pre-edit, ex.: acentuação ou palavra em sugestão): mantido apenas no buffer local do cliente
     até ser confirmado, evitando enviar caracteres provisórios que seriam apagados logo depois.
   - Texto confirmado (`commitText`):
     - `\n` (quebra de linha) é convertido em `Key(Enter, 1)` + `Key(Enter, 0)`;
     - `\t` (tabulação) é convertido em `Key(Tab, 1)` + `Key(Tab, 0)`;
     - Outros caracteres de controle (`U+0000`–`U+001F`, `U+007F`) são descartados antes do envio;
     - O texto restante é dividido em blocos de no máximo **1024 bytes UTF-8**, sem dividir nenhum caractere UTF-8
       multibyte, e enviado em ordem como eventos `Text`.
   - Remoção (`deleteSurroundingText` ou `KEYCODE_DEL` do IME): para cada caractere removido, o cliente envia
     `Key(Backspace, 1)` + `Key(Backspace, 0)` e restaura o sentinela local.
   - Ação de confirmação/Enter do IME (`KEYCODE_ENTER` / ação `IME_ACTION_NONE`): envia `Key(Enter, 1)` + `Key(Enter, 0)`.
2. **Com modificador `Ctrl`, `Alt` ou `Win` ativo:**
   - Ao receber letra ASCII (`a`–`z`, `A`–`Z`), dígito (`0`–`9`) ou espaço (`' '`) do teclado virtual, o cliente envia
     `Key(código_correspondente, 1)` + `Key(código_correspondente, 0)` em vez de `Text`, para que o Windows reconheça o
     atalho (ex.: `Ctrl+C`, `Ctrl+V`, `Alt+F4`, `Win+D`, `Win+1`).
   - Se o caractere digitado com `Ctrl`/`Alt`/`Win` ativo não estiver na tabela de teclas `Key` (por exemplo, acento ou
     emoji), o cliente não o converte em atalho; solta o modificador one-shot e descarta ou envia como texto apenas
     depois de soltar o modificador (**proposta**: solta modificadores one-shot antes de enviar `Text`, para não gerar
     atalho imprevisível).
3. **`Shift` sozinho:**
   - Com texto comum digitado no teclado virtual do Android, o próprio teclado produz letras maiúsculas e símbolos,
     enviados via `Text`.
   - Com teclas especiais (ex.: `Shift+Tab`, `Shift+←`, `Shift+Del`) ou combinado com `Ctrl`/`Alt`/`Win` (ex.:
     `Ctrl+Shift+Esc`), o cliente usa `Key(Shift, 1)` + tecla + `Key(Shift, 0)`.

### Modificadores na barra de teclas especiais

**Comportamento proposto, aguardando aprovação do mantenedor:**

| Ação no modificador (`Ctrl`, `Alt`, `Shift`, `Win`) | Estado resultante | Evento enviado |
|---|---|---|
| 1 toque (estando inativo) | **Ativo para o próximo comando** (*one-shot*) | `Key(mod, 1)` |
| Próxima tecla (`Key`), atalho ou clique de mouse | Volta para **Inativo** ao fim do comando | `Key(mod, 0)` logo após a soltura da tecla/clique |
| 2 toques rápidos ou toque longo (≥ 350 ms) | **Travado** (*locked*) | `Key(mod, 1)` (se ainda não estava pressionado); permanece pressionado por vários comandos (ex.: `Alt+Tab+Tab`, `Ctrl+clique`) |
| 1 toque (estando ativo ou travado) | Volta para **Inativo** | `Key(mod, 0)` |
| Ocultar teclado virtual com modificador ativo ou travado | Todos os modificadores voltam para **Inativo** | `Key(mod, 0)` para cada modificador pressionado |

- **Toque simples em `Win` sem outra tecla:** tocar uma vez ativa `Win` (`Key(Win, 1)`); tocar novamente em `Win` envia
  `Key(Win, 0)`, abrindo o Menu Iniciar do Windows (comportamento documentado; a confirmar em `VAL`).
- **Combinação `Ctrl+Alt+Del`:** se `Ctrl` e `Alt` estiverem ativos e o usuário tocar em `Del`, o cliente informa que o
  Windows não aceita `Ctrl+Alt+Del` remotamente (**proposta**) e solta os modificadores one-shot, sem travar a sessão.

### Injeção no host Windows

- **`Text(utf8)`:** o host valida tamanho (`1..1024` bytes), UTF-8 válido e ausência de caracteres de controle
  (`U+0000`–`U+001F`, `U+007F`). Em seguida converte para unidades UTF-16 e, para cada unidade UTF-16, chama
  `Injector.Unicode(codeUnit)` (equivalente no adaptador real a um par `KEYEVENTF_UNICODE` pressionar + soltar).
- **`Key(code, pressed)`:** o host valida `code` na tabela fechada e `pressed ∈ {0, 1}`. Atualiza o conjunto de teclas
  pressionadas da sessão e chama `Injector.Key(vk, extended, pressed)`.
- **Soltura de teclas presas:** em queda, `Close`, revogação no host ou `ReleaseAll`, o host chama `Injector.Key` com
  `pressed = 0` para todas as teclas marcadas como pressionadas pela sessão e limpa o conjunto.
- **Confiabilidade e ordem:** nenhum evento `Key` ou `Text` é agrupado ou descartado em sessão `Active`; cada evento é
  processado em ordem de `seq` pelo executor único e confirmado por `InputAck(last_seq, applied_us)` em até 10 ms
  ([SPEC-001](SPEC-001-session-protocol.md)).

## Cenários

### Cenário 1 — Digitação de texto com acentuação e símbolos

- **Dado** uma sessão `Active` com o teclado virtual aberto e nenhum modificador ativo
- **Quando** o usuário digita `"Olá, mundo! 123 @#"` no teclado virtual do Android e toca em Enter
- **Então** o cliente envia `Text("Olá, mundo! 123 @#")` (sem perda), seguido de `Key(Enter, 1)` e `Key(Enter, 0)`; o
  host injeta cada unidade UTF-16 via `KEYEVENTF_UNICODE` e a tecla `VK_RETURN`, confirmando todos os `seq` com
  `InputAck`

### Cenário 2 — Atalho `Ctrl+C` com modificador one-shot

- **Dado** uma sessão `Active` com o teclado virtual aberto
- **Quando** o usuário toca 1 vez em `Ctrl` na barra especial e depois toca na tecla `c` do teclado virtual
- **Então** o cliente envia `Key(Ctrl, 1)`, depois `Key(C, 1)`, `Key(C, 0)` e solta automaticamente `Key(Ctrl, 0)`,
  voltando o botão `Ctrl` ao estado inativo

### Cenário 3 — Alternância de janelas `Alt+Tab+Tab` com modificador travado

- **Dado** uma sessão `Active`
- **Quando** o usuário trava `Alt` (toque longo ou duplo toque), toca duas vezes em `Tab` e depois toca em `Alt` para
  soltar
- **Então** o cliente envia `Key(Alt, 1)`, `Key(Tab, 1)`, `Key(Tab, 0)`, `Key(Tab, 1)`, `Key(Tab, 0)`, `Key(Alt, 0)`

### Cenário 4 — Teclas de função `F1`–`F12` e setas direcionais

- **Dado** uma sessão `Active` com a barra especial aberta
- **Quando** o usuário abre o grupo `F1–F12`, toca em `F5`, volta ao grupo principal e toca em `↑` e `Del`
- **Então** o cliente envia `Key(0x0074)` (`F5`), `Key(0x0015)` (`Up`, estendida) e `Key(0x0014)` (`Del`, estendida),
  cada uma com `pressed = 1` seguido de `pressed = 0`

### Cenário 5 — Queda de conexão com modificador travado

- **Dado** uma sessão `Active` com `Shift` travado no cliente (`Key(Shift, 1)` aplicado no host)
- **Quando** a conexão cai sem `Close`
- **Então** o cliente desativa o teclado, limpa o estado visual de `Shift` e descarta eventos não confirmados; o host
  solta `VK_LSHIFT` ao detectar a queda

### Cenário 6 — Código de tecla desconhecido ou texto com controle

- **Dado** uma sessão `Active`
- **Quando** o host recebe `Key(0x9999, 1)` ou `Text("ab\x00cd")`
- **Então** o host não chama o `Injector`, responde `InputRejected(unknown_key)` e `InputRejected(invalid_text)`, e a
  sessão continua ativa

## Critérios de aceite

| ID | Critério | Requisitos | Verificação |
|---|---|---|---|
| AC-1 | Todos os códigos da tabela fechada (`Ctrl`, `Alt`, `Shift`, `Win`, `Esc`, `Tab`, `Backspace`, `Enter`, `Del`, setas, `Space`, `0`–`9`, `A`–`Z`, `F1`–`F12`) são mapeados pelo host para o código virtual Windows e flag `extended` correspondentes; qualquer outro código gera `InputRejected(unknown_key)` sem chamar o `Injector`. | FR-004, ADR-0003 | Teste de unidade da tabela em `internal/input` com `Injector` simulado |
| AC-2 | `Text` com letras, números, acentos, pontuação, símbolos e emojis (UTF-8 multibyte / fora do BMP) é convertido corretamente para unidades UTF-16 (incluindo pares substitutos) e entregue ao `Injector` sem perda nem alteração de ordem. | FR-004, ADR-0003 | Teste de unidade em `internal/input` com dados de referência |
| AC-3 | Texto maior que 1024 bytes UTF-8 é dividido pelo cliente em múltiplos eventos `Text` em ordem, nunca partindo um caractere UTF-8 multibyte; `\n` e `\t` viram `Key(Enter)` e `Key(Tab)`. | FR-004, ADR-0003 | Teste de unidade em `:client-core` |
| AC-4 | `Text` com 0 bytes ou > 1024 bytes gera `InputRejected(out_of_range)`; `Text` contendo `U+0000`–`U+001F` ou `U+007F` gera `InputRejected(invalid_text)`, sem chamar o `Injector`. | ADR-0003 | Teste de unidade em `internal/input` |
| AC-5 | Modificador em modo one-shot envia `Key(mod, 1)`, mantém ativo até a próxima tecla/atalho/clique e envia `Key(mod, 0)` automaticamente depois; em modo travado permanece pressionado por múltiplos comandos até ser tocado novamente. | FR-004, ADR-0003 | Teste de unidade em `:client-core` |
| AC-6 | Com `Ctrl`, `Alt` ou `Win` ativo, letra (`a`–`z`/`A`–`Z`), dígito (`0`–`9`) ou espaço vindo do IME gera `Key` em vez de `Text`. | FR-004, ADR-0003 | Teste de unidade em `:client-core` |
| AC-7 | Ocultar o teclado com modificadores ativos envia `Key(mod, 0)` para cada um; queda, `Close`, revogação ou `ReleaseAll` faz o host soltar todas as teclas pressionadas no `Injector` simulado. | FR-004, ADR-0003 | Teste de integração com `Injector` simulado |
| AC-8 | Em sessão simulada estável com ≥ 150 eventos de teclado (≥ 30 s a ≥ 5 eventos/s), 100% dos eventos são confirmados por `InputAck` sem agrupamento nem descarte. | FR-004, NFR-001 | Teste de integração com relógio e `Injector` simulados |
| AC-9 | Nenhum teste automatizado desta especificação chama `SendInput` real ou digita na sessão do usuário. | RULE-002, ADR-0005 | Verificação automática em `scripts/verify.sh` e revisão |
| AC-10 | Em sessão real na rede de NFR-001 (≥ 30 s, ≥ 5 eventos/s): 0% de perda de eventos de teclado, latência de entrada ≤ 50 ms (percentil 95), entrega correta de texto via `KEYEVENTF_UNICODE`, teclas especiais, setas, `F1`–`F12` e atalhos com modificadores usando o IME do aparelho do mantenedor. | FR-004, NFR-001, ADR-0003, ADR-0006 | Validação manual registrada (`VAL`), liberada pelo gate de operação irreversível |

## Casos-limite

- **Colar texto longo pelo teclado virtual (ex.: 2500 bytes):** o cliente divide em 3 eventos `Text` (≤ 1024 bytes cada,
  cortando em fronteira de caractere UTF-8) e envia na ordem exata.
- **Backspace com campo vazio no Android:** o caractere sentinela garante que o toque em Backspace no IME continue
  gerando `Key(Backspace, 1)` + `Key(Backspace, 0)` repetidamente (e o botão `Backspace` na barra especial oferece
  caminho direto independente do IME).
- **Modificador já pressionado recebendo outro `pressed = 1`, ou tecla já solta recebendo `pressed = 0`:** o host
  mantém o conjunto de teclas pressionadas consistente sem duplicar solturas nem encerrar a sessão.
- **Substituição de palavra pelo IME durante composição:** se a palavra ainda estava em composição (não enviada), o
  cliente só envia o texto final confirmado; se o IME substituir texto já enviado, o cliente envia o número exato de
  `Key(Backspace)` seguido do novo `Text`.
- **Caps Lock ativado no host Windows:** `Text` via `KEYEVENTF_UNICODE` ignora Caps Lock e layout do Windows
  (documentado), preservando maiúsculas/minúsculas exatas digitadas no Android; atalhos `Key` usam códigos virtuais.
- **Sessão vai para `Reconnecting` com teclado aberto:** o teclado do sistema é recolhido ou desativado, a barra
  especial fica desabilitada e todos os modificadores locais são limpos sem enviar novos eventos.

## Erros

| Situação | O usuário vê | Estado |
|---|---|---|
| Usuário aciona `Ctrl + Alt + Del` | Aviso discreto: `"O Windows não permite enviar Ctrl+Alt+Del remotamente."` | Modificadores one-shot soltos; sessão permanece `Active` |
| Janela elevada (UIPI) em foco no Windows | Nada automático (o Windows ignora a digitação); limitação documentada | Sessão permanece `Active` |
| Tela protegida (UAC, bloqueio) ativa | Aviso de tela protegida de [SPEC-003](SPEC-003-screen-streaming.md) | Sessão permanece `Active`; entrada não aplicada pelo Windows |
| `InputRejected(unknown_key)` ou `invalid_text` | Nada para o usuário (log de diagnóstico sem registrar o texto digitado) | Evento ignorado no host; sessão permanece `Active` |
| Sessão em `Reconnecting` | Barra de teclas especiais esmaecida e bloqueada | Nenhum evento de teclado enviado |

## Interface

> **Proposta aguardando aprovação do mantenedor.** Este design não vale até a aprovação ser registrada aqui, com data,
> pelo mantenedor ([ui-standards](../governance/ui-standards.md#aprovação)).

- **Acionamento:** botão `"Mostrar teclado"` na barra de ferramentas da tela de sessão
  ([SPEC-003](SPEC-003-screen-streaming.md)); quando o teclado está visível, muda para `"Ocultar teclado"`.
- **Layout com teclado aberto:**
  - Topo: área de vídeo redimensionada acima do teclado, preservando proporção.
  - Meio (colada acima do teclado do sistema): **barra de teclas especiais** com rolagem horizontal e altura mínima de
    48 dp.
  - Base: teclado virtual nativo do Android (IME).
- **Grupos da barra de teclas especiais:**
  - **Grupo principal:** `Esc`, `Tab`, `Ctrl`, `Alt`, `Shift`, `Win`, `Del`, `Backspace`, `Enter`, `←`, `↑`, `↓`, `→`,
    `F1–F12` (alterna para o grupo de função).
  - **Grupo `F1–F12`:** `Voltar`, `F1`, `F2`, `F3`, `F4`, `F5`, `F6`, `F7`, `F8`, `F9`, `F10`, `F11`, `F12`.
- **Estados visuais das teclas da barra:**
  - Tecla comum: normal, pressionada, desabilitada (`Reconnecting`/`Ended`).
  - Modificador (`Ctrl`, `Alt`, `Shift`, `Win`):
    - **Inativo:** estilo padrão.
    - **Ativo (próxima tecla):** destaque preenchido + marcador de ponto (`•`); leitor de tela: `"Ctrl ativado para a
      próxima tecla"`.
    - **Travado:** destaque preenchido + borda dupla e ícone de cadeado pequeno; leitor de tela: `"Ctrl travado. Toque
      para soltar"`.
    - **Desabilitado:** esmaecido, sem resposta a toque.
- **Acessibilidade:** áreas de toque ≥ 48 dp; rótulos descritivos para leitor de tela (`"Escape"`, `"Delete"`, `"Seta
  para cima"`, `"Seta para baixo"`, `"Seta para esquerda"`, `"Seta para direita"`, `"Teclas F1 a F12"`); nenhuma
  informação depende apenas de cor.

## Pendências

| Pendência | Origem | Encaminhamento |
|---|---|---|
| Comportamento one-shot e travado dos modificadores na barra especial e aviso de `Ctrl+Alt+Del` | [FR-004](../product/requirements/FR-004-virtual-keyboard-and-special-keys.md) | Decisão do mantenedor na aprovação |
| `KEYEVENTF_UNICODE` nos aplicativos usados pelo mantenedor, teclas estendidas (`Del`, setas, `Win`) e atalhos reservados pelo Windows com `Win` | [ADR-0003](../architecture/adr/ADR-0003-input-event-protocol.md) | Validação manual registrada (`VAL`), pelo gate de operação irreversível |
| Captura de texto sem perda no IME usado no aparelho do mantenedor (composição, sugestões, acentos, apagar) | [ADR-0006](../architecture/adr/ADR-0006-android-client-architecture.md) | Pesquisa (`RES`) / validação (`VAL`) no aparelho do mantenedor |
| Comportamento quando um caractere não mapeável em `Key` é digitado com `Ctrl`/`Alt`/`Win` ativo (proposta: soltar one-shot antes de enviar `Text`) | FR-004, ADR-0003 | Confirmação do mantenedor na aprovação |
