# Perfil do projeto

<!-- Fonte única dos fatos do projeto. Os demais documentos consultam este arquivo em vez de repeti-los. -->

## Identidade

| Campo | Valor |
|---|---|
| Nome | Lazy Remote |
| Slug | lazy-remote |
| Descrição | Aplicativo Android e agente Windows para controle remoto de desktop na rede local usando mouse via touch e teclado virtual. |
| Stack | Go (host Windows, go1.24+) e Kotlin com Jetpack Compose (app Android) |
| Plataformas | Windows (host) e Android (cliente), inicialmente em rede local (LAN) |
| Licença | MIT |
| Repositório | https://github.com/brunoibarbosa/lazy-remote |
| Idioma dos textos visíveis | Português (pt-BR) |

## Comandos

| Uso | Comando |
|---|---|
| Build | `cd host-windows && go build ./...` e `cd android-app && ./gradlew :app:assembleDebug` |
| Execução local | `cd host-windows && go run ./cmd/lazyremote-host` (Android: instalar o APK em um aparelho) |
| Formatação | `test -z "$(gofmt -l host-windows)"` (o app não tem formatador configurado) |
| Lint | `cd host-windows && go vet ./...` e `cd android-app && ./gradlew :app:lintDebug` |
| Testes | `cd host-windows && go test ./...` e `cd android-app && ./gradlew :protocol:test :client-core:test :app:testDebugUnitTest` |
| Teste focado | `cd host-windows && go test ./internal/protocol` ou `cd android-app && ./gradlew :client-core:test --tests "*"` |
| Aviso de terceiros | `sh scripts/generate-notices.sh` (no Windows, pelo Git Bash; gera `THIRD_PARTY_NOTICES.md`) |
| Verificação completa | `sh scripts/verify.sh` (só o host; o app é verificado pelos comandos acima e pelo job `android` do CI) |

Os comandos do app exigem JDK 17 e Android SDK 35. O Gradle 8.11.1 do projeto não roda com o JDK 25.

O aviso de terceiros junta dois relatórios: `go-licenses` para o host e o plugin `com.jaredsburrows.license` do Gradle
para o app. No fim, o comando mostra as licenças que dependem de decisão do mantenedor.

**Licenças do Google no app:** 10 componentes do ML Kit e do Play Services têm termos próprios, que não são de código
aberto, e trazem textos de licença de terceiros que não entram no aviso gerado. Em 2026-12-25, o mantenedor decidiu
trocar o leitor de QR Code por uma biblioteca de código aberto; a recomendação está na
[RES-009](../knowledge/research/RES-009-open-source-qr-reader.md). Os componentes saem do app com a troca, antes de
publicar uma versão.

## Branches

| Branch | Uso |
|---|---|
| `main` | Versões publicadas |
| `develop` | Trabalho do dia a dia |

Estratégia de merge da release: `merge` (`merge` ou `squash`, conforme [process.md](process.md#versões)).

## Domínio e riscos

- **O que o produto faz:** Aplicativo Android e agente Windows para controle remoto de desktop na rede local usando mouse via touch e teclado virtual.
- **Operações irreversíveis:** Durante uma sessão remota ativa, o input recebido executa ações reais no Windows do usuário (cliques, atalhos, fechamento de janelas ou exclusão de arquivos).
- **Sistemas externos:** APIs nativas do Windows (captura de tela e SendInput), FFmpeg opcional no host para stream H.264, rede local (LAN/Wi-Fi) e dispositivo Android físico ou emulador.
- **Dados do usuário:** Stream visual da tela do PC, eventos de mouse/teclado em trânsito na LAN e PIN local de pareamento. O app guarda o endereço e a impressão digital de cada computador e uma chave para cada um; o host, com a opção `-pin once`, guarda o nome, a impressão digital da chave e as datas de cada celular autorizado. O produto não coleta nem envia dados. A exceção é o leitor de QR Code do app (ML Kit, do Google), até a troca: ele manda ao Google medidas de uso, e um envio foi visto no aparelho logo depois de uma leitura ([RES-009](../knowledge/research/RES-009-open-source-qr-reader.md#o-que-o-google-diz-sobre-os-dados-do-ml-kit)). A imagem e o conteúdo lido não saem do celular, segundo o Google.
- **Ambientes que nunca podem ser tocados por teste:** Testes automatizados que injetam mouse/teclado real no Windows (SendInput) nunca devem rodar sem isolamento diretamente na sessão ativa de trabalho do usuário.

## Interface

- **Tem interface?** Sim
- **Tecnologia:** Kotlin com Jetpack Compose no Android; CLI no terminal para o host Windows
- **Ferramenta de design:** OpenPencil; as peças de design não são versionadas no repositório.
- **Design aprovado em:** seção **Interface** da especificação correspondente.

## Perfil do kit

O perfil ativo do kit (`KIT_MODE`, `KIT_SAFETY`, `KIT_UI`, `KIT_PLANS`, `KIT_ADAPTERS`) fica registrado em
`.agents/kit-manifest` e é atualizado por `scaffold.sh`.

## Adaptadores

| Ferramenta | Instruções | Skills |
|---|---|---|
| Codex | `AGENTS.md` | `.agents/skills/` |
| OpenCode | `AGENTS.md` | `.agents/skills/` |
| Antigravity CLI | `AGENTS.md` | `.agents/skills/` |
| Claude Code | `CLAUDE.md` | `.claude/skills/` |

<!-- Outras ferramentas: acrescente uma linha por ferramenta, com o arquivo de instruções e a pasta de skills. -->
