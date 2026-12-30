# Visão do produto

<!-- Documento vivo, sem cabeçalho YAML. Preenchido na configuração inicial pela skill project-setup e atualizado
quando o entendimento do produto mudar. -->

## Problema

Controlar rapidamente um computador Windows à distância dentro de casa (para uso pessoal) sem depender de serviços em nuvem, contas externas ou fluxos pensados apenas para desktop — especialmente quando se quer usar o celular com mouse adaptado ao toque e teclado virtual com teclas de atalho de PC.

## Visão

O **Lazy Remote** permite visualizar e controlar um computador Windows pelo celular Android na rede local com baixa latência, oferecendo interação natural por toque (trackpad virtual e toque direto) e teclado virtual completo. Com um teclado e um mouse ligados ao celular, ele serve de tela, sem os botões do aplicativo à vista.

Mais adiante, os papéis deixam de ser fixos: o programa do Windows também vai controlar outros computadores e celulares, e o celular também vai poder ser controlado.

## Objetivos

<!-- Resultados que o produto busca. Cada objetivo recebe um identificador local (O1, O2...) para ser citado pelos
requisitos. -->

| ID | Objetivo |
|---|---|
| O1 | Visualizar a tela do computador Windows em tempo real no aplicativo Android na rede local (LAN) |
| O2 | Controlar o cursor e os cliques do mouse via gestos de toque (modo trackpad e modo toque direto) ou com um mouse ligado ao celular |
| O3 | Enviar texto pelo teclado virtual do Android e acionar teclas/atalhos de PC (`Ctrl`, `Alt`, `Win`, `Esc`, `Tab`, setas), ou usar um teclado ligado ao celular |
| O4 | Conectar de forma simples e segura na rede local usando pareamento por PIN sem servidor externo |

## Usuários

- **Usuário pessoal (mantenedor):** acessa o próprio computador Windows pelo celular Android conectado à mesma rede Wi-Fi/LAN.

## Escopo

- Agente/servidor no Windows (Go) para captura de tela, autenticação local e injeção de eventos de mouse e teclado, com
  janela, ícone ao lado do relógio e avisos.
- Aplicativo Android (Kotlin + Jetpack Compose) para conexão na LAN, exibição do stream da tela, gestos de mouse, teclado virtual com barra de teclas especiais e uso de um teclado e um mouse ligados ao celular.

## Fora do escopo

- Acesso pela internet aberta / servidor de relay na nuvem (na etapa inicial; foco exclusivo em LAN).
- Suporte a Linux ou macOS como host (na etapa inicial; foco exclusivo em Windows).
- Controlar outros computadores e celulares a partir do Windows (na etapa inicial; planejado no [roadmap](roadmap.md#depois)).
- Recursos avançados ainda não decididos (áudio remoto, transferência de arquivos, sessão como Serviço do Windows para UAC) — pendentes de especificação futura.

## Restrições

- Host escrito em Go (`windows/amd64`) sem dependência obrigatória de CGO; JPEG em Go puro como codec padrão e H.264 via `ffmpeg` só por opção explícita ([ADR-0002](../architecture/adr/ADR-0002-video-pipeline.md), [ADR-0009](../architecture/adr/ADR-0009-video-codec-selection.md), [ADR-0010](../architecture/adr/ADR-0010-h264-explicit-option.md)).
- Cliente escrito em Kotlin nativo com Jetpack Compose; textos visíveis em Português (pt-BR).
- Nenhuma operação automática destrutiva ou de injeção real de input (`SendInput`) em testes sem isolamento.

## Métricas de sucesso

<!-- Como saber se os objetivos foram atingidos. Cada métrica deve ser observável. -->

| Objetivo | Métrica | Meta |
|---|---|---|
| O1 | Latência de vídeo na LAN (captura → exibição) | ≤ 100 ms, medido em rede LAN com host cabeado/WiFi 5GHz, resolução 1920×1080, mesma rede sem tráfego concorrente (conforme NFR-001) |
| O2 | Precisão e resposta do controle de cursor (modo trackpad e toque direto) | Erro máximo 5 px entre ponto tocado e pixel clicado em resolução 1920×1080 a 100% de zoom (conforme FR-003) e latência de entrada ≤ 50 ms (conforme NFR-001) |
| O3 | Entrega de caracteres e combinações de teclas especiais sem perda | 0% de perda de eventos de teclado em sessão estável ≥ 30s com taxa ≥ 5 eventos/s (conforme NFR-001) |
| O4 | Tempo e passos para parear celular e PC na mesma rede | Conexão estabelecida em rede local após informar IP/QR Code e PIN |
