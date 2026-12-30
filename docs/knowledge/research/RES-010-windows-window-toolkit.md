---
id: RES-010
title: "Janela do programa do Windows: Wails 3 e WebView2"
status: Done
created: 2026-12-27
updated: 2026-12-30
related: [FR-013, ADR-0005, ADR-0009, ADR-0016, SPEC-003, SPEC-014, RES-003]
---

# RES-010 — Janela do programa do Windows: Wails 3 e WebView2

## Pergunta

Com que tecnologia o programa do Windows, em Go, sem CGO e em um processo só, consegue ter janela, ícone ao lado do
relógio e avisos hoje, e mostrar o vídeo de outro aparelho depois?

## Contexto

Hoje o programa só tem o terminal, a interface definida no
[ADR-0005](../../architecture/adr/ADR-0005-host-boundaries-and-packages.md), que também fixou Go, um processo e nada de
CGO. A versão 0.2.0 pede janela, ícone ao lado do relógio e avisos ([FR-013](../../product/requirements.md)). Mais para
frente, o mesmo programa vai controlar outros aparelhos ([roadmap](../../product/roadmap.md#depois)). O vídeo de hoje é
JPEG por padrão, medido no [RES-003](RES-003-video-codec-choice.md), com H.264 opcional pelo `ffmpeg`
([ADR-0009](../../architecture/adr/ADR-0009-video-codec-selection.md)). Sai a 30 quadros por segundo, com mínimo de 20,
em quadros de até 1920×1080: no modo com todas as telas, dois monitores 1920×1080 saem em 1920×540
([SPEC-003](../../specs/SPEC-003-screen-streaming.md)). O teste pediu mais: 60 por segundo e, em um cenário, 3840×1080.

## Método

Em 2026-12-27: leitura de páginas (a documentação do Wails, no repositório dele, porque o site respondeu 403); um
programa de teste em Go com o Wails 3, fora do repositório, compilado só com `go build` e `CGO_ENABLED=0`; e mais dois,
em uma área de trabalho oculta: um com os pacotes do host, para um terminal próprio, e um com o Wails, para a segurança
da página. Para comparar memória e abertura, também uma janela simples em Compose. O que não se podia executar foi lido
no código. Nenhum desses testes enviou mouse ou teclado ao Windows, leu teclas nem capturou a tela. No mesmo dia, com o
programa pronto, foram mostrados avisos com um nome de teste, e o que eles deixaram no Windows foi apagado.

## Resultados

Cada item é **observado** (no teste), **documentado** (página lida) ou **deduzido** (conta ou leitura de código).

### Candidatas

**Documentado**, salvo onde marcado. Só o Wails 3 foi testado por inteiro. Do Compose, só a memória e a abertura.

| Candidata | CGO | Estado | Ícone e avisos | Vídeo | Não conferido | Links |
|---|---|---|---|---|---|---|
| Wails 3 (Go e HTML) | Não pede (**observado**) | v3.2.0, de 2026-12-23, estável desde a v3.0.0; pede Go 1.26 ou mais novo | Sim (`wintoast`); ícone exibido (**observado**) | WebView2 (**observado**, [abaixo](#vídeo)) | Avisos em execução; clique e menu do ícone | [SECURITY.md][wails] |
| Gio | Sem CGO no Windows | v0.10.3, de 2026-09-28; antes da 1.0, a API pode quebrar a cada versão | A documentação lida não diz | A documentação lida não diz | Ícone, avisos, vídeo e leitor de tela no Windows | [instalação][gio-install], [código][gio] |
| MyGo (Go, com HTML ou telas próprias) | Não pede | v1.0.0-beta.17, de 2026-12-26; projeto criado em 2026-09-26, quase todo de um autor | Sim | Tem um componente de vídeo; não diz se serve ao vivo | Tudo em execução | [código][mygo], [vídeo][mygo-video] |
| Fyne | Pede compilador C: não serve | v2.8.5, de 2026-12-13 | Sim | não conferido | Vídeo | [código][fyne] |
| walk | Opcional | Último commit em 2021-01-12 | não conferido | não conferido | Ícone, avisos e vídeo | [commits][walk] |
| Compose para computador | Não se aplica: é Kotlin, e o instalador leva o Java | 1.13.0, de 2026-12-01, estável | Sim | Nada nas páginas lidas | Instância única, início com o Windows, vídeo, H.264 e tamanho do instalador | [versões][compose], [ícone e avisos][compose-tray], [instalador][compose-dist] |
| Flutter | não conferido | não conferido; o RustDesk o usa no computador e no celular | não conferido | não conferido | Todo o resto | [RustDesk][rustdesk] |

- **Documentado:** o Wails v2 ainda tem suporte (v2.17.4, de 2026-12-19), e v2 e v3 são "Stable"
  ([SECURITY.md][wails]), mas o ícone ao lado do relógio não existe no v2 ([guia de migração][migracao]). Outros
  programas de controle remoto usam uma página no computador: o [noVNC][novnc] e o [Chrome Remote Desktop][crd].
- **Deduzido** (código do projeto): o host declara `go 1.24`, abaixo do que o Wails pede. Os módulos Kotlin sem
  Android, `:protocol` e `:client-core`, têm 9.226 linhas de código, fora os 19 + 908 testes, e parte é só de toque. Em
  Go, `internal/protocol` já codifica e decodifica todas as mensagens nos dois sentidos.

### Vídeo

O limite, fixado antes do teste, valia para A: pelo menos 58 quadros por segundo e p95 de até 34 ms (dois quadros de
60 Hz) até o próximo desenho da tela, o `requestAnimationFrame` (rAF). **A passou nas três execuções.** **Observado:**
os tempos contam da entrega do quadro pelo Go; CPU total é a parte dos 12 núcleos lógicos usada por programa e WebView2.

| Cenário | Vídeo | Quadros por segundo | p50 até o rAF (ms) | p95 até o rAF (ms) | CPU total |
|---|---|---|---|---|---|
| A, três execuções | JPEG 1920×1080 | 60,0; 59,8; 59,1 | 21,4; 21,0; 21,9 | 29,8; 29,9; 30,8 | 13,1% (média) |
| B, três execuções | JPEG 3840×1080 | 32,1; 36,9; 40,1 | 48,0; 45,1; 43,7 | 63,0; 57,0; 55,4 | 20,6% (média) |
| C | H.264 1920×1080 | 60,0 | 8,0 | 14,0 | 2,3% |
| Extra: B com `ImageDecoder` | JPEG 3840×1080 | 59,0 | 27,7 | 41,0 | 17,9% |

**Observado:** B não chega a 60 porque decodificar passa de um quadro (16,7 ms). Em B2 e B3, o `createImageBitmap`
levou de 24 a 26 ms (p50), mais cerca de 6 ms de fila. Em B1, os 36 ms incluem a fila. Um comparativo separou o custo:

| Decodificação, em janela escondida (ms por quadro) | 1920×1080 | 3840×1080 |
|---|---|---|
| `createImageBitmap`, o usado em A e B | 14,5 | 28,1 |
| `createImageBitmap`, dois ao mesmo tempo | 10,4 | 18,9 |
| `ImageDecoder` (WebCodecs, saída I420) | 6,3 | 12,9 |
| `ImageDecoder`, dois ao mesmo tempo | 3,8 | 8,4 |

- **Observado:** tirar a conversão de cor não ajudou (14,3 e 30,0 ms), e só criar e ler o `Blob` levou 1,3 e 1,9 ms. No
  Extra, decodificar levou 14,3 ms (p50) e 16,7 ms (p95), no limite. Em A, em janela escondida, o `ImageDecoder` baixou
  o p95 até o rAF de 30,8 para 21,5 ms e a CPU do WebView2 de 142% para 84% de um núcleo.
- **Observado:** o trecho de C saiu do `VideoEncoder` do próprio WebView2 (`avc1.42E02A`, Baseline, nível 4.2, 13,1
  Mbit/s em média). A placa de vídeo decodificou (motor `VideoDecode` em 7%, quadros em NV12), em 0,5 ms (p50).
- **Deduzido:** decodificar dois quadros ao mesmo tempo daria folga; só o comparativo mediu isso. A decodificação de
  JPEG usa um núcleo por quadro: em um computador fraco, A pode não passar.

**Do Go até a página** (**observado**, A em janela escondida, que varia mais e só se compara entre si). O WebSocket fez
59,7 e 57,6 quadros por segundo, com p95 de 30,8 e 40,7 ms até o rAF e 4,2 e 5,6 ms até a chegada. O `Stream` do Wails
fez 59,1 e 29,2, com 40,1 e 551,6 ms até o rAF e 10,6 e 458 ms até a chegada; com `ImageDecoder`, 59,5, com 31,0 e
9,4 ms. Uma execução com o `Stream` travou (atraso de até 720 ms, gatilho desconhecido, computador em uso). O WebSocket
só escuta o próprio computador, em porta sorteada, e recusa (403) código ou origem errados ou ausentes.

**Deduzido:** o `Stream` guarda até 8 MiB ou 256 quadros por janela. Com a fila cheia, o `Send` espera, e o `TrySend`
recusa o quadro novo. O programa não vê a fila nem tira o quadro velho. Cabem uns 25 quadros de A, cerca de 0,4 s de
vídeo. O `SharedBuffer` do WebView2 não está na API pública do Wails.

### Memória, início e tamanho

| Janela (**observado**; sem vídeo, uma medida de cada) | Memória privada, programa / WebView2 (MB) | CPU | Processos do WebView2 |
|---|---|---|---|
| Aberta, com o vídeo A (média de três) | 54 / 109 | na tabela do vídeo | 6 |
| Aberta, com o vídeo B (média de três) | 93 / 129 | na tabela do vídeo | 6 |
| Escondida | 37 / 105 (total 142) | 1,7% de um núcleo | 6 |
| Destruída | 16 / 0 (total 16) | 0% | nenhum, em até 1 s |
| Recriada, sem vídeo | 17 / 64 (total 80) | 15% de um núcleo, ainda iniciando | 6 |

- **Observado:** com vídeo, o programa inclui os 60 quadros do teste (20 MB em A, 39 MB em B). CPU de 1,7% ou menos é
  imprecisa no Windows: vale como perto de zero. Com um gancho no evento, o botão de fechar só escondeu a janela.
- **Observado:** a janela escondida voltou em 13 ms até o próximo rAF e 28 ms até repintar. A destruída, em 340 ms até
  a página pronta e 438 ms até a primeira pintura. Destruir economiza 126 MB.
- **Observado:** do começo do processo até a primeira pintura, em nove aberturas, a mediana foi 0,69 s (de 0,54 a
  1,13 s). A janela apareceu em cerca de 0,54 s, e o Wails ficou pronto em 40 a 60 ms. Com a pasta de dados do
  WebView2 nova, 0,78 s (uma medida).
- **Observado,** com uma janela simples em Compose 1.13.0 e Java 25, sem vídeo, na área de trabalho oculta: 170 MB e de
  1,59 a 2,22 s até o primeiro quadro (três aberturas); ajustada (`SerialGC`, limite de 128 MB e cache AOT), de 156 a
  157 MB e de 1,13 a 1,30 s (três). Em disco, 120 MB, e mais 44 MB do cache. O teste do Wails foi na área visível.
- **Observado** (`-trimpath -ldflags "-s -w -H windowsgui"`): o programa do teste tem 14,0 MB, e 13,0 MB com
  `-tags production`; um Wails mínimo (janela, ícone e instância única) com essa marca, 10,6 MB; um Go vazio, 1,2 MB.
  O host de hoje tem 11,4 MB, compilado sem essas opções (não se compara direto).

### Página presa ao programa

**Observado** em cinco aberturas com `-tags production`, três com a proteção abaixo e duas sem ela, para comparar:

| O que a página fez | Com a proteção | Sem ela |
|---|---|---|
| Rodar o script de um arquivo do programa | Rodou | Rodou |
| Rodar um script escrito no meio da página, e `eval` | Recusados | Rodaram |
| Chamar o Wails por `fetch("/wails/runtime")` | Recusado | O Wails respondeu |
| Abrir imagem e `iframe` de outro endereço | Recusados | Nenhuma recusa |
| Pedir permissão para notificações | Negada | Concedida, com a pasta de dados nova |
| Pedir a localização | Negada | Não testado |
| Mostrar um nome com `&`, `<b>` e `"`, recebido por `ExecJS` | Igual, como texto | Igual, como texto |

Sem a proteção, mas na pasta de dados já usada, o navegador lembrou a recusa anterior.

A proteção tem três partes. A política de conteúdo vai no cabeçalho, pelo `Middleware` dos arquivos: `default-src`,
`form-action`, `base-uri` e `frame-ancestors` em `'none'`; `script-src`, `style-src` e `img-src` em `'self'`. As
permissões são negadas uma a uma. E um `Transport` vazio, com 404 para `/wails/`, tira da página as chamadas prontas do
Wails, como janelas, diálogos e área de transferência. Sobram o `postMessage`, da página para o programa, e o `ExecJS`,
na volta.

**Observado:** nada disso segura a janela. Um `window.open` e um `location.href` saíram para outro endereço nos dois
casos. A página de fora, servida no próprio computador, mandou mensagens ao programa, e os pedidos dela a
`http://wails.localhost` chegaram ao `Middleware`, embora ela não lesse a resposta. O programa sabe de onde vêm: pela
origem em `OriginInfo`, nas mensagens, e pelo cabeçalho `Origin`, nos pedidos.

**Deduzido** (código): a janela do Wails não tem opção pública para recusar uma navegação; a que existe é só do
`EmbeddedWebView`, experimental. O navegador continua aceitando um arquivo ou endereço arrastado (`AllowExternalDrop`):
a página precisa cancelar `dragover` e `drop`.

### Sem o WebView2

**Documentado:** o Windows 11 traz o WebView2, e o Windows 10 o recebeu nos aparelhos elegíveis, mas "A small number of
Windows 10 devices don't have the WebView2 Runtime installed" ([distribuição][distrib], [Evergreen][evergreen]). O
programa deve conferir e instalar (_bootstrapper_ de cerca de 2 MB, por usuário, sem administrador) ou mandar à página
da Microsoft, que tem [uma para quem só usa o programa][consumer]; detecta-se pelo valor `pv` do registro ou por
`GetAvailableCoreWebView2BrowserVersionString`.
No Windows 10 22H2, Edge e WebView2 são atualizados "until at least October 2028", sem o ESU ([suporte][suporte]).

**Observado**, apontando o Wails para uma pasta vazia no lugar do WebView2: o programa saiu com código 1 em cerca de
0,1 s, sem aviso, sem instalar e sem retirar o ícone. A mensagem `error calling Webview2Loader: no webview2 found`
foi para a saída de erro, que em um executável de janela ninguém vê. O `ErrorHandler` do teste não foi chamado; sem
definir um, o resultado foi o mesmo. Há como conferir antes: depois de `application.New`, sem abrir janela,
`app.Env.Info().PlatformInfo["WebView2"]` trouxe `159.0.4402.78` com o WebView2 e vazio com a pasta vazia.

**Deduzido** (código): o tratador se perde porque a falha chama `Close()`, que volta ao padrão antes do erro fatal
(`internal/webview2/pkg/edge/chromium.go`, linhas 184, 241 a 244 e 235). Um computador sem o WebView2 seguiria o mesmo
caminho, e o valor viria vazio. O instalador do Wails só existe na ferramenta de linha de comando dele.

### DPI

**Observado**, a 100% de escala: o Wails já deixa o processo em DPI por monitor v2. A chamada do produto antes da dele
não dá erro; depois, ou com manifesto (testado ao lado do `.exe`), dá "Acesso negado", sem quebrar nada.

### Janela e terminal

**Observado:** o programa de janela no terminal de quem o chamou (`AttachConsole`) não serve: o `cmd` não o espera.

| Como foi chamado | Resultado |
|---|---|
| `cmd /c`, `start "" /wait`, `Start-Process -Wait -NoNewWindow` ou entrada e saída em arquivos | Correto |
| Digitado no prompt do `cmd` | O prompt voltou na hora, e o `cmd` ficou com a palavra digitada |
| PowerShell, `& programa` | Não esperou; os dois disputam o teclado (desta vez o programa leu) |
| PowerShell, `& programa` com `Out-Host` | Esperou e leu, com os acentos errados |
| Sem terminal no processo pai, como em um duplo clique | `AttachConsole` falhou |

**Observado** com um terminal próprio (`AllocConsole`) e os pacotes do host: abriu com 120 colunas e 30 linhas, e a
tela do host (acentos, QR Code e PIN), lida de volta, saiu igual à de hoje; `R` e `X` chegaram sem `Enter`. Só com o
`signal.NotifyContext` do Go, o `Ctrl`+`C` e o fechar da janela não chegaram: o Windows encerrou o processo (código
`0xC000013A`). Com `SetConsoleCtrlHandler` chamado de novo depois do `AllocConsole`, chegaram, e o programa terminou
em ordem.

**Documentado:** o `AllocConsole` cria um terminal para quem não tem ([AllocConsole][alloc]). Ao fechar a janela dele, o
programa tem 5 s para terminar ([HandlerRoutine][handler]). Um programa que carrega a `user32.dll`, como o host, não
recebe pelo tratador o aviso de sair do Windows nem o de desligar: precisa de uma janela escondida
([SetConsoleCtrlHandler][ctrl]).

**Deduzido:** o tratador do Go, registrado no início do processo, não vale para o terminal criado depois. O terminal
próprio serve se o produto ligar a ele a entrada, a saída e o `log` e registrar os eventos de fim de novo. Ao fechar, o
tratador só pode voltar depois do fim em ordem, porque o Windows encerra o processo assim que ele volta.

### Fim do Windows e início com ele

**Deduzido** (código; nada executado):

- A janela principal do Wails, sempre escondida, recebe o pedido de fim (`WM_ENDSESSION`) e encerra o programa, com as
  outras janelas abertas ou não. Antes, chama `ShouldQuit`, a mesma função de um fim pedido pelo usuário. Ela não
  confere se o Windows desistiu de desligar, o que vem no `wParam` ([WM_ENDSESSION][endsession]). A opção
  `WndProcInterceptor` deixa o programa tratar a mensagem antes.
- O início com o Windows fica em `HKCU\Software\Microsoft\Windows\CurrentVersion\Run`, com os argumentos que o programa
  escolher. Ele só se diz ligado quando a entrada aponta para o mesmo executável, e não vê se o usuário o desligou no
  Gerenciador de Tarefas.

### Avisos do Windows

**Deduzido** (código) e, depois, **observado**: o serviço de avisos grava só no registro do usuário (`HKCU`), sem
administrador.

| Quando | Chave e valor |
|---|---|
| Ao iniciar | `Software\Classes\AppUserModelId\<Nome>`: `CustomActivator` (GUID sorteado uma vez), `DisplayName`, `IconUri` |
| Ao iniciar | `Software\Classes\CLSID\{GUID}\LocalServer32`: `"<executável>" %1` |
| Ao iniciar | `Software\Classes\CLSID\{0F82E845-CB89-4039-BDBF-67CA33254C76}\LocalServer32`: caminho do executável |
| Ao sair | `SOFTWARE\<Nome>\NotificationCategories`: `Categories` (JSON) |

A terceira chave vem da `go-toast` v2.0.3, que a monta com o GUID padrão antes de receber o do programa. Os avisos do
programa não a usam, mas os programas que usam a biblioteca a dividem, e o primeiro a gravar fica: um aviso de outro
programa que dependa dela abriria o nosso. Cada aviso grava também um ícone em `%TEMP%\<Nome>{GUID}.png`, tirado do
ícone de ID 3 do executável (sem ele, só registra o erro). Não se achou código que apague as chaves, e o envio usa só a
API do Windows (WinRT), sem PowerShell. O Wails não retira um aviso já mostrado. Tocar em um com o programa fechado faz
o Windows abrir o executável de `LocalServer32`, com ` -Embedding` no fim da linha ([LocalServer32][localserver]). Não
se conferiu o que chega no lugar do `%1`.

Dois avisos ao mesmo tempo se atrapalham: o segundo não espera a parte do Windows que o primeiro está iniciando
(`initialize`, em `bind_windows.go`), e os dois gravam o mesmo ícone em `%TEMP%`. O programa precisa mandar um de cada
vez.

O primeiro aviso também depende da _thread_ de onde sai. A `go-toast` inicia ali a parte do Windows que mostra os avisos
(`RoInitialize`), toma por erro qualquer resposta diferente de zero e não tenta de novo. **Observado** com avisos de
teste, em uma _thread_ onde o COM já estava iniciado: o primeiro aviso se perdeu, e o segundo apareceu, com o COM do
tipo MTA, ou derrubou o programa (`0xC0000005`), com o do tipo STA. Um driver, ou um programa que entra nos outros, pode
deixar uma _thread_ assim. No computador do teste isso não aconteceu: nenhuma das observadas antes, durante e depois de
uma sessão estava com o COM iniciado. O programa precisa mandar os avisos de uma _thread_ livre, o que o
`CoGetApartmentType` responde, e guardá-la só para eles.

Um aviso com emoji falha. O `go-ole` v1.3.0 diz ao Windows o tamanho do texto em caracteres (`NewHString`, em
`winrt.go`), mas um emoji ocupa duas unidades de UTF-16: o XML do aviso chega sem o fim e é recusado. Há um
[relato][emoji] aberto do mesmo erro.

### Manter o computador acordado

**Documentado** (nada executado): um programa pede ao Windows para não suspender e não apagar a tela com
[PowerSetRequest][powerset], que pede os dois tipos juntos, `PowerRequestSystemRequired` e
`PowerRequestDisplayRequired`, e existe desde o Windows 7. Fechar o pedido desfaz o efeito. Suspender pelo menu, pelo
botão ou pela tampa encerra o pedido. A função mais antiga, [SetThreadExecutionState][stes], vale por _thread_.

Sobre o protetor de tela, as fontes da Microsoft divergem. A página do `SetThreadExecutionState` diz que a função não o
impede. Um [engenheiro da empresa][chen] diz que ela é o jeito de um programa pedir que ele não entre. A página do
`PowerSetRequest` não fala dele. Por isso, a especificação não promete nenhum dos dois.

### Bibliotecas e licenças

**Observado** (`go version -m`), além da biblioteca padrão do Go (BSD de 3 cláusulas): `github.com/wailsapp/wails/v3`
v3.2.0 (MIT), `github.com/go-ole/go-ole` v1.3.0 (MIT), `golang.org/x/sys` v0.48.0 e `golang.org/x/term` v0.46.0 (BSD de
3 cláusulas) e, posto pelo teste, `github.com/coder/websocket` v1.8.14 (ISC).

**Deduzido** (código): o Wails traz código de terceiros dentro dele: seletor de arquivos (MIT, Harry Phillips), a
ligação com o WebView2 (MIT) e o carregador dele (ISC), de John Chadwick, partes do servidor de arquivos (MIT, Erik
Dubbelboer), adaptações do go-ole (MIT), estruturas de menu (MIT, adzm), o cálculo da posição das telas, inspirado no
Chromium (BSD de 3 cláusulas), os papéis dos menus, inspirados no Electron (MIT), e, no JavaScript embutido, nanoid e
is-callable (MIT) e HTMX (BSD de 2 cláusulas). Dos arquivos de `pkg/w32` que entram no programa, 17 têm direitos de "W32
Authors", "Winc Authors", Tad Vizbaras ou Ato Araki sem o texto da licença. Uma página de demonstração, também embutida
(`assets/alpha/index.html`), tem o estilo de um botão, `button-42`, sem crédito: a origem e a licença dele não foram
identificadas.

Outras duas bibliotecas do programa também copiam código. Com os avisos entra o `go-toast` v2.0.3 (Unlicense ou MIT,
pelo arquivo de licença do módulo), que o executável do teste não tinha e que usa modelos do `go-toast/toast` (MIT). O
`jpegn` v0.7.2, que o programa já usava para o JPEG, tem código do jpegli (BSD de 3 cláusulas) e, sem crédito, do
NanoJPEG (MIT) e do libjpeg (licença do IJG).

O `go-licenses` só lê módulos e deixa passar quase tudo isso. O `scripts/generate-notices.sh` lista cada cópia, com o
texto da licença, e para se a versão de uma dessas três bibliotecas mudar sem nova conferência.

**Documentado:** os projetos de origem desses 17 arquivos usam BSD de 3 cláusulas ([w32][w32] e
[clipboard][clipboard]) e MIT ([winc][winc]).

**Decisão do mantenedor (2026-12-30):** aceitos os 17 arquivos de `pkg/w32` sem o texto da licença, o estilo
`button-42`, de origem não identificada, e a licença do IJG, do código do libjpeg dentro do `jpegn`. Os textos das
licenças dos projetos de origem de `pkg/w32` e o do libjpeg estão reproduzidos no
[aviso de terceiros](../../../THIRD_PARTY_NOTICES.md).

### Cuidados para o produto

Do código do Wails, salvo a marca:

- Compilar com `-tags production`: sem ela, o modo é de depuração, com DevTools ligado.
- Desligar o menu de contexto (`DefaultContextMenuDisabled`). No modo de depuração, ele aparece mesmo assim.
- Definir a política de permissões (`Permissions`), negando cada tipo. Sem política, o Wails concede à página o que ela
  pedir, como câmera e microfone (`webview_window_windows.go`, linhas 2914 e 2915). Com ela, o tipo não citado cai na
  pergunta do WebView2.
- Prender a página ao programa, como [acima](#página-presa-ao-programa): política de conteúdo, sem as chamadas prontas
  do Wails, conferindo a origem de cada mensagem e sem nada que leve a outro endereço.
- Ignorar os argumentos da segunda abertura e só trazer a janela para a frente. Qualquer processo da sessão pode mandar
  argumentos à primeira, e a `EncryptionKey` não protege um programa de código aberto, porque qualquer um a lê.
- Dobrar o `&` nos textos do menu do ícone. O Wails os passa sem tratar (`menu_windows.go`), e o Windows faz do `&` uma
  tecla de atalho.
- Conferir o WebView2 antes de `app.Run()` e avisar, ou cair no terminal. Destruir a janela ao fechar.
- Não perguntar nada em `ShouldQuit` quando quem pede o fim é o Windows.
- Mandar os avisos um de cada vez, de uma _thread_ em que nada iniciou o COM ([acima](#avisos-do-windows),
  **observado**).
- Não depender da ordem das mensagens da página: cada uma roda em uma goroutine própria (`application.go`, linha 756),
  e duas seguidas podem chegar trocadas.
- Tratar a falha do WebView2 ao começar: o Wails só a escreve no log e acaba com o processo, sem chamar a função de
  erro do programa (**observado**). Nas outras falhas fatais, ele a chama antes de acabar.
- Alt+F4: o Wails o trata e fecha a janela. Para mandá-lo ao outro computador, registrar um atalho e enviar a tecla.
- Escolher a pasta de dados do WebView2 (`WebviewUserDataPath`); o padrão seria `%APPDATA%\<nome do executável>`.
- `ShowInactive` é experimental e manda a janela para trás das outras (**observado**).

De outras fontes:

- Para vídeo ao vivo, no futuro, usar WebSocket, não o `Stream` ([medida](#vídeo)).
- Não passar opções de linha de comando ao navegador do WebView2: a Microsoft pede para não usá-las em produção
  ([opções][flags]).

### O que não foi conferido

- Tela de 60 Hz de verdade: na de 60 Hz, o rAF continuou a cerca de 75 Hz (intervalos de 13,5 e 26,8 ms). Há só uma
  estimativa, **deduzida** dos tempos de cada quadro. A 75 Hz, a conta deu p95 cerca de 1,4 ms abaixo do medido. A
  60 Hz, deu de 31 a 32 ms, ou de 32,4 a 33,4 ms com esse desvio: passa, sem folga. No pior alinhamento entre o vídeo e
  a tela, chegaria a 36 ou 37 ms, acima do limite.
- Janela grande ou em tela cheia; captura de uma tela real, rede de verdade e o atraso total até a luz do monitor.
- O H.264 do `ffmpeg`, H.264 em 3840×1080, o vídeo a 30 por segundo, como hoje, e o envio de mouse e teclado.
- Gancho para a tecla Windows e o Alt+Tab. O Wails desliga os atalhos do navegador e não instala gancho (código). A
  página informou que `navigator.keyboard.lock` existe, mas o efeito não foi testado. Pelo conhecimento geral, sem
  documento nem teste: Win, Alt+Tab, Alt+Esc e Ctrl+Esc ficam com o Windows; um `WH_KEYBOARD_LL` em Go resolveria Win
  e Alt+Tab, mas não Ctrl+Alt+Del nem Win+L.
- O clique no ícone e o menu dele; arrastar um arquivo ou endereço para a janela; leitor de tela, foco e tema nela; o
  início junto com o Windows; o pedido para manter o computador acordado.
- Computador sem o WebView2 de verdade, placa de vídeo integrada, outra escala de DPI, Windows 11, `TrySend` e `Stream`
  com a janela na tela.
- Início a frio, sessão longa (vazamento de memória) e conexões de rede do próprio WebView2. O Chromium vem restringindo
  páginas que acessam o próprio computador (conhecimento geral); funcionou nesta versão.
- Terminal próprio no Windows 11 e no Windows Terminal, `Ctrl`+`C` de um teclado real, sair do Windows e desligar.

## Conclusões

1. Com o Wails 3, o programa em Go, sem CGO, tem janela e ícone ao lado do relógio. O código dele fica em um processo,
   mas o WebView2 abre outros seis. Os avisos do Wails funcionam, com os cuidados acima.
2. Para o vídeo de outro aparelho: no computador do teste, JPEG 1920×1080 a 60 por segundo passou o limite, e H.264
   passou com folga. JPEG 3840×1080, que o produto não envia hoje, não chega a 60 com `createImageBitmap`.
3. O resultado permite decidir a tecnologia da janela, no
   [ADR-0016](../../architecture/adr/ADR-0016-windows-window.md), e especificá-la, na
   [SPEC-014](../../specs/SPEC-014-windows-window.md), com os cuidados acima. Não permite dar o papel de controlador por
   resolvido: faltam mouse e teclado, captura e rede reais, janela grande e tela de 60 Hz.
4. Das outras, o Fyne pede compilador C, o walk não tem commit desde 2021, e o MyGo é beta. O Compose usou cerca do
   dobro da memória e demorou mais para abrir. Gio, MyGo e Flutter não foram testados. O Wails v3.2.0 tinha quatro dias
   no teste, e o WebView2 se atualiza sozinho: o que foi medido pode mudar.

## Evidências

- **Quadros:** 60 imagens sintéticas diferentes (papel de parede com ruído, editor de código, foto sintética, lista de
  arquivos, barra de tarefas), codificadas antes com o codificador e a qualidade do produto (`jpegn`, q80, 4:2:0).
  Média de 325 KiB em 1920×1080 (160 Mbit/s) e 646 KiB em 3840×1080 (317 Mbit/s), mais que os 199 KiB do RES-003.
- **Medida:** um quadro a cada 1/60 s, por WebSocket local; um Web Worker decodifica um por vez e desenha em
  `OffscreenCanvas`, e só o quadro mais novo espera. 5 s de aquecimento e 20 s de medida (1.200 quadros) por execução.
  Janela de 480×300, sem tomar o foco, na tela de 75 Hz. CPU e memória privada, uma leitura por segundo.
- **Relógios e prova:** 60 idas e voltas antes e depois de cada execução (mínimo de 0,1 ms, deriva de até 0,06 ms). Um
  atraso proposital de 50 ms apareceu como 50,4 a 50,9 ms.
- **Computador:** AMD Ryzen 5 3600 (6 núcleos, 12 lógicos), 15,9 GB, NVIDIA RTX 3060, Windows 10 22H2 (19045), duas
  telas de 1920×1080 a 100%, a 75 e a 60 Hz. WebView2 159.0.4402, Go 1.27.5 e Wails v3.2.0.
- **Dados brutos** (medidas e código): fora do repositório. **Páginas lidas** em 2026-12-27: os links deste documento.

[wails]: https://github.com/wailsapp/wails/blob/master/SECURITY.md
[migracao]: https://github.com/wailsapp/wails/blob/master/docs/mpress/content/migration/v2-to-v3.md
[gio-install]: https://gioui.org/doc/install
[gio]: https://github.com/gioui/gio
[mygo]: https://github.com/egoist/mygo
[mygo-video]: https://github.com/egoist/mygo/blob/v1.0.0-beta.17/docs/ui/video.md
[emoji]: https://github.com/wailsapp/wails/issues/6637
[fyne]: https://github.com/fyne-io/fyne
[walk]: https://github.com/lxn/walk/commits/master/
[compose]: https://github.com/JetBrains/compose-multiplatform/releases
[compose-tray]: https://kotlinlang.org/docs/multiplatform/compose-desktop-tray.html
[compose-dist]: https://kotlinlang.org/docs/multiplatform/compose-native-distribution.html
[rustdesk]: https://github.com/rustdesk/rustdesk
[novnc]: https://github.com/novnc/noVNC
[crd]: https://support.google.com/chrome/answer/1649523
[alloc]: https://learn.microsoft.com/en-us/windows/console/allocconsole
[handler]: https://learn.microsoft.com/en-us/windows/console/handlerroutine
[ctrl]: https://learn.microsoft.com/en-us/windows/console/setconsolectrlhandler
[endsession]: https://learn.microsoft.com/en-us/windows/win32/shutdown/wm-endsession
[consumer]: https://developer.microsoft.com/microsoft-edge/webview2/consumer/
[localserver]: https://learn.microsoft.com/en-us/windows/win32/com/localserver32
[w32]: https://github.com/AllenDang/w32/blob/master/LICENSE
[winc]: https://github.com/tadvi/winc/blob/master/LICENSE
[clipboard]: https://github.com/atotto/clipboard/blob/master/LICENSE
[flags]: https://learn.microsoft.com/en-us/microsoft-edge/webview2/concepts/webview-features-flags
[powerset]: https://learn.microsoft.com/en-us/windows/win32/api/winbase/nf-winbase-powersetrequest
[stes]: https://learn.microsoft.com/en-us/windows/win32/api/winbase/nf-winbase-setthreadexecutionstate
[chen]: https://devblogs.microsoft.com/oldnewthing/20090820-00/?p=17043
[distrib]: https://learn.microsoft.com/en-us/microsoft-edge/webview2/concepts/distribution
[evergreen]: https://learn.microsoft.com/en-us/microsoft-edge/webview2/concepts/evergreen-vs-fixed-version
[suporte]: https://learn.microsoft.com/en-us/deployedge/microsoft-edge-supported-operating-systems
