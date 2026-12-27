# Requisitos do produto

<!-- Documento vivo, sem cabeçalho YAML. Consolida os requisitos funcionais (FR) e não funcionais (NFR) sem status manual por item: o histórico e a evolução ficam no Git e nas especificações. -->

## Como registrar

- Use identificadores sequenciais estáveis (`FR-001`, `NFR-001`) e nunca reaproveite um número removido.
- Cada item deve ser verificável e ligado a um objetivo da [visão do produto](vision.md) (`O1`, `O2`...), sem descrever implementação.
- Em requisitos não funcionais (`NFR`), registre sempre métrica, condição de medição e limite aceitável.
- Formato aceito para validação automática: linha de tabela começando com `| FR-001 |` (ou `| NFR-001 |`) ou subseção `### FR-001 — Título` (ou `### NFR-001 — Título`).

## Requisitos funcionais

### FR-001 — Conexão local na LAN

#### Requisito

O produto deve permitir que o cliente Android se conecte ao servidor Windows hospedeiro na mesma rede local (LAN) por
IP/porta informado manualmente ou lendo um QR Code com até três endereços do computador, com pareamento por PIN numérico
de 6 dígitos gerado e exibido pelo hospedeiro. O computador mostra os endereços que tem, também depois de uma mudança de
rede. O PIN tem validade de 10 minutos ou até a primeira conexão bem-sucedida. O bloqueio após falhas é específico por
endereço IP do cliente.

#### Motivação

Atende ao objetivo O4 da visão: "Conectar de forma simples e segura na rede local usando pareamento por PIN sem servidor externo". Este requisito é fundamental para estabelecer a conexão inicial entre os dispositivos de forma autônoma.

#### Critérios de verificação

- O hospedeiro Windows gera e exibe um PIN numérico de 6 dígitos e os endereços de conexão local (IP:porta em texto).
- O hospedeiro Windows opcionalmente exibe um QR Code contendo apenas até três endereços de conexão local, com a porta,
  sem o PIN nem outro dado.
- Quando a rede do computador muda, os endereços e o QR Code mostrados mudam, sem reiniciar o programa nem trocar o PIN.
- O cliente Android permite inserção manual do endereço de conexão (IP:porta) ou leitura do QR Code. Com mais de um
  endereço no QR Code, ele usa o que responder.
- A leitura do QR Code funciona sem internet, e o leitor não envia nada para fora do celular.
- O cliente Android exibe campo para informar o PIN de 6 dígitos recebido do hospedeiro.
- A conexão só é estabelecida quando o PIN informado pelo cliente é igual ao PIN do hospedeiro. A exceção é o celular
  que o computador já autorizou, descrita no FR-010.
- Após 5 tentativas inválidas consecutivas, o hospedeiro bloqueia novas tentativas por 5 minutos; o bloqueio é específico por endereço IP do cliente; após 5 minutos, o host zera o contador de tentativas falhas daquele IP.
- Um PIN expirado (mais de 10 minutos desde a geração) ou já usado em uma conexão bem-sucedida é recusado em uma nova tentativa.
- A conexão funciona exclusivamente via rede local (sem dependência de internet ou serviços externos).
- O processo de pareamento não requer cadastro ou autenticação prévia em servidores externos.

#### Observações

- O QR Code contém apenas endereços do computador na LAN; o PIN é informado separadamente pelo usuário.
- Um computador já usado é reconhecido quando o endereço muda, como diz o FR-011.
- O PIN serve apenas para autenticação no momento do pareamento.
- O PIN expira 10 minutos após ser gerado ou imediatamente após a primeira conexão bem-sucedida; depois disso, o hospedeiro precisa gerar um novo PIN.

### FR-002 — Transmissão e visualização de tela contínua

#### Requisito

O produto deve transmitir as telas do computador hospedeiro Windows em tempo real para o cliente Android, permitindo
visualizar todas as telas ao mesmo tempo (**modo Composto**) ou uma tela individual por vez (**modo Monitor
individual**), com ≥ 20 fps durante a sessão ativa, preservando a proporção original da região transmitida. No modo
Monitor individual, a transmissão deve suportar resoluções de tela padrão de no mínimo 1280×720, com suporte a
1920×1080 recomendado por monitor. O cursor deve acompanhar o **desktop virtual**, podendo atravessar de uma tela para
outra.

