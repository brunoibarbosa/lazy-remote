# Padrões de código

Regras para todo o código do projeto. As decisões estruturais por trás delas estão nos ADRs; aqui fica como
aplicá-las no dia a dia. A estratégia de testes está em [test-strategy.md](../quality/test-strategy.md). Stack,
comandos e ferramentas estão no [perfil do projeto](project-profile.md).

## Idioma

- Nomes, comentários e mensagens de log em inglês.
- Textos visíveis ao usuário no idioma definido no [perfil do projeto](project-profile.md).

## Arquitetura

- Dependências apontam em uma direção: o núcleo de domínio não depende da interface nem dos adaptadores externos.
- As fronteiras para o mundo externo são interfaces definidas pelo domínio; as implementações concretas ficam nos adaptadores.
- O ponto de entrada do aplicativo apenas compõe: liga a interface ou CLI ao domínio e aos adaptadores.
- **Núcleo funcional, casca imperativa:** o núcleo calcula (estado, validações, regras, transformações); efeitos colaterais e I/O ficam nos adaptadores.
- Operações de I/O bloqueantes ou chamadas externas não devem travar o fluxo interativo ou a renderização da interface.
- Uma integração nova entra como implementação das interfaces existentes, sem acoplar o núcleo ao adaptador.

## Design de tipos e módulos

- **SOLID, adaptado à linguagem:** interfaces pequenas e com uma responsabilidade; dependências por abstrações, não por implementações concretas.
- **Estados inválidos difíceis de representar:** valores com invariantes são validados na fronteira e modelados em tipos explícitos antes de chegarem às operações críticas.
- Erros e estados são explícitos no retorno ou no modelo, não em sinalizações implícitas ou variáveis globais.
- Evite abstrações especulativas, herança artificial ou objetos "faz-tudo".

## Erros

- Funções que podem falhar retornam ou propagam erros explícitos com contexto suficiente para diagnóstico.
- Nenhum erro é ignorado silenciosamente; se não puder ser tratado localmente, sobe com contexto claro.
- Não use atalhos que derrubam o processo em código de produção (como abortar sem tratamento, exceções não capturadas ou retornos forçados), salvo invariante comprovada e documentada no local.
- Mensagens de erro dizem o que aconteceu e o que fazer.

## Recursos de baixo nível (quando aplicável)

- Se a linguagem permitir código de baixo nível ou sem verificação de memória, ele é proibido no núcleo de domínio e restrito a adaptadores onde não há alternativa segura.
- Cada trecho exige justificativa explícita explicando por que as invariantes estão garantidas e deve ficar encapsulado atrás de uma API segura.

## Documentação

- Todo item público de API ou módulo tem comentário de documentação.
- Comentários explicam o porquê; o código diz o quê.
- Formatos de arquivo, protocolos e contratos citam, no comentário, a referência ou `SPEC` correspondente.
- Um `TODO` registra o motivo e o contexto ou identificador relacionado, quando houver.

## Testes

- Lógica e contratos são escritos preferencialmente com o teste primeiro, usando fixtures e sistemas simulados.
- Adaptadores externos e interface são testados com testes de integração, contratos e validações adequadas à stack.
- Toda implementação de uma mesma interface passa pela mesma bateria de testes de contrato.
- Dados de referência gravados nunca são regenerados automaticamente a partir do código que verificam.

## Regras da stack

### Host Windows (Go)

- O host compila com `CGO_ENABLED=0`. As APIs do Windows são chamadas pelo pacote `syscall`, e as interfaces COM, por
  tabela de métodos ([ADR-0005](../architecture/adr/ADR-0005-host-boundaries-and-packages.md)).
- Código do Windows fica em arquivos `_windows.go` com `//go:build windows`, em `internal/adapters/` ou `cmd/`. Os
  demais pacotes de `internal/` compilam em qualquer sistema.
- `unsafe` só aparece em `internal/adapters/`, em blocos pequenos, atrás de uma função segura e comentados.
- Só `cmd/lazyremote-host` importa `internal/adapters/sendinput`. `scripts/check-test-deps.sh` falha se um teste
  depender dele ([RULE-002](../product/rules.md)).
- Só `internal/adapters/wailsui` importa o Wails, e só ele e `cmd/lazyremote-host` dependem dele: o resto do host não
  conhece a biblioteca da janela. `scripts/check-test-deps.sh` falha fora disso
  ([ADR-0016](../architecture/adr/ADR-0016-windows-window.md)).
- O programa é sempre compilado, executado e conferido pelo `go vet` com `-tags production`, que desliga as ferramentas
  de depuração da página (ADR-0016). Para distribuir, também com `-trimpath -ldflags "-s -w -H windowsgui"`.
- No núcleo (`protocol`, `pairing`, `session`, `input`, `video` e `window`), o tempo vem da porta `clock.Clock`, para
  que prazos sejam testados com relógio simulado.

