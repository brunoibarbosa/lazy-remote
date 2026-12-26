---
id: VAL-004
title: Entrada real no Windows
type: real-environment
created: 2026-12-25
updated: 2026-12-25
related: [SPEC-002, SPEC-003, SPEC-004, SPEC-005, SPEC-006, SPEC-007, SPEC-008, ADR-0003, ADR-0008, ADR-0012, NFR-001, RES-005, RES-007, VAL-003]
---

# VAL-004 — Entrada real no Windows

## Objetivo

Conferir, com entrada real no Windows do mantenedor, os critérios que as especificações deixam para o ambiente real:
[SPEC-004](../../specs/SPEC-004-touch-cursor-control.md) AC-12, AC-13 e AC-28,
[SPEC-005](../../specs/SPEC-005-virtual-keyboard.md) AC-10,
[SPEC-006](../../specs/SPEC-006-session-termination.md) AC-10 e
[SPEC-007](../../specs/SPEC-007-physical-keyboard-and-mouse.md) AC-17. Também as confirmações abertas dos
[ADR-0003](../../architecture/adr/ADR-0003-input-event-protocol.md),
[ADR-0008](../../architecture/adr/ADR-0008-multi-monitor-capture.md) e
[ADR-0012](../../architecture/adr/ADR-0012-physical-keyboard-and-mouse.md).

## Ambiente

- **Computador:** Windows 10 Pro 22H2 (19045), ligado à rede por cabo, com dois monitores de 1920×1080 a 100%, o da
  esquerda (a `"Tela 2"`) com origem negativa. Um idioma, português do Brasil, com os teclados ABNT e ABNT2.
- **Celular:** o da [VAL-003](VAL-003-protocol-3-app-on-device.md), um Redmi Note 11 com Android 13.
- **Host:** o do produto, build do código do commit `a41f83a`, sem mudança.
- **App:** APK de debug do código `22399bb`.
- **Rede:** blocos A e B pelo cabo USB (`adb reverse`); bloco C e parte manual pelo Wi-Fi de 5 GHz, menos a primeira
  execução do E25, feita em 2,4 GHz.
- **Liberação do gate:** o mantenedor acompanhou a conferência e escreveu `"pronto"` antes de cada abertura, em
  2026-12-25.

## Procedimento

