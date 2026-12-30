# Perfil do projeto

<!-- Fonte única dos fatos do projeto. Os demais documentos consultam este arquivo em vez de repeti-los. -->

## Identidade

| Campo | Valor |
|---|---|
| Nome | Lazy Remote |
| Slug | lazy-remote |
| Descrição | Aplicativo Android e agente Windows para controle remoto de desktop na rede local usando mouse via touch e teclado virtual. |
| Stack | Go (host Windows, go1.26+, janela com Wails 3 e WebView2) e Kotlin com Jetpack Compose (app Android) |
| Plataformas | Windows (host) e Android (cliente), inicialmente em rede local (LAN) |
| Licença | MIT |
| Repositório | https://github.com/brunoibarbosa/lazy-remote |
| Idioma dos textos visíveis | Português (pt-BR) |

## Comandos

| Uso | Comando |
|---|---|
| Build | `cd host-windows && go build -tags production ./...` e `cd android-app && ./gradlew :app:assembleDebug` |
| Build do host para distribuir | `cd host-windows && go build -tags production -trimpath -ldflags "-s -w -H windowsgui" ./cmd/lazyremote-host` |
| Execução local | `cd host-windows && go run -tags production ./cmd/lazyremote-host`, com `-terminal` no fim para o terminal (Android: instalar o APK em um aparelho) |
| Ícone, nome e versão do executável | `cd host-windows && go run ./cmd/generate-resources`, depois de mudar o ícone, o nome ou a versão; o `.syso` gerado é versionado |
| Arquivos de uma versão | `sh scripts/package-release.sh <arquivo da chave>` (no Windows, pelo Git Bash; gera `dist/`) |
| Formatação | `test -z "$(gofmt -l host-windows)"` (o app não tem formatador configurado) |
| Lint | `cd host-windows && go vet -tags production ./...` e `cd android-app && ./gradlew :app:lintDebug` |
| Testes | `cd host-windows && go test ./...` e `cd android-app && ./gradlew :protocol:test :client-core:test :app:testDebugUnitTest` |
| Teste focado | `cd host-windows && go test ./internal/protocol` ou `cd android-app && ./gradlew :client-core:test --tests "*"` |
| Aviso de terceiros | `sh scripts/generate-notices.sh` (no Windows, pelo Git Bash; gera `THIRD_PARTY_NOTICES.md`) |
| Verificação completa | `sh scripts/verify.sh` (só o host; o app é verificado pelos comandos acima e pelo job `android` do CI) |

O número de uma versão fica em três lugares: `versionName` em `android-app/app/build.gradle.kts`, `programVersion` em
`host-windows/internal/icon/syso/syso.go` e o título da versão no `CHANGELOG.md`. A cada versão, o `versionCode` do app
também sobe e o `.syso` é gerado de novo. O script dos arquivos de uma versão parte de um commit, sem nada pendente,
precisa do Go, do JDK 17 (`JAVA_HOME`) e do Android SDK (`ANDROID_HOME`) e pede a senha do arquivo da chave
([ADR-0017](../architecture/adr/ADR-0017-release-distribution.md)).

Os comandos do app exigem JDK 17 e Android SDK 35. O Gradle 8.11.1 do projeto não roda com o JDK 25.

O aviso de terceiros junta dois relatórios: `go-licenses` para o host e o plugin `com.jaredsburrows.license` do Gradle
para o app. O código que as bibliotecas do host copiam de outros projetos está listado no próprio script, que para se a
versão de uma delas mudar. No fim, o comando mostra as licenças que dependem de decisão do mantenedor.

## Branches

| Branch | Uso |
|---|---|
| `main` | Versões publicadas |
| `develop` | Trabalho do dia a dia |

Estratégia de merge da release: `merge` (`merge` ou `squash`, conforme [process.md](process.md#versões)).

## Domínio e riscos

- **O que o produto faz:** Aplicativo Android e agente Windows para controle remoto de desktop na rede local usando mouse via touch e teclado virtual.
- **Operações irreversíveis:** Durante uma sessão remota ativa, o input recebido executa ações reais no Windows do usuário (cliques, atalhos, fechamento de janelas ou exclusão de arquivos).
- **Sistemas externos:** APIs nativas do Windows (captura de tela, SendInput, registro do usuário e avisos), WebView2,
  que mostra a janela, FFmpeg opcional no host para stream H.264, rede local (LAN/Wi-Fi) e dispositivo Android físico
  ou emulador.
- **Dados do usuário:** Stream visual da tela do PC, eventos de mouse/teclado em trânsito na LAN e PIN local de
  pareamento. O app guarda, de cada computador, a impressão digital do certificado, o nome, até quatro endereços, as
  datas do último contato e da última sessão e uma chave. O host, com o PIN só na primeira vez, guarda o nome, a
  impressão digital da chave e as datas de cada celular autorizado. A janela guarda as opções em
  `%APPDATA%\LazyRemote\settings.json`, e o WebView2 guarda os arquivos dele em `%LOCALAPPDATA%\LazyRemote\WebView2`.
  O início com o Windows e o que os avisos pedem ficam no registro do usuário, e os avisos gravam um ícone em `%TEMP%`.
  O produto não coleta nem envia dados. O leitor de QR Code do app (ZXing) lê no próprio celular e não usa rede
  ([RES-009](../knowledge/research/RES-009-open-source-qr-reader.md#resultados)).
- **Ambientes que nunca podem ser tocados por teste:** Testes automatizados que injetam mouse/teclado real no Windows (SendInput) nunca devem rodar sem isolamento diretamente na sessão ativa de trabalho do usuário.

## Interface

- **Tem interface?** Sim
- **Tecnologia:** Kotlin com Jetpack Compose no Android; no host Windows, janela em HTML, CSS e JavaScript no WebView2,
  com o Wails 3, ícone ao lado do relógio e avisos do Windows. O terminal (`-terminal`) fica para diagnóstico.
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
