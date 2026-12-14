---
id: PLAN-001
title: MVP do Lazy Remote
status: Done
created: 2026-12-09
updated: 2026-12-12
related: [SPEC-001, SPEC-002, SPEC-003, SPEC-004, SPEC-005, SPEC-006, ADR-0001, ADR-0002, ADR-0003, ADR-0004, ADR-0005, ADR-0006, ADR-0007, ADR-0008]
---

# PLAN-001 — MVP do Lazy Remote

## Escopo

Entrega do MVP definido nas SPEC-001 a SPEC-006 aprovadas: host Windows em Go (`host-windows/`) e aplicativo
Android em Kotlin/Jetpack Compose (`android-app/`), falando o protocolo de sessão na LAN.

Fora do escopo: publicação de versão, otimizações além de NFR-001 e tudo o que as SPECs marcam como `RES`/`VAL` no
ambiente real (dependentes do gate de operação irreversível).

## Estratégia

1. Primeiro o contrato: o pacote de protocolo do host e os vetores de teste compartilhados, porque tudo depende dele.
2. Depois o host em Go, de ponta a ponta e testável nesta máquina (Go 1.24 está instalado): servidor de sessão,
   pareamento, captura, codificação, injeção atrás de portas e CLI.
3. Em seguida o cliente Android: `:protocol` e `:client-core` em Kotlin/JVM (lógica testável sem aparelho) e `:app`
   com Compose.
4. Por último, integração, scripts e revisão final.

O host e o núcleo JVM são verificáveis nesta máquina. O `:app` Android não pode ser compilado aqui (sem Android
SDK/Gradle), então ele é entregue como código-fonte e os testes JVM ficam prontos para rodar quando o SDK existir.

## Dependências

- Requisitos aprovados (commit `590efa8`) e ADRs aceitos (`c0ce243`, `ADR-0007`).
- Especificações aprovadas (`82bc1c5`).
- Go 1.24 instalado; Java 25 instalado. Android SDK, Gradle e ffmpeg **ausentes** nesta máquina.

## Tarefas

- [x] **T1** — Host: esqueleto Go (`go.mod`, estrutura por ADR-0005), pacote de protocolo (quadros, mensagens de pareamento, vídeo, entrada, heartbeat, encerramento) e vetores de teste compartilhados. Conclusão: `go test ./...` passa e os vetores cobrem SPEC-001.
- [x] **T2** — Host: servidor de sessão com TLS, PIN, token, bloqueio por IP, uma sessão por vez, estados e encerramento (SPEC-002/006). Conclusão: testes de integração em loopback passam.
- [x] **T3** — Host: captura GDI atrás de porta, codificação JPEG, fila de vídeo, injeção de entrada atrás de porta, adaptador `SendInput` por build tag e CLI do terminal. Conclusão: testes com capturador/injetor simulados passam; `go vet ./...` limpo.
- [x] **T4** — Android: módulos `:protocol` e `:client-core` (estados, reconexão, gestos, coordenadas, fila de eventos) com testes JVM. Conclusão: código-fonte completo e testes escritos; execução pendente do SDK.
- [x] **T5** — Android: `:app` Compose (telas da Interface aprovada, `MediaCodec`/`SurfaceView`, QR Code, teclado). Conclusão: código-fonte completo e coerente com a SPEC.
- [x] **T6** — Integração e documentação: `scripts/verify.sh`, `project-profile.md`, README de cada módulo, conferência final de rastreabilidade. Conclusão: `scripts/verify.sh` passa para o host e `check-docs.sh` código 0.
- [x] **T7** — Revisão final por contribuidor diferente do autor e correção dos achados. Conclusão: revisão aprovada.

## Riscos

| Risco | Impacto | Mitigação |
|---|---|---|
| Sem Android SDK/Gradle, o app não compila nem roda testes aqui | `:app` entregue sem verificação de build | Código conservador, testes JVM no `:client-core`, limitação registrada no perfil e no relatório |
| Sem ffmpeg, o caminho H.264 não é exercitado | Só JPEG em Go puro é validado | JPEG é o padrão funcional; H.264 fica como opcional documentado |
| APIs Win32 (GDI, `SendInput`) só confirmáveis em ambiente real | Testes automatizados não cobrem a injeção real | Portas e adaptadores simulados; validação real fica para o gate |
| Limite de uso dos agentes (Claude esgotado) | Interrupção de tarefas | Trocar de agente (antigravity/opencode/codex) e retomar pelo `--retry-of` |

## Critério de conclusão

Todas as tarefas concluídas, `scripts/verify.sh` passando no que é verificável nesta máquina, `check-docs.sh` código
0, revisão final aprovada e limitações de ambiente registradas.

## Execução

Em modo automático, delegado pelo mantenedor em 2026-12-09.

- T11/T12 concluídas: interface conferida no aparelho e validação real registrada em VAL-001 (2026-12-13).

- T1 a T3 concluídas no host Go (`host-windows/`), verificadas por `scripts/verify.sh`.
- T4 concluída como código-fonte Android (`:protocol`, `:client-core`, `:app` mínimo), sem build por falta de SDK/Gradle.
- T5 concluída como código-fonte (commits `43f9935` e `ee240be`), sem build por falta de SDK/Gradle. O ciclo de vida
  do app (`onStop`/`onDestroy`) continua pendente (SPEC-006).
