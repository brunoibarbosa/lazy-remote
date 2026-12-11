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
- [ ] **T7** — Revisão final por contribuidor diferente do autor e correção dos achados. Conclusão: revisão aprovada.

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
- T5 parcial: conexão TLS com fixação, decodificador de vídeo, ViewModel e telas Conectar/PIN/Sessão/Encerrada.
  Faltam QR Code, barra de teclas especiais e modificadores, zoom/pan do modo Toque Direto e estados visuais de
  reconexão/troca de host.
- T7 bloqueada em 2026-12-10: a cota gratuita do OpenCode se esgotou (retorno em 11/12/2026 20:59) e os demais
  agentes também estão limitados. A revisão final independente do código novo continua pendente.
- Subagentes indisponíveis durante a execução: limites de Claude, Antigravity, Codex e OpenCode, e runtime do Orca
  indisponível. O trabalho restante do Android precisa de novo despacho quando houver agente e SDK.
