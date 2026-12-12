# Histórico de mudanças — Lazy Remote

Todas as mudanças relevantes do projeto são registradas aqui. O formato segue
[Keep a Changelog](https://keepachangelog.com/pt-BR/1.1.0/) e o projeto usa
[versionamento semântico](https://semver.org/lang/pt-BR/).

## [Unreleased]

### Adicionado

- Protocolo: mensagens `MonitorList` (0x37) e `MonitorSelect` (0x38) no host e no `:protocol`, com vetores de
  referência compartilhados (SPEC-001 v2, ADR-0008).

### Alterado

- Protocolo passa à versão 2. Host e cliente de versões diferentes encerram com `version_incompatible`: os dois
  lados precisam ser atualizados juntos.

### Corrigido

### Removido

### Segurança
