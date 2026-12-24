---
id: SPEC-002
title: Conexão, pareamento por PIN e ciclo de vida da sessão
status: Approved
created: 2026-12-09
updated: 2026-12-24
related: [FR-001, FR-005, FR-010, NFR-001, RULE-001, RULE-002, ADR-0001, ADR-0003, ADR-0004, ADR-0005, ADR-0006, ADR-0007, ADR-0014, SPEC-001, SPEC-006, SPEC-008, SPEC-009, SPEC-010, SPEC-011]
superseded_by:
---

# SPEC-002 — Conexão, pareamento por PIN e ciclo de vida da sessão

## Resumo

Descreve como o usuário conecta o celular ao computador na LAN: o que o host exibe (endereço, QR Code, PIN), como o
cliente obtém o endereço, como o PIN é verificado, gerado de novo e bloqueado, como o certificado do host é fixado,
como funciona o token de reconexão e quais estados a sessão percorre nos dois lados. O transporte das mensagens está
em [SPEC-001](SPEC-001-session-protocol.md), e a entrada sem PIN de um celular que o computador já autorizou, na
[SPEC-011](SPEC-011-authorized-phones.md).

## Escopo

**Dentro:**

- Exibição de endereço, QR Code e PIN no host (terminal).
- Entrada de endereço manual ou por QR Code, lista dos computadores já pareados e entrada do PIN no cliente.
- Ciclo de vida do PIN: geração, validade, uso único, nova geração.
- Bloqueio por IP após falhas consecutivas.
- Certificado do host, fixação no cliente e mudança de endereço.
- Token de sessão, uma sessão por vez, reconexão automática no cliente.
- Estados da sessão no cliente e no host.

**Fora:**

- Formato binário das mensagens ([SPEC-001](SPEC-001-session-protocol.md)).
- Encerramento e revogação ([SPEC-006](SPEC-006-session-termination.md)).
- Entrada sem PIN e lista de celulares autorizados ([SPEC-011](SPEC-011-authorized-phones.md)).
- Tela da sessão ([SPEC-009](SPEC-009-session-screen.md)) e configurações ([SPEC-010](SPEC-010-app-settings.md)).
- Descoberta automática do host na rede (não prevista em [FR-001](../product/requirements.md)).
- Acesso fora da LAN.

## Comportamento

### Host: inicialização e exibição

