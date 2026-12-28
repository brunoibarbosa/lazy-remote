---
id: SPEC-009
title: Tela da sessão nos modos retrato e paisagem
status: Implemented
created: 2026-12-23
updated: 2026-12-27
related: [FR-002, FR-003, FR-004, FR-005, FR-008, NFR-001, RULE-002, ADR-0006, ADR-0011, SPEC-001, SPEC-002, SPEC-003, SPEC-004, SPEC-005, SPEC-006, SPEC-007, SPEC-008]
superseded_by:
---

# SPEC-009 — Tela da sessão nos modos retrato e paisagem

## Resumo

Descreve os controles de toque que ficam em volta do vídeo durante a sessão: onde cada um aparece com o celular em pé
(**modo retrato**) e deitado (**modo paisagem**), o que faz, como o modo é escolhido e onde surgem os avisos. Cobre
também o que só existe nesses controles: a área de trackpad, a faixa de rolagem, os botões de clique, o painel de
atalhos e a indicação da qualidade da conexão. A tela sem controles está na [SPEC-008](SPEC-008-immersive-mode.md).

## Escopo

**Dentro:**

- Escolha e troca entre o modo retrato e o modo paisagem.
- Posição, tamanho e estado de cada controle, e o espaço que sobra para o vídeo.
- Área de trackpad, faixa `"Rolar"`, botões de clique e painel de atalhos.
- Lista de telas, com a pausa do vídeo.
- Qualidade da conexão.
- Lugar, duração e ordem dos avisos.
- Ordem em que o Voltar do Android fecha o que está aberto.

**Fora:**

- Gestos sobre o vídeo, zoom e conversão de coordenadas ([SPEC-004](SPEC-004-touch-cursor-control.md)).
- Texto digitado e barra de teclas especiais ([SPEC-005](SPEC-005-virtual-keyboard.md)).
- Confirmação de encerramento e tela `"Sessão encerrada"` ([SPEC-006](SPEC-006-session-termination.md)).
- Teclado e mouse ligados ao celular ([SPEC-007](SPEC-007-physical-keyboard-and-mouse.md)).
- Modo imersivo ([SPEC-008](SPEC-008-immersive-mode.md)).
- Atalhos criados ou reordenados pelo usuário.

## Comportamento

### Modos de tela

| Modo | Quando |
|---|---|
| **Modo retrato** | A janela do aplicativo é mais alta que larga |
| **Modo paisagem** | A janela é mais larga que alta, ou quadrada |

- O modo acompanha a posição do celular, conforme a rotação automática do Android.
- Os botões `"Modo paisagem"` e `"Modo retrato"` giram a tela na hora, mesmo com a rotação automática desligada. No modo
  paisagem escolhido pelo botão, os dois lados valem.
- **Até quando vale a escolha:** com a rotação automática ligada, até o celular chegar à posição escolhida; dali em
  diante, o modo volta a acompanhar o celular. Com ela desligada, até o outro botão ser usado ou a sessão terminar.
