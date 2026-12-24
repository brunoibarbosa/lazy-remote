---
id: RES-005
title: Teclado e mouse ligados ao celular no Android
status: In Progress
created: 2026-12-23
updated: 2026-12-24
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
3. Experimentos no aparelho: **ainda não feitos**. A lista está em [Experimentos](#experimentos).

Não foram lidos o código dos fabricantes (Samsung, Xiaomi, Motorola), o Android 12L nem o modo desktop dos aparelhos.

Cada resultado traz a origem:

- **Documentado:** está na documentação oficial ou na de um projeto aberto muito usado.
- **Código:** lido no código do Android, sem executar. É o **observado** da
  [política de segurança](../../governance/safety.md#definições).
- **Deduzido:** conclusão a partir dos dois.

## Resultados

### Reconhecer os aparelhos

| Fato | Origem |
|---|---|
| O Android avisa quando um aparelho é ligado, desligado ou alterado, e diz se ele é externo (USB ou Bluetooth). Nenhuma permissão é citada | Documentado: [lista de aparelhos], [`isExternal`] |
| "Teclado com letras" é o aparelho que tem a tecla Q | Documentado: [classificação de teclados] |
| Alguns mouses também se apresentam como teclado com letras. O Android 17 tem uma lista deles; do 10 ao 14 eles devem contar como teclado | Código: [lista de exceções]. A segunda parte é deduzida |
| Da atualização de dezembro de 2024 do Android 15 em diante, um aparelho novo que junta teclado e mouse só conta como teclado depois da primeira letra | Código: [classificador] |
| Um controle de jogo conta como teclado sem letras. Um leitor de código de barras é igual a um teclado completo | Documentado para o controle; deduzido para o leitor |
| Cada aparelho tem um identificador que continua o mesmo quando ele desliga e volta. Dois aparelhos do mesmo modelo podem ter o mesmo | Documentado: [`getDescriptor`] |
| Não se sabe se um aparelho Bluetooth que dorme para poupar bateria conta como desligado | Experimento E4 |

Até o Android 16, ligar ou desligar um teclado com letras recria a tela do aplicativo, a não ser que ele declare que
trata a mudança (`keyboard`, `keyboardHidden` e `navigation`). No Android 17 isso deixa de acontecer. Um mouse comum não
muda nada. Documentado: [mudanças de configuração].

### Mouse

| Fato | Origem |
|---|---|
| Posição, botões, roda vertical e horizontal e botões laterais chegam ao aplicativo sem nenhum modo especial | Documentado e código: [eventos do mouse] |
| A roda chega como número de passos, com o mesmo sinal do Windows, em que um passo vale 120. Em versões recentes (atualização do Android 15 em diante) pode vir em frações | Documentado: [`AXIS_VSCROLL`], [`MOUSEINPUT`]. As frações, no código |
| O botão lateral "voltar" chega duas vezes: como botão e como a tecla Voltar do Android. A tecla traz o mouse como origem | Código: [botões laterais] |
| Em alguns aparelhos o botão **direito** também chega como a tecla Voltar | Tratado no código de outros aplicativos: [Moonlight], [bVNC]. Experimento E2 |
| O ponteiro do Android pode ser escondido sobre o aplicativo | Documentado: [`TYPE_NULL`] |
| Rolar com dois dedos em um touchpad chega como toque e arraste, não como roda. Do Android 14 em diante a rolagem e a pinça vêm identificadas; do 10 ao 13, não | Documentado: [`CLASSIFICATION_TWO_FINGER_SWIPE`], [`CLASSIFICATION_PINCH`]; antes do 14, código |

**As barras do Android voltam quando o ponteiro para na borda.** Com as barras escondidas, meio segundo com o ponteiro
parado na primeira ou na última linha da tela tem o efeito de um deslize da borda: as barras aparecem por cima do
aplicativo por cerca de 2 segundos. Do Android 14 em diante, com navegação por gestos, vale também nas laterais.
Arrastar a partir da borda tem o mesmo efeito. Nenhum trecho lido permite que o aplicativo desligue isso. Código:
[ponteiro na borda], [tempo das barras]. Experimento E1.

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
  (deduzido). Experimento E7.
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
| Na navegação por gestos, o Voltar pede **dois** deslizes: o primeiro mostra as barras, o segundo volta | Código: [gesto com as barras escondidas]. Experimento E8 |
| Existe um modo em que o Voltar funciona com um deslize (Android 12 em diante), mas nele as barras voltam para ficar quando o ponteiro para na borda | Código |
| Na primeira vez que um aplicativo esconde as barras, o Android mostra o próprio aviso, com o botão "Entendi" | Código: [aviso do Android] |
| Esse aviso deve tomar o foco: as teclas parariam até o toque em "Entendi" | Deduzido. Experimento E9 |
| Do Android 12 em diante, a barra de navegação volta enquanto o teclado do celular está aberto, mesmo que o aplicativo a tenha escondido. Do 13 em diante, o fabricante pode desligar isso | Código: [barra com o teclado aberto]. Experimento E12 |
| Do Android 10 ao 14, o recorte da câmera pode deixar uma faixa preta; do 15 em diante, a imagem pode ficar por baixo dele | Documentado: [recorte da câmera] |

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
   ponteiro para na borda. O experimento E1 diz se isso é aceitável no uso.
3. A lista de aparelhos do Android serve para **oferecer** o modo sem controles, mas erra nos dois sentidos. Ela não
   deve decidir se uma tecla vale.
4. `Win` e `Alt`+`Tab` não chegam ao aplicativo. `Ctrl`+`Esc` e `Ctrl`+`Alt`+`Tab` fazem o mesmo papel no Windows.
5. O Voltar que sai do modo sem controles é o do celular. O que vem do mouse precisa ser separado pela origem.

## Experimentos

Um aplicativo de teste que esconde as barras e registra teclas, movimentos, aparelhos e trocas de foco cobre a lista.
Ele não envia nada ao computador.

Antes de fechar as especificações, porque o resultado muda o comportamento:

| Nº | O que fazer | O que decide |
|---|---|---|
| E1 | Com as barras escondidas, parar o ponteiro 1 s em cada uma das quatro bordas, clicar ali e arrastar a partir delas | Se o mouse sem captura é aceitável |
| E2 | Registrar a origem do Voltar: gesto, barra, botão lateral, botão direito e tecla do teclado | Como separar o Voltar do celular do que vem do mouse |
| E4 | Listar os aparelhos com só o mouse ligado e com o teclado; deixar um deles parado até dormir | Se um aparelho que dorme conta como desligado |
| E7 | Apertar as teclas próprias do ABNT2 com o Android em inglês e em português | Se a posição da tecla é confiável, sem mudar com o idioma |
| E8 | Contar os deslizes até o Voltar funcionar com as barras escondidas | O texto do aviso de saída |
| E9 | Entrar na tela inteira pela primeira vez e digitar sem tocar em "Entendi" | Se as teclas param de chegar |

Durante a implementação:

| Nº | O que fazer | O que confere |
|---|---|---|
| E3 | Ligar e desligar o teclado durante a sessão | Que a tela não é recriada |
| E5 | Apertar as combinações da tabela de teclas e `Win`+`D` | Se o fabricante reserva outras, e se o `Alt` chega antes de o Android tomar o `Alt`+`Tab` |
| E6 | Digitar no teclado físico com teclados virtuais diferentes instalados | Que o teclado virtual não troca nem engole a tecla |
| E10 | Pedir o teclado virtual com o teclado físico ligado | O que o botão `"Mostrar teclado"` consegue abrir |
| E11 | Em um touchpad externo: tocar, rolar com dois dedos, fazer a pinça e tocar e deslizar | Que só o último chega com o botão apertado |
| E12 | Com o celular deitado e as barras escondidas, abrir o teclado do celular, com a navegação por gestos e por botões | Se a barra de navegação volta, de que lado fica e se cobre a barra de teclas especiais |

## Evidências

- As linhas de código citadas são de versões fixas do AOSP. Os endereços abaixo levam ao trecho lido.
- Este documento resume uma leitura maior. Nenhum script foi mantido no repositório.

[lista de aparelhos]: https://developer.android.com/reference/android/hardware/input/InputManager
[`isExternal`]: https://developer.android.com/reference/android/view/InputDevice#isExternal()
[`getDescriptor`]: https://developer.android.com/reference/android/view/InputDevice#getDescriptor()
[classificação de teclados]: https://source.android.com/docs/core/interaction/input/keyboard-devices#keyboard-classification
[lista de exceções]: https://android.googlesource.com/platform/frameworks/native/+/refs/tags/android-17.0.0_r1/libs/input/rust/keyboard_classification_config.rs#27
[classificador]: https://android.googlesource.com/platform/frameworks/native/+/refs/tags/android-17.0.0_r1/libs/input/rust/keyboard_classifier.rs#101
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
