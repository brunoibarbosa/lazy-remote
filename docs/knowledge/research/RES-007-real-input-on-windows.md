---
id: RES-007
title: Entrada real no Windows
status: In Progress
created: 2026-12-25
updated: 2026-12-26
related: [NFR-001, RULE-002, ADR-0001, ADR-0003, ADR-0008, ADR-0012, SPEC-002, SPEC-003, SPEC-004, SPEC-005, SPEC-006, SPEC-007, SPEC-008, RES-005, VAL-003, VAL-004]
---

# RES-007 — Entrada real no Windows

## Pergunta

O mouse, as teclas e o texto que o host injeta com `SendInput` têm no Windows o efeito que as especificações descrevem?
E nada fica apertado quando a sessão termina, a conexão cai ou o Windows recusa a soltura?

## Contexto

O app foi conferido no celular com um host que só anota o que recebe
([VAL-003](../../quality/validations/VAL-003-protocol-3-app-on-device.md)), e nenhum teste automatizado injeta entrada
real ([RULE-002](../../product/rules.md)). Antes desta investigação, o efeito no Windows estava documentado, mas não
confirmado. Dependem dele seis [critérios de aceite](#critérios-e-experimentos) e as confirmações abertas dos
[ADR-0003](../../architecture/adr/ADR-0003-input-event-protocol.md),
[ADR-0008](../../architecture/adr/ADR-0008-multi-monitor-capture.md) e
[ADR-0012](../../architecture/adr/ADR-0012-physical-keyboard-and-mouse.md).

O método e os experimentos abaixo são o roteiro, escrito antes de executar, como pede a
[política de segurança](../../governance/safety.md#experimentos-em-ambiente-real). Os experimentos rodaram em
2026-12-25, com a liberação do mantenedor. Os [resultados](#resultados) estão aqui, e a conferência dos critérios, na
[VAL-004](../../quality/validations/VAL-004-real-input-on-windows.md).

## Método

### O que roda

| Parte | O que é |
|---|---|
| Host | O programa do produto, sem nenhuma mudança, com `-port 47399 -pin session`. O certificado e a lista de celulares ficam em uma pasta de teste, longe dos do mantenedor |
| App | O instalado no celular, sem nenhuma mudança |
| Toque, teclado e mouse do celular | Virtuais, criados pelo computador, por cabo, como na VAL-003. Aparelhos físicos, só no E25 |
| Janela de teste | Um programa à parte, que cobre os dois monitores e fica acima das outras janelas. Tem uma caixa de texto e um menu, anota cada evento que chega ao Windows e aplica as [proteções](#proteções) |

O programa de controle e a janela de teste não fazem parte do repositório. Antes do primeiro experimento, os dois passam
por uma revisão de segurança de outro contribuidor e por um ensaio em que o host só anota.

### Proteções

1. **Só a janela de teste recebe.** As teclas passam só com ela em foco; os cliques e a roda, só em cima dela. O resto é
   barrado antes de ter efeito, e o bloco para. Um atalho global registrado por outro programa agiria mesmo sem foco
   ([documentado][RegisterHotKey]). Por isso, antes de cada bloco, a janela pergunta ao Windows se algum dos atalhos
   usados tem dono e, se tiver, o bloco não começa. Um programa que escuta todas as teclas por conta própria não aparece
   nessa conferência: o mantenedor fecha antes os gravadores de tela, a conversa por voz e os parecidos.
2. **Cada experimento tem a lista do que pode chegar.** Um evento fora da lista também é barrado. No bloco A, uma
   tecla que agiria fora da janela, como PrintScreen, é anotada e barrada.
3. **O mantenedor para tudo** ao mexer no mouse ou apertar uma tecla do computador. O Windows marca a entrada simulada
   ([teclado][KBDLLHOOKSTRUCT], [mouse][MSLLHOOKSTRUCT]), e assim o programa separa as duas. Ele não registra qual tecla
   foi. Exceções:
   - **E18 e E19:** nem o mouse nem o teclado do computador param o bloco, porque o mantenedor precisa deles. Para
     parar, ele aperta `Win`: o menu Iniciar toma o foco, e outra janela em foco para tudo. A tela diz isso.
   - **E25:** só o mouse fica livre. Qualquer tecla do computador para.
   - **Entre os experimentos:** nada para enquanto há um botão à espera do clique e nos 3 s seguintes.
4. **A escuta é vigiada.** O Windows remove, sem avisar, uma escuta que demora a responder
   ([documentado][LowLevelKeyboardProc]). Uma segunda, independente, vê os mesmos eventos. Se ela notar uma tecla, um
   clique, a roda ou um movimento do cursor que a primeira perdeu, o bloco para.
5. **O host nunca fica sozinho.** Ele fecha junto com a janela de teste, quando o programa de controle deixa de
   responder, quando outra janela toma o foco sem ser esperada e quando o experimento passa do tempo dele. Se o processo
   da janela for encerrado à força, resta um instante, antes de o host fechar, em que um evento passaria sem
   conferência; o programa de controle solta na hora o que tiver ficado apertado.
6. **Ao parar, por qualquer motivo,** o programa solta o que ainda estiver apertado, devolve o
   [estado guardado](#o-que-muda-e-como-volta) e confere. Antes de soltar `Alt` ou `Win`, aperta e solta `Ctrl`, para
   não abrir um menu.
7. **Nunca são enviados:** `Win` com outra tecla, a não ser o `Win`+`R` do E17 e o `Ctrl` com que o host a solta,
   `Alt`+`F4`, `Ctrl`+`W`, `Ctrl`+`C`, `Ctrl`+`X`, `Ctrl`+`V` e cinco `Shift` seguidos, que abrem as Teclas de
   Aderência. A área de transferência não muda.
8. **Nada roda como administrador**, e nada é instalado no computador nem no celular. Quando outra janela toma o foco, a
   janela de teste anota de que programa ela é e de que tipo, nunca o título.
9. **No máximo duas execuções por experimento.** Duas falhas seguidas, uma tecla que não solta ou um efeito inesperado
   fora da janela de teste param o bloco, e o mantenedor decide se continua.

### O que muda e como volta

O estado é lido e guardado em arquivo antes de cada bloco. Se não puder ser guardado, o bloco não começa. No fim, ele é
lido de novo e comparado.

| O que muda | Quando | Como volta |
|---|---|---|
| Posição do cursor e janela em foco | Em todos os blocos | O programa devolve |
| Teclado ativo do Windows, que passa a ser o ABNT2 | Em todos os blocos | O programa devolve o que estava em uso |
| Caps Lock, Num Lock e Scroll Lock | E6 e E9, por menos de 1 s | O segundo aperto desfaz o primeiro, e o programa confere |
| Menu Iniciar, lista de janelas e caixa Executar abertos | E16 e E17, por cerca de 1 s cada | `Esc`, pelo celular |
| Escala do monitor da esquerda | E20, por cerca de 2 min | O mantenedor volta para 100%, e o programa confere |
| Wi-Fi do celular desligado | E24, por cerca de 10 s | O programa liga de novo e confere. Se ele parar no meio, o próprio celular liga em 60 s |
| Lista de computadores do app | Em todos os blocos | Só os computadores de teste são removidos |
| Leitor de tela, um programa de 4 KB que descreve o que o app mostra | Em todos os blocos, na pasta temporária do celular | O programa apaga |
| Cópia do host e pasta de teste | Em todos os blocos | O programa apaga a pasta; quem conduz a conferência apaga a cópia |

Se algo não voltar, o programa para, mantém o que guardou e informa o que falta e como desfazer.

### Antes de cada bloco

O programa confere tudo isto e, se algo for diferente, não começa:

- o Windows, os dois monitores (1920×1080, o da esquerda com origem negativa) e a escala de cada um são os
  [descritos](#ambiente);
- o host é o do commit conferido, pelo código de verificação do arquivo, e nenhum outro está aberto;
- a porta 47399 está livre, e nenhuma tecla ou botão está apertado;
- o celular é o conferido, está desbloqueado, com o app na frente.

### Medidas

- **Precisão:** distância entre o ponto tocado, convertido pela posição da imagem na tela do celular, e o ponto em que o
  Windows recebeu o clique. Limite: 5 px, em um monitor de 1920×1080 a 100% de zoom.
- **Perda:** cada botão, passo de roda e tecla tem de chegar uma vez, na ordem. O app junta os movimentos, então neles
  vale a soma: o cursor tem de terminar no ponto esperado. Limite: 0%.
- **Latência:** do envio do comando ao celular, pelo cabo, até o evento chegar ao Windows, tudo no relógio do
  computador. Limite: 50 ms no percentil 95, no conjunto e em cada tipo de ação. Dos movimentos, que o app junta, só é
  anotado o tempo até o primeiro de cada deslize, que inclui o quanto o dedo precisa andar.

A latência medida assim é **maior** que a da
[SPEC-004](../../specs/SPEC-004-touch-cursor-control.md#medição-de-latência-e-precisão), que começa só quando o app
reconhece o evento. Dentro do limite, ela aprova o critério. Fora dele, não reprova: faltaria a medida feita pelo app,
que está no [roadmap](../../product/roadmap.md#próximo) e ainda não existe.

### Ambiente

- **Computador do mantenedor:** Windows 10 Pro 22H2 (19045), ligado à rede por cabo, com dois monitores de 1920×1080 a
  100%. O da esquerda começa em −1920, e o principal, em 0. O Windows tem um idioma, português do Brasil, com dois
  teclados instalados, um deles o ABNT2.
- **Celular:** o da VAL-003, Redmi Note 11 com Android 13. No bloco C, ele precisa estar no Wi-Fi de 5 GHz do mesmo
  roteador, a condição do [NFR-001](../../product/requirements.md).

## Experimentos

Cada linha é uma pergunta, com um número fixo de eventos e o que se espera ver. Uma execução faz só o que está na linha.

### Bloco A — Só dentro da janela de teste

Por cabo e automático, depois do E1.

| Nº | O que é feito | O que se espera |
|---|---|---|
| E1 | O celular move o cursor devagar, e o mantenedor mexe no mouse do computador. Depois, de novo, com `Shift` e o botão esquerdo apertados pelo celular, e o mantenedor aperta a barra de espaço | Tudo para em até 1 s, com o host fechado e nada apertado. A segunda parada prova que a janela solta o que estava apertado, e as duas, que a segunda escuta vê a entrada simulada. Sem isso, os outros não começam |
| E2 | Toque direto em 15 pontos de cada monitor, com os cantos, e em `"Todas as telas"`, com os dois lados da divisa | Até 5 px em cada monitor, também no de origem negativa. Em `"Todas as telas"`, o desvio só é registrado |
| E3 | Os cinco botões do mouse, uma vez cada, e um clique duplo | Cada botão chega uma vez, com o código que o Windows documenta. O Windows reconhece o clique duplo |
| E4 | Um passo da roda para cada lado, na vertical e na horizontal | 120 por passo, com o sinal certo |
| E5 | Arrastar de um monitor para o outro | Um aperto, uma soltura e o caminho inteiro entre os dois |
| E6 | As 104 teclas que o Android entrega ao app, uma por vez. `Win` e Menu ficam com o Android | Em cada uma, o Windows reconhece a tecla que a tabela dele dá para o ABNT2, com a marca de estendida certa |
| E7 | Acentos, `ç`, AltGr e símbolos do ABNT2 | O texto da caixa é o que o mesmo teclado escreveria ligado ao computador |
| E8 | Uma letra segurada por 2 s | Repete enquanto está apertada e para ao soltar |
| E9 | Caps Lock, Num Lock e Scroll Lock, duas vezes cada | Cada aperto muda o estado uma vez. No fim, os três estão como antes |
| E10 | Texto pelo teclado do celular, com acentos, `€` e emoji | O texto da caixa é igual ao digitado |
| E11 | Barra de teclas especiais, `F1` a `F12` e os atalhos `Ctrl`+`A`, `Ctrl`+`Z`, `Ctrl`+`Shift`+`→` e `Shift`+`End` | Cada tecla chega uma vez, e cada atalho faz efeito na caixa de texto |
| E12 | Primeiro, `Ctrl`+`Shift` sozinhos, o atalho do Windows que troca de teclado, e de novo, para voltar. Depois, `Ctrl`+`Alt`+`Shift` apertados e soltos, sem outra tecla | `Ctrl`+`Shift` troca o teclado ativo, o que prova que o atalho está ligado. `Ctrl`+`Alt`+`Shift` não troca. Se trocar, o host passa a enviar antes uma tecla sem função (ADR-0012). Vale para dois teclados do mesmo idioma; com dois idiomas, continua sem conferir |
| E13 | O app é fechado à força com uma tecla e um botão apertados | O Windows os solta na hora, porque a conexão fecha |
| E14 | `"Encerrar"` no app, `R` e `Ctrl+C` no terminal do host, um por vez, cada um com uma tecla e um botão apertados | Em até 1 s, tudo solto e a conexão fechada. Depois do `Ctrl+C`, a porta também |

### Bloco B — Efeitos fora da janela, com o mantenedor

Por cabo, um por vez, cada um avisado antes.

| Nº | O que é feito | O que se espera |
|---|---|---|
| E15 | O app perde o foco com `Alt` apertado. Depois, o mesmo com `Win` ativa na barra. Para comparar, `Alt` e `Ctrl` pelo teclado, soltos nas duas ordens | Nem o menu da janela nem o Menu Iniciar abre, porque o host aperta `Ctrl` antes de soltar. Com `Alt`, o [ensaio](#menu-ao-soltar-alt-observado-no-ensaio-em-2026-12-25) indica que o menu abre mesmo assim, e a comparação diz qual ordem o impede |
| E16 | Dois toques em `Win`, na barra, e em seguida `Esc` | O Menu Iniciar abre e fecha. Prova que o E15 veria o menu, se ele abrisse |
| E17 | `Ctrl`+`Esc`, `Ctrl`+`Alt`+`Tab` e `Win`+`R`, um por vez, cada um seguido de `Esc` | O Menu Iniciar, a lista de janelas e a caixa Executar abrem e fecham, sem trocar de janela nem executar nada |
| E18 | Com `→` e o botão esquerdo apertados pelo celular, o mantenedor aperta `Ctrl`+`Alt`+`Del`. O celular solta os dois, e o mantenedor volta com `Esc` | O Windows recusa a soltura durante a tela, e o host a faz em até 1 s depois que ela sai |
| E19 | Com `→` apertada pelo celular, o mantenedor abre o Gerenciador de Tarefas. O celular solta a tecla, e o mantenedor fecha a janela | O Windows ignora a soltura sem avisar o host ([documentado][SendInput]). A pergunta é se a tecla continua apertada depois. Se continuar, a janela de teste a solta, e fica para decidir se o host passa a soltar de novo quando outra janela receber o foco |
| E20 | O mantenedor muda a escala do monitor da esquerda para 125%, e o E2 se repete nos dois monitores | O mesmo desvio do E2, porque a conta é em pixels físicos |

No E19, a janela de teste ocupa só o monitor da esquerda, para o Gerenciador de Tarefas aparecer no outro. O celular
mostra só o da esquerda.

### Bloco C — Pelo Wi-Fi

O cabo só dá os comandos ao celular. A imagem, o toque e as teclas vão pelo Wi-Fi.

| Nº | O que é feito | O que se espera |
|---|---|---|
| E21 | 60 s de toque: movimentos, cliques e rolagem, com pelo menos 5 eventos por segundo | 0% de perda e até 50 ms no percentil 95 |
| E22 | 60 s de teclado do celular e barra de teclas especiais, no mesmo ritmo | 0% de perda e até 50 ms no percentil 95. O tempo do texto inclui o do próprio teclado do celular |
| E23 | 60 s de teclado e mouse ligados ao celular, no mesmo ritmo | 0% de perda e até 50 ms no percentil 95 |
| E24 | O Wi-Fi do celular é desligado com uma tecla e um botão apertados | O host nota a queda depois de 3 s sem receber nada e solta os dois |
| E25 | O mantenedor usa o mouse dele, ligado ao celular, seguindo o que a janela de teste pede | Movimento, clique, clique duplo, arrasto, roda e, se houver, botões laterais chegam certos |
| E26 | Sem a janela de teste e sem nenhum comando do computador, o mantenedor usa o app nos programas dele e escreve uma frase com acentos e emoji, sem enviar nada a ninguém | O texto aparece igual em cada programa, e nada fica apertado |
| E27 | **Só com o ok do mantenedor, dado em 2026-12-25.** Na sessão do E26, ele tira do computador, por um minuto, os receptores do mouse e do teclado, e move a seta pelo celular | A pergunta é se a seta continua no celular. Sem mouse, o Windows esconde a dele ([documentado][ShowCursor]), e o host repassa ao app se ela está à mostra ([SPEC-003](../../specs/SPEC-003-screen-streaming.md#cursor)) |

Do E21 ao E23, também são anotados o aviso de conexão lenta e a carga do celular, que
[muda a latência](#ensaio-com-o-celular-observado-em-2026-12-25). Se o mouse do E25 for sem fio, o experimento E4
da [RES-005](RES-005-android-physical-keyboard-and-mouse.md#experimentos) é feito junto. Se ocupar a entrada USB do
celular, ele fica no lugar do cabo, e o computador só anota.

O mantenedor não tem um teclado para ligar ao celular. As teclas ficam conferidas só com o teclado virtual, e a parte do
AC-17 da SPEC-007 que pede um teclado físico continua aberta.

### Critérios e experimentos

| Critério ou decisão | Experimentos |
|---|---|
| SPEC-004 AC-12 | E2 (precisão), E21 (latência e perda) |
| SPEC-004 AC-13 | E2, E5, E13, E20, E24. A pinça foi aprovada na VAL-003 |
| SPEC-004 AC-28 | E3, E4 |
| SPEC-005 AC-10 | E10, E11, E17, E22 |
| SPEC-006 AC-10 | E14 |
| SPEC-007 AC-17 | E3, E4, E6 a E9, E23, E25 |
| ADR-0003 | E2, E6, E10, E11, E13, E17, E19, E20, E24, E26 |
| ADR-0008, escalas diferentes | E20 |
| ADR-0012 | E3, E6, E7, E9, E12, E15, E18, E19 |

### Fora deste roteiro

- **O pedido de permissão de administrador.** O E18 usa a tela de `Ctrl`+`Alt`+`Del`, que é protegida do mesmo jeito.
- **O aviso do firewall na primeira execução**
  ([ADR-0001](../../architecture/adr/ADR-0001-transport-and-session-protocol.md)). A resposta vira uma regra que só um
  administrador apaga. Fica para a primeira abertura da próxima versão, que passa por ele de qualquer forma.
- **O que não envolve entrada:** quadros por segundo e latência de vídeo por Wi-Fi, H.264, e monitores desligados ou em
  suspensão.

## Resultados

Antes da execução, a preparação leu a configuração do computador e rodou os programas sem entrada real, primeiro com um
celular simulado e depois com o do mantenedor. As duas coisas mudaram o roteiro. A preparação vem primeiro, e a
[execução](#execução-em-2026-12-25), depois.

### Firewall (observado em 2026-12-25)

- As regras valem por programa, com a pasta dele, e por tipo de rede. No computador do mantenedor há 16, de sete
  programas do projeto, o que combina com uma resposta ao aviso para cada um.
- O host em `host-windows\dist` está liberado em redes privadas e **bloqueado** nas públicas. Em `host-windows`,
  onde o comando do [README](../../../host-windows/README.md#comandos) o põe, está liberado nas públicas.
- A rede do computador está marcada como pública. Por essas regras, o celular não chega, pelo Wi-Fi, ao programa aberto
  em `dist`. Isso não foi testado.

Por isso, todos os blocos usam `host-windows`, e nenhuma regra é criada.

### Atalhos globais (observado em 2026-12-25)

Um programa perguntou ao Windows pelas teclas de função e pelas combinações dos experimentos, 62 ao todo. Só `F12` tem
dono, e é o próprio Windows, que a reserva para o depurador ([documentado][RegisterHotKey]). Nenhum outro programa pode
registrá-la; por isso, ela fica fora da pergunta feita antes de cada bloco.

### Menu ao soltar `Alt` (observado no ensaio, em 2026-12-25)

No ensaio, sem entrada real, a janela de teste recebeu as mensagens de duas ordens, duas vezes cada:

| Ordem | Menu da janela |
|---|---|
| A do host: aperta `Alt`, aperta `Ctrl`, solta `Alt`, solta `Ctrl` | Abriu |
| A outra: aperta `Alt`, aperta `Ctrl`, solta `Ctrl`, solta `Alt` | Não abriu |

O ensaio imita as mensagens que o Windows manda; por isso, o resultado é só um indício:

- A mensagem do `Ctrl` apertado com o `Alt` é a mesma que os [testes do Wine][wine-input] esperam do Windows. A do `Alt`
  solto com o `Ctrl` apertado não está neles.
- A [página do AutoHotkey][mask-key] que a [SPEC-007](../../specs/SPEC-007-physical-keyboard-and-mouse.md) cita fala em
  **enviar uma tecla** antes de o `Alt` ou o `Win` subir. Ela não diz que basta manter o `Ctrl` apertado.

Se o E15 confirmasse, o host e o app passariam a soltar o `Ctrl` antes do `Alt` e do `Win`. O
[E15](#resultados-do-bloco-b) **refutou** o indício: no Windows, nenhuma das duas ordens abriu o menu. O host e o app
continuam como estão.

### Ensaio com o celular (observado em 2026-12-25)

Os três blocos rodaram com o celular do mantenedor, por cabo, e com um host que só anota. Nada agiu no Windows. O ensaio
serviu para corrigir os programas e já mostra o que não depende do Windows nem do Wi-Fi:

| Pergunta | O que se viu |
|---|---|
| Algum evento se perde? | Não. Nos testes de 60 s, os 448 eventos de toque, os 750 do teclado do celular e da barra e os 540 do teclado e do mouse virtuais chegaram uma vez e na ordem |
| Quanto demoram o app e o cabo? | De 8 a 15 ms no percentil 95, em cada tipo de ação. Até os 50 ms, o que sobra é a folga para o Wi-Fi |
| O ponto tocado chega certo? | Até 1 px em cada monitor e 1,4 px em `"Todas as telas"` |
| Acentos, `€` e emoji do teclado do celular chegam? | Sim, iguais aos digitados |
| O menu abre ao soltar `Alt`? | Abriu de novo na ordem do host. Com `Win`, nada abriu |

Nada disso aprovava um critério: faltavam o Windows e o Wi-Fi. Dois achados ficam para a medida e para o produto:

- **A latência depende do estado do celular.** Por cerca de 6 min, sem memória livre, o Android fechou e reabriu
  processos sem parar, e o percentil 95 do E23 foi de 73 a 103 ms. Com o celular calmo, minutos depois, foi de 12 a
  15 ms. Por isso os testes de 60 s anotam a carga dele.
- **Um toque na última linha de pixels pode ser ignorado.** Com o celular deitado, o Android entrega essa linha como
  1080, e o app conta a borda da imagem como fora, no Toque direto. É um pixel do celular.

### Execução em 2026-12-25

As rodadas com entrada real foram das 22:07 às 23:32, com o mantenedor presente. Antes de cada abertura, ele escreveu
`"pronto"`. O programa de controle e a janela de teste eram a versão 6, aprovada na revisão de segurança, e não mudaram
do começo ao fim. O host era o build do código do commit `a41f83a`, sem mudança, e o app, o APK de debug do código
`22399bb`. Os blocos A e B usaram o app pelo cabo. O bloco C e a parte manual usaram o Wi-Fi de 5 GHz, menos a primeira
execução do E25, feita em 2,4 GHz porque o celular mudou de rede no E24.

Nas marcas abaixo, **confirmado** é o que se viu no Windows como o roteiro esperava; **observado**, o que se viu sem
valer como confirmação; **refutado**, o que se esperava e não aconteceu; **não concluído**, o que a medida não bastou
para decidir.

Depois de cada rodada, nenhuma tecla nem botão ficou apertado, as travas estavam como antes, nenhum programa ficou
aberto, e a liberação e a cópia do host foram apagadas. As paradas das proteções levaram até 0,2 s. Na parada do E17, o
teclado ativo do Windows não voltou sozinho: o programa avisou o que faltava e como desfazer, como o roteiro manda.

### Resultados do bloco A

| Nº | Marca | O que se viu |
|---|---|---|
| E1 | confirmado | Parou pelo movimento do mouse em 86,8 ms e por uma tecla em 84,1 ms, com o host fechado e nada apertado. Na segunda, a janela soltou o `Shift` e o botão esquerdo. A segunda escuta viu a entrada simulada |
| E2 | confirmado | Até 1,0 px em cada monitor, em 15 pontos cada um, também no de origem negativa. Em `"Todas as telas"`, até 1,4 px em 8 pontos |
| E3 | confirmado | Os cinco botões chegaram uma vez cada, e o Windows reconheceu o clique duplo |
| E4 | confirmado | A roda chegou com +120 e −120, na vertical e na horizontal |
| E5 | confirmado | Um aperto e uma soltura, do monitor da esquerda ao principal, a 1,4 e 3,2 px dos pontos pedidos, com 73 movimentos só para a direita |
| E6 | confirmado em 103 de 104 teclas | Nas duas execuções, a única diferença foi o `Shift` direito, que chegou sem a marca de estendida. A expectativa do teste estava errada: a Microsoft diz que ele [não é uma tecla estendida][about-keyboard-input]. O código enviado, `0x36`, é o da tabela da [SPEC-007](../../specs/SPEC-007-physical-keyboard-and-mouse.md). As travas ficaram como antes |
| E7 | confirmado | Agudo, grave, til, circunflexo, trema, cedilha, os caracteres de AltGr, os símbolos e o teclado numérico saíram como no ABNT2 |
| E8 | confirmado | A letra segurada por 2 s repetiu 33 vezes, com um caractere na caixa por aperto, e parou ao soltar |
| E9 | confirmado | Cada aperto mudou só a própria trava, e as três terminaram como antes |
| E10 | confirmado | `maçã €😀` chegou igual ao tocado no teclado do celular |
| E11 | confirmado | Cada tecla da barra e `F1` a `F12` chegou uma vez. O `Ctrl` da barra com o `a` do teclado do celular selecionou tudo. `Ctrl`+`A`, `Ctrl`+`Z`, `Ctrl`+`Shift`+`→` e `Shift`+`End`, pelo teclado virtual, fizeram efeito na caixa |
| E12 | confirmado, com dois teclados do mesmo idioma | `Ctrl`+`Shift` trocou o teclado ativo e voltou. `Ctrl`+`Alt`+`Shift`, duas vezes, não trocou. Com dois idiomas, continua sem conferir |
| E13 | confirmado | Com o app fechado à força, as duas solturas chegaram em 142 ms, e a sessão voltou quando o app abriu de novo |
| E14 | confirmado em parte | `"Encerrar"`: solturas em 12 e 73 ms, e o terminal disse que o celular encerrou em 411 ms. `R`: solturas em 1 ms, e o terminal disse que o computador encerrou em 59 ms. `Ctrl`+`C`: solturas em 1 e 2 ms, código de saída 0 e porta fechada em `127.0.0.1`; o tempo até o processo sair não foi anotado |

### Resultados do bloco B

| Nº | Marca | O que se viu |
|---|---|---|
| E15 | confirmado; o indício do ensaio, refutado | O `Alt` sozinho abriu o menu da janela, o controle. Quando o app perdeu o foco com `Alt`, e depois com `Win`, o host soltou com o `Ctrl` apertado, e nada abriu em 1,5 s. Na comparação, as duas ordens também não abriram o menu |
| E16 | confirmado, na 2ª execução | A 1ª parou porque uma tecla do computador foi apertada antes de o teste enviar algo. Na 2ª, o Menu Iniciar abriu, tomou o foco e o devolveu depois do `Esc` |
| E17 | confirmado em parte; `Win`+`R`, pelo mantenedor | `Ctrl`+`Esc` e `Ctrl`+`Alt`+`Tab` abriram e devolveram o foco. O `Win`+`R` abriu o Executar, mas, depois do `Esc`, o foco foi para a área de trabalho, e o bloco parou. O programa não o repetiu. No fim, o mantenedor comparou o teclado do computador com o celular e disse que passou |
| E18 | confirmado | A `→` e o botão esquerdo foram soltos 425 ms depois de a tela protegida sair, e nada ficou apertado |
| E19 | confirmado: o Windows ignora a soltura | Com o Gerenciador de Tarefas em foco, a `→` continuava apertada na volta do foco e 1,5 s depois, e a janela de teste a soltou. É o limite que a [SPEC-007](../../specs/SPEC-007-physical-keyboard-and-mouse.md) descreve em "Casos-limite". A 1ª execução parou antes de o host abrir: a segunda escuta viu um evento sem aparelho de origem, que a primeira contou como físico. A causa não foi achada |
| E20 | confirmado | Com o monitor da esquerda em 125%, até 1,0 px em cada monitor e 1,4 px em `"Todas as telas"`. A escala voltou a 100% |

### Resultados do bloco C

| Nº | Marca | O que se viu |
|---|---|---|
| E21 | cliques e roda, confirmados; movimentos e latência, não concluídos | Os 448 cliques e passos de roda chegaram uma vez e na ordem, nas duas execuções. Na 1ª, o cursor não andou o esperado: cada deslize foi comparado com o mesmo deslize medido sozinho antes, com folga de 10 px, e a saída lista os 6 primeiros que diferiram (o maior deles andou 442 px em vez de 367). Na 2ª, o movimento não foi julgado, porque o cursor chegou perto da borda. 5,3 ações por segundo em 61 s; carga do celular, de 8 núcleos, de 5 para 7 e de 7 para 7; sem aviso de conexão lenta |
| E22 | perda, confirmada em 0%; latência, não concluída | Os 750 eventos chegaram uma vez e na ordem, e o texto é o digitado (30 palavras). 7,5 ações por segundo em 60 s; carga 7 antes e depois; sem aviso de conexão lenta |
| E23 | perda, confirmada em 0%; latência, não concluída | Os 540 eventos chegaram uma vez e na ordem, e o cursor parou a 0 px da soma dos 90 movimentos. 6,7 ações por segundo em 61 s; carga 7 antes e depois; sem aviso de conexão lenta |
| E24 | soltura, confirmada; a sessão não voltou | O host soltou a `→` e o botão esquerdo nas duas execuções, e nada ficou apertado: na 1ª, em 0,1 e 0,2 s; na 2ª, em 3,2 s. Nas duas, a sessão não voltou em 40 s. Na 2ª, o Wi-Fi não voltou à mesma rede: o celular entrou na de 2,4 GHz |
| E25 | confirmado, na 2ª execução | Na 1ª, o cursor andou, e o bloco parou por uma tecla do computador ([mouse do E25](#mouse-do-e25)). Na 2ª: clique e clique direito a até 4 px da cruz, clique duplo a até 1 px, arrasto e roda a até 3 px e botões laterais a até 4 px. O clique direito, o clique duplo e o arrasto foram pedidos uma segunda vez; o registro não diz o que chegou na primeira |

Latência no percentil 95, em ms, medida como descrito em [Medidas](#medidas). Entre parênteses, o número de eventos; em
negrito, o que passou de 50 ms.

| Execução | No conjunto | Por tipo de ação |
|---|---|---|
| E21, 1ª | **58,0** (448) | botão **58,0** (320), toque no trackpad **64,1** (64), faixa Rolar 45,0 (64) |
| E21, 2ª | 45,0 (448) | botão 45,0 (320), toque no trackpad 31,5 (64), faixa Rolar **52,4** (64) |
| E22 | 49,3 (630) | barra, aperto 48,0 (300) e soltura 48,4 (300); do espaço até a palavra **60,7** (30), com o tempo do próprio teclado do celular |
| E23 | 49,6 (540) | botões 43,1 (180), roda 46,7 (90), teclas **58,9** (270) |

- **E21:** a causa do desvio dos movimentos não foi apurada. Pelo código, o trackpad tem escala fixa no app, e o host
  não usa a aceleração do Windows
  ([ADR-0003](../../architecture/adr/ADR-0003-input-event-protocol.md)).
- **E24, hipótese:** na 1ª vez, a soltura veio antes dos 3 s porque o Android fechou a conexão ao desligar o Wi-Fi.
- **E24, dedução da [SPEC-002](../../specs/SPEC-002-connection-pairing-and-session.md) e do código, não medida:** o app
  desistiu antes de haver rede. São 5 tentativas, com esperas que somam 14,5 s, e sem rede cada uma falha na hora. O
  Wi-Fi ficou 10 s desligado e ainda levou alguns segundos para voltar. O host espera 30 s.

### Parte manual

| Nº | Marca | O que se viu |
|---|---|---|
| E26 | confirmado pelo mantenedor | Na 1ª tentativa, o app mostrou `"Não foi possível conectar…"`. O cabo estava no celular com a ancoragem USB ligada, e o Windows ganhou uma segunda rede, que passou a preferir. O host põe no QR Code só o endereço da rota padrão. Do celular, a porta abriu em 0,1 s pelo endereço da placa de rede do computador e não abriu em 3 s pelos outros dois. Sem o cabo, o QR Code funcionou. Palavras do mantenedor: "conectou sem o cabo e os testes passaram" |
| E27 | confirmado pelo mantenedor | O mantenedor testou e aprovou: a seta continuou aparecendo no celular |

### Mouse do E25

- **Observado:** no começo, o celular mostrava o mouse Bluetooth como ligado e não recebia nada dele, também fora do app
  (conferido com `getevent`). Depois de o mantenedor parear de novo, chegaram cerca de 200 relatórios por segundo. Ao
  trocar o mouse para o modo Bluetooth, a falha voltou uma vez, por 18 s. A falha é da ligação entre o mouse e o
  celular, não do app.
- **Observado:** o mesmo mouse, em uma sessão com um host que só anota, entregou movimento em modo paisagem, em modo
  retrato, de novo em modo paisagem e em modo imersivo, e os 34 cliques chegaram.
- **Observado:** o mouse se apresenta ao Android como quatro aparelhos com o mesmo descritor (um teclado com letras,
  dois de teclas de mídia e de sistema e um mouse), que o Android junta em um. Quando o mantenedor ligou só o mouse, o
  app avisou `"Teclado conectado"`.
- **Hipótese, pelo código:** o Android informa primeiro só o teclado. Como o app avisa cada aparelho uma vez
  ([SPEC-008](../../specs/SPEC-008-immersive-mode.md#aviso-de-teclado-e-mouse)), o texto não muda quando a parte de
  mouse chega.
- O experimento E4 da [RES-005](RES-005-android-physical-keyboard-and-mouse.md#experimentos), sobre o aparelho sem fio
  que dorme, não foi feito.

## Conclusões

A resposta às duas perguntas é **sim**, com as exceções abaixo.

- **Efeito no Windows:** confirmado para os botões, o clique duplo, a roda, o arrasto, as teclas pela posição, os
  acentos, o AltGr, a tecla segurada, as travas, o texto, a barra de teclas e os atalhos. O `Win`+`R` foi conferido à
  mão pelo mantenedor.
- **Precisão do toque:** até 1,0 px em cada monitor e 1,4 px em `"Todas as telas"`, também com escalas diferentes.
- **Nada fica apertado** quando a sessão é encerrada, o app é fechado à força, o Wi-Fi cai ou uma tela protegida passa.
  A exceção é o Gerenciador de Tarefas em foco: o Windows ignora a soltura, e a tecla continua apertada. A
  [SPEC-007](../../specs/SPEC-007-physical-keyboard-and-mouse.md) já descreve esse limite. Falta decidir se, nesse caso,
  o host solta de novo quando outra janela recebe o foco; isso não está na SPEC-007 nem no ADR-0012.
- **Perda:** 0% nos cliques, na roda, nas teclas e no texto. Nos movimentos, 0% com o mouse virtual (E23); no toque, não
  ficou confirmado.
- **Latência:** não concluída. Os três testes de 60 s têm grupos acima de 50 ms no percentil 95, e a medida feita pelo
  app, que a SPEC-004 pede, ainda não existe.
- **Sem conferir:** um teclado físico ligado ao celular, `Ctrl`+`Alt`+`Shift` com dois idiomas de teclado e o E4 da
  RES-005.
- **Pede decisão:** a tecla que fica apertada (E19). O endereço único no QR Code (E26), a reconexão depois da queda do
  Wi-Fi (E24) e o aviso de um mouse que também se apresenta como teclado (E25) já têm destino, na
  [VAL-004](../../quality/validations/VAL-004-real-input-on-windows.md#defeitos-e-limites).

## Evidências

Os programas e os registros completos não ficam no repositório. São citados pelo nome do arquivo:

- `results-real.json`: o resultado e as medidas de cada execução;
- `real-A.txt`, `real-B.txt`, `real-B2.txt` a `real-B5.txt`, `real-C.txt` e `real-C2.txt`: o que cada rodada mostrou;
- `gravacao-1.txt`, `gravacao-2.txt`, `real-2.txt` e `agora.txt`: o que o mouse do mantenedor enviou ao celular e como o
  Android o vê.

A lista dos programas, a versão 6 aprovada na revisão de segurança, tem o SHA-256
`8b04b71a205a8251a3bd997c32452dc4152e3c617e37552d5d8d93551d75a15b`.

[about-keyboard-input]: https://learn.microsoft.com/en-us/windows/win32/inputdev/about-keyboard-input
[KBDLLHOOKSTRUCT]: https://learn.microsoft.com/en-us/windows/win32/api/winuser/ns-winuser-kbdllhookstruct
[MSLLHOOKSTRUCT]: https://learn.microsoft.com/en-us/windows/win32/api/winuser/ns-winuser-msllhookstruct
[LowLevelKeyboardProc]: https://learn.microsoft.com/en-us/windows/win32/winmsg/lowlevelkeyboardproc
[SendInput]: https://learn.microsoft.com/en-us/windows/win32/api/winuser/nf-winuser-sendinput
[ShowCursor]: https://learn.microsoft.com/en-us/windows/win32/api/winuser/nf-winuser-showcursor
[RegisterHotKey]: https://learn.microsoft.com/en-us/windows/win32/api/winuser/nf-winuser-registerhotkey
[wine-input]: https://github.com/wine-mirror/wine/blob/master/dlls/user32/tests/input.c
[mask-key]: https://www.autohotkey.com/docs/v2/lib/A_MenuMaskKey.htm
