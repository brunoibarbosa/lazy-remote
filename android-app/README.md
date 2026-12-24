# Lazy Remote — aplicativo Android

Cliente Android do Lazy Remote (Kotlin + Jetpack Compose). Consome o host Windows de
`host-windows/` pelo protocolo da [SPEC-001](../docs/specs/SPEC-001-session-protocol.md).

## Módulos

| Módulo | Tipo | Conteúdo |
|---|---|---|
| `:protocol` | Kotlin/JVM | Contrato binário da `SPEC-001` (quadros e mensagens). |
| `:client-core` | Kotlin/JVM | Máquina de estados (`ADR-0007`), política de reconexão, coordenadas, zoom e deslocamento do vídeo, gestos da sessão (`SPEC-004`), ação do Voltar do Android (`SPEC-006`), seleção de telas (`ADR-0008`), teclas e modificadores (`SPEC-005`), captura do IME, fila de entrada. |
| `:app` | Android | Telas Compose, câmera/QR, decodificação de vídeo e adaptadores Android. |

Toda a lógica testável sem aparelho fica em `:client-core`, que não depende do Android SDK.
Os testes são JVM e nunca abrem rede real nem enviam entrada real (RULE-002).

## Como abrir

1. Instale o JDK 17 e o Android SDK (platform 35 e build-tools).
2. Abra a pasta `android-app/` no Android Studio ou aponte o SDK em `local.properties`.
3. Rode os testes JVM e gere o APK:

```sh
./gradlew :protocol:test :client-core:test :app:assembleDebug
```

O Gradle Wrapper está incluído (Gradle 8.11.1). O APK de debug sai em
`app/build/outputs/apk/debug/app-debug.apk`.

O job `android` do CI roda esses mesmos comandos e o lint (`:app:lintDebug`). O lint incremental não percebe uma
mudança feita só no `AndroidManifest.xml`; nesse caso, rode
`./gradlew :app:lintAnalyzeDebug --rerun :app:lintReportDebug --rerun`.

## Estado atual

- `:protocol`: contrato e testes JVM escritos.
- `:client-core`: máquina de estados, `ReconnectPolicy` (5 tentativas, esperas de
  0,5/1/2/4/7 s, 3 s por tentativa, teto de 30 s), fila de entrada, tabela fechada de teclas,
  estado dos modificadores (o segundo toque em `Win` solta a tecla e abre o Menu Iniciar;
  travar `Win` é só pelo toque longo), redutor do fluxo de vídeo (primeiro quadro-chave de
  cada configuração e confirmação de que o quadro foi exibido), captura de texto do IME com
  blocos UTF-8 de até 1024 bytes, geometria do modo Toque Direto (retângulo útil, zoom
  1×–4×, pan limitado, cursor→tela), seleção de telas (`ScreenSelection`: lista de monitores,
  fonte efetiva, troca em andamento, tela desconectada, aviso de composto e escala do trackpad
  pelo desktop virtual), gestos da sessão do primeiro dedo na tela ao último que sai
  (`SessionGestures`, com `TwoFingerGesture` para separar pinça, deslizamento e toque de dois
  dedos), ação do Voltar em cada estado (`backAction`) e testes JVM.
- `:app`: telas de Conectar, PIN, Conectando, Sessão e Sessão encerrada; leitura de QR Code
  com CameraX + ML Kit aceitando somente `IP:porta`; conexão TLS 1.3 com fixação de
  impressão digital por endereço e aviso de computador diferente; vídeo H.264/JPEG em thread
  de decodificação com apenas o quadro mais recente; cursor desenhado sobre o vídeo; barra de
  teclas especiais com `Ctrl`/`Alt`/`Shift`/`Win` (one-shot e travado), `Esc`, `Tab`, `Del`,
  `Backspace`, `Enter`, setas, espaço e `F1`–`F12`, com o toque longo de 350 ms de `SPEC-005`
  e aviso de `Ctrl+Alt+Del`; modos Trackpad e Toque Direto (SPEC-004): a tela só entrega os
  toques a `SessionGestures` e executa o que ele decide; botão `"100%"` e deslocamento
  automático de borda; bordas do vídeo reservadas aos gestos, Voltar com confirmação durante a
  sessão e tela do celular sempre ligada nela; seletor de telas na barra (só com
  mais de um monitor, desabilitado na pausa e na reconexão), selo da fonte, estado "Trocando de
  tela…", aviso de que o composto é visão geral e aviso de tela desconectada (o arrastar é solto
  antes de `MonitorSelect`); faixa de reconexão com contagem; diálogo de encerramento; tela final
  por motivo com as ações de `SPEC-006`.
