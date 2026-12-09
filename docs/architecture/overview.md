# Visão da arquitetura

<!-- Documento vivo, sem cabeçalho YAML. Preenchido na configuração inicial pela skill project-setup e atualizado
quando uma decisão aceita mudar a estrutura. As decisões ficam nos ADRs em adr/. -->

## Contexto

O **Lazy Remote** é um sistema cliente-servidor para controle remoto de um computador Windows a partir de um dispositivo Android na mesma rede local (LAN), sem infraestrutura externa. O projeto está em estágio inicial (pré-implementação dos módulos `host-windows/` e `android-app/`).

## Componentes

<!-- As partes do sistema e a responsabilidade de cada uma. -->

| Componente | Responsabilidade | Depende de |
|---|---|---|
| `host-windows/` (Go) | Captura de tela no Windows, codificação/envio do stream de vídeo, servidor de rede na LAN, autenticação por PIN/token e injeção de mouse/teclado via Win32 (`SendInput`) | APIs nativas do Windows (`user32.dll`, captura GDI/DXGI); `ffmpeg` opcional para H.264 |
| `android-app/` (Kotlin + Jetpack Compose) | Descoberta/conexão na LAN, decodificação e exibição do vídeo, tradução de gestos touch (trackpad/toque direto) e teclado virtual para eventos do protocolo | Android SDK (`MediaCodec` / `SurfaceView`), rede local |
| Contrato de protocolo (`docs/specs/`) | Formato de mensagens de pareamento, stream de vídeo e eventos de mouse/teclado (a especificar) | Nenhum |

## Fronteiras e contratos

- A comunicação entre `android-app/` e `host-windows/` ocorre exclusivamente na rede local (LAN), mediante protocolo de controle e streaming a ser formalizado em especificação e ADR próprios.
- A captura de tela e a injeção de input no Windows ficam encapsuladas no componente host, atrás de interfaces que permitam testes unitários isolados sem acionar `SendInput` real na sessão do usuário.

## Fluxo de dados

1. **Pareamento/conexão:** o host Windows expõe endereço na LAN e PIN/token local; o app Android autentica a sessão.
2. **Stream de vídeo:** o host captura a tela do Windows, codifica os quadros e envia ao cliente Android, que decodifica e renderiza na tela.
3. **Controle remoto:** toques, gestos de trackpad e teclas do teclado virtual no Android são convertidos em eventos do protocolo, enviados ao host e traduzidos para `SendInput` no Windows.

## Decisões

<!-- ADRs aceitos que condicionam a estrutura. -->

| ADR | Decisão | Estado |
|---|---|---|
| — | Nenhum ADR criado ainda (pendente: definir formato exato do protocolo de transporte/vídeo entre Go e Kotlin) | Pendente |

## Restrições

- Manter o host Go compatível com build sem CGO (`CGO_ENABLED=0`) no Windows.
- O protocolo detalhado de transporte (WebSocket/TCP/UDP, H.264 vs fallback JPEG) e o comportamento da UI ainda estão pendentes de especificação (`SPEC`) e decisão arquitetural (`ADR`) antes da implementação.
- Os comandos finais de build/lint/teste para o módulo Android e a instalação do Android SDK permanecem pendentes até a criação de `android-app/`.
