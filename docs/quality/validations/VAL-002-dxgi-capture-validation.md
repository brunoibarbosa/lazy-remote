---
id: VAL-002
title: Captura DXGI validada no Windows e no aparelho Android
created: 2026-12-15
updated: 2026-12-15
related: [SPEC-003, RES-002, ADR-0002, ADR-0008, NFR-001]
---

# VAL-002 — Captura DXGI validada no Windows e no aparelho Android

## Objetivo

Conferir no produto a captura DXGI (ADR-0002, ADR-0008) no host Windows e no cliente Android:
fps e latência de [NFR-001](../../product/requirements.md) no modo composto e no monitor
individual ([SPEC-003](../../specs/SPEC-003-screen-streaming.md) AC-13 e AC-26), e a troca de
fonte pelo seletor de telas. Complementa o [VAL-001](VAL-001-mvp-device-validation.md), feito com
captura GDI.

## Ambiente

- Host: Windows 10 Pro, AMD Ryzen 5 3600, NVIDIA GeForce RTX 3060, dois monitores 1920×1080 a
  ~75 Hz (desktop virtual 3840×1080, origem negativa em −1920), `lazyremote-host.exe` do commit
  `dacfc0f` com o capturador DXGI (`internal/adapters/dxgi`); o log do host não trouxe a mensagem
  de fallback para GDI.
- Cliente: Redmi Note 11 (`2201117TL`, `spes`), Android 13, APK de debug do mesmo commit, modo
  instrumentado ligado (`--ez instrumented true`), métricas no Logcat (tag `LazyRemoteMetrics`).
- Rede: USB (`adb reverse`), não Wi-Fi.
- Conteúdo: animação de cores planas em tela cheia mudando a cada quadro, não um desktop real.

## Procedimento

1. Executar o host e conectar o app pelo endereço e pelo PIN de 6 dígitos.
2. No modo composto ("Todas as telas"), rodar a animação por 60 s e ler fps e latência p95.
3. Selecionar "Tela 1" no seletor de telas, repetir a animação por 60 s e ler as métricas.

## Resultados

| Critério | Resultado | Observação |
|---|---|---|
| SPEC-003 AC-13 / NFR-001 no composto (fps ≥ 20 e p95 ≤ 100 ms) | aprovado | 29,5 fps e p95 de 55 ms |
| SPEC-003 AC-13 / NFR-001 no monitor individual 1920×1080 | aprovado no limite | 26,7 fps e p95 de 100 ms |
| AC-26 (composto e outros monitores registrados sem alterar os limites) | aprovado | Composto medido; individual de 1920×1080 medido |
| Seletor de telas (`MonitorList`/`MonitorSelect`) | aprovado | Troca para "Tela 1" concluída, vídeo retomado com quadro-chave |
| Captura DXGI em uso (sem fallback GDI) | aprovado | Ausência da mensagem de fallback no log do host |

Referência da mesma metodologia com captura GDI ([RES-001](../../knowledge/research/RES-001-jpeg-gdi-1080p-performance.md)):
23,4 fps / 82 ms no composto e 26,1 fps / 103 ms no individual. A captura DXGI melhorou o composto
e deixou o individual no limite, porque em 1920×1080 o gargalo passa a ser a codificação JPEG.

### Rodadas com o codec JPEG SIMD (ADR-0009, 2026-12-15)

Procedimento idêntico (animação, USB, modo instrumentado), agora com o `jpegn` no host. Antes
destas rodadas o medidor passou a ser zerado a cada `StreamConfig` novo: com o host reiniciado, o
deslocamento de relógio da sessão anterior gerava um p95 inválido.

| Condição | fps | Latência p95 | Decodificação p95 | NFR-001 |
|---|---|---|---|---|
| Composto | 29,5 | 50 ms | 23 ms | atende |
| Monitor individual 1920×1080 | 29,6 | 42 ms | 22 ms | atende |

As duas condições ficam no teto de 30 fps. Evolução no mesmo aparelho e método:

| Condição | GDI + JPEG padrão | DXGI + JPEG padrão | DXGI + JPEG SIMD |
|---|---|---|---|
| Composto | 23,4 fps / 82 ms | 29,5 fps / 55 ms | 29,5 fps / 50 ms |
| Individual 1080p | 26,1 fps / 103 ms | 26,7 fps / 100 ms | 29,6 fps / 42 ms |

## Falha ao recriar as duplicações (2026-12-15)