#### Motivação

Atende ao objetivo O1 da visão: "Visualizar a tela do computador Windows em tempo real no aplicativo Android na rede
local (LAN)". Esta funcionalidade é o núcleo do produto, permitindo ao usuário ver o que está sendo exibido no
computador. O modo Composto mostra o layout de todas as telas; o modo Monitor individual preserva a legibilidade de
texto e a precisão de controle ao usar a resolução nativa da tela escolhida.

#### Critérios de verificação

- As telas do Windows são transmitidas para o Android enquanto a sessão está ativa (≥ 20 fps conforme NFR-001).
- A transmissão ocorre exclusivamente na rede local (LAN).
- O usuário pode iniciar e interromper a visualização da tela.
- O modo Composto mostra todas as telas em um único quadro, preservando a posição relativa do desktop virtual e
  preenchendo em preto as áreas sem monitor.
- O modo Monitor individual mostra a tela escolhida, com seleção explícita pelo cliente.
- A proporção original da região transmitida (aspect ratio) é preservada na visualização.
- No modo Monitor individual, a transmissão suporta resoluções de tela padrão: 1280×720 como mínimo e 1920×1080
  recomendado, por monitor.
- No modo Composto, a imagem é uma visão geral e não é ampliada além da resolução do desktop virtual; quando o quadro
  composto ficar abaixo de 1280×720 por monitor, a interface informa que o modo individual é o caminho para leitura.
- Texto, ícones e elementos da interface são visíveis no modo Monitor individual de um monitor 1920×1080, com o Windows
  em escala 100% e sem zoom local (ler texto de 12 pt a 100% de zoom com sucesso).
- O cursor recebido atravessa as telas no modo Composto, sem sumir na fronteira entre monitores.

#### Observações

- A latência e taxa de atualização são medições que entram em NFR-001.
- "100% de zoom" significa o quadro ajustado à área de vídeo (fit), conforme registrado no
  [ADR-0008](../architecture/adr/ADR-0008-multi-monitor-capture.md); o zoom local por pinça é de 1,0× a 4,0× e não
  altera a resolução transmitida.
- A interpretação multitelas e a medição por monitor no modo individual foram aprovadas pelo mantenedor em 2026-12-11,
  junto com o [ADR-0008](../architecture/adr/ADR-0008-multi-monitor-capture.md).

### FR-003 — Controle de cursor e cliques via toque

#### Requisito

O produto deve permitir ao usuário controlar o cursor, cliques (esquerdo, direito, duplo) e arrastar por gestos touch
no dispositivo Android, suportando modo Trackpad e modo Toque Direto, conforme definido no glossário, com precisão de
erro máximo de 5 pixels entre o ponto tocado e o pixel clicado no host (medida em resolução 1920×1080 a 100% de zoom,
no modo Monitor individual de um monitor 1920×1080). O controle vale sobre o **desktop virtual** (modo Composto ou
Monitor individual), e a **pinça** deve dar zoom na visualização do vídeo nos dois modos de controle, sem alterar a
resolução do host.

#### Motivação

Atende ao objetivo O2 da visão: "Controlar o cursor e os cliques do mouse via gestos de toque (modo trackpad e modo
toque direto)". Este requisito permite que o usuário interaja com a interface do computador usando a tela do celular;
a pinça nos dois modos e o controle sobre o desktop virtual completam o uso com múltiplos monitores.

#### Critérios de verificação

### Modo Trackpad
- Deslizar 1 dedo move o cursor relativamente na tela do host, inclusive atravessando monitores no modo Composto.
- Toque simples na tela = clique esquerdo na posição atual do cursor.
- Dois toques rápidos consecutivos (intervalo máximo 300ms) = duplo clique.
- Toque com 2 dedos na tela = clique direito.
- Deslizar com 2 dedos na tela, com a visualização a 100% = rolagem (scroll) vertical ou horizontal.
- Pinça com 2 dedos = zoom local da visualização entre 1,0× e 4,0×, sem enviar eventos de entrada ao host.
- Toque longo + deslizar = arrastar (drag) com o cursor.

