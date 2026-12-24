---
id: RES-002
title: Captura DXGI Desktop Duplication sem CGO
status: In Progress
created: 2026-12-14
updated: 2026-12-24
related: [ADR-0002, ADR-0005, ADR-0008, SPEC-003, FR-002, NFR-001]
---

# RES-002 — Captura DXGI Desktop Duplication sem CGO

## Pergunta

A Desktop Duplication do DXGI pode ser criada e usada por tabela de métodos (sem CGO) no
Windows do mantenedor, entregando a região do desktop virtual ou de um monitor com custo menor
que o GDI e informando os retângulos alterados? O que acontece quando a duplicação é perdida
(troca de modo, UAC, tela bloqueada) e como recriá-la?

## Contexto

- O [ADR-0002](../../architecture/adr/ADR-0002-video-pipeline.md) decide DXGI Desktop Duplication
  como captura principal e GDI como alternativa; nenhuma das duas foi confirmada.
- O [ADR-0005](../../architecture/adr/ADR-0005-host-boundaries-and-packages.md) (regra 4) exige
  chamadas COM por tabela de métodos, restritas a `adapters/dxgi`, sem CGO.
- A [SPEC-003](../../specs/SPEC-003-screen-streaming.md) captura uma região do desktop virtual;
  com o [ADR-0008](../../architecture/adr/ADR-0008-multi-monitor-capture.md) a duplicação é
  criada por saída e composta pelo adaptador.
- O [RES-001](RES-001-jpeg-gdi-1080p-performance.md) mediu o GDI em ~21–35 ms por quadro de
  1080p no host do mantenedor. Encodar só as regiões alteradas só é possível se a captura
  informar o que mudou.

## Método

1. Leitura da documentação oficial da Microsoft e dos ADRs/SPEC acima.
2. **Executado em 2026-12-14 e 15, pelo gate:** ferramenta manual (`build tag manual`, não é
   teste por [RULE-002](../../product/rules.md)) sobre o adaptador `internal/adapters/dxgi`, que
   cria o dispositivo D3D11, duplica a saída 0 e mede:
   - tempo de `AcquireNextFrame` por quadro entregue (com timeout de 16 ms e com timeout 0);
   - quantidade e área dos retângulos sujos (`GetFrameDirtyRects`);
   - timeouts e, se ocorrer, a perda da duplicação com o tempo de recriação;
   - **feito depois:** leitura dos pixels na CPU (`MapDesktopSurface`; como não é
     suportado neste sistema, a cópia para uma staging texture com `CopyResource` + `Map`).

   Não foi executado: troca de resolução nem UAC. O bloqueio de tela foi executado em
   2026-12-15, com o host e o app conectados (ver "Confirmado no host do mantenedor").
3. Comparação com o GDI medido no `RES-001`, na mesma máquina.

## Resultados

Documentado até o experimento; a medição no host do mantenedor está abaixo.

### Documentado (Microsoft)

- `D3D11CreateDevice` cria o dispositivo e o contexto; a duplicação exige um dispositivo com
  `D3D11_CREATE_DEVICE_BGRA_SUPPORT` (`D3D11CreateDevice`, documentação Microsoft).
- `IDXGIOutput1::DuplicateOutput` é criado **por saída** e devolve `IDXGIOutputDuplication`
  (documentação Microsoft; também citado no ADR-0008).
- `AcquireNextFrame(timeout)` entrega o próximo quadro ou `DXGI_ERROR_WAIT_TIMEOUT`; a superfície
  vem como `IDXGIResource`, e é preciso `ReleaseFrame` antes do próximo `AcquireNextFrame`.
- `GetFrameDirtyRects` e `GetFrameMoveRects` descrevem o que mudou; o ponteiro é entregue à parte
  por `GetFramePointerShape` (documentação Microsoft).
- A textura da GPU só é lida pela CPU por uma staging texture (`CopyResource` + `Map`).
- A duplicação é perdida com `DXGI_ERROR_ACCESS_LOST` em troca de modo, tela segura/UAC ou troca
  de desktop, e precisa ser recriada (documentação Microsoft; ADR-0002 já prevê a recriação).
- O campo `LastPresentTime` de `DXGI_OUTDUPL_FRAME_INFO` é o instante da última atualização da imagem do desktop;
  zero significa que ela não mudou desde a última chamada a `AcquireNextFrame`. O que a primeira chamada em uma
  duplicação nova entrega não está documentado.

