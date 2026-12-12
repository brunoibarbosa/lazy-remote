---
id: PLAN-001
title: MVP do Lazy Remote
status: Approved
created: 2026-12-09
updated: 2026-12-09
related: [SPEC-001, SPEC-002, SPEC-003, SPEC-004, SPEC-005, SPEC-006, ADR-0001, ADR-0002, ADR-0003, ADR-0004, ADR-0005, ADR-0006, ADR-0007]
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
