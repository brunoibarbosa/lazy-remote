---
id: VAL-005
title: App do protocolo 4 conferido no aparelho
type: real-environment
created: 2026-12-26
updated: 2026-12-27
related: [SPEC-001, SPEC-002, SPEC-003, SPEC-004, SPEC-005, SPEC-006, SPEC-007, SPEC-008, SPEC-009, SPEC-010, SPEC-011, SPEC-012, RES-005, RES-008, RES-009, VAL-003, VAL-004]
---

# VAL-005 — App do protocolo 4 conferido no aparelho

## Objetivo

Conferir no celular do mantenedor os computadores conhecidos e a procura na rede
([SPEC-012](../../specs/SPEC-012-known-computers.md)), o que essa mudança toca nas outras especificações e o leitor de
QR Code novo ([RES-009](../../knowledge/research/RES-009-open-source-qr-reader.md)). Também repetir, no app novo, parte
da [VAL-003](VAL-003-protocol-3-app-on-device.md) e conferir o aviso de um mouse que se apresenta como teclado, defeito
achado na [VAL-004](VAL-004-real-input-on-windows.md). Uma parte usou o computador de verdade, sem entrada enviada por
programa.

## Ambiente

- **Celular:** o da [VAL-003](VAL-003-protocol-3-app-on-device.md), um Redmi Note 11 com Android 13 e HyperOS.
- **Computador:** o da [VAL-004](VAL-004-real-input-on-windows.md), ligado à rede por cabo. O celular, pelo Wi-Fi.
- **Host de teste:** o servidor do produto sobre um desktop simulado, que só anota a entrada que recebe. A conexão foi
  pelo cabo USB (`adb reverse`) na maior parte e pelo Wi-Fi nas verificações N2 a N6.
- **Host do produto:** na parte com o computador de verdade, o build do código do commit `dc109db`. Na última leitura do
  QR Code, o do `7fa40e6`, com o desenho corrigido. Os dois pediam o PIN a cada sessão.
- **App:** APK de debug do código `dc109db`, com o protocolo 4. A medida do leitor, a atualização, o computador de
  verdade, o ponto de acesso e o mouse usaram um APK do mesmo código com linhas de registro a mais: o tempo de cada
  quadro do leitor e a rede que o Android informa. A segunda medida do leitor usou outro, que também guarda quadros da
  câmera e troca o modo de luz. A conferência final do leitor usou o APK de debug do `7fa40e6`, com a luz corrigida.
- **Toque, teclado e mouse:** nas verificações automáticas, virtuais, como na VAL-003. Com o computador de verdade, a
  mão do mantenedor. Na parte do mouse, o dele, por Bluetooth.
- **Rede nas verificações automáticas:** sem VPN, com o ponto de acesso do celular e a internet dele pelo cabo
  desligados.
- **Liberação do gate:** o mantenedor fez as partes manuais e escreveu `"pronto"` antes de cada uma, em 2026-12-26.

## Procedimento

1. Com o app anterior, o leitor dele foi medido uma vez, para a comparação, e o app foi pareado com um computador de
   teste, com `-pin once`.
2. Com o app novo, o leitor foi medido com o mantenedor segurando o celular diante de uma janela do `conhost` com o
   QR Code. O computador de teste pareado antes foi tocado na lista.
3. Com o computador de verdade: pareamento pelo QR Code pela rede do cabo USB que compartilha a internet do celular e,
   com essa internet desligada, conexão pela lista. Cada sessão terminou com `Ctrl`+`C` no computador.
4. O ponto de acesso do celular foi ligado sem e com Wi-Fi, para anotar o que o Android informa ao app.
5. Um programa, no computador, toca na tela, lê o que o leitor de tela leria, usa as ações dele e compara com o que o
   host de teste recebeu. São 54 verificações: 18 novas, sobre os computadores conhecidos (N1 a N18, com a do registro
   em N15), uma sobre a lista no fim (Z1) e 35 trazidas da VAL-003 (toque, barras, modo imersivo, teclado, mouse, vídeo,
   sessão e telas). A que falha roda de novo.
6. Com o host de teste, foi medido o tempo até o celular mostrar o fim, nos três jeitos de encerrar, três vezes cada.
7. Com uma sessão aberta no host de teste, o mantenedor ligou o mouse dele ao celular. O programa anotou os avisos e
   abriu o teclado do celular.
8. O leitor foi medido de novo, para achar por que falhou no passo 2: o celular guardou quadros da câmera com cinco
   modos de luz e dois desenhos do código, e o mantenedor repetiu as leituras com o melhor modo. Os quadros foram
   apagados.
