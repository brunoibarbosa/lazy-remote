---
id: ADR-0012
title: Teclado e mouse ligados ao celular
status: Accepted
created: 2026-12-23
updated: 2026-12-24
related: [ADR-0003, ADR-0006, ADR-0013, FR-006, FR-007, NFR-001, RES-005, SPEC-001, SPEC-002, SPEC-003, SPEC-004, SPEC-005, SPEC-006, SPEC-007, SPEC-008]
superseded_by:
---

# ADR-0012 — Teclado e mouse ligados ao celular

## Contexto

O mantenedor pediu mais uma forma de uso: o celular serve só de tela, e o usuário controla o computador com um teclado e
um mouse ligados ao celular, sem precisar dos botões do aplicativo ([FR-006](../../product/requirements.md),
[FR-007](../../product/requirements.md)). Até aqui o produto trata só toque e teclado virtual.

O que já está decidido e pesa nesta escolha:

- O [ADR-0003](ADR-0003-input-event-protocol.md) define eventos de baixo nível. `Key` leva um conjunto fechado de
  teclas, com códigos do protocolo que o host converte em códigos virtuais do Windows; `Text` leva caracteres; o mouse
  tem três botões. Para texto, os códigos de tecla do Android foram descartados, porque mudam com o idioma do teclado.
- A [SPEC-001](../../specs/SPEC-001-session-protocol.md) manda recusar tipo de mensagem e valor desconhecidos, mas não
  diz se acrescentar um valor exige uma versão nova do protocolo.
- A [RES-005](../../knowledge/research/RES-005-android-physical-keyboard-and-mouse.md) reúne o que o Android entrega ao
  aplicativo. Os experimentos no aparelho ainda não foram feitos.

## Problema

Como uma tecla ou um movimento feito no celular com teclado e mouse chega ao computador, para que ele reaja como se os
dois estivessem ligados nele, sem tecla presa e sem falha silenciosa entre versões?

## Alternativas consideradas

### Teclas

**A. `Key` para as teclas da tabela atual e `Text` para o resto**

- Vantagens: funciona com o protocolo atual.
- Desvantagens: `Ctrl` com `/`, `;`, `[` e outras teclas que mudam com o idioma não funciona; em um teclado ABNT2, o
  resultado depende do idioma escolhido no Android; segurar tecla vale só para uma parte delas; faltam Home, End, Page
  Up e Page Down.

**B. A posição da tecla, com o Windows aplicando o idioma dele**

- Vantagens: letras, acentos, AltGr, atalhos e tecla segurada seguem uma regra só, a mesma de um teclado ligado ao
  computador.
- Desvantagens: pede uma mensagem nova; o idioma do teclado no Windows precisa ser o do teclado usado; depende de o
  Android informar a posição certa, o que falta conferir no aparelho.

### Mouse

**A. Sem captura: a posição do ponteiro do Android vira pixel do quadro**

- Vantagens: usa a mensagem do modo Toque Direto; o mesmo mouse clica nos botões do aplicativo; um touchpad funciona
  como mouse; não depende do foco da janela.
- Desvantagens: com as barras do Android escondidas, o ponteiro parado meio segundo na borda de cima ou de baixo as traz
  de volta por cerca de 2 segundos, e do Android 14 em diante, com a navegação por gestos, também na borda dos lados;
  nas sobras pretas dos lados, a seta espera na borda da imagem.

**B. Com captura: o aplicativo soma os deslocamentos e envia a posição resultante**

- Vantagens: nada do Android aparece, e a seta não espera nas sobras.
- Desvantagens: a captura cai a cada perda de foco; a velocidade do ponteiro passa a ser do aplicativo; até o Android
  16, um touchpad capturado exige reconhecer clique e rolagem; o mouse não clica nos botões do aplicativo.

### Versão do protocolo

**A. Continuar na versão atual, com os valores novos recusados por um host antigo**

- Vantagens: nenhum lado precisa ser atualizado junto com o outro.
- Desvantagens: a tecla nova não faz nada em um host antigo, e ninguém é avisado.

**B. Subir a versão uma vez, com todas as adições juntas**

- Vantagens: quem tem versões diferentes vê "Versões incompatíveis", em vez de teclas que falham caladas.
- Desvantagens: host e aplicativo são atualizados juntos.

## Decisão

1. **Escopo.** Teclado e mouse ligados ao celular passam a fazer parte do produto, com um modo de sessão sem controles
   na tela, o modo imersivo.
2. **Teclas pela posição** (alternativa B). Entra a mensagem `KeyPosition(posição, pressionada|solta)`, com um conjunto
   fechado: as 107 teclas de um teclado ABNT2 completo, no formato de posição documentado pelo Windows. O cliente
   converte o número que o Android informa; o host confere e injeta. `Key` e `Text` continuam valendo para a barra de
   teclas e o teclado virtual.
3. **Mouse sem captura** (alternativa A), com as mesmas mensagens do toque. A origem do ponteiro fica atrás de uma porta
   no cliente, para que a captura possa entrar depois sem mudar o protocolo nem os gestos.
4. **Dois botões a mais** em `MouseButton`: o lateral "voltar" e o lateral "avançar".
5. **Protocolo na versão 3** (alternativa B), com a regra que faltava: um tipo de mensagem novo, ou um valor novo em um
   campo que o outro lado valida, exige aumentar a versão. O aviso de falha de captura, que a
   [SPEC-003](../../specs/SPEC-003-screen-streaming.md) já pede, entra na mesma versão, como o valor 4 de `VideoState`.