### Modo Toque Direto
- Toque direto na posição mapeada da tela remota realiza clique esquerdo naquela coordenada.
- Suporte a gesto de pinça para zoom local na visualização (sem alterar a resolução do host).
- Com a visualização ampliada, o toque é convertido considerando o zoom e o deslocamento correntes.
- Suporte a rolar a visualização movendo a câmera quando o cursor chega às bordas da tela exibida.

### Ambos os modos
- A pinça não altera `StreamConfig`, codec, taxa de quadros nem resolução do host.
- Com a visualização ampliada, deslizar com 2 dedos move a imagem, sem enviar eventos de entrada ao host
  ([ADR-0011](../architecture/adr/ADR-0011-two-finger-pan-when-zoomed.md)).
- No modo Composto, a posição do cursor e o clique usam a geometria do desktop virtual, com origem possivelmente
  negativa.
- Trocar de tela ou de modo durante um arrastar solta o botão esquerdo antes da troca, sem deixar botão preso.

#### Observações

- A precisão (erro máximo 5 px) está definida neste FR-003 e é medida no modo Monitor individual de um monitor
  1920×1080 a 100% de zoom; no modo Composto a precisão é proporcional à escala e registrada em validação separada.
- O tempo de resposta dos gestos está definido no NFR-001.
- A ampliação do requisito para pinça nos dois modos e controle sobre o desktop virtual foi aprovada pelo mantenedor em
  2026-12-11, junto com o [ADR-0008](../architecture/adr/ADR-0008-multi-monitor-capture.md).

### FR-004 — Entrada de texto via teclado virtual e teclas especiais

#### Requisito

O produto deve permitir ao usuário digitar texto através de um teclado virtual no Android e acionar teclas e modificadores do PC (Ctrl, Alt, Shift, Win, Esc, Tab, Backspace, Enter, Del, setas direcionais e F1–F12).

#### Motivação

Atende ao objetivo O3 da visão: "Enviar texto pelo teclado virtual do Android e acionar teclas/atalhos de PC (`Ctrl`, `Alt`, `Win`, `Esc`, `Tab`, setas)". Este requisito permite que o usuário digite texto e use atalhos do teclado no computador host.

#### Critérios de verificação

- O cliente Android exibe teclado virtual com letras, números, pontuação e símbolos comuns.
- O teclado virtual transmite caracteres alfanuméricos para o Windows hospedeiro sem perda.
- Modificadores de teclado são suportados: Ctrl, Alt, Shift, Win.
- Teclas especiais obrigatórias são transmitidas: Esc, Tab, Backspace, Enter, Del, setas direcionais (↑, ↓, ←, →).
- Teclas de função F1–F12 são acionadas e transmitidas para o host.
- 100% dos comandos de teclado são confirmados e entregues ao host (0% de perda de eventos).

#### Observações

- A entrega de caracteres e combinações sem perda é medição que entra em NFR-001.

### FR-005 — Encerramento de sessão remota

#### Requisito

O produto deve permitir o encerramento explícito da sessão remota tanto pelo cliente Android quanto pelo hospedeiro Windows em até 1 segundo, interrompendo a transmissão, fechando os canais de rede e liberando os recursos de comunicação.

#### Motivação

Atende ao objetivo O4 da visão e à regra de segurança RULE-001, garantindo o encerramento seguro da sessão e a liberação de recursos do sistema.

#### Critérios de verificação

- O cliente Android possui uma opção para encerrar sessão.
- O hospedeiro Windows aceita comando ou ação local para encerrar sessão remota ativa imediatamente.
- O encerramento pela interface do usuário é processado em até 1 segundo.
- Após o encerramento, a transmissão de tela é interrompida.
- A entrada de teclado e controle do cursor são desativados após encerramento.
- Recursos de rede da sessão são liberados: nenhuma conexão ativa permanece aberta após 1 segundo no host e no cliente; no host, a porta de escuta permanece aberta em modo de espera (`Waiting`) após encerramento ou revogação da sessão para permitir novo pareamento sem reiniciar o processo, e é fechada em até 1 segundo quando o processo do host é encerrado.

