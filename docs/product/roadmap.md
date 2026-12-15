# Roadmap do produto

<!-- Documento vivo, sem cabeçalho YAML. Prioridades e próximos ciclos de evolução definidos pelo mantenedor. -->

## Agora

- Nenhum item em execução: o MVP foi entregue e validado ([VAL-001](../quality/validations/VAL-001-mvp-device-validation.md)).

## Próximo

Ondas de melhoria pós-MVP, em ordem de prioridade (diagnóstico em [RES-001](../knowledge/research/RES-001-jpeg-gdi-1080p-performance.md): JPEG em Go puro a 1080p entrega ~15 fps, gargalo no encode):

- **Onda 0 — sem tecnologia nova:** não recodificar quadro estático, sobrepor captura e codificação, medir JPEG em 1280×720 e implementar o modo instrumentado do cliente ([SPEC-003](../specs/SPEC-003-screen-streaming.md)).
- **Onda 1 — captura na GPU:** DXGI Desktop Duplication, regiões sujas e cursor separado ([ADR-0002](../architecture/adr/ADR-0002-video-pipeline.md)); depende de `RES`/`VAL` pelo gate.
- **Onda 2 — codec de vídeo:** `RES-003` decide entre H.264 com encoder de hardware via `ffmpeg` e JPEG com kernels SIMD (sem CGO), mantendo JPEG como fallback.
- **Onda 3 — adaptatividade:** bitrate dinâmico, descarte por fila, tiles/regiões alteradas, escala automática quando a rede aperta e alvo de fps adaptativo (45–60) conforme a decodificação medida no aparelho, testado ao final das ondas.
- **Onda 4 — evolução:** troca automática de monitor ao cruzar a borda, `KEY_LOW_LATENCY` e áudio.

- Pesquisas (`RES`) pendentes antes de depender de mecanismos apenas documentados: custo de TLS na latência, `MediaCodec`/`SurfaceView`, legibilidade de 12 pt e captura de texto do IME.

## Depois

- Bloqueio por faixa IPv6 /64 na autenticação ([SPEC-002](../specs/SPEC-002-connection-pairing-and-session.md)).
- Eventual suporte a mais de uma sessão simultânea, se virar requisito ([ADR-0004](../architecture/adr/ADR-0004-pairing-and-session-security.md)).
