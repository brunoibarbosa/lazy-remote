# Lazy Remote — aplicativo Android

Cliente Android do Lazy Remote (Kotlin + Jetpack Compose).

## Módulos

| Módulo | Tipo | Conteúdo |
|---|---|---|
| `:protocol` | Kotlin/JVM | Contrato binário da `SPEC-001` (quadros e mensagens). |
| `:client-core` | Kotlin/JVM | Máquina de estados (`ADR-0007`), política de reconexão, coordenadas e fila de entrada. |
| `:app` | Android | Interface Compose e adaptadores Android. |

## Como abrir

1. Instale o Android SDK e o Android Studio.
2. Abra a pasta `android-app/` no Android Studio e sincronize o Gradle.
3. Rode os testes JVM com `./gradlew :protocol:test :client-core:test`.

## Estado atual

- `:protocol` e `:client-core` com testes JVM escritos (dependentes do SDK/Gradle para executar).
- `:app` com a Activity mínima; as telas aprovadas em `docs/specs/` ainda serão implementadas.
- O host Windows está em `host-windows/` e é verificado por `scripts/verify.sh`.

Nenhuma versão de dependência foi validada neste ambiente: ajuste-as ao sincronizar com o SDK.
