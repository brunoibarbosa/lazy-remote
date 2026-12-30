---
id: RES-004
title: Quadros H.264 na saída do ffmpeg com texto na tela
status: Done
created: 2026-12-23
updated: 2026-12-23
related: [ADR-0002, ADR-0009, ADR-0010, SPEC-003, RES-003, FR-002]
---

# RES-004 — Quadros H.264 na saída do ffmpeg com texto na tela

## Pergunta

Cada leitura da saída do `ffmpeg` entrega um quadro H.264 inteiro, como supõe o adaptador do host?

## Contexto

O adaptador `internal/adapters/ffmpegenc` escreve um quadro na entrada do `ffmpeg` e trata a leitura seguinte da saída
como o quadro codificado. A medição da [RES-003](RES-003-video-codec-choice.md) usou imagens simples, que geram
quadros pequenos. A tela real de um computador tem texto, e os quadros são maiores.

## Método

- Programa Go descartável, **fora do repositório**, que chama o adaptador do host com quadros sintéticos de 1920×1080
  em BGRA, sem capturar a tela e sem rede. A imagem troca a cada 15 quadros, entre 4 variações.
- `ffmpeg` portátil da RES-003, versão `N-129980-g60a52807d7-20261214`, com os parâmetros do adaptador: `libx264`,
  `veryfast`, `zerolatency`, `yuv420p`, perfil `baseline`, grupo de 30 quadros e `-flush_packets 1`.
- Cada chamada ao adaptador devolve um pacote. O que começa com o código de início do H.264 (`00 00 01` ou
  `00 00 00 01`) conta como início de quadro; os outros são pedaços de um quadro anterior. Seis segundos sem resposta
  contam como travamento.
- Execução repetida no mesmo dia, com o mesmo resultado.

## Resultados

Tudo **observado** no computador do mantenedor em 2026-12-23:

| Conteúdo | Chamadas | Inícios de quadro | Pedaços | Maior leitura |
|---|---|---|---|---|
| Cores planas | 300 | 300 | 0 | 7 453 bytes |
| Janela de documento com 34 linhas de texto | 600 | 481 | 119 | 32 768 bytes |
| Tela cheia de texto | Travou na 14ª | 1 | 12 | 32 768 bytes |

- Nenhuma leitura passou de 32 768 bytes: um quadro maior chega em pedaços.
- Cada pedaço ocupa o lugar de um quadro. No fim do segundo caso havia 119 pacotes atrasados, cerca de 4 s a 30 fps.
- Na tela cheia de texto, os pedaços se acumulam até o `ffmpeg` parar de ler a entrada. O adaptador fica preso na
  escrita do quadro seguinte.

Não foi medido: quantos quadros foram partidos, o efeito na imagem do aparelho e o comportamento com a tela real.

## Conclusões

1. Uma leitura da saída não corresponde a um quadro. O adaptador atual só funciona com imagens simples.
2. O H.264 só pode ser recomendado depois que o adaptador montar cada quadro a partir dos pedaços e ler a saída sem
   depender da escrita. A correção está no
   [roadmap](../../product/roadmap.md#diferenças-entre-o-código-e-as-especificações).
3. O JPEG, padrão do host, não passa por esse caminho.

## Evidências

- Saída do programa:

```text
modo=flat: 300 quadros em 1.8 s, inícios de quadro=300, pedaços=0, maior leitura=7453 bytes
modo=leve: 600 quadros em 2.5 s, inícios de quadro=481, pedaços=119, maior leitura=32768 bytes
modo=texto: TRAVOU no quadro 13, 0.1 s depois do início (inícios de quadro=1, pedaços=12, maior leitura=32768 bytes)
```

- O contador do programa começa em zero: "quadro 13" é o 14º.
- [ADR-0010](../../architecture/adr/ADR-0010-h264-explicit-option.md), que usa este resultado.
