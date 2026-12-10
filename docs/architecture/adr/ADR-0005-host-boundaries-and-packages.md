---
id: ADR-0005
title: Fronteiras e estrutura de pacotes do host Windows
status: Accepted
created: 2026-12-09
updated: 2026-12-09
related: [FR-001, FR-002, FR-003, FR-004, FR-005, RULE-001, RULE-002, ADR-0001, ADR-0002, ADR-0003, ADR-0004]
superseded_by:
---

# ADR-0005 — Fronteiras e estrutura de pacotes do host Windows

## Contexto

O host Go (`host-windows/`) reúne regras de domínio (pareamento, bloqueio, sessão, protocolo, mapeamento de entrada,
ritmo de vídeo) e adaptadores para o Windows (captura DXGI/GDI, `SendInput`, processo `ffmpeg`, rede, terminal).

Forças:

- [RULE-002](../../product/rules/RULE-002-test-input-isolation.md) e a [estratégia de testes](../../quality/test-strategy.md):
  testes automatizados nunca injetam entrada real nem falam com ambiente real.
- [Padrões de código](../../governance/coding-standards.md): núcleo funcional e casca imperativa; portas definidas no
  núcleo; dependências em uma direção; código inseguro só nos adaptadores, pequeno e comentado.
- `CGO_ENABLED=0` no Windows ([visão da arquitetura](../overview.md)).
- Comandos do perfil do projeto: `gofmt`, `go vet ./...` e `go test ./...` a partir de `host-windows/`.

## Problema

Como organizar o host em pacotes e interfaces para que as regras sejam testáveis sem Windows real, a injeção real
fique impossível em testes e as chamadas ao sistema fiquem isoladas?

## Alternativas consideradas

### A. Pacote único (`main`) com funções separadas por arquivo

- Vantagens: simples no início.
- Desvantagens: nada impede um teste de alcançar o `SendInput` real; regras e chamadas ao sistema se misturam;
  testes do núcleo só rodam no Windows.

### B. Núcleo e adaptadores em pacotes `internal/`, com portas no núcleo e composição no `cmd/`

- Vantagens: dependências em uma direção, verificáveis com `go list`; o núcleo compila e é testado em qualquer
  sistema operacional; adaptadores do Windows isolados por build tag; a única composição com adaptadores reais fica
  no executável.
- Desvantagens: mais pacotes e interfaces desde o início.

### C. Processos separados (serviço de captura/injeção e serviço de rede)

- Vantagens: isolamento de falhas; abre caminho para rodar como serviço do Windows.
- Desvantagens: comunicação entre processos, mais pontos de falha e mais latência; serviço do Windows está fora do
  escopo da visão. Descartada para o MVP.

## Decisão

Adotar a **alternativa B**: um módulo Go em `host-windows/`, um processo, com a estrutura abaixo. Os nomes são a
proposta inicial e podem ser refinados no plano, mantendo as regras de dependência.

```
host-windows/
  cmd/lazyremote-host/        composição: lê configuração, cria adaptadores reais, liga ao núcleo
  internal/
    protocol/                 quadros e mensagens (codificação/decodificação), sem I/O     [núcleo]
    pairing/                  PIN, validade, bloqueio por IP, token                       [núcleo]
    session/                  máquina de estados da sessão, revogação, encerramento        [núcleo]
    input/                    validação e mapeamento de eventos; estado de teclas presas;  [núcleo]
                              porta Injector
    video/                    ritmo, descarte, configuração do fluxo; portas Capturer e    [núcleo]
                              Encoder
    clock/                    porta Clock (tempo monotônico e timers)                      [núcleo]
    server/                   aceite TCP/TLS, filtro de origem LAN, leitor/escritor e filas [adaptador de rede]
    adapters/
      dxgi/                   Capturer via Desktop Duplication      (//go:build windows)   [adaptador]
      gdi/                    Capturer via BitBlt                    (//go:build windows)   [adaptador]
      jpegenc/                Encoder JPEG em Go puro                                       [adaptador]
      ffmpegenc/              Encoder H.264 via processo ffmpeg                             [adaptador]
      sendinput/              Injector real via SendInput           (//go:build windows)   [adaptador]
      console/                interface no terminal: endereço, PIN, QR Code, revogação      [adaptador]
    fakes/                    implementações simuladas das portas, só para testes
```

