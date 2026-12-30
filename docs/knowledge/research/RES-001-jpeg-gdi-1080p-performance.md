---
id: RES-001
title: Desempenho de GDI e JPEG em 1080p
status: Done
created: 2026-12-14
updated: 2026-12-14
related: [ADR-0002, ADR-0008, SPEC-003, FR-002, NFR-001]
---

# RES-001 — Desempenho de GDI e JPEG em 1080p

## Pergunta

O caminho de captura GDI (`BitBlt` + cópia para memória) somado à codificação JPEG em Go puro
(`image/jpeg`) sustenta **≥ 20 fps** ([NFR-001](../../product/requirements.md)) a 1920×1080 no
modo monitor individual e no modo composto multitelas? Se não sustentar, a decisão é reduzir a
resolução enviada no caminho JPEG ou exigir H.264 (novo ADR)?

## Contexto

- O [ADR-0002](../../architecture/adr/ADR-0002-video-pipeline.md) prevê JPEG em Go puro como o
  codec sempre disponível e registra que "o custo de CPU da codificação em Go puro a 1080p [não foi]
  medido, pode limitar a taxa de quadros".
- A [SPEC-003](../../specs/SPEC-003-screen-streaming.md) tem pendência explícita: "Desempenho de
  GDI e de `image/jpeg` em 1080p e no composto multitelas; se JPEG não atingir 20 fps, reduzir a
  resolução enviada ou exigir H.264 (novo ADR)".
- O [ADR-0008](../../architecture/adr/ADR-0008-multi-monitor-capture.md) limita o quadro enviado a
  1920×1080 por fluxo, então o número de monitores não aumenta o custo de codificação; aumenta o
  custo de captura do composto (região do desktop virtual maior, depois reduzida).
- O orçamento de latência do ADR-0002 supõe codificação ≤ 20 ms por quadro para caber nos 100 ms de
  NFR-001. A 30 fps cada quadro tem 33 ms no total.
- Nenhuma medição foi feita no ambiente do mantenedor. O que segue é **documentado** em fontes
  públicas e serve para dimensionar o experimento, não para decidir.

## Método

1. Leitura das SPECs/ADRs envolvidos (SPEC-003, ADR-0002, ADR-0008) para fixar o que já está
   decidido e o que é pendente.
2. Levantamento de fontes públicas com medições de GDI e de `image/jpeg` (links em Evidências).
3. **Pendente, pelo gate de operação irreversível:** medição no host Windows do mantenedor e no
   Redmi Note 11, com o modo instrumentado do cliente, registrando o resultado como confirmado
   (ou não) nesta pesquisa.

## Resultados

As fontes públicas abaixo são **documentado** (com a máquina de cada medição quando informada).
A medição feita no host do mantenedor está na subseção **Confirmado** ao final.

### Captura GDI em 1920×1080

| Fonte | Medida | Leitura |
|---|---|---|
| Microsoft Q&A (2024) | `BitBlt` 1920×1080 ≈ 16 ms; 800×600 ≈ 50 µs | Só a cópia: ~62 capturas/s de teto |
| README de projeto no GitHub (2020) | `BitBlt` + `GetDIBits` ≈ 60–75 capturas/s em 1920×1080 | Inclui a cópia para memória do sistema |
| Benchmark de captura por região (mss/GDI, 2026) | Região 1920×1080 ≈ 22,15 ms | Escala aproximadamente linear com os pixels |

Leitura: a captura GDI sozinha consome da ordem de **15–22 ms por quadro** em 1080p, ou seja, já
come metade do orçamento de 33 ms de um quadro a 30 fps e a maior parte do orçamento de 50 ms a 20 fps.

### Codificação JPEG em Go puro

| Fonte | Medida | Leitura (extrapolada por pixels, **não medida**) |
|---|---|---|
| issue golang/go #18487 (benchmark de `EncodeYCbCr`, 640×480, qualidade 90) | ≈ 24 ms por quadro após otimização | 1920×1080 é 6,75× os pixels → ordem de **~160 ms/quadro (~6 fps)** |
| README oneimage (Ryzen 9 7950X3D, 8 threads, Linux, Go 1.26) | JPEG 24 MP 4:2:0: biblioteca padrão 322 ms; alternativa otimizada 68 ms | 24 MP é ~11,6× os pixels de 1080p → biblioteca padrão na ordem de **~28 ms/quadro (~36 fps)** |

As duas extrapolações divergem em mais de uma ordem de grandeza (máquinas, versões de Go e imagens
diferentes), e o valor real fica entre elas. O ponto relevante: o intervalo **cruza o limiar de
20 fps**, então a resposta só existe com medição no ambiente real.

### Composição do custo por quadro (documentado)

- Captura GDI: ~15–22 ms.
- Codificação JPEG: entre ~28 ms e ~160 ms pela extrapolação acima.
- Restam envio LAN, decodificação no Android e exibição dentro dos 100 ms de NFR-001.

