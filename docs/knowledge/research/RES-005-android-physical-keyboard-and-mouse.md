---
id: RES-005
title: Teclado e mouse ligados ao celular no Android
status: In Progress
created: 2026-12-23
updated: 2026-12-26
related: [FR-006, FR-007, ADR-0003, ADR-0012, SPEC-007, SPEC-008, SPEC-009]
---

# RES-005 — Teclado e mouse ligados ao celular no Android

## Pergunta

O que o Android, da versão 10 em diante, entrega a um aplicativo quando há um teclado e um mouse ligados ao celular, e
o que acontece quando esse aplicativo ocupa a tela inteira? Como repetir a mesma tecla no Windows?

## Contexto

[FR-006](../../product/requirements.md) pede que um teclado e um mouse ligados ao celular controlem o computador, e
[FR-007](../../product/requirements.md) pede um modo sem controles na tela. O aplicativo trata só toque e teclado
virtual. Ele aceita Android 10 (API 29) ou mais novo e tem `targetSdk` 35.

## Método

1. Leitura da documentação oficial do Android e do Windows, e do código do Android publicado pelo Google (AOSP), nas
   versões 10 a 17.
2. Leitura do código de aplicativos abertos de acesso remoto, só como estudo.
3. Experimentos no celular do mantenedor, em 2026-12-24: Redmi Note 11 (`2201117TL`), Android 13 com HyperOS,
   navegação por gestos e teclado Gboard. Um aplicativo de teste, que só registra e não envia nada, ficou na tela. O
   teclado, o mouse e o touchpad foram **simulados** com as ferramentas `hid` e `uinput` do próprio Android; nenhum
   aparelho físico foi usado. A lista está em [Experimentos](#experimentos).

Não foram lidos o código dos fabricantes (Samsung, Xiaomi, Motorola), o Android 12L nem o modo desktop dos aparelhos.

Cada resultado traz a origem:

- **Documentado:** está na documentação oficial ou na de um projeto aberto muito usado.
- **Código:** lido no código do Android, sem executar. É o **observado** da
  [política de segurança](../../governance/safety.md#definições).
- **Deduzido:** conclusão a partir dos dois.
- **Aparelho:** visto nos experimentos. É o **confirmado** da política de segurança, só para esse celular e essa
  versão do Android.

## Resultados

### Reconhecer os aparelhos

| Fato | Origem |
|---|---|
| O Android avisa quando um aparelho é ligado, desligado ou alterado, e diz se ele é externo (USB ou Bluetooth). Nenhuma permissão é citada | Documentado: [lista de aparelhos], [`isExternal`] |
| "Teclado com letras" é o aparelho que tem a tecla Q | Documentado: [classificação de teclados] |
| Alguns mouses também se apresentam como teclado com letras. O Android 17 tem uma lista deles; do 10 ao 14 eles devem contar como teclado | Código: [lista de exceções]. A segunda parte é deduzida; no aparelho, com o Android 13: E18 |
| Da atualização de dezembro de 2024 do Android 15 em diante, um aparelho novo que junta teclado e mouse só conta como teclado depois da primeira letra | Código: [classificador] |
| Um controle de jogo conta como teclado sem letras. Um leitor de código de barras é igual a um teclado completo | Documentado para o controle; deduzido para o leitor |
| Cada aparelho tem um identificador que continua o mesmo quando ele desliga e volta. Dois aparelhos do mesmo modelo podem ter o mesmo | Documentado: [`getDescriptor`] |
| Ligar e desligar um teclado ou um mouse é avisado na hora. Só o teclado muda a configuração, e a tela não é recriada quando o aplicativo declara que trata a mudança | Aparelho: E3 |
| Ao desligar um teclado com teclas apertadas, as solturas chegam cerca de 200 ms antes do aviso de desligado, **sem** a marca de canceladas | Aparelho: E3 |
| Não se sabe se um aparelho Bluetooth que dorme para poupar bateria conta como desligado | Experimento E4, que pede um aparelho físico |

Até o Android 16, ligar ou desligar um teclado com letras recria a tela do aplicativo, a não ser que ele declare que
trata a mudança (`keyboard`, `keyboardHidden` e `navigation`). No Android 17 isso deixa de acontecer. Um mouse comum não
muda nada. Documentado: [mudanças de configuração].

#### Mouse que se apresenta como teclado

O mouse Bluetooth do mantenedor é assim (E18):

- **Aparelho:** ele chega ao Android em quatro partes, com o mesmo identificador e os nomes `<modelo> Keyboard`,
  `<modelo> Consumer Control`, `<modelo> System Control` e `<modelo> Mouse`. O Android as junta em um aparelho só, com o
  nome da primeira, e diz que ele é teclado com letras e mouse ao mesmo tempo.
- **Aparelho:** o nome que o fabricante deu a ele, `<modelo>`, contém a palavra `Mouse`.
- **Código:** a palavra no fim de cada nome é do Linux, que só a acrescenta quando um aparelho tem mais de uma parte
  ([nome das partes]): `Keyboard`, `Keypad`, `Mouse`, `Pen`, `Touchscreen`, `Touchpad`, `System Control`,
  `Consumer Control`, `Wireless Radio Control` ou `System Multi Axis`. O nome que o fabricante deu é o que vem antes
  dela. No Linux 4.19, ela entra sempre; do 5.4 ao 6.12, nas versões lidas, só quando o nome do fabricante não termina
  já com ela ([nome sem repetição]). No 4.14, não entra.
- **Aparelho:** ao ligar o mouse durante a sessão, o aviso do aplicativo dizia `"Teclado conectado"`.
- **Deduzido:** a parte de teclado chegou antes da de mouse, e o aplicativo não corrigiu o aviso.
- **Aparelho:** com o aplicativo corrigido, o único aviso é `"Mouse conectado"`, e o teclado do celular abre com o mouse
  ligado (E19).
- **Deduzido:** um `Keyboard` no fim do nome não diz se o aparelho é um teclado, porque pode ser do sistema. Um `Mouse`
  no fim pode ser do fabricante ou do sistema, e o aplicativo não tem como saber qual: um conjunto de teclado e mouse em
  um aparelho só, cuja parte de mouse chega primeiro, pode ter o nome de um mouse.

### Mouse

| Fato | Origem |
|---|---|
| Posição, botões, roda vertical e horizontal e botões laterais chegam ao aplicativo sem nenhum modo especial | Documentado e código: [eventos do mouse] |
| A roda chega como número de passos, com o mesmo sinal do Windows, em que um passo vale 120. Em versões recentes (atualização do Android 15 em diante) pode vir em frações | Documentado: [`AXIS_VSCROLL`], [`MOUSEINPUT`]. As frações, no código |
| O botão lateral "voltar" chega duas vezes: como botão e como a tecla Voltar do Android. A tecla traz o mouse como origem | Código: [botões laterais] |
| Os dois botões laterais chegaram **só** como teclas, Voltar e Avançar, com o mouse como origem e sem número de posição | Aparelho: E2 |
| Em alguns aparelhos o botão **direito** também chega como a tecla Voltar | Tratado no código de outros aplicativos: [Moonlight], [bVNC]. No aparelho testado, os botões direito e do meio chegam como botões: E2 |
| O ponteiro do Android pode ser escondido sobre o aplicativo | Documentado: [`TYPE_NULL`] |
| Quando o aplicativo pede que o ponteiro seja escolhido de novo, com o mouse parado, o Android 10 a 14 pergunta com um evento que não diz ser de mouse. Quem só responde a eventos de mouse deixa o ponteiro à mostra até o próximo movimento. O Android 15 repete o último evento do mouse | Código (`ViewRootImpl` e `MotionEvent`). No aparelho, com o Android 13: E16 |
| O Android 13 e o 14 também perguntam assim quando um mouse é ligado. Eles só ficam sabendo para que lado a tela está quando algo muda nela, como o ponteiro aparecer. Com o ponteiro escondido desde o começo e o celular deitado, nada do que o mouse faz chega ao aplicativo até uma janela abrir ou fechar | Código: [ponteiro no Android 13], corrigido em uma atualização do Android 14. No aparelho, com o Android 13: E17 |
| Rolar com dois dedos em um touchpad chega como toque e arraste, não como roda. Do Android 14 em diante a rolagem e a pinça vêm identificadas; do 10 ao 13, não | Documentado: [`CLASSIFICATION_TWO_FINGER_SWIPE`], [`CLASSIFICATION_PINCH`]; antes do 14, código |
| No Android 13, tocar, rolar com dois dedos e tocar e deslizar chegam iguais: um dedo na tela, sem botão apertado. A pinça chega como dois dedos | Aparelho: E11 |

**As barras do Android voltam quando o ponteiro para na borda.** Com as barras escondidas, meio segundo com o ponteiro
parado na primeira ou na última linha da tela tem o efeito de um deslize da borda: as barras aparecem por cima do
aplicativo por cerca de 2 segundos. Do Android 14 em diante, com navegação por gestos, vale também nas laterais.
Arrastar a partir da borda tem o mesmo efeito. Nenhum trecho lido permite que o aplicativo desligue isso. Código:
[ponteiro na borda], [tempo das barras].

**No aparelho testado isso não acontece** (E1): as barras não voltaram com o ponteiro parado em nenhuma das quatro
bordas, nem ao arrastar a partir da borda de cima. Em troca, o HyperOS guarda uma faixa de cerca de 20 dp em cada
lateral, nos 60% do meio da altura. Com o ponteiro ali, o aplicativo não recebe os movimentos. O clique chega na posição
certa, mas como um toque com o botão marcado, sem os eventos próprios de botão (`ACTION_BUTTON_PRESS` e
`ACTION_BUTTON_RELEASE`). A posição em que o ponteiro entrou na faixa vem no aviso de que ele saiu da janela.

**Prender o ponteiro ao aplicativo** (captura, usada por jogos) evita as barras, porque o Android passa a entregar só o
deslocamento do mouse. O custo:

- a captura cai sempre que a janela perde o foco, e o aplicativo precisa pedir de novo (documentado:
  [captura do ponteiro]);
- nenhum botão do aplicativo pode ser clicado com o mouse enquanto ela dura (deduzido);
- até o Android 16, um touchpad capturado entrega a posição dos dedos, e o aplicativo teria de reconhecer clique e
  rolagem (documentado: [touchpad capturado]);
- a aceleração e a repetição dos eventos mudam conforme a versão (código).

### Teclado

Teclas que o aplicativo recebe, do Android 10 ao 17 (código: [teclas no Android 10], [teclas no Android 17]):

| Tecla | Quem fica com ela |
|---|---|
| Letras, números, símbolos, acentos, `Enter`, `Tab`, setas, Home, End, Page Up, Page Down, Insert, `Del`, teclado numérico, `F1` a `F12` | Aplicativo |
| `Esc`, `Alt`+`Esc`, `Ctrl`+`Esc` | Aplicativo. O Android só age se o aplicativo não tratar a tecla |
| `Ctrl`+`Alt`+`Tab`, `Ctrl`+`Alt`+`Enter`, `Ctrl`+`Alt`+`Shift`+`Enter` | Aplicativo |
| PrintScreen e `Ctrl`+Espaço | Android do 10 ao 12; aplicativo do 13 em diante |
| `Win` sozinha, `Win` com outra tecla, `Alt`+`Tab` | Android |
| Início, Recentes, Ligar, brilho | Android |

No aparelho (E5), a tabela se confirmou, com uma diferença: o HyperOS também guarda a tecla **Menu**, que abre os
aplicativos recentes. Dois detalhes importam para não deixar tecla presa:

- Em `Alt`+`Tab`, o `Alt` chega e se repete normalmente. Quando o `Tab` é apertado, o Android manda a soltura do `Alt`
  com a marca de cancelada, cerca de 70 ms antes de a janela perder o foco.
- A tecla que completa a combinação chega só como soltura, sem aperto: o `Tab` de `Alt`+`Tab` e o `D` de `Win`+`D`.

- Uma permissão nova do Android 16 (segunda atualização) entrega `Win` e `Alt`+`Tab` ao aplicativo, mas cada toque no
  `Esc` passa a mostrar um aviso do Android, e segurar o `Esc` fecha o aplicativo. Documentado: [`CAPTURE_KEYBOARD`]. O
  efeito no `Esc` está no código.
- `Ctrl`+`Esc` abre o Menu Iniciar e `Ctrl`+`Alt`+`Tab` mostra as janelas abertas no Windows, sem usar `Win` nem
  `Alt`+`Tab`. Documentado: [atalhos do Windows].
- Segurar uma tecla gera repetições. Desligar o teclado com uma tecla apertada gera a soltura dela, marcada como
  cancelada. Documentado e código.
- Com um teclado com letras ligado, o teclado virtual não abre, nem a pedido do aplicativo, e mesmo assim recebe a tecla
  física antes do aplicativo. Um campo de texto com foco fica com copiar, colar, setas e `Tab`. Código:
  [teclado virtual e físico].
- No aparelho (E6), com um campo de texto em foco, o Gboard ficou com o aperto das letras e dos números, e só a soltura
  chegou ao aplicativo. Tudo chega, na ordem, quando o aplicativo trata a tecla **antes** do teclado virtual
  (`dispatchKeyEventPreIme`). O teclado virtual não abre com um teclado físico ligado (E10), mas abre com o mouse do
  E18, que se apresenta como teclado (E19).
- No aparelho (E14), esse teclado que não abre ainda deixa um botão flutuante e, na base da tela, uma faixa preta sem
  teclas, de 48 dp. O Android informa a faixa como a altura do teclado aberto. Com as teclas à mostra e o celular
  deitado, a altura informada foi de 248 dp.
- A primeira repetição de uma tecla segurada vem depois de cerca de 400 ms; as outras, a cada 50 ms (aparelho, E7).

### Repetir a tecla no Windows

O Android informa três coisas sobre cada tecla:

| Informação | O que é | Serve para repetir a tecla? |
|---|---|---|
| `getScanCode()` | A **posição** da tecla no teclado, no número usado pelo Linux | Sim |
| `getKeyCode()` | O nome da tecla, já alterado pelo idioma escolhido no Android | Em parte: em um teclado ABNT2, `] }` e `\ \|` podem virar a mesma tecla |
| `getUnicodeChar()` | O caractere, conforme o idioma escolhido no Android | Só para texto; não serve para atalho nem para tecla segurada |

- Do Android 10 ao 13, um teclado ABNT2 comum é tratado como americano até o usuário escolher "Português (Brasil)" nas
  configurações do Android (deduzido do código).
- A documentação diz que os números de `getScanCode()` "variam de aparelho para aparelho", e também que eles são os
  códigos do Linux ([código da tecla], [códigos do Linux]). Para um teclado USB ou Bluetooth, o número vem da norma USB
  (deduzido). No aparelho (E7), com o Android em um teclado americano, todas as teclas próprias do ABNT2 vieram com o
  número certo: `Ç` 39, `~` 40, `´` 26, `'` 41, `[` 27, `]` 43, `/` 89, `\` 86 e `.` do teclado numérico 121.
- No Windows, `SendInput` com `KEYEVENTF_SCANCODE` repete a tecla pela posição, e o Windows aplica o idioma configurado
  nele. Documentado: [`KEYBDINPUT`].
- Num Lock e Pause aparecem na tabela da Microsoft com um código em comum (`0x45`). Para essas duas, o código virtual da
  tecla evita a dúvida. A mesma página diz que o Num Lock não é uma tecla estendida, mas o exemplo da Microsoft que o
  aciona usa essa marca. Documentado: [códigos do Windows], [exemplo do Num Lock].
- Soltar `Alt` ou `Win` sem outra tecla no meio costuma abrir o menu da janela ou o Menu Iniciar. Um `Ctrl` apertado no
  meio evita isso. Documentado no AutoHotkey: [tecla que evita os menus].
- Uma janela elevada ignora a entrada de um programa comum, e `SendInput` não informa isso. Documentado: [`SendInput`].
- As duas numerações coincidem em 86 das 107 teclas de um teclado ABNT2 completo. As outras 21 precisam de tabela
  ([SPEC-007](../../specs/SPEC-007-physical-keyboard-and-mouse.md#posições-das-teclas)). Deduzido do cruzamento de duas
  tabelas oficiais: [códigos do Linux] e [códigos do Windows].

### Tela inteira

| Fato | Origem |
|---|---|
| Escondidas as barras, um deslize da borda as mostra por cerca de 2 segundos, sobre o aplicativo | Documentado: [tela inteira]; o tempo, no código |
| Na navegação por gestos, o Voltar pede **dois** deslizes: o primeiro mostra as barras, o segundo volta | Código: [gesto com as barras escondidas] |
| No HyperOS basta **um** deslize, dos dois lados, com o celular em pé ou deitado | Aparelho: E8 |
| No HyperOS, o gesto de Voltar funciona mesmo na faixa da borda que o aplicativo reservou para si (`systemGestureExclusion`), com as barras à mostra ou escondidas | Aparelho: E13 |
| Existe um modo em que o Voltar funciona com um deslize (Android 12 em diante), mas nele as barras voltam para ficar quando o ponteiro para na borda | Código |
| Na primeira vez que um aplicativo esconde as barras, o Android mostra o próprio aviso, com o botão "Entendi" | Código: [aviso do Android] |
| Esse aviso deve tomar o foco: as teclas parariam até o toque em "Entendi" | Deduzido. O HyperOS não mostra esse aviso, e as teclas chegam na hora: E9 |
| Do Android 12 em diante, a barra de navegação volta enquanto o teclado do celular está aberto, mesmo que o aplicativo a tenha escondido. Do 13 em diante, o fabricante pode desligar isso | Código: [barra com o teclado aberto] |
| No aparelho deitado, com navegação por gestos, a barra de navegação volta embaixo do teclado, com 16 dp de altura, e some quando ele fecha. A de status continua escondida | Aparelho: E12 |
| Do Android 10 ao 14, o recorte da câmera pode deixar uma faixa preta; do 15 em diante, a imagem pode ficar por baixo dele | Documentado: [recorte da câmera] |
| O Compose 1.7.6 ignora margens novas do início ao fim da animação do teclado ou das barras. Quando o fim não é avisado, as antigas ficam | Lido no código do Compose. No aparelho, as margens de um teclado já fechado ficaram na tela: E15 |
| O Android não avisa o fim de uma animação cancelada antes do primeiro passo | Deduzido do efeito em E15 e de um comentário no código do Compose sobre o Android 11 |

### Aplicativos parecidos

| Aplicativo | Como sai da tela inteira no Android | Mouse |
|---|---|---|
| Moonlight | Voltar do celular ou `Ctrl`+`Alt`+`Shift`+`Q` encerram a sessão | Captura |
| RustDesk | Voltar pergunta se quer encerrar; um botão flutuante mostra a barra | Sem captura |
| Windows App (Microsoft) | Barra no alto da tela | Não documentado |
| aRDP e bVNC | A barra volta ao mover o mouse | Sem captura |

## Conclusões

1. A tecla deve ser enviada pela **posição**. É a única forma que preserva ABNT2, acentos, atalhos com pontuação, AltGr
   e tecla segurada sem depender do idioma escolhido no Android. O idioma do Windows precisa ser o do teclado.
2. O mouse pode ser usado sem captura: a posição, os botões e a roda bastam. O preço são as barras do Android quando o
   ponteiro para na borda, que no aparelho testado não aparecem.
3. A lista de aparelhos do Android serve para **oferecer** o modo sem controles, mas erra nos dois sentidos. Ela não
   deve decidir se uma tecla vale.
4. `Win` e `Alt`+`Tab` não chegam ao aplicativo. `Ctrl`+`Esc` e `Ctrl`+`Alt`+`Tab` fazem o mesmo papel no Windows.
5. O Voltar que sai do modo sem controles é o do celular. O que vem do mouse precisa ser separado pela origem, e os
   botões laterais precisam ser aceitos das duas formas: como botão e como tecla.
6. O aplicativo tem de tratar a tecla antes do teclado virtual, ignorar uma soltura sem aperto e cuidar da soltura que o
   Android marca como cancelada.
7. Reservar a borda da tela não impede o Voltar em todos os celulares. Um deslize que começa na borda pode ser perdido.

## Experimentos

Feitos em 2026-12-24, o E18 em 2026-12-25 e o E19 em 2026-12-26, no aparelho e do modo descritos no
[método](#método). O E18 e o E19 usaram um mouse de verdade. Os detalhes estão nos [resultados](#resultados).

| Nº | O que foi feito | Resultado |
|---|---|---|
| E1 | Com as barras escondidas, ponteiro parado nas quatro bordas, clique ali e arrastar a partir de cima | As barras não voltam. O HyperOS guarda uma faixa de 20 dp nas laterais |
| E2 | Cada botão do mouse e a tecla Voltar de um teclado | Botões laterais chegam só como teclas, com o mouse como origem. Botão direito não vira Voltar |
| E3 | Ligar e desligar um teclado e um mouse, também com teclas apertadas | A tela não é recriada. As solturas chegam sem a marca de canceladas |
| E5 | As combinações da tabela de teclas, `Win`+`D` e `Alt`+`Tab` com o `Alt` já segurado | A tabela vale. O HyperOS também guarda a tecla Menu. O `Alt` chega antes e é solto como cancelado |
| E6 | Teclado físico com o Gboard aberto e um campo de texto em foco | O Gboard fica com o aperto de letras e números, a menos que a tecla seja tratada antes dele |
| E7 | Teclas próprias do ABNT2, com o Android em um teclado americano, e uma tecla segurada | Todas as posições certas |
| E8 | Voltar por gesto com as barras escondidas, dos dois lados, em pé e deitado | Basta um deslize |
| E9 | Primeira vez em que o aplicativo esconde as barras, digitando em seguida | O HyperOS não mostra aviso, e as teclas chegam |
| E10 | Pedir o teclado virtual com o teclado físico ligado | O teclado virtual não abre |
| E11 | Touchpad externo: mover, tocar, rolar com dois dedos, pinça, tocar e deslizar | Nenhum gesto chega com um botão apertado. Tocar e deslizar é igual a rolar |
| E12 | Celular deitado, barras escondidas, abrir e fechar o teclado do celular | Volta só a barra de navegação, embaixo do teclado |
| E13 | Gesto de Voltar a partir da borda reservada ao aplicativo e a partir da borda livre | O Voltar funciona nos dois casos |
| E14 | Abrir a barra de teclas da sessão com um teclado físico ligado (Gboard 18.8.4) | Sem teclas na tela, mas o Android informa um teclado de 48 dp: a faixa do Gboard |
| E15 | Na sessão, abrir e fechar o teclado em pé, deitar a tela e abrir a pergunta de encerrar | As margens ainda eram as do teclado aberto, e a pergunta ficou sem espaço |
| E16 | Na sessão, com o mouse parado sobre o vídeo, um aviso some ou outro aparece | O ponteiro do Android, que estava escondido, aparece nos dois casos e some no movimento seguinte |
| E17 | No modo paisagem, ligar um mouse com o ponteiro escondido desde o começo, mover, abrir e fechar o teclado do celular e mover de novo | Nenhum movimento chega antes; depois do teclado, todos chegam. Igual nas duas vezes. Com o ponteiro à mostra até o primeiro movimento, só o começo dele sai na direção errada, até cerca de 30 px |
| E18 | Ligar um mouse Bluetooth com a sessão aberta e ler a lista de aparelhos do Android | Um aparelho só, teclado com letras e mouse, com o nome da parte de teclado. O aviso dizia `"Teclado conectado"` |
| E19 | Com o aplicativo corrigido, o mesmo mouse ligado com a sessão aberta, e o teclado do celular pedido pelo botão ([VAL-005](../../quality/validations/VAL-005-known-computers-on-device.md)) | O teclado do celular abre, ao contrário do E10. O único aviso é `"Mouse conectado"` |

Ainda não feitos, porque pedem outro aparelho ou outra configuração. Nenhum deles muda o comportamento especificado, que
já prevê os dois resultados:

| Nº | O que falta |
|---|---|
| E4 | Um mouse ou teclado sem fio de verdade, parado até dormir: se conta como desligado |
| E6 | Outros teclados virtuais |
| E7 | O Android com o teclado em português |
| E12 | A navegação por botões |

## Evidências

- As linhas de código citadas são de versões fixas do AOSP. Os endereços abaixo levam ao trecho lido.
- Este documento resume uma leitura maior. Nenhum script foi mantido no repositório.

[lista de aparelhos]: https://developer.android.com/reference/android/hardware/input/InputManager
[`isExternal`]: https://developer.android.com/reference/android/view/InputDevice#isExternal()
[`getDescriptor`]: https://developer.android.com/reference/android/view/InputDevice#getDescriptor()
[classificação de teclados]: https://source.android.com/docs/core/interaction/input/keyboard-devices#keyboard-classification
[lista de exceções]: https://android.googlesource.com/platform/frameworks/native/+/refs/tags/android-17.0.0_r1/libs/input/rust/keyboard_classification_config.rs#27
[classificador]: https://android.googlesource.com/platform/frameworks/native/+/refs/tags/android-17.0.0_r1/libs/input/rust/keyboard_classifier.rs#101
[nome das partes]: https://github.com/torvalds/linux/blob/v4.19/drivers/hid/hid-input.c#L1523
[nome sem repetição]: https://github.com/torvalds/linux/blob/v5.4/drivers/hid/hid-input.c#L1699
[mudanças de configuração]: https://developer.android.com/guide/topics/resources/runtime-changes#android_17
[eventos do mouse]: https://android.googlesource.com/platform/frameworks/native/+/refs/tags/android-17.0.0_r1/services/inputflinger/reader/mapper/CursorInputMapper.cpp#333
[`AXIS_VSCROLL`]: https://developer.android.com/reference/android/view/MotionEvent#AXIS_VSCROLL
[`MOUSEINPUT`]: https://learn.microsoft.com/en-us/windows/win32/api/winuser/ns-winuser-mouseinput
[botões laterais]: https://android.googlesource.com/platform/frameworks/native/+/refs/tags/android-17.0.0_r1/services/inputflinger/reader/mapper/TouchCursorInputMapperCommon.cpp#90
[Moonlight]: https://github.com/moonlight-stream/moonlight-android/blob/master/app/src/main/java/com/limelight/Game.java#L1361
[bVNC]: https://github.com/iiordanov/remote-desktop-clients/blob/master/remoteClientLib/src/main/java/com/undatech/opaque/input/RemotePointer.java#L76
[`TYPE_NULL`]: https://developer.android.com/reference/android/view/PointerIcon#TYPE_NULL
[`CLASSIFICATION_TWO_FINGER_SWIPE`]: https://developer.android.com/reference/android/view/MotionEvent#CLASSIFICATION_TWO_FINGER_SWIPE
[`CLASSIFICATION_PINCH`]: https://developer.android.com/reference/android/view/MotionEvent#CLASSIFICATION_PINCH
[ponteiro no Android 13]: https://android.googlesource.com/platform/frameworks/base/+/refs/tags/android-13.0.0_r1/libs/input/PointerController.cpp
[ponteiro na borda]: https://android.googlesource.com/platform/frameworks/base/+/refs/tags/android-17.0.0_r1/services/core/java/com/android/server/wm/SystemGesturesPointerEventListener.java#255
[tempo das barras]: https://android.googlesource.com/platform/frameworks/base/+/refs/tags/android-13.0.0_r84/packages/SystemUI/src/com/android/systemui/statusbar/phone/AutoHideController.java#44
[captura do ponteiro]: https://developer.android.com/develop/ui/views/touch-and-input/gestures/movement#pointer-capture
[touchpad capturado]: https://developer.android.com/about/versions/17/behavior-changes-all#touchpad-pointer-capture
[teclas no Android 10]: https://android.googlesource.com/platform/frameworks/base/+/refs/tags/android-10.0.0_r47/services/core/java/com/android/server/policy/PhoneWindowManager.java#2787
[teclas no Android 17]: https://android.googlesource.com/platform/frameworks/base/+/refs/tags/android-17.0.0_r1/services/core/java/com/android/server/input/KeyGestureController.java#577
[`CAPTURE_KEYBOARD`]: https://developer.android.com/reference/android/Manifest.permission#CAPTURE_KEYBOARD
[atalhos do Windows]: https://support.microsoft.com/en-us/windows/keyboard-shortcuts-in-windows-dcc61a57-8ff0-cffe-9796-cb9706c75eec
[teclado virtual e físico]: https://android.googlesource.com/platform/frameworks/base/+/refs/tags/android-17.0.0_r1/core/java/android/inputmethodservice/InputMethodService.java#2390
[código da tecla]: https://developer.android.com/reference/android/view/KeyEvent#getScanCode()
[códigos do Linux]: https://source.android.com/docs/core/interaction/input/keyboard-devices#hid-keyboard-and-keypad-page-0x07
[`KEYBDINPUT`]: https://learn.microsoft.com/en-us/windows/win32/api/winuser/ns-winuser-keybdinput
[códigos do Windows]: https://learn.microsoft.com/en-us/windows/win32/inputdev/about-keyboard-input#scan-codes
[exemplo do Num Lock]: https://learn.microsoft.com/en-us/windows/win32/api/winuser/nf-winuser-keybd_event#examples
[tecla que evita os menus]: https://www.autohotkey.com/docs/v2/lib/A_MenuMaskKey.htm
[`SendInput`]: https://learn.microsoft.com/en-us/windows/win32/api/winuser/nf-winuser-sendinput
[tela inteira]: https://developer.android.com/develop/ui/views/layout/immersive
[gesto com as barras escondidas]: https://android.googlesource.com/platform/frameworks/base/+/refs/tags/android-17.0.0_r1/packages/SystemUI/src/com/android/systemui/navigationbar/views/NavigationBar.java#1747
[barra com o teclado aberto]: https://android.googlesource.com/platform/frameworks/base/+/refs/tags/android-13.0.0_r1/services/core/java/com/android/server/wm/InsetsPolicy.java#579
[aviso do Android]: https://android.googlesource.com/platform/frameworks/base/+/refs/tags/android-13.0.0_r84/services/core/java/com/android/server/wm/ImmersiveModeConfirmation.java#131
[recorte da câmera]: https://developer.android.com/develop/ui/views/layout/display-cutout