Regras:

1. **Portas no núcleo:** `Capturer`, `Encoder`, `Injector`, `Clock` e a fonte de aleatoriedade são interfaces
   pequenas definidas nos pacotes do núcleo. O núcleo não importa `adapters/`, `server/` nem pacotes do Windows.
2. **Núcleo portável:** os pacotes marcados como núcleo não têm build tag e passam em `go test` em qualquer sistema
   operacional.
3. **Injeção real isolada:** somente `cmd/lazyremote-host` importa `adapters/sendinput`. Nenhum pacote de teste
   importa `adapters/sendinput`, direta ou indiretamente. Uma verificação automática, executada por
   `scripts/verify.sh`, falha se essa regra for violada (por exemplo, inspecionando as dependências de teste com
   `go list -deps -test`).
4. **Chamadas ao Windows:** via `golang.org/x/sys/windows` e `syscall`, sem CGO. Chamadas COM (DXGI/Direct3D 11)
   por tabela de métodos, restritas a `adapters/dxgi`, com cada bloco `unsafe` pequeno, atrás de função segura e
   comentado, conforme os padrões de código.
5. **Concorrência:** por sessão, uma goroutine de leitura, uma de escrita (com as filas de prioridade da
   [ADR-0001](ADR-0001-transport-and-session-protocol.md)), uma do pipeline de vídeo e um único executor de entrada
   que serializa as chamadas ao `Injector` ([ADR-0003](ADR-0003-input-event-protocol.md)). O encerramento cancela
   todas por um `context.Context` comum.
6. **Baterias de contrato:** cada porta tem uma bateria de contrato aplicada à implementação simulada e às reais que
   puderem rodar sem ambiente real (por exemplo, `jpegenc`). `dxgi`, `gdi`, `ffmpegenc` e `sendinput` são
   verificados por pesquisa e validação manual registradas, nunca por teste automatizado no ambiente do usuário.
7. **Interface do host:** no MVP, terminal (perfil do projeto). A revogação é uma ação local no terminal, conforme a
   SPEC e o design aprovado.

## Justificativa

- A alternativa B é a aplicação direta dos padrões de código e da estratégia de testes, e é a única que torna
  verificável a regra "teste nunca injeta entrada real".
- Núcleo sem build tag permite testar regras de pareamento, protocolo e entrada em qualquer máquina, inclusive em CI
  sem Windows.
- Processo único mantém a latência e a operação simples; a divisão em processos pode vir depois, por novo ADR, se o
  modo serviço do Windows entrar no escopo.

## Consequências

- O build e o lint precisam rodar também com `GOOS=windows` para cobrir os adaptadores com build tag; o perfil do
  projeto deve registrar esse comando quando `host-windows/` for criado.
- Acrescenta a dependência `golang.org/x/sys` (mantida pelo projeto Go, licença BSD), avaliada conforme os padrões
  de código quando passar a ser usada. A biblioteca de geração de QR Code para o terminal será escolhida e avaliada
  na SPEC ou no plano.
- `scripts/verify.sh` ganha a verificação de dependências de teste da regra 3.
- A interface `Injector` real é exercida apenas em validação manual (`VAL`) liberada pelo gate de operação
  irreversível.
- Mais pacotes desde o início; a lista acima é o máximo previsto para o MVP, e um pacote só é criado quando recebe
  código ([princípio 12](../../governance/principles.md)).

## Referências

- [Padrões de código](../../governance/coding-standards.md), [estratégia de testes](../../quality/test-strategy.md),
  [política de segurança](../../governance/safety.md).
- [RULE-002](../../product/rules/RULE-002-test-input-isolation.md), [RULE-001](../../product/rules/RULE-001-local-authentication-and-revocation.md).
- [ADR-0001](ADR-0001-transport-and-session-protocol.md), [ADR-0002](ADR-0002-video-pipeline.md),
  [ADR-0003](ADR-0003-input-event-protocol.md), [ADR-0004](ADR-0004-pairing-and-session-security.md).
