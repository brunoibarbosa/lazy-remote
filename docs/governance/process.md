# Processo de desenvolvimento

Este documento define como o trabalho acontece no projeto, do entendimento do problema até a evolução do que já foi
entregue. Vale igualmente para pessoas e agentes de IA. Os identificadores, estados e regras de cada artefato estão
em [artifacts.md](artifacts.md).

## Papéis humanos

| Papel | Responsabilidade |
|---|---|
| Mantenedor | Define prioridades, aprova artefatos, libera gates e decide em caso de conflito |
| Contribuidor | Qualquer pessoa ou agente que produz ou revisa artefatos seguindo este processo |

Os papéis exercidos por agentes em orquestração são definidos em [`.agents/roles/`](../../.agents/README.md).

## Ciclo de trabalho

```
Entendimento e Especificação -> [Arquitetura] -> [Planejamento] -> Implementação e Testes -> Revisão e Validação -> Evolução
```

O fluxo não é rígido nem linear: descobertas na implementação atualizam a especificação (ou geram um novo ADR) antes de
prosseguir, e o tamanho da cerimônia acompanha a trilha escolhida.

### 1. Entendimento e Especificação

- Entender o problema, escopo, fora de escopo e riscos. Se houver dúvida técnica relevante, registrar uma pesquisa (`RES`).
- Atualizar os documentos vivos de produto quando surgirem novos objetivos, requisitos ou regras (`docs/product/vision.md`, `requirements.md`, `rules.md`).
- Escrever ou atualizar a especificação (`SPEC`) com comportamento esperado, cenários e critérios de aceite verificáveis (`AC-n`).
- Se houver mudança visual, desenhar e registrar a aprovação do mantenedor na seção **Interface** da `SPEC` antes de implementar.

### 2. Arquitetura (quando aplicável)

- Necessária apenas quando a mudança exige decisão estrutural difícil de reverter ou contraria uma decisão existente.
- Registrar alternativas, decisão e consequências em um `ADR` e atualizar `docs/architecture/overview.md`.

### 3. Planejamento de execução

- Para entregas com múltiplas etapas ou divisão de tarefas, criar um `PLAN` em `docs/plans/active/` (estilo ExecPlan: escopo, estratégia, passos verificáveis, riscos e critério de conclusão).
- Planos não são rastreadores ao vivo permanentes nem fonte de verdade do produto. Ao encerrar a entrega, o conhecimento durável fica em `SPEC`/`ADR`/código e o plano é movido para `docs/plans/completed/` (`Done` ou `Cancelled`).

### 4. Implementação e Testes

- Implementar de forma incremental, escrevendo testes automatizados (preferencialmente teste primeiro para regras e contratos) ligados aos critérios de aceite da `SPEC`.
- Rodar `sh scripts/verify.sh` e atualizar a documentação afetada no mesmo trabalho.
- Se a implementação revelar comportamento não previsto, atualizar a `SPEC` antes de consolidar o código.

### 5. Revisão e Validação

- Toda entrega é revisada por um contribuidor diferente do autor (pessoa ou agente de outro fornecedor/modelo quando aplicável).
- Quando a validação exigir conferência em ambiente real, passar pelo gate de operação irreversível e registrar o relatório `VAL`.
- Com os critérios verificados e aprovados, a `SPEC` passa a `Implemented`.

### 6. Evolução

- Registrar dívida técnica, prioridades e próximos passos em [`docs/product/roadmap.md`](../product/roadmap.md).

## Trilhas

Nem todo trabalho precisa passar por todas as etapas. A trilha é escolhida pelo risco e pelo tamanho da mudança.

| Trilha | Quando usar | Exigências |
|---|---|---|
| Completa | Funcionalidade nova, integração nova, mudança de comportamento relevante | `SPEC` aprovada (`ADR` se estrutural, `PLAN` quando multi-etapa), testes, revisão e atualização de docs |
| Curta | Correção ou ajuste dentro de uma especificação existente | Reprodução com teste, correção, revisão e atualização da `SPEC` se algum detalhe mudar |
| Mínima | Texto, refatoração sem mudança de comportamento, atualização de dependência | Apenas a Definition of Done |

Na dúvida entre duas trilhas, usar a mais completa.

## Gates

Gates são pontos que exigem liberação explícita do mantenedor, independentemente da trilha.

| Gate | Quando | Exige |
|---|---|---|
| Operação irreversível | Ação que não pode ser desfeita com segurança (gravação em equipamento, produção, migração, exclusão, envio externo) | Pergunta técnica específica, aviso do que vai mudar, cópia/rollback e liberação do mantenedor ([safety.md](safety.md)) |
| Mudança visual | Qualquer alteração de tela, componente, ícone, cor ou texto da interface | Design aprovado antes do código, registrado na especificação |
| Decisão estrutural | Decisão difícil de reverter ou que contraria um ADR | ADR aceito |
| Versão | Publicação de uma versão | Definition of Done geral e aprovação do mantenedor |

## Definition of Ready

Uma tarefa está pronta para implementação quando:

- na trilha completa, a especificação relacionada está `Approved` (e o plano está definido quando multi-etapa);
- nas trilhas curta e mínima, o escopo está claro e sem mudança de requisito não combinada;
- os gates aplicáveis foram liberados;
- não há dúvida aberta que impeça o trabalho.

## Definition of Done

Uma entrega está concluída quando:

- o comportamento atende aos critérios de aceite da especificação (quando aplicável);
- o código compila e `sh scripts/verify.sh` passa (formatação, lint e testes);
- `sh scripts/check-docs.sh` e `sh scripts/sync-agent-adapters.sh --check` passam;
- a documentação afetada foi atualizada no mesmo trabalho;
- nenhuma operação irreversível aconteceu sem o gate correspondente;
- o trabalho foi revisado por um contribuidor diferente do autor.

## Aprovação

O mantenedor aprova um artefato alterando o seu estado em um commit (ou aprovando o PR que contém essa mudança), depois
da revisão por um contribuidor diferente do autor.

## Branches e commits

Os nomes exatos ficam no [perfil do projeto](project-profile.md#branches):

| Papel | Uso |
|---|---|
| Branch de trabalho | Trabalho do dia a dia |
| Branch principal | Somente versões publicadas: recebe o merge da branch de trabalho e a tag `vX.Y.Z` |

Mensagens de commit seguem [Conventional Commits](https://www.conventionalcommits.org/pt-br/v1.0.0/), com a
descrição em português e sem emoji:

```
<tipo>(<escopo opcional>): <descrição no imperativo ou no presente>

<corpo opcional>

Refs: <IDs relacionados, quando houver>
```

Tipos usados: `feat`, `fix`, `docs`, `refactor`, `test`, `perf`, `build`, `chore`.
