# Roadmap do produto

<!-- Documento vivo, sem cabeçalho YAML. Prioridades e próximos ciclos de evolução definidos pelo mantenedor. -->

## Agora

O código e os testes de todos os itens estão prontos. Os quatro primeiros foram conferidos no aparelho
([VAL-003](../quality/validations/VAL-003-protocol-3-app-on-device.md)) e com entrada real no Windows
([VAL-004](../quality/validations/VAL-004-real-input-on-windows.md)). O quinto
([VAL-005](../quality/validations/VAL-005-known-computers-on-device.md)) e o sexto
([VAL-006](../quality/validations/VAL-006-app-icon-on-device.md)) foram conferidos no aparelho, e o sétimo, no
computador ([VAL-007](../quality/validations/VAL-007-windows-window-on-computer.md)). As três primeiras conferências
deixaram critérios atendidos em parte. Falta completá-los e conferir um computador ligado por Wi-Fi e o vídeo em H.264.
O que mudou está no [histórico de mudanças](../../CHANGELOG.md).

- **Correções do app e do host:** gestos, teclado do celular, pausa, Voltar do Android, lint e CI do app, volta à sessão
  depois de uma queda no meio de uma mensagem, imagem na troca de monitor, rolagem horizontal e revogação.
- **Teclado e mouse ligados ao celular e modo imersivo** ([FR-006 e FR-007](requirements.md)):
  [SPEC-007](../specs/SPEC-007-physical-keyboard-and-mouse.md), [SPEC-008](../specs/SPEC-008-immersive-mode.md) e
  [ADR-0012](../architecture/adr/ADR-0012-physical-keyboard-and-mouse.md).
- **Tela da sessão e configurações do app** ([FR-008 e FR-009](requirements.md)):
  [SPEC-009](../specs/SPEC-009-session-screen.md), [SPEC-010](../specs/SPEC-010-app-settings.md) e
  [ADR-0013](../architecture/adr/ADR-0013-app-preferences.md).
- **PIN em toda sessão ou só na primeira vez, conforme o computador** ([FR-010](requirements.md)):
  [SPEC-011](../specs/SPEC-011-authorized-phones.md) e
  [ADR-0014](../architecture/adr/ADR-0014-authorized-phones.md).
- **Computador reconhecido e volta depois da queda** ([FR-001 e FR-011](requirements.md)):
  [SPEC-012](../specs/SPEC-012-known-computers.md), [SPEC-002](../specs/SPEC-002-connection-pairing-and-session.md) e
  [ADR-0015](../architecture/adr/ADR-0015-computer-identity-and-search.md). O app acha o computador mesmo com o endereço
  trocado, o QR Code leva mais de um endereço e, depois de uma queda, o app espera a rede voltar. O protocolo passa à
  versão 4: o host e o app são atualizados juntos. Entram também o aviso certo para um mouse que se apresenta como
  teclado ([SPEC-008](../specs/SPEC-008-immersive-mode.md)) e um leitor de QR Code de código aberto no lugar do leitor
  do Google.
- **Ícone do aplicativo** ([FR-012](requirements.md)): [SPEC-013](../specs/SPEC-013-app-icon.md).
- **Janela do programa do Windows** ([FR-013](requirements.md)), com ícone ao lado do relógio e avisos:
  [SPEC-014](../specs/SPEC-014-windows-window.md) e
  [ADR-0016](../architecture/adr/ADR-0016-windows-window.md).

## Próximo

Em ordem de prioridade:

