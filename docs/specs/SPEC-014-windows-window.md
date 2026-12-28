---
id: SPEC-014
title: Janela do programa do Windows
status: Implemented
created: 2026-12-27
updated: 2026-12-27
related: [FR-013, FR-001, FR-005, FR-010, RULE-001, RULE-002, ADR-0005, ADR-0014, ADR-0016, RES-010, SPEC-002, SPEC-003, SPEC-006, SPEC-010, SPEC-011, SPEC-012, SPEC-013]
superseded_by:
---

# SPEC-014 — Janela do programa do Windows

## Resumo

Descreve a janela, o ícone ao lado do relógio e os avisos do Lazy Remote no Windows. Eles passam a ser a interface do
programa. O terminal continua, para diagnóstico. A tecnologia está no
[ADR-0016](../architecture/adr/ADR-0016-windows-window.md).

## Escopo

**Dentro:**

- A janela: conectar um celular, sessão ativa, espera pela volta do celular, aparelhos autorizados e opções.
- O ícone ao lado do relógio e o menu dele.
- O aviso do Windows quando um aparelho conecta.
- Iniciar com o Windows, manter o computador acordado e o que o programa guarda.
- O ícone do programa.
- O programa aberto no terminal.

**Fora:**

- As regras de PIN, sessão, revogação e aparelhos autorizados
  ([SPEC-002](SPEC-002-connection-pairing-and-session.md), [SPEC-006](SPEC-006-session-termination.md) e
  [SPEC-011](SPEC-011-authorized-phones.md)).
- A impressão digital do certificado, que continua só no terminal: o aplicativo não a mostra, e não há com o que
  comparar.
