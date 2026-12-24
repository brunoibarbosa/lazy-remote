# Roadmap do produto

<!-- Documento vivo, sem cabeçalho YAML. Prioridades e próximos ciclos de evolução definidos pelo mantenedor. -->

## Agora

- **Correções do app e do host:** gestos, teclado do celular, pausa, Voltar do Android, lint e CI do app, volta à sessão
  depois de uma queda no meio de uma mensagem, imagem na troca de monitor, rolagem horizontal e revogação. Código e
  testes prontos; falta conferir no aparelho (`VAL`). O que mudou está no
  [histórico de mudanças](../../CHANGELOG.md).
- **Teclado e mouse ligados ao celular e modo imersivo** ([FR-006 e FR-007](requirements.md)): o mantenedor aprovou em
  2026-12-24 a decisão ([ADR-0012](../architecture/adr/ADR-0012-physical-keyboard-and-mouse.md)) e o comportamento das
  especificações ([SPEC-007](../specs/SPEC-007-physical-keyboard-and-mouse.md) e
  [SPEC-008](../specs/SPEC-008-immersive-mode.md)). Antes do código faltam seis experimentos no aparelho
  ([RES-005](../knowledge/research/RES-005-android-physical-keyboard-and-mouse.md#experimentos)), que respondem às
  perguntas ainda abertas nelas. O protocolo passa à versão 3: o host e o app são atualizados juntos. O teclado e o
  mouse vêm primeiro; o modo imersivo vem com a tela nova da sessão, porque o botão dele fica nela.
- **Tela da sessão e configurações do app** ([FR-008 e FR-009](requirements.md)): o mantenedor aprovou em 2026-12-24 as
  telas e o comportamento da [SPEC-009](../specs/SPEC-009-session-screen.md) e da
  [SPEC-010](../specs/SPEC-010-app-settings.md), e o [ADR-0013](../architecture/adr/ADR-0013-app-preferences.md). O que
  muda nas outras especificações está [abaixo](#mudanças-nas-especificações-com-as-telas-novas).
- **PIN em toda sessão ou só na primeira vez, conforme o computador** ([FR-010](requirements.md)): o mantenedor aprovou
  em 2026-12-24 a decisão, com os riscos ([ADR-0014](../architecture/adr/ADR-0014-authorized-phones.md)), e a
  [SPEC-011](../specs/SPEC-011-authorized-phones.md). Antes do código falta o experimento no aparelho
  ([RES-006](../knowledge/research/RES-006-android-keystore-client-key.md#experimento-no-aparelho)). Muda o protocolo:
  vale entregar junto com o teclado e o mouse, em uma versão só.
- **Outras telas novas:** têm design, e falta especificar o comportamento: computadores pelo nome e encontrados na rede
  e, no Windows, janela, bandeja e avisos.

## Próximo

Em ordem de prioridade:

- **Diferenças entre o código e as especificações**, na [tabela abaixo](#diferenças-entre-o-código-e-as-especificações).
- **Medição de desempenho:** corrigir a base de tempo da latência de vídeo, hoje menor que a real, calcular a latência e
  a perda de entrada no app e repetir a medição por Wi-Fi ([NFR-001](requirements.md)).
- **Proteção do host:** limitar a memória que um aparelho sem PIN consegue ocupar, impedir que o computador suspenda
  durante a sessão, atualizar o endereço exibido quando a rede muda e gravar um log sem dados pessoais. Uma tecla que o
  Windows se recusa a soltar durante uma tela protegida continua apertada se a conexão cair ali; a
  [SPEC-007](../specs/SPEC-007-physical-keyboard-and-mouse.md#no-host) corrige.
- **Vídeo adaptável:** bitrate dinâmico, descarte por fila, codificação só das regiões alteradas, escala automática
  quando a rede aperta e alvo de fps adaptativo (45–60) conforme a decodificação medida no aparelho.
- **Conexão:** avisar o computador ao cancelar em "Conectando", que hoje o deixa ocupado por até 30 s, e manter a tela
  escolhida depois de reconectar.
- **Evolução:** troca automática de monitor ao cruzar a borda e áudio.
- **Confirmações em aberto:** lista na
  [visão da arquitetura](../architecture/overview.md#pendências-de-confirmação).

## Depois

- **Antes de publicar uma versão:**
  - **Pendente, a pedido do mantenedor em 2026-12-24:** decidir se o leitor de QR Code do Google continua. Ele traz dez
    componentes com [termos próprios](../governance/project-profile.md#comandos). A recomendação é trocá-lo por uma
    biblioteca de código aberto.
  - Incluir no aviso de terceiros o texto das licenças que exigem a cópia (Apache-2.0 e a BSD da libyuv, que vem dentro
    do CameraX); hoje há só o link.
  - Desenhar o ícone do app.
- **Manutenção:** detector de corrida no CI do host, atualização automática das dependências de Go e do app, código sem
  uso, comentários em português e identificadores de documentos no código, e a biblioteca de QR Code do host, cuja
  última versão é de 2020.
- **Velocidade do cursor durante a sessão:** hoje, no desenho das configurações, mudar a velocidade pede encerrar a
  sessão ([SPEC-010](../specs/SPEC-010-app-settings.md)) e, se o computador pedir, usar outro PIN.
- **Entrada sem PIN mais protegida:** pedir a digital no celular antes de entrar, como opção do aplicativo, e conferir
  um mesmo código nas duas telas no primeiro pareamento ([ADR-0014](../architecture/adr/ADR-0014-authorized-phones.md)).
- Bloqueio por faixa IPv6 /64 na autenticação ([SPEC-002](../specs/SPEC-002-connection-pairing-and-session.md)).
- Eventual suporte a mais de uma sessão simultânea, se virar requisito ([ADR-0004](../architecture/adr/ADR-0004-pairing-and-session-security.md)).

## Mudanças nas especificações com as telas novas

Estes documentos mudam junto com o código da SPEC-009 e da SPEC-010:

| Documento | O que muda |
|---|---|
| [SPEC-001](../specs/SPEC-001-session-protocol.md) | O cliente envia `Ping` a cada segundo, com ou sem tráfego, para medir a conexão |
| [SPEC-002](../specs/SPEC-002-connection-pairing-and-session.md) | Interface no design novo: engrenagem, câmera negada, QR Code de outro programa, endereço próprio, PIN e reconexão |
| [SPEC-003](../specs/SPEC-003-screen-streaming.md) | A Interface passa à SPEC-009: a barra única, o selo da fonte e os selos com dica deixam de existir. A imagem ampliada cresce sobre as barras neutras. Com o teclado aberto no modo paisagem, 100% continua sendo o tamanho de antes, e a imagem acompanha o cursor |
| [SPEC-004](../specs/SPEC-004-touch-cursor-control.md) | Interface; limites da imagem ampliada; o mesmo 100% com o teclado aberto no modo paisagem; gestos também na área de trackpad, com a pinça em volta do cursor; reserva das bordas no modo retrato e, no modo paisagem, só com o teclado aberto; com um botão de clique apertado, só o deslize de um dedo vale; o mesmo botão apertado em mais de um lugar; nada é enviado em Toque direto na falha de captura; a velocidade escolhida multiplica a sensibilidade |
| [SPEC-005](../specs/SPEC-005-virtual-keyboard.md) | Interface; no modo paisagem, a imagem mantém o tamanho com o teclado aberto; mudar de modo de tela e abrir a lista de telas, o painel de atalhos ou um diálogo fecham o teclado |
| [SPEC-006](../specs/SPEC-006-session-termination.md) | Interface; o Voltar fecha antes a lista de telas, o painel de atalhos ou o teclado |

## Diferenças entre o código e as especificações

O comportamento especificado continua valendo; falta o código chegar a ele.

| Especificação | O que falta |
|---|---|
| [SPEC-001](../specs/SPEC-001-session-protocol.md) | Aceitar endereços IPv6 de link local, hoje recusados por causa da zona; no app, responder `Pong`, enviar `Ping` só quando não há tráfego, aceitar `Ping` antes da autenticação e enviar `Close(protocol_error)` ao fim do `seq` |
| [SPEC-002](../specs/SPEC-002-connection-pairing-and-session.md) | Confirmar antes de "Esquecer e parear de novo"; texto exato de endereço inválido; rótulos do PIN e nome do computador em "Esquecer" para leitor de tela; ícone no aviso de computador diferente; no leitor de QR Code, aviso quando a câmera não abre (hoje o visor fica preto) e contraste do texto de erro (3,2:1) |
| [SPEC-003](../specs/SPEC-003-screen-streaming.md), captura | Cursor em ritmo próprio (hoje segue o vídeo); não descartar um JPEG já codificado; seguir o monitor que só mudou de resolução (hoje aparece como desconectado); monitor girado (a confirmar); monitor de outra placa de vídeo, que fica preto em "Todas as telas" |
| [SPEC-003](../specs/SPEC-003-screen-streaming.md), avisos | Falha de captura, que exige um sinal novo na SPEC-001; tela abaixo de 1280×720; ícone no aviso de tela protegida, e o aviso com captura só por GDI; avisos de inicialização que o terminal apaga |
| [SPEC-003](../specs/SPEC-003-screen-streaming.md), H.264 | Montar quadros que o `ffmpeg` entrega em partes ([RES-004](../knowledge/research/RES-004-ffmpeg-output-framing.md)); não perder quadros já codificados, no host e no app; começar cada conexão e cada troca de monitor com um quadro-chave (hoje a imagem demora até 1 s); voltar ao JPEG se o `ffmpeg` falhar; anunciar os dois formatos; `KEY_LOW_LATENCY` no decodificador |
| [SPEC-003](../specs/SPEC-003-screen-streaming.md) e [SPEC-004](../specs/SPEC-004-touch-cursor-control.md), medição | Base de tempo de `capture_us`, que faz a latência de vídeo sair menor que a real; latência e perda de entrada calculadas no app |
| [SPEC-003](../specs/SPEC-003-screen-streaming.md), barra da sessão | Ícones e recolhimento; dependem das telas novas |
| [SPEC-004](../specs/SPEC-004-touch-cursor-control.md) | Juntar os movimentos pendentes na fila de saída (AC-8); mostrar o nível de zoom ao fim da pinça; não interromper um arrastar quando um aviso muda a altura do vídeo (na [SPEC-009](../specs/SPEC-009-session-screen.md), os avisos ficam sobre o vídeo) |
| [SPEC-005](../specs/SPEC-005-virtual-keyboard.md) | "Esc" em vez de "Escape"; teclas com menos de 48 dp |
| [SPEC-006](../specs/SPEC-006-session-termination.md) | Em `Reconnecting`, "Encerrar sessão" sem pergunta; término forçado de um `ffmpeg` travado; foco inicial no título da tela final |
| SPEC-004 a SPEC-006, diagnóstico | Registrar, sem dados pessoais, a falha ao ler o cursor, os eventos recusados e a falha ao liberar o `MediaCodec` |
| Testes do app | Critérios sem teste automático, conferidos por leitura do código ou no aparelho, porque a lógica está em `:app`: SPEC-001 AC-10 e AC-18 (o app inicia a reconexão); SPEC-002 AC-9, AC-10 e AC-11; SPEC-003 AC-8, AC-9 e AC-23; SPEC-004 AC-9, AC-15, AC-16 e AC-26; SPEC-006 AC-1 e AC-6. Ela precisa ir para `:client-core` |
