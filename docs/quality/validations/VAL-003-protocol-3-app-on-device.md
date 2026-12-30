---
id: VAL-003
title: App do protocolo 3 conferido no aparelho
type: manual
created: 2026-12-24
updated: 2026-12-24
related: [SPEC-002, SPEC-003, SPEC-004, SPEC-005, SPEC-006, SPEC-007, SPEC-008, SPEC-009, SPEC-010, SPEC-011, RES-005]
---

# VAL-003 — App do protocolo 3 conferido no aparelho

## Objetivo

Conferir no celular do mantenedor os critérios que as especificações deixam para o aparelho, depois das telas novas, do
modo imersivo e do protocolo 3. Nada foi enviado ao Windows. Os critérios que pedem entrada real ou a rede Wi-Fi
continuam pendentes ([conclusão](#conclusão)).

## Ambiente

- **Celular:** Redmi Note 11 (`2201117TL`), Android 13, HyperOS OS1.0.8.0, Gboard 18.8.4 beta, tela de 1080×2400 a
  440 dpi, navegação por gestos.
- **Host de teste:** o servidor do produto sobre um desktop simulado, com dois monitores de 1920×1080 e o vídeo em JPEG,
  o formato padrão. Ele só anota a entrada que recebe. Conexão por cabo USB (`adb reverse`).
- **Toque, teclado e mouse:** virtuais, criados pelas ferramentas do próprio Android (`uinput` e `hid`). As teclas do
  Gboard foram tocadas onde ele as desenha.
- **App:** APK de debug. Cada [defeito](#defeitos-encontrados) corrigido gerou uma versão nova:

| Versão | O que foi conferido nela | Defeitos que apareceram |
|---|---|---|
| `a41f83a` | As primeiras verificações | 1, 2 e 3 |
| `3580ef1` | Todas, de novo | 4 |
| `42e80a6` | O ponteiro do mouse, a tela ligada sem toque e a parte com o mantenedor | 5 |
| `22399bb` | Mouse, teclado e modo imersivo, de novo, e a janela flutuante | Nenhum |

A última correção só muda quando a seta do Android aparece. Por isso, o resto não foi repetido nela.

## Procedimento

1. Um programa, no computador, toca na tela, lê o que o leitor de tela leria, usa as ações dele e compara com o que o
   host de teste recebeu. São 102 verificações. A que falha roda de novo, e as duas vezes ficam anotadas.
2. Uma sessão ficou aberta, sem nenhum toque, por mais que os 10 minutos em que o celular apaga a tela.
3. As fotos da tela foram comparadas com o design aprovado.
4. O mantenedor leu o QR Code e entrou com o modo avião ligado, abriu as licenças, ditou por voz, girou o celular para
   os dois lados com a rotação automática, reiniciou o celular e entrou sem o PIN, e usou o app à vontade.

O programa para se o celular bloqueia e nunca toca com outro aplicativo na frente. Ele não faz parte do repositório.

Uma primeira conferência, no mesmo dia, com o app ainda no protocolo 2, achou outros dois defeitos: o vídeo preto depois
do segundo plano e o Backspace sem efeito com o campo vazio. Os dois foram corrigidos antes desta.

## Resultados

Das 102 verificações, 100 passaram de primeira na última vez em que rodaram. Uma só passou na segunda: com outro
dedo na tela, o cursor andou 1059 px em vez de 1068. A da borda da tela mostrou um
[limite do HyperOS](#limites-deste-aparelho).

Quando o erro era da própria verificação, ela foi corrigida e repetida. Na versão final, isso aconteceu com a do mouse
recém-ligado. Ela falhou nas duas vezes porque contava também o começo do primeiro movimento, que o Android 13 entrega
na direção errada ([limites](#limites-deste-aparelho)). Passou a medir esse começo à parte, e os outros movimentos
chegaram com no máximo 2 px de diferença.

| Critério | Resultado | Observação |
|---|---|---|
| SPEC-002 AC-14 | aprovado | Pelo endereço e pelo QR Code, com o modo avião ligado |
| SPEC-002 AC-15 | aprovado | Outro computador no mesmo endereço é recusado, e o de antes continua aceito |
| SPEC-002 AC-18 | aprovado | O Voltar em cada tela, também depois do QR Code e na entrada sem PIN |
| SPEC-002 AC-19 | aprovado | Sem acesso, o aviso e as duas formas do botão. Com ele, a leitura começa sozinha |
| SPEC-002 AC-20 | aprovado | Computador que não responde, endereço sem a porta e PIN errado |
| SPEC-003 AC-27 | aprovado | Depois da correção. Ligada por mais de 10 min sem toque, o tempo configurado no celular |
| SPEC-003 AC-30 | parcial | Com JPEG: 30 de 30 idas ao segundo plano e, com o vídeo pausado, a imagem continua na tela. Falta com H.264 |
| SPEC-004 AC-12 | parcial | Precisão aprovada: no máximo 3,2 px. Faltam latência e perda, com o Windows |
| SPEC-004 AC-13 | parcial | Soltura depois de uma queda e pinça. Falta o efeito no Windows |
| SPEC-004 AC-27 | aprovado | Com o vídeo pausado e ampliado, o toque acerta o alvo que aparece |
| SPEC-005 AC-7 | aprovado | Botão, Voltar e Início |
| SPEC-005 AC-12 | aprovado | Também com a palavra deslizada e ditada |
| SPEC-005 AC-14 | aprovado | 31 vezes em 2 s, e para ao soltar |
| SPEC-006 AC-1 | aprovado | O computador recebe o fim em 0,3 s |
| SPEC-006 AC-11 | aprovado | Depois da correção |
| SPEC-006 AC-12 | aprovado | Em segundo plano, o computador para de codificar, também na conexão que volta nesse período |
| SPEC-007 AC-4 | aprovado | 20 teclas, `Esc` e atalhos chegam uma vez, sem efeito no aplicativo. O volume continua com o Android |
| SPEC-007 AC-6 | aprovado | Os cinco botões, uma vez cada, também dois juntos |
| SPEC-007 AC-10 | aprovado | Gaveta do Android, lista, pergunta e troca de aplicativo |
| SPEC-007 AC-16 | aprovado | |
| SPEC-007 AC-19 | aprovado | O clique em um botão do aplicativo não chega ao computador. O ponteiro do Android some do vídeo no primeiro movimento e não volta com o mouse parado |
| SPEC-007 AC-21 | aprovado | Depois da correção |
| SPEC-008 AC-2 a AC-5 | aprovado | |
| SPEC-008 AC-8, AC-18 | aprovado | |
| SPEC-008 AC-10 | aprovado | Continua depois de fechar à força |
| SPEC-008 AC-11, AC-12 | aprovado | Queda da conexão, segundo plano e fim pelo computador |
| SPEC-008 AC-13 | aprovado | Em Trackpad e em Toque direto |
| SPEC-008 AC-16, AC-17 | aprovado | O aviso some em cerca de 4 s |
| SPEC-009 AC-1, AC-2 | aprovado | Com a rotação automática desligada e ligada, e em janela flutuante |
| SPEC-009 AC-5, AC-6 | aprovado | Imagem de 1920×1080 na altura toda da tela, longe da câmera nas duas posições |
| SPEC-009 AC-13 | parcial | Com JPEG, com o teclado aberto e só com a barra de teclas. Falta com H.264 |
| SPEC-009 AC-14 | aprovado | Também com a pausa feita durante uma falha de captura e em uma tela protegida |
| SPEC-009 AC-15 | parcial | Com atraso simulado. Falta conferir os limites por Wi-Fi |
| SPEC-009 AC-17, AC-18 | aprovado | |
| SPEC-009 AC-19 | aprovado | Nomes, tamanhos e ações lidos como um leitor de tela lê, sem ligar o TalkBack |
| SPEC-009 AC-24, AC-26 | aprovado | Com o teclado aberto, o vídeo tem 88 dp de altura |
| SPEC-009 AC-25 | não se aplica | Este celular não respeita a reserva ([limites](#limites-deste-aparelho)) |
| SPEC-010 AC-1, AC-8 | aprovado | |
| SPEC-010 AC-5 | aprovado | Vale em todas as telas e acompanha o celular com o aplicativo aberto. A tela de abertura caiu no caso-limite do HyperOS ([limites](#limites-deste-aparelho)) |
| SPEC-010 AC-7 | aprovado | Com o modo avião ligado |
| SPEC-010 AC-10 | aprovado | |
| SPEC-011 AC-15 | aprovado | Também depois de reiniciar o celular |

## Defeitos encontrados

Todos foram corrigidos e conferidos de novo no aparelho.

| Nº | Defeito | Causa |
|---|---|---|
| 1 | Depois de abrir e fechar o teclado e ir para o modo paisagem, a pergunta de encerrar abria sem espaço para o texto e os botões | O Compose ignora margens novas enquanto espera o fim de uma animação que o Android cancelou ([RES-005](../../knowledge/research/RES-005-android-physical-keyboard-and-mouse.md), E15) |
| 2 | Com um teclado físico, abrir a barra de teclas tirava os botões laterais do modo paisagem | O Gboard não mostra as teclas, mas deixa uma faixa de 48 dp que o Android informa como teclado aberto (E14) |
| 3 | Depois de sair e voltar ao app durante a sessão, a tela do celular não apagava mais, nem com a sessão encerrada | Na volta, o Android passa a tratar o pedido de uma view como pedido da janela |
| 4 | Com o mouse parado sobre o vídeo, a seta do Android aparecia quando um aviso surgia ou sumia, e ficava até o movimento seguinte | O Android 10 a 14 pergunta de novo qual ponteiro mostrar com um evento que não diz ser de mouse, e o app só escondia a seta para eventos de mouse (E16) |
| 5 | Com o celular deitado, um mouse ligado durante a sessão não fazia nada até uma janela abrir ou fechar | A correção do defeito 4 escondia a seta já ao ligar o mouse, e o Android 13 só entrega os movimentos certos depois que algo muda na tela (E17) |

## Limites deste aparelho

- O HyperOS não respeita as bordas reservadas: um deslize que começa colado à borda aciona o Voltar do Android
  (SPEC-009 AC-25). O critério vale para os celulares que respeitam a reserva.
- Com o celular em modo escuro, o HyperOS escurece a tela de abertura de todo aplicativo claro, menos os de uma lista
  própria, e não olha o que o tema do aplicativo pede. Com o tema `"Claro"`, ela aparece em cinza-escuro, o caso-limite
  da SPEC-010 (AC-5). A escolha chega ao Android: com o celular em modo claro, a abertura usa a cor certa nos dois
  temas.
- Quando um mouse é ligado com o celular deitado, o Android 13 entrega na direção errada o começo do primeiro movimento,
  até cerca de 30 px. Dali em diante, a posição e a direção estão certas (E17).
- Com um teclado físico, o Gboard mostra um botão redondo próprio sobre o aplicativo, que pode ficar em cima dos botões
  laterais. O usuário pode arrastá-lo.

## Conclusão

Com as correções, o app cumpre no aparelho os critérios da tabela, menos os marcados como parciais.

Ainda falta conferir:

- **No Windows, com entrada real e depois do gate:** SPEC-004 AC-12, AC-13 e AC-28, SPEC-005 AC-10, SPEC-006 AC-10 e
  SPEC-007 AC-17.
- **Por Wi-Fi:** fps, latência e os limites da qualidade da conexão (SPEC-009 AC-15).
- **Com o vídeo em H.264**, que o host de teste não oferece: SPEC-003 AC-30 e SPEC-009 AC-13.
- **Em outros aparelhos:** outras versões do Android, navegação por botões, outros teclados de tela e um celular que
  respeite as bordas reservadas (SPEC-009 AC-25).
- **Com mouse e teclado de verdade**, com e sem fio, também depois de dormirem.
