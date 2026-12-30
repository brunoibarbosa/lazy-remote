---
id: SPEC-012
title: Computadores conhecidos e procura na rede
status: Implemented
created: 2026-12-26
updated: 2026-12-27
related: [FR-001, FR-010, FR-011, RULE-001, RULE-002, ADR-0004, ADR-0005, ADR-0006, ADR-0007, ADR-0014, ADR-0015, RES-006, RES-008, SPEC-001, SPEC-002, SPEC-006, SPEC-010, SPEC-011]
superseded_by:
---

# SPEC-012 — Computadores conhecidos e procura na rede

## Resumo

Descreve como o aplicativo reconhece um computador que já usou, mesmo quando o endereço dele muda: o que guarda de cada
um, o nome que mostra, como o acha na rede local, como se conecta a ele e o que a tela inicial mostra. A decisão de
reconhecer o computador pelo certificado está na
[ADR-0015](../architecture/adr/ADR-0015-computer-identity-and-search.md). O pareamento, o certificado do host e a volta
depois de uma queda estão na [SPEC-002](SPEC-002-connection-pairing-and-session.md); a entrada sem PIN, na
[SPEC-011](SPEC-011-authorized-phones.md); e o formato das mensagens da sessão, na
[SPEC-001](SPEC-001-session-protocol.md).

## Escopo

**Dentro:**

- A identidade do computador e o que o aplicativo guarda de cada computador conhecido, também na atualização de uma
  versão anterior.
- O nome do computador.
- A procura na rede: as duas mensagens, o que o host e o aplicativo fazem com elas e por qual rede do celular se sai.
- A conexão com um computador conhecido e com um endereço digitado ou lido por QR Code, a tela de PIN presa ao
  computador identificado e quando aparece o aviso de computador diferente.
- A lista de computadores e a tela inicial.

**Fora:**

