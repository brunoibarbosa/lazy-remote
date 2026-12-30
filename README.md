<div align="center">
  <h1>Lazy Remote</h1>
  <p>Aplicativo Android e agente Windows para controle remoto de desktop na rede local usando mouse via touch e teclado virtual.</p>
</div>

## O que é

Aplicativo Android e agente Windows para controle remoto de desktop na rede local usando mouse via touch e teclado virtual.

Ao abrir o programa no Windows, aparece uma janela com o QR Code, o PIN e os endereços do computador, para o celular
conectar, e um ícone fica ao lado do relógio.

## Stack e requisitos

Go (host Windows, go1.26+) e Kotlin com Jetpack Compose (app Android). A janela do Windows usa o Microsoft Edge
WebView2, que falta em poucos computadores com Windows 10; neles, o programa diz o que falta.

Plataformas: Windows (host) e Android (cliente), inicialmente em rede local (LAN). Licença: MIT.

## Como instalar

Cada versão na página de versões do repositório no GitHub traz o aplicativo (APK), um ZIP com o programa do Windows
(EXE), a licença e o aviso de terceiros, e o SHA-256 do APK e do ZIP, para conferir o que foi baixado. Não há aviso de
versão nova: é preciso buscar cada uma ali.

Nesta atualização, o aplicativo e o programa do Windows precisam ser da mesma versão: a 0.2.0 não conversa com a 0.1.0.

**No celular.** Instale o APK. Como ele não vem de uma loja, o Android mostra avisos na instalação. Quem tem o
aplicativo de teste, compilado do código, precisa desinstalá-lo antes e parear de novo.

**No computador.** Extraia o ZIP e abra o EXE, que não pede instalador nem administrador.

- O programa não é assinado. Na primeira abertura, o Windows diz que protegeu o computador; para abrir, escolha
  executar assim mesmo. Isso se repete a cada versão.
- No Windows 11 com o Smart App Control ligado, o programa não abre, e não há como liberar só ele: é preciso desligar o
  Smart App Control.
- O firewall e o início com o Windows guardam o lugar do EXE. Se mudar o arquivo de pasta, autorize-o e ligue a opção
  de novo.

## Como começar

```sh
# Host Windows (Go 1.26+)
cd host-windows
go run -tags production ./cmd/lazyremote-host              # abre a janela; escuta na porta 47321
go run -tags production ./cmd/lazyremote-host -terminal    # só o terminal, para diagnóstico
go test ./...

# App Android (JDK 17 + Android SDK 35)
cd android-app
./gradlew :app:assembleDebug     # APK em app/build/outputs/apk/debug/
./gradlew :protocol:test :client-core:test :app:testDebugUnitTest
```

As opções do host (`-terminal`, `-tray`, `-port`, `-codec` e `-pin`) estão em [`host-windows/README.md`](host-windows/README.md#opções-do-executável).

## Verificações

`scripts/verify.sh` verifica o host. Os testes do app rodam pelo último comando de "Como começar", e a documentação,
por `scripts/check-docs.sh`. O CI verifica os três. No Windows, execute os comandos `sh` pelo Git Bash:

```sh
sh scripts/verify.sh
sh scripts/check-docs.sh
```

Antes de cada commit que toca código, formatação e lint rodam pelo hook versionado. Ative-o uma vez por clone:

```sh
git config core.hooksPath .githooks
```

`sh scripts/verify.sh -- <argumentos>` roda as verificações rápidas e um teste focado; `sh scripts/verify.sh --staged` é
o modo usado pelo hook.

## Documentação

- [`docs/`](docs/README.md): fonte oficial de verdade — princípios, processo, produto, arquitetura, especificações e
  qualidade.
- [`.agents/`](.agents/README.md): papéis, skills e workflows para agentes de IA.

## Contribuição

Leia [`CONTRIBUTING.md`](CONTRIBUTING.md) e a [política de segurança](docs/governance/safety.md) antes de propor
mudanças.

## Licença

[MIT](LICENSE). Os componentes de terceiros e suas licenças estão em
[`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md).