6. **Nada fica apertado.** O cliente guarda o que cada aparelho mantém apertado. Ele solta tudo quando a janela perde o
   foco, a lista de telas abre ou o modo de tela muda; quando um teclado ou um mouse é desligado, solta só o que era
   dele. Na queda e no fim da sessão, quem solta é o host, como no ADR-0003. O host também passa a guardar a soltura
   que o Windows recusa durante uma tela protegida, para fazê-la quando a tela sair, mesmo depois da sessão, e a soltar
   `Alt` e `Win` com o `Ctrl` apertado, para nenhum menu abrir.
7. **Preferência guardada no celular.** A opção de entrar sozinho no modo imersivo vem desligada e fica nas preferências
   do aplicativo ([ADR-0013](ADR-0013-app-preferences.md)). Nada sobre os aparelhos ligados é gravado nem enviado.

Esta decisão amplia a lista de eventos do ADR-0003 (decisão 1) e deixa fora da regra de nunca descartar teclas (decisão
5) a repetição automática de uma tecla segurada. As outras decisões dele continuam em vigor.

## Justificativa

- A posição é a única informação do Android que não muda com o idioma escolhido nele. As outras quebram o ABNT2, que é o
  teclado comum no Brasil.
- O conjunto fechado mantém a proteção do ADR-0003: teclas como Ligar e Suspender nunca são aceitas pelo host.
- O mouse sem captura atende ao uso de escritório com muito menos código. O preço é conhecido e só aparece nas bordas.
- Subir a versão uma vez custa menos do que descobrir por tentativa por que uma tecla não funciona.

## Consequências

- Mais simples: uma regra só para todas as teclas físicas; o host continua um tradutor direto.
- Mais difícil: a sessão passa a ter três origens de tecla (posição, barra e teclado virtual), que podem segurar o mesmo
  modificador.
- O host e o aplicativo com o protocolo 3 não conversam com a versão 0.1.0 publicada.
- Limites aceitos: `Win` e `Alt`+`Tab` ficam com o Android, e do Android 10 ao 12 também PrintScreen e `Ctrl`+Espaço;
  um teclado de idioma diferente do Windows escreve o que o Windows entende; as barras do Android podem aparecer na
  borda.
- Se o experimento E1 da RES-005 mostrar que as barras atrapalham o uso, a captura entra no modo imersivo, em um novo
  ADR.
- **Falta confirmar**, com entrada real e pelo gate de operação irreversível:
  - `KEYEVENTF_SCANCODE` com teclas estendidas, AltGr e acentos, e Num Lock com a marca de tecla estendida;
  - os botões laterais (`MOUSEEVENTF_XDOWN` e `MOUSEEVENTF_XUP`);
  - o `Ctrl` que impede os menus de abrir ao soltar `Alt` ou `Win`;
  - a soltura depois de uma tela protegida e com uma janela elevada em foco;
  - se soltar `Ctrl`+`Alt`+`Shift` sem outra tecla troca o idioma do teclado, em um Windows com mais de um.

Com a aceitação, estes documentos mudam junto com o código:

| Documento | O que muda |
|---|---|
| [SPEC-001](../../specs/SPEC-001-session-protocol.md) | Versão 3, `KeyPosition`, botões 4 e 5, valor 4 de `VideoState`, a regra das adições, a repetição automática que pode ser omitida, os vetores de teste e o cenário de versão incompatível |
| [SPEC-002](../../specs/SPEC-002-connection-pairing-and-session.md) | O aviso de reconexão aparece sobre o vídeo no modo imersivo |
| [SPEC-003](../../specs/SPEC-003-screen-streaming.md) | Barra, selo e botão `"100%"` fora da tela no modo imersivo; quem posiciona a seta enquanto o mouse físico se move; a imagem maior que a área não acompanha o mouse físico e anda quando ele chega à borda |
| [SPEC-004](../../specs/SPEC-004-touch-cursor-control.md) | Botões laterais deixam de estar fora do escopo; no modo imersivo, as bordas não são reservadas e o botão `"100%"` não aparece; a imagem maior que a área não acompanha o mouse físico e anda quando ele chega à borda; com um botão do mouse apertado, um toque novo é ignorado; o botão apertado em dois lugares só é solto quando os dois o soltam; a soltura recusada de um botão é guardada |
| [SPEC-005](../../specs/SPEC-005-virtual-keyboard.md) | O teclado físico deixa de estar fora do escopo; o modificador da barra vale para a tecla física, e o físico, para o `Del` da barra e para a letra do teclado virtual; a palavra em composição sai antes da tecla física; ordem ao soltar tudo e soltura recusada guardada |
| [SPEC-006](../../specs/SPEC-006-session-termination.md) | No modo imersivo, o primeiro Voltar sai do modo; a perda de foco solta tudo; a soltura recusada é feita mesmo depois do fim da sessão |
| [Visão](../../product/vision.md) | Objetivos O2 e O3 e o escopo |
| [Padrões de interface](../../governance/ui-standards.md) | Na sessão, os botões do aplicativo não recebem o foco do teclado, que é o do computador: exceção à navegação por teclado |

## Referências

- [FR-006 e FR-007](../../product/requirements.md), [NFR-001](../../product/requirements.md).
- [ADR-0003](ADR-0003-input-event-protocol.md), [ADR-0006](ADR-0006-android-client-architecture.md).
- [RES-005](../../knowledge/research/RES-005-android-physical-keyboard-and-mouse.md).
- [SPEC-007](../../specs/SPEC-007-physical-keyboard-and-mouse.md), [SPEC-008](../../specs/SPEC-008-immersive-mode.md).
