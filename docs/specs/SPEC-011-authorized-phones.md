---
id: SPEC-011
title: Celulares autorizados e escolha do PIN no computador
status: Implemented
created: 2026-12-24
updated: 2026-12-27
related: [FR-001, FR-005, FR-010, RULE-001, RULE-002, ADR-0004, ADR-0005, ADR-0006, ADR-0007, ADR-0014, ADR-0015, RES-006, SPEC-001, SPEC-002, SPEC-006, SPEC-012]
superseded_by:
---

# SPEC-011 — Celulares autorizados e escolha do PIN no computador

## Resumo

Descreve como o computador escolhe se um celular precisa de um PIN em toda sessão ou só na primeira vez, como ele
reconhece um celular que já entrou, como o usuário do computador vê e remove esses celulares e o que muda no aplicativo.
O pareamento por PIN continua como na [SPEC-002](SPEC-002-connection-pairing-and-session.md).

## Escopo

**Dentro:**

- A opção do PIN no programa do computador.
- A lista de celulares autorizados: quem entra nela, o que ela guarda e como remover.
- A entrada sem PIN, no aplicativo, no protocolo e no computador.
- Os textos do aplicativo que dizem se será preciso um novo PIN.

**Fora:**

- Geração, validade e bloqueio do PIN, e a volta depois de uma queda
  ([SPEC-002](SPEC-002-connection-pairing-and-session.md)).