- Escritas no socket saem de uma thread própria (`lazy-remote-send`): eventos de entrada
  nascem na thread da interface e não podem bloquear nem violar a política de rede do Android.
  A fila única preserva a ordem dos `seq`. A tela muda para `Ended` antes de o `Close` ser
  enfileirado; ele tem 200 ms para sair antes de o socket ser fechado à força.
- O estado da sessão fica na thread principal. Reconexão (`Reconnector`), cancelamento de
  I/O bloqueante e despedida com prazo ficam em `:client-core`.
- `Close(replaced)` não tem texto especificado: o cliente o trata como queda.
- `:protocol` testa os vetores de `testdata/protocol/`, os mesmos do host Go.
- `android-app/app/src/main/res/values/strings.xml` concentra os textos visíveis em pt-BR.
- O host Windows está em `host-windows/`. `scripts/verify.sh` cobre só o host; o app é verificado
  pelo job `android` do CI e pelos comandos de "Como abrir"
  ([estratégia de testes](../docs/quality/test-strategy.md)).

## Limitações e pendências conhecidas

- O build exige o JDK 17: o Gradle 8.11.1 não aceita o JDK 25.
- Validado em um único aparelho, um Redmi Note 11 com Android 13
  ([VAL-001](../docs/quality/validations/VAL-001-mvp-device-validation.md) e
  [VAL-002](../docs/quality/validations/VAL-002-dxgi-capture-validation.md)). As medições de fps e
  latência foram feitas por USB; repetir em Wi-Fi está pendente.
- O QR Code depende de câmera e do ML Kit; sem câmera o usuário digita o endereço.
- O host envia JPEG por padrão. O H.264 só é usado quando o host inicia com `-codec h264` e tem
  `ffmpeg`; foi medido no mesmo aparelho
  ([RES-003](../docs/knowledge/research/RES-003-video-codec-choice.md)).
- O protocolo atual não sinaliza "sem captura": a tela mostra carregamento/recuperação, e o
  estado "Não foi possível capturar a tela do computador" de `SPEC-003` fica pendente de um
  sinal definido na `SPEC-001`; o cliente não o deduz por tempo.
- Os limites, a sensibilidade e o sentido da rolagem de `SPEC-004` estão fixos no código; não há
  ajuste na tela.
- O seletor de telas, o selo da fonte, o estado "Trocando de tela…" e o aviso de composto
  seguem o design aprovado pelo mantenedor (seção Interface da `SPEC-003`) e foram conferidos no
  aparelho. A barra da sessão ainda difere desse design: só tem texto, sem ícones, e não recolhe.
- Ao trocar de tela o cliente confia em `MonitorList`/`StreamConfig` do host: se o host
  recusar a seleção (índice obsoleto ou pausa), o aviso "Trocando de tela…" some ao chegar a
  lista com a fonte antiga. Com o monitor exibido removido, a tela volta ao composto e mostra
  "A tela selecionada foi desconectada…".
- Ciclo de vida ([SPEC-006](../docs/specs/SPEC-006-session-termination.md)): em `onStop` o
  app solta botões e modificadores, envia `VideoPause` e libera o `MediaCodec` quando a
  superfície some; em `onStart` retoma com `VideoResume` e `KeyframeRequest`; em `onDestroy`
  (activity finalizando) envia `Close(ended_by_client)` com prazo. A regra da pausa fica em
  `PauseControl`, com testes; o resto fica no `SessionViewModel`, sem teste. Não há registro (`VAL`)
  de que isso tenha sido exercitado no aparelho.
- Um stream cortado no meio de um quadro é tratado como queda, não como `protocol_error`.
- A lógica do `SessionViewModel` não tem testes: só o que está em `:client-core` e
  `:protocol` é testável sem Android.
- O app ainda não tem ícone próprio. O lint só informa isso (`MissingApplicationIcon`) e as versões novas das
  dependências (`GradleDependency`); qualquer outro aviso faz o build falhar.
- A precisão de 5 px e o texto pelo IME do aparelho ainda exigem validação manual (`VAL`),
  conforme as especificações.