### Confirmado no host do mantenedor (2026-12-14 e 15)

Ambiente: Windows 10 Pro, Ryzen 5 3600 (6 núcleos), NVIDIA GeForce RTX 3060, monitor a ~75 Hz
(NFR-001 mede a 60 Hz), Go 1.24.2, pela ferramenta manual `host-windows/cmd/bench-dxgi` sobre o
adaptador `internal/adapters/dxgi` (COM por tabela de métodos, sem CGO). Duplicação da **saída 0**
do adaptador (não necessariamente o monitor principal). O conteúdo da tela não foi controlado (o
terminal do agente estava em atividade); a área suja é indicativa e inclui o primeiro quadro após
a duplicação, que costuma vir inteiro sujo. Percentil por posto mais próximo.

| Medida | Rodada A: `-seconds 10 -timeout 16` | Rodada B: `-seconds 5 -timeout 0` |
|---|---|---|
| Duplicação criada e usada sem CGO | sim | sim |
| Quadros entregues | 777 | 378 |
| fps efetivos | 77,7 | 75,6 |
| `AcquireNextFrame` mediana | 12 848 µs | 0 µs |
| `AcquireNextFrame` p95 | 14 034 µs | 512 µs |
| Timeouts | 0 | 1 633 485 |
| Retângulos sujos por quadro | 1,0 | 1,0 |
| Área suja por quadro | 1 597 198 px | 1 494 055 px |
| `DXGI_ERROR_ACCESS_LOST` | 0 | 0 |

Na rodada A o tempo inclui a espera pelo próximo quadro (~13 ms a 75 Hz); na rodada B (timeout 0)
ele mede o custo puro da aquisição.

**Leitura na CPU** (`-read`, 10 s, timeout 16 ms, 751 quadros): `MapDesktopSurface` não é suportado
neste sistema (documentado como dependente do sistema), então a leitura foi feita por staging
texture (`CopyResource` + `Map`/`Unmap` + cópia para memória Go): mediana **2 627 µs**, p95
**4 524 µs** para o quadro 1920×1080 inteiro.

**Capturador de produção** (`dxgi.New` + `Capture`, 5 s, pela flag `-capturer`): região do desktop
virtual 3840×1080 com origem em (−1920, 0), **2 saídas duplicadas e compostas** na região, 937
quadros (394 com mudança), 16 588 800 bytes por quadro (3840×1080×4). Captura + composição +
leitura na CPU: mediana **5 071 µs**, p95 **6 225 µs**; o cursor foi lido sem erro. Isso confirma
também a composição de várias saídas em uma região única.

Comparação com o GDI: os 21–35 ms medidos no [RES-001](RES-001-jpeg-gdi-1080p-performance.md)
incluem `BitBlt` **e a cópia dos pixels para a memória do sistema**. O DXGI no host mediu ~0,5 ms
de aquisição (p95) mais ~4,5 ms de leitura na CPU (p95), cerca de 5 ms no total, bem abaixo do
GDI. O ganho no caminho completo do produto ainda depende de reaproveitar os retângulos sujos na
codificação.

**Captura de produção** (`Capturer` DXGI: uma duplicação por saída, composição na região pedida e
leitura pela CPU; `-capturer`, 5 s): região 3840×1080 em (−1920, 0), 2 saídas, quadro de 16,6 MB
lido por chamada, mediana **5 071 µs**, p95 **6 225 µs** (o GDI na mesma região ficava em ~30 ms).

A validação no aparelho foi registrada no
[VAL-002](../../quality/validations/VAL-002-dxgi-capture-validation.md) (composto 29,5 fps / 55 ms;
individual 26,7 fps / 100 ms). Ainda **não** confirmado: recriação após perda real por UAC ou
troca de modo (o bloqueio de tela foi confirmado em 2026-12-15, abaixo).

### Confirmado no host do mantenedor (2026-12-15)

- **Limite de duplicações:** quatro processos auxiliares segurando uma duplicação cada esgotam o
  limite documentado (quatro aplicações de duplicação concorrentes por sessão) e
  `DuplicateOutput` passa a devolver `0x887a0022` (`DXGI_ERROR_NOT_CURRENTLY_AVAILABLE`). O host
  caiu para GDI com a mensagem da SPEC-003; o vídeo continuou no aparelho
  ([VAL-002](../../quality/validations/VAL-002-dxgi-capture-validation.md)).
