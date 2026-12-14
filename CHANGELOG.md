# Histórico de mudanças — Lazy Remote

Todas as mudanças relevantes do projeto são registradas aqui. O formato segue
[Keep a Changelog](https://keepachangelog.com/pt-BR/1.1.0/) e o projeto usa
[versionamento semântico](https://semver.org/lang/pt-BR/).

## [Unreleased]

## [0.1.0] - 2026-12-13

### Adicionado

- Protocolo: mensagens `MonitorList` (0x37) e `MonitorSelect` (0x38) no host e no `:protocol`, com vetores de
  referência compartilhados (SPEC-001 v2, ADR-0008).

- Host: captura multitelas. Enumeração de monitores (`EnumDisplayMonitors`, sem CGO), captura GDI da região do
  desktop virtual (composto ou monitor individual), `MonitorList` antes de `StreamConfig`, `MonitorSelect`, volta ao
  composto quando o monitor exibido some, cursor e entrada no desktop virtual (`MOUSEEVENTF_VIRTUALDESK`) (ADR-0008,
  SPEC-003, SPEC-004).
- Android: seletor de telas, selo da fonte, estado "Trocando de tela…", aviso do composto, e pinça de 1× a 4× nos
  dois modos de controle como transformação local do vídeo (ADR-0008, SPEC-003, SPEC-004).

### Alterado

- Porta `Capturer` do host passa a capturar uma região (`Capture(region)`); `DesktopSize` sai da porta e a geometria
  vem de `DisplaySource`.
- Protocolo passa à versão 2. Host e cliente de versões diferentes encerram com `version_incompatible`: os dois
  lados precisam ser atualizados juntos.

### Corrigido

### Removido

### Segurança
