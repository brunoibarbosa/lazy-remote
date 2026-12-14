# Roadmap do produto

<!-- Documento vivo, sem cabeçalho YAML. Prioridades e próximos ciclos de evolução definidos pelo mantenedor. -->

## Agora

- **T11** do [PLAN-001](../plans/active/PLAN-001-mvp.md): conferir as telas do app Android contra o design aprovado, com capturas no aparelho.
- **T12** do [PLAN-001](../plans/active/PLAN-001-mvp.md): validação manual no Windows e no aparelho reais ([NFR-001](../product/requirements.md), [SPEC-003](../specs/SPEC-003-screen-streaming.md), [SPEC-004](../specs/SPEC-004-touch-cursor-control.md)) - pinça, precisão de 5 px, múltiplas telas, `SendInput`, TLS com fixação.

## Próximo

- Pesquisas (`RES`) antes de o produto depender dos mecanismos apenas documentados: desempenho de GDI e JPEG em 1080p, custo de TLS na latência, `MediaCodec`/`SurfaceView`, legibilidade de 12 pt e captura de texto do IME.

## Depois

- Bloqueio por faixa IPv6 /64 na autenticação ([SPEC-002](../specs/SPEC-002-connection-pairing-and-session.md)).
- Captura por DXGI e recriação da captura quando a geometria mudar ([ADR-0002](../architecture/adr/ADR-0002-video-pipeline.md)).
- Eventual suporte a mais de uma sessão simultânea, se virar requisito ([ADR-0004](../architecture/adr/ADR-0004-pairing-and-session-security.md)).