Duas correções no adaptador DXGI, verificadas no aparelho com o host em execução e o app
conectado por `adb` (PIN digitado no aparelho, sessão ativa, métricas no Logcat).

1. `comCall` (parâmetro de saída em `uintptr`): sem `//go:uintptrescapes` o valor convertido podia
   ficar na pilha do goroutine; com o crescimento da pilha, o Windows escrevia o parâmetro de saída
   no frame antigo e a chamada devolvia `S_OK` com ponteiro nulo. A primeira captura da sessão
   falhava com `dxgi: GetAdapter: 0x00000000`, `refreshOutputsLocked` ficava sem duplicações e o
   host enviava um JPEG preto a ~28 fps — tela preta no app, sem mensagem.
   Verificado: com o capturador recompilado, a primeira captura da sessão passa a devolver
   `outputs=2` e o vídeo aparece no app nos dois modos ("Todas as telas" e "Tela 1").
2. Captura sem duplicação: `Capture` agora devolve erro em vez de copiar a textura inicial preta, e
   `ensureCoveredLocked` repete a recriação no máximo uma vez por segundo, preservando o motivo da
   falha. A regra vale também para falha parcial: o modo composto continua com as saídas que
   funcionaram, mas uma região que nenhuma duplicação cobre (por exemplo, o monitor escolhido) é
   reportada como falha de captura. Monitor desligado ou desconectado que continua listado entra
   nessa condição, em vez de sair da lista em silêncio.

A falha de recriação foi **provocada por instrumentação temporária no host** (uma checagem no
adaptador descartava a duplicação de uma saída enquanto um arquivo marcador existia), removida
antes desta entrega: o código entregue não contém o gancho. As rodadas de 19:49–19:50 usaram o app
conectado (host e aparelho), com a recriação forçada a falhar e depois liberada. As de 20:17
executaram o capturador de produção direto, sem o app, criando falha total e falha parcial (uma
saída descartada), o que não dá para provocar pelo app.

| Verificação | Resultado | Observação |
|---|---|---|
| Captura sem duplicação falha em vez de entregar quadro preto | aprovado | com a recriação forçada a falhar, `Capture` devolveu erro e o host registrou `capture failed, video not sent` com o motivo da falha |
| Falha parcial: monitor sem duplicação deixa de vir preto com sucesso | aprovado | com uma saída descartada pela instrumentação, a região daquele monitor devolveu erro (`dxgi: output 1 not captured`, mensagem criada pela própria instrumentação para simular a falha da saída); a região do monitor capturado e o composto continuaram sem erro |
| Ritmo das novas tentativas | aprovado | 8 tentativas em ~8,1 s (uma por segundo) no app; e uma recriação por segundo em 4 s de chamadas seguidas (132 chamadas, 132 erros) na execução direta |
| Cliente durante a falha | aprovado | "Trocando de tela…" sobre o último quadro, 0 fps, nenhum quadro preto enviado |
| Retomada depois da falha | aprovado | eliminada a causa, o vídeo voltou em ~1 s ("Tela 2", ~24,5 fps) e o log manteve um único aviso |
| Conferência visual no app depois das mudanças na regra de cobertura | não repetida | no fim da rodada a sessão do Windows estava bloqueada (`LockApp`) e o aparelho saiu do `adb`; a captura continuou devolvendo quadro sem erro, mas o conteúdo só foi conferido no app na rodada anterior |

Pendente, fora desta correção:

- repetir com uma perda real de duplicação (UAC, bloqueio de tela, troca de modo) sem instrumentação;
- `VideoState(3)` para tela protegida: o RES-002 registra `DXGI_ERROR_ACCESS_LOST` para tela
  segura/UAC, mas não um sinal que distinga essa causa de uma troca de modo; mapear o estado exige
  pesquisa própria antes de ir ao produto;
- fallback GDI para a região de uma saída que falhou (SPEC-003, "Erros"); hoje o modo composto segue
  com as demais saídas e a área da saída que falhou fica preta.

## Conclusão

A captura DXGI e o codec JPEG SIMD atendem a NFR-001 com folga nas duas condições medidas no
aparelho (30 fps é o teto configurado, e ambas ficam nele). Com o encode fora do caminho, a
decodificação (~22 ms) e a rede passam a ser a maior parte da latência.

Pendente: repetir com um desktop real e Wi-Fi (a condição de NFR-001).