- Controlar outros computadores e celulares a partir do Windows ([roadmap](../product/roadmap.md#depois)).
- Instalador e atualização automática.
- Escolher o tema da janela dentro do programa.

## Comportamento

### Abrir e fechar

1. Aberto sem opções, o programa mostra a janela, põe o ícone ao lado do relógio e fica pronto para conectar.
2. Só há uma janela por usuário do Windows. Abrir o programa de novo, sem `-terminal`, só traz para a frente a que já
   está aberta, e as opções da segunda vez não valem.
3. Fechar a janela não encerra o programa: ele continua ao lado do relógio, e a sessão também. Na primeira vez, um aviso
   do Windows conta isso. Fechar com uma pergunta aberta vale como `"Cancelar"`.
4. `"Sair"`, no menu do ícone, encerra o programa como o `Ctrl`+`C` do terminal
   ([SPEC-006](SPEC-006-session-termination.md)). Com uma sessão, em andamento ou à espera do celular, a janela aparece
   e pede confirmação antes. Com `"Cancelar"`, ou se a sessão termina com a pergunta aberta, o programa continua, e a
   janela volta a como estava.
5. Quando o Windows desliga, reinicia ou o usuário sai dele, a sessão termina como em `"Sair"`, sem perguntar. Se o
   Windows desiste de desligar, o programa continua aberto.
6. Tocar em um aviso antigo, também no botão dele, com o programa já fechado abre o programa, como um duplo clique. O
   que o Windows acrescenta à linha de comando nesse caso é ignorado.

### Opções da linha de comando

| Opção | Na janela | No terminal |
|---|---|---|
| `-terminal` | Troca a janela pelo terminal | — |
| `-port` e `-codec` | Valem | Valem |
| `-tray` | Abre só com o ícone, sem mostrar a janela. É como o Windows abre o programa sozinho | Não muda nada |
| `-pin` | Impede o início: quem escolhe é a chave | Vale, como na [SPEC-011](SPEC-011-authorized-phones.md#opção-do-pin-no-computador) |

Com `-terminal`, o programa abre uma janela de terminal e funciona só nela, como nas outras especificações: sem a janela
do programa, ícone nem avisos, e sem ler o que a janela guarda. Se ele não consegue começar ou para por um erro, o
motivo fica à vista até uma tecla ser apertada.

### Lugar e tamanho da janela

- A janela começa no centro da tela principal. Fechada e aberta de novo, volta ao lugar e ao tamanho em que estava,
  enquanto o programa estiver aberto.
- Com uma sessão, ela fica menor, no mesmo lugar, para cobrir menos da tela que o celular vê. No fim, volta ao lugar e
  ao tamanho de antes, também se foi movida, fechada ou aberta no meio.
- O começo e o fim de uma sessão não abrem uma janela fechada nem levantam uma minimizada.

### Conectar um celular

Aparece em `Waiting`, com os endereços, o QR Code e o PIN da
[SPEC-002](SPEC-002-connection-pairing-and-session.md#host-inicialização-e-exibição).

- O QR Code e os endereços seguem a rede, e um PIN vencido é trocado sozinho, como no terminal.
- Cada endereço tem `"Copiar"`, que o põe na área de transferência e vira `"Copiado"` por 2 s.
- `"Gerar outro PIN"` troca o PIN na hora, com 10 minutos novos. O anterior deixa de valer. Os bloqueios continuam.

### Faixas de aviso

O que o terminal avisa aparece em uma faixa no alto da janela, com o texto da especificação de cada caso. Com mais de
uma, uma fica embaixo da outra.

| Faixa | Aparece | Some |
|---|---|---|
| Lista de aparelhos ilegível ([SPEC-011](SPEC-011-authorized-phones.md#erros)) | Em `Waiting`, com o PIN só na primeira vez | Quando a chave do PIN é ligada |
| Muitos PINs errados ([SPEC-011](SPEC-011-authorized-phones.md#erros)) | Em `Waiting` | Quando os PINs voltam a ser aceitos |
| Porta da procura em uso ([SPEC-002](SPEC-002-connection-pairing-and-session.md#host-terminal)) | Em `Waiting` | Quando o programa fecha |
| Lista cheia ou autorização não gravada ([SPEC-011](SPEC-011-authorized-phones.md#erros)) | Durante a sessão que a causou | No fim dela |
| Remoção não gravada ([SPEC-011](SPEC-011-authorized-phones.md#erros)) | Em qualquer estado | Quando uma gravação da lista dá certo |
| Captura em modo compatível ou sem funcionar ([SPEC-003](SPEC-003-screen-streaming.md#erros)), sem o motivo técnico | Durante a sessão | Quando a captura normal volta, ou no fim da sessão |
| Escolha não gravada ou início com o Windows recusado ([Erros](#erros)) | Em `Waiting` | Quando a mesma ação dá certo ou a janela fecha |

### Opções da janela

Cada opção vale na hora em que muda e fica guardada.

| Opção | De fábrica | Ligada | Desligada |
|---|---|---|---|
| `"Pedir o PIN em toda sessão"` | Ligada | `session` da [SPEC-011](SPEC-011-authorized-phones.md#opção-do-pin-no-computador) | `once`, com a lista de aparelhos autorizados à vista |
| `"Iniciar com o Windows"` | Desligada | O Windows abre o programa quando o usuário entra, sem mostrar a janela | Não abre sozinho |
| `"Avisar quando um aparelho conectar"` | Ligada | Aviso do Windows no início de cada sessão | Sem aviso |
| `"Manter o computador acordado durante a sessão"` | Ligada | Em `Active`, o computador não suspende nem apaga a tela sozinho | Vale o que está no Windows |

- As opções só aparecem em `Waiting`. Por isso, a troca do PIN nunca muda uma sessão em andamento.
- **Ligar o PIN em toda sessão** guarda a lista de aparelhos, sem usá-la, e acaba com o limite de PINs errados de todos
  os IPs, também com uma recusa em andamento. **Desligar** lê a lista de novo e recomeça essa contagem do zero. O
  bloqueio de cada IP continua nos dois casos. Se uma remoção não foi gravada, vale a lista da memória, sem o aparelho
  removido, e não a do arquivo.
- **Iniciar com o Windows** mostra o que está no Windows: só aparece ligada quando ele abre este mesmo arquivo. A
  entrada leva `-tray` e, se o programa foi aberto com elas, as opções `-port` e `-codec`.
- **Manter acordado** não impede suspender pelo menu, fechar a tampa nem bloquear o Windows. Se o protetor de tela entra
  com ela ligada depende do Windows.

### Aparelhos autorizados

- Com o PIN só na primeira vez, a lista mostra o nome de cada aparelho e a data do último uso, na ordem da
  [SPEC-011](SPEC-011-authorized-phones.md#lista-de-celulares-autorizados).
- `"Remover"` pede confirmação. Uma sessão que começa fecha a pergunta, sem remover.
- Com a lista ilegível, todos precisam de um PIN, como diz a faixa. A janela não mostra a lista, a frase embaixo da
  chave nem `"Só para um aparelho novo"`.

### Sessão ativa

- A janela mostra quem está controlando, desde quando e o que ele vê, e isso muda quando ele troca de tela ou pausa o
  vídeo. Com um monitor só, ela diz desde quando e se o vídeo está pausado.
- `"Encerrar sessão"` age na hora, sem perguntar, como `R` no terminal ([RULE-001](../product/rules.md)).
- Com um aparelho autorizado, `"Encerrar e remover o aparelho"` faz o que `X` faz no terminal, também sem perguntar.
- Em `AwaitingReconnect`, a janela mostra quanto tempo falta para a sessão terminar sozinha, com os mesmos botões.
- O PIN, o QR Code, a lista e as opções não aparecem durante a sessão: quem controla o computador vê a janela.
- O fim da sessão não gera faixa nem aviso: a janela volta a mostrar como conectar, e o ícone perde o ponto.

### Ícone do programa

O arquivo do programa, a janela e o ícone ao lado do relógio usam o desenho da
[SPEC-013](SPEC-013-app-icon.md#desenho) em um quadrado de cantos arredondados. Até 24 px, a poltrona fica sem os pés,
para o desenho continuar legível.

### Ícone ao lado do relógio

- Com uma sessão, em andamento ou à espera, o ícone ganha um ponto vermelho.
- Clique: abre a janela. Clique com o botão direito: o menu.
- O texto ao passar o mouse e o menu dizem o mesmo que o ponto, para nada depender só da cor.
- `"Encerrar sessão"` no menu age na hora, como na janela.

### Aviso de conexão

- Aparece quando uma sessão começa, com a janela aberta ou não. A volta depois de uma queda não gera outro.
- `"Encerrar sessão"` no aviso só encerra a sessão que o gerou. Se ela já terminou, não faz nada, mesmo com outra em
  andamento.
- Clicar no texto do aviso abre a janela.

### O que o programa guarda

- As opções, e se o aviso da primeira vez já apareceu, ficam em `%APPDATA%\LazyRemote\settings.json`, gravado como a
  lista de aparelhos: um arquivo novo troca de lugar com o antigo.
- Sem o arquivo, ou com ele ilegível, valem as opções de fábrica, que pedem o PIN em toda sessão. Um arquivo ilegível só
  é trocado quando o usuário muda uma opção.
- `"Iniciar com o Windows"` e o registro que os avisos pedem ficam no próprio Windows, só para o usuário atual, sem
  precisar de administrador.
- O WebView2, que mostra a janela, guarda os arquivos de trabalho dele em `%LOCALAPPDATA%\LazyRemote\WebView2`. O
  programa não grava nada ali.
- Não há arquivo de log: o que serve ao diagnóstico só aparece no terminal.

### Segurança

- As telas da janela vêm dentro do programa. Elas não carregam nada da internet nem da rede local, não levam a outra
  página, e nenhum pedido de câmera, microfone ou outra permissão é aceito.
- Arrastar um arquivo ou um endereço para a janela não faz nada.
- O programa só faz a pedido da janela o que os botões e as opções fazem, e só atende a própria página.
- Outro programa do computador que se passe por uma segunda abertura só consegue mostrar a janela.
- O nome do aparelho vem do celular: aparece como texto na janela, no menu, no texto do ícone e no aviso, com qualquer
  caractere. Só o aviso não mostra emojis.
- O PIN não aparece no log, no texto do ícone, no menu nem nos avisos.

## Cenários

### Cenário 1 — Primeiro uso

- **Dado** o programa aberto pela primeira vez
- **Quando** o usuário lê o QR Code no celular e digita o PIN
- **Então** a janela passa a mostrar quem está controlando, o ícone ganha o ponto vermelho, e o aviso do Windows aparece

### Cenário 2 — Janela fechada

- **Dado** a janela fechada e o programa ao lado do relógio
- **Quando** um aparelho conecta e o usuário escolhe `"Encerrar sessão"` no aviso
- **Então** a sessão termina em até 1 segundo, sem a janela abrir

### Cenário 3 — PIN só na primeira vez

- **Dado** a chave `"Pedir o PIN em toda sessão"` desligada e um aparelho autorizado
- **Quando** o usuário escolhe `"Remover"` e confirma
- **Então** o aparelho sai da lista e, na próxima vez, precisa de um PIN

### Cenário 4 — Ligado junto com o Windows

- **Dado** `"Iniciar com o Windows"` ligada
- **Quando** o usuário entra no Windows
- **Então** o ícone aparece ao lado do relógio, sem janela, e o celular consegue conectar

### Cenário 5 — Aviso antigo

- **Dado** um aviso de uma sessão que já terminou e outra sessão em andamento
- **Quando** o usuário escolhe `"Encerrar sessão"` no aviso antigo
- **Então** a sessão em andamento continua

### Cenário 6 — Sair com uma sessão

- **Dado** uma sessão em andamento e a janela fechada
- **Quando** o usuário escolhe `"Sair"` no menu do ícone
- **Então** a janela aparece com `"Sair do Lazy Remote?"`; `"Cancelar"` mantém a sessão e fecha a janela, e
  `"Encerrar e sair"` avisa o celular e fecha o programa em até 1 segundo

### Cenário 7 — Lista ilegível

- **Dado** a chave `"Pedir o PIN em toda sessão"` desligada e o arquivo da lista ilegível
- **Quando** o usuário abre a janela
- **Então** a faixa diz que todos vão precisar de um PIN, e a janela não promete a entrada sem ele

## Critérios de aceite

| ID | Critério | Requisitos | Verificação |
|---|---|---|---|
| AC-1 | Em `Waiting`, a janela mostra o PIN, o tempo que falta, os endereços e o QR Code da SPEC-002, e troca sozinha um PIN vencido. Uma mudança de rede chega a ela em até 5 s, sem mudar o PIN. Sem rede, aparecem os textos da [tabela de estados](#estados-visíveis). | FR-013, FR-001 | Teste do estado da janela, com rede e relógio simulados |
| AC-2 | `"Gerar outro PIN"` mostra um PIN novo com 10 minutos, o anterior passa a ser recusado, e nenhum bloqueio é desfeito. | FR-013, FR-001 | Teste de integração do host |
| AC-3 | Abrir o programa de novo, também com `-port`, `-codec` ou `-tray`, só traz a janela do primeiro para a frente: não começa outro nem muda nada nele. | FR-013 | Teste de unidade do que o primeiro aceita do segundo e validação manual registrada (`VAL`) |
| AC-4 | Fechar a janela mantém o programa e a sessão e cancela uma pergunta aberta. O aviso disso só aparece na primeira vez, também depois de reabrir o programa. | FR-013 | Teste de unidade com armazenamento simulado e `VAL` |
| AC-5 | `"Sair"` sem sessão fecha o programa. Em `Active` e em `AwaitingReconnect`, pede confirmação, com o texto de cada um: `"Cancelar"` e o fim da sessão mantêm o programa aberto, e a janela volta a como estava; `"Encerrar e sair"` manda `Close(host_shutdown)` ao celular conectado e fecha o programa em ≤ 1 s. | FR-013, FR-005 | Teste de integração do host e `VAL` |
| AC-6 | Ao desligar, reiniciar ou sair do Windows, com a janela aberta ou não, o celular recebe `Close(host_shutdown)`, sem pergunta na tela. Um desligamento cancelado não fecha o programa. | FR-005 | Teste de integração do pedido de fim e `VAL` |
| AC-7 | Cada opção vale na hora, continua depois de reabrir o programa e vem de fábrica como na tabela. Com o arquivo ilegível, valem as de fábrica, e ele só é trocado quando uma opção muda. | FR-013, FR-010 | Teste de unidade em pasta temporária |
| AC-8 | Desligar o PIN em toda sessão faz o próximo aparelho com PIN entrar na lista e os da lista entrarem sem PIN. Ligar volta a pedir o PIN de todos e guarda a lista. O limite de PINs errados de todos os IPs vale só com a chave desligada: ligar acaba com uma recusa em andamento, e desligar recomeça a contagem. O bloqueio de um IP não muda. Um aparelho removido continua fora depois de ligar e desligar a chave, também se a remoção não foi gravada. | FR-010 | Teste de integração do host, com relógio simulado |
| AC-9 | `"Iniciar com o Windows"` grava e apaga só a entrada do Lazy Remote do usuário atual, com `-tray` e as opções `-port` e `-codec` com que o programa foi aberto, e aparece ligada só quando a entrada aponta para este arquivo. Com `-tray`, o programa abre sem mostrar a janela. | FR-013 | Teste de unidade com registro simulado e `VAL` |
| AC-10 | Com a opção ligada, o pedido para manter o computador acordado existe só em `Active` e some no fim da sessão, na espera pela volta e ao sair. | FR-013 | Teste de unidade com o Windows simulado e `VAL` |
| AC-11 | A lista segue a ordem, os nomes e as datas da SPEC-011. `"Remover"` só remove depois da confirmação, e uma sessão que começa fecha a pergunta sem remover. | FR-010, RULE-001 | Teste de integração do host |
| AC-12 | Durante a sessão, a janela mostra o nome do aparelho, a hora do início e o que ele vê, também depois de trocar de tela e de pausar e com um monitor só, e não mostra PIN, QR Code, lista nem opções. | FR-013 | Teste do estado da janela |
| AC-13 | `"Encerrar sessão"`, na janela, no menu e no aviso, encerra em ≤ 1 s sem perguntar. `"Encerrar e remover o aparelho"` só aparece com um aparelho autorizado e faz o mesmo que `X`. | FR-005, RULE-001 | Teste de integração do host |
| AC-14 | Em `AwaitingReconnect`, a janela conta o tempo que falta, e os botões valem na hora. | FR-005 | Teste do estado da janela com relógio simulado |
| AC-15 | O ícone, o texto dele e a primeira linha do menu dizem sempre o mesmo estado. O ponto existe em `Active` e em `AwaitingReconnect`. | FR-013 | Teste de unidade e `VAL` |
| AC-16 | O aviso de conexão aparece uma vez por sessão, não na volta depois de uma queda nem com a opção desligada. O botão dele só encerra a sessão que o gerou. Com o programa fechado, tocar em um aviso antigo abre o programa, e o que o Windows acrescenta à linha de comando é ignorado. | FR-013, RULE-001 | Teste de unidade, com o Windows simulado e da leitura das opções, e `VAL` |
| AC-17 | Um nome de aparelho com `&`, `<`, `"` ou 64 bytes aparece igual na janela, e igual ou cortado com reticências no menu, no texto do ícone e no aviso, de onde os emojis também saem. Ele nunca vira marcação, comando nem tecla de atalho. | FR-013, RULE-001 | Teste de unidade do texto de cada lugar e dos arquivos da página, que só o põem como texto, e `VAL` |
| AC-18 | A página só carrega o que vem dentro do programa, e nenhum pedido de permissão dela é aceito. Arrastar um arquivo ou um endereço para a janela não abre nada, e o programa ignora o que vier de outra página. | RULE-001 | Teste de unidade dos arquivos da página, revisão do adaptador e `VAL` |
| AC-19 | O PIN não aparece no log, no texto do ícone, no menu nem nos avisos. | RULE-001 | Teste de unidade |
| AC-20 | Tudo na janela funciona com o teclado: `Tab` percorre, `Enter` e espaço acionam, `Esc` cancela uma pergunta. O foco é visível, e cada controle tem nome para o leitor de tela. | FR-013 | Teste de unidade dos arquivos da página, para os nomes, e `VAL` |
| AC-21 | A janela segue o tema claro ou escuro do Windows, também quando ele muda com ela aberta. | FR-013 | `VAL` |
| AC-22 | Quando o programa não consegue abrir, também por falta do WebView2, uma mensagem diz o motivo e o que fazer, e nenhum ícone fica para trás. | FR-013 | Teste de unidade dos textos e `VAL` |
| AC-23 | O arquivo do programa, a janela e o ícone ao lado do relógio usam o desenho aprovado, sem os pés até 24 px. | FR-013 | Teste de unidade das imagens e `VAL` |
| AC-24 | Com `-terminal`, o programa abre uma janela de terminal e se comporta nela como nas outras especificações, sem a janela do programa, ícone nem avisos, também sem o WebView2. `Ctrl`+`C` e fechar essa janela encerram como na SPEC-006, e uma falha, ao iniciar ou depois, fica à vista até uma tecla. `-pin` sem `-terminal` impede o início e diz o que fazer. | FR-013, FR-005, FR-010 | Teste de unidade da leitura das opções e `VAL` |
| AC-25 | Nenhum teste automatizado desta especificação abre janela, muda o registro ou a pasta de configuração do usuário, mostra aviso do Windows ou usa `SendInput` real. | RULE-002, ADR-0005 | Verificação automática em `scripts/verify.sh` e revisão |
| AC-26 | Cada faixa aparece e some como na [tabela](#faixas-de-aviso), também com mais de uma ao mesmo tempo. Com a lista ilegível, a janela não mostra a lista, a frase da chave nem `"Só para um aparelho novo"`. | FR-013, FR-010 | Teste do estado da janela |
| AC-27 | `"Copiar"` põe aquele endereço na área de transferência e vira `"Copiado"` por 2 s. | FR-013, FR-001 | Teste do estado da janela, com relógio e área de transferência simulados |
| AC-28 | A janela fica menor quando a sessão começa e volta ao lugar e ao tamanho de antes no fim, também se foi movida, fechada ou aberta no meio. Fechada ou minimizada, ela não aparece por causa da sessão. | FR-013 | Teste de unidade do lugar e do tamanho e `VAL` |

## Casos-limite

- **Computador sem o WebView2:** acontece em poucos computadores com Windows 10. `"Sim"` abre no navegador a
  [página da Microsoft](https://developer.microsoft.com/microsoft-edge/webview2/consumer/) para quem usa o programa. O
  Lazy Remote não instala nada e fecha.
- **Rede que cai com a janela aberta:** os textos da falta de rede tomam o lugar do QR Code e dos endereços, e o PIN
  continua.
- **Nome comprido do aparelho:** até 64 bytes; a janela quebra a linha, e os outros lugares podem cortar com
  reticências.
- **Aparelho sem nome:** `"Celular sem nome"`, como no terminal.
- **Emoji no nome do aparelho:** o aviso do Windows mostra o nome sem ele, porque a biblioteca que envia os avisos falha
  com emojis ([ADR-0016](../architecture/adr/ADR-0016-windows-window.md)). Um nome só de emojis vira
  `"Celular sem nome"` no aviso. Alguns símbolos mais antigos, como o coração, não causam a falha e ficam. Os outros
  lugares mostram o nome inteiro.
- **Aviso que ficou de uma vez anterior do programa:** o botão dele não encerra sessão nenhuma. Com o programa aberto de
  novo, tocar no aviso ou no botão pode trazer a janela para a frente.
- **Janela maximizada quando a sessão começa:** passa ao tamanho da sessão e volta maximizada no fim.
- **Muitos aparelhos, muitas faixas ou pouca altura:** a janela rola; a barra de título fica parada.
- **Conteúdo da janela que não carrega:** ela aparece vazia depois de 10 s. Fechar e abrir de novo tenta outra vez.
- **PIN que não pôde ser sorteado:** a janela fica sem o número, a validade e `"Gerar outro PIN"` até um sorteio dar
  certo.
- **`Enter` segurado:** vale uma vez só, para não acionar também o botão que aparece em seguida.
- **Programa mudado de pasta:** `"Iniciar com o Windows"` aparece desligada, porque o Windows ainda aponta para o lugar
  antigo; ligá-la de novo corrige.
- **Início desligado no Gerenciador de Tarefas:** vale o que está lá, e a chave não mostra isso.
- **Pasta com caminho muito comprido:** o Windows só aceita 260 caracteres no comando que ele abre sozinho. Acima disso,
  `"Iniciar com o Windows"` não liga, e a faixa do início recusado aparece.
- **Avisos silenciados no Windows** (`"Assistente de foco"` ou `"Não incomodar"`)**:** o Windows segura o aviso; o ponto
  vermelho e o menu continuam mostrando a sessão.
- **Ícone escondido:** o Windows pode pôr um ícone novo dentro da seta ao lado do relógio; o primeiro aviso conta isso.
- **Explorer reiniciado:** o ícone volta sozinho.
- **Escala da tela mudada com o programa aberto:** a janela se ajusta; o ícone ao lado do relógio fica no tamanho de
  antes até o programa ser aberto de novo.
- **Cores de alto contraste do Windows:** valem as dele; as chaves continuam mostrando se estão ligadas.
- **Dois usuários com o Windows aberto ao mesmo tempo, ou um programa no terminal e outro na janela:** a porta é uma só;
  o segundo recebe a mensagem de porta em uso.

## Erros

| Situação | O usuário vê | Estado |
|---|---|---|
| Porta em uso | Mensagem: `"Não foi possível abrir a porta 47321. Feche o programa que a usa e abra o Lazy Remote de novo."` | Programa não abre |
| Certificado ilegível | Mensagem com o texto da [SPEC-002](SPEC-002-connection-pairing-and-session.md#erros) | Programa não abre |
| WebView2 ausente | Mensagem: `"O Lazy Remote precisa do Microsoft Edge WebView2, que falta neste computador. Abrir a página da Microsoft para instalá-lo?"`, com `"Sim"` e `"Não"` | Programa não abre |
| `-pin` sem `-terminal` | Mensagem: `"A opção -pin só vale com -terminal. Na janela, use a chave Pedir o PIN em toda sessão."` | Programa não abre |
| Arquivo do próprio programa não localizado | Mensagem: `"Não foi possível localizar o arquivo do programa: "` e o motivo | Programa não abre |
| `-terminal` sem conseguir abrir o terminal | Mensagem: `"Não foi possível abrir o terminal: "` e o motivo | Programa não abre |
| Outra falha ao iniciar, opção desconhecida ou `-h` | Mensagem com o texto que o terminal mostra | Programa não abre |
| A janela para por um erro | Mensagem: `"Janela encerrada com erro: "` e o motivo | Programa fecha, sem deixar o ícone |
| O programa para sozinho por outro erro | Mensagem com o texto que o terminal mostra | Programa fecha, sem deixar o ícone |
| Opções não gravadas | Faixa: `"Não foi possível salvar a escolha. Ela vale até o Lazy Remote ser fechado."` | A opção vale enquanto o programa estiver aberto |
| Windows recusa o início automático | Faixa: `"Não foi possível mudar o início com o Windows."`; a chave volta ao que era | Sem mudança |
| O que o terminal avisa com o programa aberto | [Faixa](#faixas-de-aviso) | O da especificação de cada caso |

## Interface

- **Aprovação:** telas e textos aprovados pelo mantenedor em 2026-12-27, também os que vieram depois das primeiras
  telas: a faixa na janela da sessão, a lista ilegível, a saída à espera do celular, as faixas da captura e da escolha
  não gravada, a mensagem da falta do WebView2 e a tecla que fecha o terminal.
- **Referência externa:** documento do OpenPencil do mantenedor só para a janela do Windows, páginas "Componentes",
  "Janela", "Sessão", "Relógio e avisos" e "Tema escuro".

### Estrutura e layout

- **Pronta para conectar:** 640 de largura. Em cima, o QR Code à esquerda e, à direita, o título, a instrução, o PIN
  grande, a validade e os endereços. Embaixo, a chave do PIN com a lista de aparelhos, e depois as outras opções. A
  altura segue o conteúdo até o usuário mudar o tamanho da janela. Mais larga, o conteúdo ocupa a largura toda; muito
  estreita, o QR Code fica em cima do texto.
- **Sessão:** 420 de largura, sem poder maximizar. O botão de maximizar continua na barra de título, apagado: o
  Windows não o tira sem tirar também o de minimizar. Título, uma linha de detalhe e os botões.
- **Pergunta de remoção:** sobre a janela escurecida. **Pergunta de saída:** no lugar do conteúdo da janela.
- A barra de título, o menu do ícone, os avisos e a mensagem de falha são os do Windows, na forma e na cor da versão
  dele.
- As cores são as do [tema do aplicativo](SPEC-010-app-settings.md#tema), claro e escuro. O QR Code fica sempre preto no
  branco.
- **Ícone:** as cores da [SPEC-013](SPEC-013-app-icon.md#camadas-e-cores), com cantos de 22% do lado. O ponto da sessão
  é `#E5484D`, embaixo à direita, separado do desenho por um anel transparente, de 1 px até 24 px e de 1/20 do lado
  acima disso.

### Estados visíveis

| Estado | Comportamento visual e texto exibido |
|---|---|
| `Waiting`, PIN em toda sessão | Chave ligada, `"Nenhum aparelho entra sem PIN."`, sem a lista |
| `Waiting`, PIN só na primeira vez | Chave desligada, `"Cada aparelho usa o PIN uma vez e depois entra sem ele."`, a lista e `"Só para um aparelho novo. Vale por 9:42"` |
| Lista vazia | `"Nenhum ainda. O próximo aparelho que usar o PIN entra aqui."` |
| Lista ilegível | A faixa, a chave desligada, sem a frase e sem a lista, e `"Vale por 9:42"` |
| Sem rede | Espaço do QR Code com `"O QR Code aparece quando a rede voltar."` e, no lugar dos endereços, `"Nenhuma rede local encontrada. Confira o cabo ou o Wi-Fi deste computador."` |
| Com aviso | Faixa com ícone de alerta no alto da janela, também na da sessão |
| `Active` | `"Celular pessoal está controlando este computador"` e `"Desde 14:32, vendo todas as telas."`, `"…, vendo a Tela 1."` ou `"…, com o vídeo pausado."` |
| `Active`, com um monitor só | `"Desde 14:32."` ou `"Desde 14:32, com o vídeo pausado."` |
| `AwaitingReconnect` | `"A conexão com Celular pessoal caiu"` e `"Esperando ele voltar. A sessão termina sozinha em 0:27."` |
| Botões e links | Normal, com o mouse em cima, apertado e com o foco do teclado |

### Textos visíveis principais

- **Conectar:** `"Conectar um celular"`, `"Abra o Lazy Remote no celular, leia o QR Code e digite o PIN."`,
  `"Vale por 9:42"`, `"Gerar outro PIN"`, `"Copiar"`, `"Copiado"`.
- **Opções:** os nomes da [tabela](#opções-da-janela) e, em `"Iniciar com o Windows"`, `"Abre sem a janela, só com o
  ícone ao lado do relógio."`
- **Aparelhos:** `"Aparelhos autorizados"`, `"Usado hoje às 14:32"`, `"Usado em 12/12"`, `"Remover"`; pergunta
  `"Remover Celular pessoal?"`, `"Para voltar, ele vai precisar de um PIN."`, `"Remover"` e `"Cancelar"`.
- **Sessão:** `"Encerrar sessão"`, `"Encerrar e remover o aparelho"` e, com os dois, `"Ele pode voltar sem PIN. Se for
  removido, só volta com um PIN novo."`
- **Saída com sessão:** `"Sair do Lazy Remote?"`, `"Celular pessoal está controlando este computador. Sair encerra a
  sessão, e nenhum celular conecta até o programa ser aberto de novo."`, `"Encerrar e sair"` e `"Cancelar"`. À espera do
  celular, a frase começa com `"O Lazy Remote está esperando Celular pessoal voltar."`
- **Captura:** `"Captura em modo compatível (mais lento)."` e `"Não foi possível capturar a tela deste computador."`
- **Ícone:** `"Lazy Remote: pronto para conectar"`, `"Lazy Remote: Celular pessoal conectado desde 14:32"` e
  `"Lazy Remote: esperando Celular pessoal voltar"`.
- **Menu:** `"Pronto para conectar"`, `"Celular pessoal conectado desde 14:32"` ou `"Esperando Celular pessoal voltar"`,
  que só informam; `"Encerrar sessão"`, com sessão; `"Abrir o Lazy Remote"` e `"Sair"`.
- **Aviso de conexão:** `"Celular pessoal conectou"`, `"Ele vê a tela e pode usar o mouse e o teclado."`,
  `"Encerrar sessão"` e `"Dispensar"`.
- **Aviso da primeira vez que a janela fecha:** `"O Lazy Remote continua aberto"`, `"Ele fica ao lado do relógio, às
  vezes dentro da setinha. Para fechar de vez, clique no ícone com o botão direito e escolha Sair."`
- **Terminal que não consegue começar ou para por um erro:** o motivo e, embaixo, `"Aperte uma tecla para fechar."`
- **Só para o leitor de tela:** `"QR Code para conectar o celular"`, `"Copiar o endereço 192.168.0.10:47321"`,
  `"Copiado o endereço 192.168.0.10:47321"` e `"Remover Celular pessoal"`.

## Histórico

- 2026-12-27 — Especificação nova — o programa do Windows passa a ter janela, ícone ao lado do relógio e avisos