- **Detecção de tela protegida:** `OpenInputDesktop` + `GetUserObjectInformationW(UOI_NAME)`
  devolve `"Default"` no desktop normal. No bloqueio de tela, o host recebeu
  `DXGI_ERROR_ACCESS_LOST` na aquisição e `E_ACCESSDENIED` ao recriar a duplicação; a leitura do
  nome do desktop no instante do bloqueio não classificou a tela como segura na primeira rodada
  (o valor lido não foi registrado), então o adaptador passou a tratar `E_ACCESSDENIED` do
  `DuplicateOutput` como tela protegida, que é o que a documentação da Microsoft descreve (só um
  processo LOCAL_SYSTEM acessa o desktop seguro). O app recebeu `VideoState(3)` e o vídeo
  retomou após destrancar ([VAL-002](../../quality/validations/VAL-002-dxgi-capture-validation.md)).
  Observação do mantenedor: a primeira fase da tela de bloqueio (antes do pedido de senha)
  continua sendo capturada; a duplicação só é perdida quando o Windows mostra o pedido de
  credencial.

### Confirmado no host do mantenedor (2026-12-24)

**Primeira imagem de uma duplicação nova**, com os dois monitores a ~75 Hz e uma cópia do host com medição:

- Logo depois do `DuplicateOutput`, o primeiro `AcquireNextFrame` devolveu `S_OK`, com superfície, `LastPresentTime`
  zero e `AccumulatedFrames` zero. A superfície estava toda preta em 17 de 18 trocas de região.
- A primeira imagem, a primeira com `LastPresentTime` diferente de zero, chegou 13,6 ms depois da criação (mediana), e
  no máximo 14,6 ms: cerca de uma atualização do monitor. Ela veio também com a tela parada, em que nada mais chegou
  nos 300 ms seguintes (4 medidas).

O que chega com `LastPresentTime` zero antes da primeira imagem, portanto, não é a tela e não pode ser enviado. O efeito
no produto e a correção estão no [VAL-002](../../quality/validations/VAL-002-dxgi-capture-validation.md).

## Conclusões

1. **Confirmado:** a Desktop Duplication funciona no Windows 10 e na GPU do mantenedor sem CGO,
   entrega retângulos sujos e a captura completa (aquisição + leitura na CPU) custa ~5 ms p95,
   contra os 21–35 ms do GDI. Isso habilita o ADR-0002 (captura principal DXGI) e a codificação
   só das regiões alteradas.
2. **Confirmado no bloqueio de tela (2026-12-15):** a duplicação é perdida com
   `DXGI_ERROR_ACCESS_LOST` e a recriação é negada com `E_ACCESSDENIED` enquanto o desktop
   seguro está ativo; o host anuncia tela protegida e o vídeo retoma depois de destrancar. UAC e
   troca de modo continuam sem exercício.
3. **Confirmado (2026-12-24):** uma duplicação nova só tem imagem depois de cerca de uma atualização do monitor. Quem
   captura precisa esperar por ela, em vez de usar a primeira superfície.
4. O status permanece `In Progress` enquanto UAC e troca de modo não forem confirmados; a
   implementação do adaptador de produção segue o roteiro da Onda 1 depois disso.

## Evidências

- Ferramenta: `host-windows/cmd/bench-dxgi` (build tag `manual`); execução de 10 s (timeout
  16 ms) e de 5 s (timeout 0), em 2026-12-14, sem saída de pixels.
- Desktop Duplication API: <https://learn.microsoft.com/en-us/windows/win32/direct3ddxgi/desktop-dup-api>
- `IDXGIOutput1::DuplicateOutput`: <https://learn.microsoft.com/en-us/windows/win32/api/dxgi1_2/nf-dxgi1_2-idxgioutput1-duplicateoutput>
- `IDXGIOutputDuplication`: <https://learn.microsoft.com/en-us/windows/win32/api/dxgi1_2/nn-dxgi1_2-idxgioutputduplication>
- `DXGI_OUTDUPL_FRAME_INFO`: <https://learn.microsoft.com/en-us/windows/win32/api/dxgi1_2/ns-dxgi1_2-dxgi_outdupl_frame_info>
- `D3D11CreateDevice`: <https://learn.microsoft.com/en-us/windows/win32/api/d3d11/nf-d3d11-d3d11createdevice>
- RES-001: captura GDI medida no host.
