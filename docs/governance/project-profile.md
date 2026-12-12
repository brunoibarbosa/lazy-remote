# Perfil do projeto

<!-- Preenchido na configuração inicial pela skill project-setup. Os demais documentos consultam este arquivo em vez de
repetir fatos do projeto. Substitua todos os placeholders {{...}}. -->

## Identidade

| Campo | Valor |
|---|---|
| Nome | Lazy Remote |
| Slug | lazy-remote |
| Descrição | Aplicativo Android e agente Windows para controle remoto de desktop na rede local usando mouse via touch e teclado virtual. |
| Stack | Go (host Windows, go1.24+) e Kotlin com Jetpack Compose (app Android) |
| Plataformas | Windows (host) e Android (cliente), inicialmente em rede local (LAN) |
| Licença | MIT |
| Idioma dos textos visíveis | Português (pt-BR) |

## Comandos

| Uso | Comando |
|---|---|
| Build | `cd host-windows && go build ./...` e `cd android-app && ./gradlew :app:assembleDebug` |
| Execução local | `cd host-windows && go run ./cmd/lazyremote-host` (Android: instalar o APK em um aparelho) |
| Formatação | `test -z "$(gofmt -l host-windows)"` (Android Gradle pendente) |
| Lint | `cd host-windows && go vet ./...` e `cd android-app && ./gradlew :app:lintDebug` |
| Testes | `cd host-windows && go test ./...` e `cd android-app && ./gradlew :protocol:test :client-core:test` |
| Teste focado | `cd host-windows && go test ./internal/protocol` ou `cd android-app && ./gradlew :client-core:test --tests "*"` |
| Verificação completa | `scripts/verify.sh` |

## Branches

| Branch | Uso |
|---|---|
| `main` | Versões publicadas |
| `develop` | Trabalho do dia a dia |

> Nota: o MVP está na branch de trabalho `prod-requirements`, antes da integração com `develop`.

## Domínio e riscos

- **O que o produto faz:** Aplicativo Android e agente Windows para controle remoto de desktop na rede local usando mouse via touch e teclado virtual.
- **Operações irreversíveis:** Durante uma sessão remota ativa, o input recebido executa ações reais no Windows do usuário (cliques, atalhos, fechamento de janelas ou exclusão de arquivos).
- **Sistemas externos:** APIs nativas do Windows (captura de tela e SendInput), FFmpeg opcional no host para stream H.264, rede local (LAN/Wi-Fi) e dispositivo Android físico ou emulador.
- **Dados do usuário:** Stream visual da tela do PC, eventos de mouse/teclado em trânsito na LAN e PIN local de pareamento (sem coleta externa nem telemetria).
- **Ambientes que nunca podem ser tocados por teste:** Testes automatizados que injetam mouse/teclado real no Windows (SendInput) nunca devem rodar sem isolamento diretamente na sessão ativa de trabalho do usuário.

## Interface

- **Tem interface?** Sim
- **Tecnologia:** Kotlin com Jetpack Compose no Android; CLI no terminal para o host Windows
- **Design aprovado em:** seção **Interface** da especificação correspondente.

## Adaptadores

| Ferramenta | Instruções | Skills |
|---|---|---|
| Codex | `AGENTS.md` | `.agents/skills/` |
| OpenCode | `AGENTS.md` | `.agents/skills/` |
| Antigravity CLI | `AGENTS.md` | `.agents/skills/` |
| Claude Code | `CLAUDE.md` | `.claude/skills/` |

<!-- Outras ferramentas: acrescente uma linha por ferramenta, com o arquivo de instruções e a pasta de skills. -->
