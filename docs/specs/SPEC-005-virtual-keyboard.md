---
id: SPEC-005
title: Teclado virtual e teclas especiais
status: Implemented
created: 2026-12-09
updated: 2026-12-30
related: [FR-004, NFR-001, RULE-002, ADR-0001, ADR-0003, ADR-0005, ADR-0006, ADR-0012, RES-007, SPEC-001, SPEC-003, SPEC-007, SPEC-009]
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
- Macros graváveis e teclas multimídia.
- Teclado e mouse ligados ao celular ([SPEC-007](SPEC-007-physical-keyboard-and-mouse.md)).
- Outros controles da tela da sessão, inclusive o painel de atalhos ([SPEC-009](SPEC-009-session-screen.md)).
- Layout de teclado personalizado desenhado do zero no Android (o texto comum usa o teclado virtual do sistema).

## Comportamento

### Natureza do contrato e mecanismos externos

A tabela de códigos `key u16` e o protocolo `Key`/`Text` são próprios do projeto. Estes são os mecanismos do Windows e
do Android de que eles dependem. Os modificadores da barra também foram conferidos no aparelho
([VAL-001](../quality/validations/VAL-001-mvp-device-validation.md)):

| Mecanismo | Situação | Onde é confirmado |
|---|---|---|
| `SendInput` com `KEYEVENTF_UNICODE` para UTF-16 (incluindo pares substitutos) | Confirmado, com acentos, `€` e emoji | [RES-007](../knowledge/research/RES-007-real-input-on-windows.md#resultados), experimentos E10, E22 e E26 |
| Códigos virtuais (`VK_*`) e `KEYEVENTF_EXTENDEDKEY` para setas, `Del` e `Win` | Confirmado | RES-007, experimentos E11 e E16 |
| Atalhos reservados pelo Windows (combinações com `Win`) | Confirmado com `Win`+`R`, `Ctrl`+`Esc` e `Ctrl`+`Alt`+`Tab` | RES-007, experimento E17 |
| Restrição de UIPI, com uma janela elevada em foco | Confirmado | RES-007, experimento E19 |
| Restrição de `Ctrl+Alt+Del` | Documentado ([ADR-0003](../architecture/adr/ADR-0003-input-event-protocol.md)) | Validação manual (`VAL`) |
| Captura de texto do IME usado no aparelho do mantenedor (composição, acentos, sugestões, apagar) | Confirmado no aparelho do mantenedor | [VAL-003](../quality/validations/VAL-003-protocol-3-app-on-device.md) e RES-007, experimentos E10 e E22 |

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

O cliente mantém um campo de entrada dedicado conectado ao teclado virtual do sistema (IME). O campo pede ao IME que não
corrija nem sugira palavras (`TYPE_TEXT_FLAG_NO_SUGGESTIONS`, que o IME pode ignorar) e começa com um caractere
sentinela, para que a tecla Backspace do IME continue gerando eventos mesmo sem texto pendente:

1. **Sem modificador `Ctrl`, `Alt` ou `Win` ativo:**
   - Texto em composição (pre-edit, ex.: acentuação ou palavra em sugestão): mantido apenas no buffer local do cliente
     até ser confirmado ou até uma ação que venha depois dele (ver **Ordem entre a digitação e as ações**), evitando
     enviar caracteres provisórios que seriam apagados logo depois.
   - Composição sobre texto já enviado (o teclado volta a sublinhar uma palavra) não é mudança. Apagar dentro dela
     envia os `Backspace` na hora; trocar parte do texto já enviado espera a confirmação; e uma mudança antes do
     trecho em composição é enviada sem ele.
   - Texto confirmado (`commitText`):
     - `\n` (quebra de linha) é convertido em `Key(Enter, 1)` + `Key(Enter, 0)`;
     - `\t` (tabulação) é convertido em `Key(Tab, 1)` + `Key(Tab, 0)`;
     - Outros caracteres de controle (`U+0000`–`U+001F`, `U+007F`) são descartados antes do envio;
     - O texto restante é dividido em blocos de no máximo **1024 bytes UTF-8**, sem dividir nenhum caractere UTF-8
       multibyte, e enviado em ordem como eventos `Text`.
   - Remoção (`deleteSurroundingText` ou `KEYCODE_DEL` do IME): para cada caractere removido, o cliente envia
     `Key(Backspace, 1)` + `Key(Backspace, 0)` e restaura o sentinela local.
   - Ação de confirmação/Enter do IME (`KEYCODE_ENTER` / ação `IME_ACTION_NONE`): envia `Key(Enter, 1)` +
     `Key(Enter, 0)`.
2. **Com modificador `Ctrl`, `Alt` ou `Win` ativo** na barra, ou com `Ctrl` ou `Alt` apertado em um teclado ligado ao
   celular ([SPEC-007](SPEC-007-physical-keyboard-and-mouse.md#uso-junto-com-o-toque-e-a-barra-de-teclas)):
   - Só vale a tecla que o usuário tocou. Para isso o campo recomeça vazio quando o modificador é ativado e depois de
     cada tecla: sem o texto anterior, o teclado virtual não tem o que corrigir, completar ou apagar no lugar dela.
   - Ao receber letra ASCII (`a`–`z`, `A`–`Z`), dígito (`0`–`9`), espaço (`' '`) ou `Enter` do teclado virtual, o
     cliente envia `Key(código_correspondente, 1)` + `Key(código_correspondente, 0)` em vez de `Text`, para que o
     Windows reconheça o atalho (ex.: `Ctrl+C`, `Ctrl+V`, `Alt+F4`, `Win+D`, `Win+1`). Apagar envia um único
     `Backspace`.
   - O caractere ainda em composição é usado na hora, uma única vez: o atalho não espera a confirmação da palavra.
   - Um espaço que o teclado virtual ponha sozinho antes da letra não é enviado.
   - Um caractere fora da tabela de teclas `Key` (por exemplo, acento ou emoji) ou vários caracteres de uma vez (uma
     palavra deslizada ou um texto colado) não viram atalho: o cliente solta os modificadores one-shot e só depois envia
     o texto como `Text`, para não gerar um atalho imprevisível. Um modificador travado continua pressionado, porque só
     o usuário o solta.
3. **`Shift` sozinho:**
   - Com texto comum digitado no teclado virtual do Android, o próprio teclado produz letras maiúsculas e símbolos,
     enviados via `Text`.
   - Com teclas especiais (ex.: `Shift+Tab`, `Shift+←`, `Shift+Del`) ou combinado com `Ctrl`/`Alt`/`Win` (ex.:
     `Ctrl+Shift+Esc`), o cliente usa `Key(Shift, 1)` + tecla + `Key(Shift, 0)`.

**Ordem entre a digitação e as ações:**

- Antes de uma tecla especial, de um clique, aperto ou soltura do arrastar com o mouse, de um toque em um modificador e
  de [ocultar o teclado](#ocultar-o-teclado), o texto em composição é enviado, e só depois sai a ação. Esse envio não
  consome o modificador *one-shot* destinado à ação.
- Depois de uma tecla especial (inclusive `Enter` e `Tab` do teclado virtual), de um toque em `Ctrl`, `Alt` ou `Win`,
  de um atalho (inclusive `Ctrl+Backspace`), de um texto digitado com um desses modificadores ativo ou de um clique,
  aperto ou soltura do arrastar, o campo volta ao sentinela: o que estava nele deixa de corresponder ao que está antes
  do cursor no computador, e uma correção posterior do teclado não pode apagar outro texto. Um campo sem texto não é
  mexido, e `Shift` também não mexe nele, porque sozinho não forma atalho com o que o teclado virtual digita.
- Zerar o campo reinicia o teclado virtual, o que encerra a composição. Uma mudança que o teclado tenha feito no
  campo anterior e chegue depois da ação é descartada.
- Uma tecla ou um clique de um teclado ou mouse ligado ao celular conta como uma ação da barra ou do toque.

### Ocultar o teclado

O teclado virtual e a barra de teclas especiais abrem e fecham juntos. Eles fecham:

- pelo botão `"Ocultar teclado"`, pelo Voltar do Android ou pela tecla de recolher do próprio teclado;
- ao abrir o painel de atalhos, a lista de telas ou um diálogo e ao mudar de modo de tela
  ([SPEC-009](SPEC-009-session-screen.md));
- quando o app vai para segundo plano;
- em `Reconnecting`, sem enviar nada.

### Modificadores na barra de teclas especiais

Cada modificador tem três estados, controlados pelo toque:

| Ação no modificador (`Ctrl`, `Alt`, `Shift`, `Win`) | Estado resultante | Evento enviado |
|---|---|---|
| 1 toque (estando inativo) | **Ativo para o próximo comando** (*one-shot*) | `Key(mod, 1)` |
| Próxima tecla (`Key`), atalho ou clique de mouse, inclusive de um aparelho ligado ao celular ([SPEC-007](SPEC-007-physical-keyboard-and-mouse.md#uso-junto-com-o-toque-e-a-barra-de-teclas)) | Volta para **Inativo** ao fim do comando | `Key(mod, 0)` logo após a soltura da tecla/clique |
| 2 toques em até 350 ms (exceto `Win`) ou toque longo (≥ 350 ms) | **Travado** (*locked*) | `Key(mod, 1)` (se ainda não estava pressionado); permanece pressionado por vários comandos (ex.: `Alt+Tab+Tab`, `Ctrl+clique`) |
| 1 toque (estando ativo ou travado) | Volta para **Inativo** | `Key(mod, 0)` |
| [Ocultar o teclado](#ocultar-o-teclado) com modificador ativo ou travado | Todos os modificadores voltam para **Inativo** | `Key(mod, 0)` para cada modificador pressionado |

- **`Win` sem outra tecla:** tocar uma vez ativa `Win` (`Key(Win, 1)`); tocar de novo, mesmo em seguida, envia
  `Key(Win, 0)`, e é essa soltura que abre o Menu Iniciar do Windows (documentado). Por isso `Win` não trava com dois
  toques, só com o toque longo.
- **`Alt` ou `Win` que nada usou:** quando ele é solto sem o usuário pedir, ao ocultar o teclado ou antes de um texto
  que não vira atalho, o cliente mantém o `Ctrl` apertado durante a soltura, para nenhum menu abrir no Windows, como na
  [SPEC-007](SPEC-007-physical-keyboard-and-mouse.md#nada-fica-apertado). O segundo toque em `Win` continua abrindo o
  Menu Iniciar.
- **Combinação `Ctrl+Alt+Del`:** se `Ctrl` e `Alt` estiverem ativos e o usuário tocar em `Del`, o cliente avisa que o
  Windows não aceita `Ctrl+Alt+Del` remotamente, não envia o `Del` e solta os modificadores one-shot. A sessão continua.
  Vale também para a mistura da barra com um teclado ligado ao celular
  ([SPEC-007](SPEC-007-physical-keyboard-and-mouse.md#teclado)).
- **Tecla da barra segurada:** cada toque envia um aperto e uma soltura; segurar não repete. Para repetir, o usuário
  toca de novo ou segura a tecla no teclado virtual, quando ela existe lá.

### Injeção no host Windows

- **`Text(utf8)`:** o host valida tamanho (`1..1024` bytes), UTF-8 válido e ausência de caracteres de controle
  (`U+0000`–`U+001F`, `U+007F`). Em seguida converte para unidades UTF-16 e, para cada unidade UTF-16, chama
  `Injector.Unicode(codeUnit)` (equivalente no adaptador real a um par `KEYEVENTF_UNICODE` pressionar + soltar).
- **`Key(code, pressed)`:** o host valida `code` na tabela fechada e `pressed ∈ {0, 1}`, chama
  `Injector.Key(vk, extended, pressed)` e atualiza o conjunto de teclas pressionadas da sessão. A soltura de uma tecla
  que a sessão não mantém pressionada só é confirmada, sem chamar o `Injector`.
- **Soltura de teclas presas:** em queda, `Close`, revogação no host ou `ReleaseAll`, o host chama `Injector.Key` com
  `pressed = 0` para todas as teclas marcadas como pressionadas pela sessão. A ordem da soltura e o que acontece com uma
  tecla que o Windows se recusa a soltar estão na [SPEC-007](SPEC-007-physical-keyboard-and-mouse.md#no-host).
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
| AC-1 | Todos os códigos da tabela fechada (`Ctrl`, `Alt`, `Shift`, `Win`, `Esc`, `Tab`, `Backspace`, `Enter`, `Del`, setas, `Space`, `0`–`9`, `A`–`Z`, `F1`–`F12`) são mapeados pelo host para o código virtual Windows e flag `extended` correspondentes; qualquer outro código gera `InputRejected(unknown_key)` sem chamar o `Injector`. | FR-004, ADR-0003 | Teste de unidade da tabela em `internal/input` e de integração em `internal/server` com `Injector` simulado |
| AC-2 | `Text` com letras, números, acentos, pontuação, símbolos e emojis (UTF-8 multibyte / fora do BMP) é convertido corretamente para unidades UTF-16 (incluindo pares substitutos) e entregue ao `Injector` sem perda nem alteração de ordem. | FR-004, ADR-0003 | Teste de integração em `internal/server` com `Injector` simulado e unidades UTF-16 de referência |
| AC-3 | Texto maior que 1024 bytes UTF-8 é dividido pelo cliente em múltiplos eventos `Text` em ordem, nunca partindo um caractere UTF-8 multibyte; `\n` e `\t` viram `Key(Enter)` e `Key(Tab)`. | FR-004, ADR-0003 | Teste de unidade em `:client-core` |
| AC-4 | `Text` com 0 bytes ou > 1024 bytes gera `InputRejected(out_of_range)`; `Text` contendo `U+0000`–`U+001F` ou `U+007F` gera `InputRejected(invalid_text)`, sem chamar o `Injector`. | ADR-0003 | Teste de unidade em `internal/protocol` e de integração em `internal/server` com `Injector` simulado |
| AC-5 | Modificador em modo one-shot envia `Key(mod, 1)`, mantém ativo até a próxima tecla/atalho/clique e envia `Key(mod, 0)` automaticamente depois; em modo travado permanece pressionado por múltiplos comandos até ser tocado novamente. | FR-004, ADR-0003 | Teste de unidade em `:client-core` |
| AC-6 | Com `Ctrl`, `Alt` ou `Win` ativo, letra (`a`–`z`/`A`–`Z`), dígito (`0`–`9`) ou espaço vindo do IME gera `Key` em vez de `Text`, inclusive o caractere ainda em composição, uma única vez, e apagar gera um único `Backspace`, qualquer que seja o texto digitado antes e onde quer que esteja o cursor do campo. O espaço que o IME põe sozinho antes da letra não gera evento, e vários caracteres de uma vez saem como `Text`, com o one-shot já solto. | FR-004, ADR-0003 | Teste de unidade em `:client-core` |
| AC-7 | Ocultar o teclado com modificadores ativos, por qualquer um dos caminhos descritos, envia `Key(mod, 0)` para cada um, com o `Ctrl` apertado enquanto solta um `Alt` ou um `Win` que nada usou; queda, `Close`, revogação ou `ReleaseAll` faz o host soltar todas as teclas pressionadas no `Injector` simulado. A soltura que o Windows recusa está na [SPEC-007](SPEC-007-physical-keyboard-and-mouse.md) AC-20. | FR-004, ADR-0003 | Teste de unidade em `:client-core` e de integração em `internal/server` com `Injector` simulado; o teclado recolhido pelo Android, no aparelho (`VAL`) |
| AC-8 | Em sessão simulada estável com ≥ 150 eventos de teclado (≥ 30 s a ≥ 5 eventos/s), 100% dos eventos são confirmados por `InputAck` sem agrupamento nem descarte. | FR-004, NFR-001 | Teste de integração com relógio e `Injector` simulados |
| AC-9 | Nenhum teste automatizado desta especificação chama `SendInput` real ou digita na sessão do usuário. | RULE-002, ADR-0005 | Verificação automática em `scripts/verify.sh` e revisão |
| AC-10 | Em sessão real na rede de NFR-001 (≥ 30 s, ≥ 5 eventos/s): 0% de perda de eventos de teclado, latência de entrada ≤ 50 ms (percentil 95), entrega correta de texto via `KEYEVENTF_UNICODE`, teclas especiais, setas, `F1`–`F12` e atalhos com modificadores usando o IME do aparelho do mantenedor. | FR-004, NFR-001, ADR-0003, ADR-0006 | Validação manual registrada (`VAL`), liberada pelo gate de operação irreversível |
| AC-11 | `Win` tocado duas vezes, mesmo em até 350 ms, envia `Key(Win, 1)` e `Key(Win, 0)` e volta a inativo; o toque longo trava `Win`. Com `Ctrl` e `Alt` ativos, `Del` não é enviado e o aviso é exibido. | FR-004, ADR-0003 | Teste de unidade em `:client-core` |
| AC-12 | Com palavra em composição, tecla especial, clique, aperto ou soltura do mouse, toque em um modificador e ocultar o teclado enviam a palavra antes da ação. Depois de tecla especial, `Enter` ou `Tab` do IME, toque em `Ctrl`, `Alt` ou `Win`, atalho, clique ou aperto, o campo volta ao sentinela (um campo sem texto não muda, e `Shift` não mexe nele), e uma mudança feita no campo anterior é descartada. | FR-004, ADR-0006 | Teste de unidade em `:client-core`; o reinício do teclado virtual, no aparelho (`VAL`) |
| AC-13 | Texto já enviado que volta a ser marcado como composição não gera evento; apagar dentro dela envia os `Backspace` na hora e substituir espera a confirmação. Confirmado o texto, o computador fica igual ao campo, qualquer que seja a sequência de mudanças, e nunca recebe meio par substituto. | FR-004, ADR-0006 | Teste de unidade em `:client-core` |
| AC-14 | Segurar Backspace no teclado virtual com o campo vazio continua apagando no computador até a tecla ser solta. | FR-004, ADR-0006 | Validação no aparelho (`VAL`) |

## Casos-limite

- **Colar texto longo pelo teclado virtual (ex.: 2500 bytes):** o cliente divide em 3 eventos `Text` (≤ 1024 bytes cada,
  cortando em fronteira de caractere UTF-8) e envia na ordem exata.
- **Backspace com campo vazio no Android:** o caractere sentinela garante que cada toque em Backspace no IME gere
  `Key(Backspace, 1)` + `Key(Backspace, 0)`, e segurar a tecla continua apagando, porque o campo não recomeça a cada
  caractere. O botão `Backspace` da barra especial é um caminho que não depende do IME. Apagar uma palavra que ainda
  estava em composição não envia nada.
- **Cursor do campo movido pelo teclado virtual** (deslizar o dedo na barra de espaço ou usar as setas dele): o cursor
  não passa para antes do sentinela, que nunca é enviado. O que for digitado ou apagado no meio do texto deixa o
  computador igual ao campo.
- **Tecla já pressionada recebendo outro `pressed = 1`:** o host repete o pressionamento, e uma única soltura basta.
- **Tecla já solta recebendo `pressed = 0`:** o host só confirma o evento; soltar no Windows poderia afetar uma tecla
  que alguém segura no teclado do próprio computador.
- **Substituição de palavra pelo IME durante composição:** se a palavra ainda estava em composição (não enviada), o
  cliente só envia o texto final confirmado; se o IME substituir texto já enviado, o cliente envia o número exato de
  `Key(Backspace)` seguido do novo `Text`, na confirmação ou antes da próxima ação.
- **Apagar o espaço depois de uma palavra, e o teclado voltar a sublinhá-la:** sai um único `Backspace`; a palavra
  não é apagada nem reenviada.
- **Emoji trocado por outro:** o cliente apaga o emoji anterior inteiro (um `Backspace`) e digita o novo, nunca meio
  par substituto. Um emoji formado por vários caracteres Unicode (bandeira, tom de pele, família) gera um `Backspace`
  para cada um; em um programa que apaga o emoji de uma vez, as letras antes dele também podem sumir.
- **Modificador tocado com palavra em composição:** a palavra é enviada como texto antes da tecla do modificador, e só o
  que for digitado depois vira atalho.
- **Caps Lock ativado no host Windows:** `Text` via `KEYEVENTF_UNICODE` ignora Caps Lock e layout do Windows
  (documentado), preservando maiúsculas/minúsculas exatas digitadas no Android; atalhos `Key` usam códigos virtuais.
- **Sessão vai para `Reconnecting` com teclado aberto:** o teclado do sistema é recolhido e a barra especial sai da
  tela; o texto em composição e todos os modificadores locais são descartados sem enviar novos eventos. Depois de
  reconectar, o teclado só volta quando o usuário o abre.
- **Android recolhe o teclado sozinho** (Voltar ou a tecla de recolher do próprio teclado): vale como `"Ocultar
  teclado"`; a barra especial sai da tela e nenhum modificador continua pressionado no computador.
- **Teclado virtual que não abre**, por haver um teclado ligado ao celular: a barra especial aparece sozinha
  ([SPEC-009](SPEC-009-session-screen.md#casos-limite)).

## Erros

| Situação | O usuário vê | Estado |
|---|---|---|
| Usuário aciona `Ctrl + Alt + Del` | Aviso discreto: `"O Windows não permite enviar Ctrl+Alt+Del remotamente."` | Modificadores one-shot soltos; sessão permanece `Active` |
| Janela elevada (UIPI) em foco no Windows | Nada automático (o Windows ignora a digitação); limitação documentada | Sessão permanece `Active` |
| Tela protegida (UAC, bloqueio) ativa | Aviso de tela protegida de [SPEC-003](SPEC-003-screen-streaming.md) | Sessão permanece `Active`; entrada não aplicada pelo Windows |
| `InputRejected(unknown_key)` ou `invalid_text` | Nada para o usuário (log de diagnóstico sem registrar o texto digitado) | Evento ignorado no host; sessão permanece `Active` |
| Sessão em `Reconnecting` | Teclado e barra de teclas especiais fora da tela | Nenhum evento de teclado enviado |

## Interface

- **Aprovação:** aprovado pelo mantenedor em 2026-12-24, com a tela da sessão ([SPEC-009](SPEC-009-session-screen.md)).
- **Referência externa:** documento do OpenPencil do mantenedor, página "App Android".
- **Acionamento:** botão `"Teclado"` da [tela da sessão](SPEC-009-session-screen.md#onde-fica-cada-controle), com o nome
  `"Mostrar teclado"` no leitor de tela.
- **Layout com teclado aberto:** a **barra de teclas especiais** fica colada acima do teclado virtual do sistema, na
  largura toda, com 56 dp de altura. As teclas rolam para o lado, e o botão `"Ocultar teclado"` fica parado na ponta
  direita. O que acontece com o vídeo e com os outros controles está na SPEC-009, no
  [modo retrato](SPEC-009-session-screen.md#modo-retrato) e no
  [modo paisagem](SPEC-009-session-screen.md#modo-paisagem).
- **Grupos da barra de teclas especiais:**
  - **Grupo principal:** `Esc`, `Tab`, `Ctrl`, `Alt`, `Shift`, `Win`, `Del`, `Backspace`, `Enter`, `←`, `↑`, `↓`, `→`,
    `Espaço`, `F1–F12` (alterna para o grupo de função).
  - **Grupo `F1–F12`:** `Voltar`, `F1`, `F2`, `F3`, `F4`, `F5`, `F6`, `F7`, `F8`, `F9`, `F10`, `F11`, `F12`.
  - Cada grupo abre na primeira tecla.
- **Estados visuais das teclas da barra:**
  - Tecla comum: normal e pressionada.
  - Modificador (`Ctrl`, `Alt`, `Shift`, `Win`):
    - **Inativo:** estilo padrão.
    - **Ativo (próxima tecla):** destaque preenchido + marcador de ponto (`•`); leitor de tela: `"Ctrl ativado para a
      próxima tecla"`.
    - **Travado:** destaque preenchido + anel em volta e ícone de cadeado pequeno; leitor de tela: `"Ctrl travado. Toque
      para soltar"`.
- **Fora de `Active`**, a barra não aparece.
- **Acessibilidade:** áreas de toque ≥ 48 dp; as teclas, inclusive os modificadores, se apresentam ao leitor de tela
  como botões, com rótulos descritivos (`"Escape"`, `"Delete"`, `"Seta para cima"`, `"Seta para baixo"`, `"Seta para
  esquerda"`, `"Seta para direita"`, `"Teclas F1 a F12"`); nenhuma informação depende apenas de cor.

## Histórico

- 2026-12-23 — Captura de texto, Modificadores, Interface, AC-11 — regras em uso confirmadas; quando `Win` trava
- 2026-12-23 — Modificadores, AC-7, Casos-limite — teclado recolhido pelo Android também solta os modificadores
- 2026-12-23 — Captura de texto, AC-6, AC-12, AC-13, Casos-limite — ordem entre composição e ações
- 2026-12-23 — Injeção no host, Interface, AC-1, AC-2, AC-4, AC-7 — soltura sem aperto; barra fora da tela na queda
- 2026-12-23 — Captura de texto, AC-6, Casos-limite — só a tecla tocada vira atalho; cursor do campo movido pelo teclado
- 2026-12-24 — Captura de texto, AC-6, AC-12 — o campo recomeça quando `Ctrl`, `Alt` ou `Win` é ativado
- 2026-12-24 — Captura de texto, Modificadores, Injeção, AC-7, AC-14, Interface — tela nova; teclado ligado ao celular
- 2026-12-24 — Modificadores, AC-7 — `Alt` ou `Win` sem uso é solto com o `Ctrl` apertado, para nenhum menu abrir
- 2026-12-26 — Mecanismos — o que a conferência com entrada real confirmou no Windows
