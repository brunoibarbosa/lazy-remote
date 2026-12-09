<div align="center">
  <h1>Lazy Remote</h1>
  <p>Aplicativo Android e agente Windows para controle remoto de desktop na rede local usando mouse via touch e teclado virtual.</p>
</div>

## O que é

Aplicativo Android e agente Windows para controle remoto de desktop na rede local usando mouse via touch e teclado virtual.

## Stack e requisitos

Go (host Windows, go1.24+) e Kotlin com Jetpack Compose (app Android).

Plataformas: Windows (host) e Android (cliente), inicialmente em rede local (LAN). Licença: MIT.

## Como começar

```sh
# Pendente: comandos de build e execução serão documentados após criar host-windows/ (Go) e android-app/ (Kotlin/Gradle)
```

## Verificações

O projeto usa um único ponto de verificação:

```sh
scripts/verify.sh
```

Antes de cada commit que toca código, formatação e lint rodam pelo hook versionado. Ative-o uma vez por clone:

```sh
git config core.hooksPath .githooks
```

`scripts/verify.sh -- <argumentos>` roda as verificações rápidas e um teste focado; `scripts/verify.sh --staged` é o
modo usado pelo hook.

## Documentação

- [`docs/`](docs/README.md): fonte oficial de verdade — princípios, processo, produto, arquitetura, especificações,
  planos e qualidade.
- [`.agents/`](.agents/README.md): papéis, skills e workflows para agentes de IA.

## Contribuição

Leia [`CONTRIBUTING.md`](CONTRIBUTING.md) e a [política de segurança](docs/governance/safety.md) antes de propor
mudanças.

## Licença

MIT