9. Com o app e o host já corrigidos, um programa abriu o leitor e conferiu a luz que o app pede à câmera, ao abrir e na
   volta do segundo plano. Depois o mantenedor leu o QR Code do host do produto, digitou o PIN, abriu a sessão e a
   encerrou pelo celular.
10. No uso do app, o mantenedor conferiu o nome do computador dele na lista, a lista sem computadores e o TalkBack com a
    situação mudando. Ele confirmou os três em 2026-12-27.

Os programas da conferência não fazem parte do repositório.

## Resultados

Das 54 verificações, 47 passaram de primeira. Seis falharam por erro da própria verificação e passaram depois de
corrigidas (N1, N8, N11, N14, N17 e N18). A S1 continua falhando, também por uma suposição dela. Nenhuma dessas falhas
veio do app ([detalhe](#verificações-automáticas)). O leitor de QR Code, medido à parte, tinha
[dois defeitos](#leitor-de-qr-code).

Na tabela, **aprovado** quer dizer que o aparelho mostrou o que o critério pede. **Parcial**, que mostrou uma parte; a
observação diz o que viu e, quando é o caso, o que ficou de fora.

| Critério | Resultado | Observação |
|---|---|---|
| SPEC-012 AC-6 | parcial | Um desconhecido no endereço de um conhecido não recebe nada, e o PIN fica preso a quem respondeu (N7, N8). Dois desconhecidos no primeiro pareamento não foram conferidos no aparelho |
| SPEC-012 AC-7 | parcial | O computador guardado pela versão anterior continuou na lista depois da atualização, e o toque nele abriu a sessão sem PIN. Juntar entradas repetidas não foi conferido no aparelho |
| SPEC-012 AC-9 | aprovado | O nome que o host de teste manda aparece na lista e nas telas (N1), e o que o Windows dá ao computador do mantenedor, na lista |
| SPEC-012 AC-10 | parcial | Sem nome, a lista e as outras telas mostram o endereço (N13). Caracteres invisíveis e nomes iguais não foram conferidos no aparelho |
| SPEC-012 AC-11 | aprovado | O nome na lista, no PIN, em `"Conectando"`, no fim, em `"Esquecer … ?"`, em `"Opções de …"` e no aviso (N1, N7, N14, N17). Sem nome, o endereço (N13) |
| SPEC-012 AC-13 | aprovado | Host de teste: sem o túnel do cabo, achado pela rede, sem aviso nem PIN, e depois pelo endereço aprendido (N4). Computador de verdade: sem a internet pelo cabo, achado no outro endereço e conectado em 0,6 s, pedindo só o PIN |
| SPEC-012 AC-14 | parcial | A mensagem de um endereço sem ninguém veio em 2,6 s; a de um conhecido que não responde, em 6,1 s; a de um endereço que recusa na hora, em 2,9 s, não antes de 2 s. `"Cancelar"` volta à tela certa (N11). Os prazos da autenticação e da volta não foram medidos |
| SPEC-012 AC-15 e SPEC-002 AC-9 | parcial | `"Computador diferente do esperado"`, com o endereço e o nome esperado; `"Cancelar"` não muda nada; `"Esquecer e parear de novo"` pede confirmação; o outro computador não recebe nada (N7). O caso em que quem responde é outro conhecido não foi conferido |
| SPEC-012 AC-17 | parcial | Com o endereço digitado, um desconhecido faz o primeiro pareamento (N1) e, no endereço de um conhecido, vem o aviso (N8). Os outros casos não foram conferidos |
| SPEC-012 AC-18 | parcial | Com `-pin once`, entra sem PIN pela linha e por `"Conectar de novo"` (N9). Com `-pin session`, `"Conectar de novo"` abre o PIN, com o nome (N10) |
| SPEC-012 AC-19 | parcial | `"Procurando…"` por uns 2 s e `"Disponível"`. `"Fora da rede"` 8,0 s depois de o computador parar de responder e 9,6 s depois de desligado; de volta a `"Disponível"` em 0,6 s e em 4,8 s (N2). Sem rede local na lista, não foi conferido |
| SPEC-012 AC-20 | parcial | `"visto hoje às …"`, com a hora do celular (N2). `"visto ontem"` e as datas não foram conferidos |
| SPEC-012 AC-21 | parcial | `"Não respondeu"` com o cartão de erro, que some ao sair da lista e voltar (S2) |
| SPEC-012 AC-23 | aprovado | Nome, situação, `"Conectar"` (menos em `"Fora da rede"`) e os três pontos, com `"Esquecer computador"` e a confirmação; tocar na linha conecta (N1, N2, N13). O mantenedor conferiu a lista sem computadores |
| SPEC-012 AC-24 | aprovado | O nome e a situação da linha chegam a um leitor de tela; com a letra em 2, `"Conectar"` passa para baixo (N14). O mantenedor conferiu o TalkBack com a situação mudando sozinha |
| SPEC-012 AC-30 | parcial | Uma rodada de perguntas a cada 5,0 s com a lista à vista; nenhuma em `"Digitar endereço"`, no leitor de QR Code, nas configurações, em segundo plano e na sessão; na volta à lista, na hora (N3). Os tempos dentro de uma tentativa e a pergunta na volta da rede não foram medidos |
| SPEC-012 AC-31 | parcial | Fora de uma tentativa, só pergunta com a lista à vista e o app em primeiro plano (N3). Sem rede local e sem computador conhecido, não foi conferido |
| SPEC-012 AC-35 | parcial | Conectou pelo Wi-Fi e pelo cabo USB que compartilha a internet (N4, computador de verdade). Com o Wi-Fi desligado na sessão, mostrou `"Conexão perdida. Esperando a rede voltar…"`, sem tentativas, e a sessão voltou 6,2 s depois de ele ser ligado (N6). O Wi-Fi sem internet não foi conferido com o app |
| SPEC-012 AC-36 | parcial | Com o ponto de acesso do celular ligado, o app considera que há rede local, com e sem Wi-Fi ([RES-008](../../knowledge/research/RES-008-finding-the-computer-on-the-local-network.md#no-aparelho-confirmado-em-2026-12-26-só-nesse-celular)). Procurar e conectar por ele e a VPN não foram conferidos |
| SPEC-012 AC-38 | parcial | Com um desconhecido, a tela de PIN diz `"Primeira conexão com este computador."`; com um conhecido, não (N1, N7, N8, N10). O que a tela presa aceita não foi conferido |
| SPEC-012 AC-40 | aprovado | `"Parear mesmo assim"` não apaga nada: sair não guarda nem apaga, o antigo mantém o endereço até a sessão nova, e os dois ficam na lista (N8) |
| SPEC-002, SPEC-011 e SPEC-012, segurança do registro | aprovado | O registro do app, lido nas três partes das verificações, não tem endereço, nome de computador, PIN usado nem texto com cara de token ou de impressão digital (N15; a última leitura, de 2020 linhas) |
| SPEC-002 AC-5 | parcial | Depois de 5 PINs errados, a espera com a contagem a partir de 297 s e `"Conectar"` desligado (N16). O fim do bloqueio e outro IP não foram conferidos |
| SPEC-002 AC-11 | parcial | Tentativas numeradas de 1 a 5 e `"Conexão perdida"` em 25,1 s, e em 25,5 s no modo imersivo (N18). O que se descarta na queda não foi conferido no aparelho |
| SPEC-002 AC-18 | parcial | O Voltar em cada tela nova (N12) e no PIN de `"Conectar de novo"` (N10). O PIN depois do QR Code e o do fim de uma reconexão não foram repetidos; o primeiro está na VAL-003, com o leitor anterior |
| SPEC-002 AC-20 | aprovado | A mensagem aparece sob o computador escolhido ou o campo do endereço e some ao sair da lista ou digitar outro endereço (N11, S2, S3) |
| SPEC-002 AC-26 | parcial | Nenhuma linha `TransportRuntime`, a do envio ao Google, no registro (com o leitor anterior, 136). A leitura sem internet não foi conferida |
| SPEC-002 AC-31 | aprovado | Tirado o túnel do cabo no meio da sessão, a mesma sessão voltou pela rede em 1,0 s, sem PIN (N5) |
| SPEC-002, Estados (tela recriada) | parcial | A pergunta de encerrar e o aviso continuam depois de girar o celular e mudar o tema e a letra; `"Conectando"`, depois de mudar a letra, com a mesma conexão (N17) |
| SPEC-006 AC-10 | aprovado | Com a VAL-004, como explicado abaixo |
| SPEC-008 AC-5, AC-11 | aprovado | O modo imersivo continua durante as tentativas, e o primeiro Voltar sai dele (N18; de novo em I3 e I5) |
| SPEC-008 AC-20 | parcial | Ligado com a sessão aberta, o mouse do mantenedor, que o Android apresenta como teclado, gerou um aviso só, `"Mouse conectado"`. O teclado do celular abre com ele ligado. Outros nomes de aparelho não foram conferidos no aparelho |
| SPEC-009 AC-27 | aprovado | Sem rede local, `"Esperando a rede voltar…"`, sem tentativa (N6). Com ela, a tentativa numerada (N18) |
| SPEC-011 AC-15 | aprovado | Sem PIN depois de fechar o app à força (N9) e de reiniciar o host de teste (na atualização). O reinício do celular está na VAL-003 |
| SPEC-011 AC-18 | parcial | Com o computador em outro endereço, a lista conecta sem PIN e sem aviso (N4). `"Conectar de novo"` nesse caso e a lista de celulares do computador não foram conferidos |

**Leitor de QR Code.** Na primeira medida, à distância normal, o leitor novo leu 20 de 20 vezes, em no máximo 1,4 s, e o
tempo por quadro ficou abaixo de 100 ms no p95. Inclinado e com letra que deixa falha entre as linhas, não atendeu o
roteiro da [RES-009](../../knowledge/research/RES-009-open-source-qr-reader.md#experimentos) ([defeitos](#leitor-de-qr-code)).
Na segunda, com a luz medida no meio da imagem, um ponto a menos, e o código desenhado sem falhas, leu os seis tamanhos,
da letra 16 à 6, em até 0,92 s; inclinado, 5 de 5, em até 0,49 s; e com as cores trocadas, 3 de 3, em até 0,46 s. O
leitor anterior, à mesma distância, parava na letra 8. Os números estão na
[RES-009](../../knowledge/research/RES-009-open-source-qr-reader.md#no-aparelho-com-a-luz-e-o-desenho-corrigidos-2026-12-26).
Por último, com o app e o host já corrigidos, o mantenedor leu uma vez o código do computador de verdade, e a sessão
abriu. Foram 2,3 s, medidos pela tela: contam desde a tela do leitor abrir, com a abertura da câmera, até a tela do PIN.

**Encerrar em até 1 s (SPEC-006 AC-10).** A [VAL-004](VAL-004-real-input-on-windows.md) mediu as solturas, o fim no
terminal e a porta fechada; faltava o tempo até o programa sair. Com o host do produto, ele saiu 0,07 s e 0,09 s depois
do `Ctrl`+`C`, com código 0. Com o host de teste, nos três jeitos de encerrar (pelo caminho do `Ctrl`+`C`, por `R` e
pelo celular), três vezes cada, o celular mostrou o título certo (`"Computador desconectado"`,
`"Sessão encerrada pelo computador"` e `"Sessão encerrada"`) em até 0,33 s, sem conexão aberta. O aviso no celular com o
host do produto não foi anotado: o programa da conferência procurou outro título.

### Verificações trazidas da VAL-003

As 35 passaram, menos a S1. Elas exercitaram de novo, no app novo:

| Especificação | Critérios | Resultado |
|---|---|---|
| SPEC-001 | AC-15 | passou |
| SPEC-002 | AC-5, AC-11, AC-14, AC-16, AC-18, AC-20 | passaram, menos a S1 (AC-18) |
| SPEC-003 | AC-11, AC-24, AC-27 a AC-30 | passaram; o vídeo, só em JPEG |
| SPEC-004 | AC-1 a AC-3, AC-9, AC-12, AC-14, AC-19, AC-22, AC-28 | passaram, com entrada virtual e sem o Windows |
| SPEC-005 | AC-1, AC-5, AC-11 | passaram |
| SPEC-006 | AC-1, AC-6, AC-10 a AC-12 | passaram |
| SPEC-007 | AC-1, AC-4 a AC-7, AC-11, AC-12, AC-16, AC-17, AC-19 | passaram, com teclado e mouse virtuais |
| SPEC-008 | AC-1, AC-3 a AC-5, AC-7 a AC-12, AC-17, AC-18 | passaram |
| SPEC-009 | AC-1, AC-2, AC-5, AC-6, AC-11, AC-12, AC-14, AC-15, AC-17, AC-18, AC-22, AC-23 | passaram; a qualidade da conexão, com atraso simulado |
| SPEC-010 | AC-1, AC-7, AC-8 | passaram |
| SPEC-011 | AC-1, AC-2 | passaram |
| SPEC-012 | AC-21 | passou |

O que a VAL-003 e a VAL-004 deixaram parcial nesses critérios continua parcial, menos o SPEC-006 AC-10.

## Defeitos e limites

### Leitor de QR Code

Dois defeitos do produto, corrigidos no código depois da segunda medida:

| Defeito | Correção |
|---|---|
| App: a câmera media a luz na imagem inteira, e o branco do código saía estourado | O leitor pede a medida no meio da imagem, com um ponto a menos, a cada abertura da câmera |
| Host: em algumas letras do terminal, o desenho do código tinha linhas claras dentro do preto | O preto que segue para a linha de baixo é desenhado com o fundo da célula, sem falha |

A segunda medida pediu a mesma luz em um APK de medida e usou uma janela da conferência com o mesmo desenho: o do host
corrigido é igual a ele, byte a byte. Depois, com o app corrigido, a câmera do celular recebeu o pedido ao abrir o
leitor e, de novo, na volta do segundo plano: um ponto a menos, e a medida em um quarto da largura e da altura, no
centro.

### Verificações automáticas

As sete falhas da primeira passada vieram das próprias verificações:

| Verificação | Por que falhou | Depois |
|---|---|---|
| N1 | O primeiro Voltar só fecha o teclado do celular | passou, corrigida |
| N8 | O aviso desce cerca de 0,45 s depois de aparecer, quando o teclado do celular termina de fechar, e o toque foi no lugar antigo | passou, corrigida |
| N11 | A rede recusou o endereço em cerca de 2,5 s, e a verificação esperava 5 s | passou, corrigida |
| N14 | No Compose, o papel de botão fica em um nó dentro da área de toque, e a verificação olhava outro | passou, na segunda correção |
| N17 | O giro não voltou (ver abaixo), e as três mudanças levaram mais que a tentativa em `"Conectando"` | passou, mudando só a letra em `"Conectando"` |
| N18 | O giro não voltou (ver abaixo) | passou, corrigida |
| S1 | Supõe um endereço que nunca responde. Nesta rede ele é recusado em cerca de 2,5 s, e o app já tinha voltado ao endereço, com a mensagem. Com o Voltar logo depois de `"Conectando"`, ele volta para o PIN | continua falhando; o mesmo assunto passou na N12 |

O giro: o HyperOS regrava a posição deitada quando a configuração do giro é devolvida logo depois de mudar o tamanho da
letra. O app não pediu orientação nenhuma.

### Limites da conferência

- Um só celular e um só computador, que não tem Wi-Fi.
- Nas verificações automáticas, o host é o de teste, e a entrada é virtual: nada chega ao Windows.
- O leitor de QR Code só foi conferido com o `conhost`: o Windows Terminal não está instalado.
- Os tempos do leitor anterior e o da última leitura foram medidos pela tela, e os outros do leitor novo, pelo registro:
  uns não se comparam com os outros.

## Conclusão

Ficam **aprovados** SPEC-012 AC-9, AC-11, AC-13, AC-23, AC-24 e AC-40, SPEC-002 AC-20 e AC-31, SPEC-008 AC-5 e AC-11,
SPEC-009 AC-27, SPEC-011 AC-15, o registro sem dados sensíveis e, no ambiente real, com a VAL-004, SPEC-006 AC-10. Os
demais da primeira tabela ficam **atendidos em parte**.

No `conhost`, o leitor de QR Code novo atende os experimentos E1, E3 e E7 da RES-009, medidos na primeira versão, e o E4
e o E5, refeitos em parte com a luz e o desenho das correções. Com elas não foram medidos o celular deitado e de cabeça
para baixo nem a letra de falha maior. As duas correções foram conferidas no aparelho com o app e o host do produto, em
uma leitura. O leitor novo lê código menor que o anterior. O E2, que compara dois tamanhos de quadro, ficou sem
resposta.

Ficam pendentes:

- Um computador ligado por Wi-Fi, também ao ponto de acesso do celular (SPEC-012 AC-36), e a VPN (E10 da
  [RES-008](../../knowledge/research/RES-008-finding-the-computer-on-the-local-network.md#experimentos)).
- O Windows Terminal, o vídeo em H.264 (SPEC-003 AC-30 e SPEC-009 AC-13) e a latência medida pelo app (SPEC-004 AC-12,
  SPEC-005 AC-10 e SPEC-007 AC-17).
- No aparelho: a leitura do QR Code sem internet (SPEC-002 AC-26), o Voltar no PIN depois do QR Code e no fim de uma
  reconexão (SPEC-002 AC-18), `"Conectar de novo"` com o computador em outro endereço e a lista de celulares do
  computador (SPEC-011 AC-18), dois desconhecidos no primeiro pareamento (SPEC-012 AC-6) e o Wi-Fi sem internet
  (SPEC-012 AC-35).
- Outros mouses que se apresentam como teclado (SPEC-008 AC-20).
- O que a VAL-003 e a VAL-004 deixaram pendente e esta conferência não tocou.
