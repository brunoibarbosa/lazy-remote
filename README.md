<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/assets/readme/abertura-dark.png">
  <img src="docs/assets/readme/abertura-light.png" width="100%" alt="Lazy Remote. O celular Android vira mouse, teclado e tela do computador Windows. Ao lado, a janela do programa no Windows, com uma sessão em andamento, e um celular deitado mostrando a tela do computador.">
</picture>

# Lazy Remote

Use o celular para pausar um vídeo, digitar uma busca ou ver como vai um download sem ir até o computador. São duas
partes: um programa no Windows e o app no Android, com os dois aparelhos na mesma rede local.

![Computador: Windows 10 ou mais novo, 64 bits](docs/assets/readme/selo-windows.svg)
![Celular: Android 10 ou mais novo](docs/assets/readme/selo-android.svg)
![Licença: MIT](docs/assets/readme/selo-licenca.svg)

[Como funciona](#como-funciona) · [Instalação](#instalação) · [Segurança e limites](#segurança-e-limites) ·
[Para quem desenvolve](#para-quem-desenvolve)

## O que faz

- **Mostra a tela do computador no celular.** Todos os monitores de uma vez ou um por vez, com zoom por pinça.
- **Faz do toque um mouse.** Trackpad ou toque direto, com clique, duplo clique, botão direito, arrastar e rolagem.
- **Leva as teclas de PC.** Texto pelo teclado do celular, mais `Ctrl`, `Alt`, `Shift`, `Win`, `Esc`, `Tab`, setas, `F1`
  a `F12` e atalhos prontos, como Copiar, Colar e Trocar de janela.
- **Aceita teclado e mouse de verdade.** Ligados ao celular por Bluetooth ou USB, eles controlam o computador, e o modo
  imersivo deixa só a tela dele à vista.
- **Lembra dos seus computadores.** O app mostra quais estão disponíveis e acha um deles mesmo quando o endereço muda.
- **Avisa quem está no computador.** Janela, ícone ao lado do relógio e aviso do Windows quando um aparelho conecta, com
  botão para encerrar a sessão.

## Como funciona

1. **Abra o Lazy Remote no computador.** A janela mostra um QR Code, um PIN de 6 dígitos e o endereço.
2. **No celular, leia o QR Code e digite o PIN.** Os dois precisam estar na mesma rede local. Se preferir, digite o
   endereço em vez de usar a câmera.
3. **Controle.** A tela do computador aparece no celular, com o trackpad embaixo. Com o celular deitado, a imagem ganha
   espaço e os controles vão para os lados.

## Telas

No computador, a janela para conectar um celular. Ela segue o tema claro ou escuro do Windows.

<p align="center">
  <picture>
    <source media="(max-width: 600px) and (prefers-color-scheme: dark)" srcset="docs/assets/readme/janela-estreita-dark.png">
    <source media="(max-width: 600px)" srcset="docs/assets/readme/janela-estreita-light.png">
    <source media="(prefers-color-scheme: dark)" srcset="docs/assets/readme/janela-dark.png">
    <img src="docs/assets/readme/janela-light.png" width="690" alt="Janela Conectar um celular: QR Code, PIN 482 913, endereço 192.168.0.10:47321, a chave Pedir o PIN em toda sessão e as opções Iniciar com o Windows, Avisar quando um aparelho conectar e Manter o computador acordado durante a sessão.">
  </picture>
</p>

No celular, a tela inicial, com um computador já pareado, e a sessão com o celular em pé.

<p align="center">
  <img src="docs/assets/readme/app-inicio.png" width="300" alt="Tela inicial do app, com a lista Seus computadores: Computador da sala, disponível, e o botão Conectar. Embaixo, Ler QR Code de outro computador e Digitar endereço.">
  <img src="docs/assets/readme/app-sessao.png" width="300" alt="Sessão no app: a tela do computador em cima, o trackpad com a faixa Rolar, os botões Clique esquerdo e Clique direito e, embaixo, Teclado, Atalhos, Trackpad e Modo paisagem.">
</p>

## Instalação

Você precisa de um computador com Windows 10 ou mais novo, de 64 bits, um celular com Android 10 ou mais novo e os
dois na mesma rede local. A janela do programa usa o Microsoft Edge WebView2, que falta em poucos computadores com
Windows 10; neles, o programa diz o que falta.

Cada versão na [página de versões](https://github.com/brunoibarbosa/lazy-remote/releases) traz:

- o aplicativo (APK);
- um ZIP com o programa do Windows (EXE), a licença e o aviso de terceiros;
- o SHA-256 do APK e do ZIP, para conferir o que foi baixado.

Não há aviso de versão nova: é preciso buscar cada uma ali. O aplicativo e o programa do computador são atualizados
juntos; a versão 0.2.0 não conversa com a 0.1.0.

### No celular

Instale o APK. Como ele não vem de uma loja, o Android mostra avisos na instalação. Quem tem o aplicativo de teste,
compilado do código, precisa desinstalá-lo antes e parear de novo.

### No computador

Extraia o ZIP e abra o EXE, que não pede instalador nem administrador.

- **O programa não é assinado.** Na primeira abertura, o Windows diz que protegeu o computador; para abrir, escolha
  executar assim mesmo. Isso se repete a cada versão.
- **Smart App Control.** No Windows 11 com ele ligado, o programa não abre, e não há como liberar só o Lazy Remote: é
  preciso desligar o Smart App Control.
- **Pasta do programa.** O firewall e o início com o Windows guardam o lugar do EXE. Se mudar o arquivo de pasta,
  autorize-o e ligue a opção de novo.

## Segurança e limites

Quem se conecta vê a tela e usa o mouse e o teclado do computador. Pareie só celulares em que você confia.

O que protege:

- **Só a rede local.** O programa aceita apenas conexões de endereços privados ou locais. Não há servidor na nuvem nem
  conta.
- **Conexão cifrada.** TLS 1.3. O app reconhece o computador pelo certificado dele e avisa quando quem responde é outro.
- **PIN.** Tem 6 dígitos, vale por 10 minutos e para um uso. Depois de 5 erros, o endereço de quem tentou fica bloqueado
  por 5 minutos. O PIN é pedido em toda sessão; se preferir, o computador pode pedir só na primeira vez de cada
  celular, e você remove um aparelho autorizado quando quiser.
- **Uma sessão por vez**, que você encerra pelo celular ou pelo computador.

O que saber antes:

- **A primeira conexão é a mais sensível.** Nela, o app aceita o certificado de quem responder. Alguém interferindo na
  rede nesse momento pode se passar pelo computador e obter o PIN. Faça o primeiro pareamento em uma rede em que você
  confia.
- **Não há acesso pela internet**, só pela rede local.
- **Só Windows e Android.** O computador controlado é Windows; o controle é feito pelo app Android.
- **Monitor ligado a outra placa de vídeo** aparece preto em "Todas as telas".
- **Telas protegidas do Windows**, como a de bloqueio e a que pede permissão de administrador, não aparecem no celular
  nem podem ser controladas. `Ctrl`+`Alt`+`Del` não é enviado.
- **Janelas abertas como administrador** ignoram o mouse e o teclado do celular, porque o programa roda sem esse
  privilégio.
- **Não transmite som nem arquivos.**
- **Teclado ligado ao celular:** o Android guarda [algumas teclas](android-app/README.md#teclado-e-mouse-ligados-ao-celular)
  para si.

Para relatar uma falha de segurança, siga a [política de segurança](SECURITY.md).

## Para quem desenvolve

O programa do Windows é escrito em Go (1.26 ou mais novo), e o aplicativo, em Kotlin com Jetpack Compose (JDK 17 e
Android SDK 35).

```sh
# Programa do Windows
cd host-windows
go run -tags production ./cmd/lazyremote-host              # abre a janela; escuta na porta 47321
go run -tags production ./cmd/lazyremote-host -terminal    # só o terminal, para diagnóstico
go test ./...

# Aplicativo Android
cd ../android-app
./gradlew :app:assembleDebug                               # APK em app/build/outputs/apk/debug/
./gradlew :protocol:test :client-core:test :app:testDebugUnitTest
```

Os detalhes de cada parte estão em [`host-windows/README.md`](host-windows/README.md), com as opções do executável, e em
[`android-app/README.md`](android-app/README.md).

`scripts/verify.sh` verifica o programa do Windows, `scripts/check-docs.sh`, a documentação, e o CI verifica os dois e o
aplicativo. No Windows, execute os comandos `sh` pelo Git Bash. Ative o hook de formatação e lint uma vez por clone:

```sh
sh scripts/verify.sh
sh scripts/check-docs.sh
git config core.hooksPath .githooks
```

## Documentação

- [`docs/`](docs/README.md): fonte oficial de verdade, com princípios, processo, produto, arquitetura, especificações e
  qualidade.
- [`CHANGELOG.md`](CHANGELOG.md): o que mudou em cada versão.
- [`.agents/`](.agents/README.md): papéis, skills e workflows para agentes de IA.

## Contribuição

Leia o [guia de contribuição](CONTRIBUTING.md) e a
[política de segurança para operações irreversíveis](docs/governance/safety.md) antes de propor mudanças.

## Licença

[MIT](LICENSE). Os componentes de terceiros e suas licenças estão em
[`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md).