1. Ao iniciar, o host carrega ou cria o seu certificado (ver [Certificado do host](#certificado-do-host)), abre a porta
   TCP ([SPEC-001](SPEC-001-session-protocol.md)) e gera um PIN.
2. O host exibe no terminal: os endereços `IP:porta` de cada interface de rede ativa com endereço privado IPv4, o QR
   Code do endereço principal, o PIN e o tempo restante de validade.
3. O QR Code contém **apenas** o texto `IP:porta` (por exemplo, `192.168.0.10:47321`), sem PIN nem outro dado
   ([FR-001](../product/requirements.md)).
4. O endereço principal é o da interface com a rota padrão. Quando há mais de uma interface privada, todas aparecem em
   texto e o QR Code usa a principal.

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
- Gerar um novo certificado (apagando os arquivos) faz os clientes já pareados verem o aviso de impressão digital
  diferente.
- A impressão digital é o SHA-256 do certificado DER, exibida no terminal do host em grupos de 4 caracteres
  hexadecimais, para conferência manual opcional.

### Fixação no cliente

- O cliente guarda, para cada `IP:porta` pareado com sucesso, a impressão digital SHA-256 do certificado do host, em
  armazenamento privado do aplicativo, fora das cópias de segurança e da transferência de dados entre celulares do
  Android.
- Primeira conexão a um `IP:porta` sem impressão digital guardada: o cliente aceita o certificado apresentado, conclui
  o pareamento e só então guarda a impressão digital. Se o pareamento falhar, nada é guardado.
- Conexão a um `IP:porta` com impressão digital guardada e diferente: o cliente interrompe a conexão logo após o
  handshake TLS, **antes de enviar `Hello` e o PIN**, e mostra o aviso de impressão digital diferente.
- O usuário pode esquecer um computador e parear de novo. Esquecer apaga a impressão digital e a chave do celular
  ([SPEC-011](SPEC-011-authorized-phones.md#chave-do-celular)) daquele `IP:porta`.
- **Mudança de IP do host:** o novo `IP:porta` é tratado como computador novo, sem a proteção da fixação. A tela de PIN
  informa que este é o primeiro pareamento com o endereço ("Primeira conexão com este endereço"). Vincular a fixação a
  uma identidade do host exige novo ADR.
- Risco aceito com [ADR-0004](../architecture/adr/ADR-0004-pairing-and-session-security.md): interposição ativa no
  primeiro pareamento não é detectável.

### Token e reconexão no cliente

- Após `SessionAccepted`, o cliente guarda o token **só em memória**; ele nunca é gravado em disco nem em log.
- Ao detectar queda ([SPEC-001](SPEC-001-session-protocol.md)), o cliente entra em `Reconnecting`, desativa a entrada,
  descarta eventos não confirmados e tenta reconectar ao mesmo `IP:porta` com o token.
- **Política:** até 5 tentativas, com espera de 0,5 s, 1 s, 2 s, 4 s e 7 s antes de cada uma (14,5 s ao todo)
  e prazo de 3 s por tentativa de conexão (15 s ao todo; soma máxima de 29,5 s), sujeitas ao **teto global de 30 s**
  contado da detecção da queda no cliente: ao atingir 30 s, qualquer tentativa em andamento ou agendada é interrompida
  imediatamente.
- Reconectado: volta a `Active`, pede quadro-chave (`KeyframeRequest`) e reativa a entrada.
- Tentativas esgotadas, teto de 30 s atingido ou `AuthRejected(token_invalid)`: vai para `Ended` com motivo "conexão
  perdida"; o usuário precisa de um novo PIN, a não ser que o computador tenha autorizado o celular
  ([SPEC-011](SPEC-011-authorized-phones.md)).
- A conferência de impressão digital também vale na reconexão; divergência interrompe a reconexão, descarta o token,
  volta o cliente para `Idle` e exibe o aviso de computador diferente (diálogo com `"Cancelar"` e `"Esquecer e parear
  de novo"`).

### Estados

Cliente ([ADR-0007](../architecture/adr/ADR-0007-client-session-states.md), que substitui a decisão 4 de
[ADR-0006](../architecture/adr/ADR-0006-android-client-architecture.md)):

| Estado | Entra quando | Entrada do usuário |
|---|---|---|
| `Idle` | App aberto sem sessão, cancelamento em `Pairing` ou de uma entrada sem PIN, falha de rede/`session_busy` ou divergência de impressão digital | — |
| `Pairing` | Usuário escolhe um computador que não autorizou este celular, pelo endereço, pelo QR Code ou na lista; tela de PIN antes da rede, e retorno em `pin_invalid`, `pin_expired`, `locked_out`, `pin_required` ou cancelamento em `Connecting` | Desativada |
| `Connecting` | Usuário confirma o PIN de 6 dígitos ou escolhe um computador que autorizou este celular; executa TCP, TLS 1.3, conferência de impressão digital, `Hello` e `PairRequest` (ou `AuthorizedRequest`) dentro do prazo de handshake de 10 s | Desativada |
| `Active` | `SessionAccepted` recebido | Ativa |
| `Reconnecting` | Queda detectada em `Active` | Desativada |
| `Ended` | Encerramento pelo usuário ou pelo host, revogação, queda sem reconexão, erro de protocolo, versão incompatível ou nenhum codec em comum | Desativada |

Com PIN, a sequência de rede (`Connecting`: TCP, TLS, conferência de impressão digital, `Hello` e `PairRequest`) só
começa ao confirmá-lo na tela de `Pairing`, para que todo o handshake ocorra dentro do prazo de 10 s sem manter socket
aberto enquanto o usuário digita. Em `Connecting`, falhas recuperáveis de autenticação (`pin_invalid`, `pin_expired`,
`locked_out`, `pin_required`) levam o cliente a `Pairing`; falha de rede ou `session_busy` voltam para `Idle` (com o
endereço preenchido); divergência de impressão digital fecha o socket antes de `Hello`/PIN, volta para `Idle` e exibe o
diálogo de computador diferente; incompatibilidade de versão ou de codec leva a `Ended`.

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
- **Então** a sessão fica `Active` nos dois lados, o PIN some do terminal e o cliente guarda a impressão digital do
  certificado para `192.168.0.10:47321`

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

- **Dado** o cliente com impressão digital guardada para `192.168.0.10:47321`
- **Quando** o host nesse endereço apresenta outro certificado
- **Então** o cliente fecha a conexão sem enviar `Hello` nem PIN e mostra o aviso de computador diferente

### Cenário 6 — Reconexão após queda curta

- **Dado** uma sessão `Active`
- **Quando** o Wi-Fi do celular some por 4 s e volta
- **Então** o cliente mostra "Reconectando…", com a entrada desativada, reconecta com o token, pede quadro-chave e
  volta a `Active` sem pedir PIN

### Cenário 7 — Segundo celular durante sessão ativa

- **Dado** uma sessão `Active`
- **Quando** outro cliente tenta parear com qualquer PIN
- **Então** recebe `session_busy`, a sessão existente não é afetada e o contador de falhas do outro IP não muda

## Critérios de aceite

| ID | Critério | Requisitos | Verificação |
|---|---|---|---|
| AC-1 | O PIN tem sempre 6 dígitos decimais e vem da fonte de aleatoriedade injetada; com a fonte simulada, o PIN corresponde ao valor esperado (inclusive com zeros à esquerda). | FR-001, RULE-001, ADR-0004 | Teste de unidade do `pairing` (formato) e do `console` com fonte simulada (valor esperado) |
| AC-2 | O conteúdo codificado no QR Code é exatamente `IP:porta`, sem PIN. | FR-001 | Teste de unidade do adaptador `console` decodificando a matriz gerada |
| AC-3 | `PairRequest` com o PIN atual dentro da validade resulta em `SessionAccepted`; o mesmo PIN usado de novo depois é recusado. | FR-001, RULE-001, ADR-0004 | Teste de integração do host e teste de unidade do `pairing` com fonte simulada |
| AC-4 | PIN com 10 min ou mais desde a geração não é aceito; sem sessão ativa, um novo PIN é gerado e exibido no mesmo instante da expiração. | FR-001, ADR-0004 | Teste com relógio simulado |
| AC-5 | Na 5ª falha consecutiva de um IP, as tentativas seguintes desse IP recebem `locked_out` com `retry_after_ms` correto e sem verificação do PIN, por 5 min; depois disso o contador está zerado; outro IP não é afetado. | FR-001, ADR-0004 | Teste com relógio simulado e dois IPs |
| AC-6 | Um sucesso zera o contador do IP; versão incompatível, `session_busy` e token inválido não incrementam o contador. | FR-001, ADR-0004 | Teste de unidade do `pairing` e de integração do host |
| AC-7 | Com sessão ativa ou em espera de reconexão, `PairRequest` recebe `session_busy`. | ADR-0004 | Teste de integração |
| AC-8 | O host recusa conexões de origem fora das faixas privadas ou locais antes do TLS. | FR-001, ADR-0004 | Teste de unidade do filtro (ver [SPEC-001](SPEC-001-session-protocol.md) AC-14) |
| AC-9 | O cliente com impressão digital guardada diferente fecha a conexão sem enviar nenhum quadro do protocolo. | ADR-0004, ADR-0006 | Revisão do código, até existir teste ([roadmap](../product/roadmap.md#diferenças-entre-o-código-e-as-especificações)) |
| AC-10 | A impressão digital só é guardada depois de `SessionAccepted`; falha de pareamento não guarda nada. | ADR-0004, ADR-0006 | Revisão do código, até existir teste ([roadmap](../product/roadmap.md#diferenças-entre-o-código-e-as-especificações)) |
| AC-11 | Na queda, o cliente desativa a entrada, descarta eventos não confirmados e faz no máximo 5 tentativas com esperas de 0,5, 1, 2, 4 e 7 s, prazo de 3 s por tentativa e teto global de 30 s desde a detecção da queda (interrompendo qualquer tentativa ao atingir 30 s); ao reconectar, envia `KeyframeRequest`. | ADR-0001, ADR-0003, ADR-0006 | Teste de unidade em `:client-core` com relógio e conexão simulados |
| AC-12 | O token e o PIN nunca aparecem em log, nem em disco no cliente. | RULE-001, ADR-0004 | Host: teste que captura o log e o terminal durante pareamento e reconexão simulados. Cliente: revisão de código |
| AC-13 | O certificado do host é criado sem sobrescrever arquivo existente; arquivos existentes válidos são reutilizados; arquivo inválido impede o início com mensagem que cita o caminho. | ADR-0004 | Teste de unidade com pasta temporária |
| AC-14 | Pareamento completo entre o host e o aparelho do mantenedor, por endereço manual e por QR Code, sem acesso à internet. | FR-001, RULE-001 | Validação manual registrada (`VAL`) |
| AC-15 | Aceitação do certificado no primeiro pareamento e recusa de certificado diferente funcionam com o `SSLSocket` no aparelho do mantenedor. | ADR-0004, ADR-0006 | Pesquisa (`RES`) e validação (`VAL`) |
| AC-16 | A máquina de estados do cliente executa as transições especificadas: `Idle` → `Pairing` → `Connecting` → `Active`; `Connecting` → `Pairing` em `pin_invalid`/`pin_expired`/`locked_out`/cancelamento com tela de PIN; `Connecting` → `Idle` em falha de rede/`session_busy`/divergência de impressão digital; `Connecting` → `Ended` em `version_incompatible`/`no_common_codec`; e `Active` → `Reconnecting` → `Active` ou `Ended` (ou `Idle` em divergência de impressão digital). As transições da entrada sem PIN estão na [SPEC-011](SPEC-011-authorized-phones.md) AC-12. Um toque ou uma resposta que chega depois de o estado mudar não muda nada. | FR-001, RULE-001, ADR-0006, ADR-0007 | Teste de unidade da máquina de estados em `:client-core` |
| AC-17 | Nenhum teste automatizado desta especificação abre socket de rede real, grava fora de pasta temporária ou chama o `Injector` real. | RULE-002, ADR-0005 | Verificação automática de dependências de teste em `scripts/verify.sh` e revisão |
| AC-18 | O Voltar do Android volta um passo: do leitor de QR Code para "Digitar endereço", de "Digitar endereço" para a tela inicial, de "PIN" para a tela em que o computador foi escolhido (depois de um QR Code, para "Digitar endereço") e, em "Conectando", cancela a tentativa e retorna para "PIN" ou, na [entrada sem PIN](SPEC-011-authorized-phones.md#entrar-sem-pin), para a tela inicial. O endereço continua preenchido, e o aplicativo só é fechado a partir da tela inicial. | FR-001 | Teste de unidade da decisão em `:client-core` e validação no aparelho (`VAL`) |
| AC-19 | Sem acesso à câmera, o leitor mostra o aviso e "Permitir acesso", que pergunta de novo ou, se o Android não pergunta mais, abre a página do aplicativo nas configurações dele. Com o acesso dado, a leitura começa sem outro toque. | FR-001 | Teste de unidade da decisão em `:client-core` e validação no aparelho (`VAL`) |
| AC-20 | Depois de uma falha para conectar, a mensagem aparece embaixo do computador escolhido na lista ou do campo do endereço, e some quando o usuário escolhe ou digita outro endereço. | FR-001 | Validação no aparelho (`VAL`) |
| AC-21 | Em uma janela de 80×25 ou maior, com até nove celulares autorizados de nome com até 50 letras, o título, o endereço, o PIN e as teclas ficam à vista; o QR Code só sai quando não cabe, e uma linha diz como vê-lo. | FR-001 | Teste de unidade do terminal com tamanhos simulados |

## Casos-limite

- PIN que expira enquanto o usuário digita: a tentativa recebe `pin_invalid` (há novo PIN) e o cliente pede o PIN que o
  computador mostra agora.
- Duas tentativas quase simultâneas com o PIN correto, de IPs diferentes: só a primeira processada é aceita; a segunda
  recebe `session_busy`.
- Host sem interface de rede privada: o terminal informa que não há rede local e não exibe QR Code; o PIN é exibido.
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
- Celular deitado ou letra grande: as telas rolam, e nos diálogos só o texto rola, com as ações sempre à vista. Na lista
  de computadores, "Conectar" passa para baixo do endereço quando os dois não cabem lado a lado.

## Erros

| Situação | O usuário vê | Estado |
|---|---|---|
| Endereço em formato inválido | "Use o formato IP:porta, por exemplo 192.168.0.10:47321", embaixo do campo | Cliente em `Idle`; nada enviado |
| Conexão não completa em 5 s ou recusada | "Não foi possível conectar. Confira se o Lazy Remote está aberto no computador e se o celular está na mesma rede Wi-Fi."; na lista, também "Não respondeu" no computador escolhido | Cliente em `Idle` com o endereço preenchido |
| `pin_invalid` | "PIN incorreto. Confira o PIN mostrado no computador." | Cliente volta a `Pairing` (tela de PIN); host conta falha |
| `pin_expired` | "Não há PIN válido agora. Use o PIN novo mostrado no computador." | Cliente volta a `Pairing` (tela de PIN) |
| `locked_out` | "Muitas tentativas erradas. Tente de novo em 4 min 12 s." (contagem regressiva, que continua com o celular bloqueado); sem tempo restante informado, "Muitas tentativas erradas. Aguarde o bloqueio terminar." | Cliente volta a `Pairing`; botão "Conectar" desativado até o fim do bloqueio |
| `session_busy` | "Este computador já está em uma sessão com outro aparelho." | Cliente volta a `Idle` com o endereço preenchido |
| Impressão digital diferente | Aviso de computador diferente (ver Interface) | Cliente volta a `Idle` (e descarta eventual token); nada enviado ao host |
| Versão incompatível | "O Lazy Remote do computador e o do celular são de versões diferentes. Atualize os dois." (ver tela `Ended` em [SPEC-006](SPEC-006-session-termination.md)) | Cliente em `Ended` |
| Nenhum codec em comum (`no_common_codec`) | "O computador e o celular não encontraram um formato de vídeo em comum." (ver tela `Ended` em [SPEC-006](SPEC-006-session-termination.md)) | Cliente em `Ended` |
| Erro de protocolo (`protocol_error`) | "A sessão foi encerrada por uma falha de comunicação. Tente conectar de novo." (ver tela `Ended` em [SPEC-006](SPEC-006-session-termination.md)) | Cliente em `Ended`; host solta teclas presas e invalida o token |
| Reconexão esgotada ou token recusado | "A conexão com o computador caiu. Peça um novo PIN no computador para conectar de novo." ou, com um celular autorizado, o texto da [SPEC-011](SPEC-011-authorized-phones.md#aplicativo) (ver tela `Ended` em [SPEC-006](SPEC-006-session-termination.md)) | Cliente em `Ended`; host em `Waiting` com PIN novo após a janela |
| Certificado do host ilegível | Terminal: "Não foi possível ler o certificado em <caminho>. Apague host-cert.pem e host-key.pem para criar um novo; celulares já pareados vão precisar parear de novo." | Host não inicia |
| Câmera negada na leitura do QR Code | "Sem acesso à câmera", com "Permitir acesso" e "Digitar endereço" (ver [Interface](#cliente-android)) | Cliente em `Idle`, com o leitor aberto |
| QR Code com conteúdo que não é `IP:porta` | "Este QR Code não é de um computador com Lazy Remote." | Leitor continua aberto |

## Interface

- **Aprovação:** terminal do host aprovado pelo mantenedor em 2026-12-09, com o ajuste à janela em 2026-12-24; telas do
  aplicativo, em 2026-12-24.
- **Referência externa:** documento do OpenPencil do mantenedor, página "App Android". O desenho mostra também os
  computadores pelo nome e os encontrados na rede, que ainda não têm especificação
  ([roadmap](../product/roadmap.md#agora)).

### Host (terminal)

Em `Waiting`:

```
Lazy Remote — aguardando conexão

  Endereço:  192.168.0.10:47321
             (também: 10.0.0.5:47321)

  [QR Code do endereço]

  PIN:       482 913      válido por 9:42

  Certificado: 3F2A 91C0 7B4E ... (para conferência)

  Ctrl+C  sair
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

**Tela inicial** (`Idle`):

- No topo, "Lazy Remote" e a engrenagem das configurações ([SPEC-010](SPEC-010-app-settings.md)).
- **Com computadores:** título "Seus computadores" e uma linha para cada endereço já pareado, com o botão "Conectar" e
  três pontos. Tocar em qualquer lugar da linha também conecta.
- Os três pontos abrem "Esquecer computador", que pede confirmação: título "Esquecer 192.168.0.10:47321?", texto "Na
  próxima conexão será preciso conferir o computador de novo." e as ações "Cancelar" e "Esquecer".
- **Sem computadores:** "Nenhum computador ainda" e "Abra o Lazy Remote no computador."
- Na base, "Digitar endereço" e a leitura do QR Code. Sem computadores, "Ler QR Code do computador" é a ação primária;
  com algum, o botão é secundário e se chama "Ler QR Code de outro computador".
- **Depois de uma falha:** a mensagem da tabela de [Erros](#erros) aparece embaixo do computador escolhido.

**Tela "Digitar endereço"** (`Idle`):

- Seta de voltar, título e o campo "Endereço do computador", com a dica "192.168.0.10:47321" e teclado ASCII/URI sem
  autocorreção (permite dígitos, ponto, dois-pontos, colchetes e hexadecimais para IPv4 e IPv6).
- Embaixo do campo, "Está na tela do Lazy Remote, no computador."; uma mensagem de erro toma esse lugar.
- Ação primária "Continuar" (desativada com campo vazio).
- Um endereço lido por QR Code que não conectou e o de "Conectar de novo" ([SPEC-006](SPEC-006-session-termination.md))
  aparecem aqui já preenchidos.

**Leitor de QR Code** (`Idle`):

- Visor da câmera na tela toda, com moldura, o texto "Aponte para o QR Code mostrado no computador" e o botão "Digitar
  endereço". O Voltar do Android tem o efeito desse botão.
- Um código com `IP:porta` segue na hora, como um endereço confirmado. Com outro conteúdo, a mensagem de erro toma o
  lugar do texto, e a leitura continua.
- **Sem acesso à câmera:** "Sem acesso à câmera", "Permita o acesso para ler o QR Code ou digite o endereço do
  computador.", a ação primária "Permitir acesso" e "Digitar endereço".

**Tela "PIN"** (`Pairing`):

- Seta de voltar, título "Digite o PIN" e o texto "Use o PIN de 6 dígitos mostrado no computador 192.168.0.10:47321."
- Seis caixas de dígito com teclado numérico; ação primária "Conectar", ativa com 6 dígitos; a seta e o Voltar do
  Android retornam a `Idle`.
- Quando for o primeiro pareamento com o endereço: linha com ícone de informação e "Primeira conexão com este
  endereço." Um erro aparece junto com ela, e não no lugar dela.
- Estados: normal, vazio (botão "Conectar" desativado), erro (mensagem abaixo das caixas, caixas limpas), bloqueado
  (contagem regressiva, botão "Conectar" desativado).

**Tela "Conectando"** (`Connecting`):

- Exibida enquanto TCP, TLS, conferência de certificado, `Hello` e a autenticação estão em andamento.
- Indicador de progresso, título "Conectando ao computador…", endereço (`192.168.0.10:47321`) e a ação "Cancelar", que
  interrompe a tentativa e retorna para `Pairing` ou, na entrada sem PIN
  ([SPEC-011](SPEC-011-authorized-phones.md#entrar-sem-pin)), para `Idle`, mantendo o endereço. O Voltar do Android tem
  o efeito de "Cancelar".

**Reconectando:** aviso sobre o último quadro escurecido, com o número da tentativa, em todos os modos de tela
([SPEC-009](SPEC-009-session-screen.md#estados-visíveis) e
[SPEC-008](SPEC-008-immersive-mode.md#estados-da-sessão-durante-o-modo)).

**Aviso de computador diferente** (exibido sobre `Idle`): diálogo com ícone de aviso, título "Computador diferente do
esperado", texto "O computador em 192.168.0.10:47321 não é o mesmo do último pareamento. Pode ser outro computador
nesse endereço ou alguém tentando interceptar a conexão. Nada foi enviado." Ações "Cancelar" (primária, permanece em
`Idle`) e "Esquecer e parear de novo" (destrutiva; após a confirmação de "Esquecer", apaga a impressão digital e abre
`Pairing`).

**Sessão encerrada** (`Ended`): ver [SPEC-006](SPEC-006-session-termination.md).

**Acessibilidade:** todo campo e botão tem nome para o leitor de tela: "Abrir configurações" na engrenagem, "Opções de
192.168.0.10:47321" nos três pontos, "Voltar" na seta e "PIN" nas caixas de dígito. A mensagem de erro do endereço ou do
PIN é lida com o campo. Mensagens de erro não dependem só de cor, e as áreas de toque têm no mínimo 48 dp.

## Histórico

- 2026-12-23 — Host, PIN, Bloqueio, Certificado, Fixação, Token e reconexão, Casos-limite — regras em uso confirmadas
- 2026-12-23 — Interface, AC-18 — o Voltar do Android segue a ação de cada tela em vez de fechar o aplicativo
- 2026-12-23 — Fixação no cliente — computadores guardados ficam fora das cópias e da transferência do Android
- 2026-12-23 — Critérios de aceite, Casos-limite, Erros, Interface — verificações reais e casos que faltavam descrever
- 2026-12-24 — Casos-limite — a contagem do bloqueio não vale para outro endereço
- 2026-12-24 — Estados, Uma sessão por vez, Erros, Interface, AC-18 a AC-20 — telas novas e entrada sem PIN
- 2026-12-24 — AC-16, AC-18, AC-19, Casos-limite, Erros, Interface — toques a mais, bloqueio, leitor de tela
- 2026-12-24 — Interface, AC-21 — terminal inteiro à vista na janela de tamanho comum
