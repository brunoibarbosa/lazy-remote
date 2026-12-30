---
id: SPEC-007
title: Teclado e mouse ligados ao celular
status: Implemented
created: 2026-12-23
updated: 2026-12-30
related: [FR-003, FR-004, FR-006, FR-007, NFR-001, RULE-002, ADR-0003, ADR-0005, ADR-0006, ADR-0012, RES-005, RES-007, SPEC-001, SPEC-002, SPEC-003, SPEC-004, SPEC-005, SPEC-006, SPEC-008, SPEC-009]
superseded_by:
---

# SPEC-007 — Teclado e mouse ligados ao celular

## Resumo

Descreve como um teclado e um mouse ligados ao celular, por Bluetooth ou USB, controlam o computador durante a sessão. O
mouse move o cursor para o ponto indicado na imagem. O teclado envia a **posição** de cada tecla, e o Windows aplica o
idioma dele, como faria com um teclado ligado ao próprio computador. A especificação cobre também o que impede uma tecla
ou um botão de ficar preso. A tela sem controles está na [SPEC-008](SPEC-008-immersive-mode.md).

## Escopo

**Dentro:**

- Movimento, cinco botões e roda de um mouse, e o uso básico de um touchpad externo.
- Teclas de um teclado completo, com tecla segurada e atalhos.
- Teclas que o Android guarda para si e o que usar no lugar delas.
- Soltura de teclas e botões quando algo interrompe o uso.
- Convivência com o toque e com a barra de teclas especiais.
- Tabela fechada de posições da mensagem `KeyPosition`.

**Fora:**

- Modo imersivo e o aviso de aparelho ligado ([SPEC-008](SPEC-008-immersive-mode.md)).
- Prender o ponteiro ao aplicativo, usado por jogos.
- Canetas, controles de jogo e teclas de mídia.
- Forma do cursor do Windows, como a mão ou a barra de texto ([SPEC-003](SPEC-003-screen-streaming.md)).

## Comportamento

### Natureza do contrato e mecanismos externos

A mensagem `KeyPosition` e a tabela de posições são do projeto
([ADR-0012](../architecture/adr/ADR-0012-physical-keyboard-and-mouse.md)). Estes são os mecanismos externos de que ela
depende:

