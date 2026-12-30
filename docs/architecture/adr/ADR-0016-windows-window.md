---
id: ADR-0016
title: Janela do programa do Windows em HTML, com o Wails 3
status: Accepted
created: 2026-12-27
updated: 2026-12-27
related: [ADR-0002, ADR-0005, ADR-0009, FR-013, RULE-001, RULE-002, RES-007, RES-010, SPEC-003, SPEC-014]
superseded_by:
---

# ADR-0016 — Janela do programa do Windows em HTML, com o Wails 3

## Contexto

O mantenedor decidiu em 2026-12-27 que o programa do Windows ganha uma janela, um ícone ao lado do relógio e avisos na
versão 0.2.0 ([FR-013](../../product/requirements.md)). No mesmo dia, disse que mais para frente esse programa também
vai controlar outros computadores e celulares ([roadmap](../../product/roadmap.md#depois)). A tecnologia desse papel
ainda está em estudo. Para fechar a 0.2.0, ele escolheu o caminho mais fácil para a janela, sem esperar pelo estudo.

O que já está decidido e pesa nesta escolha:

- O [ADR-0005](ADR-0005-host-boundaries-and-packages.md) fixou um programa em Go, em um processo só, sem CGO, com
  núcleo testável fora do Windows. Definiu o terminal como interface no MVP.
- Testes nunca usam entrada real nem o ambiente de quem está no computador ([RULE-002](../../product/rules.md)).
- O vídeo de hoje é JPEG de até 1920×1080, a 30 quadros por segundo
  ([SPEC-003](../../specs/SPEC-003-screen-streaming.md)), e o roadmap prevê até 60. O H.264 é opcional
  ([ADR-0009](ADR-0009-video-codec-selection.md)).
- O protocolo em Go já codifica e decodifica todas as mensagens nos dois sentidos. O aplicativo do celular tem a mesma
  parte em Kotlin, mais a lógica de quem controla (`:client-core`), sem depender do Android.
- O programa é um arquivo só, que abre sem instalador nem administrador.

## Problema

Com que tecnologia fazer a janela do programa do Windows agora, sem amarrar a do papel de controlador, que vem depois?

## Alternativas consideradas

Os fatos de cada uma, com as fontes, estão no
[RES-010](../../knowledge/research/RES-010-windows-window-toolkit.md#candidatas).

### A. Continuar só com o terminal

- Vantagens: nada muda; o programa fica pequeno.
- Desvantagens: não atende ao [FR-013](../../product/requirements.md): não há ícone ao lado do relógio, aviso nem
  janela, e o terminal não mostra vídeo.

### B. Janela em HTML dentro do programa em Go, com o Wails 3

O Wails abre uma janela do WebView2, o navegador que a Microsoft distribui com o Windows, e mostra telas que vão dentro
do programa.

- Vantagens: um programa só, na linguagem que ele já usa; traz ícone ao lado do relógio, avisos, início com o Windows e
  instância única; textos, foco, leitor de tela, tema e escala por conta do navegador, que também decodifica JPEG e
  H.264.
- Desvantagens: depende do WebView2, que falta em poucos computadores com Windows 10; o WebView2 abre outros processos e
  usa mais memória que uma janela nativa; o projeto ganha telas em mais uma linguagem; a versão 3 do Wails é nova.
- Três variações ficaram de fora. O Wails 2 também tem versão estável, mas não traz o ícone ao lado do relógio. O MyGo
  promete o mesmo que o Wails 3, também sem CGO, mas ainda é beta e tem três meses. Usar o WebView2 sem biblioteca
  deixaria por nossa conta a janela, o ícone, os avisos e as chamadas ao WebView2.

### C. Janela desenhada em Go

- **Gio:** não usa CGO no Windows, mas ainda é anterior à 1.0 e pode mudar a cada versão. A documentação lida não fala
  de ícone ao lado do relógio, avisos, vídeo nem leitor de tela no Windows.
- **Fyne:** tem ícone e avisos, mas pede um compilador C, contra o [ADR-0005](ADR-0005-host-boundaries-and-packages.md).
- **walk:** funciona sem CGO, mas o último commit é de janeiro de 2021.
- Em todas, decodificar e desenhar o vídeo ficaria por nossa conta.

### D. Segundo programa em Kotlin, com o Compose

A janela seria um programa à parte, com o mesmo Compose do aplicativo do celular.

- Vantagens: quando o computador for controlador, aproveita a lógica já escrita e testada no celular; as telas usam a
  mesma linguagem do aplicativo.
- Desvantagens: dois programas e uma conversa entre eles para especificar, proteger e testar; o Java vai junto no
  pacote; a documentação lida não fala de instância única, início com o Windows, vídeo nem H.264; e o que ele aproveita
  não é usado na 0.2.0. No computador do teste, uma janela simples usou de 156 a 170 MB e levou de 1,13 a 2,22 s para
  abrir. A do Wails usou 80 MB e levou 0,69 s.

### E. Flutter

- Vantagens: serve ao computador e ao celular; o RustDesk, outro programa de controle remoto, o usa.
- Desvantagens: mais uma linguagem, que não aproveita nem o Go nem o Kotlin, e os mesmos dois programas da
  alternativa D.

## Decisão

Adotar a **alternativa B**:

1. **Um programa só.** A janela roda no processo do host. O papel de controlador terá ADR próprio, que decide também
   onde aparece a tela do outro aparelho: nesta janela ou em uma nativa.
2. **Wails 3 como biblioteca.** A versão fica fixa no `go.mod`, e o Go do projeto sobe para o que ela pede. O programa
   compila com `go build`, sem CGO e sem a ferramenta de linha de comando do Wails. Usa sempre `-tags production`, que
   desliga as ferramentas de depuração da página, e `-H windowsgui`, que não abre um terminal.
3. **Telas em HTML, CSS e JavaScript** dentro do executável, sem framework, sem `npm` e sem nada baixado no uso. Elas
   só usam recursos comuns da web. O que muda de um sistema para outro, mandar uma mensagem ao programa, fica em uma
   função só.
4. **Fronteira.** O que a janela mostra é um estado calculado em Go, sem Windows e sem Wails, e testado assim. Só um
   adaptador importa o Wails: ele entrega o estado à página e recebe dela uma lista fechada de comandos. A página não
   decide nada sobre PIN, sessão ou autorização. Nenhum teste importa esse adaptador, como já vale para o `sendinput`.
5. **Segurança da página.** O Wails 3.2.0 não impede a janela de ir para outro endereço, e a página que aparecesse nela
   conseguiria mandar pedidos ao programa ([RES-010](../../knowledge/research/RES-010-windows-window-toolkit.md#página-presa-ao-programa)).
   Por isso:
   - A política de conteúdo (CSP) só aceita arquivos que vêm dentro do programa. Recusa o que é de fora, script escrito
     no meio da página e qualquer ligação de rede.
   - A página não tem links para fora e recusa o que for arrastado para ela.
   - As chamadas prontas do Wails, como janelas, diálogos e área de transferência, são recusadas. Um comando só chega
     por mensagem, e o adaptador ignora a que não vem da página do programa.
   - Todo pedido de permissão do navegador é negado, e o menu de contexto dele fica desligado.
   - O nome do aparelho entra como texto. No menu do ícone, o `&` vai dobrado, para não virar tecla de atalho.
   - Na 0.2.0, a janela não abre nenhuma porta. O vídeo de outro aparelho pode precisar de uma, só no próprio
     computador, com ADR próprio.
6. **Janela fechada.** Fechar a janela a destrói, e o WebView2 sai da memória. O programa continua ao lado do relógio.
7. **Terminal.** Continua no mesmo programa, com `-terminal`, para diagnóstico, em uma janela de terminal própria. A
   regra 7 do [ADR-0005](ADR-0005-host-boundaries-and-packages.md) passa a valer só para esse modo. As outras não mudam.
8. **Sem o WebView2,** uma mensagem do Windows diz o que falta e oferece abrir a página da Microsoft para instalá-lo. O
   programa não instala nada sozinho. Com `-terminal`, ele funciona sem o WebView2.
9. **Escolhas do usuário.** Ficam em um arquivo ao lado da lista de aparelhos, com as regras da
   [SPEC-014](../../specs/SPEC-014-windows-window.md#o-que-o-programa-guarda). O início com o Windows fica só no registro
   do usuário, de onde o Windows o lê.

## Justificativa

- **É o caminho mais curto para a 0.2.0.** Aproveita o programa e a linguagem que já existem. Das alternativas com um
  programa só e sem CGO, é a única com versão estável, mantida, e com o ícone e os avisos na documentação lida.
- **Não fecha o caminho do papel seguinte.** No
  [teste](../../knowledge/research/RES-010-windows-window-toolkit.md#vídeo), a janela desenhou JPEG de 1920×1080 a 59 ou
  60 quadros por segundo, o dobro do ritmo de hoje, e 95% deles levaram até 31 ms para chegar à tela. Com H.264, 60 e
  14 ms. Em 3840×1080, que o produto não envia, foram de 32 a 40 por segundo. Acima de 60, nada foi medido na janela.
- **O custo de errar é contido.** O estado e as regras não dependem do Wails. Trocar de tecnologia refaz o adaptador e
  as telas, não o programa.
- A alternativa D só compensa quando o computador for controlador, e cobra dois programas desde já. Parte do que ela
  aproveita é só de toque, e o protocolo em Go já fala os dois lados.

## Consequências

**Boas:**

- Um arquivo só, com a janela e o terminal.
- Fechada, a janela não pesa: no teste, 16 MB, contra 142 MB com ela só escondida. Reabrir levou menos de meio segundo.

**Preço:**

- **Memória:** com a janela aberta e sem vídeo, o teste usou 80 MB, em sete processos.
- **WebView2:** ele se atualiza sozinho. Um defeito novo pode aparecer sem versão nova do Lazy Remote.
- **Wails novo:** a versão 3.2.0 tinha quatro dias no teste. Trocar de versão pede conferir a janela de novo, e o
  [RES-010](../../knowledge/research/RES-010-windows-window-toolkit.md#cuidados-para-o-produto) lista os cuidados. A
  mensagem de quando o WebView2 não começa depende de como essa versão escreve no log: se isso mudar, o programa volta
  a fechar sem dizer nada nesse caso.
- **Bibliotecas e licenças:** o Wails e as dele entram no `go.mod` e no aviso de terceiros, e o executável cresce. O
  Wails também traz código copiado de outros projetos. O gerador do aviso só lê módulos e não vê esse código: ele passa
  a acrescentá-lo. Uma parte, em `pkg/w32`, veio sem o texto da licença.
- **Go:** a versão mínima sobe de 1.24 para a que o Wails pede, hoje 1.26, no CI e nos computadores de desenvolvimento.
- **Terminal:** `-terminal` abre uma janela própria. Quem o chama de um `cmd` ou PowerShell não vê a saída ali, e o
  comando não espera o programa terminar.
- **Rastro no Windows:** os avisos gravam no registro do usuário e um ícone em `%TEMP%`, e o WebView2 guarda dados na
  pasta do usuário. Sem desinstalador, isso fica depois que o programa é apagado. Uma das chaves dos avisos é a mesma
  para todos os programas que usam a biblioteca `go-toast`: a de quem grava primeiro fica, e o aviso de outro programa
  poderia abrir o Lazy Remote.
- **Mais uma linguagem** no host, com regras próprias nos padrões de código.

**Falta confirmar antes de virar produto:**

| O que | Situação | Como confirmar |
|---|---|---|
| Avisos do Windows com botão, e o clique e o menu do ícone | Lidos no código; não executados | Conferência no computador (`VAL`) |
| Aviso do Windows com emoji | Falha, por um defeito da biblioteca (código e [relato](https://github.com/wailsapp/wails/issues/6637)) | O programa tira os emojis do aviso; teste de unidade e `VAL` |
| Fim em ordem quando o Windows desliga ou o usuário sai dele, também com a janela fechada | O Wails trata o pedido do Windows (código); não testado | Teste com o pedido simulado e `VAL` |
| Arquivo ou endereço arrastado para a janela | O Wails deixa o navegador aceitá-lo (código); a página o recusa; não testado | `VAL` |
| Chave dos avisos dividida com outros programas | Lida no código | O programa apaga a que ele mesmo criou; teste com registro simulado |
| Código do Wails sem o texto da licença, em `pkg/w32`, ou sem crédito, em uma página de demonstração | Os projetos de origem do primeiro usam BSD de 3 cláusulas e MIT, e o aviso de terceiros reproduz os textos deles; a origem do segundo não foi identificada ([RES-010](../../knowledge/research/RES-010-windows-window-toolkit.md#bibliotecas-e-licenças)) | Decisão do mantenedor antes da versão |
| Outra escala de tela e Windows 11 | Não testados | `VAL`, quando houver onde |
| Computador sem o WebView2 | Falta simulada; o Wails fecha sem avisar, e há como conferir antes | Teste com a falta simulada |
| Aviso do firewall, se o executável mudar de nome ou de pasta | As regras valem por programa ([RES-007](../../knowledge/research/RES-007-real-input-on-windows.md)) | Primeira abertura da versão nova |
| Tecla Windows, `Alt`+`Tab`, mouse e teclado pela janela, vídeo pela rede e janela grande | Não testados | Pesquisa própria, antes do papel de controlador |

Com a aceitação, estes documentos mudam junto com o código:

| Documento | O que muda |
|---|---|
| [SPEC-014](../../specs/SPEC-014-windows-window.md) | O comportamento da janela, do ícone e dos avisos |
| [Visão da arquitetura](../overview.md) | A janela entre os adaptadores, o WebView2 e a versão do Go |
| [Perfil do projeto](../../governance/project-profile.md) | Tecnologia da interface do host e comandos |
| [Padrões de código](../../governance/coding-standards.md) | Regras de HTML, CSS e JavaScript |
| [Estratégia de testes](../../quality/test-strategy.md) | O que se testa sem abrir a janela |
| [README](../../../README.md) | Como abrir o programa e o terminal de diagnóstico |

## Referências

- [FR-013](../../product/requirements.md), [RULE-001 e RULE-002](../../product/rules.md).
- [ADR-0002](ADR-0002-video-pipeline.md), [ADR-0005](ADR-0005-host-boundaries-and-packages.md),
  [ADR-0009](ADR-0009-video-codec-selection.md).
- [RES-010](../../knowledge/research/RES-010-windows-window-toolkit.md): fatos das candidatas, teste e fontes externas.
- [SPEC-014](../../specs/SPEC-014-windows-window.md).