- O reconhecimento do computador em outro endereço e o que o aplicativo guarda de cada computador
  ([SPEC-012](SPEC-012-known-computers.md#o-que-o-aplicativo-guarda)).
- A janela do programa do Windows, que terá a própria especificação. Aqui, a opção e a lista ficam no terminal.
- Uma escolha diferente para cada celular.
- Pedir a digital ou a senha do celular antes de entrar.

## Comportamento

### Opção do PIN no computador

A opção de linha de comando `-pin` é dada ao iniciar o host e vale para todos os celulares:

| Valor | Comportamento |
|---|---|
| `session` (padrão) | Toda sessão nova começa com um PIN. A lista de celulares autorizados não é usada nem mostrada |
| `once` | Um celular da lista começa sessões sem PIN. Os outros precisam do PIN e entram na lista ao acertá-lo |

- Com outro valor, o host não inicia e mostra os dois valores aceitos.
- Nenhuma mensagem do protocolo muda a opção nem a lista. Quem controla o computador em uma sessão pode mudá-las por
  ele, como faria com qualquer programa ou arquivo do usuário.
- Usar `session` não apaga a lista: ela volta a valer quando o host é iniciado com `once`.

### Chave do celular

- O aplicativo tem uma chave para cada computador e a apresenta, dentro do TLS
  ([ADR-0014](../architecture/adr/ADR-0014-authorized-phones.md)), só na conexão que segue com ele. Ela é escolhida
  depois de o computador provar a identidade e antes de a chave sair; as outras são fechadas sem recebê-la
  ([SPEC-012](SPEC-012-known-computers.md#conectar-a-um-computador-conhecido)). O computador é reconhecido pela
  identidade, e não pelo endereço ([ADR-0015](../architecture/adr/ADR-0015-computer-identity-and-search.md),
  [SPEC-012](SPEC-012-known-computers.md#identidade-do-computador)).
- A chave é criada antes da primeira conexão com o computador. Antes do primeiro pareamento, o aplicativo não sabe a
  identidade, e a chave é provisória. Se o certificado apresentado já tem chave, a de um computador conhecido ou a que
  ficou de um PIN sem resposta, vale essa, e a provisória criada para a tentativa é apagada. Concluído o pareamento, a
  provisória que vale vira a chave do computador.
- Ao voltar a `Idle` sem completar o primeiro pareamento, o aplicativo apaga a chave provisória, a não ser que algum PIN
  enviado tenha ficado sem resposta: o host pode ter aceitado. Nesse caso, ela fica guardada com a identidade de quem
  recebeu o PIN, e só ele a recebe na tentativa seguinte; outro computador desconhecido recebe uma chave nova. Isso não
  torna o computador conhecido: ele não entra na lista.
- Um computador pareado por uma versão anterior do aplicativo ganha a chave na próxima conexão. O que essa versão
  guardou do mesmo computador em endereços diferentes vira uma entrada só, com uma só chave
  ([SPEC-012](SPEC-012-known-computers.md#o-que-o-aplicativo-guarda)).
- `"Esquecer computador"` apaga tudo daquele computador, com todos os endereços: a chave, a impressão digital e a
  informação de que ele já autorizou este celular.
- Antes de conectar, o aplicativo assina um texto de teste, porque uma chave com defeito derrubaria a conexão durante o
  TLS. Se a assinatura falha duas vezes seguidas, ele apaga a chave, cria outra e testa de novo. Sem nenhuma que
  funcione, conecta sem chave: o celular entra com o PIN e não é autorizado. Na volta depois de uma queda, ele não
  troca a chave: conecta sem ela, porque o token basta.
- Quando só o certificado diz qual é o computador, como em um endereço digitado ou lido por QR Code, o teste da chave
  dele é feito nesse momento. Se a assinatura falha duas vezes, a conexão segue sem chave, com o PIN, e a troca fica
  para a conexão seguinte; sem PIN digitado, o computador responde `pin_required`, e a tela de PIN abre.

### Como um celular é autorizado

1. Com `once`, o celular que acerta o PIN em uma conexão com a chave entra na lista, e a lista é gravada antes de o host
   responder `SessionAccepted`.
2. A resposta diz ao celular se ele poderá voltar sem PIN (`authorized`), também na volta depois de uma queda. Ao
   receber 1, o aplicativo guarda que aquele computador, em qualquer endereço, já o autorizou, e só
   `"Esquecer computador"` apaga isso: o computador pode passar a `session` e depois voltar a `once`.
3. Se a chave já está na lista, a entrada é atualizada com o nome atual. Uma falha ao gravar esse nome ou a data do
   último uso não muda nada para o celular: ele entra e continua autorizado.

### Lista de celulares autorizados

- Fica em `%APPDATA%\LazyRemote\authorized-phones.json`. Cada entrada tem o nome do celular, o SHA-256 da chave pública,
  a data da autorização e a do último uso. O arquivo não tem PIN, token nem nada que sirva para entrar.
- Guarda até 9 celulares, na ordem em que foram autorizados. Com a lista cheia, um celular novo entra com o PIN, não é
  autorizado, e o terminal avisa.
- A gravação é feita em um arquivo novo, que troca de lugar com o antigo, para uma falta de energia não deixar a lista
  pela metade.
- **Nome do celular:** o que o usuário deu a ele no Android ou, se estiver vazio, o modelo. O aplicativo corta o nome
  em 64 bytes, sem partir um caractere; para o host, um nome maior é erro de protocolo. O host tira do nome os
  caracteres de controle e os invisíveis, para ele não mexer no terminal, e mostra `"Celular sem nome"` se nada
  sobrar.

### Limite de PINs errados

Com `once`, acertar o PIN dá acesso até a remoção. Por isso, além do bloqueio por IP da
[SPEC-002](SPEC-002-connection-pairing-and-session.md#bloqueio-por-ip), o host conta os PINs errados de todos os IPs:

- No 20º PIN errado em 5 minutos, todo PIN passa a receber `AuthRejected(locked_out, retry_after_ms)`, sem ser
  verificado, por 5 minutos. Depois disso, a contagem recomeça do zero.
- Só conta o PIN que o host verificou: o de um IP já bloqueado fica de fora. Um pareamento bem-sucedido não zera a
  contagem.
- A entrada sem PIN continua valendo, e a sessão em andamento não é afetada.
- Com `session`, vale só o bloqueio por IP.

### Entrar sem PIN

1. Ao tocar em um computador que já autorizou o celular, ou em `"Conectar de novo"` depois de uma sessão com ele, o
   aplicativo vai direto a `Connecting`, sem a tela de PIN: TCP, TLS, conferência da impressão digital do computador,
   `Hello` e `AuthorizedRequest`. Um endereço digitado ou lido por QR Code só pula a tela de PIN quando algum dos
   endereços escolhidos está **guardado** para um computador que autorizou o celular; o que a procura achou não conta.
   Aí, quem responde diz qual é o computador
   ([SPEC-012](SPEC-012-known-computers.md#endereço-digitado-ou-lido-por-qr-code)):
   - segue só um computador que autorizou o celular;
   - sem resposta de nenhum deles, nada do protocolo é enviado: se respondeu outro computador conhecido, a tela de PIN
     abre com o nome dele; se só um desconhecido, aparece o
     [aviso de computador diferente](SPEC-002-connection-pairing-and-session.md#cliente-android).

   Com o PIN digitado, vai sempre o `PairRequest` com ele, também a um computador que já autorizou o celular.
2. O host responde pela primeira linha que servir. Conferir a lista e começar a sessão são uma operação só: uma remoção
   acontece antes ou depois dela, nunca no meio.

| Situação no computador | Resposta |
|---|---|
| Há uma sessão, ativa ou em espera de reconexão, que não é deste celular | `AuthRejected(session_busy)` |
| A opção é `session`, a conexão não tem chave ou a chave não está na lista | `AuthRejected(pin_required)` |
| A sessão que existe é deste celular | Ela termina com `Close(replaced)`, com as teclas soltas e o token invalidado, e uma nova começa |
| Não há sessão | Uma sessão nova começa |

3. A sessão que começa assim é igual às outras: token novo, PIN mostrado descartado e um PIN novo quando ela termina.
   Toda sessão guarda a chave com que começou, e a volta com o token não a muda.
4. `pin_required` não conta como PIN errado. O bloqueio por IP vale só para tentativas com PIN: um celular autorizado
   entra mesmo de um IP bloqueado, sem mudar o contador.
5. Com `pin_required`, o aplicativo abre a tela de PIN com o aviso de que o computador pediu um novo PIN. A chave fica,
   e na vez seguinte ele tenta de novo sem PIN.
6. Cancelar em `"Conectando"`, ou usar o Voltar do Android, retorna a `Idle`, porque não houve tela de PIN.
7. As outras falhas seguem a [SPEC-002](SPEC-002-connection-pairing-and-session.md#erros). Com um computador diferente
   do esperado, a chave não é apresentada.

Depois do fim de uma sessão, o aplicativo nunca entra de novo sozinho: é sempre por um toque do usuário.

### Remover um celular no computador

| Estado do host | Tecla | Efeito |
|---|---|---|
| `Waiting`, com `once` | `1` a `9`, o número do celular na lista | Pergunta se deve remover; `S` remove, e qualquer outra tecla cancela |
| `Active` ou `AwaitingReconnect`, com um celular autorizado | `X` | Remove o celular e encerra a sessão como `R`, sem perguntar |
| `Active` ou `AwaitingReconnect` | `R` | Encerra a sessão, como na [SPEC-006](SPEC-006-session-termination.md). Um celular autorizado continua na lista e pode voltar sem PIN |

- Remover tira o celular da lista e encerra a sessão dele, nesta ordem e em uma operação só: um pedido dele que chegue
  junto não começa outra. Na próxima vez, ele recebe `pin_required`.
- Uma sessão que começa fecha a pergunta de remoção, sem remover; depois disso, vale o `X`. Um `S` dado antes de a
  pergunta fechar remove e encerra, mesmo que a sessão daquele celular tenha acabado de começar.
- `Enter` é ignorado na pergunta, porque alguns terminais só entregam a tecla depois dele.

### O que muda no protocolo

| Mensagem | Mudança |
|---|---|
| `AuthorizedRequest` (`0x07`, do cliente para o host, vazia) | Nova. Pede para entrar com a chave apresentada no TLS. Ocupa o lugar de `PairRequest` ou `ResumeRequest` na sequência |
| `PairRequest` | Ganha `phone_name str16` depois do PIN, de 0 a 64 bytes; acima disso, erro de protocolo |
| `SessionAccepted` | Ganha `authorized u8` (0/1): 1 quando este celular poderá entrar sem PIN |
| `AuthRejected.reason` | Ganha o valor 6, `pin_required`: a chave não basta, e é preciso um PIN. `retry_after_ms` é 0 |
| `Close(replaced)` | Vale também para a conexão trocada por uma sessão nova do mesmo celular. Só nesse caso o token é invalidado: se a conexão antiga tentar voltar, recebe `token_invalid` |

- As mudanças sobem a versão do protocolo. O host e o aplicativo são atualizados juntos.
- O host pede o certificado do cliente sem exigi-lo e olha só a chave pública: o nome e a validade do certificado não
  contam. A retomada de sessões do TLS fica desligada.

## Cenários

### Cenário 1 — Primeira vez e volta

- **Dado** o host iniciado com `-pin once` e um celular que nunca entrou
- **Quando** o usuário digita o PIN certo, encerra a sessão e depois toca nesse computador
- **Então** o celular aparece em `"Aparelhos autorizados"`, e a segunda sessão começa sem PIN

### Cenário 2 — O computador volta a pedir o PIN

- **Dado** um celular autorizado e o host reiniciado sem a opção
- **Quando** o usuário toca no computador
- **Então** o aplicativo mostra a tela de PIN com `"O computador pediu um novo PIN para este celular."`, e o PIN certo
  abre a sessão

### Cenário 3 — Remover durante a sessão

- **Dado** uma sessão `Active` de um celular autorizado
- **Quando** o usuário do computador pressiona `X`
- **Então** a sessão termina em até 1 segundo, o celular sai da lista, e a tentativa seguinte dele abre a tela de PIN

### Cenário 4 — Aplicativo fechado à força

- **Dado** uma sessão de um celular autorizado, com o aplicativo fechado à força e o host em `AwaitingReconnect`
- **Quando** o usuário abre o aplicativo e toca no computador
- **Então** uma sessão nova começa na hora, sem esperar os 30 s e sem o aviso de computador ocupado

### Cenário 5 — Dados copiados para outro celular

- **Dado** uma cópia do que o aplicativo guarda, com o certificado do celular, em outro aparelho
- **Quando** esse aparelho tenta entrar sem PIN
- **Então** o TLS recusa a conexão, porque a chave não foi junto, e nada é aplicado no computador

### Cenário 6 — O computador muda de endereço

- **Dado** um computador que autorizou o celular e mudou de `192.168.0.10:47321` para `10.0.0.5:47321`
- **Quando** o usuário toca nele na lista
- **Então** o aplicativo o acha, a sessão começa sem PIN, e a lista do computador não ganha outra entrada

## Critérios de aceite

| ID | Critério | Requisitos | Verificação |
|---|---|---|---|
| AC-1 | Sem a opção ou com `-pin session`, vale `session`; `-pin once` vale `once`; outro valor impede o início e mostra os dois aceitos. | FR-010 | Teste de unidade da leitura das opções |
| AC-2 | Com `once`, o PIN certo em uma conexão com a chave põe o celular na lista e responde `authorized = 1`. Com `session`, sem a chave ou com o PIN errado, a lista não muda, e nenhuma resposta traz `authorized = 1`. | FR-010, ADR-0014 | Teste de integração do host, com TLS em memória |
| AC-3 | Um celular da lista começa uma sessão sem PIN, com token novo, e o PIN mostrado antes deixa de valer. Uma chave fora da lista, uma conexão sem chave e a opção `session` recebem `pin_required`. | FR-010, RULE-001, ADR-0014 | Teste de integração do host |
| AC-4 | O certificado de um celular autorizado, apresentado sem a chave dele, não conclui o TLS. A retomada de sessões fica desligada. | RULE-001, ADR-0014 | Teste de integração do host |
| AC-5 | `pin_required` não conta como PIN errado, nem do IP nem no total, e um celular autorizado entra de um IP bloqueado, sem mudar o contador nem o bloqueio. | FR-001, FR-010 | Teste com relógio simulado |
| AC-6 | Durante a sessão de outro celular, o pedido recebe `session_busy`. Durante a sessão do mesmo celular, a antiga recebe `Close(replaced)`, solta as teclas, e o token dela passa a receber `token_invalid`; a nova começa. | FR-010, ADR-0004, ADR-0014 | Teste de integração do host, com `Injector` simulado |
| AC-7 | `X` tira o celular da lista e encerra a sessão em ≤ 1 s, também com pedidos do mesmo celular chegando ao mesmo tempo: depois da remoção, não há sessão dele, e o pedido recebe `pin_required`. `R` encerra sem tirar. Em `Waiting`, o número e `S` removem, também quando a sessão daquele celular acaba de começar; `Enter` é ignorado, e outra tecla cancela. | FR-005, FR-010, RULE-001 | Teste de integração do host e de unidade do `console` |
| AC-8 | A lista continua depois de reiniciar o host, também depois de uma volta com `session`. O arquivo não contém PIN nem token. Uma gravação interrompida deixa a lista anterior inteira. Uma falha ao gravar o nome ou a data de um celular da lista não impede a entrada dele. | FR-010, ADR-0014 | Teste de unidade em pasta temporária |
| AC-9 | Com o arquivo ilegível, o host inicia, avisa o caminho, ninguém entra sem PIN, ninguém é autorizado, e o arquivo não é alterado. | FR-010, RULE-001 | Teste de unidade em pasta temporária |
| AC-10 | Com 9 celulares na lista, o décimo entra com o PIN, recebe `authorized = 0`, e o terminal avisa. | FR-010 | Teste de integração do host |
| AC-11 | O nome vai com até 64 bytes, sem partir um caractere; o terminal nunca recebe dele um caractere de controle ou invisível; um nome vazio aparece como `"Celular sem nome"`. | FR-010 | Teste de unidade em `:client-core` e no `console` |
| AC-12 | Com um computador que já autorizou o celular, escolhido na lista ou em `"Conectar de novo"`, o aplicativo vai direto a `Connecting`; com um endereço digitado ou lido, só quando algum dos escolhidos está guardado para um computador assim, sem contar a procura, e então só segue um computador que o autorizou: outro conhecido abre a tela de PIN e só um desconhecido, o aviso de computador diferente, sem enviar nada do protocolo. `pin_required` leva a `Pairing` com o aviso do novo PIN, e a vez seguinte tenta de novo sem PIN; cancelar volta a `Idle`; com o PIN digitado, vai o `PairRequest`. | FR-010, ADR-0007, ADR-0014, ADR-0015 | Teste de unidade da máquina de estados em `:client-core` |
| AC-13 | O diálogo de encerramento diz se será preciso um PIN conforme o `authorized` da sessão. Com `authorized = 1`, a tela `"Conexão perdida"` só promete a volta sem PIN quando as tentativas se esgotam ou os 30 s terminam, também sem nenhuma tentativa; depois de `token_invalid`, não fala de PIN. | FR-010 | Teste de unidade da escolha em `:client-core` |
| AC-14 | Cada computador tem a própria chave, a mesma em qualquer endereço, apagada em `"Esquecer computador"`. A provisória é apagada ao desistir do primeiro pareamento e, a criada para a tentativa, quando o certificado já tem chave, a de um computador conhecido ou a de um PIN sem resposta. Com um PIN enviado sem resposta, ela fica, com a identidade de quem o recebeu, e só ele a recebe. Uma chave que falha duas vezes na assinatura de teste é trocada antes de conectar, salvo em `Reconnecting` e quando só o certificado diz qual é o computador: nesses casos a conexão segue sem ela, e no segundo a troca fica para a conexão seguinte. Sem chave que funcione, o celular entra com o PIN. | FR-010, ADR-0014, ADR-0015 | Teste de unidade em `:client-core`, com armazenamento simulado |
| AC-15 | No aparelho do mantenedor, o celular entra sem PIN depois de fechar o aplicativo à força, de reiniciar o celular e de reiniciar o host. | FR-010 | Validação manual registrada (`VAL`) |
| AC-16 | Nenhum teste automatizado desta especificação usa rede real, a pasta de configuração do usuário ou `SendInput` real. | RULE-002, ADR-0005 | Verificação automática em `scripts/verify.sh` e revisão |
| AC-17 | Com `once`, o 20º PIN errado em 5 minutos, somando IPs diferentes, faz todo PIN receber `locked_out` por 5 minutos, com o tempo restante e sem verificação; um celular autorizado entra nesse período, e depois dele a contagem recomeça. Com `session`, 20 erros de IPs diferentes não param outro IP. | FR-010, ADR-0014 | Teste com relógio simulado |
| AC-18 | Um computador que autorizou o celular e mudou de endereço é alcançado sem PIN pela lista e por `"Conectar de novo"`, com a mesma chave, e a lista de celulares dele não ganha outra entrada. | FR-010, ADR-0014, ADR-0015 | Teste de unidade em `:client-core`, com procura e armazenamento simulados, e validação no aparelho (`VAL`) |
| AC-19 | Em um endereço digitado ou lido que não está guardado, um computador conhecido é reconhecido pelo certificado: recebe o `PairRequest` com o PIN digitado, e a chave dele só sai pela conexão que segue. A provisória criada para a tentativa é apagada, e a lista de celulares dele não ganha uma segunda entrada. | FR-010, ADR-0014, ADR-0015 | Teste de unidade em `:client-core`, com conexões e armazenamento simulados |

## Casos-limite

- **Endereço novo do computador:** é o mesmo computador, reconhecido pela identidade
  ([SPEC-012](SPEC-012-known-computers.md#conectar-a-um-computador-conhecido)). A chave e a autorização continuam
  valendo, e a lista do computador não ganha outra entrada.
- **Celular que esqueceu o computador, teve o aplicativo reinstalado ou trocou uma chave com defeito:** precisa do PIN e
  ganha uma entrada nova. A antiga não serve para entrar.
- **Celular que pareou com `session`:** depois da mudança para `once`, precisa de mais um PIN, e só então entra na
  lista.
- **Celular perdido:** com `session`, ele não entra. Com `once`, o usuário o remove pelo número. Para não abrir com
  `once` antes de removê-lo, o usuário fecha o Lazy Remote e apaga o arquivo da lista, o que remove todos.
- **Dois celulares com o mesmo nome:** aparecem os dois; a data do último uso ajuda a separar.
- **Certificado novo no computador:** muda a identidade dele. Nos endereços guardados, o celular mostra o aviso de
  computador diferente, e depois de `"Esquecer e parear de novo"` ou de `"Parear mesmo assim"` vale a primeira vez. Em
  um endereço não guardado, ele é um computador novo.
- **Celular autorizado que não sabe disso**, porque a conexão caiu ou foi cancelada antes da resposta ao primeiro PIN:
  pede o PIN mais uma vez. Por até 30 s, ele recebe `session_busy`, como na
  [SPEC-002](SPEC-002-connection-pairing-and-session.md#casos-limite); `R` no terminal libera na hora.
- **Remoção enquanto o celular se conecta:** se ela vem primeiro, o celular recebe `pin_required`; se a sessão já
  começou, ela termina.
- **Relógio do computador alterado:** muda só a data mostrada.

## Erros

| Situação | O usuário vê | Estado |
|---|---|---|
| Valor desconhecido em `-pin` | Terminal: `"Valor inválido em -pin: \"x\" (use session ou once)."` | Host não inicia |
| Lista ilegível | Terminal: `"Não foi possível ler os aparelhos autorizados em <caminho>. Todos vão precisar de um PIN. Para começar uma lista nova, apague o arquivo e abra o Lazy Remote de novo."` | Host em `Waiting`; o arquivo não é alterado e ninguém é autorizado |
| Lista cheia | Terminal: `"Celular pessoal entrou, mas não foi autorizado: a lista já tem 9 aparelhos. Remova um para abrir espaço."` | Sessão `Active`; `authorized = 0` |
| Falha ao gravar um celular novo | Terminal: `"Celular pessoal entrou, mas a autorização não foi gravada. Ele vai precisar de um PIN na próxima vez."` | Sessão `Active`; `authorized = 0`; lista como estava |
| Falha ao gravar uma remoção | Terminal: `"Celular pessoal foi removido, mas a mudança não foi gravada. Se o Lazy Remote for reaberto, ele volta a entrar sem PIN. Para evitar, apague <caminho>."` | Removido enquanto o host estiver aberto |
| 20 PINs errados em 5 minutos, com `once` | Terminal: `"Muitos PINs errados na rede. Novos PINs são recusados até 14:37. Os aparelhos autorizados continuam entrando."` Aplicativo: o aviso de `locked_out` da [SPEC-002](SPEC-002-connection-pairing-and-session.md#erros) | Host em `Waiting`; volta a aceitar PINs sozinho |
| `pin_required` | Aplicativo: tela de PIN com `"O computador pediu um novo PIN para este celular."` | Cliente em `Pairing` |
| O Android não cria a chave ou não assina com ela | Aplicativo: tela de PIN, em toda vez, como em `pin_required` | A sessão funciona, com `authorized = 0` |

## Interface

- **Aprovação:** aprovado pelo mantenedor em 2026-12-24; o endereço digitado ou lido de um computador que autorizou o
  celular ir direto a `"Conectando"`, em 2026-12-26.
- **Referência externa:** documento do OpenPencil do mantenedor, páginas "App Android" e "Windows". O desenho da janela
  do Windows mostra a mesma opção como uma chave, `"Pedir o PIN em toda sessão"`.

### Terminal do host

Com `-pin session`, continua como na [SPEC-002](SPEC-002-connection-pairing-and-session.md#host-terminal). Com
`-pin once`, em `Waiting`:

```
Lazy Remote — aguardando conexão

  Endereço:  192.168.0.10:47321

  [QR Code dos endereços]

  PIN:       482 913      válido por 9:42      só para um aparelho novo

  Aparelhos autorizados (entram sem PIN):
    1  Celular pessoal      usado hoje às 14:32
    2  Tablet da sala       usado em 12/12

  Certificado: 3F2A 91C0 7B4E ... (para conferência)

  1 a 2   remover um aparelho
  Ctrl+C  sair
```

- Sem celulares: `"Aparelhos autorizados: nenhum ainda."`, sem a linha de remover.
- Pergunta de remoção: `"Remover Celular pessoal? Para voltar, ele vai precisar de um PIN. S remove; outra tecla
  cancela."`

Em `Active`, o nome do celular aparece com qualquer valor da opção. Com um celular autorizado:

```
Lazy Remote — sessão ativa com Celular pessoal (192.168.0.23)

  Desde 14:32. Vídeo: JPEG 1920×1080.

  R  encerrar a sessão agora (o aparelho pode voltar sem PIN)
  X  encerrar e remover o aparelho (para voltar, só com um PIN)
  Ctrl+C  sair (encerra a sessão)
```

Em `AwaitingReconnect`, a linha do `X` também aparece, se o celular está autorizado.

### Aplicativo

| Tela | Com um computador que já autorizou o celular |
|---|---|
| `"Seus computadores"` | Tocar no computador abre `"Conectando ao computador…"` |
| `"Digitar endereço"` ou leitor de QR Code | Um endereço guardado dele abre `"Conectando ao computador…"`, sem a tela de PIN |
| `"Digite o PIN"`, depois de `pin_required` | No lugar da linha de primeira conexão, `"O computador pediu um novo PIN para este celular."`, com o ícone de informação |
| `"Encerrar sessão?"`, em uma sessão com `authorized = 1` | `"A visualização da tela e o controle do computador serão interrompidos. Você pode voltar sem PIN."` |
| `"Conexão perdida"`, com as tentativas esgotadas ou os 30 s terminados, em uma sessão com `authorized = 1` | `"A conexão com o computador caiu. Você pode voltar sem PIN."` |
| `"Conexão perdida"`, depois de `token_invalid` em uma sessão com `authorized = 1` | `"A conexão com o computador caiu, e a sessão terminou."` |
| Fim da sessão | `"Conectar de novo"` abre `"Conectando ao computador…"` |

Nos outros casos, os textos de hoje continuam.

## Histórico

- 2026-12-24 — Todas — o computador escolhe se o PIN é pedido em toda sessão ou só na primeira vez
- 2026-12-24 — Terminal do host — a tecla `X` aparece também durante a espera pela reconexão
- 2026-12-26 — Escopo, Chave do celular, AC-14, AC-19, Casos-limite — chave por computador, só na conexão que segue
- 2026-12-26 — Autorização, Entrar sem PIN, Cenário 6, AC-12, AC-18 — outro endereço; sem PIN, só pelo guardado
- 2026-12-26 — AC-13, O que muda no protocolo, Interface — fim dos 30 s sem tentativa, ordem dos campos e QR Code