| Mecanismo | Situação | Onde é confirmado |
|---|---|---|
| Posição da tecla informada pelo Android (`getScanCode()`) | Confirmado no aparelho do mantenedor ([RES-005](../knowledge/research/RES-005-android-physical-keyboard-and-mouse.md#experimentos)) | Experimentos E5 e E7 |
| Movimento, botões e roda do mouse sem captura | Confirmado no aparelho do mantenedor (RES-005) | Experimentos E1 e E2 |
| `SendInput` com `KEYEVENTF_SCANCODE` e `KEYEVENTF_EXTENDEDKEY` | Confirmado em 103 das 104 posições. O `Shift` direito chega sem a marca de estendida, como a Microsoft descreve ([entrada do teclado](https://learn.microsoft.com/en-us/windows/win32/inputdev/about-keyboard-input)) | [RES-007](../knowledge/research/RES-007-real-input-on-windows.md#resultados), experimentos E6 e E7 |
| `SendInput` com `MOUSEEVENTF_XDOWN` e `MOUSEEVENTF_XUP` | Confirmado ([Microsoft](https://learn.microsoft.com/en-us/windows/win32/api/winuser/ns-winuser-mouseinput)) | RES-007, experimentos E3 e E25 |
| Num Lock com a marca de tecla estendida | Confirmado ([Microsoft](https://learn.microsoft.com/en-us/windows/win32/api/winuser/nf-winuser-keybd_event)) | RES-007, experimento E9 |
| `Ctrl` apertado enquanto `Alt` ou `Win` é solto, para nenhum menu abrir | Confirmado ([AutoHotkey](https://www.autohotkey.com/docs/v2/lib/A_MenuMaskKey.htm)) | RES-007, experimento E15 |

### Quando vale

- A entrada vale na tela de sessão, em `Active`, com os controles à mostra ou no modo imersivo. Com o vídeo pausado, o
  controle continua, como no toque ([SPEC-003](SPEC-003-screen-streaming.md)).
- **As teclas vão sempre para o computador.** Os botões da sessão não recebem o foco do teclado; eles são usados por
  toque, pelo mouse ou pelo leitor de tela. É a exceção à navegação por teclado dos
  [padrões de interface](../governance/ui-standards.md#acessibilidade): na sessão, o teclado é o do computador.
- Com um diálogo ou a lista de telas abertos, as teclas e o mouse agem só neles: as setas e o `Tab` andam entre as
  opções, o `Enter` escolhe e o `Esc` fecha. O painel de atalhos não conta: com ele aberto, as teclas continuam indo
  para o computador.
- Em `Reconnecting`, as teclas são descartadas: nada é enviado, e nenhuma tecla aciona um botão da tela. Só a pergunta
  de encerramento, se estiver aberta, continua respondendo a elas.
- Nas outras telas, o teclado e o mouse funcionam como em qualquer aplicativo do Android.
- Vale a entrada de qualquer aparelho externo, mesmo um que o Android não reconheça como teclado ou mouse. O que o
  Android reconhece só serve para oferecer o modo imersivo ([SPEC-008](SPEC-008-immersive-mode.md)).
- O aplicativo não grava nem registra as teclas digitadas.

### Mouse

| Ação | O que o cliente envia |
|---|---|
| Mover sobre a área do vídeo | `MouseMoveAbsolute` com o pixel do quadro embaixo do ponteiro, com o agrupamento da [SPEC-004](SPEC-004-touch-cursor-control.md) |
| Apertar e soltar o botão esquerdo, direito ou do meio | `MouseButton` 1, 2 ou 3, pressionado e solto em separado |
| Apertar e soltar um botão lateral | `MouseButton` 4 (voltar) ou 5 (avançar) |
| Girar a roda, ou incliná-la para os lados | `MouseWheel` vertical ou horizontal, 120 por passo, com o mesmo sinal do Windows |

- **Posição:** a conversão é a da [SPEC-004](SPEC-004-touch-cursor-control.md), com uma diferença: fora da parte visível
  da imagem, vale o ponto mais próximo dela, para que o cursor alcance as bordas da tela do computador.
- **Modo de controle:** o mouse age sempre pela posição, tanto em Trackpad quanto em Toque Direto.
- **Onde o mouse é do aplicativo:** fora da área do vídeo e sobre o que o aplicativo mostra por cima dele para ser
  clicado, como `"100%"`, `"Retomar vídeo"`, `"Encerrar sessão"`, o painel de atalhos e o aviso de teclado e mouse. Ali,
  nada vai para o computador. Um aviso sem botão deixa o clique passar. Um arrastar que começou no vídeo continua até o
  botão ser solto, mesmo que o ponteiro passe por esses lugares.
- **Ordem:** o movimento pendente é enviado antes de qualquer botão ou roda.
- **Quadro atual:** como no Toque Direto, o mouse só vale sobre um quadro da `StreamConfig` atual. Até ele chegar, e na
  [falha de captura](SPEC-009-session-screen.md#avisos), o mouse não gera eventos, exceto a soltura de um botão.
- **Vários botões:** cada um é apertado e solto por conta própria, então dá para arrastar com qualquer um deles.
- **Roda com passos menores:** a fração que não completa uma unidade é guardada e somada à próxima.
- **Imagem maior que a área do vídeo**, porque está ampliada ou porque o teclado do celular está aberto no
  [modo paisagem](SPEC-009-session-screen.md#modo-paisagem): do primeiro movimento do mouse até um gesto de toque mover
  o cursor, ela deixa de acompanhar o cursor ([SPEC-004](SPEC-004-touch-cursor-control.md)), porque correria embaixo de
  um ponteiro parado. Quem a move é a borda: com o ponteiro a menos de 16 dp de um lado em que há mais imagem, ela anda
  para esse lado, 300 dp por segundo, até acabar ou o ponteiro sair dali. A seta fica no ponteiro, e o computador recebe
  a posição nova, também no meio de um arrastar. Um gesto de toque interrompe esse movimento até o mouse se mover de
  novo.
- **Botões laterais:** o Android pode entregá-los como botões, como as teclas Voltar e Avançar ou das duas formas. O
  computador recebe um aperto e uma soltura só, e o Voltar que vem do mouse não tem efeito no aplicativo.

**Seta.** Sobre o vídeo aparece só a seta do computador. O ponteiro do Android fica visível onde o mouse é do aplicativo
e, em `Reconnecting`, na tela toda, para o usuário acertar os botões. Depois que um mouse é ligado, ele só some do vídeo
no primeiro movimento: se já começasse escondido, o Android 13 perderia os movimentos com o celular deitado
([RES-005](../knowledge/research/RES-005-android-physical-keyboard-and-mouse.md)).

Enquanto o mouse se move, a seta é desenhada na posição dele, sem esperar o computador. Passados 250 ms sem movimento,
vale a última posição informada pelo computador (`CursorPosition`), que pode ser outra se um programa ou alguém moveu o
cursor. Se o computador informa que o cursor está oculto, a seta some.

**Touchpad externo.** Mover o ponteiro com um dedo e clicar funcionam como no mouse, e um toque é um clique esquerdo. Do
Android 14 em diante, o sistema identifica os gestos: deslizar dois dedos rola e nunca clica, por menor que seja o
deslize; um toque seguido de deslize arrasta; e a pinça não tem efeito. Do 10 ao 13 ele não identifica, e todo deslize
sem botão apertado vira rolagem, para que rolar nunca arraste uma janela ou um arquivo por engano. A rolagem usa a
distância e o sentido da [SPEC-004](SPEC-004-touch-cursor-control.md).

### Teclado

- Cada tecla envia `KeyPosition(posição, 1)` ao ser apertada e `KeyPosition(posição, 0)` ao ser solta. O cliente
  converte o número que o Android informa pela [tabela de posições](#posições-das-teclas).
- **O idioma é o do Windows.** Letras, símbolos, acentos e AltGr saem conforme o teclado configurado no computador, e
  não conforme o idioma escolhido no Android.
- **Tecla segurada:** as repetições automáticas do Android são enviadas como novos apertos. Uma repetição só sai depois
  que o computador confirmou o aperto anterior daquela tecla, para que ela não continue agindo depois de solta em uma
  rede lenta; as que chegam antes disso não são enviadas. `Ctrl`, `Alt`, `Shift` e `Win` não se repetem.
- **Caps Lock, Num Lock e Scroll Lock** mudam o estado no computador. As luzes do teclado seguem o Android e podem
  mostrar outro estado.
- **Tecla fora da tabela**, como volume e mídia: fica com o Android. A tecla Voltar de um teclado age como o Voltar do
  Android.
- O cliente trata a tecla antes do teclado virtual, e o Android não faz mais nada com ela. Assim, `Esc` e `Alt`+`Esc`
  não acionam nada no celular.
- **`Ctrl`+`Alt`+`Del`:** o `Del` não é enviado e aparece o aviso da [SPEC-005](SPEC-005-virtual-keyboard.md). Vale
  para qualquer mistura do teclado físico com a barra de teclas especiais.

**Teclas que o Android guarda para si.** Elas não chegam ao aplicativo:

| No celular | Use no lugar | O que o Windows faz |
|---|---|---|
| `Win` | `Ctrl`+`Esc` | Abre o Menu Iniciar |
| `Alt`+`Tab` | `Ctrl`+`Alt`+`Tab` | Mostra as janelas abertas; as setas e o `Enter` escolhem |
| `Win` com outra tecla | `Win` na barra de teclas especiais, seguido da tecla no teclado físico | O atalho |
| `Ctrl`+Espaço, do Android 10 ao 12 | `Ctrl` na barra de teclas especiais, seguido do Espaço no teclado físico | O atalho |
| PrintScreen, do Android 10 ao 12 | A Ferramenta de Captura, pelo Menu Iniciar | Captura a tela |
| Menu, em celulares Xiaomi | `Shift`+`F10` | Abre o menu de contexto |

O modo imersivo não tem a barra de teclas especiais: para usar o que depende dela, é preciso sair do modo. Outros
fabricantes podem guardar outras combinações.

### Atalho do modo imersivo

`Ctrl`+`Alt`+`Shift`+`Enter` entra no modo imersivo e sai dele ([SPEC-008](SPEC-008-immersive-mode.md)). Valem as teclas
dos dois lados e os dois `Enter`, menos o AltGr, que não conta como `Alt`. Quando o `Enter` é apertado, as outras três
teclas já estão apertadas no computador. Por isso o cliente:

1. não envia o `Enter`;
2. solta tudo o que está apertado no computador, como em toda [troca de modo de tela](#nada-fica-apertado);
3. ignora as quatro teclas até que cada uma seja solta e apertada de novo.

Segurar o atalho muda o modo uma vez só. Fora de `Active`, ele não faz nada e também não é enviado.

### Nada fica apertado

O cliente guarda, por aparelho, as teclas e os botões que estão apertados no computador.

| Situação | O que o cliente faz |
|---|---|
| A janela do aplicativo perde o foco: gaveta de notificações, diálogo do sistema, outro aplicativo, segundo plano | Envia `ReleaseAll`, se houver algo apertado |
| A lista de telas ou a pergunta de encerramento abre | Envia `ReleaseAll`, se houver algo apertado, porque as teclas e o mouse passam a ser dela |
| O modo de tela da sessão muda: retrato, paisagem ou imersivo ([SPEC-008](SPEC-008-immersive-mode.md)) | Envia `ReleaseAll`, se houver algo apertado, porque a imagem muda de lugar embaixo do ponteiro |
| O Android toma para si uma combinação já começada, como `Alt`+`Tab`, e cancela a tecla apertada | Solta essa tecla. `Alt` e `Win` são soltos com o `Ctrl` apertado, para nenhum menu abrir no Windows |
| Um aparelho é desligado | Solta o que só aquele aparelho mantinha apertado |
| Queda da conexão ou fim da sessão | Esquece o que estava apertado; o host solta por conta própria |

- Uma tecla ou um botão que já estava apertado quando a entrada passa a valer é **ignorado** até ser solto e apertado de
  novo, e a soltura dele não é enviada. É o caso do que continua apertado depois das situações da tabela, do que foi
  apertado em `Reconnecting` ou com um diálogo ou a lista de telas aberta e da tecla cujo aperto o Android guardou.
- `ReleaseAll` também devolve ao estado inativo os modificadores da barra de teclas especiais.
- O que o Windows recusa soltar fica por conta do [host](#no-host).

### Uso junto com o toque e a barra de teclas

- Os gestos da [SPEC-004](SPEC-004-touch-cursor-control.md) e os controles da [SPEC-009](SPEC-009-session-screen.md)
  continuam valendo. Enquanto um botão do mouse está apertado, um toque novo no vídeo ou no trackpad é ignorado.
- Um modificador ativo na barra vale para a próxima tecla ou o próximo clique físico e, se não estiver travado, é solto
  logo depois da soltura dessa tecla ou desse botão. `Ctrl`, `Alt` e `Shift` físicos não contam como a próxima tecla:
  `Win` na barra e `Shift`+`S` no teclado físico chegam ao computador como `Win`+`Shift`+`S`.
- Com `Ctrl` ou `Alt` apertado no teclado físico, uma letra, um número ou o espaço do teclado virtual vira atalho, como
  com o modificador da barra.
- `Ctrl`, `Alt`, `Shift` e `Win` podem estar apertados na barra e no teclado físico ao mesmo tempo. O host só solta a
  tecla no Windows quando os dois a soltaram.
- Se a mesma tecla está apertada em dois teclados, ou o mesmo botão em dois aparelhos ou em um arrastar por toque, o
  cliente só envia a soltura quando todos soltaram.
- Com o teclado virtual aberto, uma palavra em composição é enviada antes da tecla física ou do clique do mouse, como
  antes de uma tecla da barra ([SPEC-005](SPEC-005-virtual-keyboard.md)).
- Com um teclado físico ligado, o Android normalmente não abre o teclado virtual. `"Mostrar teclado"` abre a barra de
  teclas especiais mesmo assim.

### No host

- `KeyPosition(position, pressed)`: o host confere `position` na tabela fechada e `pressed ∈ {0, 1}`. Um valor fora
  disso é recusado com `InputRejected(unknown_key)` ou `InputRejected(out_of_range)`, sem chamar o `Injector`.
- A injeção usa `KEYEVENTF_SCANCODE` com o byte baixo da posição, mais `KEYEVENTF_EXTENDEDKEY` quando o byte alto é
  `0xE0`. Num Lock e Pause são injetadas pelo código virtual (`VK_NUMLOCK`, com a marca de tecla estendida, e
  `VK_PAUSE`), porque o Windows documenta para as duas o mesmo código de posição.
- Os botões 4 e 5 usam `MOUSEEVENTF_XDOWN` e `MOUSEEVENTF_XUP`, com `XBUTTON1` e `XBUTTON2`.
- **Ordem ao soltar tudo:** em `ReleaseAll`, na queda e no fim da sessão, o host solta primeiro as teclas comuns e os
  botões, depois `Alt`, `Win`, `Shift` e `Ctrl`, nessa ordem. Se `Alt` ou `Win` estiver apertado sem o `Ctrl`, ele
  aperta o `Ctrl` antes. Com o `Ctrl` apertado, soltar `Alt` não abre o menu da janela, e soltar `Win` não abre o Menu
  Iniciar.
- **Soltura recusada:** durante uma [tela protegida](SPEC-003-screen-streaming.md#tela-protegida), o Windows recusa a
  soltura. O host a guarda, confere a cada 500 ms, só por leitura, se a tela protegida saiu, e então solta. Vale também
  com o vídeo pausado, depois de uma queda e depois do fim da sessão, enquanto o host estiver aberto. Um aperto novo da
  mesma tecla ou do mesmo botão cancela a soltura guardada. Se o Windows recusar três vezes fora de uma tela protegida,
  o host registra a falha, sem a tecla, e deixa para a próxima soltura.
- Aperto repetido, soltura sem aperto, confirmação e ordem seguem a [SPEC-001](SPEC-001-session-protocol.md) e a
  [SPEC-005](SPEC-005-virtual-keyboard.md).

### Posições das teclas

`position` é um `u16` no formato do Windows: o byte baixo é o código da tecla (Scan 1) e o byte alto é `0x00` ou o
prefixo da tecla. São as 107 teclas de um teclado ABNT2 completo. Nenhuma outra é aceita, inclusive Ligar e Suspender.

| Tecla | Número no Android | `position` |
|---|---|---|
| `Esc`, letras, dígitos, símbolos, Espaço, `Enter`, `Tab`, Backspace, `Ctrl` e `Alt` da esquerda, os dois `Shift`, `F1` a `F10`, Caps Lock, Num Lock, Scroll Lock e, no teclado numérico, os números, `*`, `-`, `+` e a tecla decimal (`,` no ABNT2) | 1 a 83 | O mesmo número, `0x0001` a `0x0053` |
| Tecla ao lado do `Z` (`\ \|` no ABNT2) | 86 | `0x0056` |
| `F11`, `F12` | 87, 88 | `0x0057`, `0x0058` |
| `/ ?` do ABNT2 | 89 | `0x0073` |
| `.` do teclado numérico do ABNT2 | 121 | `0x007E` |
| `Enter` e `/` do teclado numérico | 96, 98 | `0xE01C`, `0xE035` |
| `Ctrl` da direita, AltGr | 97, 100 | `0xE01D`, `0xE038` |
| `Win` da esquerda, `Win` da direita, Menu | 125, 126, 127 | `0xE05B`, `0xE05C`, `0xE05D` |
| Home, `↑`, Page Up | 102, 103, 104 | `0xE047`, `0xE048`, `0xE049` |
| `←`, `→` | 105, 106 | `0xE04B`, `0xE04D` |
| End, `↓`, Page Down | 107, 108, 109 | `0xE04F`, `0xE050`, `0xE051` |
| Insert, `Del` | 110, 111 | `0xE052`, `0xE053` |
| PrintScreen, Pause | 99, 119 | `0xE037`, `0xE11D` |

## Cenários

### Cenário 1 — Escrever com acento em um teclado ABNT2

- **Dado** uma sessão `Active`, um teclado ABNT2 ligado ao celular com o Android em inglês, e o Windows com o teclado em
  português (ABNT2)
- **Quando** o usuário digita `ação` e `Ctrl`+`/`
- **Então** cada tecla chega pela posição, o Windows monta `ação`, e o programa recebe o atalho `Ctrl`+`/`

### Cenário 2 — Arrastar com o mouse segurando `Shift`

- **Dado** uma sessão `Active` com teclado e mouse
- **Quando** o usuário segura `Shift`, aperta o botão direito sobre um arquivo, arrasta e solta o botão e a tecla
- **Então** o computador recebe, nesta ordem, `Shift` apertado, a posição, o botão direito apertado, os movimentos, o
  botão solto e o `Shift` solto

### Cenário 3 — Abrir as notificações com uma tecla apertada

- **Dado** o usuário segurando `Ctrl` no teclado físico
- **Quando** ele abre a gaveta de notificações e volta para a sessão sem soltar a tecla
- **Então** o computador recebe a soltura quando a gaveta abre; na volta, o `Ctrl` é ignorado até ser solto e apertado
  de novo

### Cenário 4 — Pedido de permissão do Windows no meio de um atalho

- **Dado** o usuário apertando `Ctrl`+`Shift`+`Enter` para abrir um programa como administrador
- **Quando** o Windows mostra a tela protegida, o usuário solta as teclas, e a tela volta
- **Então** o host faz as solturas que o Windows tinha recusado, e nem `Ctrl` nem `Shift` continua apertado no
  computador, mesmo que a conexão tenha caído nesse meio-tempo

### Cenário 5 — Teclado desligado com uma tecla apertada

- **Dado** o usuário segurando `→`, com o mouse também em uso
- **Quando** o teclado é desligado ou fica sem bateria
- **Então** o computador recebe a soltura da `→`, e o mouse continua funcionando

### Cenário 6 — Botão lateral no navegador

- **Dado** um navegador aberto no computador e a sessão no modo imersivo
- **Quando** o usuário aperta o botão lateral "voltar" do mouse
- **Então** o navegador volta uma página, e o aplicativo continua no modo imersivo

### Cenário 7 — Cursor movido no computador

- **Dado** o mouse físico parado há mais de 250 ms
- **Quando** alguém move o mouse ligado ao computador
- **Então** a seta do celular acompanha; no próximo movimento do mouse físico, ela vai para a posição dele

### Cenário 8 — `Alt`+`Tab` por hábito

- **Dado** uma sessão `Active` com um teclado físico e um editor aberto no computador
- **Quando** o usuário aperta `Alt`+`Tab`, e o Android abre os aplicativos recentes
- **Então** o computador recebe a soltura do `Alt` com o `Ctrl` apertado, o menu do editor não abre, e a sessão continua

## Critérios de aceite

| ID | Critério | Requisitos | Verificação |
|---|---|---|---|
| AC-1 | As 107 teclas da tabela viram a mesma `position` nos dois lados; um número do Android fora da tabela não gera evento e a tecla fica com o Android. | FR-006, ADR-0012 | Tabela de referência em `testdata/protocol`, lida por teste de unidade em `:client-core` e em `internal/input` |
| AC-2 | O host injeta cada `position` com o código e a marca de tecla estendida da tabela; Num Lock e Pause vão pelo código virtual, e só Num Lock leva a marca; qualquer outro valor gera `InputRejected`, sem chamar o `Injector`. | FR-006, ADR-0012 | Teste de unidade em `internal/input` e de integração em `internal/server` com `Injector` simulado |
| AC-3 | Apertar e soltar uma tecla geram um evento cada. Uma repetição só é enviada depois da confirmação do aperto anterior da mesma tecla, as outras são descartadas, e modificadores não se repetem. | FR-006, NFR-001 | Teste de unidade em `:client-core` com confirmações simuladas |
| AC-4 | O Android não age com nenhuma tecla da tabela que ele entrega ao aplicativo, nem ao apertar nem ao soltar, inclusive `Esc`; volume e mídia continuam com ele. Nenhuma tecla foca ou aciona um botão da sessão. | FR-006 | Teste de unidade da decisão em `:client-core` e validação no aparelho (`VAL`) |
| AC-5 | A posição do mouse vira o pixel do quadro com erro de até 5 px em 1920×1080 a 100% e com zoom; fora da imagem, vira o pixel mais próximo da parte visível. Sem quadro da `StreamConfig` atual ou com falha de captura, o mouse não gera eventos, e a soltura de um botão sai assim mesmo. | FR-003, FR-006 | Teste de unidade em `:client-core` |
| AC-6 | Cada um dos cinco botões é apertado e solto em separado, também com outro já apertado, e o movimento pendente sai antes. Os laterais chegam ao computador uma vez só, quer o Android os entregue como botões, como teclas ou das duas formas, e o Voltar que vem do mouse não tem efeito no aplicativo. | FR-006, ADR-0012 | Teste de unidade em `:client-core` e de integração em `internal/server`; origem da tecla no aparelho (`VAL`) |
| AC-7 | Um passo da roda envia 120 com o sinal do Windows, nos dois eixos; frações se somam sem perda. | FR-006 | Teste de unidade em `:client-core` |
| AC-8 | Em um touchpad, um toque clica. Do Android 10 ao 13, um deslize sem botão apertado rola e nunca aperta o botão esquerdo; do 14 em diante, a rolagem identificada pelo Android rola e nunca clica, o deslize com o botão apertado arrasta, e a pinça não gera evento. | FR-006 | Teste de unidade em `:client-core` |
| AC-9 | A seta segue o mouse na hora, volta à posição do computador 250 ms depois do último movimento e some quando o computador informa cursor oculto. Com a imagem maior que a área do vídeo, ela não anda quando a `CursorPosition` causada pelo mouse cai na margem de acompanhamento; anda com o ponteiro a menos de 16 dp de um lado em que há mais imagem, e o computador recebe a posição nova; e volta a acompanhar o cursor quando um gesto de toque o move. | FR-006 | Teste de unidade em `:client-core` com relógio simulado |
| AC-10 | Perda de foco, abertura de um diálogo ou da lista de telas e troca de modo de tela enviam `ReleaseAll` quando há algo apertado; desligar um aparelho solta só o que era só dele. O que continua apertado, e o que foi apertado em `Reconnecting` ou com um diálogo ou a lista aberta, é ignorado até ser solto e apertado de novo. | FR-006, ADR-0012 | Teste de unidade em `:client-core`; aviso do Android no aparelho (`VAL`) |
| AC-11 | Depois de uma queda e da reconexão, nenhuma tecla ou botão está apertado no computador, e uma tecla ainda segurada não é apertada de novo sozinha. O host solta na ordem definida, com o `Ctrl` apertado enquanto solta `Alt` ou `Win`. | FR-006, ADR-0003 | Teste de unidade em `:client-core` e de integração em `internal/server` com `Injector` simulado |
| AC-12 | `Ctrl`+`Alt`+`Shift`+`Enter` muda o modo uma vez, não envia o `Enter`, envia `ReleaseAll` e ignora as quatro teclas até serem soltas. A mesma combinação sem o `Shift`, ou com o AltGr no lugar do `Alt`, é enviada normalmente. | FR-006, FR-007 | Teste de unidade em `:client-core` |
| AC-13 | Com `Ctrl` e `Alt` apertados no teclado físico, ativos na barra ou um em cada lugar, o `Del` dos dois lugares não é enviado e o aviso aparece. Com `Ctrl` ou `Alt` físico apertado, uma letra do teclado virtual é enviada como `Key`, e não como texto. | FR-006 | Teste de unidade em `:client-core` |
| AC-14 | Um modificador da barra vale para a próxima tecla ou o próximo clique físico e, se não estiver travado, é solto depois da soltura. Um modificador físico não conta como a próxima tecla: `Win` da barra com `Shift`+`S` físicos chega como `Win`+`Shift`+`S`. A mesma tecla ou o mesmo botão apertado em dois lugares (barra, teclados, mouse, touchpad ou arrastar por toque) só é solto no Windows quando todos soltam. | FR-006 | Teste de unidade em `:client-core` e de integração em `internal/server` com `Injector` simulado |
| AC-15 | Enquanto um botão do mouse está apertado, um toque novo no vídeo ou no trackpad não gera evento. Com um diálogo ou a lista de telas aberta, ou fora de `Active`, nem o teclado nem o mouse geram evento; com o painel de atalhos aberto, as teclas continuam indo para o computador. A pergunta de encerramento responde ao teclado também em `Reconnecting`. | FR-006 | Teste de unidade em `:client-core` |
| AC-16 | Ligar ou desligar um teclado durante a sessão não recria a tela, não derruba a sessão e não muda o zoom. | FR-006 | Validação no aparelho (`VAL`) |
| AC-17 | Em sessão real, com um teclado ABNT2 e um mouse: acentos, símbolos, AltGr, atalhos, tecla segurada, botões laterais e roda funcionam; 0% de perda e latência de entrada de até 50 ms (percentil 95). | FR-006, NFR-001 | Validação manual registrada (`VAL`), liberada pelo gate de operação irreversível |
| AC-18 | Nenhum teste automatizado desta especificação usa `SendInput` real ou rede real. | RULE-002, ADR-0005 | Verificação automática em `scripts/verify.sh` e revisão |
| AC-19 | Um clique do mouse em um botão do aplicativo que está sobre o vídeo aciona o botão e não chega ao computador; um arrastar que começou no vídeo continua ao passar por ele. O ponteiro do Android só aparece onde o mouse é do aplicativo, em `Reconnecting` e, antes do primeiro movimento do mouse, sobre o vídeo. | FR-006 | Teste de unidade da decisão em `:client-core` e validação no aparelho (`VAL`) |
| AC-20 | A soltura recusada durante uma tela protegida é feita em até 1 s depois que ela sai, também com o vídeo pausado, depois de uma queda e depois do fim da sessão; até lá, o host só lê o estado da tela. Fora dela, tenta no máximo três vezes. Um aperto novo da mesma tecla ou do mesmo botão cancela a soltura guardada. | FR-006, ADR-0012 | Teste de integração em `internal/server` com `Injector`, leitura da tela e relógio simulados |
| AC-21 | Uma palavra em composição no teclado virtual chega antes da tecla física ou do clique do mouse. Com um teclado físico ligado, `"Mostrar teclado"` abre a barra de teclas especiais mesmo sem o teclado virtual. | FR-004, FR-006 | Ordem: teste de unidade em `:client-core`. Barra: validação no aparelho (`VAL`) |
| AC-22 | As teclas apertadas não aparecem no log nem em arquivo, no aplicativo e no host, inclusive quando são recusadas. | FR-006 | Host: teste que captura o log. Cliente: revisão do código |
| AC-23 | Quando o Android cancela um `Alt` ou um `Win` apertado, o computador recebe a soltura com o `Ctrl` apertado. A soltura de uma tecla cujo aperto não chegou ao aplicativo não é enviada. | FR-006 | Teste de unidade em `:client-core` |

## Casos-limite

- **Teclado de idioma diferente do Windows:** o que sai é o que o Windows entende daquela posição, como em um teclado
  ligado ao computador. Para corrigir, muda-se o teclado no Windows.
- **Sobras pretas dos lados da imagem:** a seta espera na borda da imagem enquanto o ponteiro estiver na sobra.
- **Ponteiro parado na borda da tela com as barras do Android escondidas:** o Android pode mostrar as barras por cerca
  de 2 segundos. É um limite do sistema ([SPEC-008](SPEC-008-immersive-mode.md#barras-do-android-durante-o-modo)).
- **Laterais da tela em celulares Xiaomi:** o sistema guarda uma faixa de cerca de 20 dp de cada lado, no meio da
  altura. Com o ponteiro ali, a seta para na entrada da faixa, e o clique vale no ponto certo
  ([RES-005](../knowledge/research/RES-005-android-physical-keyboard-and-mouse.md)). No modo imersivo, a imagem ampliada
  também não anda com o ponteiro na faixa; acima e abaixo dela, sim.
- **Todas as telas em um só quadro:** cada pixel do quadro vale mais de um pixel do computador, e o cursor anda em
  passos maiores.
- **Uma tela por vez:** o mouse físico não leva o cursor para outra tela; para isso, o usuário troca de tela.
- **Teclado numérico com o Num Lock desligado no computador:** as teclas viram setas, Home e End, como no Windows.
- **`Ctrl`+Pause:** o programa recebe Pause com `Ctrl`, e não o Break de um teclado ligado ao computador.
- **Janela elevada em foco no Windows:** ela não recebe a entrada, como no toque
  ([SPEC-004](SPEC-004-touch-cursor-control.md)). O Windows não avisa que ignorou
  ([Microsoft](https://learn.microsoft.com/en-us/windows/win32/api/winuser/nf-winuser-sendinput)), e uma tecla solta
  nesse momento pode continuar apertada no computador até ser apertada e solta de novo.
- **Leitor de código de barras ligado ao celular:** age como um teclado e digita no computador.

## Erros

| Situação | O usuário vê | Estado |
|---|---|---|
| `InputRejected` de uma tecla ou de um botão | Nada (registro de diagnóstico sem a tecla) | Sessão `Active` |
| Tela protegida do Windows ativa | O aviso da [SPEC-003](SPEC-003-screen-streaming.md) | Sessão `Active`; a entrada volta com a tela |
| Host com outra versão do protocolo | `"Versões incompatíveis"`, como na [SPEC-002](SPEC-002-connection-pairing-and-session.md) | Sessão não começa |

## Interface

Sem mudança visual. A seta é a da [SPEC-003](SPEC-003-screen-streaming.md). As teclas que o Android guarda para si e as
alternativas ficam no README do aplicativo.

## Histórico

- 2026-12-23 — Todas — teclado e mouse ligados ao celular passam a controlar o computador
- 2026-12-24 — Mouse, Teclado, Nada fica apertado, AC-6, AC-23 — botões laterais e teclas que o Android toma para si
- 2026-12-24 — Quando vale, Nada fica apertado, Casos-limite — teclas na lista de telas e na pergunta de encerramento
- 2026-12-24 — Quando vale, Mouse, AC-8, AC-15 — pergunta de encerramento na queda; rolagem curta não clica
- 2026-12-24 — Mouse, AC-19 — ponteiro do Android à mostra até o primeiro movimento de um mouse
- 2026-12-26 — Mecanismos — o que a conferência com entrada real confirmou no Windows
