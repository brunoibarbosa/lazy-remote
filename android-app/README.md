# Lazy Remote — aplicativo Android

Cliente Android do Lazy Remote (Kotlin + Jetpack Compose). Consome o host Windows de
`host-windows/` pelo protocolo da [SPEC-001](../docs/specs/SPEC-001-session-protocol.md).

## Módulos

| Módulo | Tipo | Conteúdo |
|---|---|---|
| `:protocol` | Kotlin/JVM | Contrato binário da `SPEC-001` (quadros e mensagens). |
| `:client-core` | Kotlin/JVM | Máquina de estados (`ADR-0007`), política de reconexão, coordenadas, zoom/pan do vídeo e reconhecimento de dois dedos, seleção de telas (`ADR-0008`), teclas e modificadores (`SPEC-005`), captura do IME, fila de entrada. |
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
  pelo desktop virtual), desambiguação de dois dedos (`TwoFingerGesture`: pinça, deslocamento
  paralelo ou toque) e testes JVM.
- `:app`: telas de Conectar, PIN, Conectando, Sessão e Sessão encerrada; leitura de QR Code
  com CameraX + ML Kit aceitando somente `IP:porta`; conexão TLS 1.3 com fixação de
  impressão digital por endereço e aviso de computador diferente; vídeo H.264/JPEG em thread
  de decodificação com apenas o quadro mais recente; cursor desenhado sobre o vídeo; barra de
  teclas especiais com `Ctrl`/`Alt`/`Shift`/`Win` (one-shot e travado), `Esc`, `Tab`, `Del`,
  `Backspace`, `Enter`, setas, espaço e `F1`–`F12`, com o toque longo de 350 ms de `SPEC-005`
  e aviso de `Ctrl+Alt+Del`; modos Trackpad e Toque Direto com toque→quadro, duplo toque que
  reaproveita o ponto (SPEC-004), pinça 1×–4× nos **dois** modos de controle (nenhum evento de
  entrada durante a pinça), pan com dois dedos no Toque Direto, rolagem com dois dedos no
  Trackpad (a visualização ampliada acompanha o cursor), botão `"100%"` e deslocamento
  automático de borda; seletor de telas na barra (só com mais de um monitor, desabilitado na
  pausa e na reconexão), selo da fonte, estado "Trocando de tela…", aviso de que o composto é
  visão geral e aviso de tela desconectada (o arrastar é solto antes de `MonitorSelect`); faixa de reconexão com contagem; diálogo de encerramento;
  tela final por motivo com as ações de `SPEC-006`.
- Escritas no socket saem de uma thread própria (`lazy-remote-send`): eventos de entrada
  nascem na thread da interface e não podem bloquear nem violar a política de rede do Android.
  A fila única preserva a ordem dos `seq`. A tela muda para `Ended` antes de o `Close` ser
  enfileirado; ele tem 200 ms para sair antes de o socket ser fechado à força.
- O estado da sessão fica na thread principal. Reconexão (`Reconnector`), cancelamento de
  I/O bloqueante e despedida com prazo ficam em `:client-core`.
- `Close(replaced)` não tem texto especificado: o cliente o trata como queda.
- `:protocol` testa os vetores de `testdata/protocol/`, os mesmos do host Go.
- `android-app/app/src/main/res/values/strings.xml` concentra os textos visíveis em pt-BR.
- O host Windows está em `host-windows/` e é verificado por `scripts/verify.sh`.

## Limitações e pendências conhecidas

- Compilado e testado em 2026-12-11 com JDK 17, Android SDK 35 e Gradle 8.11.1
  (`./gradlew :protocol:test :client-core:test :app:assembleDebug`). O APK de debug é gerado
  em `app/build/outputs/apk/debug/`. Nada foi executado em aparelho real.
- O QR Code depende de câmera e do ML Kit; sem câmera o usuário digita o endereço.
- O caminho H.264 existe no cliente, mas o host em `host-windows/` só implementa JPEG hoje;
  esse caminho (`MediaCodec`, `csd`/Annex B) nunca foi exercitado.
- O protocolo atual não sinaliza "sem captura": a tela mostra carregamento/recuperação, e o
  estado "Não foi possível capturar a tela do computador" de `SPEC-003` fica pendente de um
  sinal definido na `SPEC-001`; o cliente não o deduz por tempo.
- Os limiares de gesto (350 ms, 8/10/12/24 dp), a direção da rolagem e o pan com dois dedos
  são propostas de `SPEC-004` ainda em aprovação; a sensibilidade do trackpad é uma constante
  local (`1.6`) multiplicada pela escala do desktop virtual (1×–3×, faixa a definir na
  validação).
- O seletor de telas, o selo da fonte, o estado "Trocando de tela…" e o aviso de composto
  seguem a proposta da seção Interface da `SPEC-003`, **ainda sem aprovação do mantenedor**
  (PLAN-001/T11): o código existe, mas o design aprovado e a conferência contra ele estão
  pendentes. Nada disso foi visto em aparelho.
- Ao trocar de tela o cliente confia em `MonitorList`/`StreamConfig` do host: se o host
  recusar a seleção (índice obsoleto ou pausa), o aviso "Trocando de tela…" some ao chegar a
  lista com a fonte antiga. Com o monitor exibido removido, a tela volta ao composto e mostra
  "A tela selecionada foi desconectada…".
- O alternador de modo usa só o rótulo: o ícone distinto do design aprovado depende de um
  pacote de ícones que não foi adicionado.
- Ciclo de vida (proposta de `SPEC-006`, ainda sem decisão do mantenedor): em `onStop` o
  app solta botões e modificadores, envia `VideoPause` e libera o `MediaCodec` quando a
  superfície some; em `onStart` retoma com `VideoResume` e `KeyframeRequest`; em `onDestroy`
  (activity finalizando) envia `Close(ended_by_client)` com prazo. Nada disso foi compilado
  nem exercitado em aparelho (`VAL`); a lógica fica no `SessionViewModel`, sem teste.
- Um stream cortado no meio de um quadro é tratado como queda, não como `protocol_error`.
- A lógica do `SessionViewModel` não tem testes: só o que está em `:client-core` e
  `:protocol` é testável sem Android.
- Precisão de 5 px, zoom no aparelho, IME real, `MediaCodec` e TLS contra o host exigem
  validação manual (`VAL`), conforme as especificações.