O roteiro, as proteções e o jeito de medir estão na
[RES-007](../../knowledge/research/RES-007-real-input-on-windows.md#método), escritos antes de executar. Os programas da
conferência não fazem parte do repositório.

1. Bloco A (E1 a E14): automático, dentro de uma janela de teste.
2. Bloco B (E15 a E20): com o mantenedor, para o que age fora da janela.
3. Bloco C (E21 a E25): pelo Wi-Fi, com três testes de 60 s e o mouse do mantenedor ligado ao celular.
4. Parte manual (E26 e E27): o mantenedor usou o app à mão.

Nos blocos A a C, o toque, o teclado e o mouse do celular foram virtuais, criados pelo computador, menos no E25.

## Resultados

O detalhe de cada experimento, com as medidas, está na
[RES-007](../../knowledge/research/RES-007-real-input-on-windows.md#execução-em-2026-12-25).

| Critério | Experimentos | Resultado | Observação |
|---|---|---|---|
| SPEC-004 AC-12 | E2, E21 | parcial | Precisão atendida: até 1,0 px (E2, pelo cabo). Cliques e roda: 0% de perda nos 448 eventos de cada uma das 2 execuções. Movimentos: não confirmados. Latência não concluída: p95 no conjunto de 58,0 ms na 1ª execução e de 45,0 ms na 2ª, que ainda teve a faixa Rolar em 52,4 ms |
| SPEC-004 AC-13 | E2, E5, E13, E20, E24 | aprovado | Coordenadas certas com origem negativa e com escalas diferentes, nos dois modos de exibição. O que estava apertado é solto quando o app é fechado à força e quando o Wi-Fi cai. A pinça foi conferida na VAL-003 |
| SPEC-004 AC-28 | E3, E4 | aprovado | Os botões e a rolagem nos dois eixos, com o sinal certo |
| SPEC-005 AC-10 | E10, E11, E17, E22 | parcial | 0% de perda em 750 eventos. Texto, barra, setas, `F1` a `F12` e atalhos certos; o `Win`+`R` foi aprovado à mão pelo mantenedor. Latência não concluída: p95 de 49,3 ms no conjunto e de 60,7 ms do espaço até a palavra |
| SPEC-006 AC-10 | E14 | parcial | `"Encerrar"`: solturas em até 73 ms e fim no terminal em 411 ms. `R`: solturas em 1 ms e fim no terminal em 59 ms. `Ctrl`+`C`: solturas em até 2 ms, código 0 e porta fechada. Falta o tempo até o processo sair, que não foi anotado |
| SPEC-007 AC-17 | E3, E4, E6 a E9, E11, E23, E25 | parcial | Com teclado e mouse virtuais, acentos, símbolos, AltGr, atalhos, tecla segurada, botões laterais e roda funcionam, com 0% de perda. O mouse do mantenedor funcionou no E25. Falta um teclado físico. Latência não concluída: p95 de 49,6 ms no conjunto e de 58,9 ms nas teclas; com o mouse físico, não foi medida |

| Decisão | Ponto conferido | Experimentos | Resultado |
|---|---|---|---|
| ADR-0003 | `SendInput` absoluto sob DPI por monitor e precisão de 5 px | E2, E20 | confirmado |
| ADR-0003 | Texto com `KEYEVENTF_UNICODE` | E10, E22, E26 | confirmado, também nos programas do mantenedor |
| ADR-0003 | Teclas estendidas | E6 | confirmado; o `Shift` direito não é uma delas |
| ADR-0003 | Atalhos com modificadores | E11, E17 | confirmado; o `Win`+`R`, pelo mantenedor |
| ADR-0003 | Soltura depois de uma queda | E13, E24 | confirmado |
| ADR-0008 | `MOUSEEVENTF_VIRTUALDESK` com escalas diferentes e origem negativa | E2, E5, E20 | confirmado |
| ADR-0012 | `KEYEVENTF_SCANCODE` com teclas estendidas, AltGr, acentos e Num Lock | E6, E7, E9 | confirmado |
| ADR-0012 | Botões laterais | E3, E25 | confirmado |
| ADR-0012 | O `Ctrl` que impede os menus ao soltar `Alt` ou `Win` | E15, E16 | confirmado |
| ADR-0012 | Soltura depois de uma tela protegida | E18 | confirmado, 425 ms depois de a tela sair |
| ADR-0012 | Soltura com uma janela elevada em foco | E19 | conferido: o Windows ignora a soltura, e a tecla continua apertada |
| ADR-0012 | `Ctrl`+`Alt`+`Shift` em um Windows com mais de um idioma | E12 | em parte: não troca entre dois teclados do mesmo idioma; com dois idiomas, falta |

Na parte manual, depois de tirar o cabo que dava ao computador uma segunda rede (achado 3), o mantenedor disse:
"conectou sem o cabo e os testes passaram" (E26). No E27, o mantenedor testou e aprovou: a seta continuou aparecendo no
celular.

## Defeitos e limites

Nenhum código mudou durante a conferência, e nenhum defeito foi corrigido. O que ela achou no produto:

| Nº | Achado | Onde se trata |
|---|---|---|
| 1 | Com o Gerenciador de Tarefas em foco, o Windows ignora a soltura, e a tecla continua apertada (E19) | Limite descrito na SPEC-007. A mudança no host que o roteiro previa não foi feita |
| 2 | Depois de o Wi-Fi ser desligado, a sessão não voltou em 40 s, nas duas execuções (E24); na 2ª, o celular entrou em outra rede. Dedução, não medida: as tentativas acabaram antes de haver rede | SPEC-002, token e reconexão no cliente |
| 3 | Com o computador em mais de uma rede, o QR Code leva um só endereço, e o celular pode não chegar a ele (E26) | SPEC-002, inicialização do host, e SPEC-012 |
| 4 | Um mouse que também se apresenta como teclado gerou o aviso `"Teclado conectado"` (E25) | SPEC-008, aviso de teclado e mouse |
| 5 | Na 1ª execução do E21, o mesmo deslize no trackpad não andou sempre a mesma distância. A causa não foi apurada | Perda nos movimentos, SPEC-004 AC-12 |

Limites da conferência:

- A latência foi medida do comando no computador até o evento chegar ao Windows, e é maior que a da SPEC-004. Acima de
  50 ms, ela não reprova o critério: falta a medida feita pelo app.
- A precisão do toque foi medida pelo cabo.
- O mantenedor não tem um teclado para ligar ao celular.
- No E25, o clique direito, o clique duplo e o arrasto foram pedidos duas vezes, e o registro não diz o que chegou na
  primeira.
- O mouse do mantenedor, por Bluetooth, chegou a aparecer como ligado sem enviar nada ao celular, também fora do app.
- A conferência usou um só computador e um só celular.

## Conclusão

Ficam **aprovados** no ambiente real SPEC-004 AC-13 e AC-28. Ficam **atendidos em parte** SPEC-004 AC-12, SPEC-005
AC-10, SPEC-006 AC-10 e SPEC-007 AC-17.

Ainda falta:

- A latência pela definição da SPEC-004, com a medida feita pelo app, que está no
  [roadmap](../../product/roadmap.md#próximo): SPEC-004 AC-12, SPEC-005 AC-10 e SPEC-007 AC-17.
- A perda nos movimentos por toque (SPEC-004 AC-12).
- O tempo do `Ctrl`+`C` até o host sair (SPEC-006 AC-10).
- Um teclado físico ligado ao celular (SPEC-007 AC-17).
- `Ctrl`+`Alt`+`Shift` em um Windows com dois idiomas de teclado (ADR-0012).
- Um mouse ou teclado sem fio que dorme, o experimento E4 da
  [RES-005](../../knowledge/research/RES-005-android-physical-keyboard-and-mouse.md#experimentos).
- A decisão sobre o achado 1. O mantenedor aprovou tratar os achados 2, 3 e 4, e as mudanças começam pelas
  especificações indicadas em [Defeitos e limites](#defeitos-e-limites).
