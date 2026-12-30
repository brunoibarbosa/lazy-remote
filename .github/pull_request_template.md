## Descrição das alterações

Descreva o objetivo deste Pull Request, os módulos alterados e as referências aplicáveis (`SPEC` ou `ADR`).

## Checklist de validação

- [ ] `sh scripts/verify.sh` passa (formatação, lint e testes).
- [ ] `sh scripts/check-docs.sh` e `sh scripts/sync-agent-adapters.sh --check` passam.
- [ ] Nenhuma operação irreversível fora do gate (`docs/governance/safety.md`).
- [ ] Design aprovado previamente em caso de mudança visual (`docs/governance/process.md`).
- [ ] A documentação afetada em `docs/` foi atualizada no mesmo trabalho.
- [ ] Nenhum segredo, dado pessoal ou arquivo local/temporário foi incluído.
- [ ] O Pull Request tem como destino a branch de trabalho (a principal só no pull request de release).
- [ ] Entrega pronta para revisão por contribuidor diferente do autor.
