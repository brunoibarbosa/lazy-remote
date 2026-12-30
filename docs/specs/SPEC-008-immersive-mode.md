---
id: SPEC-008
title: Modo imersivo
status: Implemented
created: 2026-12-23
updated: 2026-12-27
related: [FR-005, FR-007, RULE-002, ADR-0006, ADR-0007, ADR-0012, ADR-0013, RES-005, SPEC-002, SPEC-003, SPEC-004, SPEC-005, SPEC-006, SPEC-007, SPEC-009, SPEC-010]
superseded_by:
---

# SPEC-008 — Modo imersivo

## Resumo

Descreve o **modo imersivo**: a sessão mostra só a tela do computador, sem botões do aplicativo nem barras do Android,
para quem controla o computador com um teclado e um mouse ligados ao celular. Cobre como entrar, o que continua na tela,
como sair e a opção de entrar sozinho. O que o teclado e o mouse fazem está na
[SPEC-007](SPEC-007-physical-keyboard-and-mouse.md).

## Escopo

**Dentro:**

- Entrada no modo pelo botão, pelo aviso de teclado e mouse, pelo teclado físico e pela opção automática.
- O que aparece na tela durante o modo, incluindo os avisos de estado da sessão.
- Saída pelo Voltar do Android, pelo teclado físico e ao desligar os aparelhos.
- Aviso que oferece o modo quando um teclado ou um mouse é ligado ao celular.
- Opção "Modo imersivo automático".

**Fora:**

- O que o teclado e o mouse enviam ([SPEC-007](SPEC-007-physical-keyboard-and-mouse.md)).
- Controles e avisos dos modos retrato e paisagem ([SPEC-009](SPEC-009-session-screen.md)).
- Tela de configurações do aplicativo ([SPEC-010](SPEC-010-app-settings.md)).
- Prender o ponteiro do mouse ao aplicativo, usado por jogos.

## Comportamento

### Modos de tela da sessão

