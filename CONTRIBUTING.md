# Guia de contribuição

A fonte oficial de verdade está em [`docs/README.md`](docs/README.md), que reúne princípios, processo, arquitetura,
especificações e estratégia de testes para pessoas e agentes de IA.

## Antes de propor mudanças

Leia os [princípios](docs/governance/principles.md), o [processo](docs/governance/process.md) e a
[política de segurança](docs/governance/safety.md). Em resumo:

- **Operação irreversível tem gate:** nenhuma ação que não pode ser desfeita com segurança acontece sem pergunta
  técnica, aviso, cópia/rollback e liberação do mantenedor.
- **Mudança visual tem design aprovado antes do código.**
- **Comportamento novo começa pela especificação.**
- **Toda entrega é revisada por um contribuidor diferente do autor.**
- **A documentação afetada é atualizada no mesmo trabalho.**

## Ambiente de desenvolvimento

Stack, build e comandos exatos estão no [perfil do projeto](docs/governance/project-profile.md#comandos). Para rodar todas
as verificações (no Windows, execute `sh` via Git Bash):

```sh
sh scripts/verify.sh
```

Ative o hook uma vez por clone:

```sh
git config core.hooksPath .githooks
```

## Estrutura do repositório

```text
docs/        Documentação oficial (governança, produto, arquitetura, specs, qualidade)
.agents/     Contratos de papéis, skills e workflows para agentes de IA
scripts/     Verificação, checagem da documentação e sincronização de adaptadores
```

## Verificações obrigatórias

`sh scripts/verify.sh` executa formatação, lint e testes. Modos:

- `sh scripts/verify.sh`: verificação completa, antes de integrar;
- `sh scripts/verify.sh -- <argumentos>`: formatação, lint e testes focados;
- `sh scripts/verify.sh --staged`: formatação, lint, checagem de docs e adaptadores usada pelo hook.

Os comandos exatos vêm de `scripts/verify.conf`, criado a partir de `scripts/verify.conf.example`. Nunca contorne o
hook com `--no-verify`; corrija a falha ou relate.

## Branches e commits

Os nomes das branches estão no [perfil do projeto](docs/governance/project-profile.md#branches):

| Papel | Uso |
|---|---|
| Branch de trabalho | Trabalho do dia a dia |
| Branch principal | Somente versões publicadas |

Commits seguem [Conventional Commits](https://www.conventionalcommits.org/pt-br/v1.0.0/), com descrição em
português e sem emoji:

```
<tipo>(<escopo opcional>): <descrição no imperativo ou no presente>

<corpo opcional>

Refs: <IDs relacionados, quando houver>
```

Tipos usados: `feat`, `fix`, `docs`, `refactor`, `test`, `perf`, `build`, `chore`.

## Revisão

Pull requests têm como destino a branch de trabalho (definida em [project-profile.md](docs/governance/project-profile.md#branches)). A única exceção é o pull request de release, da branch de trabalho para a principal ([versões](docs/governance/process.md#versões)). O template de PR traz o checklist de validação.
Uma entrega só é integrada depois de revisão por um contribuidor diferente do autor.