#### Observações

- A autenticação local e revogação imediata são regras que entram em RULE-001.

### FR-006 — Teclado e mouse ligados ao celular

#### Requisito

O produto deve permitir controlar o computador com um teclado e um mouse ligados ao celular, por Bluetooth ou USB, como
se estivessem ligados ao computador. Os controles por toque continuam disponíveis.

#### Motivação

Atende aos objetivos O2 e O3 da visão. Com um teclado e um mouse, o celular serve de tela, e o usuário trabalha como em
um computador comum, sem depender de gestos nem do teclado virtual.

#### Critérios de verificação

- Mover o mouse leva o cursor do computador ao ponto indicado na imagem, com erro máximo de 5 pixels nas condições do
  FR-003.
- Os botões esquerdo, direito e do meio clicam e arrastam, e a roda rola nos dois eixos.
- Letras, dígitos, símbolos e acentos do teclado chegam sem perda, conforme o idioma do teclado configurado no
  computador.
- `Ctrl`, `Alt` e `Shift` valem enquanto estão apertados, em atalhos e em cliques.
- `Esc`, `Tab`, Backspace, `Enter`, `Del`, Insert, Home, End, Page Up, Page Down, setas e `F1` a `F12` funcionam.
- Nenhuma tecla ou botão continua apertado no computador depois que o aparelho é desligado, o aplicativo perde o foco, a
  conexão cai ou a sessão termina.
- As teclas que o Android guarda para si e o que usar no lugar delas estão na documentação do aplicativo.

#### Observações

- A latência e a perda de eventos seguem o NFR-001.
- Ficam de fora canetas, controles de jogo e teclas de mídia.

### FR-007 — Modo imersivo

#### Requisito

O produto deve oferecer um modo de sessão que mostra só a tela do computador, sem controles do aplicativo nem barras do
Android, com uma saída sempre disponível.

#### Motivação

Atende aos objetivos O1, O2 e O3 da visão. Quem usa um teclado e um mouse ligados ao celular não precisa dos botões na
tela, e a imagem do computador pode ocupar o espaço deles.

#### Critérios de verificação

- O usuário entra no modo por um botão da sessão, com ou sem teclado e mouse ligados.
- Quando um teclado ou um mouse é ligado ao celular durante a sessão, o aplicativo oferece o modo.
- No modo, a tela mostra só a imagem do computador e os avisos de estado da sessão.
- O Voltar do Android e um atalho do teclado saem do modo sem encerrar a sessão.
- Os controles voltam quando o último teclado ou mouse é desligado.
- Uma opção, desligada por padrão, faz a sessão entrar no modo sozinha quando há teclado ou mouse ligado.

#### Observações

- O modo muda só a tela. O que o teclado, o mouse e o toque fazem está no FR-003, no FR-004 e no FR-006.
- Depende também do [ADR-0012](../architecture/adr/ADR-0012-physical-keyboard-and-mouse.md).

### FR-008 — Controles de toque da sessão

#### Requisito

O produto deve oferecer, durante a sessão, controles de toque organizados para o celular em pé (modo retrato) e deitado
(modo paisagem), com o vídeo no maior espaço que cabe junto deles.

#### Motivação

Atende aos objetivos O1, O2 e O3 da visão. Com o celular em pé, o vídeo ocupa pouca altura, e o espaço de baixo serve de
trackpad ao alcance dos polegares. Rolar com a imagem ampliada, arrastar e usar atalhos comuns deixam de depender de
gestos difíceis ou do teclado.

#### Critérios de verificação

- O usuário passa de um modo para o outro virando o celular ou por um botão da sessão, sem encerrar a sessão nem perder
  a tela escolhida, o zoom e o modo de controle.
- No modo retrato, há uma área de trackpad fora do vídeo e botões de clique esquerdo e direito, que servem também para
  arrastar.
- Um controle rola a página com a imagem em qualquer zoom, sempre que há altura para ele na tela.
- Copiar, colar, desfazer, selecionar tudo, trocar de janela, ver as tarefas, mostrar a área de trabalho e abrir o Menu
  Iniciar pedem um toque cada, com o painel de atalhos aberto.
