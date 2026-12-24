---
id: ADR-0013
title: Preferências do aplicativo guardadas no celular
status: Accepted
created: 2026-12-23
updated: 2026-12-24
related: [ADR-0006, ADR-0012, FR-007, FR-009, SPEC-002, SPEC-008, SPEC-010]
superseded_by:
---

# ADR-0013 — Preferências do aplicativo guardadas no celular

## Contexto

A tela de configurações ([FR-009](../../product/requirements.md)) guarda três escolhas do usuário: velocidade do cursor,
tema e modo imersivo automático. Hoje o aplicativo só grava a impressão digital dos computadores pareados, em
`SharedPreferences`, fora das cópias de segurança e da transferência entre celulares
([SPEC-002](../../specs/SPEC-002-connection-pairing-and-session.md#fixação-no-cliente)).

O tema precisa ser conhecido antes do primeiro quadro do aplicativo, para ele não abrir em uma cor e trocar para outra.
Antes desse quadro, o próprio Android desenha uma tela de abertura com o tema declarado no aplicativo, sem passar pelo
código dele. Hoje esse tema é fixo e escuro.

## Problema

Onde guardar as escolhas do usuário, e o que acontece com elas quando ele troca de celular ou esquece um computador?

## Alternativas consideradas

### A. `SharedPreferences`, em arquivo separado do dos computadores

- Vantagens: já usado no projeto, sem biblioteca nova; leitura direta ao abrir o aplicativo; apagar um computador nunca
  toca nas escolhas.
- Desvantagens: o Android recomenda outra biblioteca no lugar dela; a gravação em segundo plano (`apply`) não informa
  uma falha, e a que informa (`commit`) faz a tela esperar.

### B. DataStore

- Vantagens: é a biblioteca que o Android recomenda para preferências.
- Desvantagens: uma dependência a mais; a leitura é assíncrona, e o aplicativo teria de segurar a tela de abertura até
  ela terminar, o que o Android permite.

### C. Não guardar

- Vantagens: nenhum dado novo no celular.
- Desvantagens: o usuário refaz as escolhas a cada abertura, o que anula a tela.

## Decisão

Adotar a **alternativa A**:

1. As escolhas ficam em um arquivo próprio de `SharedPreferences`, separado do que guarda os computadores pareados, e
   são gravadas em segundo plano (`apply`).
2. Só entram escolhas feitas pelo usuário na tela de configurações. Nada sobre o uso, os computadores ou os aparelhos
   ligados ao celular é gravado ali, e nada é enviado ao computador.
3. O que falta no arquivo, ou tem um valor desconhecido, conta como o padrão.
4. O arquivo fica fora das cópias de segurança e da transferência entre celulares, como tudo o que o aplicativo guarda.
5. A leitura e a gravação ficam atrás de uma porta em `:client-core`, com a implementação em `:app`.
6. A tela de abertura segue o tema do celular. Do Android 12 em diante, a escolha do tema também é informada ao sistema
   (`UiModeManager.setApplicationNightMode`), que guarda a própria cópia e a usa na abertura; `"Igual ao do celular"`
   corresponde a `MODE_NIGHT_AUTO`. O arquivo do item 1 continua valendo quando os dois discordam.

## Justificativa

- São três valores simples, lidos ao abrir e gravados raramente. O que o DataStore oferece a mais não compensa a
  dependência.
- Manter uma regra só para as cópias de segurança evita que um dado novo vá para a nuvem por descuido.

## Consequências

- Mais simples: outra escolha entra no mesmo arquivo, com o próprio padrão, sem outro ADR.
- Mais difícil: em um celular novo, as escolhas voltam ao padrão.
- Uma falha de gravação não aparece para o usuário: a escolha vale até o aplicativo fechar.
- No Android 10 e no 11, quem escolhe um tema diferente do tema do celular vê uma troca de cor ao abrir.
- **Falta confirmar** no aparelho: a cor da tela de abertura com um tema diferente do tema do celular. A documentação
  diz que ela acompanha a escolha, mas não descreve `MODE_NIGHT_AUTO` como "seguir o celular"; isso está no código do
  Android 12, 13 e 15.
- Guardar algo que o usuário não escolheu, ou trocar de tecnologia, pede um novo ADR.

## Referências

- [FR-007 e FR-009](../../product/requirements.md).
- [ADR-0006](ADR-0006-android-client-architecture.md), [ADR-0012](ADR-0012-physical-keyboard-and-mouse.md) (decisão 7).
- [SPEC-010](../../specs/SPEC-010-app-settings.md).
- Documentação do Android: [SharedPreferences](https://developer.android.com/training/data-storage/shared-preferences),
  [apply e commit](https://developer.android.com/reference/android/content/SharedPreferences.Editor),
  [DataStore](https://developer.android.com/topic/libraries/architecture/datastore),
  [tela de abertura](https://developer.android.com/develop/ui/views/launch/splash-screen),
  [tema dentro do aplicativo](https://developer.android.com/develop/ui/views/theming/darktheme) e
  [`setApplicationNightMode`](https://developer.android.com/reference/android/app/UiModeManager).
- Código do Android 13:
  [UiModeManagerService](https://github.com/aosp-mirror/platform_frameworks_base/blob/android-13.0.0_r1/services/core/java/com/android/server/UiModeManagerService.java).