- **Diferenças entre o código e as especificações**, na [tabela abaixo](#diferenças-entre-o-código-e-as-especificações).
- **Medição de desempenho:** corrigir a base de tempo da latência de vídeo, hoje menor que a real, calcular a latência e
  a perda de entrada no app e repetir a medição por Wi-Fi ([NFR-001](requirements.md)).
- **Proteção do host:** limitar a memória que um aparelho sem PIN consegue ocupar e gravar um log sem dados pessoais.
- **Vídeo adaptável:** bitrate dinâmico, descarte por fila, codificação só das regiões alteradas, escala automática
  quando a rede aperta e alvo de fps adaptativo (45–60) conforme a decodificação medida no aparelho.
- **Conexão:** avisar o computador também quando o cancelamento em "Conectando" cruza com a resposta dele, o que hoje o
  deixa ocupado por até 30 s, e manter a tela escolhida depois de reconectar.
- **Evolução:** troca automática de monitor ao cruzar a borda e áudio.
- **Confirmações em aberto:** lista na
  [visão da arquitetura](../architecture/overview.md#pendências-de-confirmação).

## Depois

- **O programa do Windows também como controlador:** controlar outros computadores e celulares a partir dele, como o
  aplicativo do celular controla o computador hoje. Para ser controlado, o celular precisa mostrar a própria tela e
  receber toques e teclas de outro aparelho.
- **Manutenção:** detector de corrida no CI do host, atualização automática das dependências de Go e do app, código sem
  uso, comentários em português e identificadores de documentos no código, e a biblioteca de QR Code do host, cuja
  última versão é de 2020.
- **Velocidade do cursor durante a sessão:** hoje, no desenho das configurações, mudar a velocidade pede encerrar a
  sessão ([SPEC-010](../specs/SPEC-010-app-settings.md)) e, se o computador pedir, usar outro PIN.
- **Entrada sem PIN mais protegida:** pedir a digital no celular antes de entrar, como opção do aplicativo, e conferir
  um mesmo código nas duas telas no primeiro pareamento ([ADR-0014](../architecture/adr/ADR-0014-authorized-phones.md)).
- **Parear com um computador encontrado na rede:** a tela tem design. Depende da conferência do mesmo código nas duas
  telas, porque qualquer aparelho pode dizer que tem o nome do computador
  ([SPEC-012](../specs/SPEC-012-known-computers.md)).
- **Android 17:** com o `targetSdk` 37, o app inteiro precisa pedir a permissão de rede local, também para o endereço
  digitado e o QR Code ([RES-008](../knowledge/research/RES-008-finding-the-computer-on-the-local-network.md), E8).
- Bloqueio por faixa IPv6 /64 na autenticação ([SPEC-002](../specs/SPEC-002-connection-pairing-and-session.md)).
- Eventual suporte a mais de uma sessão simultânea, se virar requisito ([ADR-0004](../architecture/adr/ADR-0004-pairing-and-session-security.md)).

## Diferenças entre o código e as especificações

O comportamento especificado continua valendo; falta o código chegar a ele.

| Especificação | O que falta |
|---|---|
| [SPEC-001](../specs/SPEC-001-session-protocol.md) | Aceitar endereços IPv6 de link local, hoje recusados por causa da zona |
| [SPEC-002](../specs/SPEC-002-connection-pairing-and-session.md) | No leitor de QR Code, aviso quando a câmera não abre: hoje o visor fica preto, e a especificação ainda não define o texto |
| [SPEC-003](../specs/SPEC-003-screen-streaming.md), captura | Cursor em ritmo próprio (AC-6; hoje segue o vídeo); não descartar um JPEG já codificado (AC-2); seguir o monitor que só mudou de resolução (hoje aparece como desconectado); monitor girado (a confirmar); monitor que muda de lugar sem mudar a área total (a confirmar se o Windows avisa); monitor de outra placa de vídeo, que fica preto em "Todas as telas" |
| [SPEC-003](../specs/SPEC-003-screen-streaming.md), avisos | Aviso de tela protegida com captura só por GDI, em que hoje aparece o de falha de captura (AC-11); avisos de inicialização, como o de captura em modo compatível, que o terminal apaga |
| [SPEC-003](../specs/SPEC-003-screen-streaming.md), H.264 | Montar quadros que o `ffmpeg` entrega em partes ([RES-004](../knowledge/research/RES-004-ffmpeg-output-framing.md)); não perder quadros já codificados, no host e no app (AC-2); começar cada conexão e cada troca de monitor com um quadro-chave (AC-4; hoje a imagem demora até 1 s); voltar ao JPEG se o `ffmpeg` falhar; anunciar os dois formatos; `KEY_LOW_LATENCY` no decodificador |
| [SPEC-003](../specs/SPEC-003-screen-streaming.md) e [SPEC-004](../specs/SPEC-004-touch-cursor-control.md), medição | Base de tempo de `capture_us`, que faz a latência de vídeo sair menor que a real; latência e perda de entrada calculadas no app |
| [SPEC-003](../specs/SPEC-003-screen-streaming.md), testes | Teste automático de que o host para de chamar o `Capturer` com o vídeo pausado (AC-10), hoje conferido por leitura do código; teste do prazo de 30 quadros para o quadro-chave em H.264 (AC-4) |
| [SPEC-006](../specs/SPEC-006-session-termination.md) | Término forçado de um `ffmpeg` travado; teste automático da liberação do decodificador de vídeo no fim da sessão (AC-1 e AC-6), hoje conferida por leitura do código; teste automático do fechamento dos adaptadores quando o host encerra (AC-5), hoje conferido por leitura do código |
| [SPEC-007](../specs/SPEC-007-physical-keyboard-and-mouse.md) | Teste automático de que `Ctrl`+`Alt`+`Shift`+`Enter` envia `ReleaseAll` (AC-12), hoje conferido por leitura do código |
| SPEC-004 a SPEC-006, diagnóstico | Registrar, sem dados pessoais, a falha ao ler o cursor, os eventos recusados e a falha ao liberar o `MediaCodec` |
