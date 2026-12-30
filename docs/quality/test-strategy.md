# Estratégia de testes

Os testes têm duas obrigações além de verificar o comportamento: **serem isolados e repetíveis** e **nunca arriscarem
o domínio ou o ambiente real do usuário** ([safety](../governance/safety.md)). Comandos e stack estão no
[perfil do projeto](../governance/project-profile.md).

## Níveis

| Nível | O que verifica | Como |
|---|---|---|
| Unidade | Regras, modelos, formatos e cálculos | Teste primeiro, com fixtures e dados de referência |
| Contrato | Que toda implementação de uma interface se comporta igual | Uma mesma bateria aplicada a cada implementação |
| Integração | Sequências completas entre partes do sistema | Dublês, mocks ou sistemas simulados em memória/local |
| Adaptadores | Chamadas ao sistema, armazenamento, rede ou serviços externos | Testes de integração com ambiente isolado ou simulado |
| Interface | Telas, componentes, estados, acessibilidade e textos | Testes automatizados de UI, snapshots ou conferência visual |
| Verificação registrada | Critérios de aceite não automatizáveis | Relatório de verificação (`VAL`, `type: manual`) |
| Validação em ambiente real | Critérios de aceite no ambiente real | `VAL` com `type: real-environment`, pelo gate de operação irreversível |

## Camadas deste projeto

| Camada | Comando | Ambiente | Tempo esperado | CI |
|---|---|---|---|---|
| Host: unidade, contrato e integração | `cd host-windows && go test ./...` | Windows com Go 1.26 ou mais novo | 10 s | Job `verify`, por `scripts/verify.sh` |
| Host: a janela, sem abri-la: estado e cliques, textos de cada lugar, opções guardadas, início com o Windows, linha de comando e arquivos da página. A janela na tela, o ícone, os avisos, o teclado, o leitor de tela, o tema e o desligamento do Windows ficam para o `VAL` | `cd host-windows && go test ./...` | Windows, com registro, relógio e área de transferência simulados e pasta temporária | No tempo acima | Job `verify` |
| App: unidade e vetores do protocolo | `cd android-app && ./gradlew :protocol:test :client-core:test` | JDK 17 e Android SDK 35, sem aparelho | 1 min | Job `android` |
| App: compilação e lint | `cd android-app && ./gradlew :app:assembleDebug :app:lintDebug` | JDK 17 e Android SDK 35, sem aparelho | 1 min | Job `android`, que leva cerca de 5 min sem cache |
| App: telas de antes da sessão, ligação delas com a conexão e com a sessão, conexão TLS, procura e redes do celular, margens, tela ligada, ponteiro do mouse, leitura do QR Code, luz que o leitor pede à câmera e ícone do aplicativo | `cd android-app && ./gradlew :app:testDebugUnitTest` | JDK 17 e Android SDK 35, sem aparelho; a conexão TLS e a procura são testadas em `127.0.0.1`; a primeira vez baixa cerca de 200 MB | 1 min | Job `android` |
| App: tela da sessão, vídeo, câmera e chaves no Android Keystore | Sem teste automatizado em `:app`; conferência em `VAL` | Aparelho Android, pelo gate | Não medido | Não roda |
| Medição de captura e codificação | `cd host-windows && go run -tags manual ./cmd/bench-capture` ou `go run -tags manual ./cmd/bench-dxgi` | Windows real, com captura de tela, pelo gate | 5 rodadas de 60 s por condição (`bench-capture`) ou 10 s (`bench-dxgi`) | Não roda |
| Validação em ambiente real | Roteiro do `VAL` | Host Windows e aparelho na mesma rede, pelo gate | Não medido | Não roda |

## Dados de referência e fixtures

- Respostas de serviço, payloads, arquivos exportados e estados observados podem ser guardados como fixtures junto aos testes.
- Dados de referência são fixos: nunca são gerados novamente a partir do código que verificam. Uma mudança exige atualização explícita e motivo registrado.
- Fixtures nunca podem conter informação pessoal, credenciais ou dados reais de produção.
- Casos sintéticos derivados da especificação ficam separados de capturas reais anonimizadas.

## Sistemas externos simulados e isolamento

- Sistemas externos durante testes são substituídos por dublês locais, gravações ou estado em memória.
- Testes que gravam arquivos usam diretórios temporários isolados e limpam os artefatos criados ao final (inclusive em falhas).
- Toda implementação de uma mesma interface passa pela mesma bateria de testes de contrato.

## Interface

- Testes de interface verificam estados relevantes (carregando, vazio, erro, desabilitado, sucesso) e textos esperados.
- Em aplicações desktop ou interativas locais, testes não devem sequestrar foco, cursor ou periféricos do usuário.

## Ambiente real

- Diagnóstico em ambiente real é feito preferencialmente em modo somente leitura.
- Qualquer escrita em ambiente real durante desenvolvimento ou teste é um experimento e segue a seção
  [Experimentos em ambiente real](../governance/safety.md#experimentos-em-ambiente-real).
- Testes automatizados nunca se comunicam com ambiente real, dados reais ou serviços de produção.

## Rastreabilidade

- Testes de aceite citam o critério que verificam, no formato `SPEC-xxx AC-n`.
- Uma especificação só passa a `Implemented` quando cada critério de aceite tem um teste automatizado ou um relatório de verificação (`VAL`) no repositório. Relatórios de entrega e de revisão não servem de evidência, porque ficam fora do repositório.

## Execução

As suítes rodam sem ambiente real conectado e sem interação e fazem parte da Definition of Done: a do host com
`sh scripts/verify.sh` (comandos definidos em `scripts/verify.conf`) e a do app com os comandos da tabela acima.
