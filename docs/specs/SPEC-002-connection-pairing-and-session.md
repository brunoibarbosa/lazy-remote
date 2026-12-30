---
id: SPEC-002
title: Conexão, pareamento por PIN e ciclo de vida da sessão
status: Implemented
created: 2026-12-09
updated: 2026-12-30
related: [FR-001, FR-005, FR-010, NFR-001, RULE-001, RULE-002, ADR-0001, ADR-0003, ADR-0004, ADR-0005, ADR-0006, ADR-0007, ADR-0014, ADR-0015, SPEC-001, SPEC-006, SPEC-008, SPEC-009, SPEC-010, SPEC-011, SPEC-012]
superseded_by:
---

# SPEC-002 — Conexão, pareamento por PIN e ciclo de vida da sessão

## Resumo

Descreve como o usuário conecta o celular ao computador na LAN: o que o host exibe (endereço, QR Code, PIN), como o
cliente obtém o endereço, como o PIN é verificado, gerado de novo e bloqueado, como o certificado do host é fixado,
como funciona o token de reconexão e quais estados a sessão percorre nos dois lados. O transporte das mensagens está
em [SPEC-001](SPEC-001-session-protocol.md); a entrada sem PIN de um celular que o computador já autorizou, na
[SPEC-011](SPEC-011-authorized-phones.md); e a lista de computadores, o reconhecimento em outro endereço e a procura na
rede, na [SPEC-012](SPEC-012-known-computers.md).

## Escopo

**Dentro:**

- Exibição de endereços, QR Code e PIN no host (terminal).
- Entrada de endereço manual ou por QR Code e entrada do PIN no cliente.
- Ciclo de vida do PIN: geração, validade, uso único, nova geração.
- Bloqueio por IP após falhas consecutivas.
- Certificado do host e fixação no cliente.
- Token de sessão, uma sessão por vez, reconexão automática no cliente.
- Estados da sessão no cliente e no host.

**Fora:**

- Formato binário das mensagens ([SPEC-001](SPEC-001-session-protocol.md)).
- Encerramento e revogação ([SPEC-006](SPEC-006-session-termination.md)).
- Entrada sem PIN e lista de celulares autorizados ([SPEC-011](SPEC-011-authorized-phones.md)).
- Tela da sessão ([SPEC-009](SPEC-009-session-screen.md)) e configurações ([SPEC-010](SPEC-010-app-settings.md)).
- Lista de computadores, reconhecimento do computador em outro endereço e procura na rede
  ([SPEC-012](SPEC-012-known-computers.md)).