### Telas da janela do host (HTML, CSS e JavaScript)

- As telas ficam em `host-windows/internal/window/page/` e vão dentro do executável: sem framework, sem `npm` e sem nada
  baixado no uso ([ADR-0016](../architecture/adr/ADR-0016-windows-window.md)).
- Sem script nem estilo escrito no meio do HTML: a política de conteúdo (CSP) da página os recusa.
- Um texto recebido do programa entra na página só como texto (`textContent` ou um atributo), nunca como HTML.
- Só recursos comuns da web. Mandar uma mensagem ao programa, o que muda de um sistema para outro, fica em uma função
  só (`post`, em `app.js`).
- A página não decide nada: desenha o estado que recebe e manda um comando da lista fechada de `internal/window`.
- Os textos visíveis são os da [SPEC-014](../specs/SPEC-014-windows-window.md), letra por letra. Os fixos ficam na
  página; os que têm nome, hora ou número chegam prontos no estado.

### App Android (Kotlin)

- `:protocol` e `:client-core` são módulos JVM, sem Android SDK, e recebem a lógica testável sem aparelho. `:app` fica
  com a interface Compose e os adaptadores do Android
  ([ADR-0006](../architecture/adr/ADR-0006-android-client-architecture.md)).
- `minSdk` 29, porque o TLS 1.3 nativo começa nessa versão
  ([ADR-0004](../architecture/adr/ADR-0004-pairing-and-session-security.md)).
- Textos visíveis ficam em `app/src/main/res/values/strings.xml`. Só ficam no código os nomes de tecla e as unidades
  iguais em qualquer idioma (`Ctrl`, `F1`, `min`, `s`).
- O estado da sessão muda na thread principal, e a escrita no socket sai de uma thread própria (`lazy-remote-send`).

## Formatação e lint

- O formatter do projeto é obrigatório; a configuração fica versionada.
- O lint não pode ter avisos: no app, qualquer aviso faz o build falhar. As versões novas das dependências e um
  Android mais novo que o alvo do app são só informados.
- Qualquer supressão local de lint exige comentário justificando a exceção.
- Comandos exatos no [perfil do projeto](project-profile.md).

## Dependências

- Uma dependência nova precisa de motivo e é avaliada por tamanho, manutenção, licença e segurança.
- Uma dependência só é declarada quando passa a ser usada.
- Configurações de lint e build comuns ficam centralizadas.
- Dependências distribuídas com o produto respeitam as atribuições de licença exigidas, registradas no aviso de
  terceiros (ver [Versionamento](#versionamento)).

## Segurança

- Nenhum segredo, credencial, token ou dado pessoal é versionado ou escrito em log.
- Toda entrada externa é validada antes de ser usada em uma operação.
- Operações irreversíveis seguem a [política de segurança](safety.md).
- Dados reais do usuário nunca são usados em teste; use fixtures sintéticas ou pastas temporárias isoladas.

## Verificações

Antes de cada commit que toca código, formatação e lint; antes de entregar ou integrar, também os testes (no Windows, execute `sh` via Git Bash):

```sh
sh scripts/verify.sh
```

Modos:

- `sh scripts/verify.sh`: verificação completa, antes de integrar;
- `sh scripts/verify.sh -- <argumentos>`: formatação, lint e testes focados;
- `sh scripts/verify.sh --staged`: formatação, lint, checagem de docs e sincronização de adaptadores usada pelo hook.

O hook `.githooks/pre-commit` é ativado uma vez por clone, e vale também para as worktrees do clone:

```sh
git config core.hooksPath .githooks
```

Nunca se contorna o hook com `--no-verify`; uma falha é corrigida ou relatada. Faz parte da Definition of Done de
[process.md](process.md).

## Versionamento

- Versionamento semântico.
- O histórico de mudanças (`CHANGELOG.md`) segue o formato Keep a Changelog, com uma ou duas linhas por mudança
  visível a quem usa ou integra e a especificação citada (`SPEC-xxx`) quando houver. Não copia textos de interface,
  detalhes de implementação nem listas de commits: o detalhe fica na especificação.
- O aviso de terceiros fica em `THIRD_PARTY_NOTICES.md`, na raiz, e é atualizado no commit de versão:
  - escopo: dependências distribuídas com o produto ou executadas em produção, diretas e transitivas; ferramentas
    de desenvolvimento, teste e build ficam de fora;
  - conteúdo mínimo: resumo por licença, tabela componente / versão / licença, e o comando e a data da geração;
  - gerado pelo comando "Aviso de terceiros" do [perfil do projeto](project-profile.md#comandos), nunca à mão;
  - licença desconhecida, copyleft forte ou que exige reproduzir texto ou arquivo NOTICE (por exemplo, Apache-2.0
    com NOTICE, MPL-2.0) vai para decisão do mantenedor antes da liberação da versão.
