# Lazy Remote — aplicativo Android

Cliente Android do Lazy Remote (Kotlin + Jetpack Compose). Consome o host Windows de `host-windows/` pelo protocolo da
[SPEC-001](../docs/specs/SPEC-001-session-protocol.md). O aplicativo e o host precisam ter a mesma versão do protocolo,
hoje a 4: os dois são atualizados juntos.

## Módulos

| Módulo | Tipo | Conteúdo |
|---|---|---|
| `:protocol` | Kotlin/JVM | Contrato binário: quadros e mensagens da SPEC-001 e mensagens da procura da SPEC-012 |
| `:client-core` | Kotlin/JVM | O que se decide sem o Android: o caminho da primeira tela até a sessão e a volta depois de uma queda, a procura e a escolha da conexão, computadores conhecidos e chave do celular; disposição, avisos, gestos, zoom e seta da tela da sessão; teclado virtual, teclas especiais, teclado e mouse ligados ao celular; modo imersivo e configurações |
| `:app` | Android | Telas Compose e adaptadores do Android: conexão TLS, procura em UDP, redes do celular, decodificação do vídeo, câmera, teclas e mouse, Android Keystore e preferências |

Toda a lógica testável sem aparelho fica em `:client-core`, que não depende do Android SDK. Os testes são JVM e nunca
abrem rede real nem enviam entrada real ([RULE-002](../docs/product/rules.md)).

## Como abrir

1. Instale o JDK 17 e o Android SDK (platform 35 e build-tools). O Gradle 8.11.1 do projeto não aceita o JDK 25.
2. Abra a pasta `android-app/` no Android Studio ou aponte o SDK em `local.properties`.
3. Rode os testes JVM e gere o APK:

```sh
./gradlew :protocol:test :client-core:test :app:testDebugUnitTest :app:assembleDebug
```

O Gradle Wrapper está incluído. O APK de debug sai em `app/build/outputs/apk/debug/app-debug.apk`.

O job `android` do CI roda esses mesmos comandos e o lint (`:app:lintDebug`). `scripts/verify.sh` cobre só o host
([estratégia de testes](../docs/quality/test-strategy.md)).

Qualquer aviso do lint faz o lint falhar. As exceções, só informativas, são a falta do ícone
(`MissingApplicationIcon`), as versões novas das dependências (`GradleDependency`) e um Android mais novo que o alvo do
app (`OldTargetApi`), que o lint aponta quando esse Android está instalado na máquina, como no CI. O lint incremental
não percebe uma mudança feita só no `AndroidManifest.xml`; nesse caso, rode
`./gradlew :app:lintAnalyzeDebug --rerun :app:lintReportDebug --rerun`.

## Teclado e mouse ligados ao celular

Durante a sessão, as teclas e o mouse vão para o computador, com o idioma de teclado do Windows
([SPEC-007](../docs/specs/SPEC-007-physical-keyboard-and-mouse.md)). `Ctrl`+`Alt`+`Shift`+`Enter` entra no modo
imersivo, que mostra só a tela do computador, e sai dele ([SPEC-008](../docs/specs/SPEC-008-immersive-mode.md)).

O Android guarda algumas teclas para si, e elas não chegam ao aplicativo:

| No celular | Use no lugar |
|---|---|
| `Win` | `Ctrl`+`Esc`, que abre o Menu Iniciar |
| `Alt`+`Tab` | `Ctrl`+`Alt`+`Tab`; as setas e o `Enter` escolhem a janela |
| `Win` com outra tecla | `Win` na barra de teclas especiais e, depois, a outra tecla no teclado |
| `Ctrl`+Espaço, do Android 10 ao 12 | `Ctrl` na barra de teclas especiais e, depois, o Espaço no teclado |
| PrintScreen, do Android 10 ao 12 | A Ferramenta de Captura do Windows |
| Menu, em celulares Xiaomi | `Shift`+`F10` |

O modo imersivo não tem a barra de teclas especiais: para usá-la, saia dele. Outros fabricantes podem guardar outras
combinações.

## Como o código funciona

O comportamento está nas [especificações](../docs/specs/). Aqui fica o que ajuda a ler o código:

- O estado pertence à thread principal, e as decisões ficam em `:client-core`. `ConnectFlow` leva da tela inicial até a
  sessão, à volta depois de uma queda e ao fim, e diz em `ConnectView` o que mostrar, sem textos. `SessionController` e
  `SessionInput` decidem a tela da sessão.
- Em `:app`, `SessionViewModel` cria as peças e conta ao `ConnectFlow` o que acontece no celular: as redes e o
  aplicativo à vista ou em segundo plano. `SessionWire` cuida da conexão da sessão: lê, escreve e envia o `Ping`.
  `LiveSession` cuida da tela da sessão.
- Conectar tenta todos os endereços ao mesmo tempo (`ConnectionRace`), e segue a primeira conexão em que o computador
  certo prova quem é. A chave do celular só sai por ela: `TlsDialer` pergunta à corrida, no meio do TLS, se a conexão
  segue, antes de apresentar a chave.
- Um Wi-Fi sem internet só recebe a conexão que estiver presa a ele. `PhoneNetworks` acompanha as redes do celular,
  `LocalNetworks` escolhe a de cada endereço, e `TlsDialer` e `SearchSocket` prendem a ela o socket.
- A chave de cada computador nasce, troca e some por uma fila única (`KeyQueue`), na ordem em que foi pedido.
- Só uma thread escreve na rede (`lazy-remote-send`). Os eventos nascem na thread da interface, que o Android proíbe de
  usar a rede, e a fila mantém a ordem dos `seq`.
- Só uma thread decodifica e desenha o vídeo (`lazy-remote-video`), sempre com o quadro mais recente. O Android tira a
  superfície do aplicativo a qualquer momento, e um desenho pela metade deixaria o vídeo preto.
- Ao encerrar, a tela muda antes de o `Close` sair, e ele tem 200 ms para isso.
- `Close(replaced)` não tem texto especificado: o aplicativo o trata como queda.
- `:protocol` confere os vetores de `testdata/protocol/`, os mesmos do host.
- `app/src/main/res/values/strings.xml` concentra os textos visíveis, em pt-BR.

## Limitações e pendências conhecidas

- Os testes em aparelho usaram só um, um Redmi Note 11 com Android 13
  ([VAL-001](../docs/quality/validations/VAL-001-mvp-device-validation.md),
  [VAL-002](../docs/quality/validations/VAL-002-dxgi-capture-validation.md) e
  [VAL-003](../docs/quality/validations/VAL-003-protocol-3-app-on-device.md)). As medições de fps e latência foram
  feitas por USB; falta repetir em Wi-Fi.
- O efeito do mouse e do teclado no Windows ainda exige validação manual (`VAL`).
- Em `:app`, não têm teste automático o vídeo, a câmera, as chaves no Android Keystore e a maior parte da tela da
  sessão, que são conferidos em aparelho (`VAL`). As regras da tela da sessão são testadas em `:client-core`.
- O QR Code depende da câmera; sem ela, o usuário digita o endereço.
- O host envia JPEG por padrão. O H.264 só é usado quando o host inicia com `-codec h264` e tem `ffmpeg`
  ([RES-003](../docs/knowledge/research/RES-003-video-codec-choice.md)). As telas atuais ainda não foram conferidas com
  ele em um aparelho.
- O aplicativo ainda não tem ícone próprio.
- As outras diferenças entre o código e as especificações estão no
  [roadmap](../docs/product/roadmap.md#diferenças-entre-o-código-e-as-especificações).