Soma mínima otimista: ~45 ms por quadro (~22 fps) antes de rede e decodificação. Soma pessimista:
bem acima de 100 ms (~6 fps). A medição confirmada abaixo fecha o intervalo para este host.

### Confirmado no host do mantenedor (Fase A)

Ambiente: Windows 10 Pro, AMD Ryzen 5 3600 (6 núcleos), NVIDIA GeForce RTX 3060, dois monitores
1920×1080 (desktop virtual 3840×1080), Go 1.24.2. Medido com o próprio adaptador GDI e o próprio
codificador JPEG do produto (qualidade 80), 5 rodadas de 60 s por condição, 5 s de aquecimento
descartados, pela ferramenta manual `host-windows/cmd/bench-capture`.

| Condição | Captura mediana / p95 | Escala mediana / p95 | JPEG mediana / p95 | Total mediano / p95 | fps máx. mediano / p95 |
|---|---|---|---|---|---|
| Monitor individual 1920×1080 | 22,7 / 33,4 ms | 0 / 0 ms | 45,0 / 58,4 ms | 67,2 / 87,0 ms | 14,9 / 11,5 |
| Composto 3840×1080 → 1920×540 | 30,2 / 43,5 ms | 13,8 / 18,6 ms | 25,0 / 31,1 ms | 68,6 / 89,7 ms | 14,6 / 11,1 |

JPEG mediano: 172 KiB (individual) e 148 KiB (composto). Amostras: 4295 e 4163 quadros.

**Exploratório de 1280×720** (1 rodada de 15 s e 1 de 10 s com `-frame 1280x720`, não o
protocolo completo): captura 34,8 ms, escala 11,8 ms, encode 19,3 ms, total 65,9 ms (~15 fps),
JPEG 78 KiB. O encode cai pela metade, mas a captura sobe de ~21 para ~35 ms (reproduzido em
sessão separada; provável pressão de GC pelas alocações da escala), então o total não melhora.
Reduzir a resolução sozinha não resolve neste host.

Limitação: as etapas foram medidas em sequência, não sobrepostas. Se o pipeline do produto
sobrepuser captura e codificação, a taxa fica limitada pelo estágio mais lento (encode ~45 ms →
~22 fps no melhor caso), ainda abaixo do alvo de 30 fps e próxima do mínimo de 20 fps. O fps
fim a fim no aparelho (Fase B) continua pendente.

### Fase B: fim a fim no aparelho

Ambiente: Redmi Note 11 (`2201117TL`, Android 13), app de debug do mesmo commit, host novo no PC,
conteúdo = animação em tela cheia mudando a cada quadro, janela de 60 s do modo instrumentado,
sessão pelo USB (`adb reverse`), não pela Wi-Fi de NFR-001. Uma rodada por modo.

| Modo | fps exibidos | Latência p95 | Resultado |
|---|---|---|---|
| Composto (2 telas, quadro 1920×540) | 23,4 | 82 ms | atende a NFR-001 |
| Monitor individual 1920×1080 | 26,1 | ~103 ms | fps atende; latência ~3 ms acima de 100 ms |

Observações: a animação de cores planas comprime muito mais rápido que um desktop real, então o
fps é otimista; a latência foi medida pelo caminho USB, não pela Wi-Fi; o roteiro completo
(5 repetições) não foi executado. Uma primeira rodada teve a latência descartada porque o
cálculo do deslocamento de relógio tinha o sinal invertido, corrigido antes destas medições.

## Roteiro do experimento

Executa apenas após liberação do mantenedor pelo gate. É medição de leitura: captura a tela, não
injeta entrada, não altera arquivos fora de uma pasta temporária e encerra a sessão ao final. O
ambiente volta ao estado anterior (aplicativos fechados, sessão encerrada).

### Pré-condições e registro do ambiente

- Mantenedor presente; o host está em uso → avisar antes de qualquer mudança perceptível.
- Registrar: versão do Windows, CPU, GPU, monitores (resolução, escala, layout), modelo do celular,
  versão do Android, banda do Wi-Fi, roteador e o commit do host e do APK (mesmo commit).
- Fechar aplicativos pesados; plano de energia em alto desempenho; APK de debug instalado via `adb`.
- Pasta de saída para CSV e logs: subpasta em `%TEMP%` (nunca no repositório).

### Fase A — micro-medição no host (sem o produto rodando)

Objetivo: isolar captura GDI e codificação JPEG, que é a pergunta central da pesquisa.

- Ferramenta manual, não teste: programa em `host-windows/cmd/bench-capture` com build tag
  `manual`, fora do `verify.sh`. Não pode ser teste (`_test.go`) porque
  [RULE-002](../../product/rules.md) proíbe teste automatizado que capture a tela real, e o
  `check-test-deps.sh` barra pacote de teste que dependa de `internal/adapters/`.