- Em tela dividida ou em janela flutuante, o Android não deixa o aplicativo girar a tela nem esconder a barra de status
  ([documentação](https://developer.android.com/develop/ui/views/layout/support-multi-window-mode)). Os dois botões
  ficam esmaecidos, e o modo segue a forma da janela.
- Mudar de modo mantém a sessão, a tela escolhida, o zoom e o modo de controle. O gesto em andamento termina sem clicar,
  a lista de telas, o painel de atalhos e o teclado fecham, e o que estiver apertado é solto
  ([SPEC-007](SPEC-007-physical-keyboard-and-mouse.md#nada-fica-apertado)).

### Onde fica cada controle

| Controle | Modo retrato | Modo paisagem |
|---|---|---|
| Tela do computador | Barra, à esquerda | Lateral da câmera, 1º |
| Qualidade da conexão | Barra, ao lado da tela | Só como aviso |
| `"Encerrar"` | Barra, à direita | Lateral oposta, 1º |
| Trackpad | Abaixo do vídeo | Não há: os gestos são sobre o vídeo |
| `"Rolar"` | À direita do trackpad | Lateral oposta, 2º |
| `"Clique esquerdo"` e `"Clique direito"` | Abaixo do trackpad | Não há |
| `"Teclado"` | Ferramentas, 1º | Lateral da câmera, 3º |
| `"Atalhos"` | Ferramentas, 2º | Lateral da câmera, 4º |
| Modo de controle, `"Trackpad"` ou `"Toque direto"` | Ferramentas, 3º | Lateral oposta, 3º |
| `"Modo paisagem"` ou `"Modo retrato"` | Ferramentas, 4º | Lateral oposta, 4º |
| `"Modo imersivo"` | Não há | Lateral da câmera, 2º |
| `"100%"`, com a imagem ampliada | Canto inferior direito do vídeo | Canto inferior direito do vídeo |

### Modo retrato

De cima para baixo: barra, vídeo, trackpad com a faixa `"Rolar"`, botões de clique e ferramentas. As barras do Android
continuam visíveis, e nenhum controle fica embaixo delas.

- **Vídeo:** ocupa toda a largura. A altura é a que a imagem pede nessa largura, com no mínimo a proporção 16:9 e no
  máximo 45% da altura da janela; se os dois limites se contradizem, vale o máximo. Assim, duas telas lado a lado ficam
  em uma área 16:9 e podem ser ampliadas nela.
- **Trackpad:** fica com a altura que sobra, nunca menor que 120 dp. Quando não cabe, por causa de janela pequena, letra
  grande ou teclado aberto, saem da tela, nesta ordem, os botões de clique e o próprio trackpad, com a faixa
  `"Rolar"`. O vídeo fica com o espaço, e os gestos sobre ele continuam valendo.
- **Teclado aberto:** os botões de clique e as ferramentas saem, o trackpad diminui, e a barra de teclas especiais fica
  logo acima do teclado, com o botão de ocultar na ponta direita.

### Modo paisagem

O vídeo fica no centro, entre duas laterais com os controles. As barras do Android ficam escondidas; um deslize a partir
da borda as mostra por cerca de 2 segundos, sobre o aplicativo.

- **Laterais:** 80 dp de largura cada, ou mais, quando o recorte da câmera pede. A lateral com a tela, o modo imersivo,
  o teclado e os atalhos fica do lado do recorte da câmera; em um celular sem recorte, à esquerda. Virar o celular para
  o outro lado troca as laterais de lugar.
- **Recorte da câmera:** nenhum botão fica embaixo dele. Os botões se distribuem na altura livre, sem mudar de ordem.
- **Vídeo:** o maior tamanho que cabe entre as laterais, na proporção original, centralizado e nunca embaixo do recorte.
- **Pouca altura:** quando os controles de uma lateral não cabem, saem primeiro os rótulos das duas; depois a faixa
  `"Rolar"` encolhe até 96 dp e, só então, sai. Os botões continuam com 48 dp ou mais, e o nome continua disponível para
  o leitor de tela.
- **Teclado aberto:** as laterais saem, e a barra de teclas especiais ocupa a largura toda, acima do teclado. A imagem
  **mantém o tamanho** que tinha, para o texto não encolher, e a área que sobra mostra uma parte dela, que acompanha o
  cursor como na imagem ampliada ([SPEC-004](SPEC-004-touch-cursor-control.md#pinça-como-zoom-do-vídeo)). Com o cursor
  oculto ou em outra tela, ela mostra o centro do que estava visível.
  - **Zoom:** 100% continua sendo o tamanho de antes de abrir o teclado, e o botão `"100%"` só aparece se o usuário
    ampliar.
  - **Gestos:** são os mesmos. Em 100%, dois dedos rolam a página no modo Trackpad e não têm efeito no Toque direto;
    com a imagem ampliada, eles a movem.
  - **Mouse ligado ao celular:** com o ponteiro na borda do vídeo, a imagem anda para mostrar o resto
    ([SPEC-007](SPEC-007-physical-keyboard-and-mouse.md#mouse)).
  - **Barra de navegação do Android:** do Android 12 em diante, ela pode voltar enquanto o teclado está aberto
    ([RES-005](../knowledge/research/RES-005-android-physical-keyboard-and-mouse.md)). A barra de teclas especiais e o
    vídeo ficam fora dela.
  - **Ao fechar:** o zoom não muda, e a imagem se ajusta à área maior. Em 100%, ela volta inteira.

### Imagem na área do vídeo

- Em 100%, a imagem é ajustada à área, na proporção original, com barras neutras nas sobras. A exceção é o teclado
  aberto no [modo paisagem](#modo-paisagem).
- Ampliada, ela cresce também sobre as barras neutras. No eixo em que ainda é menor que a área, continua centralizada;
  no outro, o deslocamento segue os limites da [SPEC-004](SPEC-004-touch-cursor-control.md#pinça-como-zoom-do-vídeo).
- Com H.264 não há zoom ([SPEC-003](SPEC-003-screen-streaming.md#exibição-no-cliente)): a imagem fica sempre ajustada à
  área, inclusive com o teclado aberto no modo paisagem.

### Trackpad

- A área de trackpad faz o mesmo que o vídeo no modo Trackpad da [SPEC-004](SPEC-004-touch-cursor-control.md): mover,
  clicar, arrastar, clicar com o botão direito, rolar em 100% e mover a imagem ampliada.
- A única diferença é a pinça, porque os dedos não estão sobre a imagem: ela amplia em volta do cursor. Com o cursor
  oculto ou em outra tela, amplia em volta do centro da parte visível.
- A área continua sendo um trackpad com o modo de controle em `"Toque direto"`. O botão do modo de controle muda só o
  que o toque **no vídeo** faz.
- O trackpad e a faixa `"Rolar"` respondem só ao toque. Um mouse ligado ao celular age sobre o vídeo e aciona os botões
  ([SPEC-007](SPEC-007-physical-keyboard-and-mouse.md#mouse)).
- **Cada dedo pertence ao lugar em que começou**, mesmo que saia dele. Enquanto há um gesto no trackpad, um toque novo
  no vídeo é ignorado, e o contrário também. Os botões de clique e a faixa `"Rolar"` podem ser usados ao mesmo tempo que
  um dos dois.
- No modo retrato, a reserva de bordas contra o Voltar do Android
  ([SPEC-004](SPEC-004-touch-cursor-control.md#modo-ativo-e-alternância)) cobre primeiro a altura do trackpad e da faixa
  `"Rolar"`; o que sobrar do limite do Android cobre o vídeo. No modo paisagem, as laterais afastam o vídeo da borda, e
  a reserva só existe com o teclado aberto, na altura do vídeo. Alguns celulares não respeitam a reserva (SPEC-004).

### Faixa `"Rolar"`

- Deslizar um dedo rola na vertical, com a distância e o sentido da
  [SPEC-004](SPEC-004-touch-cursor-control.md#modo-trackpad): 15 dp valem um passo de 120 unidades, e o conteúdo
  acompanha o dedo. Vale em qualquer zoom e nos dois modos de controle, e continua se o dedo sair da faixa.
- Um toque curto, com menos de 350 ms e de 8 dp, rola um passo: na metade de cima, para o começo da página; na metade
  de baixo, para o fim. A partir de 8 dp é um deslize, contado desde o começo. Segurar o dedo parado não rola.

### Botões de clique

- `"Clique esquerdo"` e `"Clique direito"` apertam o botão do mouse quando o dedo toca e soltam quando ele sai, em
  qualquer lugar da tela. Segurar `"Clique esquerdo"` e deslizar outro dedo no trackpad arrasta.
- O botão também é solto, mesmo com o dedo na tela, quando o Android toma o toque, quando o controle sai da tela, por
  causa do painel, do teclado ou da falta de espaço, e quando a lista de telas ou um diálogo abre. Esse dedo não vale
  mais até sair.
- Com um desses botões apertado, um deslize de um dedo no trackpad ou no vídeo arrasta com ele. Um toque simples, um
  toque longo, a pinça e os gestos de dois dedos não têm efeito.
- O mesmo botão do mouse pode estar apertado em mais de um lugar: aqui, em um toque longo no trackpad ou no vídeo e em
  um mouse ligado ao celular. Ele só é solto quando todos o soltaram. Com o botão de um mouse apertado, um toque novo no
  trackpad ou no vídeo é ignorado
  ([SPEC-007](SPEC-007-physical-keyboard-and-mouse.md#uso-junto-com-o-toque-e-a-barra-de-teclas)).

### Painel de atalhos

| Grupo | Atalho | Teclas |
|---|---|---|
| Edição | `"Copiar"` | `Ctrl`+`C` |
| Edição | `"Colar"` | `Ctrl`+`V` |
| Edição | `"Desfazer"` | `Ctrl`+`Z` |
| Edição | `"Selecionar tudo"` | `Ctrl`+`A` |
| Janelas | `"Trocar de janela"` | `Alt`+`Tab` |
| Janelas | `"Visão de tarefas"` | `Win`+`Tab` |
| Janelas | `"Área de trabalho"` | `Win`+`D` |
| Janelas | `"Menu Iniciar"` | `Win` |

- Cada toque envia o atalho uma vez, com a mensagem `Key` da [SPEC-005](SPEC-005-virtual-keyboard.md): as teclas são
  apertadas na ordem da tabela e soltas na ordem inversa. Segurar não repete.
- O painel continua aberto depois do toque, para enviar vários atalhos seguidos.
- No modo retrato, ele ocupa o lugar do trackpad e dos botões de clique. No modo paisagem, e no retrato sem espaço para
  o trackpad, abre sobre a parte de baixo do vídeo; o resto do vídeo e os outros controles continuam valendo, a parte
  coberta não recebe toque, e o botão `"100%"`, que fica ali, some enquanto isso.
- Quando os atalhos não cabem na altura do painel, por causa de letra grande ou janela pequena, eles rolam.
- Fecha no `X`, no botão `"Atalhos"`, no Voltar do Android, ao abrir o teclado, a lista de telas ou um diálogo, ao mudar
  de modo de tela e em `Reconnecting`.

### Lista de telas e pausa

- Com mais de um monitor, o botão mostra a fonte atual, `"Todas as telas"` ou `"Tela 2"`, e abre a lista: `"Todas as
  telas"`, cada tela pelo número, com `"Principal"` na principal e uma marca na atual, e, depois de uma linha,
  `"Pausar vídeo"`. Escolher uma tela segue a [SPEC-003](SPEC-003-screen-streaming.md#lista-e-seleção-de-monitores) e
  fecha a lista.
- Abrir a lista fecha o teclado e o painel de atalhos e solta o que estiver apertado
  ([SPEC-007](SPEC-007-physical-keyboard-and-mouse.md#nada-fica-apertado)).
- Tocar fora da lista a fecha, e esse toque não vai para o computador.
- Com um só monitor, `"Pausar vídeo"` ocupa o lugar do botão de telas. Se a lista estava aberta quando o outro monitor
  foi desligado, ela fecha.
- Com o vídeo pausado, o botão desse lugar fica esmaecido, e a retomada é pelo botão `"Retomar vídeo"`, no centro.

### Modo de controle

Um só botão mostra o modo em uso, `"Trackpad"` ou `"Toque direto"`, e cada toque passa para o outro. A troca segue a
[SPEC-004](SPEC-004-touch-cursor-control.md#modo-ativo-e-alternância).

### Qualidade da conexão

| Texto | Quando |
|---|---|
| `"Conexão boa"` | O tempo de resposta é de até 150 ms |
| `"Conexão lenta"` | O tempo de resposta passa de 150 ms; volta a `"Conexão boa"` abaixo de 100 ms |
| `"Sem conexão"` | Em `Reconnecting` |

- O tempo de resposta é o que passa entre um `Ping` e o `Pong` dele ([SPEC-001](SPEC-001-session-protocol.md)). O
  cliente envia um `Ping` por segundo durante a sessão e usa a mediana dos cinco últimos; entre dois valores no meio,
  vale o menor. Um `Ping` ainda sem resposta só conta depois de 150 ms, com o tempo que já esperou.
- O texto aparece na barra do modo retrato a partir da primeira resposta. Nos modos paisagem e imersivo, ele não
  aparece: quando a conexão fica lenta, surge o aviso `"Conexão lenta. A imagem pode atrasar."`, no máximo uma vez por
  minuto.
- Nos dois primeiros `Ping` de uma conexão, um tempo acima de 150 ms não conta: a demora pode ser do celular, que ainda
  está abrindo a sessão.

### Avisos

**Avisos passageiros.** Informam e somem sozinhos:

| Aviso | Quando | Repetição |
|---|---|---|
| `"O modo todas as telas é uma visão geral. Para ler com nitidez, escolha uma tela."` | Alguma tela fica abaixo de 1280×720 no composto ([SPEC-003](SPEC-003-screen-streaming.md#resolução-e-proporção)) | Uma vez por sessão |
| `"A tela do computador está abaixo de 1280×720; a imagem pode ficar pouco nítida."` | A tela mostrada é menor que isso (SPEC-003) | Uma vez por sessão |
| `"A tela selecionada foi desconectada. Mostrando todas as telas."` | A tela mostrada é desligada (SPEC-003) | Sempre |
| `"O Windows não permite enviar Ctrl+Alt+Del remotamente."` | `Del` com `Ctrl` e `Alt` ([SPEC-005](SPEC-005-virtual-keyboard.md)) | Sempre |
| `"Vídeo pausado: a imagem pode estar desatualizada."` | Primeiro toque no vídeo pausado, em Toque direto | Uma vez por pausa |
| `"Conexão lenta. A imagem pode atrasar."` | A conexão fica lenta, nos modos paisagem e imersivo | No máximo uma por minuto |
| Teclado e mouse conectados | [SPEC-008](SPEC-008-immersive-mode.md#aviso-de-teclado-e-mouse) | Uma vez por aparelho |

- **Lugar:** no modo paisagem e no imersivo, na base do vídeo, centralizado. No modo retrato, no topo do trackpad, para
  não cobrir o vídeo; sem o trackpad na tela, na base do vídeo. Com o painel de atalhos, a barra de teclas especiais ou
  o botão `"100%"` nesse lugar, logo acima deles.
- **Duração:** 5 segundos, ou 10 para o de teclado e mouse, que tem um botão. Os prazos seguem o tempo para avisos das
  configurações de acessibilidade do Android.
- **Um por vez:** os demais esperam na ordem em que surgiram, e um que deixou de valer enquanto esperava não aparece. O
  que responde a uma ação do usuário (`Ctrl`+`Alt`+`Del` e vídeo pausado) aparece na hora. O interrompido volta depois
  dele, com a duração normal. O aviso de como sair do modo imersivo nunca é interrompido.
- **Com um aviso de estado no vídeo**, um aviso passageiro só aparece se houver altura para os dois. Sem ela, como no
  modo paisagem com o teclado aberto, ele espera, menos o de `Ctrl`+`Alt`+`Del`; e o toque no vídeo pausado não gera
  aviso, porque `"Vídeo pausado"` já está na tela.
- **Toque e foco:** um aviso não recebe foco, e o toque sobre um aviso sem botão vai para o que está embaixo dele.
- Em `Reconnecting`, com um diálogo aberto ou com o aplicativo fora da tela ou sem foco, como na gaveta de notificações,
  os avisos passageiros esperam; o que estava na tela conta como interrompido.

**Confirmações rápidas**, no topo do vídeo: o modo de controle por 1,5 segundo e o nível de zoom por 1 segundo
([SPEC-004](SPEC-004-touch-cursor-control.md#interface)). A mais nova toma o lugar da anterior. Elas não aparecem quando
cobririam um aviso de estado, como no vídeo baixo do modo retrato.

**Avisos de estado**, sobre o último quadro escurecido, enquanto a situação durar. Só um aparece; se mais de uma
situação vale, a ordem é: reconexão, vídeo pausado, falha de captura, tela protegida, troca de tela e espera do primeiro
quadro. O de vídeo pausado vem antes das falhas porque só ele tem `"Retomar vídeo"`. Com o painel de atalhos sobre o
vídeo, o aviso de estado fica no meio da parte livre; se ela tem menos de 96 dp de altura, ele espera o painel fechar.
Sem altura para o aviso inteiro, como no modo paisagem com o teclado aberto, a letra grande diminui até o tamanho
normal; se não bastar, saem o ícone e, depois, a explicação, que o leitor de tela continua dizendo. O que aconteceu e o
botão ficam sempre.

`"Recuperando vídeo…"` não escurece o quadro: fica na base, sem nenhum aviso de estado nem o de como sair do modo
imersivo na tela. Enquanto ele aparece, os avisos passageiros esperam.

**Falha de captura.** Não há imagem para apontar: até um quadro novo chegar, mesmo que o vídeo seja pausado nesse tempo,
o Toque direto e o mouse ligado ao celular não geram eventos, exceto a soltura de um botão. O modo Trackpad, a faixa
`"Rolar"`, os botões de clique, os atalhos e o teclado continuam valendo. Enquanto isso, o aviso de vídeo pausado não
mostra `"O controle continua ativo."`.

### Voltar do Android

O Voltar fecha a primeira coisa desta lista que estiver aberta:

1. diálogo, com o efeito de `"Cancelar"`;
2. lista de telas, painel de atalhos ou teclado ([SPEC-005](SPEC-005-virtual-keyboard.md));
3. modo imersivo ([SPEC-008](SPEC-008-immersive-mode.md#sair)).

Só uma coisa dos itens 1 e 2 fica aberta por vez: abrir uma fecha a outra.

Sem nada disso aberto, ele abre a confirmação de encerramento ([SPEC-006](SPEC-006-session-termination.md)). No modo
paisagem, com as barras do Android escondidas, o gesto pode pedir dois deslizes, conforme o celular: o primeiro mostra
as barras, e o segundo volta.

### Fora de `Active`

- Em `Reconnecting`, todos os controles ficam esmaecidos e sem ação, menos `"Encerrar"`. A lista, o painel e o teclado
  fecham; a pergunta de encerramento, se estava aberta, continua e responde. Ao voltar a `Active`, o modo de tela e o
  modo de controle são os de antes, e a pausa segue a
  [SPEC-003](SPEC-003-screen-streaming.md#pausar-e-retomar-a-visualização).
- Em `Ended`, a tela da sessão dá lugar à de [SPEC-006](SPEC-006-session-termination.md), com as barras do Android e a
  orientação que o celular der.

## Cenários

### Cenário 1 — Arrastar com os dois polegares

- **Dado** uma sessão `Active` no modo retrato
- **Quando** o usuário segura `"Clique esquerdo"` com um polegar, desliza o outro no trackpad e solta o botão
- **Então** o cliente envia `MouseButton(1, 1)`, os movimentos e `MouseButton(1, 0)`, e o item acompanha o cursor

### Cenário 2 — Rolar com a imagem ampliada

- **Dado** uma sessão `Active` com a imagem em 200%
- **Quando** o usuário desliza 30 dp para cima na faixa `"Rolar"`
- **Então** o cliente envia `MouseWheel` vertical com `delta` somando −240, e a imagem ampliada não se move

### Cenário 3 — Copiar e colar em outra janela

- **Dado** uma sessão `Active` com o painel de atalhos aberto
- **Quando** o usuário toca em `"Copiar"`, `"Trocar de janela"` e `"Colar"`
- **Então** o computador recebe `Ctrl`+`C`, `Alt`+`Tab` e `Ctrl`+`V`, cada um com as teclas soltas ao fim, e o painel
  continua aberto

### Cenário 4 — Modo paisagem com a rotação automática desligada

- **Dado** uma sessão no modo retrato, com a rotação automática do Android desligada
- **Quando** o usuário toca em `"Modo paisagem"`, vira o celular para um lado e depois para o outro
- **Então** a tela gira na hora e acompanha os dois lados, com as laterais trocando de lugar para nenhum botão ficar
  embaixo da câmera; ela só volta ao modo retrato pelo botão `"Modo retrato"` ou no fim da sessão

### Cenário 5 — Digitar no modo paisagem

- **Dado** uma sessão no modo paisagem, em 100%, com o cursor em um campo de texto na parte de baixo da tela
- **Quando** o usuário toca em `"Teclado"`
- **Então** as laterais saem, a imagem continua do mesmo tamanho, e a parte visível mostra o campo; ao ocultar o
  teclado, a imagem inteira volta

### Cenário 6 — Aviso que espera

- **Dado** o aviso de `"Todas as telas"` há 2 segundos na tela, no modo paisagem
- **Quando** a conexão fica lenta e, em seguida, o usuário toca em `Del` com `Ctrl` e `Alt` ativos
- **Então** o aviso do `Ctrl`+`Alt`+`Del` aparece na hora; depois dele volta o de `"Todas as telas"`, por 5 segundos, e
  em seguida aparece o de conexão lenta, se ela ainda estiver lenta

### Cenário 7 — Botão de clique que sai da tela

- **Dado** uma sessão no modo retrato, com um polegar segurando `"Clique esquerdo"`
- **Quando** o usuário toca em `"Teclado"` com o outro polegar
- **Então** o computador recebe a soltura do botão assim que ele sai da tela, e o polegar que ficou não faz mais nada
  até sair

### Cenário 8 — Queda durante o uso do painel

- **Dado** uma sessão com o painel de atalhos aberto
- **Quando** a conexão cai
- **Então** o painel fecha, os controles ficam esmaecidos, `"Encerrar"` continua ativo e a barra mostra `"Sem conexão"`

## Critérios de aceite

| ID | Critério | Requisitos | Verificação |
|---|---|---|---|
| AC-1 | O modo segue a forma da janela. O botão de modo gira a tela também com a rotação automática desligada, e a escolha vale até o outro botão ou o fim da sessão; com a rotação ligada, termina quando o celular chega à posição escolhida. Em tela dividida ou janela flutuante, os botões de modo ficam sem ação. | FR-008 | Teste de unidade da decisão em `:client-core` e validação no aparelho (`VAL`) |
| AC-2 | Mudar de modo mantém tela, zoom e modo de controle, fecha a lista, o painel e o teclado, solta o que estiver apertado e não termina em clique. | FR-008, FR-003 | Teste de unidade em `:client-core` e validação no aparelho (`VAL`) |
| AC-3 | No modo retrato, a altura do vídeo segue a regra para quadros de referência (16:9, 16:10, 4:3, 32:9, 9:16) em janelas de referência. | FR-008, FR-002 | Teste de unidade da geometria em `:client-core` |
| AC-4 | No modo retrato, com pouco espaço, saem os botões de clique e depois o trackpad; o trackpad visível nunca tem menos de 120 dp. | FR-008 | Teste de unidade da geometria em `:client-core` |
| AC-5 | No modo paisagem, o vídeo é o maior retângulo entre as laterais; nenhum botão nem o vídeo ficam embaixo do recorte; as laterais trocam de lado com o celular; com pouca altura, saem os rótulos, depois a faixa `"Rolar"` encolhe e sai, e os botões continuam com 48 dp ou mais. | FR-008, FR-002 | Teste de unidade da geometria em `:client-core`, com recortes no meio, no canto e sem recorte; validação no aparelho (`VAL`) |
| AC-6 | Com o aplicativo na tela inteira, as barras do Android ficam visíveis no modo retrato, sem cobrir nenhum controle, e escondidas no modo paisagem, e voltam ao sair da sessão. Com o teclado aberto no modo paisagem, a barra de navegação pode voltar, e nem a barra de teclas especiais nem o vídeo ficam embaixo dela. | FR-008 | Validação no aparelho (`VAL`) |
| AC-7 | Os mesmos gestos na área de trackpad e no vídeo em modo Trackpad geram os mesmos eventos, com qualquer modo de controle. A pinça no trackpad amplia em volta do cursor ou, sem ele, do centro da parte visível. | FR-008, FR-003 | Teste de unidade em `:client-core` |
| AC-8 | Um dedo que sai do lugar onde começou continua no mesmo gesto, e um toque novo no vídeo durante um gesto no trackpad, ou o contrário, não gera evento. Um gesto interrompido pelo painel, pelo teclado, pela lista ou por um diálogo termina sem clicar, e um dedo interrompido na faixa `"Rolar"` não rola mais nada até sair. | FR-008, FR-003 | Teste de unidade em `:client-core` |
| AC-9 | Os botões de clique enviam o aperto ao tocar e a soltura ao soltar, ao perder o toque, quando o controle sai da tela com o dedo nele e quando a lista ou um diálogo abre; esse dedo não gera mais nada até sair. Com um botão de clique apertado, um deslize de um dedo arrasta, e os outros gestos no trackpad e no vídeo não enviam nada. Com o botão também apertado em outro lugar, a soltura só sai quando todos soltaram. | FR-008, FR-003 | Teste de unidade em `:client-core` |
| AC-10 | A faixa `"Rolar"` envia 120 unidades a cada 15 dp, sem perder a fração, em qualquer zoom e modo de controle; um toque envia um passo na direção da metade tocada. | FR-008, FR-003 | Teste de unidade em `:client-core` |
| AC-11 | Cada atalho envia exatamente a sequência de `Key` da tabela, uma vez por toque. | FR-008, FR-004 | Teste de unidade em `:client-core` |
| AC-12 | O painel fecha em cada uma das situações listadas e continua aberto depois de um atalho. | FR-008 | Teste de unidade do estado em `:client-core` |
| AC-13 | No modo paisagem, abrir e fechar o teclado não muda o zoom. Com JPEG e o teclado aberto, a imagem mantém o tamanho, o cursor movido por toque fica visível, dois dedos em 100% continuam rolando a página no modo Trackpad, e `"100%"` só aparece se o usuário ampliar; ao fechar em 100%, a imagem volta inteira. Com H.264, ou só com a barra de teclas especiais aberta, a imagem se ajusta à área que sobrou. | FR-008, FR-004 | Teste de unidade da geometria em `:client-core` e validação no aparelho (`VAL`) |
| AC-14 | Com um monitor, o botão de telas dá lugar a `"Pausar vídeo"`; com o vídeo pausado, esse botão fica sem ação e `"Retomar vídeo"` retoma, também quando a pausa começou em uma falha de captura ou em uma tela protegida. Tocar fora da lista só a fecha. | FR-008, FR-002 | Teste de unidade do estado em `:client-core` e validação no aparelho (`VAL`) |
| AC-15 | O texto da conexão muda nos limites descritos, com um `Ping` por segundo e a mediana dos cinco últimos, e conta o `Ping` sem resposta há mais de 150 ms; a demora dos dois primeiros não conta. O aviso de conexão lenta sai no máximo uma vez por minuto e não aparece no modo retrato. | FR-008, NFR-001 | Teste de unidade em `:client-core` com relógio simulado |
| AC-16 | Os avisos passageiros seguem a duração, a ordem, a interrupção e a repetição descritas, e esperam em `Reconnecting`, com um diálogo aberto, com o aplicativo fora da tela ou sem foco e enquanto `"Recuperando vídeo…"` aparece. Sem altura para o aviso passageiro e o de estado, o passageiro espera, menos o de `Ctrl`+`Alt`+`Del`. | FR-008 | Teste de unidade em `:client-core` com relógio simulado |
| AC-17 | O Voltar do Android fecha, nesta ordem, diálogo, lista, painel ou teclado, e modo imersivo, e só então abre a confirmação. Abrir um diálogo, a lista, o painel ou o teclado fecha o que estava aberto. | FR-008, FR-005 | Teste de unidade da decisão em `:client-core` e validação no aparelho (`VAL`) |
| AC-18 | Em `Reconnecting`, só `"Encerrar"` e a pergunta de encerramento, se estiver aberta, respondem. | FR-008, FR-005 | Teste de unidade do estado em `:client-core` e validação no aparelho (`VAL`) |
| AC-19 | Todo controle tem nome para o leitor de tela e área de toque de 48 dp ou mais. Com o leitor ligado, os botões de clique fazem um clique, e a faixa `"Rolar"` oferece rolar para cima e para baixo. | FR-008 | Validação no aparelho (`VAL`) |
| AC-20 | Nenhum teste automatizado desta especificação usa rede real ou `SendInput` real. | RULE-002 | Verificação automática em `scripts/verify.sh` e revisão |
| AC-21 | A imagem ampliada ocupa a área inteira do vídeo no eixo em que é maior que ela e fica centralizada no outro; o desenho, a seta e o toque usam o mesmo pixel. | FR-008, FR-003 | Teste de unidade da geometria em `:client-core` |
| AC-22 | Com mais de uma situação ao mesmo tempo, aparece só o aviso de estado que vem primeiro na ordem descrita. | FR-008, FR-002 | Teste de unidade em `:client-core` |
| AC-23 | Na falha de captura, o Toque direto não gera eventos, exceto a soltura de um botão; o modo Trackpad, a faixa, os botões de clique, os atalhos e o teclado continuam gerando os deles. | FR-008, FR-003 | Teste de unidade em `:client-core` |
| AC-24 | O toque sobre um aviso sem botão chega ao que está embaixo dele. | FR-008, FR-003 | Validação no aparelho (`VAL`) |
| AC-25 | No modo retrato, e no modo paisagem com o teclado aberto, um deslize que começa na borda, na altura reservada, move o cursor e não aciona o Voltar do Android, nos celulares que respeitam a reserva. | FR-008, FR-003 | Altura reservada: teste de unidade da geometria em `:client-core`. Efeito: validação no aparelho (`VAL`) |
| AC-26 | No vídeo sem altura para o aviso de estado inteiro, o que aconteceu e o botão continuam legíveis, e o leitor de tela diz o aviso inteiro. | FR-008 | Validação no aparelho (`VAL`) |
| AC-27 | Em `Reconnecting`, enquanto o cliente espera a rede voltar, o aviso mostra `"Esperando a rede voltar…"` no lugar da tentativa. Com rede local no celular, ou em uma sessão que saiu pelo caminho padrão do Android, mostra a tentativa ([SPEC-002](SPEC-002-connection-pairing-and-session.md#token-e-reconexão-no-cliente)). | FR-008 | Teste de unidade do estado em `:client-core` e validação no aparelho (`VAL`) |

## Casos-limite

- **Abrir a sessão com o celular deitado:** a sessão começa no modo paisagem, se a rotação automática estiver ligada.
- **Primeira vez que o Android esconde as barras para o aplicativo:** ele mostra um aviso próprio de tela cheia, com o
  botão `"Entendi"`, sobre o modo paisagem.
- **Barra do modo retrato sem espaço para os três itens**, com letra grande ou janela estreita: a qualidade da conexão
  troca o texto por um ícone; o leitor de tela continua com o texto. Se ainda faltar espaço, o nome da tela diminui até
  caber inteiro.
- **Lista de telas mais alta que a tela:** a lista rola.
- **Tela do computador muda de proporção**, ao trocar de `"Tela 1"` para `"Todas as telas"`, no modo retrato: a área do
  vídeo muda junto com o primeiro quadro novo, e o trackpad fica com o resto.
- **Dedo no trackpad ou na faixa `"Rolar"` quando o teclado, o painel, a lista ou um diálogo abre, ou quando o painel
  fecha:** o gesto termina sem clicar nem rolar, e esse dedo não faz mais nada até sair.
- **Tamanho da tela mudado nas configurações do Android durante a sessão:** os controles aparecem no tamanho novo, o que
  estava apertado é solto, e a sessão continua.
- **`"Clique esquerdo"` apertado quando a conexão cai ou o aplicativo vai para segundo plano:** o botão é solto, como em
  qualquer arrastar.
- **Tela protegida do Windows:** os controles continuam ativos, e o Windows ignora o que recebe
  ([SPEC-003](SPEC-003-screen-streaming.md#tela-protegida)).
- **Pausar durante uma falha de captura ou uma tela protegida:** aparece `"Vídeo pausado"`. Ao retomar, se a situação
  continua, o aviso dela volta.
- **Teclado do celular que não abre**, por haver um teclado físico ligado: a barra de teclas especiais aparece sozinha,
  e os outros controles continuam na tela. No modo retrato, ela fica na base, e o trackpad diminui; no modo paisagem,
  fica entre as laterais, e a imagem diminui para caber inteira acima dela.
- **Celular dobrável ou tablet:** valem as mesmas regras, com o tamanho da janela.

## Erros

| Situação | O usuário vê | Estado |
|---|---|---|
| O Android não gira a tela a pedido do aplicativo | O modo de antes; os controles continuam funcionando | Sessão `Active` |
| O Android não esconde as barras no modo paisagem | O vídeo e as laterais na área que sobrou | Sessão `Active` |
| O Windows ignora um atalho, por uma janela elevada ou uma tela protegida | Nada automático, como nas outras teclas ([SPEC-005](SPEC-005-virtual-keyboard.md#erros)) | Sessão `Active`; nenhuma tecla fica apertada |

## Interface

- **Aprovação:** modos retrato e paisagem, atalhos no modo retrato, lista de telas, pausa, zoom, teclado aberto e avisos
  de estado aprovados pelo mantenedor em 2026-12-23; as outras telas, em 2026-12-24; o texto da espera pela rede, em
  2026-12-26.
- **Referência externa:** documento do OpenPencil do mantenedor, página "App Android".

### Estrutura e layout

- A sessão usa sempre o tema escuro, qualquer que seja o tema do aplicativo.
- **Botões das laterais e ferramentas:** ícone em cima e rótulo embaixo, em até duas linhas. O botão com algo aberto
  fica com fundo e cor de destaque. `"Encerrar"` usa a cor de alerta, com o rótulo. Com letra muito grande, os rótulos
  param de crescer juntos, quando a palavra mais longa de um deles ocupa a largura do botão.
- **Botões de clique:** dois botões do mesmo tamanho, com 52 dp de altura, da borda esquerda à direita.
- **Faixa `"Rolar"`:** 48 dp de largura, com uma seta em cada ponta e o nome no meio.
- **Lista de telas:** abre sob o botão, no modo retrato, e ao lado dele, no modo paisagem.
- **Painel de atalhos:** título, `X` e os dois grupos, com o nome do atalho e as teclas em cada botão. No modo paisagem,
  os grupos ficam lado a lado, ou um embaixo do outro com letra grande.
- **Aviso passageiro:** ícone e texto em uma faixa arredondada, no modo paisagem, e em um cartão da largura do trackpad,
  no modo retrato.

### Estados visíveis

| Estado | Comportamento visual e texto exibido |
|---|---|
| Normal, modo retrato | Barra, vídeo, trackpad com `"Deslize para mover o cursor"` e `"Toque para clicar"`, faixa, botões de clique e ferramentas |
| Normal, modo paisagem | Vídeo entre as duas laterais |
| Botão apertado | Fundo mais claro enquanto o dedo está nele |
| Esperando o primeiro quadro | Fundo neutro, indicador de progresso e `"Recebendo a tela do computador…"` |
| Trocando de tela | Último quadro escurecido e `"Trocando de tela…"` |
| Vídeo pausado | Último quadro escurecido, `"Vídeo pausado"`, `"O controle continua ativo."` (menos durante uma falha de captura) e `"Retomar vídeo"`; botão de telas esmaecido |
| Tela protegida | Último quadro escurecido, `"Tela protegida do Windows"` e `"O Windows está bloqueado ou pediu permissão de administrador. Essa tela não pode ser vista nem controlada pelo celular."` |
| Recuperando | Vídeo normal, com indicador e `"Recuperando vídeo…"` na base |
| Falha de captura | Fundo neutro, `"Não foi possível capturar a tela do computador."` e `"Encerrar sessão"` |
| Reconectando | Último quadro escurecido, `"Conexão perdida"` e `"Reconectando… (tentativa 2 de 5)"`; controles esmaecidos, menos `"Encerrar"`; `"Sem conexão"` na barra. Enquanto o cliente espera a rede local, `"Esperando a rede voltar…"` no lugar da tentativa ([SPEC-002](SPEC-002-connection-pairing-and-session.md#token-e-reconexão-no-cliente)) |
| Imagem ampliada | Botão `"100%"` no canto inferior direito do vídeo |
| Teclado aberto | Barra de teclas especiais com o botão de ocultar na ponta direita |
| Painel de atalhos aberto | Botão `"Atalhos"` em destaque |

### Textos visíveis principais

- Botões: `"Tela 1"`, `"Todas as telas"`, `"Pausar vídeo"`, `"Retomar vídeo"`, `"Encerrar"`, `"Teclado"`, `"Atalhos"`,
  `"Trackpad"`, `"Toque direto"`, `"Modo paisagem"`, `"Modo retrato"`, `"Modo imersivo"`, `"Rolar"`, `"Clique
  esquerdo"`, `"Clique direito"` e `"100%"`.
- Leitor de tela: `"Tela 1. Toque para escolher a tela"`, `"Encerrar sessão"`, `"Mostrar teclado"`, `"Ocultar teclado"`,
  `"Modo de controle: Trackpad. Toque para mudar para Toque direto"`, `"Redefinir zoom para 100%"`, `"Fechar atalhos"`,
  `"Rolar para cima"` e `"Rolar para baixo"`; ao abrir a lista de telas, `"Telas do computador"`. O nome de um atalho
  inclui as teclas: `"Copiar, Ctrl mais C"`.
- Textos de aviso: os das tabelas de [Avisos](#avisos) e de [Estados visíveis](#estados-visíveis).

## Histórico

- 2026-12-23 — Todas — controles organizados para o celular em pé e deitado
- 2026-12-24 — Trackpad, Voltar do Android, AC-25 — celulares que não respeitam a reserva das bordas
- 2026-12-24 — Painel de atalhos, Avisos, Estrutura e layout — janela baixa e letra grande
- 2026-12-24 — Avisos, Fora de `Active`, AC-8, AC-16, AC-18, Casos-limite, Textos — avisos à vista; dedo interrompido
- 2026-12-24 — Qualidade da conexão, Avisos, AC-15, AC-26, Casos-limite — começo da sessão; barra e vídeo pequenos
- 2026-12-26 — Estados visíveis, AC-27 — espera pela rede durante a reconexão
