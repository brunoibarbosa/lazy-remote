# Documentação do projeto

Esta pasta é a fonte oficial de verdade do projeto: princípios, processo, produto, arquitetura, especificações e
qualidade. Pessoas e agentes de IA leem os mesmos documentos.

## Por onde começar

- [Princípios de engenharia](governance/principles.md): o que orienta todas as decisões.
- [Processo de desenvolvimento](governance/process.md): fluxo, trilhas, gates, Definition of Ready e Definition of Done.
- [Artefatos](governance/artifacts.md): catálogo, identificadores, estados e rastreabilidade.
- [Segurança](governance/safety.md): o que pode ser executado em ambiente real e como.
- [Padrões de código](governance/coding-standards.md): arquitetura, erros, testes e verificações.
- [Padrões de interface](governance/ui-standards.md): textos, estados, ações, acessibilidade e limites.
- [Perfil do projeto](governance/project-profile.md): stack, comandos, branches e características deste projeto.

## Organização

| Pasta | Conteúdo |
|---|---|
| [`governance/`](governance/) | Como o projeto funciona: princípios, processo, políticas e padrões |
| [`product/`](product/) | O que o produto é e deve fazer: visão, requisitos, regras e roadmap |
| [`architecture/`](architecture/) | Estrutura técnica e decisões arquiteturais (`ADR`) |
| `docs/specs/` | Especificações de funcionalidades e integrações (`SPEC`) |
| `docs/knowledge/` | Pesquisas técnicas (`RES`) |
| [`quality/`](quality/) | Estratégia de testes e relatórios de verificação (`VAL`, em `docs/quality/validations/`) |
| [`templates/`](templates/) | Modelos dos artefatos numerados |
| `docs/assets/` | Imagens usadas pelo README do projeto |

As pastas de artefatos (`docs/specs/`, `docs/architecture/adr/`, `docs/knowledge/research/`, `docs/quality/validations/`)
são criadas quando recebem o primeiro arquivo.

## Idiomas

- Documentos em português.
- Nomes de pastas e arquivos, identificadores e estados dos artefatos em inglês.
- Código e comentários em inglês; textos visíveis do produto no idioma definido no
  [perfil do projeto](governance/project-profile.md).