- O usuário sabe se a conexão está boa, lenta ou caída.
- Nenhum controle fica embaixo do recorte da câmera nem tem área de toque menor que 48 dp.

#### Observações

- Os gestos sobre o vídeo continuam no FR-003, e o teclado, no FR-004.

### FR-009 — Configurações do aplicativo

#### Requisito

O produto deve permitir ajustar o aplicativo do celular e lembrar as escolhas do usuário, sem enviá-las ao computador
nem a serviços externos.

#### Motivação

Atende ao objetivo O2 da visão, porque a velocidade do cursor depende do gosto de cada um e do tamanho do celular. As
licenças de terceiros precisam acompanhar o aplicativo.

#### Critérios de verificação

- O usuário escolhe a velocidade do cursor, o tema (claro, escuro ou igual ao do celular) e se o modo imersivo começa
  sozinho.
- As escolhas valem na hora e continuam depois de fechar e de atualizar o aplicativo.
- As licenças de terceiros e a versão do aplicativo podem ser vistas sem rede.

#### Observações

- A forma de guardar as escolhas está no [ADR-0013](../architecture/adr/ADR-0013-app-preferences.md).

### FR-010 — PIN conforme a escolha do computador

#### Requisito

O computador acessado deve decidir se um celular precisa de um PIN em toda sessão ou só na primeira vez que se conecta.
O aplicativo segue essa escolha e não oferece como mudá-la.

#### Motivação

Atende ao objetivo O4 da visão. Quem usa o mesmo celular todo dia pode dispensar a ida até o computador para ler um PIN,
e quem prefere conferir cada acesso continua com um PIN por sessão.

#### Critérios de verificação

- A escolha é feita no programa do computador e vale para todos os celulares.
- Com o PIN em toda sessão, nenhuma sessão nova começa sem um PIN.
- Com o PIN só na primeira vez, um celular que entra com um PIN começa as sessões seguintes sem ele. Um celular que
  ainda não entrou assim precisa do PIN.
- O usuário do computador vê os celulares que entram sem PIN e pode remover qualquer um. O removido volta a precisar do
  PIN.
- Com o PIN só na primeira vez, 20 PINs errados em 5 minutos, somando todos os aparelhos, fazem o computador recusar
  PINs por 5 minutos. Os celulares autorizados continuam entrando.
- Antes de encerrar a sessão, o aplicativo informa se será preciso um novo PIN para voltar.

#### Observações

- O mantenedor decidiu em 2026-12-24 que a escolha é do computador acessado.
- A forma de reconhecer o celular está no [ADR-0014](../architecture/adr/ADR-0014-authorized-phones.md).

### FR-011 — Computador reconhecido quando o endereço muda

#### Requisito

O produto deve reconhecer, no cliente Android, um computador já usado, mesmo quando o endereço dele muda, voltar a ele
sem o usuário informar o endereço novo e dizer quais computadores conhecidos estão na rede.

#### Motivação

Atende ao objetivo O4 da visão. Em uma rede com endereço automático, o endereço do computador pode mudar de um dia para
o outro, e conectar de novo não deve depender de o usuário descobrir o endereço novo.

#### Critérios de verificação

- Depois de o endereço do computador mudar, o usuário conecta pela mesma entrada da lista, sem digitar o endereço nem
  ler o QR Code.
- Um celular autorizado continua entrando sem PIN depois da mudança, pela mesma entrada da lista.
- Cada computador aparece uma só vez na lista, com qualquer número de endereços.
- Quando o usuário escolhe um computador conhecido, o aplicativo não trata outro como ele: quem não prova ser ele não
  recebe o PIN, a chave do celular nem comandos.
- A lista diz se cada computador conhecido está na rede e, quando não está, quando foi visto pela última vez.
- O reconhecimento funciona só na rede local, sem internet, servidor externo nem configuração no roteador.

#### Observações

- Para o aplicativo, um computador com um certificado novo é outro computador.
- Parear com um computador achado na rede fica de fora.
- O mantenedor pediu o reconhecimento em 2026-12-25.
- A forma de reconhecer e de achar o computador está no
  [ADR-0015](../architecture/adr/ADR-0015-computer-identity-and-search.md), e o comportamento, na
  [SPEC-012](../specs/SPEC-012-known-computers.md).