- T7: a revisão final de 2026-12-10 reprovou o trabalho (3 bloqueios e achados "deve corrigir"). Correções:
  `d308fce` (host), `2d1268a` (Android), `fdf3f2a` (QR Code, VideoState, cursor, coordenadas) e `954c81f` (ciclo de
  vida Android). A revisão de confirmação de 2026-12-11 aprovou sem bloqueios; restam pendências dependentes do
  mantenedor (biblioteca de QR, `truncated_payload`, IPv6 /64, DXGI, propostas das SPECs, build Android e VAL).

## Pendências do host

- QR Code no terminal (SPEC-002 AC-2): implementado em T7-corr3 com `github.com/skip2/go-qrcode` (Go puro, MIT);
  a escolha da biblioteca aguarda aceite do mantenedor (SPEC-002, Pendências). O teste confere a matriz desenhada
  contra a do endereço principal, sem decodificador independente; a leitura real fica para a validação (`VAL`).
- Bloqueio por IP em IPv6: agrupar por /64 depende de decisão do mantenedor (SPEC-002, Pendências).
- `VideoState(2)` em `VideoPause` (e `VideoState(1)` ao retomar) e `CursorPosition` durante a pausa e entre quadros
  (a cada 100 ms, só quando a posição muda): implementados em T7-corr3.
- Captura DXGI e recriação da captura a cada 1 s (SPEC-003): sem implementação; exigem pesquisa e gate.
- `truncated_payload`: o host trata como erro de protocolo e o cliente Android, como queda; decisão do mantenedor
  registrada nas pendências da SPEC-001.

## Próxima entrega — captura multitelas e zoom do vídeo

Proposta a partir do pedido do mantenedor de 2026-12-11. **Não pode começar antes** da aprovação do
[ADR-0008](../../architecture/adr/ADR-0008-multi-monitor-capture.md) e da atualização das SPECs.

- [x] **T8** — Protocolo: versão 2 da SPEC-001 com `MonitorList` e `MonitorSelect`, vetores de teste e negociação de
  versão (cliente novo com host antigo e vice-versa). Conclusão: vetores compartilhados cobrem a extensão e
  `go test ./...` passa. Feito em 2026-12-11: codecs Go e Kotlin, vetores em `testdata/protocol/`; versões
  diferentes terminam em `Close(version_incompatible)`, sem negociação para baixo (SPEC-001). O envio de
  `MonitorList` pelo servidor e o tratamento de `MonitorSelect` (AC-17) ficam no T9.
- [x] **T9** — Host: enumeração de monitores e geometria do desktop virtual atrás de porta, `Capturer` por região
  (GDI com origem negativa e, quando aprovado, DXGI por saída com composição), dimensionamento do composto e do
  monitor individual, conversão de cursor e de entrada sobre o desktop virtual com `MOUSEEVENTF_VIRTUALDESK`,
  tratamento de conexão/desconexão de monitor. Conclusão: testes com fontes de exibição e `Injector` simulados; `go
  vet ./...` limpo. Feito em 2026-12-12 (`0311568`): porta `DisplaySource` e adaptador `EnumDisplayMonitors` por
  syscall, `Capturer.Capture(region)` com GDI de origem negativa, `MonitorList` antes de `StreamConfig`,
  `MonitorSelect` (igual é inócua; índice inexistente ou pausa reenviam a lista), volta ao composto quando o monitor
  exibido some, cursor e entrada no desktop virtual. **Só GDI**: DXGI por saída continua sem implementação
  (exige `RES` e gate); nada foi executado no Windows real (`VAL` em T12).
- [x] **T10** — Android: seletor de telas, modos composto e monitor individual, transformação de zoom/pan
  compartilhada pelos dois modos de controle, cursor transformado, pinça e desambiguação no Trackpad, soltura de botão
  na troca de tela. Conclusão: testes JVM em `:client-core`. Feito em 2026-12-12: `ScreenSelection` e
  `TwoFingerGesture` em `:client-core` com testes JVM; `:app` com seletor, selo, "Trocando de tela…", aviso do
  composto e pinça nos dois modos. A câmera (zoom/pan/`touchToFrame`) já existia e vale para os dois modos; a
  interface segue o design aprovado pelo mantenedor em 2026-12-11 (SPEC-003, Interface). Em 2026-12-12, correção da
  sobreposição da barra superior: a `SurfaceView` fica limitada à área útil e o zoom/pan é aplicado ao conteúdo
  (JPEG); no H.264 o vídeo fica em `1,0×` (limitação registrada nas SPECs).
- [x] **T11** — Design da mudança visual (seletor de telas, selo da fonte, estado "Trocando de tela", aviso de
  composto e botão "100%" nos dois modos), aprovação do mantenedor e conferência da implementação contra o design.
  Conclusão: design aprovado com data registrado nas SPEC-003 e SPEC-004. Aprovado pelo mantenedor em 2026-12-11 (registrado na SPEC-003); falta conferir a implementação contra o design.
- [x] **T12** — Validação no ambiente do mantenedor (`VAL`, pelo gate): captura multitelas, travessia de cursor,
  precisão de 5 px no modo individual e fps/latência nos dois modos. Conclusão: resultados registrados nas SPECs.

Riscos específicos: custo de JPEG no composto e de DXGI por saída; monitores com DPI ou alturas diferentes; protocolo
v2 quebrar compatibilidade com o cliente já empacotado. Mitigação: um fluxo só, sem ampliação no composto, negociação
de versão e medição antes de fixar limites.
