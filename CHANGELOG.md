# Histórico de mudanças — Lazy Remote

Todas as mudanças relevantes do projeto são registradas aqui. O formato segue
[Keep a Changelog](https://keepachangelog.com/pt-BR/1.1.0/) e o projeto usa
[versionamento semântico](https://semver.org/lang/pt-BR/).

## [Unreleased]

## [0.2.0] - 2026-12-30

### Adicionado

- App: um teclado e um mouse ligados ao celular controlam o computador, com o idioma de teclado do Windows (SPEC-007).
- App: modo imersivo, que mostra só a tela do computador, para usar com o teclado e o mouse. Ele começa pelo botão, pelo
  aviso, por `Ctrl`+`Alt`+`Shift`+`Enter` ou sozinho, conforme as configurações (SPEC-008).
- App: tela nova da sessão, nos modos retrato e paisagem, com área de trackpad, rolagem, botões de clique, painel de
  atalhos, lista de telas e aviso de conexão lenta (SPEC-009).
- App: telas novas para escolher o computador, digitar o endereço, ler o QR Code e informar o PIN. Sem acesso à câmera,
  o leitor explica como permitir (SPEC-002).
- App: configurações de velocidade do cursor, tema e modo imersivo automático, e lista das licenças de terceiros
  (SPEC-010).
- App: ícone próprio, um cursor deitado em uma poltrona, também em uma cor só para os ícones temáticos do Android
  (SPEC-013).
- Host e app: o PIN pode ser pedido só na primeira vez de cada celular, por uma chave da janela ou, no terminal, por
  `-pin once`. O host mostra os celulares autorizados e permite remover cada um (SPEC-011, SPEC-014).
- Host: o QR Code leva até três endereços do computador, e a tela acompanha a rede quando ela muda, sem trocar o PIN
  (SPEC-002).
- Host: responde aos celulares que procuram o computador na rede local, em UDP, e manda o nome dele a cada sessão
  (SPEC-012).
- App: reconhece cada computador pelo certificado, e não pelo endereço. Quando o endereço muda, acha o computador na
  rede e conecta sem perguntar nada (SPEC-012).
- App: a tela inicial mostra os computadores pelo nome e diz se cada um está disponível, sendo procurado ou fora da
  rede, com o dia em que foi visto (SPEC-012).
- App: o QR Code pode ter até três endereços, e a conexão segue pelo que responder (SPEC-002).
- App: depois de uma queda, espera a rede do celular voltar sem gastar tentativas (SPEC-002).
- App: aviso quando o computador não consegue capturar a tela (SPEC-003).
- Host: captura de tela pela GPU (DXGI), com GDI como alternativa automática quando ela não está disponível (SPEC-003).
- Host: vídeo em H.264 opcional, com `ffmpeg` no PATH e a opção `-codec h264` (SPEC-003).
- O app avisa quando o Windows mostra uma tela protegida, como a que pede a senha (SPEC-003).
- App: o Voltar do Android pede confirmação durante a sessão e volta um passo nas outras telas (SPEC-002, SPEC-006).
- App: a tela do celular não apaga durante a sessão (SPEC-003).
- Host: janela no Windows para conectar um celular, ver quem está controlando, encerrar a sessão, remover aparelhos
  autorizados e mudar as opções (SPEC-014).
- Host: ícone ao lado do relógio, com menu, e aviso do Windows quando um aparelho conecta, com botão para encerrar a
  sessão (SPEC-014).
- Host: opções para iniciar com o Windows e para manter o computador acordado durante a sessão (SPEC-014).
- Host: ícone próprio no arquivo do programa, com o mesmo desenho do app (SPEC-014).
- Host: os detalhes do arquivo do programa mostram a versão (ADR-0017).
- Versões com arquivos prontos para instalar: o app assinado e um ZIP com o programa do Windows e as licenças
  (ADR-0017).
- Licença MIT (`LICENSE`) e aviso de terceiros com os componentes do host e do app.

### Alterado

- Vídeo mais fluido: captura e codificação em paralelo e codificação JPEG cerca de 6 vezes mais rápida (SPEC-003).
- App, modo Trackpad: o gesto pode começar em qualquer ponto da tela, arrastar tem a mesma velocidade de mover, e a
  rolagem segue os dedos nos dois sentidos (SPEC-004).
- App: a imagem é suavizada ao mudar de tamanho, para o texto pequeno não perder traços (SPEC-003).
- App: o campo de digitação pede ao teclado do celular que não faça sugestões (SPEC-005).
- App: o QR Code é lido no próprio celular por uma biblioteca de código aberto, sem usar a internet, no lugar do
  componente do Google. O leitor mede a luz no meio da imagem, onde fica o código, e lê códigos menores (SPEC-002).
- App: o aviso de computador diferente diz o nome do computador esperado. Com um endereço digitado ou lido, dá para
  parear com o novo sem esquecer o de antes (SPEC-002).
- Protocolo na versão 4, incompatível com a versão 0.1.0: o host e o app precisam ser atualizados juntos (SPEC-001).
- Host: o programa abre uma janela. O terminal agora pede `-terminal`, abre em uma janela própria e serve ao
  diagnóstico, e `-pin` só vale com ele (SPEC-014).
- Host: a janela precisa do Microsoft Edge WebView2, que falta em poucos computadores com Windows 10; sem ele, o
  programa diz o que falta (SPEC-014).
- Host: o Go mínimo para compilar subiu de 1.24 para 1.26 (SPEC-014).

### Corrigido

- Tela preta no app quando a captura falhava: o host deixa de enviar o quadro e o vídeo volta quando a captura se
  recupera (SPEC-003).
- App: a imagem não fica mais preta ao voltar da tela inicial do celular (SPEC-003).
- Host: a imagem não aparece mais preta por um instante ao começar a sessão e ao trocar de tela, nem antiga quando a
  captura volta depois de uma interrupção (SPEC-003).
- Conexão que cai no meio de uma mensagem não encerra mais a sessão: o app reconecta sem pedir outro PIN (SPEC-001).
- Host: ao trocar de monitor, a imagem do monitor anterior não aparece mais como se fosse a do escolhido, e a última
  mudança da tela sempre chega ao celular (SPEC-003).
- Host: o QR Code do terminal não tem mais linhas claras dentro do preto, que em algumas letras atrapalhavam a leitura
  (SPEC-002).
- Host: a rolagem horizontal usa o código certo do Windows (SPEC-004).
- Host: um clique não cai em outro lugar quando o movimento que vem antes dele é recusado, e soltar um botão ou tecla
  que a sessão não pressionou não tem efeito (SPEC-004, SPEC-005).
- App: soltar o dedo fora do vídeo não deixa mais o botão do mouse pressionado no computador (SPEC-004).
- App: a imagem ampliada não salta mais quando o cursor some, e o movimento lento no Trackpad não se perde (SPEC-004).
- App, modo Toque Direto: a imagem ampliada não anda sob o dedo, o toque só vale sobre a imagem atual, e um deslize que
  chega atrasado não vira arrastar (SPEC-004).
- App: um segundo dedo que só encosta na tela durante um deslize não vira mais um clique direito nem muda onde o cursor
  para (SPEC-004).
- App: com o vídeo pausado ou a tela do computador parada, mudar o zoom atualiza a imagem, e a seta e o toque continuam
  no mesmo ponto (SPEC-004).
- App: o vídeo que o usuário pausou continua pausado depois de uma reconexão (SPEC-003).
- App: o aviso "Recuperando vídeo…" some quando a imagem volta (SPEC-003).
- App, modo Toque Direto: um duplo toque sem pressa também vira duplo clique (SPEC-004).
- App: uma sessão nova sempre começa no modo Trackpad (SPEC-004).
- App: a espera por PIN errado em um computador não vale mais para outro, lido por QR Code, e a contagem dela continua
  certa depois de o celular dormir (SPEC-002).
- App: `Ctrl`, `Alt`, `Shift` e `Win` são soltos quando o Android recolhe o teclado, e a barra mostra só os que estão
  pressionados no computador (SPEC-005).
- App: a palavra ainda sublinhada no teclado do celular não se perde nem sai fora de ordem ao usar as teclas especiais,
  clicar ou ocultar o teclado (SPEC-005).
- App: atalhos com `Ctrl`, `Alt` e `Win` saem na hora, e apagar um espaço ou trocar um emoji não apaga nem corrompe o
  texto vizinho (SPEC-005).
- App: com `Ctrl`, `Alt` ou `Win`, vale sempre a tecla tocada: o que o teclado do celular acrescenta ou corrige sozinho
  não vira mais outro atalho (SPEC-005).
- App: as teclas especiais, inclusive os modificadores, se apresentam ao leitor de tela como botões (SPEC-005).
- App: mover o cursor pelo teclado do celular não troca nem perde mais letras (SPEC-005).
- App: segurar o Backspace do teclado do celular com o campo vazio continua apagando até ele ser solto (SPEC-005).
- App: um mouse que o Android também vê como teclado é avisado como mouse, e o aviso acompanha as partes do aparelho
  que chegam depois (SPEC-008).
- Host: uma tecla ou um botão que o Windows não deixa soltar durante uma tela protegida é solto quando ela sai
  (SPEC-007).
- App: no Android 15 ou mais novo, as telas deixam de ficar por baixo da barra de status e da barra de navegação.
- App: conecta por um Wi-Fi sem internet também com os dados móveis ligados (SPEC-012).
- Host: o terminal cabe na janela em que está aberto. Quando falta altura, saem as linhas em branco e, se preciso, o QR
  Code (SPEC-002).

### Segurança

- Host: a tecla `R` encerra a sessão mesmo quando o celular reconecta no mesmo instante (SPEC-006).
- App: a lista de computadores pareados fica fora da transferência de dados entre celulares (SPEC-002).

## [0.1.0] - 2026-12-13

### Adicionado

- Protocolo: mensagens `MonitorList` (0x37) e `MonitorSelect` (0x38) no host e no `:protocol`, com vetores de
  referência compartilhados (SPEC-001 v2, ADR-0008).

- Host: captura multitelas. Enumeração de monitores (`EnumDisplayMonitors`, sem CGO), captura GDI da região do
  desktop virtual (composto ou monitor individual), `MonitorList` antes de `StreamConfig`, `MonitorSelect`, volta ao
  composto quando o monitor exibido some, cursor e entrada no desktop virtual (`MOUSEEVENTF_VIRTUALDESK`) (ADR-0008,
  SPEC-003, SPEC-004).
- Android: seletor de telas, selo da fonte, estado "Trocando de tela…", aviso do composto, e pinça de 1× a 4× nos
  dois modos de controle como transformação local do vídeo (ADR-0008, SPEC-003, SPEC-004).

### Alterado

- Porta `Capturer` do host passa a capturar uma região (`Capture(region)`); `DesktopSize` sai da porta e a geometria
  vem de `DisplaySource`.
- Protocolo passa à versão 2. Host e cliente de versões diferentes encerram com `version_incompatible`: os dois
  lados precisam ser atualizados juntos.

### Corrigido

### Removido

### Segurança
