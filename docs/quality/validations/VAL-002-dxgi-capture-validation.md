---
id: VAL-002
title: Captura DXGI validada no Windows e no aparelho Android
type: real-environment
created: 2026-12-15
updated: 2026-12-24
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
| Falha parcial: monitor sem duplicação deixa de vir preto com sucesso | aprovado por instrumentação | com uma saída descartada pela instrumentação, a região daquele monitor devolveu erro (`dxgi: output 1 not captured`, mensagem criada pela própria instrumentação para simular a falha da saída - não existe no código entregue); a região do monitor capturado e o composto continuaram sem erro. O caminho `failedOutput`/`coversLocked` de produção não foi exercitado nesta rodada |
| Ritmo das novas tentativas | aprovado | 8 tentativas em ~8,1 s (uma por segundo) no app; e uma recriação por segundo em 4 s de chamadas seguidas (132 chamadas, 132 erros) na execução direta |
| Cliente durante a falha | aprovado | "Trocando de tela…" sobre o último quadro, 0 fps, nenhum quadro preto enviado |
| Retomada depois da falha | aprovado | eliminada a causa, o vídeo voltou em ~1 s ("Tela 2", ~24,5 fps) e o log manteve um único aviso |
| Conferência visual no app depois das mudanças na regra de cobertura | aprovado em 2026-12-15, na retomada | na rodada anterior não tinha sido possível: sessão do Windows bloqueada (`LockApp`) e aparelho fora do `adb`. Ver a seção abaixo |

Pendente, fora desta correção (estado na época):

- repetir com uma perda real de duplicação (UAC, bloqueio de tela, troca de modo) sem instrumentação;
- `VideoState(3)` para tela protegida: o RES-002 registra `DXGI_ERROR_ACCESS_LOST` para tela
  segura/UAC, mas não um sinal que distinga essa causa de uma troca de modo; mapear o estado exige
  pesquisa própria antes de ir ao produto;
- fallback GDI para a região de uma saída que falhou (SPEC-003, "Erros"); hoje o modo composto segue
  com as demais saídas e a área da saída que falhou fica preta.

As três pendências acima foram resolvidas nas seções abaixo, com exceção de UAC e troca de modo,
que continuam sem exercício.

## Conferência visual retomada (2026-12-15)

O aparelho foi reconectado por USB e a conferência interrompida foi refeita com o host
compilado do fonte no commit `3eed0c3` (working tree limpo naquele momento):

- Host compilado do fonte do commit `3eed0c3` e iniciado nesta máquina; `adb reverse tcp:47321`; app conectado
  pelo endereço `127.0.0.1:47321` e pelo PIN de 6 dígitos exibido no terminal.
- Sessão ativa no host: `Vídeo: JPEG 1920×540 (2 telas)`, sem erro de captura no log.
- **Prova de que o vídeo é ao vivo** (não um quadro congelado): uma janela magenta de 400×300 foi
  exibida por alguns segundos no desktop do Windows e a captura do aparelho foi lida durante a
  exibição, encontrando a cor na tela do app (486 amostras com R>200, G<90, B>200 em grade de 4
  px). A cor não existe na interface do app, então ela só pode ter chegado pelo fluxo de vídeo.

| Verificação | Resultado | Observação |
|---|---|---|
| Vídeo ao vivo no modo "Todas as telas" | aprovado | janela magenta do desktop visível no aparelho durante a exibição |
| Host sem erro de captura | aprovado | log com a sessão ativa e nenhum `capture failed` |

A janela de teste e o host foram encerrados ao final; o aparelho ficou com a sessão encerrada e
o `adb reverse` foi removido.

## Fallback GDI (2026-12-15)

Rodada com o host compilado do working tree desta entrega (não commitado sobre `3eed0c3`).

A SPEC-003 ("Erros") manda usar GDI para a região e avisar no terminal quando a duplicação
DXGI não pode ser criada para uma saída. O host agora compõe `video.Fallback` (DXGI primário,
GDI secundário) e o adaptador DXGI registra cada saída que falhou, com o retângulo dela, para
que uma região parcialmente coberta não volte preta com sucesso.