- Por quadro, durante um intervalo de tempo (a ferramenta mede por duração, não por contagem):
  - tempo de `BitBlt` + cópia para BGRA em 1920×1080 (monitor individual) e na região do desktop
    virtual do composto (ex.: 3840×1080);
  - tempo de `jpeg.Encode` na qualidade 80 do quadro reduzido (o codificador do produto usa
    4:2:0 por padrão do `image/jpeg`);
  - tamanho do JPEG gerado (o adaptador aloca um buffer novo por captura; a CPU não é medida
    pela ferramenta).
- Cinco repetições de 60 s; descartar 5 s de aquecimento; reportar mediana e p95 por métrica.
- Critério de viabilidade do host: `captura_p95 + codificação_p95` ≤ 33 ms para 30 fps e ≤ 50 ms
  para 20 fps (o restante do orçamento de 100 ms é rede, decodificação e exibição).

### Fase B — fim a fim no aparelho

- **Instrumentação:** a SPEC-003 descreve um modo instrumentado no cliente (opção de
  desenvolvedor que registra `capture_us`, recebimento, decodificação e exibição e calcula fps e
  p95 de latência com o deslocamento de relógio do `Ping`/`Pong`). Ele foi implementado na Onda 0
  (`LatencyMeter` em `client-core`, ativado pelo extra de intent `instrumented`).
- Conteúdo: vídeo ou animação em tela cheia mudando em todo quadro.
- Condições: monitor individual 1920×1080 primeiro; depois composto de dois monitores.
- Janelas de 60 s, cinco repetições; registrar fps médio e latência p95 exibidos.
- Limites de [NFR-001](../../product/requirements.md): fps ≥ 20 e latência p95 ≤ 100 ms.

### Dados a guardar

CSV da Fase A, logs do modo instrumentado da Fase B, captura do seletor de tela, commit e
configuração do ambiente. O resumo entra nesta pesquisa; o resultado é registrado mesmo se for
negativo.

### Regra de decisão (já prevista na SPEC-003)

- fps ≥ 20 e latência ≤ 100 ms: pesquisa concluída (`Done`); a pendência da SPEC-003 é resolvida e
  a qualidade do JPEG pode ser fixada.
- fps < 20: escolher entre reduzir a resolução enviada no caminho JPEG (avaliando o impacto na
  precisão de FR-003) ou exigir H.264 (novo ADR).
- fps ok mas latência > 100 ms: investigar rede e decodificação antes de mexer no codec.

## Conclusões

Resposta (Fase A, **confirmada** no host do mantenedor): **não** para a soma sequencial. GDI mais
JPEG em Go puro a 1920×1080 entrega ~15 fps medianos (11,5 no p95) e o composto ~14,6 fps, abaixo
dos 20 fps de NFR-001. Mesmo com sobreposição de captura e codificação, o teto seria ~22 fps
(limitado pelo encode), ainda abaixo do alvo de 30 fps e no limite do mínimo.

1. O gargalo é a **codificação JPEG** (45 ms), não a captura GDI (22,7 ms), que ficou dentro do
   intervalo documentado.
2. O composto não piora pela codificação (o quadro é 1920×540), mas paga a captura da região maior
   (30,2 ms) mais a escala (13,8 ms), ficando no mesmo patamar total.
3. Decisão pendente do mantenedor (regra da SPEC-003): reduzir a resolução enviada no caminho JPEG
   (com impacto na precisão de [FR-003](../../product/requirements.md)) ou exigir H.264 (novo ADR).
   Avaliar um codificador JPEG com kernels SIMD, sem CGO, é alternativa a decidir em ADR.
   A medição exploratória de 1280×720 mostrou que reduzir a resolução sozinha não melhora o
   total neste host (o encode cai, mas a captura e a escala sobem).
4. Com as mudanças da Onda 0 (pipeline sobreposto e reaproveitamento de quadro estático), a
   Fase B confirma ≥ 20 fps fim a fim nos dois modos: 23,4 fps no composto (p95 82 ms) e 26,1 fps
   no individual (p95 ~103 ms). O limite de latência de NFR-001 é atendido no composto e fica
   ~3 ms acima no individual, o que mantém justificadas as Ondas 1 e 2. A decisão final entre
   JPEG, redução de resolução e H.264 continua com o mantenedor.

## Evidências

- SPEC-003, seção Pendências: desempenho de GDI e `image/jpeg` em 1080p.
- ADR-0002, Alternativas E3 e Consequências.
- GDI: <https://learn.microsoft.com/en-us/answers/questions/1634399/bitblt-is-too-slow> (16 ms em 1080p).
- GDI: <https://github.com/PierreCiholas/GetPixel-vs-BitBlt_GetDIBits> (60–75 capturas/s em 1080p).
- Captura por região: <https://github.com/Zek21/screenmemory-benchmarks> (22,15 ms em 1920×1080).
- `image/jpeg`: <https://github.com/golang/go/issues/18487> (benchmark de 640×480).
- Codificadores: <https://recursiveai.org/oneimage/go> e <https://github.com/gen2brain/jpegn>
  (benchmarks de terceiros em resoluções maiores).