### FR-012 — Ícone do aplicativo

#### Requisito

O aplicativo Android deve ter um ícone próprio, com o desenho inteiro em qualquer forma de recorte usada pelo aparelho.

#### Motivação

Atende ao objetivo O4 da visão: achar o aplicativo no celular é o primeiro passo para conectar. Sem um ícone, o Android
mostra um desenho genérico no lugar.

#### Critérios de verificação

- O ícone aparece na tela inicial, na lista de aplicativos e, do Android 12 em diante, ao abrir o aplicativo.
- Com os ícones temáticos do Android, o desenho aparece em uma cor só, sem as partes se juntarem.
- O desenho é original, sem marca de terceiros.

#### Observações

- O desenho, as camadas e as cores estão na [SPEC-013](../specs/SPEC-013-app-icon.md).

### FR-013 — Janela do programa do Windows

#### Requisito

O programa do Windows deve ter uma janela para conectar um celular, acompanhar e encerrar a sessão, cuidar dos aparelhos
autorizados e escolher as opções. Fora da janela, um ícone ao lado do relógio e um aviso do Windows dizem se há alguém
controlando o computador.

#### Motivação

Atende ao objetivo O4 da visão. O terminal depende da fonte e do tamanho para mostrar o QR Code, some no meio das outras
janelas e pede teclas que ninguém conhece. Quem deixa o computador ligado precisa saber, de relance, se há uma sessão.

#### Critérios de verificação

- Sem abrir um terminal, o usuário vê o PIN e o QR Code, encerra a sessão, remove um aparelho e muda as opções.
- Com a janela fechada, o programa continua pronto para conectar, e o ícone diz se há uma sessão.
- O usuário é avisado quando um aparelho conecta, e pode encerrar a sessão pelo aviso.
- O programa pode abrir junto com o Windows, se o usuário escolher.
- As escolhas continuam valendo depois de fechar e abrir o programa.

#### Observações

- O mantenedor decidiu em 2026-12-27 que a janela entra na versão 0.2.0 e aprovou as telas no mesmo dia.
- O terminal continua, para diagnóstico.
- A tecnologia da janela está no [ADR-0016](../architecture/adr/ADR-0016-windows-window.md), e o comportamento, na
  [SPEC-014](../specs/SPEC-014-windows-window.md).
- O programa do Windows como controlador de outros aparelhos fica para depois ([roadmap](roadmap.md#depois)).

## Requisitos não funcionais

### NFR-001 — Responsividade e latência interativa na rede local

#### Requisito

O produto deve oferecer responsividade e latência interativa adequadas para controle remoto na rede local, com desempenho perceptível e aceitável para o usuário.

#### Medida

| Métrica | Condição de medição | Limite |
|---|---|---|
| Latência de vídeo (captura → exibição) | Medição entre captura de tela no host (Windows) e exibição no cliente Android usando timestamps instrumentados; rede LAN com host cabeado ou Wi-Fi 5GHz, cliente Android no mesmo roteador Wi-Fi 5GHz sem tráfego concorrente pesado, resolução 1920×1080 a 60 Hz | ≤ 100 ms |
| Latência de entrada (toque → injeção) | Medição do tempo entre toque/gesto no cliente e injeção de evento no Windows hospedeiro; mesma condição de rede que latência de vídeo | ≤ 50 ms |
| Taxa de quadros de vídeo | Quadro médio exibido por segundo durante transmissão contínua em 1920×1080 | ≥ 20 fps |
| Perda de eventos de entrada | Percentual de eventos de mouse/teclado não confirmados pelo host em sessão estável (duração ≥ 30s, taxa de eventos ≥ 5 eventos/segundo) | 0% |

#### Motivação

Atende aos objetivos O1, O2 e O3 da visão, que dependem de interação fluida e responsiva entre o usuário e o computador remoto. Alta latência afeta diretamente a usabilidade do produto.

#### Observações

- Estes limites são realistas para uso doméstico em rede LAN.
- Medições devem ser feitas em condições normais de uso, não em cenários de estresse.