**(a) DXGI indisponível na inicialização → GDI, validado na máquina real.** A falha foi
provocada de verdade, sem instrumentação: quatro processos auxiliares segurando uma duplicação
cada esgotam o limite documentado de quatro aplicações de duplicação concorrentes por sessão.
Ao iniciar o host nessa condição:

- terminal: `Captura em modo compatível (mais lento): DXGI indisponível (dxgi: output 1 DuplicateOutput: 0x887a0022).`
  (`0x887a0022` é `DXGI_ERROR_NOT_CURRENTLY_AVAILABLE`, o limite do DXGI);
- o app conectado por USB e PIN mostrou o vídeo ao vivo capturado por GDI: o mesmo teste da
  janela magenta da conferência visual acima, executado de novo nesta rodada (486 amostras).

**(b) Troca para GDI no meio da sessão (`video.Fallback`)**: verificada por teste de unidade,
não reproduzida na máquina real. O limite de processos só bloqueia a criação inicial, porque a
recriação do host libera as duplicações dele antes de recriar.

| Verificação | Resultado | Observação |
|---|---|---|
| Mensagem da SPEC no terminal | aprovado (caminho de inicialização) | texto `Captura em modo compatível (mais lento): DXGI indisponível (...)` com o erro real do DXGI; a SPEC cita a primeira frase |
| GDI assume a região e o app recebe vídeo | aprovado | janela magenta do desktop visível no aparelho |
| Troca para GDI no meio da sessão (`video.Fallback`) | verificado por teste de unidade | `fallback_test.go`: usa o secundário na falha, avisa uma vez por episódio, não captura tela protegida e devolve os dois erros quando ambos falham |

Premissa do adaptador DXGI (registrada no código): o dispositivo é criado no adaptador padrão e
só as saídas desse adaptador são enumeradas; monitores em outro adaptador não são cobertos pelo
DXGI (o modo individual deles falha e cai no fallback; no composto, a área fica preta).

## Tela protegida (2026-12-15)

Rodada com o host compilado do working tree desta entrega (não commitado sobre `3eed0c3`).

Perda real de duplicação por bloqueio de tela, sem instrumentação, com o host e o app
conectados por USB. O mecanismo no adaptador DXGI: ao receber `DXGI_ERROR_ACCESS_LOST`, ele
consulta o desktop de entrada (`OpenInputDesktop` + `GetUserObjectInformationW(UOI_NAME)`:
`"Default"` no desktop normal, `"Winlogon"` na tela segura); `DuplicateOutput` com
`E_ACCESSDENIED` também é tratado como tela protegida, porque a documentação da Microsoft diz
que só um processo LOCAL_SYSTEM acessa o desktop seguro. O servidor envia `VideoState(3)` uma
vez, e `VideoState(1)` com quadro-chave quando a captura volta.

- Rodada 1: a checagem do desktop não classificou o bloqueio e o host tentou GDI na área segura
  (`gdi: Identificador inválido`); nenhum `VideoState(3)` foi enviado e o app ficou com o último
  quadro. O adaptador foi corrigido a partir disso.
- Rodada 2: o host registrou `server: protected screen` no bloqueio; as capturas do aparelho não
  serviram (a tela do celular apagou durante o teste), mas o mantenedor relatou que o app exibiu a
  mensagem de bloqueio quando a tela do Windows passou a pedir a senha.
- Rodada 3: o host registrou `server: protected screen` de novo, e depois do destrancamento o
  vídeo retomou: o mesmo teste da janela magenta foi executado de novo no aparelho (486 amostras).
  As capturas do aparelho durante o bloqueio continuaram escuras, sem conferência visual própria.

