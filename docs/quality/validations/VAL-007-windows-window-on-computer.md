---
id: VAL-007
title: Janela do Windows conferida no computador
type: real-environment
created: 2026-12-27
updated: 2026-12-27
related: [FR-010, FR-013, SPEC-011, SPEC-014, ADR-0016, RES-010, VAL-004, VAL-005]
---

# VAL-007 — Janela do Windows conferida no computador

## Objetivo

Conferir no computador do mantenedor o que a [SPEC-014](../../specs/SPEC-014-windows-window.md) deixa para o Windows de
verdade: AC-3 a AC-6, AC-9, AC-10, AC-15 a AC-18, AC-20 a AC-24 e AC-28.

## Ambiente

- **Computador:** o da [VAL-004](VAL-004-real-input-on-windows.md), com Windows 10 Pro 22H2, dois monitores a 100% e o
  tema escuro.
- **Celular:** o da [VAL-005](VAL-005-known-computers-on-device.md), pelo Wi-Fi.
- **Programa:** o build de distribuição, do código do commit `e1dcd6e` na primeira parte e do `152c334` na segunda, com
  as correções descritas em [Defeitos encontrados](#defeitos-encontrados).
- **App:** APK de debug do código `77504dd`, com o ícone.
- **Liberação do gate:** o mantenedor autorizou as duas partes e as fez com as próprias mãos, em 2026-12-27. Nenhum
  programa enviou mouse nem teclado ao Windows.

## Procedimento

1. O mantenedor seguiu uma página com 37 passos: janela, ícone, avisos, lista de aparelhos, teclado, tema, terminal e
   início com o Windows. Os que o computador mostra (janela aberta, tamanho dela, celular conectado, programa fechado)
   foram marcados por um programa que só lê; nos outros, ele disse se deu certo.
2. Depois das correções, ele seguiu uma segunda página, com 7 passos: o aviso de fechar, a volta do celular à lista e o
   reinício do Windows com a sessão aberta.
3. O que não se provoca no computador em uso foi conferido em uma cópia do programa, em uma área de trabalho escondida e
   com um celular simulado: a falta do WebView2, a porta em uso, as falhas do terminal e um desligamento cancelado.
   Nela, a tela, a entrada, o registro, os avisos e as mensagens do Windows são simulados.
4. O pedido para manter o computador acordado foi medido com a mesma cópia e o pedido de verdade, em momentos em que
   nenhum outro programa o fazia.
5. A página da janela foi usada também em um navegador sem tela, com teclas de verdade, e os nomes dos controles foram
   lidos como um leitor de tela os recebe.

Os programas da conferência não fazem parte do repositório.

## Resultados

| Critério | Resultado | Observação |
|---|---|---|
| SPEC-014 AC-3 | aprovado | Abrir de novo trouxe a mesma janela para a frente |
| SPEC-014 AC-4 | aprovado | A janela fechada manteve o programa e a sessão. O aviso apareceu no primeiro fechamento, e não nos seguintes |
| SPEC-014 AC-5 | aprovado | `"Sair"` perguntou com sessão, `"Cancelar"` a manteve, `"Encerrar e sair"` avisou o celular, e sem sessão o programa fechou sem perguntar |
| SPEC-014 AC-6 | aprovado | O Windows reiniciou com a sessão e a janela abertas, sem reclamar de nenhum programa, e o celular mostrou que o Lazy Remote foi fechado no computador. Na cópia, com a janela aberta e fechada, nada recusou o fim do Windows, e um desligamento cancelado manteve a sessão. Sair do Windows chega ao programa pelo mesmo pedido |
| SPEC-014 AC-9 | aprovado | A opção gravou a entrada com `-tray`, e o programa abriu com o Windows nos dois reinícios, sem janela |
| SPEC-014 AC-10 | aprovado | Medido três vezes: o Windows ficou acordado na sessão e na volta dela, e solto antes, na espera pela volta, no fim, com a opção desligada e depois de sair |
| SPEC-014 AC-15 | aprovado | O texto do ícone, o menu e o ponto vermelho seguiram o estado |
| SPEC-014 AC-16 | aprovado | O botão encerrou a sessão, o texto abriu a janela, o botão de um aviso antigo não mexeu na sessão nova, e tocar em um aviso com o programa fechado o abriu |
| SPEC-014 AC-17 | aprovado | `Celular <b> & "x"`, com um emoji no fim, apareceu inteiro na janela, no menu e no texto do ícone, e sem o emoji no aviso |
| SPEC-014 AC-18 | aprovado | Um arquivo solto na janela não abriu nada. No navegador sem tela, um endereço também não |
| SPEC-014 AC-20 | aprovado | `Tab`, `Enter` e `Esc`, com o contorno à vista. No navegador sem tela, também o espaço, em botões e chaves, e o nome de cada controle |
| SPEC-014 AC-21 | aprovado | A janela mudou junto com o tema do Windows |
| SPEC-014 AC-22 | aprovado | Com uma opção que só vale no terminal, a mensagem disse o que fazer. Na cópia, sem o WebView2 e com a porta em uso, ela trouxe o motivo e o que fazer, e o programa terminou antes de criar o ícone |
| SPEC-014 AC-23 | aprovado | O desenho aprovado no arquivo, na janela e ao lado do relógio |
| SPEC-014 AC-24 | aprovado | Conexão com o PIN do terminal, `Ctrl`+`C`, fechar no `X` e a recusa de `-pin` sem `-terminal`. Na cópia, uma falha ao iniciar e outra depois ficaram à vista até uma tecla |
| SPEC-014 AC-28 | aprovado | A janela encolheu na sessão, voltou ao tamanho de antes e não apareceu quando estava fechada |

Fora dos critérios, o clique com o botão esquerdo no ícone abriu a janela. Com o programa aberto e os avisos já usados,
a chave do registro que a biblioteca dos avisos divide com outros programas não apontava para ele
([RES-010](../../knowledge/research/RES-010-windows-window-toolkit.md#avisos-do-windows)).

## Defeitos encontrados

| Defeito | O que foi feito |
|---|---|
| O Windows recusou uma gravação da lista de aparelhos, porque o programa da conferência lia o arquivo naquele instante. A janela avisou, e o aparelho ficou fora da lista | O programa tenta de novo por cerca de 0,6 s, na lista e nas opções. Na segunda parte, o celular voltou à lista e entrou sem PIN, também depois do reinício |
| O aviso do primeiro fechamento não foi visto na primeira parte, e a causa não foi achada: com avisos de teste, medidos depois, ele chegou todas as vezes. A medida achou outro defeito: a biblioteca perde um aviso mandado de uma _thread_ onde o COM já foi iniciado ([RES-010](../../knowledge/research/RES-010-windows-window-toolkit.md#avisos-do-windows)) | Os avisos saem de uma _thread_ livre. Na segunda parte, o aviso apareceu |

## Conclusão

Os critérios da SPEC-014 que dependem do Windows de verdade ficam **aprovados**, e nenhum fica pendente. O que falta
conferir na janela, fora dos critérios, está nas
[pendências da arquitetura](../../architecture/overview.md#pendências-de-confirmação).