Os modos retrato e paisagem mostram o vídeo e os controles ([SPEC-009](SPEC-009-session-screen.md#modos-de-tela)). O
modo imersivo, sempre com o celular deitado, mostra só o vídeo.

Toda sessão começa com os controles à mostra, salvo com a opção automática ligada. O modo imersivo vale até o usuário
sair dele ou a sessão terminar, e não é lembrado de uma sessão para outra.

### Entrar

| Como | Quando |
|---|---|
| Botão `"Modo imersivo"`, na lateral do modo paisagem | Em `Active`, com ou sem teclado e mouse ligados ao celular |
| Ação `"Modo imersivo"` do aviso de teclado e mouse | Em `Active`, enquanto o aviso está na tela |
| `Ctrl`+`Alt`+`Shift`+`Enter` no teclado físico | Em `Active`, com os controles à mostra |
| Sozinho | Com a opção automática ligada, nas situações da seção "Modo imersivo automático" |

Ao entrar, o cliente:

1. solta tudo o que está apertado no computador
   ([SPEC-007](SPEC-007-physical-keyboard-and-mouse.md#nada-fica-apertado)) e fecha o teclado virtual, a barra de teclas
   especiais, a lista de telas e o painel de atalhos;
2. passa para paisagem, se o celular estava no modo retrato, nos dois sentidos de rotação;
3. esconde os controles do aplicativo e as barras do Android, que no modo paisagem já estão escondidas;
4. mostra por 4 segundos o aviso de como sair.

A tela escolhida, o zoom, o modo de controle por toque e a conexão não mudam.

### O que fica na tela

- **Vídeo:** o maior tamanho que cabe na tela inteira, na proporção original, com preto nas sobras. A imagem fica
  centralizada e só se desloca ou diminui quando o recorte da câmera cobriria parte dela.
- **Seta:** só a do computador. O ponteiro do Android aparece apenas sobre o botão de um aviso e em `Reconnecting`, para
  o mouse poder clicar, e antes do primeiro movimento do mouse
  ([SPEC-007](SPEC-007-physical-keyboard-and-mouse.md#mouse)).
- **Avisos da sessão**, sobre o vídeo, porque sem eles uma imagem parada parece travamento. São os mesmos do modo
  paisagem, nos mesmos lugares e com a mesma duração ([SPEC-009](SPEC-009-session-screen.md#avisos)).
- **Nada mais:** nenhum controle nem alça para reabrir os controles.

### Toque durante o modo

Os gestos da [SPEC-004](SPEC-004-touch-cursor-control.md) continuam valendo sobre o vídeo, no modo de controle que
estava ativo, inclusive a pinça. Há duas diferenças:

- as bordas da tela não são reservadas aos gestos da sessão, porque o Voltar do Android é a saída do modo;
- o botão `"100%"` não aparece; o zoom volta a 100% com a pinça.

### Barras do Android durante o modo

O Android mostra as barras dele por cerca de 2 segundos, sobre o vídeo, em três situações: um deslize a partir da borda,
um arrastar com o mouse que começa na borda, e o ponteiro parado na borda de cima ou de baixo. Do Android 14 em diante,
com a navegação por gestos, o ponteiro parado na borda dos lados tem o mesmo efeito. As barras somem sozinhas, o vídeo
não muda de tamanho, e o aplicativo não consegue impedir
([RES-005](../knowledge/research/RES-005-android-physical-keyboard-and-mouse.md)).

### Sair

| Como | Efeito |
|---|---|
| Voltar do Android, por gesto ou botão | Sai do modo. Não abre a confirmação de encerramento; ela só aparece em outro Voltar, já com os controles à mostra ([SPEC-006](SPEC-006-session-termination.md)) |
| `Ctrl`+`Alt`+`Shift`+`Enter` no teclado físico, em `Active` | Sai do modo. O atalho não chega ao computador ([SPEC-007](SPEC-007-physical-keyboard-and-mouse.md#atalho-do-modo-imersivo)) |
| Desligar o último teclado ou mouse | Sai do modo, para o usuário não ficar sem controles |
| Fim da sessão | Sai do modo e abre a tela `"Sessão encerrada"`, com as barras do Android |

- Ao sair, volta a valer a orientação de antes: a que o usuário tinha escolhido por um botão da sessão ou, sem escolha,
  a que o Android dá conforme a posição do celular.
- Ao sair, o cliente também solta tudo o que está apertado no computador.
- Na navegação por gestos, o número de deslizes depende do celular: em alguns, um basta; em outros, o primeiro mostra as
  barras do Android, e o segundo volta.
- `Esc` não sai do modo: vai para o computador, que o usa em muitos programas.
- O botão lateral "voltar" do mouse não é o Voltar do Android e não sai do modo.
- Quem entrou no modo sem teclado nem mouse, só para assistir, sai pelo Voltar.

### Aparelho que desliga e volta

Um mouse sem fio parado pode desligar sozinho e voltar ao ser movido. Por isso, quando o modo terminou porque o último
aparelho foi desligado, ele volta sozinho assim que um teclado ou um mouse é ligado de novo na mesma sessão, com a opção
automática ligada ou não. Se o usuário saiu por conta própria, o modo não volta sozinho por esse motivo. A volta espera
do mesmo jeito que a [entrada automática](#modo-imersivo-automático), para não interromper quem está escrevendo.

### Aviso de teclado e mouse

- Quando um teclado ou um mouse é ligado ao celular durante a sessão, com os controles à mostra, o cliente mostra por 10
  segundos um aviso com o que foi ligado e a ação `"Modo imersivo"`.
- Aparelhos ligados com menos de 2 segundos de diferença aparecem em um só aviso.
- Cada aparelho é avisado uma vez por sessão. Um que desliga antes de o aviso terminar sai dele e é avisado de novo
  quando volta; depois disso, não. O que está ligado durante o modo imersivo conta como avisado.
- Os aparelhos que já estavam ligados são avisados quando a sessão entra em `Active` pela primeira vez.
- O que é ligado em `Reconnecting`, com um diálogo aberto ou com o aplicativo fora da tela ou sem foco é avisado quando
  isso termina.
- O aviso não recebe foco: o que é digitado enquanto ele está na tela vai para o computador.
- Contam como aparelho um teclado externo com letras e um mouse ou touchpad externo. Botões de volume, fones, controles
  de jogo e canetas não contam.
- O Android pode apresentar um aparelho em partes, uma depois da outra, como um mouse que traz também um teclado. O
  aviso que está na tela ou esperando a vez muda de texto quando outra parte chega, sem recomeçar o tempo. Uma parte
  que chega depois do fim do aviso não traz outro.
- Um aparelho que se apresenta como teclado conta só como mouse quando o nome dele diz que é um mouse: tem `mouse` e não
  tem `keyboard` nem `teclado`. Maiúsculas não fazem diferença. Um `Keyboard` no fim do nome fica de fora, porque o
  sistema o acrescenta à parte de teclado
  ([RES-005](../knowledge/research/RES-005-android-physical-keyboard-and-mouse.md#mouse-que-se-apresenta-como-teclado)).
- O reconhecimento depende do Android e do nome do aparelho, e pode errar:
  - um teclado com `mouse` no nome pode contar só como mouse;
  - um conjunto de teclado e mouse em um aparelho só também, quando o sistema dá a ele o nome da parte de mouse, como
    `Basic Mouse`: o aplicativo não tem como saber se a palavra é do sistema ou do fabricante;
  - um mouse sem `mouse` no nome conta como o Android o apresenta, às vezes também como teclado;
  - um teclado com touchpad usado pela primeira vez pode só ser reconhecido depois da primeira letra.

  Isso muda o texto ou o momento dos avisos, e nunca o funcionamento das teclas, do mouse e do atalho.

### Modo imersivo automático

- Opção da tela de configurações ([SPEC-010](SPEC-010-app-settings.md)), desligada por padrão e guardada no celular.
- Ligada, faz a sessão entrar no modo quando chega a `Active` com um teclado ou um mouse já ligado, e quando um deles é
  ligado durante a sessão. O aviso de teclado e mouse não aparece; o aviso de como sair, sim.
- A entrada espera enquanto a sessão está em `Reconnecting` ou enquanto está aberto o teclado do celular, a barra de
  teclas especiais, a lista de telas, o painel de atalhos ou um diálogo. Se o aparelho é desligado durante a espera, ela
  não acontece.
- Depois que o usuário sai do modo por conta própria, o cliente não entra de novo sozinho até outro aparelho ser ligado
  ou outra sessão começar. Outro aparelho é um que ainda não tinha sido ligado nesta sessão; um que desliga e volta não
  conta.

### Estados da sessão durante o modo

| Situação | Comportamento |
|---|---|
| `Reconnecting` | O modo continua. O último quadro escurece, com o aviso de reconexão e a ação `"Encerrar sessão"`, que funciona por toque ou pelo mouse |
| Reconectado | O aviso some e o modo continua |
| Aplicativo em segundo plano e de volta | O modo continua |
| Mudança de configuração do Android, como ligar um aparelho ou girar o celular | O modo, a sessão e o zoom continuam |
| `Ended`, ou `Idle` quando o computador que responde não é o esperado ([SPEC-002](SPEC-002-connection-pairing-and-session.md)) | O modo termina, e as barras do Android voltam |

## Cenários

### Cenário 1 — Entrar pelo aviso e sair pelo Voltar

- **Dado** uma sessão `Active` no modo paisagem, sem teclado nem mouse
- **Quando** o usuário liga um teclado e um mouse ao celular e toca em `"Modo imersivo"` no aviso
- **Então** os controles somem, o vídeo ocupa a tela e o aviso de como sair fica 4 segundos; ao usar o Voltar do
  Android, os controles voltam e a sessão continua, sem pergunta

### Cenário 2 — Entrar e sair pelo teclado

- **Dado** uma sessão `Active` com um teclado físico
- **Quando** o usuário aperta `Ctrl`+`Alt`+`Shift`+`Enter`
- **Então** o modo começa, o computador não recebe o `Enter` e fica sem `Ctrl`, `Alt` nem `Shift` apertados; o mesmo
  atalho sai do modo, com o mesmo cuidado

### Cenário 3 — Entrar com o celular em pé

- **Dado** uma sessão `Active` no modo retrato, com o celular em pé e o aviso de teclado e mouse na tela
- **Quando** o usuário toca em `"Modo imersivo"`
- **Então** a tela passa para paisagem sem controles; ao sair, com o celular ainda em pé, a sessão volta ao modo retrato

### Cenário 4 — Mouse sem fio que desliga sozinho

- **Dado** o modo imersivo com um só mouse sem fio
- **Quando** o Android informa que o mouse foi desligado por inatividade e, minutos depois, ele é movido
- **Então** os controles aparecem quando ele desliga, e o modo imersivo volta quando ele é ligado de novo, sem um aviso
  de aparelho novo

### Cenário 5 — Queda da conexão durante o modo

- **Dado** o modo imersivo com o vídeo em transmissão
- **Quando** a conexão cai e a segunda tentativa de reconexão funciona
- **Então** o último quadro escurece com o aviso de reconexão e a ação `"Encerrar sessão"`; depois o vídeo volta, sem
  controles, e nenhuma tecla ou botão fica apertado no computador

### Cenário 6 — Opção automática

- **Dado** a opção `"Modo imersivo automático"` ligada e um teclado já ligado ao celular
- **Quando** o usuário conecta ao computador
- **Então** a sessão começa no modo imersivo, com o aviso de como sair; se o usuário sair, o modo não volta sozinho
  enquanto nenhum outro aparelho for ligado

## Critérios de aceite

| ID | Critério | Requisitos | Verificação |
|---|---|---|---|
| AC-1 | O botão, a ação do aviso e `Ctrl`+`Alt`+`Shift`+`Enter` entram no modo em `Active`; em outro estado, não fazem nada. | FR-007 | Teste de unidade do estado do modo em `:client-core` |
| AC-2 | Ao entrar e ao sair, o cliente envia `ReleaseAll` se houver algo apertado, inclusive na barra de teclas; ao entrar, o teclado virtual fecha. Tela escolhida, zoom e modo de controle não mudam. | FR-007 | Teste de unidade em `:client-core`; tela no aparelho (`VAL`) |
| AC-3 | Durante o modo, a tela mostra só o vídeo, a seta do computador e os avisos da sessão, sem controles; o ponteiro do Android só aparece sobre o botão de um aviso, em `Reconnecting` e antes do primeiro movimento do mouse. As barras do Android só aparecem nas situações descritas, sobre o vídeo, e somem sozinhas. | FR-007 | Validação no aparelho (`VAL`) |
| AC-4 | O vídeo ocupa o maior retângulo possível da tela na proporção original e nunca fica sob o recorte da câmera. | FR-007 | Teste de unidade do cálculo em `:client-core` e validação no aparelho (`VAL`) |
| AC-5 | No modo, o primeiro Voltar do Android sai do modo sem abrir a confirmação; o seguinte abre a confirmação. O Voltar que vem do mouse não sai do modo. | FR-007, FR-005 | Teste de unidade da decisão em `:client-core` e validação no aparelho (`VAL`) |
| AC-6 | Ao desligar o último teclado ou mouse, o modo termina; com outro ainda ligado, continua. Ligar um aparelho de novo devolve o modo, com a opção automática ligada ou não, só quando ele terminou por esse motivo, e a volta espera nas situações do AC-9. | FR-007 | Teste de unidade em `:client-core` |
| AC-7 | Quem entrou sem teclado nem mouse continua no modo até usar uma das saídas. | FR-007 | Teste de unidade em `:client-core` |
| AC-8 | O aviso de teclado e mouse aparece uma vez por aparelho em cada sessão, junta os ligados em menos de 2 s, some em 10 s e não aparece durante o modo nem com a opção automática ligada. O que é ligado em `Reconnecting`, com um diálogo aberto ou com o aplicativo fora da tela ou sem foco é avisado depois, e um aparelho desligado antes do fim do aviso é avisado de novo quando volta. O aviso não recebe o foco do teclado. | FR-007 | Teste de unidade em `:client-core` com relógio simulado; foco no aparelho (`VAL`) |
| AC-9 | Com a opção automática ligada, o modo começa ao chegar a `Active` com aparelho ligado e ao ligar um aparelho; depois de uma saída do usuário, só recomeça com um aparelho ainda não ligado nesta sessão ou em outra sessão. Em `Reconnecting`, ou com o teclado, a barra de teclas especiais, a lista, o painel ou um diálogo aberto, espera, e não acontece se o último aparelho for desligado nesse tempo. Com a opção desligada, só começa sozinho no retorno do AC-6. | FR-007 | Teste de unidade em `:client-core` |
| AC-10 | A opção automática vem desligada e continua como o usuário deixou depois de fechar o aplicativo. | FR-007, ADR-0013 | Validação no aparelho (`VAL`) |
| AC-11 | O modo continua na reconexão, na volta do segundo plano e quando a tela do aplicativo é recriada; termina em `Ended` e em `Idle`, com as barras do Android de volta. | FR-007, FR-005 | Teste de unidade em `:client-core` e validação no aparelho (`VAL`) |
| AC-12 | Em `Reconnecting`, o aviso sobre o vídeo oferece `"Encerrar sessão"`, que funciona por toque e pelo mouse. | FR-007, FR-005 | Validação no aparelho (`VAL`) |
| AC-13 | No modo, as bordas da tela não são reservadas, e o gesto de Voltar do Android funciona em Trackpad e em Toque Direto. | FR-007 | Validação no aparelho (`VAL`) |
| AC-14 | Nenhum teste automatizado desta especificação usa rede real ou `SendInput` real. | RULE-002 | Verificação automática em `scripts/verify.sh` e revisão |
| AC-15 | Com a opção automática desligada, toda sessão começa com os controles à mostra, mesmo que a anterior tenha terminado no modo imersivo. | FR-007 | Teste de unidade em `:client-core` |
| AC-16 | Entrar no modo passa a tela para paisagem; sair devolve a orientação escolhida por um botão da sessão ou, sem escolha, a que o Android dá conforme a posição do celular. | FR-007 | Teste de unidade da decisão em `:client-core` e validação no aparelho (`VAL`) |
| AC-17 | O aviso de como sair fica 4 segundos na base, contados com a janela do aplicativo em foco, também com um aviso da sessão na tela, e só cita o atalho com um teclado físico ligado. | FR-007 | Teste de unidade em `:client-core` com relógio simulado e validação no aparelho (`VAL`) |
| AC-18 | Contam como aparelho um teclado externo com letras e um mouse ou touchpad externo; botões de volume, fones, controles de jogo e canetas não contam. | FR-007 | Teste de unidade da classificação em `:client-core`; o que o Android informa, no aparelho (`VAL`) |
| AC-19 | Quando chega outra parte de um aparelho que está no aviso, na tela ou na espera, o texto passa a dizer tudo o que ele é, e o tempo não recomeça. Depois do fim do aviso, outra parte do mesmo aparelho não traz um novo. | FR-007 | Teste de unidade em `:client-core` com relógio simulado |
| AC-20 | Um aparelho que se apresenta como teclado conta só como mouse quando o nome, sem um `Keyboard` no fim, tem `mouse` e não tem `keyboard` nem `teclado`: `Basic Mouse`, `Basic Mouse Mouse` e `Basic Mouse Keyboard`. O aviso diz `"Mouse conectado"`, também enquanto o Android só apresentou a parte de teclado, e o de como sair não cita o atalho. Com os outros nomes, como `Basic`, `Basic Keyboard`, `Teclado e Mouse` e `Keyboard and Mouse Keyboard`, valem as partes que o Android apresentou. | FR-007 | Teste de unidade da classificação em `:client-core`; o que o Android informa, no aparelho (`VAL`) |

## Casos-limite

- **Entrar com um arrastar em andamento pelo mouse:** o botão é solto antes da troca, porque a imagem muda de lugar
  embaixo do ponteiro. O usuário aperta de novo para continuar.
- **Entrar com o vídeo pausado:** o botão `"Retomar vídeo"` continua no centro.
- **Aviso de como sair na tela junto com um aviso da sessão:** o de como sair continua na base até completar os 4
  segundos. Um aviso com botão aparece no centro ao mesmo tempo; outro que use a base aparece depois.
- **Primeira vez que o Android esconde as barras para o aplicativo:** em alguns celulares ele mostra um aviso próprio de
  tela cheia, com o botão `"Entendi"`. O teclado pode só voltar a valer depois do toque nesse botão, e o aviso de como
  sair espera por ele: os 4 segundos contam com a janela do aplicativo em foco.
- **Voltar com as barras do Android à mostra:** sai do modo, como em qualquer outro momento.
- **Celular com outra janela ao lado (tela dividida):** o modo usa a área da janela do aplicativo; as barras do Android
  podem continuar visíveis, porque quem decide é o sistema.
- **Leitor de tela ligado:** os avisos são lidos ao aparecer, e o gesto de Voltar do leitor sai do modo.
- **Tempo maior para avisos nas configurações de acessibilidade do Android:** os prazos de 4 e 10 segundos seguem esse
  ajuste.

## Erros

| Situação | O usuário vê | Estado |
|---|---|---|
| O Android não gira ou não esconde as barras | O vídeo sem controles, na área que o sistema permitiu | Modo ativo; as saídas continuam valendo |
| A lista de aparelhos do Android não informa um teclado ou mouse ligado | Nenhum aviso; o botão continua disponível | Sessão `Active` |

## Interface

- **Aprovação:** aprovado pelo mantenedor em 2026-12-23; o texto `"Esperando a rede voltar…"`, em 2026-12-26.
- **Referência externa:** documento do OpenPencil do mantenedor, página "App Android", quadro "App Android: modo
  imersivo e estados"

### Estrutura e layout

- **Botão `"Modo imersivo"`:** segundo botão da lateral da câmera, no modo paisagem, com ícone de quatro cantos e rótulo
  em duas linhas.
- **Aviso de teclado e mouse:** no modo paisagem, cartão na base do vídeo, centralizado, com os ícones do que foi
  ligado, o texto e a ação `"Modo imersivo"` em destaque. No modo retrato, o cartão fica no topo do trackpad, sem os
  ícones, para não cobrir o vídeo; com letra grande, a ação passa para a linha de baixo.
- **Modo imersivo:** vídeo centralizado sobre fundo preto. O aviso de como sair é uma faixa arredondada na base, com o
  nome do modo e a instrução. Os avisos com botão ficam no centro, sobre o quadro escurecido.
- **Opção automática:** a chave e os textos dela estão na [SPEC-010](SPEC-010-app-settings.md#interface).

### Estados visíveis

| Estado | Comportamento visual e texto exibido |
|---|---|
| Normal | Só o vídeo e a seta do computador |
| Ao entrar | `"Modo imersivo"` e `"Para sair: Voltar do celular ou Ctrl + Alt + Shift + Enter"`, por 4 segundos |
| Reconectando | Último quadro escurecido; `"Conexão perdida"`, `"Reconectando… (tentativa 2 de 5)"` e ação `"Encerrar sessão"`. Enquanto o cliente espera a rede local, `"Esperando a rede voltar…"` no lugar da tentativa ([SPEC-002](SPEC-002-connection-pairing-and-session.md#token-e-reconexão-no-cliente)) |
| Outros avisos da sessão | Os das especificações deles, sobre o vídeo |
| Aviso de teclado e mouse | `"Teclado conectado"`, `"Mouse conectado"` ou `"Teclado e mouse conectados"`, com `"Modo imersivo"` |
| Botão desabilitado | Esmaecido em `Reconnecting`, como os demais controles |

### Textos visíveis principais

- `"Modo imersivo"` (botão, ação e aviso) e, para leitor de tela, `"Modo imersivo, só a tela do computador"`.
- `"Para sair: Voltar do celular ou Ctrl + Alt + Shift + Enter"`; sem teclado físico, `"Para sair: Voltar do
  celular"`.
- `"Teclado conectado"`, `"Mouse conectado"`, `"Teclado e mouse conectados"`.

## Histórico

- 2026-12-23 — Todas — modo sem controles para quem liga teclado e mouse ao celular
- 2026-12-24 — Sair, Casos-limite — Voltar com um ou dois deslizes; aviso de como sair espera o do Android
- 2026-12-24 — Aviso de teclado e mouse, AC-8 — o aviso espera o usuário poder ver
- 2026-12-24 — O que fica na tela, AC-3 — ponteiro do Android à mostra até o primeiro movimento de um mouse
- 2026-12-25 — Aviso de teclado e mouse, AC-19, AC-20 — o mouse que o Android mostra em partes não é mais um teclado
- 2026-12-25 — Estados visíveis — texto da espera pela rede durante a reconexão