| Verificação | Resultado | Observação |
|---|---|---|
| `VideoState(3)` anunciado no bloqueio real | aprovado | `protected screen` no log do host nas rodadas 2 e 3 |
| Aviso no app | aprovado pelo relato do mantenedor | mensagem de bloqueio exibida quando o Windows pediu a senha; não confirmada por captura de tela |
| Retomada com `VideoState(1)` e quadro-chave após destrancar | aprovado | vídeo ao vivo no aparelho depois do bloqueio (janela magenta) |
| Detecção na fase inicial da tela de bloqueio | não cobre | o mantenedor observou que o vídeo continuou chegando na primeira fase da tela de bloqueio, antes do pedido de senha; a duplicação só é perdida quando o Windows mostra o pedido de credencial |

A causa exata da perda por UAC e por troca de modo não foi exercitada; a detecção se apoia nos
dois sinais documentados acima. Limitação conhecida: quando o DXGI não inicia e o GDI é o único
capturador (host em modo compatível desde o início), a tela protegida não é anunciada - o GDI
falha com erro genérico (`gdi: Identificador inválido`) em vez de `VideoState(3)`.

## Primeira imagem de cada fonte (2026-12-24)

O primeiro quadro de cada fonte saía preto: ao trocar de tela no app, ele tomava o lugar de `"Trocando de tela…"` até o
quadro seguinte. A causa está no [RES-002](../../knowledge/research/RES-002-dxgi-capture.md): o adaptador enviava a
superfície que o Windows entrega antes da primeira imagem. Ele passou a esperar por ela
([SPEC-003](../../specs/SPEC-003-screen-streaming.md#captura)).

Rodada feita só no computador, sem o celular, em três passos:

1. Um programa auxiliar chamou o adaptador DXGI do produto direto, alternando entre o composto e cada um dos dois
   monitores (18 trocas por rodada), e contou os primeiros quadros sem nenhum ponto claro.
2. O programa do host, com a entrada gravada em um arquivo em vez de enviada ao Windows, atendeu o app de verdade,
   executado em uma simulação do Android neste computador. O app trocou de tela 9 vezes por rodada.
3. O programa auxiliar fez uma cópia do adaptador informar a perda da duplicação, sem mudar nada no Windows: 6 vezes em
   cada região, uma vez sem deixar a primeira imagem chegar e uma vez com o segundo monitor 100 pixels mais abaixo.

Todos usaram o código sem commit sobre `66a7a2a`, com os monitores a ~75 Hz e a tela real. Só números foram guardados.

| Verificação | Antes | Depois |
|---|---|---|
| Primeiros quadros pretos no adaptador | 17 de 18 | 0 de 108 (6 rodadas) |
| Primeiros quadros pretos nas trocas feitas pelo app | 9 de 9 | 0 de 18 (2 rodadas) |
| Tempo da primeira captura nas trocas feitas pelo app | 6 a 20 ms | 8 a 44 ms |
| Depois de uma perda, primeiros quadros com a imagem de antes dela | 18 de 18 | 0 de 18, em 12 a 44 ms |
| Perda, e a primeira imagem não chega | A imagem antiga ficava parada, sem prazo | GDI em 281 ms, com o aviso no terminal |
| Perda com um monitor em outro lugar: a faixa que ele deixou | Com a imagem antiga | Preta |

Os quadros seguintes não esperam: no composto, a captura levou cerca de 6 ms, e o vídeo ficou em 29,5 fps, como antes da
correção. Falta ver a troca de tela no aparelho e repetir com uma perda de verdade, como a tela bloqueada ou um monitor
que muda de lugar nas configurações do Windows.

## Conclusão

A captura DXGI e o codec JPEG SIMD atendem a NFR-001 com folga nas duas condições medidas no
aparelho (30 fps é o teto configurado, e ambas ficam nele). Com o encode fora do caminho, a
decodificação (~22 ms) e a rede passam a ser a maior parte da latência.

**Correção de 2026-12-23:** as latências deste relatório são menores que as reais, porque o host conta a captura e o
relógio de referência a partir de instantes diferentes. As taxas de quadros não são afetadas. A base de tempo precisa
ser corrigida e a latência, medida de novo ([roadmap](../../product/roadmap.md)).

Pendente: repetir com um desktop real e Wi-Fi (a condição de NFR-001).