- Parear com um computador achado na rede, com a seção `"Encontrados na rede"` e o botão `"Parear"` do desenho. Um nome
  que qualquer aparelho pode declarar facilitaria alguém se passar pelo computador; pede antes a conferência de um mesmo
  código nas duas telas ([roadmap](../product/roadmap.md#depois)).
- Renomear um computador no aplicativo.
- Acordar um computador desligado.
- Acesso fora da rede local.
- Impressão digital no QR Code.
- A permissão de rede local do Android 17 (`targetSdk` 37), que o aplicativo inteiro vai precisar pedir, também para o
  endereço digitado e o QR Code.
- PIN, certificado do host, QR Code, leitor de QR Code, reconexão e o texto e as ações do aviso de computador diferente
  ([SPEC-002](SPEC-002-connection-pairing-and-session.md)); entrada sem PIN e lista de celulares autorizados
  ([SPEC-011](SPEC-011-authorized-phones.md)); mensagens da sessão ([SPEC-001](SPEC-001-session-protocol.md)).

## Comportamento

### Natureza do contrato e mecanismos externos

A identidade do computador, o que o aplicativo guarda, as mensagens da procura e a ordem das conexões são do projeto.
Os mecanismos externos de que dependem estão abaixo. A procura só entra no produto com os experimentos E1, E2, E3, E4,
E7 e E9 da [RES-008](../knowledge/research/RES-008-finding-the-computer-on-the-local-network.md) confirmados no
aparelho, o E9 ao menos pelo cabo USB ([segurança](../governance/safety.md#o-que-pode-ser-executado)). Com o celular
como ponto de acesso, nem a procura nem a conexão foram testadas, porque isso pede um computador com Wi-Fi: esse caso
continua pendente (AC-36).

| Mecanismo | Situação | Onde é confirmado |
|---|---|---|
| Escolher, no `SSLSocket` do Android, a conexão que segue e a chave dela depois de ver o certificado do computador e antes de a chave sair | Confirmado no aparelho do mantenedor; o protocolo é documentado ([RFC 8446](https://datatracker.ietf.org/doc/html/rfc8446#section-4.4)) | [RES-006](../knowledge/research/RES-006-android-keystore-client-key.md), E5 |
| Pergunta por broadcast UDP, de um socket do aplicativo, com a resposta direta ao celular | Confirmado no aparelho do mantenedor, com o computador ligado ao roteador por cabo. Com o computador no Wi-Fi, não testado | [RES-008](../knowledge/research/RES-008-finding-the-computer-on-the-local-network.md), E1 |
| Firewall do Windows deixar a pergunta chegar ao host com as regras que a conexão já tem | Confirmado no computador do mantenedor: a regra UDP que o programa já tem cobre a porta da procura, e as regras não mudam | RES-008, E1 e E2 |
| Achar, pela pergunta, um computador que mudou de endereço | Confirmado no aparelho do mantenedor com um endereço guardado que ninguém usa mais. A troca de verdade fica para a conferência do aplicativo (`VAL`) | RES-008, E3 |
| Conexões e procura amarradas a uma rede (`Network.bindSocket`), com `CHANGE_NETWORK_STATE` | Confirmado no aparelho do mantenedor: com o Wi-Fi sem internet e os dados móveis ligados, só o caminho amarrado conecta | RES-008, E4 |
| Saber que uma rede Wi-Fi ou de cabo voltou (`ConnectivityManager.NetworkCallback`), na tela inicial e na volta depois de uma queda | Confirmado no aparelho do mantenedor | RES-008, E7 |
| Enxergar as interfaces do ponto de acesso e do cabo USB que compartilha a internet, e o caminho padrão chegar a elas | Cabo USB: confirmado no aparelho do mantenedor. Ponto de acesso: não confirmado | RES-008, E9 |
| VPN no celular que não deixa usar a rede que o Android informa | Não confirmado | RES-008, E10 |
| Nome lido do Windows (`GetComputerNameExW`) ser o "Nome do dispositivo" | A função é documentada; a igualdade, não confirmada | Teste do host com o nome simulado e conferência no computador (`VAL`) |

### Identidade do computador

- **Computador conhecido:** computador que já aceitou uma sessão deste celular. O aplicativo o reconhece pela
  identidade.
- **Identidade do computador:** a impressão digital SHA-256 do certificado do host, a mesma da
  [SPEC-002](SPEC-002-connection-pairing-and-session.md#certificado-do-host)
  ([ADR-0015](../architecture/adr/ADR-0015-computer-identity-and-search.md)). Não muda com o endereço, o nome nem a
  reinicialização; muda se alguém apagar os arquivos do certificado.
- Um endereço é só um caminho até o computador. O mesmo computador em outro endereço é o mesmo; outro computador no
  endereço que era dele é outro.
- A identidade é conferida dentro do TLS, depois de o computador provar o certificado e antes de a chave do celular
  sair e de qualquer mensagem do protocolo. A chave só sai pela conexão que segue
  ([SPEC-002](SPEC-002-connection-pairing-and-session.md#fixação-no-cliente)).

### O que o aplicativo guarda

Para cada computador conhecido, em armazenamento privado do aplicativo, fora das cópias de segurança e da transferência
de dados entre celulares do Android:

| Dado | Regra |
|---|---|
| Identidade | Impressão digital SHA-256 do certificado; uma entrada por identidade |
| Nome | O último que o computador informou em uma sessão; pode faltar |
| Endereços | Até quatro `IP:porta`, o da última sessão primeiro; o mais antigo sai. Um endereço é de um computador só: quando outro abre uma sessão nele, passa para esse |
| Último endereço | O último que teve um computador que ficou sem nenhum. Serve só para a linha da lista, para distinguir nomes iguais e para a porta da procura; não conta como guardado nem é tentado |
| Último contato | Data e hora da última sessão ou resposta à procura |
| Último uso | Data e hora da última sessão; dá a ordem da lista |
| Autorização, chave do celular e PIN sem resposta | Como na [SPEC-011](SPEC-011-authorized-phones.md), por computador e não por endereço |

- **Só depois de `SessionAccepted`:** um computador novo, um endereço novo e a ordem dos endereços são guardados quando
  a conexão naquele endereço recebe `SessionAccepted`. Conferir a identidade, sozinho, não muda nada disso: quem só
  repassa os bytes e derruba a conexão não fica em primeiro.
- `"Esquecer computador"` apaga tudo daquele computador, com todos os endereços: identidade, nome, datas, autorização e
  chave do celular. Na vez seguinte, ele é um computador desconhecido.
- **Antes do primeiro pareamento**, o aplicativo ainda não sabe a identidade, e a chave criada para a tentativa é
  provisória. Se o certificado apresentado já tem chave, a de um computador conhecido ou a que ficou de um PIN sem
  resposta, vale essa, e a provisória criada para a tentativa é apagada. A que ficou de um PIN sem resposta continua, só
  para o computador que o recebeu ([SPEC-011](SPEC-011-authorized-phones.md#chave-do-celular)).
- **Atualização de uma versão anterior do aplicativo**, sem nenhuma pergunta ao usuário. As entradas, que eram por
  endereço e não têm data, são juntadas pela impressão digital, na ordem dos endereços, como a lista anterior os mostra:
  - as de mesma impressão digital viram um computador só, com os endereços juntos;
  - se alguma era autorizada, o computador é autorizado e fica com a chave da primeira autorizada nessa ordem;
  - sem nenhuma autorizada, fica com a chave da primeira com PIN sem resposta, que o computador pode ter aceitado, ou,
    sem nenhuma assim, com a da primeira;
  - com mais de quatro endereços, o da entrada cuja chave ficou vai para a frente, e ficam os quatro primeiros;
  - as chaves que sobram são apagadas, e a entrada delas na lista do computador só sai se alguém a remover lá;
  - uma entrada sem impressão digital, de um primeiro pareamento abandonado com um PIN sem resposta, vira uma chave
    provisória ligada ao endereço, que vai ao primeiro desconhecido que seguir nele
    ([SPEC-011](SPEC-011-authorized-phones.md#chave-do-celular)); sem um PIN assim, ela é apagada com a chave;
  - sem nome, a lista mostra o endereço até a próxima sessão, e sem data guardada a ordem é a do endereço.

### Nome do computador

- É o nome que o Windows dá ao computador, o "Nome do dispositivo", como DESKTOP-SALA ou NOTEBOOK. O host o manda em
  `SessionAccepted`, no campo `computer_name`, de 0 a 64 bytes ([SPEC-001](SPEC-001-session-protocol.md)), e corta um
  nome maior sem partir um caractere.
- O aplicativo tira os caracteres de controle e os invisíveis. Se nada sobrar, mostra o endereço.
- O nome é atualizado a cada sessão. Ele não vai na resposta da procura, e o aplicativo não o usa para reconhecer o
  computador.
- Onde uma tela mostra o endereço de um computador conhecido que tem nome, ela mostra o nome: na tela de PIN, em
  `"Conectando"`, nas telas de fim de sessão, em `"Esquecer … ?"` e em `"Opções de …"`.
- O aviso de computador diferente cita o nome do computador esperado; o texto está na
  [SPEC-002](SPEC-002-connection-pairing-and-session.md#cliente-android).
- Quando dois computadores conhecidos têm o mesmo nome, o primeiro endereço guardado, ou o último que teve, aparece
  depois do nome, entre parênteses, como em `"NOTEBOOK (10.0.0.5:47321)"`.

### Procura na rede

O celular pergunta na rede local, por UDP, e o próprio host responde com a identidade e a porta TCP dele
([ADR-0015](../architecture/adr/ADR-0015-computer-identity-and-search.md),
[RES-008](../knowledge/research/RES-008-finding-the-computer-on-the-local-network.md)). A procura tem versão própria, a
1, que não depende da versão do protocolo da sessão ([SPEC-001](SPEC-001-session-protocol.md)).

**A resposta não prova nada.** Ela serve para mostrar `"Disponível"`, atualizar o último contato e dar um endereço a
mais à tentativa. A identidade é sempre conferida no TLS, antes do `Hello`, do PIN e da chave, e um endereço que veio da
procura só é guardado depois de `SessionAccepted` na conexão feita nele.

#### Mensagens

Cada mensagem é um datagrama, com os números em big-endian. Os dados de referência das duas, também com casos
inválidos, são compartilhados entre o host e o aplicativo, como os do protocolo
([SPEC-001](SPEC-001-session-protocol.md#dados-de-referência)).

Pergunta, 64 bytes:

| Campo | Bytes | Valor |
|---|---|---|
| `magic` | 4 | `LZRQ`, em ASCII |
| `version` | 1 | 1 |
| `nonce` | 16 | Aleatório, novo a cada pergunta |
| `padding` | 43 | Zeros; o host não confere o conteúdo |

Resposta, 55 bytes:

| Campo | Bytes | Valor |
|---|---|---|
| `magic` | 4 | `LZRA`, em ASCII |
| `version` | 1 | 1 |
| `nonce` | 16 | O da pergunta |
| `port` | 2 | Porta TCP do host, de 1 a 65535 |
| `fingerprint` | 32 | Identidade do computador |

#### No computador

- O host escuta UDP, em IPv4, no mesmo número da porta TCP, do início ao fim do programa, com ou sem sessão. Só
  responde a quem pergunta e nunca se anuncia.
- Só responde a uma pergunta de 64 bytes, com o `magic` e a versão certos, vinda de endereço privado ou local, pelo
  mesmo filtro da conexão ([SPEC-001](SPEC-001-session-protocol.md#transporte)), e só ao remetente. O resto é ignorado,
  sem resposta nem registro.
- A resposta é menor que a pergunta, para ninguém usar o computador para inundar outro. São no máximo 20 por segundo,
  somando todos os remetentes; as que passam disso são descartadas.
- A resposta não leva o nome do computador nem diz se há sessão. A porta e a identidade já são visíveis para quem
  conecta na porta TCP.
- Com a porta UDP em uso por outro programa, o host funciona sem a procura, e a tela de `Waiting` avisa embaixo dos
  endereços ([SPEC-002](SPEC-002-connection-pairing-and-session.md#host-terminal)).

#### No celular

**Quando pergunta:**

- Com a tela inicial à vista e o aplicativo em primeiro plano: ao aparecer a tela, quando o Android avisa que uma rede
  Wi-Fi ou de cabo voltou, e a cada 5 s. Sem computadores conhecidos, a tela inicial não pergunta.
- Em cada tentativa de conexão com um computador conhecido (escolhido na lista, em `"Conectar de novo"` ou preso na tela
  de PIN) e na volta depois de uma queda: no começo, aos 0,5 s e aos 1,5 s. Uma tentativa em um endereço digitado ou
  lido não pergunta.
- Fora desses momentos, ou sem [rede local](#rede-do-celular) no celular, não pergunta nada.

**Para onde:**

- por broadcast, por cada rede local, também a do ponto de acesso e a do cabo USB, para `255.255.255.255` e o endereço
  de broadcast dela, na porta 47321, nas outras portas guardadas e na do último endereço de quem ficou sem nenhum;
- direto a cada endereço IPv4 guardado, que pode estar atrás de um roteador.

**O que aceita:**

- Uma resposta só vale com o tamanho, o `magic` e a versão certos, uma porta de 1 a 65535, o `nonce` de uma pergunta
  dos últimos 10 s, origem privada ou local e a identidade de um computador conhecido. As outras são ignoradas: não
  aparecem nem são guardadas.
- De cada pergunta, o aplicativo trata no máximo 64 respostas.
- O endereço do computador é o IP de origem da resposta com a porta que ela diz.
- Em cada tentativa entram, além dos guardados, no máximo quatro outros endereços da procura, os primeiros a responder.

#### Rede do celular

O celular **tem rede local** quando:

- o Android informa uma rede Wi-Fi ou de cabo; ou
- outra interface dele, que não é de dados móveis nem de VPN, tem endereço IPv4 privado e de broadcast, como a do ponto
  de acesso e a do cabo USB que compartilha a internet do celular.

A procura e as conexões saem por este caminho, mesmo com a rede sem internet e os dados móveis ligados:

| Endereço do computador | Caminho |
|---|---|
| Na faixa de uma rede Wi-Fi ou de cabo que o Android informa | Essa rede |
| Na faixa de outra interface do celular (ponto de acesso, cabo USB, VPN) ou `127.0.0.1` | O padrão do Android |
| Em nenhuma | A primeira rede Wi-Fi ou de cabo que o Android informa; sem nenhuma, o padrão |

Quando o Android não deixa usar a rede que informa, como com uma VPN no celular, vale o caminho padrão.

#### Permissões

O aplicativo declara `CHANGE_NETWORK_STATE`, que o Android concede sem perguntar. Com o `targetSdk` 35, nem a procura
nem a conexão pedem permissão ao usuário.

### Conectar a um computador conhecido

Vale para o toque em um computador da lista, para `"Conectar de novo"` e para a
[tela de PIN presa](#tela-de-pin-presa-ao-computador-identificado) a um computador conhecido. Com um computador que não
autorizou este celular, a tela de PIN abre antes de usar a rede, e a sequência abaixo começa ao confirmar o PIN
([SPEC-002](SPEC-002-connection-pairing-and-session.md#estados)).

1. O aplicativo abre conexões, ao mesmo tempo, com os endereços guardados e com os que a
   [procura](#procura-na-rede) encontrar durante a tentativa, no máximo quatro desses. Um endereço que já falhou na
   tentativa não é tentado de novo nela.
2. Em cada uma, confere a identidade dentro do TLS, depois de o computador provar o certificado e antes de a chave do
   celular sair, e é aí que escolhe a conexão que segue: a primeira com a identidade do computador. Só por ela sai a
   chave e vão o `Hello` e a autenticação; as outras são fechadas sem receber a chave nem quadro do protocolo.
3. Depois de `SessionAccepted`, o endereço dessa conexão vai para o topo e é guardado, sem nenhuma pergunta ao usuário.
4. O prazo para conectar é de 5 s, e o de tudo até a autenticação, de 10 s; na volta depois de uma queda, cada tentativa
   tem 3 s ([SPEC-002](SPEC-002-connection-pairing-and-session.md#token-e-reconexão-no-cliente)). A tentativa só falha
   depois de 2 s, mesmo que todos os endereços recusem antes, para dar tempo às respostas da procura. Um `AuthRejected`
   do computador a termina na hora.
5. Se nenhuma tem a identidade certa:
   - quando um computador desconhecido respondeu em um endereço **guardado** dele, aparece o
     [aviso de computador diferente](#aviso-de-computador-diferente);
   - senão, `"Não foi possível conectar…"`.

Na volta depois de uma queda, o passo 5 não vale: um certificado errado não interrompe as tentativas. O aviso só vem no
fim, se o computador não provou a identidade em nenhuma delas e um desconhecido respondeu no endereço da sessão, que é o
da conexão que caiu, e tem as ações da lista
([SPEC-002](SPEC-002-connection-pairing-and-session.md#token-e-reconexão-no-cliente)).

Os endereços guardados são tentados ao mesmo tempo que a pergunta, e não antes dela, porque um endereço que ninguém usa
mais leva o prazo inteiro para falhar.

### Endereço digitado ou lido por QR Code

Aqui o usuário escolheu um endereço, e não um computador da lista. Só os endereços digitados ou lidos são tentados,
todos ao mesmo tempo, e **só vale o que está guardado**: a procura não participa, porque o que ela acha muda de um
momento para o outro, e uma resposta falsa influiria no resultado. **Quem responde diz qual é o computador**, pelo
certificado. Como um QR Code é de um computador só, a tabela olha todos os endereços escolhidos:

| Quem respondeu | O que acontece |
|---|---|
| Um computador conhecido | É ele: a conexão segue com a chave dele, e a lista não ganha outra linha |
| Um desconhecido, e nenhum dos endereços escolhidos está guardado | Primeiro pareamento ([SPEC-002](SPEC-002-connection-pairing-and-session.md#fixação-no-cliente)) |
| Um desconhecido, e algum dos endereços escolhidos está guardado para um conhecido | Nada é enviado a ele. Se nenhum conhecido responder, o [aviso de computador diferente](#aviso-de-computador-diferente), com `"Parear mesmo assim"` |

- Com o PIN digitado, segue a primeira conexão das duas primeiras linhas; sem ele, vale o que está em **Com e sem PIN**,
  abaixo. As outras são fechadas sem receber a chave nem quadro do protocolo. No terceiro caso, o aviso espera os outros
  endereços responderem ou falharem, no máximo os 5 s do prazo.
- Os prazos são os mesmos, sem a espera de 2 s. O endereço só é guardado depois de `SessionAccepted`.
- As telas mostram o endereço digitado ou lido, com mais de um o primeiro, até o certificado dizer qual é o computador.
- Assim, a procura não pode levar ao primeiro quem lê o QR Code do segundo, quando o endereço de ontem de um computador
  é hoje de outro.

**Com e sem PIN:**

- A tela de PIN abre antes de usar a rede, menos quando algum dos endereços escolhidos está guardado para um computador
  que autorizou este celular: aí o aplicativo vai direto a `Connecting`
  ([SPEC-011](SPEC-011-authorized-phones.md#entrar-sem-pin)).
- Com o PIN digitado, vai sempre o `PairRequest` com ele, mesmo que o computador já tenha autorizado este celular.
- Sem PIN digitado, só segue um computador que autorizou este celular, e o aplicativo o espera até os outros endereços
  responderem ou falharem, no máximo os 5 s. Sem a resposta de um assim, nada do protocolo é enviado:
  - se respondeu um computador conhecido que não o autorizou, a tela de PIN abre com o nome dele;
  - se só desconhecidos responderam, aparece o [aviso de computador diferente](#aviso-de-computador-diferente), porque
    algum endereço escolhido está guardado;
  - sem resposta de nenhum computador, `"Não foi possível conectar…"`.
- `"O computador pediu um novo PIN para este celular."` só aparece quando o computador respondeu `pin_required`.

### Tela de PIN presa ao computador identificado

- Depois que o certificado diz qual é o computador, as tentativas seguintes da mesma tela de PIN só aceitam essa
  identidade, também antes do primeiro pareamento. Já abre presa a ele a tela que vem depois dessa descoberta: com o
  nome de outro conhecido, com `pin_required`, por `"Parear mesmo assim"` ou depois de `"Esquecer e parear de novo"`.
- Um computador conhecido é tratado como se tivesse sido escolhido na lista, com os endereços guardados dele e a
  procura, e os endereços escolhidos também são tentados. O aviso de computador diferente segue a mesma regra: só
  aparece quando um desconhecido responde em um endereço guardado dele.
- Com um desconhecido, só os endereços escolhidos são tentados (depois de `"Esquecer e parear de novo"`, aquele em que
  ele respondeu); outro certificado é fechado sem receber nada, e sem o certo aparece `"Não foi possível conectar…"`.
- Isso termina quando o usuário sai da tela de PIN ou escolhe outro endereço. Ir a `"Conectando"` e voltar não é sair.
- A linha de primeira conexão ([SPEC-002](SPEC-002-connection-pairing-and-session.md#cliente-android)):
  - com um computador conhecido, não há linha;
  - presa a um desconhecido, sempre `"Primeira conexão com este computador."`, como depois de um PIN recusado por ele,
    de `"Parear mesmo assim"` ou de `"Esquecer e parear de novo"`;
  - sem computador identificado e sem nenhum endereço escolhido guardado, `"Primeira conexão com este endereço."`.

### Aviso de computador diferente

- Só um computador **desconhecido** faz o aviso aparecer. Com o computador escolhido na lista, se quem responde no
  endereço dele é outro computador conhecido, este provou quem é: não há aviso, e vale `"Não foi possível conectar…"`,
  na lista com `"Não respondeu"`.
- Um desconhecido não mostra aviso quando o computador esperado é encontrado em outro endereço, nem quando veio só da
  procura.
- O texto, com o endereço e o nome que ele cita, e as ações estão na
  [SPEC-002](SPEC-002-connection-pairing-and-session.md#cliente-android).
- `"Parear mesmo assim"`, oferecido quando o endereço foi digitado ou lido, não apaga nada: abre a
  [tela de PIN presa](#tela-de-pin-presa-ao-computador-identificado) ao computador que respondeu (com mais de um
  desconhecido, o do endereço citado), e o aviso não volta a aparecer para ele nessa tela. O computador de antes
  continua na lista e só perde o endereço quando o novo abre uma sessão nele, para um computador novo que ganhou o IP de
  outro não obrigar a apagar o outro.

### Lista de computadores

A tela inicial mostra um computador conhecido por linha, e não um endereço por linha. A linha diz o nome, ou o primeiro
endereço quando não há nome (sem nenhum endereço, o último que teve), e uma situação:

| Situação | Quando |
|---|---|
| `"Procurando…"` | A tela apareceu, ou a rede voltou, há menos de 2 s, o computador não respondeu nos últimos 10 s e o celular tem rede local |
| `"Disponível"` | O computador respondeu à procura nos últimos 10 s, mesmo em sessão com outro celular, e o celular tem rede local |
| `"Fora da rede, visto ontem"` | Nenhuma das duas acima; sem rede local, na hora e sem `"Procurando…"` |
| `"Não respondeu"` | A última tentativa deste computador, escolhido na lista, em `"Conectar de novo"` ou preso na tela de PIN, falhou por falta de resposta. Toma o lugar das outras três e fica até outra tentativa ou até o usuário sair da tela inicial e voltar, mesmo que o computador responda à procura |

- A tela inicial aparece quando o usuário chega a ela, vindo de outra tela ou de fora do aplicativo.
- **"Visto":** a data do último contato: `"visto hoje às 14:32"`, `"visto ontem"` ou `"visto em 12/12"`; de outro ano,
  `"visto em 12/12/2025"`. Sem data guardada, a linha diz só `"Fora da rede"`.
- **Ordem:** a do último uso, do mais recente para o mais antigo. Não muda com a tela aberta, para nada sair de baixo do
  dedo. Os computadores sem data de uso ficam depois, na ordem do endereço.
- Com a tela aberta, a situação muda sozinha: um computador que passa a responder fica `"Disponível"` em até 5 s, e um
  que para de responder, `"Fora da rede"` em até 10 s.
- Tocar na linha ou em `"Conectar"` conecta. Em `"Fora da rede"`, a linha não tem o botão, e tocar nela tenta conectar
  mesmo assim.

## Cenários

### Cenário 1 — O computador mudou de endereço de um dia para o outro

- **Dado** o DESKTOP-SALA, que autorizou o celular, guardado em `192.168.0.10:47321`, e que hoje está em
  `192.168.0.23:47321`
- **Quando** o usuário abre o aplicativo e toca em `"Conectar"`
- **Então** a procura encontra o endereço novo, o certificado é conferido e a sessão começa sem PIN; com a sessão
  aberta, `192.168.0.23:47321` passa a ser o primeiro endereço, e a lista continua com uma linha para esse computador

### Cenário 2 — Dois endereços guardados e só um responde

- **Dado** o NOTEBOOK guardado em `192.168.0.10:47321` e `10.0.0.5:47321`, hoje só na rede de `10.0.0.5`
- **Quando** o usuário toca nele
- **Então** o aplicativo tenta os dois ao mesmo tempo e segue por `10.0.0.5:47321`; com a sessão aberta, ele passa a ser
  o primeiro, e o outro continua guardado

### Cenário 3 — O endereço de ontem é hoje de outro computador: toque na lista

- **Dado** o DESKTOP-SALA guardado em `192.168.0.10:47321`, onde hoje responde um computador que o celular não conhece
- **Quando** o usuário toca no DESKTOP-SALA
- **Então** nada do protocolo é enviado a ele; se o DESKTOP-SALA é encontrado em outro endereço, a sessão segue sem
  aviso, e se não é, aparece o aviso `"Quem respondeu em 192.168.0.10:47321 não é DESKTOP-SALA. …"`. Se quem responde
  ali é outro computador conhecido, não há aviso: aparece `"Não foi possível conectar…"`

### Cenário 4 — O mesmo endereço, pelo QR Code do outro computador

- **Dado** o DESKTOP-SALA guardado em `192.168.0.10:47321`, que hoje é o endereço do NOTEBOOK, também conhecido, os dois
  com este celular autorizado
- **Quando** o usuário lê o QR Code do NOTEBOOK
- **Então** o aplicativo conecta ao NOTEBOOK, sem PIN, e nunca ao DESKTOP-SALA; com a sessão aberta, o endereço passa
  para o NOTEBOOK, e o DESKTOP-SALA continua na lista

### Cenário 5 — O computador com certificado novo

- **Dado** o DESKTOP-SALA com os arquivos do certificado apagados e o Lazy Remote aberto de novo, no mesmo endereço
- **Quando** o usuário toca na linha dele
- **Então** a linha diz `"Fora da rede"`, porque quem responde tem outra identidade, desconhecida, e o toque mostra o
  aviso de computador diferente, sem enviar PIN nem nada do protocolo; depois de `"Esquecer e parear de novo"`, vale o
  primeiro pareamento

### Cenário 6 — Dois computadores com o mesmo nome

- **Dado** dois computadores conhecidos chamados NOTEBOOK, um em `192.168.0.10:47321` e o outro em `10.0.0.5:47321`
- **Quando** o usuário abre o aplicativo
- **Então** as linhas mostram `"NOTEBOOK (192.168.0.10:47321)"` e `"NOTEBOOK (10.0.0.5:47321)"`

### Cenário 7 — Atualização a partir da versão que guarda por endereço

- **Dado** um aplicativo anterior com entradas para `192.168.0.10:47321`, autorizada, e `10.0.0.5:47321`, com a mesma
  impressão digital
- **Quando** o usuário atualiza o aplicativo e o abre
- **Então** a lista mostra uma linha, com o endereço; o computador está autorizado, com a chave da entrada autorizada, e
  a outra chave é apagada

### Cenário 8 — Uma resposta falsa na procura

- **Dado** um aparelho da rede que responde à procura com a identidade do DESKTOP-SALA e o endereço do próprio aparelho
- **Quando** o usuário toca no DESKTOP-SALA
- **Então** o aplicativo confere o certificado, fecha a conexão com o aparelho sem enviar nada do protocolo e segue pelo
  endereço do DESKTOP-SALA; se ele não é encontrado, aparece `"Não foi possível conectar…"`, sem aviso, e o endereço do
  aparelho não é guardado

### Cenário 9 — O celular sem rede local

- **Dado** o celular só com os dados móveis, sem Wi-Fi, cabo nem ponto de acesso
- **Quando** o usuário abre o aplicativo
- **Então** as linhas dizem `"Fora da rede, visto ontem"` de imediato, sem `"Procurando…"` nem `"Conectar"`; tocar em
  uma tenta conectar, e a linha passa a `"Não respondeu"`

### Cenário 10 — A tela inicial aberta e o computador ligado depois

- **Dado** a tela inicial à vista, com o DESKTOP-SALA em `"Fora da rede, visto ontem"`
- **Quando** o usuário liga o computador e o Lazy Remote abre nele
- **Então** em até 5 s a linha diz `"Disponível"` e ganha `"Conectar"`, sem mudar de lugar

### Cenário 11 — O endereço de ontem é hoje de um computador novo, pelo QR Code

- **Dado** o DESKTOP-SALA, que autorizou o celular, guardado em `192.168.0.10:47321`, onde hoje está o NOTEBOOK, que o
  celular não conhece
- **Quando** o usuário lê o QR Code do NOTEBOOK
- **Então** o aplicativo vai a `"Conectando"`, não envia nada ao NOTEBOOK e mostra o aviso; com `"Parear mesmo assim"`,
  a tela de PIN abre com `"Primeira conexão com este computador."`; com o PIN certo e a sessão aberta, o endereço passa
  para o NOTEBOOK, e o DESKTOP-SALA continua na lista

## Critérios de aceite

| ID | Critério | Requisitos | Verificação |
|---|---|---|---|
| AC-1 | O aplicativo guarda um computador por identidade, a impressão digital SHA-256 do certificado do host: o mesmo certificado em endereços diferentes cai na mesma entrada, e certificados diferentes no mesmo endereço, em entradas diferentes. | FR-011, ADR-0015 | Teste de unidade em `:client-core`, com armazenamento simulado |
| AC-2 | Cada computador tem até quatro endereços, o da última sessão primeiro: um quinto tira o mais antigo. Quando outro computador abre uma sessão em um endereço, este passa para ele, e um computador que fica sem nenhum continua na lista, com o último que teve, que não conta como guardado nem é tentado. | FR-011, ADR-0015 | Teste de unidade em `:client-core` |
| AC-3 | Um computador novo, um endereço novo e a ordem dos endereços só são guardados depois de `SessionAccepted` naquela conexão. Conferir a identidade, sem ele, não muda nada disso. | FR-011, ADR-0004, ADR-0015 | Teste de unidade em `:client-core`, com conexões simuladas |
| AC-4 | De cada computador o aplicativo guarda o nome, o último contato e o último uso, em armazenamento privado, fora das cópias de segurança e da transferência do Android. | FR-011 | Teste de unidade em `:client-core` com relógio simulado; as cópias, por revisão do código |
| AC-5 | A autorização, a chave e o PIN sem resposta são por computador. Antes do primeiro pareamento a chave é provisória; se o certificado já tem chave, a de um computador conhecido ou a de um PIN sem resposta, vale essa, e a provisória criada para a tentativa é apagada. A que ficou de um PIN sem resposta continua, só para o computador que o recebeu. | FR-010, FR-011, ADR-0014, ADR-0015 | Teste de unidade em `:client-core`, com cofre de chaves simulado |
| AC-6 | A chave do celular só sai pela conexão que segue, escolhida depois de o computador provar a identidade no TLS; as outras são fechadas sem receber a chave nem quadro do protocolo, também com dois desconhecidos no primeiro pareamento. A chave de um computador nunca é apresentada a outro. | FR-010, ADR-0014, ADR-0015 | Teste de unidade em `:client-core`, com conexões simuladas; no aparelho, `RES-006` (E5) e `VAL` |
| AC-7 | Na atualização, as entradas de mesma impressão digital viram um computador, na ordem dos endereços. Fica a chave da primeira autorizada; sem autorizada, a da primeira com PIN sem resposta ou, sem ela, a da primeira; as outras são apagadas. Com mais de quatro endereços, o da chave que ficou vai para a frente, e ficam quatro. Uma entrada sem impressão digital, com um PIN sem resposta, vira chave provisória do endereço; sem um PIN assim, é apagada. Sem nome, a lista mostra o endereço. | FR-010, FR-011, ADR-0015 | Teste de unidade em `:client-core`, com armazenamento no formato anterior |
| AC-8 | `"Esquecer computador"` apaga identidade, nome, endereços, datas, autorização, chave do celular e PIN sem resposta daquele computador, sem tocar nos outros; a conexão seguinte é um primeiro pareamento. | FR-010, FR-011 | Teste de unidade em `:client-core` |
| AC-9 | O host manda em `SessionAccepted` o nome que o Windows dá ao computador, cortado em 64 bytes sem partir um caractere. | FR-011, ADR-0015 | Teste do host com o nome simulado; o formato, na [SPEC-001](SPEC-001-session-protocol.md) AC-20; o nome real, em `VAL` |
| AC-10 | O aplicativo tira do nome os caracteres de controle e os invisíveis e, sem sobrar nada, mostra o endereço. O nome é atualizado a cada sessão. Dois computadores com o mesmo nome mostram o endereço depois dele, entre parênteses. | FR-011 | Teste de unidade em `:client-core` |
| AC-11 | Onde uma tela mostra o endereço de um computador conhecido com nome, mostra o nome: lista, PIN, `"Conectando"`, fim de sessão, `"Esquecer … ?"` e `"Opções de …"`. O aviso de computador diferente cita o nome do computador esperado. | FR-011 | Teste de unidade da escolha do texto em `:client-core` e validação no aparelho (`VAL`) |
| AC-12 | Ao conectar a um computador conhecido, o aplicativo abre ao mesmo tempo conexões com os endereços guardados e com os que a procura encontrar durante a tentativa; a primeira com a identidade dele é a única que segue, com `Hello`; a chave do celular não sai por nenhuma outra, e as outras são fechadas sem quadro do protocolo. | FR-011, ADR-0015 | Teste de unidade em `:client-core`, com procura e conexões simuladas |
| AC-13 | Um computador que mudou de endereço é encontrado pela procura e conectado sem pergunta ao usuário, e sem PIN se autorizou o celular; depois de `SessionAccepted`, o endereço em que a identidade foi conferida passa a ser o primeiro. | FR-010, FR-011, ADR-0015 | Teste de unidade em `:client-core` e validação no aparelho (`RES-008` E3, `VAL`) |
| AC-14 | A tentativa de um computador conhecido tem 5 s para conectar (3 s na volta depois de uma queda) e 10 s até a autenticação. Não falha antes de 2 s, mesmo que todos os endereços recusem, salvo com `AuthRejected` do computador, e um endereço que já falhou nela não é tentado de novo. | FR-001, FR-011, ADR-0015 | Teste de unidade em `:client-core` com relógio e conexões simulados |
| AC-15 | Com o computador escolhido na lista, em `"Conectar de novo"` ou preso na tela de PIN e sem a identidade certa, o aviso de computador diferente aparece só quando um desconhecido respondeu em um endereço guardado dele; senão, também quando quem respondeu é outro computador conhecido, `"Não foi possível conectar…"`. Um desconhecido não mostra aviso se o computador certo é encontrado em outro endereço, nem se veio só da procura. Quem não é o computador escolhido não recebe nada do protocolo. | RULE-001, ADR-0004, ADR-0015 | Teste de unidade em `:client-core` |
| AC-16 | Com um endereço digitado ou lido por QR Code, só os digitados ou lidos são tentados, todos ao mesmo tempo, e a procura não participa: não pergunta, não acrescenta endereços nem dispensa o PIN, até a tela de PIN ficar presa a um computador conhecido (AC-38). | FR-001, ADR-0015 | Teste de unidade em `:client-core` |
| AC-17 | Nos endereços escolhidos, um conhecido é ele, com a chave dele e sem outra linha; um desconhecido, sem nenhum endereço escolhido guardado, faz o primeiro pareamento; um desconhecido, com algum guardado, não recebe nada e, sem conhecido até os outros responderem ou falharem (no máximo 5 s), aparece o aviso. Com o PIN digitado, segue a primeira conexão dos dois primeiros casos; sem ele, vale o AC-18. | FR-010, FR-011, ADR-0004, ADR-0015 | Teste de unidade em `:client-core` |
| AC-18 | A tela de PIN abre antes de usar a rede, menos quando o computador escolhido na lista ou em `"Conectar de novo"` autorizou o celular, ou um endereço digitado ou lido está guardado para um computador que o autorizou. Com PIN digitado, vai `PairRequest`. Sem ele, só segue um computador que autorizou: com outro conhecido, nada é enviado e abre a tela de PIN com o nome dele; só com desconhecido, o aviso. O texto de novo PIN só aparece com `pin_required`. | FR-010, ADR-0007, ADR-0014, ADR-0015 | Teste de unidade da máquina de estados em `:client-core` |
| AC-19 | A situação de cada linha segue a tabela de [Lista de computadores](#lista-de-computadores): `"Procurando…"` nos 2 s seguintes à tela aparecer ou à rede voltar, sem resposta nos últimos 10 s; `"Disponível"` com resposta neles; `"Fora da rede"` nos outros casos. Sem rede local, é `"Fora da rede"` na hora. | FR-011 | Teste de unidade em `:client-core` com relógio, rede e procura simulados |
| AC-20 | A linha `"Fora da rede"` diz quando o computador foi visto: `"visto hoje às 14:32"`, `"visto ontem"`, `"visto em 12/12"` ou, de outro ano, `"visto em 12/12/2025"`; sem data, só `"Fora da rede"`. | FR-011 | Teste de unidade em `:client-core` com relógio e fuso simulados |
| AC-21 | Depois de uma tentativa sem resposta, a linha diz `"Não respondeu"`, com o cartão de erro, até outra tentativa ou até o usuário sair da tela inicial e voltar, mesmo que o computador responda à procura. | FR-001, FR-011 | Teste de unidade em `:client-core` |
| AC-22 | A lista fica na ordem do último uso, do mais recente, e a ordem não muda com a tela aberta. | FR-011 | Teste de unidade em `:client-core` |
| AC-23 | Cada linha tem ícone, nome, situação, `"Conectar"` (menos em `"Fora da rede"`) e os três pontos, e tocar na linha conecta. Os três pontos oferecem `"Esquecer computador"`, com confirmação. Sem computadores, aparecem o texto do estado vazio e `"Ler QR Code do computador"` como ação primária. | FR-001, FR-011 | Validação no aparelho (`VAL`) |
| AC-24 | O leitor de tela diz o nome e a situação de cada linha, e uma mudança sozinha da situação não interrompe o que está sendo lido. Com letra grande, `"Conectar"` passa para baixo dos textos quando não cabe ao lado deles. | FR-011 | Validação no aparelho (`VAL`) |
| AC-25 | A pergunta tem 64 bytes e a resposta, 55, com os campos de [Mensagens](#mensagens): o host e o aplicativo codificam os valores de referência exatamente nos bytes de referência, decodificam esses bytes nos mesmos valores e recusam os casos inválidos, como uma resposta com a porta 0. | FR-011, ADR-0015 | Teste de contrato com dados de referência compartilhados entre o host e o aplicativo |
| AC-26 | O host escuta UDP em IPv4 no número da porta TCP, do início ao fim, com ou sem sessão, e responde só ao remetente, com o `nonce` da pergunta, a porta e a identidade, sem o nome nem dado da sessão. Nunca envia nada sem ter sido perguntado. | FR-011, ADR-0015 | Teste do host com rede simulada |
| AC-27 | Uma pergunta com tamanho diferente de 64 bytes, outro `magic`, outra versão ou de origem pública não recebe resposta nem é registrada. A resposta é sempre menor que a pergunta. | FR-011, ADR-0004, ADR-0015 | Teste do host com os casos inválidos de referência |
| AC-28 | O host manda no máximo 20 respostas por segundo, somando todos os remetentes; as que passam disso são descartadas. | FR-011, ADR-0015 | Teste do host com relógio e rede simulados |
| AC-29 | Com a porta UDP em uso por outro programa, o host inicia, aceita conexões sem a procura e mostra em `Waiting` o aviso da [SPEC-002](SPEC-002-connection-pairing-and-session.md#host-terminal). | FR-001, FR-011, ADR-0015 | Teste do host com a porta simulada como ocupada |
| AC-30 | Com a tela inicial à vista e o aplicativo em primeiro plano, o celular pergunta ao aparecer a tela, quando o Android avisa que uma rede Wi-Fi ou de cabo voltou e a cada 5 s; em cada tentativa com um computador conhecido (escolhido na lista, em `"Conectar de novo"`, preso na tela de PIN ou em reconexão), no começo, aos 0,5 s e aos 1,5 s. | FR-011, ADR-0015 | Teste de unidade em `:client-core` com relógio e rede simulados |
| AC-31 | O celular não pergunta nada sem [rede local](#rede-do-celular), que ele tem com o ponto de acesso ou o cabo USB que compartilha a internet. Fora de uma tentativa, só pergunta com a tela inicial à vista, o aplicativo em primeiro plano e ao menos um computador conhecido. | FR-011, ADR-0015 | Teste de unidade em `:client-core` com rede simulada |
| AC-32 | A pergunta vai por broadcast, por cada rede local, também a do ponto de acesso e a do cabo USB, para `255.255.255.255` e o endereço de broadcast dela, na porta 47321, nas outras portas guardadas e na do último endereço de quem ficou sem nenhum, e direto a cada endereço IPv4 guardado. | FR-011, ADR-0015 | Teste de unidade em `:client-core` com redes simuladas; no aparelho, `RES-008` (E1, E9) |
| AC-33 | O aplicativo ignora a resposta com tamanho, `magic` ou versão errados, porta 0, `nonce` desconhecido ou de mais de 10 s, origem pública ou identidade desconhecida, e trata no máximo 64 por pergunta. O que ignora não aparece nem é guardado. | FR-011, ADR-0015 | Teste de unidade em `:client-core` |
| AC-34 | O endereço que a procura dá é o IP de origem da resposta com a porta dela, e só é guardado depois de `SessionAccepted` na conexão feita nele. Uma resposta falsa com a identidade de um computador conhecido não faz o endereço dela ser guardado nem algo do protocolo ser enviado a quem a mandou. | FR-011, RULE-001, ADR-0015 | Teste de unidade em `:client-core`, com procura e conexões simuladas |
| AC-35 | A procura e as conexões seguem a tabela de [Rede do celular](#rede-do-celular), mesmo com a rede sem internet e os dados móveis ligados: endereço na faixa de uma rede Wi-Fi ou de cabo que o Android informa, por ela; na faixa de outra interface ou `127.0.0.1`, pelo caminho padrão; em nenhuma, pela primeira rede Wi-Fi ou de cabo informada ou, sem nenhuma, pelo padrão. | FR-001, FR-011, ADR-0015 | Teste de unidade da escolha do caminho em `:client-core`; no aparelho, `RES-008` (E4, E9) e `VAL` |
| AC-36 | Quando o Android não deixa usar a rede que informa, como com uma VPN, vale o caminho padrão. Com o celular como ponto de acesso do computador, ele tem rede local, pergunta e conecta pelo caminho padrão. O aplicativo declara `CHANGE_NETWORK_STATE` e não pede permissão ao usuário para procurar nem conectar. | FR-001, FR-011, ADR-0015 | Teste de unidade com redes simuladas; revisão do código; no aparelho, `RES-008` (E9, E10) e `VAL` |
| AC-37 | Nenhum teste automatizado desta especificação usa rede real, a pasta de configuração do usuário ou `SendInput` real. | RULE-002, ADR-0005 | Verificação automática em `scripts/verify.sh` e revisão |
| AC-38 | Depois que o certificado diz qual é o computador, a tela de PIN, a mesma ou a que abre em seguida, só aceita essa identidade, também antes do primeiro pareamento: um conhecido, com os endereços guardados, a procura e os escolhidos; um desconhecido, só com os escolhidos (depois de `"Esquecer e parear de novo"`, aquele em que respondeu), sem nada a outro certificado e, sem o certo, `"Não foi possível conectar…"`. Isso termina ao sair da tela ou escolher outro endereço. Presa a um desconhecido, como depois de um PIN recusado por ele, de `"Parear mesmo assim"` ou de `"Esquecer e parear de novo"`, a tela diz `"Primeira conexão com este computador."`; com um conhecido, não tem linha de primeira conexão. | FR-010, FR-011, ADR-0015 | Teste de unidade da máquina de estados em `:client-core` |
| AC-39 | Em cada tentativa entram, além dos guardados, no máximo quatro outros endereços da procura, os primeiros a responder. | FR-011, ADR-0015 | Teste de unidade em `:client-core`, com procura e conexões simuladas |
| AC-40 | Com um endereço digitado ou lido, `"Parear mesmo assim"` no aviso não apaga nada e abre a tela de PIN presa ao computador que respondeu, sem o aviso voltar para ele nessa tela; o computador de antes continua na lista e só perde o endereço quando o novo abre uma sessão nele. | FR-001, FR-011, ADR-0004, ADR-0015 | Teste de unidade em `:client-core` e validação no aparelho (`VAL`) |

## Casos-limite

- **Certificado novo e endereço novo:** o computador aparece como desconhecido, e a linha antiga fica `"Fora da rede"`
  até ser esquecida.
- **Wi-Fi e cabo no computador ao mesmo tempo:** os dois endereços respondem; segue a primeira conexão com a identidade,
  e a outra é fechada sem receber a chave.
- **Muitos endereços ao longo do tempo:** com quatro guardados, o mais antigo sai, e a procura o encontra de novo se o
  computador voltar a ele.
- **Computador sem endereço:** quando outro abre uma sessão no único que ele tinha, ele continua na lista, e a procura
  ainda o acha, perguntando também à porta desse endereço. Sem nome, a linha mostra o último endereço que teve.
- **Host iniciado em outra porta:** a procura o acha quando a porta é a 47321 ou uma das guardadas, e a resposta diz a
  porta. Em uma porta que o celular não conhece, vale o endereço digitado ou o QR Code, e o computador é o mesmo.
- **Computador atrás de um roteador:** o broadcast não chega, mas a pergunta direta ao endereço guardado, sim. Se o
  endereço mudar, a procura não o acha.
- **Endereço ainda não guardado de um computador que autorizou o celular**, digitado ou lido: a tela de PIN abre e o PIN
  vai como em um pareamento; o toque na lista o acha pela procura e conecta sem PIN.
- **Endereço de um QR Code que, na rede do celular, é de outro computador conhecido** (redes que repetem a numeração):
  segue o primeiro que a tabela deixa seguir, e o nome nas telas diz qual é. O PIN digitado pode ir a esse outro
  computador, que já é conhecido e o recusa; se o endereço está guardado para um computador que autorizou o celular,
  quem autorizou e responde ali abre a sessão sem PIN. Para chegar ao do QR Code, vale digitar o endereço que ele tem
  na rede do celular.
- **Computador desligado há menos de 10 s:** ainda `"Disponível"`; a tentativa termina em
  `"Não foi possível conectar…"`.
- **Computador em sessão com outro celular:** `"Disponível"`; a tentativa recebe `session_busy`
  ([SPEC-002](SPEC-002-connection-pairing-and-session.md#uma-sessão-por-vez)).
- **Respostas falsas:** quatro, com endereços diferentes, antes da verdadeira, bastam para um computador que mudou de
  endereço ficar fora da tentativa. Os endereços guardados continuam a ser tentados, e o digitado e o QR Code não
  dependem da procura.
- **Celular como ponto de acesso do computador, ou cabo USB que compartilha a internet:** o celular tem rede local,
  pergunta por essa interface e conecta pelo caminho padrão.
- **VPN no celular que não deixa usar a rede:** vale o caminho padrão; sem resposta, a linha diz `"Fora da rede"`, e o
  toque tenta conectar mesmo assim.
- **`127.0.0.1` pelo cabo de depuração:** caminho padrão, sem rede a esperar; a linha diz `"Fora da rede"`, porque a
  procura não passa pelo cabo, e o toque conecta.
- **Dois computadores com o mesmo certificado, copiado:** são um só para o aplicativo.
- **Relógio do celular alterado:** muda só o texto `"visto"`.

## Erros

| Situação | O usuário vê | Estado |
|---|---|---|
| Computador escolhido na lista: nenhum endereço com a identidade certa, sem desconhecido em endereço guardado | `"Não foi possível conectar. Confira se o Lazy Remote está aberto no computador e se o celular está na mesma rede Wi-Fi."`; na lista, também `"Não respondeu"` | Cliente em `Idle`; nada do que está guardado muda |
| Desconhecido em um endereço guardado do computador escolhido, e o computador certo em nenhum outro | Aviso `"Computador diferente do esperado"` ([SPEC-002](SPEC-002-connection-pairing-and-session.md#cliente-android)) | Cliente em `Idle`; nada do protocolo é enviado |
| Endereço digitado ou lido: só um desconhecido responde, e algum endereço escolhido está guardado | O mesmo aviso, com `"Parear mesmo assim"` | Cliente em `Idle`; nada do protocolo é enviado |
| Sem PIN digitado, responde outro computador conhecido, que não autorizou o celular | A tela de PIN com o nome dele | Cliente em `Pairing`; nada do protocolo é enviado |
| Endereço digitado ou lido, ou tela de PIN presa, sem resposta do computador | `"Não foi possível conectar…"` | Cliente em `Idle`; os computadores e endereços guardados não mudam. Com um PIN enviado sem resposta, vale a [SPEC-011](SPEC-011-authorized-phones.md#chave-do-celular) |
| Celular sem rede local | Linhas `"Fora da rede, visto ontem"`; ao tocar, `"Não foi possível conectar…"` e `"Não respondeu"` | Cliente em `Idle` |
| A procura não recebe resposta de um computador | `"Fora da rede, visto ontem"` | Cliente em `Idle`; o toque tenta os endereços guardados |
| Porta UDP do computador em uso por outro programa | No terminal, o aviso da [SPEC-002](SPEC-002-connection-pairing-and-session.md#host-terminal); no celular, `"Fora da rede"` | Host funciona sem a procura |
| `computer_name` acima de 64 bytes | O aviso de falha de comunicação ([SPEC-006](SPEC-006-session-termination.md#cliente-android)) | Cliente em `Ended` |

## Interface

- **Aprovação:** a tela inicial, com os computadores pelo nome, `"Disponível"` e `"Fora da rede, visto ontem"`, aprovada
  pelo mantenedor em 2026-12-24. Em 2026-12-26 ele aprovou também: `"Procurando…"`, que não está no desenho, o nome do
  computador no lugar do endereço fora da tela inicial, o aviso de computador diferente com o nome,
  `"Parear mesmo assim"` e `"Primeira conexão com este computador."`.
- **Referência externa:** documento do OpenPencil do mantenedor, página "App Android". O desenho mostra também a seção
  `"Encontrados na rede"`, com `"Parear"`, que está fora desta especificação ([Escopo](#escopo)).

### Tela inicial

**Estrutura:**

- No topo, "Lazy Remote" e a engrenagem das configurações ([SPEC-010](SPEC-010-app-settings.md)).
- **Com computadores:** o título `"Seus computadores"` e uma linha por computador, com o ícone, o nome, a situação
  embaixo, o botão `"Conectar"` e os três pontos. Tocar em qualquer lugar da linha também conecta.
- Os três pontos abrem `"Esquecer computador"`, que pede confirmação: título `"Esquecer DESKTOP-SALA?"`, texto
  `"Na próxima conexão será preciso conferir o computador de novo."` e as ações `"Cancelar"` e `"Esquecer"`.
- **Sem computadores:** `"Nenhum computador ainda"` e `"Abra o Lazy Remote no computador."`
- Na base, `"Digitar endereço"` e a leitura do QR Code. Sem computadores, `"Ler QR Code do computador"` é a ação
  primária; com algum, o botão é secundário e se chama `"Ler QR Code de outro computador"`.
- **Depois de uma falha:** a mensagem dos [erros da SPEC-002](SPEC-002-connection-pairing-and-session.md#erros) aparece
  em um cartão de erro embaixo do computador escolhido.
- Com o celular deitado ou a letra grande, a tela rola, `"Conectar"` passa para baixo do nome e da situação quando os
  dois não cabem lado a lado, e nos diálogos só o texto rola, com as ações sempre à vista.
- A tela segue o tema escolhido ([SPEC-010](SPEC-010-app-settings.md#tema)).

**Estados visíveis:**

| Estado | Comportamento visual e texto |
|---|---|
| Disponível | Nome, `"Disponível"` na cor de destaque e `"Conectar"` |
| Procurando | Nome normal, `"Procurando…"` em cinza e `"Conectar"` |
| Fora da rede | Linha esmaecida, `"Fora da rede, visto ontem"`, sem `"Conectar"`; os três pontos continuam |
| Não respondeu | `"Não respondeu"` na cor de erro, `"Conectar"` e o cartão de erro embaixo |
| Vazio | `"Nenhum computador ainda"`, `"Abra o Lazy Remote no computador."` e `"Ler QR Code do computador"` como ação primária |

**Acessibilidade:**

- `"Abrir configurações"` na engrenagem e `"Opções de DESKTOP-SALA"` nos três pontos.
- O leitor de tela diz o nome e a situação de cada linha, e o toque na linha se chama `"Conectar"`, também sem o botão.
- Quando a situação muda sozinha, ela não interrompe o que está sendo lido.
- Nenhuma situação depende só de cor: todas têm texto. A linha esmaecida mantém o contraste mínimo
  ([padrões de interface](../governance/ui-standards.md#cores-e-componentes)).
- As áreas de toque têm no mínimo 48 dp.

## Histórico

- 2026-12-26 — Especificação nova — o aplicativo reconhece o computador quando o endereço dele muda
- 2026-12-26 — Natureza do contrato, Rede do celular, AC-35 — resultado dos experimentos no aparelho; o ponto de acesso
  do celular segue sem teste; só redes Wi-Fi ou de cabo definem o caminho, e a VPN usa o padrão