- Parear com um computador achado na rede, sem QR Code nem endereço ([roadmap](../product/roadmap.md#depois)).
- Acesso fora da LAN.

## Comportamento

### Host: inicialização e exibição

1. Ao iniciar, o host carrega ou cria o seu certificado (ver [Certificado do host](#certificado-do-host)), abre a porta
   TCP ([SPEC-001](SPEC-001-session-protocol.md)) e gera um PIN.
2. O host exibe no terminal os endereços `IP:porta` de cada interface de rede ativa com endereço privado IPv4, o QR
   Code, o PIN e o tempo restante de validade. Todos os endereços aparecem em texto.
3. Primeiro vêm os endereços das redes com rota padrão, na ordem de preferência do Windows; depois, os outros.
4. O QR Code leva os três primeiros endereços, no máximo, e **apenas** eles, sem PIN nem outro dado
   ([FR-001](../product/requirements.md)):
   - um endereço: exatamente `IP:porta`, como `192.168.0.10:47321`;
   - mais de um: os IPs separados por `/` e a porta uma vez no fim, como `192.168.0.10/10.0.0.5:47321`.
5. Enquanto a tela de `Waiting` está à mostra, o host confere os endereços. Quando eles mudam, atualiza o texto e o QR
   Code em até 5 s, sem mudar o PIN.
6. Sem rede local, a tela mostra `"Nenhuma rede local encontrada."` no lugar dos endereços, sem QR Code. Os endereços
   aparecem quando a rede volta.

### Ciclo de vida do PIN

Regras fixas de [FR-001](../product/requirements.md) e
[ADR-0004](../architecture/adr/ADR-0004-pairing-and-session-security.md): 6 dígitos (`000000` a `999999`), gerador
criptográfico com distribuição uniforme, válido por 10 minutos desde a geração ou até a primeira conexão bem-sucedida,
comparação em tempo constante, PIN trafega só dentro do TLS.

Quando o host gera, descarta e recusa um PIN:

| Momento | Comportamento |
|---|---|
| PIN expira (10 min) sem sessão ativa | O host descarta o PIN e gera e exibe outro imediatamente, com nova validade de 10 min |
| Pareamento bem-sucedido | O PIN é descartado no mesmo instante, também quando a sessão começa sem ele ([SPEC-011](SPEC-011-authorized-phones.md#entrar-sem-pin)); nenhum PIN é exibido enquanto a sessão estiver ativa ou em espera de reconexão |
| Sessão termina (encerramento, revogação, fim da janela de reconexão) | O host gera e exibe um novo PIN |
| Tentativa com PIN errado | Não muda o PIN nem a sua validade; conta como falha do IP |
| Tentativa com o PIN anterior (já descartado) | Tratada como PIN errado (`pin_invalid`) quando existe outro PIN válido; `pin_expired` quando não há PIN válido no momento |
| Host reiniciado | Novo PIN; o anterior deixa de existir |

O PIN descartado nunca volta a ser aceito: o host guarda só o PIN atual, em memória, e nunca o escreve em log.

### Bloqueio por IP

Regras de [FR-001](../product/requirements.md) e
[ADR-0004](../architecture/adr/ADR-0004-pairing-and-session-security.md):

- O host conta falhas **consecutivas** de PIN por endereço IP de origem.
- Na 5ª falha consecutiva, o IP fica bloqueado por 5 minutos: novas tentativas desse IP recebem
  `AuthRejected(locked_out, retry_after_ms)` sem verificação do PIN.
- Ao fim dos 5 minutos, o contador do IP é zerado.
- Um pareamento bem-sucedido zera o contador do IP.
- O bloqueio de um IP não afeta outros IPs.
- O estado de bloqueio fica só em memória e não depende do PIN atual (um PIN novo não desbloqueia o IP).
- Só um PIN errado conta como falha. Não contam: versão incompatível, fechamento antes do `PairRequest`,
  `session_busy`, `pin_expired` e `ResumeRequest` com token inválido.
- Com a opção `-pin once`, o host limita também os PINs errados de todos os IPs
  ([SPEC-011](SPEC-011-authorized-phones.md#limite-de-pins-errados)).

### Uma sessão por vez

O host aceita uma única sessão, ativa ou em espera de reconexão
([ADR-0004](../architecture/adr/ADR-0004-pairing-and-session-security.md)). `PairRequest` durante essa sessão recebe
`AuthRejected(session_busy)` e não conta como falha do IP. A exceção é o celular autorizado que já é o dono da sessão:
se ele entra de novo sem PIN, a sessão antiga dá lugar a uma nova
([SPEC-011](SPEC-011-authorized-phones.md#entrar-sem-pin)).

### Certificado do host

O host usa um certificado autoassinado próprio
([ADR-0004](../architecture/adr/ADR-0004-pairing-and-session-security.md)):

- Na primeira execução, o host gera um par de chaves ECDSA P-256 e um certificado X.509 autoassinado com validade de 10
  anos, e grava em `%APPDATA%\LazyRemote\host-cert.pem` e `%APPDATA%\LazyRemote\host-key.pem`.
- Os arquivos são criados novos, sem sobrescrever arquivo existente, com as permissões herdadas da pasta do perfil do
  usuário. A chave privada nunca é escrita em log.
- Arquivos existentes e válidos são reutilizados. Arquivo ilegível ou inválido: o host não inicia, informa o caminho e
  orienta apagar os dois arquivos para gerar um novo certificado. O host nunca apaga nem substitui esses arquivos
  sozinho.
- Gerar um novo certificado (apagando os arquivos) muda a identidade do computador: nos endereços guardados, os
  clientes já pareados veem o aviso de computador diferente.
- A impressão digital é o SHA-256 do certificado DER, exibida no terminal do host em grupos de 4 caracteres
  hexadecimais, para conferência manual opcional.

### Fixação no cliente

- A fixação vale por computador, e não por endereço
  ([ADR-0015](../architecture/adr/ADR-0015-computer-identity-and-search.md)). A identidade do computador é a impressão
  digital SHA-256 do certificado do host. O que o aplicativo guarda dele e como o acha em outro endereço estão na
  [SPEC-012](SPEC-012-known-computers.md#identidade-do-computador).
- A impressão digital fica em armazenamento privado do aplicativo, fora das cópias de segurança e da transferência de
  dados entre celulares do Android.
- **Primeiro pareamento**, com um computador desconhecido e nenhum dos endereços escolhidos guardado, ou depois de
  `"Parear mesmo assim"`: o cliente aceita o certificado apresentado e conclui o pareamento.
- **Só depois de `SessionAccepted`** são guardados o computador novo, o endereço novo e a ordem dos endereços
  ([SPEC-012](SPEC-012-known-computers.md#o-que-o-aplicativo-guarda)). Conferir a identidade não muda nada disso. De um
  pareamento que falha pode ficar só a chave provisória, com a identidade de quem recebeu um PIN sem resposta
  ([SPEC-011](SPEC-011-authorized-phones.md#chave-do-celular)).
- **Certificado diferente do esperado:** a conexão é fechada na conferência do certificado, **antes de a chave do
  celular sair** e de qualquer quadro do protocolo, como `Hello`, PIN ou token. O que o cliente espera e quando mostra o
  aviso de computador diferente está na SPEC-012, em
  [Conectar a um computador conhecido](SPEC-012-known-computers.md#conectar-a-um-computador-conhecido), em
  [Endereço digitado ou lido por QR Code](SPEC-012-known-computers.md#endereço-digitado-ou-lido-por-qr-code) e em
  [Aviso de computador diferente](SPEC-012-known-computers.md#aviso-de-computador-diferente).
- **Tela de PIN presa:** depois que o certificado diz qual é o computador, a tela de PIN, a mesma ou a que abre em
  seguida, só aceita essa identidade, também antes do primeiro pareamento
  ([SPEC-012](SPEC-012-known-computers.md#tela-de-pin-presa-ao-computador-identificado)).
- O usuário pode esquecer um computador e parear de novo. Esquecer apaga tudo daquele computador, com todos os
  endereços, inclusive a impressão digital e a chave do celular
  ([SPEC-011](SPEC-011-authorized-phones.md#chave-do-celular)).
- Risco aceito com [ADR-0004](../architecture/adr/ADR-0004-pairing-and-session-security.md): interposição ativa no
  primeiro pareamento não é detectável.

### Token e reconexão no cliente

- Após `SessionAccepted`, o cliente guarda o token **só em memória**; ele nunca é gravado em disco nem em log.
- Ao detectar queda ([SPEC-001](SPEC-001-session-protocol.md#heartbeat-e-queda)), o cliente entra em `Reconnecting`,
  desativa a entrada, descarta eventos não confirmados e tenta voltar ao mesmo computador com o token.
- **Cada tentativa** abre conexões, ao mesmo tempo, com os endereços guardados do computador e com os que a procura na
  rede encontrar durante ela, porque o computador pode ter mudado de endereço
  ([SPEC-012](SPEC-012-known-computers.md#conectar-a-um-computador-conhecido)). A primeira conexão em que o computador
  prova a identidade segue com `Hello` e `ResumeRequest`; as outras são fechadas sem receber a chave do celular nem
  quadro do protocolo.
- **Duração:** uma tentativa só falha depois de 2 s, mesmo que todos os endereços recusem antes, para dar tempo às
  respostas da procura. Um `AuthRejected` do computador a termina na hora.
- **Política:** até 5 tentativas, com espera de 0,5 s, 1 s, 2 s, 4 s e 7 s antes de cada uma (14,5 s ao todo) e prazo de
  3 s por tentativa (15 s ao todo; soma máxima de 29,5 s). A primeira espera conta da detecção da queda, e cada uma das
  outras, do fim da tentativa anterior.
- **Teto:** 30 s contados da detecção da queda no cliente, com ou sem rede. Ao atingi-lo, a tentativa em andamento ou à
  espera é interrompida imediatamente.
- **Espera pela rede local:** vale quando a conexão que caiu tinha saído por uma rede que o Android informa, o Wi-Fi ou
  o cabo do celular. O que é ter rede local está na [SPEC-012](SPEC-012-known-computers.md#rede-do-celular).
  - Uma tentativa só começa quando o celular tem rede local. Qualquer uma serve: outro Wi-Fi ou o cabo no lugar do
    Wi-Fi. Sem nenhuma, o cliente espera sem contar tentativa.
  - Quando a rede local volta, a tentativa que está à espera começa na hora, mesmo que a espera dela não tenha
    terminado. A sequência segue de onde estava, com o número e as esperas seguintes.
  - Se a rede local some durante uma tentativa, essa tentativa conta, e a seguinte só começa com rede local. A volta
    dela não interrompe uma tentativa em andamento.
- **Conexão pelo caminho padrão do Android** (ponto de acesso do próprio celular, cabo USB que compartilha a internet,
  VPN, `127.0.0.1`): não há rede a esperar, e valem as 5 tentativas.
- **Tela:** `"Conexão perdida"` e `"Reconectando… (tentativa 2 de 5)"`, com o número da tentativa. Enquanto o cliente
  espera a rede local, `"Esperando a rede voltar…"` toma o lugar da segunda linha, nos três modos de tela
  ([SPEC-009](SPEC-009-session-screen.md#estados-visíveis) e
  [SPEC-008](SPEC-008-immersive-mode.md#estados-da-sessão-durante-o-modo)).
- Reconectado: volta a `Active`, pede quadro-chave (`KeyframeRequest`) e reativa a entrada.
- Tentativas esgotadas ou teto de 30 s atingido (salvo no caso do certificado errado, abaixo), ou
  `AuthRejected(token_invalid)`: vai para `Ended` com motivo "conexão perdida"; o usuário precisa de um novo PIN, a não
  ser que o computador tenha autorizado o celular ([SPEC-011](SPEC-011-authorized-phones.md)).
- **Certificado errado na reconexão:** a conferência também vale aqui, e nada é enviado a quem apresenta outro
  certificado. Isso não interrompe as tentativas, porque um endereço guardado pode ser hoje de outro computador. Se elas
  se esgotam, ou os 30 s terminam, sem o computador ter provado a identidade em nenhuma, e em alguma um computador
  desconhecido respondeu no endereço da sessão, que é o da conexão que caiu, o cliente descarta o token, volta para
  `Idle` e mostra o [aviso de computador diferente](#cliente-android), com as ações de um computador escolhido na lista.
  Nos outros casos, vai para `Ended`.

Quando as tentativas começam, contado da detecção da queda, com cada tentativa sem resposta durando 2 s, o mínimo:

| Rede local do celular | Tentativas começam aos | `Ended` aos |
|---|---|---|
| Presente do começo ao fim | 0,5; 3,5; 7,5; 13,5 e 22,5 s | 24,5 s |
| A conexão saiu pelo caminho padrão do Android | 0,5; 3,5; 7,5; 13,5 e 22,5 s | 24,5 s |
| Some antes de 0,5 s e volta aos 12 s | 12; 15; 19 e 25 s | 30 s |
| Some aos 2,8 s e volta aos 3,2 s | 0,5; 3,2; 7,2; 13,2 e 22,2 s | 24,2 s |
| Some em 1 s, durante uma tentativa, e volta aos 10 s | 0,5; 10; 14; 20 e 29 s | 30 s |
| Some antes de 0,5 s e não volta | nenhuma | 30 s |
| Some aos 3 s e não volta | 0,5 s | 30 s |

Se cada tentativa leva os 3 s e a rede local, sumida antes de 0,5 s, volta aos 12 s, elas começam aos 12, 16, 21 e
28 s; a quarta é interrompida aos 30 s, e não há quinta.

### Estados

Cliente ([ADR-0007](../architecture/adr/ADR-0007-client-session-states.md), que substitui a decisão 4 de
[ADR-0006](../architecture/adr/ADR-0006-android-client-architecture.md)):

| Estado | Entra quando | Entrada do usuário |
|---|---|---|
| `Idle` | App aberto sem sessão, cancelamento em `Pairing` ou de uma entrada sem PIN, falha de rede/`session_busy` ou aviso de computador diferente, também no fim de uma reconexão | — |
| `Pairing` | Usuário escolhe, na lista ou em "Conectar de novo", um computador que não autorizou este celular, ou usa um endereço ou QR Code sem nenhum endereço guardado para um computador que o autorizou: tela de PIN antes da rede. Retorno em `pin_invalid`, `pin_expired`, `locked_out`, `pin_required`, cancelamento em `Connecting` ou, sem PIN digitado, resposta de outro computador conhecido. Também pelas ações do aviso de computador diferente que pareiam | Desativada |
| `Connecting` | Usuário confirma o PIN de 6 dígitos, ou escolhe um computador que autorizou este celular (na lista, em "Conectar de novo", ou por um endereço ou QR Code com algum endereço guardado para ele); executa TCP, TLS 1.3, conferência de impressão digital, `Hello` e `PairRequest` (ou `AuthorizedRequest`) dentro do prazo de handshake de 10 s, com um ou mais endereços ao mesmo tempo | Desativada |
| `Active` | `SessionAccepted` recebido | Ativa |
| `Reconnecting` | Queda detectada em `Active` | Desativada |
| `Ended` | Encerramento pelo usuário ou pelo host, revogação, queda sem reconexão, erro de protocolo, versão incompatível ou nenhum codec em comum | Desativada |

Com PIN, a sequência de rede (`Connecting`: TCP, TLS, conferência de impressão digital, `Hello` e `PairRequest`) só
começa ao confirmá-lo na tela de `Pairing`, para que todo o handshake ocorra dentro do prazo de 10 s sem manter socket
aberto enquanto o usuário digita. Em `Connecting`, falhas recuperáveis de autenticação (`pin_invalid`, `pin_expired`,
`locked_out`, `pin_required`) levam o cliente a `Pairing`, assim como, sem PIN digitado, a resposta de outro computador
conhecido, que não o autorizou ([SPEC-011](SPEC-011-authorized-phones.md#entrar-sem-pin)); falha de rede ou
`session_busy` voltam para `Idle` (com o endereço preenchido); o aviso de computador diferente também leva a `Idle`, sem
a chave nem quadro do protocolo ter saído; incompatibilidade de versão ou de codec leva a `Ended`.

Host:

| Estado | Significado |
|---|---|
| `Waiting` | Sem sessão; PIN exibido |
| `Active` | Sessão ativa; PIN não exibido |
| `AwaitingReconnect` | Queda detectada; token aceito até o fim da janela |
| `Waiting` (de novo) | Sessão terminou; novo PIN exibido |

## Cenários

### Cenário 1 — Pareamento pelo QR Code

- **Dado** o host em `Waiting` exibindo `192.168.0.10:47321` e o PIN `482913`
- **Quando** o usuário lê o QR Code no celular e digita `482913`
- **Então** a sessão fica `Active` nos dois lados, o PIN some do terminal e o cliente guarda o computador pela impressão
  digital do certificado, com o endereço `192.168.0.10:47321`

### Cenário 2 — Endereço manual inválido

- **Dado** o cliente em `Idle`
- **Quando** o usuário digita `192.168.0` e toca em "Continuar"
- **Então** nada é enviado à rede e o campo mostra "Use o formato IP:porta, por exemplo 192.168.0.10:47321"

### Cenário 3 — Bloqueio após 5 falhas

- **Dado** o host em `Waiting` e o IP `192.168.0.23` com 4 falhas consecutivas
- **Quando** esse IP envia um PIN errado
- **Então** o host recusa com `pin_invalid` e bloqueia o IP por 5 min; a próxima tentativa recebe `locked_out` com o
  tempo restante, sem verificar o PIN; outro IP continua podendo tentar

### Cenário 4 — PIN expirado

- **Dado** um PIN gerado há 10 min e 1 s, sem sessão
- **Quando** o host verifica a validade
- **Então** o host já descartou esse PIN e exibe um novo; uma tentativa com o PIN antigo é recusada como `pin_invalid`

### Cenário 5 — Impressão digital diferente

- **Dado** o cliente com um computador conhecido em `192.168.0.10:47321`
- **Quando** o usuário conecta a ele, quem responde nesse endereço é um computador desconhecido e o certo não está em
  nenhum outro
- **Então** o cliente fecha a conexão sem enviar a chave do celular, `Hello` nem PIN e mostra o aviso de computador
  diferente

### Cenário 6 — Reconexão após queda curta

- **Dado** uma sessão `Active`
- **Quando** o Wi-Fi do celular some por 4 s e volta
- **Então** o cliente entra em `Reconnecting`, com a entrada desativada, mostra "Esperando a rede voltar…" enquanto está
  sem rede local e "Reconectando…" com ela, reconecta com o token, pede quadro-chave e volta a `Active` sem pedir PIN

### Cenário 7 — Segundo celular durante sessão ativa

- **Dado** uma sessão `Active`
- **Quando** outro cliente tenta parear com qualquer PIN
- **Então** recebe `session_busy`, a sessão existente não é afetada e o contador de falhas do outro IP não muda

### Cenário 8 — QR Code com dois endereços

- **Dado** o host em `Waiting` com o QR Code `192.168.0.10/10.0.0.5:47321` e o celular, que não conhece o computador, só
  na rede de `10.0.0.5`
- **Quando** o usuário lê o código, digita o PIN e toca em "Conectar"
- **Então** o cliente tenta os dois endereços ao mesmo tempo, só `10.0.0.5:47321` completa o TLS, a sessão fica `Active`
  e o computador é guardado com esse endereço

### Cenário 9 — Rede do computador que muda com o host aberto

- **Dado** o host em `Waiting` com `192.168.0.10:47321` no texto e no QR Code, e o PIN `482913`
- **Quando** o computador troca de rede e ganha o endereço `10.0.0.5`
- **Então** em até 5 s o terminal mostra `10.0.0.5:47321` no texto e no QR Code, com o mesmo PIN

### Cenário 10 — Wi-Fi do celular desligado por 12 s

- **Dado** uma sessão `Active`
- **Quando** o Wi-Fi do celular é desligado e volta 12 s depois de o cliente detectar a queda
- **Então** o cliente mostra "Esperando a rede voltar…" sem começar tentativa; quando a rede volta, começa a primeira na
  hora, reconecta com o token e volta a `Active` sem pedir PIN

## Critérios de aceite

| ID | Critério | Requisitos | Verificação |
|---|---|---|---|
| AC-1 | O PIN tem sempre 6 dígitos decimais e vem da fonte de aleatoriedade injetada; com a fonte simulada, o PIN corresponde ao valor esperado (inclusive com zeros à esquerda). | FR-001, RULE-001, ADR-0004 | Teste de unidade do `pairing` (formato) e do `console` com fonte simulada (valor esperado) |
| AC-2 | O QR Code contém só os endereços, sem PIN: exatamente `IP:porta` com um endereço; com mais de um, os IPs separados por `/` e a porta uma vez no fim. | FR-001 | Teste de unidade do adaptador `console` decodificando a matriz gerada |
| AC-3 | `PairRequest` com o PIN atual dentro da validade resulta em `SessionAccepted`; o mesmo PIN usado de novo depois é recusado. | FR-001, RULE-001, ADR-0004 | Teste de integração do host e teste de unidade do `pairing` com fonte simulada |
| AC-4 | PIN com 10 min ou mais desde a geração não é aceito; sem sessão ativa, um novo PIN é gerado e exibido no mesmo instante da expiração. | FR-001, ADR-0004 | Teste com relógio simulado |
| AC-5 | Na 5ª falha consecutiva de um IP, as tentativas seguintes desse IP recebem `locked_out` com `retry_after_ms` correto e sem verificação do PIN, por 5 min; depois disso o contador está zerado; outro IP não é afetado. | FR-001, ADR-0004 | Teste com relógio simulado e dois IPs |
| AC-6 | Um sucesso zera o contador do IP; versão incompatível, `session_busy` e token inválido não incrementam o contador. | FR-001, ADR-0004 | Teste de unidade do `pairing` e de integração do host |
| AC-7 | Com sessão ativa ou em espera de reconexão, `PairRequest` recebe `session_busy`. | ADR-0004 | Teste de integração |
| AC-8 | O host recusa conexões de origem fora das faixas privadas ou locais antes do TLS. | FR-001, ADR-0004 | Teste de unidade do filtro (ver [SPEC-001](SPEC-001-session-protocol.md) AC-14) |
| AC-9 | A conexão com um certificado diferente do esperado é fechada sem receber a chave do celular nem quadro do protocolo. O aviso de computador diferente só aparece quando um computador desconhecido responde onde se esperava um conhecido e este não é encontrado ([SPEC-012](SPEC-012-known-computers.md#aviso-de-computador-diferente)); outro computador conhecido não o mostra. Na reconexão, vale o AC-33. | ADR-0004, ADR-0006, ADR-0015 | Escolha do aviso: teste de unidade em `:client-core`. Fechamento: revisão do código, até existir teste ([roadmap](../product/roadmap.md#diferenças-entre-o-código-e-as-especificações)) |
| AC-10 | Um computador só passa a ser conhecido depois de `SessionAccepted`, e o mesmo vale para guardar um endereço novo e a ordem dos endereços; uma falha de pareamento não muda nada disso. | ADR-0004, ADR-0006 | Revisão do código, até existir teste ([roadmap](../product/roadmap.md#diferenças-entre-o-código-e-as-especificações)) |
| AC-11 | Na queda, o cliente desativa a entrada, descarta eventos não confirmados e faz no máximo 5 tentativas com esperas de 0,5, 1, 2, 4 e 7 s (a primeira conta da queda; as outras, do fim da anterior), prazo de 3 s por tentativa e teto global de 30 s desde a detecção da queda (interrompendo qualquer tentativa ao atingir 30 s). Cada tentativa usa os endereços guardados e os da procura e só falha depois de 2 s, salvo com `AuthRejected`; outro certificado em um endereço não interrompe as tentativas. Ao reconectar, o cliente envia `KeyframeRequest`. | ADR-0001, ADR-0003, ADR-0006, ADR-0015 | Teste de unidade em `:client-core` com relógio, conexão e procura simulados |
| AC-12 | O token e o PIN nunca aparecem em log, nem em disco no cliente. | RULE-001, ADR-0004 | Host: teste que captura o log e o terminal durante pareamento e reconexão simulados. Cliente: revisão de código |
| AC-13 | O certificado do host é criado sem sobrescrever arquivo existente; arquivos existentes válidos são reutilizados; arquivo inválido impede o início com mensagem que cita o caminho. | ADR-0004 | Teste de unidade com pasta temporária |
| AC-14 | Pareamento completo entre o host e o aparelho do mantenedor, por endereço manual e por QR Code, sem acesso à internet. | FR-001, RULE-001 | Validação manual registrada (`VAL`) |
| AC-15 | Aceitação do certificado no primeiro pareamento e recusa de certificado diferente funcionam com o `SSLSocket` no aparelho do mantenedor. | ADR-0004, ADR-0006 | Pesquisa (`RES`) e validação (`VAL`) |
| AC-16 | A máquina de estados do cliente executa as transições especificadas: `Idle` → `Pairing` → `Connecting` → `Active`; `Connecting` → `Pairing` em `pin_invalid`/`pin_expired`/`locked_out`/cancelamento com tela de PIN; `Connecting` → `Idle` em falha de rede/`session_busy`/aviso de computador diferente; `Connecting` → `Ended` em `version_incompatible`/`no_common_codec`; e `Active` → `Reconnecting` → `Active` ou `Ended` (ou `Idle`, com o aviso de computador diferente, no fim da reconexão). As transições da entrada sem PIN estão na [SPEC-011](SPEC-011-authorized-phones.md) AC-12. Um toque ou uma resposta que chega depois de o estado mudar não muda nada. | FR-001, RULE-001, ADR-0006, ADR-0007 | Teste de unidade da máquina de estados em `:client-core` |
| AC-17 | Nenhum teste automatizado desta especificação abre socket de rede real, grava fora de pasta temporária ou chama o `Injector` real. | RULE-002, ADR-0005 | Verificação automática de dependências de teste em `scripts/verify.sh` e revisão |
| AC-18 | O Voltar do Android volta um passo: do leitor de QR Code para "Digitar endereço", de "Digitar endereço" para a tela inicial, de "PIN" para a tela em que o computador foi escolhido (depois de um QR Code, para "Digitar endereço"; depois de "Conectar de novo" ou do aviso no fim de uma reconexão, para a tela inicial) e, em "Conectando", cancela a tentativa e retorna para "PIN" ou, na [entrada sem PIN](SPEC-011-authorized-phones.md#entrar-sem-pin), para a tela inicial. O endereço continua preenchido, e o aplicativo só é fechado a partir da tela inicial. | FR-001 | Teste de unidade da decisão em `:client-core` e validação no aparelho (`VAL`) |
| AC-19 | Sem acesso à câmera, o leitor mostra o aviso e "Permitir acesso", que pergunta de novo ou, se o Android não pergunta mais, abre a página do aplicativo nas configurações dele. Com o acesso dado, a leitura começa sem outro toque. | FR-001 | Teste de unidade da decisão em `:client-core` e validação no aparelho (`VAL`) |
| AC-20 | Depois de uma falha para conectar, a mensagem aparece embaixo do computador escolhido na lista ou do campo do endereço, e some quando o usuário escolhe ou digita outro endereço. | FR-001 | Validação no aparelho (`VAL`) |
| AC-21 | Em uma janela de 80×25 ou maior, com até três endereços, o aviso da porta UDP e até nove celulares autorizados de nome com até 50 letras, o título, os endereços, o aviso, o PIN e as teclas ficam à vista; o QR Code só sai quando não cabe, e uma linha diz como vê-lo. | FR-001 | Teste de unidade do terminal com tamanhos simulados |
| AC-22 | O QR Code leva até três endereços: primeiro os das redes com rota padrão, na preferência do Windows, e depois os outros. O terminal mostra todos em texto, nessa ordem, também os que ficam fora do QR Code. | FR-001 | Teste de unidade do `console` e da ordem dos endereços, com interfaces de rede simuladas |
| AC-23 | O leitor aceita os dois formatos do QR Code. Com um endereço inválido, com mais de três ou com outro conteúdo, o código inteiro é recusado com "Este QR Code não é de um computador com Lazy Remote." | FR-001 | Teste de unidade em `:client-core` |
| AC-24 | Com um computador que o aplicativo não conhece, em endereços não guardados, a conexão tenta os endereços do QR Code ao mesmo tempo e segue com o primeiro que prova a identidade no TLS; os outros, também um segundo computador desconhecido, não recebem a chave do celular nem quadro do protocolo. | FR-001, ADR-0015 | Teste de unidade em `:client-core` com conexões simuladas |
| AC-25 | Com a tela de `Waiting` à mostra, uma mudança nos endereços do computador chega ao texto e ao QR Code em até 5 s, sem mudar o PIN. Sem rede, aparece "Nenhuma rede local encontrada.", e os endereços voltam com a rede. | FR-001 | Teste do host com relógio e interfaces de rede simulados |
| AC-26 | O leitor de QR Code lê sem internet e não envia nada para fora do celular. | FR-001 | Validação no aparelho (`VAL`), sem internet, e revisão das dependências do leitor |
| AC-27 | Em uma sessão que saiu por uma rede que o Android informa, sem rede local nenhuma tentativa começa nem é contada. Se a rede some antes de 0,5 s e volta aos 12 s, com tentativas de 2 s, elas começam aos 12, 15, 19 e 25 s, não há quinta, e o cliente vai a `Ended` aos 30 s. | ADR-0001, ADR-0006 | Teste de unidade em `:client-core` com relógio, rede e conexão simulados |
| AC-28 | Se a rede local volta no meio de uma espera, a tentativa começa na hora e a sequência segue: com tentativas de 2 s e o celular sem rede local dos 2,8 aos 3,2 s, elas começam aos 0,5; 3,2; 7,2; 13,2 e 22,2 s, e o cliente vai a `Ended` aos 24,2 s. Se ela some durante uma tentativa, essa tentativa conta, e a volta não a interrompe: sem rede local de 1 a 10 s, elas começam aos 0,5; 10; 14; 20 e 29 s, e o cliente vai a `Ended` aos 30 s. | ADR-0001, ADR-0006 | Teste de unidade em `:client-core` com relógio, rede e conexão simulados |
| AC-29 | Se a rede local não volta até os 30 s, nenhuma tentativa começa sem ela, e o cliente vai a `Ended` ("Conexão perdida") aos 30 s, salvo no caso do AC-33. | ADR-0001, ADR-0006 | Teste de unidade em `:client-core` com relógio, rede e conexão simulados |
| AC-30 | Com a conexão pelo caminho padrão do Android, não há rede a esperar: com tentativas de 2 s, as 5 começam aos 0,5; 3,5; 7,5; 13,5 e 22,5 s, e o cliente vai a `Ended` aos 24,5 s. | ADR-0001, ADR-0006 | Teste de unidade em `:client-core` com relógio, rede e conexão simulados |
| AC-31 | Um computador que muda de endereço durante a sessão é achado pela procura e retomado com o token, sem PIN. | ADR-0001, ADR-0015 | Teste de unidade em `:client-core` com procura e conexão simuladas, e validação no aparelho (`VAL`) |
| AC-32 | Qualquer rede local serve: em uma sessão que saiu pelo Wi-Fi do celular, com ele trocado por outro Wi-Fi ou pelo cabo, a tentativa que espera começa na hora em que o celular volta a ter rede local. | ADR-0001, ADR-0006 | Teste de unidade em `:client-core` com relógio, rede e conexão simulados |
| AC-33 | Na reconexão, um certificado errado não interrompe as tentativas, e nada é enviado a ele. Se elas se esgotam ou os 30 s terminam sem o computador provar a identidade em nenhuma e, em alguma, um desconhecido respondeu no endereço da sessão, o cliente descarta o token, volta a `Idle` e mostra o aviso de computador diferente; nos outros casos, vai a `Ended`, "Conexão perdida". | ADR-0004, ADR-0015 | Teste de unidade em `:client-core` com relógio, rede, conexão e procura simulados |

## Casos-limite

- PIN que expira enquanto o usuário digita: a tentativa recebe `pin_invalid` (há novo PIN) e o cliente pede o PIN que o
  computador mostra agora.
- Duas tentativas quase simultâneas com o PIN correto, de IPs diferentes: só a primeira processada é aceita; a segunda
  recebe `session_busy`.
- Host sem interface de rede privada: o terminal informa que não há rede local e não exibe QR Code; o PIN é exibido. Os
  endereços e o QR Code aparecem quando a rede volta.
- Porta já em uso: o host não inicia e informa a porta e como escolher outra.
- Outro endereço, digitado ou lido por QR Code, durante a contagem do bloqueio: a contagem some, porque o bloqueio é do
  computador em que o PIN foi errado.
- IPv6: o cliente aceita `[endereço]:porta` digitado; o host exibe e põe no QR Code só endereços IPv4.
- Cancelar em "Conectando" depois de o host aceitar o PIN: o PIN já foi usado, e o host trata o fim da conexão como
  queda. Por até 30 s, uma nova tentativa recebe `session_busy`; `R` no terminal libera na hora.
- Toque que chega quando a tela dele já deu lugar a outra, como um segundo toque em "Conectar" ou um "Cancelar" no
  instante em que o computador aceita: não tem efeito. Nesse último caso a sessão começa, e o usuário a encerra.
- Celular em rede diferente do host: a conexão TCP não completa; o cliente mostra erro de conexão após 5 s, sem tentar
  de novo sozinho.
- Relógio de parede do host alterado: validade do PIN, bloqueio e janela usam relógio monotônico e não são afetados.
- Câmera recusada mais de uma vez: o Android deixa de perguntar, e só as configurações dele liberam o acesso. Ele não
  diz ao aplicativo se a pergunta não apareceu ou se foi fechada sem resposta; por isso, as duas coisas abrem as
  configurações depois de "Permitir acesso". Um segundo toque nesse botão, antes de a pergunta aparecer, não tem efeito.
- Celular deitado ou letra grande: as telas rolam, e nos diálogos só o texto rola, com as ações sempre à vista.

## Erros

| Situação | O usuário vê | Estado |
|---|---|---|
| Endereço em formato inválido | "Use o formato IP:porta, por exemplo 192.168.0.10:47321", embaixo do campo | Cliente em `Idle`; nada enviado |
| Nenhum endereço completa a conexão em 5 s, todos a recusam ou, no lugar do computador escolhido na lista, responde outro conhecido | "Não foi possível conectar. Confira se o Lazy Remote está aberto no computador e se o celular está na mesma rede Wi-Fi."; na lista, também "Não respondeu" no computador escolhido | Cliente em `Idle` com o endereço preenchido |
| `pin_invalid` | "PIN incorreto. Confira o PIN mostrado no computador." | Cliente volta a `Pairing` (tela de PIN); host conta falha |
| `pin_expired` | "Não há PIN válido agora. Use o PIN novo mostrado no computador." | Cliente volta a `Pairing` (tela de PIN) |
| `locked_out` | "Muitas tentativas erradas. Tente de novo em 4 min 12 s." (contagem regressiva, que continua com o celular bloqueado); sem tempo restante informado, "Muitas tentativas erradas. Aguarde o bloqueio terminar." | Cliente volta a `Pairing`; botão "Conectar" desativado até o fim do bloqueio |
| `session_busy` | "Este computador já está em uma sessão com outro aparelho." | Cliente volta a `Idle` com o endereço preenchido |
| Um computador desconhecido onde se esperava um conhecido, e este em nenhum outro endereço; na reconexão, só no fim dela | Aviso de computador diferente (ver [Interface](#cliente-android)) | Cliente volta a `Idle` (e descarta eventual token); nada enviado a ele |
| Cliente à espera da rede local em `Reconnecting` | "Esperando a rede voltar…", sob "Conexão perdida" | Nenhuma tentativa começa até a rede local voltar; aos 30 s, `Ended` |
| Versão incompatível | "O Lazy Remote do computador e o do celular são de versões diferentes. Atualize os dois." (ver tela `Ended` em [SPEC-006](SPEC-006-session-termination.md)) | Cliente em `Ended` |
| Nenhum codec em comum (`no_common_codec`) | "O computador e o celular não encontraram um formato de vídeo em comum." (ver tela `Ended` em [SPEC-006](SPEC-006-session-termination.md)) | Cliente em `Ended` |
| Erro de protocolo (`protocol_error`) | "A sessão foi encerrada por uma falha de comunicação. Tente conectar de novo." (ver tela `Ended` em [SPEC-006](SPEC-006-session-termination.md)) | Cliente em `Ended`; host solta teclas presas e invalida o token |
| Reconexão esgotada ou token recusado | "A conexão com o computador caiu. Peça um novo PIN no computador para conectar de novo." ou, com um celular autorizado, o texto da [SPEC-011](SPEC-011-authorized-phones.md#aplicativo) (ver tela `Ended` em [SPEC-006](SPEC-006-session-termination.md)) | Cliente em `Ended`; host em `Waiting` com PIN novo após a janela |
| Certificado do host ilegível | Terminal: "Não foi possível ler o certificado em <caminho>. Apague host-cert.pem e host-key.pem para criar um novo; celulares já pareados vão precisar parear de novo." | Host não inicia |
| Porta UDP da procura em uso por outro programa | Terminal: o aviso descrito em [Host (terminal)](#host-terminal) | Host em `Waiting`, sem a procura; a conexão funciona ([SPEC-012](SPEC-012-known-computers.md#procura-na-rede)) |
| Câmera negada na leitura do QR Code | "Sem acesso à câmera", com "Permitir acesso" e "Digitar endereço" (ver [Interface](#cliente-android)) | Cliente em `Idle`, com o leitor aberto |
| QR Code fora dos dois formatos, com um endereço inválido ou com mais de três | "Este QR Code não é de um computador com Lazy Remote." | Leitor continua aberto |

## Interface

- **Aprovação:** terminal do host aprovado pelo mantenedor em 2026-12-09, com o ajuste à janela em 2026-12-24; telas do
  aplicativo, em 2026-12-24. Os textos novos (a espera pela rede, o aviso da porta UDP, o de computador diferente com o
  nome, `"Parear mesmo assim"` e `"Primeira conexão com este computador."`) e o nome do computador no lugar do endereço,
  em 2026-12-26.
- **Referência externa:** documento do OpenPencil do mantenedor, página "App Android". Os computadores pelo nome, do
  desenho, estão na [SPEC-012](SPEC-012-known-computers.md#tela-inicial); os encontrados na rede ainda não têm
  especificação ([roadmap](../product/roadmap.md#depois)).

### Host (terminal)

Em `Waiting`:

```
Lazy Remote — aguardando conexão

  Endereço:  192.168.0.10:47321
             (também: 10.0.0.5:47321)

  [QR Code dos endereços]

  PIN:       482 913      válido por 9:42

  Certificado: 3F2A 91C0 7B4E ... (para conferência)

  Ctrl+C  sair
```

Com mais de um endereço, o primeiro fica em `Endereço:` e cada um dos outros, em uma linha `(também: …)`, na ordem de
[Host: inicialização e exibição](#host-inicialização-e-exibição). Sem rede local, no lugar deles aparece
`"Nenhuma rede local encontrada."`, sem o QR Code.

Com a porta UDP da procura em uso por outro programa ([SPEC-012](SPEC-012-known-computers.md#procura-na-rede)), aparece
embaixo dos endereços, em duas linhas de até 80 colunas:

```
  Aviso: a porta UDP 47321 está em uso por outro programa. Se o endereço mudar,
  o celular não vai achar este computador sozinho.
```

Em `Active`:

```
Lazy Remote — sessão ativa com Celular pessoal (192.168.0.23)

  Desde 14:32. Vídeo: JPEG 1920×1080.

  R  encerrar a sessão agora
  Ctrl+C  sair (encerra a sessão)
```

O tamanho é o do quadro com todas as telas; com mais de um monitor, a linha informa quantos são: "JPEG 1920×540
(2 telas)".

Em `AwaitingReconnect`: "Conexão com 192.168.0.23 perdida. Aguardando reconexão por 0:27. R encerra agora."

Sem altura para tudo na janela, as linhas em branco saem. Se ainda faltar, o QR Code dá lugar a `"QR Code:   aumente a
janela para ver."`. O resto continua à vista, e a tela volta ao normal quando a janela cresce.

O PIN aparece agrupado em 3 + 3 dígitos para leitura; o valor é o mesmo de 6 dígitos. O nome do celular e o que muda com
`-pin once` estão na [SPEC-011](SPEC-011-authorized-phones.md#terminal-do-host).

### Cliente (Android)

As telas usam o tema escolhido nas configurações ([SPEC-010](SPEC-010-app-settings.md#tema)), menos o leitor de QR Code,
que é sempre escuro.

**Tela inicial** (`Idle`): o topo com as configurações, a lista de computadores, o que aparece sem eles, "Esquecer
computador", as ações "Digitar endereço" e de leitura do QR Code e a mensagem depois de uma falha estão na
[SPEC-012](SPEC-012-known-computers.md#tela-inicial).

**Tela "Digitar endereço"** (`Idle`):

- Seta de voltar, título e o campo "Endereço do computador", com a dica "192.168.0.10:47321" e teclado ASCII/URI sem
  autocorreção (permite dígitos, ponto, dois-pontos, colchetes e hexadecimais para IPv4 e IPv6).
- Embaixo do campo, "Está na tela do Lazy Remote, no computador."; uma mensagem de erro toma esse lugar.
- Ação primária "Continuar" (desativada com campo vazio).
- Um endereço lido por QR Code que não conectou (com mais de um no código, o primeiro) e o de um "Conectar de novo" sem
  computador conhecido ([SPEC-006](SPEC-006-session-termination.md#cliente-android)) aparecem aqui já preenchidos.

**Leitor de QR Code** (`Idle`):

- Visor da câmera na tela toda, com moldura, o texto "Aponte para o QR Code mostrado no computador" e o botão "Digitar
  endereço". O Voltar do Android tem o efeito desse botão.
- Um código no formato do QR Code do computador, com um endereço ou mais, segue na hora, como um endereço confirmado
  ([SPEC-012](SPEC-012-known-computers.md#endereço-digitado-ou-lido-por-qr-code)). Com outro conteúdo, a mensagem de
  erro toma o lugar do texto, e a leitura continua.
- A leitura funciona sem internet e não envia nada para fora do celular.
- **Sem acesso à câmera:** "Sem acesso à câmera", "Permita o acesso para ler o QR Code ou digite o endereço do
  computador.", a ação primária "Permitir acesso" e "Digitar endereço".

**Tela "PIN"** (`Pairing`):

- Seta de voltar, título "Digite o PIN" e o texto "Use o PIN de 6 dígitos mostrado no computador 192.168.0.10:47321."
- Quando o computador já é conhecido, por ter sido escolhido na lista ou em "Conectar de novo", ou identificado pelo
  certificado, e tem nome, o nome toma o lugar do endereço: "… no computador DESKTOP-SALA."
  ([SPEC-012](SPEC-012-known-computers.md#nome-do-computador)). Logo depois de um endereço digitado ou lido por QR Code,
  fica o endereço (com mais de um no código, o primeiro), porque o computador só é identificado na conexão.
- Seis caixas de dígito com teclado numérico; ação primária "Conectar", ativa com 6 dígitos; a seta e o Voltar do
  Android retornam a `Idle`.
- Sem um computador conhecido, linha com ícone de informação, que um erro acompanha e não substitui:
  - "Primeira conexão com este endereço.": enquanto nenhum computador respondeu e nenhum dos endereços escolhidos está
    guardado;
  - "Primeira conexão com este computador.": depois que o certificado mostrou um computador desconhecido.
- Estados: normal, vazio (botão "Conectar" desativado), erro (mensagem abaixo das caixas, caixas limpas), bloqueado
  (contagem regressiva, botão "Conectar" desativado).

**Tela "Conectando"** (`Connecting`):

- Exibida enquanto TCP, TLS, conferência de certificado, `Hello` e a autenticação estão em andamento.
- Indicador de progresso, título "Conectando ao computador…", o endereço (`192.168.0.10:47321`) ou o nome do
  computador, como na tela de PIN, e a ação "Cancelar", que interrompe a tentativa e retorna para `Pairing` ou, na
  entrada sem PIN ([SPEC-011](SPEC-011-authorized-phones.md#entrar-sem-pin)), para `Idle`, mantendo o endereço. O Voltar
  do Android tem o efeito de "Cancelar".

**Reconectando:** aviso sobre o último quadro escurecido, com o número da tentativa ou, enquanto o cliente espera a
rede local, "Esperando a rede voltar…", em todos os modos de tela
([SPEC-009](SPEC-009-session-screen.md#estados-visíveis) e
[SPEC-008](SPEC-008-immersive-mode.md#estados-da-sessão-durante-o-modo)).

**Aviso de computador diferente** (exibido sobre `Idle`): diálogo com ícone de aviso e título "Computador diferente do
esperado". Só um computador desconhecido o faz aparecer, nos casos da
[SPEC-012](SPEC-012-known-computers.md#aviso-de-computador-diferente) e no fim de uma
[reconexão](#token-e-reconexão-no-cliente).

- **Endereço e nome citados:** o endereço é aquele em que o desconhecido respondeu (se mais de um respondeu, o do
  primeiro). O nome é o do computador esperado: o escolhido na lista, o da sessão que caiu ou o dono do endereço
  escolhido (o daquele endereço; se ele não tem dono, o do primeiro que tem).
- **Texto:** "O computador em 192.168.0.10:47321 não é o mesmo do último pareamento. Pode ser outro computador nesse
  endereço ou alguém tentando interceptar a conexão. Nada foi enviado."
- **Texto, quando o computador esperado tem nome** ([SPEC-012](SPEC-012-known-computers.md#nome-do-computador)): "Quem
  respondeu em 192.168.0.10:47321 não é DESKTOP-SALA. Pode ser outro computador nesse endereço ou alguém tentando
  interceptar a conexão. Nada foi enviado."
- **Ações:** "Cancelar" é a primária e permanece em `Idle`. A outra depende de como o usuário chegou:

| Como o usuário chegou | A outra ação |
|---|---|
| Computador escolhido na lista, "Conectar de novo", tela de PIN presa a um computador conhecido ou uma sessão que caiu | "Esquecer e parear de novo" (destrutiva): após a confirmação de "Esquecer", apaga tudo daquele computador e abre `Pairing` com o endereço em que o outro certificado apareceu, na tela de PIN presa ao computador que respondeu |
| Endereço digitado ou lido por QR Code | "Parear mesmo assim", que não apaga nada: abre `Pairing` na tela de PIN presa ao computador que respondeu, e o aviso não volta a aparecer para ele nessa tela. O computador de antes continua na lista e só perde o endereço quando o novo abre uma sessão nele |

**Sessão encerrada** (`Ended`): ver [SPEC-006](SPEC-006-session-termination.md).

**Acessibilidade:** todo campo e botão tem nome para o leitor de tela: "Voltar" na seta, "PIN" nas caixas de dígito e,
na tela inicial, os da [SPEC-012](SPEC-012-known-computers.md#tela-inicial). A mensagem de erro do endereço ou do PIN é
lida com o campo. Mensagens de erro não dependem só de cor, e as áreas de toque têm no mínimo 48 dp.

## Histórico

- 2026-12-23 — Host, PIN, Bloqueio, Certificado, Fixação, Token e reconexão, Casos-limite — regras em uso confirmadas
- 2026-12-23 — Interface, AC-18 — o Voltar do Android segue a ação de cada tela em vez de fechar o aplicativo
- 2026-12-23 — Fixação no cliente — computadores guardados ficam fora das cópias e da transferência do Android
- 2026-12-23 — Critérios de aceite, Casos-limite, Erros, Interface — verificações reais e casos que faltavam descrever
- 2026-12-24 — Casos-limite — a contagem do bloqueio não vale para outro endereço
- 2026-12-24 — Estados, Uma sessão por vez, Erros, Interface, AC-18 a AC-20 — telas novas e entrada sem PIN
- 2026-12-24 — AC-16, AC-18, AC-19, Casos-limite, Erros, Interface — toques a mais, bloqueio, leitor de tela
- 2026-12-24 — Interface, AC-21 — terminal inteiro à vista na janela de tamanho comum
- 2026-12-26 — Host, AC-2, AC-21, AC-22, AC-25, Cenário 9, Terminal — QR Code com até três endereços; tela segue a rede
- 2026-12-26 — Escopo, Certificado, Fixação, Estados, AC-9, AC-10, AC-16, Cenários 1 e 5 — por computador; sem lista
- 2026-12-26 — Token e reconexão, Cenários 6 e 10, AC-11, AC-27 a AC-33, Erros — rede local, procura e certificado
- 2026-12-26 — AC-18, AC-23, AC-24, AC-26, Cenário 8, Interface — QR Code com vários endereços; leitura sem internet
- 2026-12-26 — Interface, Erros — aviso da porta UDP; aviso de computador diferente e suas ações; linha da tela de PIN
