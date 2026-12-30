---
id: ADR-0015
title: Computador reconhecido pelo certificado e procurado na rede local
status: Accepted
created: 2026-12-26
updated: 2026-12-26
related: [ADR-0001, ADR-0004, ADR-0005, ADR-0006, ADR-0007, ADR-0014, FR-001, FR-010, FR-011, RULE-001, RULE-002, RES-006, RES-007, RES-008, SPEC-001, SPEC-002, SPEC-006, SPEC-011, SPEC-012]
superseded_by:
---

# ADR-0015 — Computador reconhecido pelo certificado e procurado na rede local

## Contexto

O mantenedor pediu em 2026-12-25 que o aplicativo reconheça o mesmo computador quando o endereço dele muda
([FR-011](../../product/requirements.md)). Quem abre o aplicativo um dia depois não pode ficar sem conectar porque o
computador ganhou outro endereço.

O que já está decidido e pesa nesta escolha:

- O [ADR-0004](ADR-0004-pairing-and-session-security.md) protege a sessão com TLS 1.3 e fixa no celular o certificado
  do computador, associado ao endereço `IP:porta`. Se o IP muda, o endereço é tratado como novo, e o celular volta ao
  primeiro pareamento, sem a proteção da fixação. O próprio ADR deixou para depois vincular a fixação a uma identidade
  do computador.
- A [SPEC-002](../../specs/SPEC-002-connection-pairing-and-session.md) tratava o endereço novo como um computador novo e
  dizia que vincular a fixação a uma identidade exigia um ADR.
- O endereço não serve de identidade em uma rede que o dá automaticamente: o computador pode ter outro no dia seguinte,
  o antigo pode passar a ser de outro aparelho, e um computador ligado por Wi-Fi e por cabo tem mais de um.
- O [ADR-0014](ADR-0014-authorized-phones.md) usa uma chave do celular para cada computador, e a autorização segue o
  endereço: com outro IP, o celular volta a precisar de um PIN.
- Um computador em mais de uma rede punha no QR Code um só endereço, e o celular não chegava a ele
  ([RES-007](../../knowledge/research/RES-007-real-input-on-windows.md), experimento E26).
- Só rede local, sem servidor externo ([FR-001](../../product/requirements.md)). Testes sem rede real
  ([RULE-002](../../product/rules.md)). A chave do celular só sai dele depois de o certificado do computador ser
  conferido.
- A [RES-008](../../knowledge/research/RES-008-finding-the-computer-on-the-local-network.md) comparou os modos de achar
  o computador na rede local.

## Problema

Como o aplicativo reconhece o mesmo computador quando o endereço dele muda, e o acha na rede local, sem confiar em nada
que outro aparelho da rede possa inventar?

## Alternativas consideradas

### A. Manter o computador preso ao endereço

- Vantagens: nada muda.
- Desvantagens: o mesmo computador vira outro a cada endereço novo: outra linha na lista, novo PIN, autorização sem
  efeito e outro primeiro pareamento sem fixação.

### B. Identificador próprio do computador, separado do certificado

O host cria um código na primeira execução e o informa na sessão e na procura.

- Vantagens: o computador continua o mesmo se o certificado for trocado.
- Desvantagens: um código que o computador só declara pode ser copiado e repetido por qualquer aparelho. Para confiar
  nele ainda seria preciso o certificado, que já identifica o computador e é provado em cada conexão. Aceitar um
  certificado novo só por causa do código seria aceitar a troca sem prova. E o host passaria a guardar mais um dado.

### C. Nome do computador ou endereço MAC

- Vantagens: nada novo a criar no computador.
- Desvantagens: nenhum dos dois é provado. Dois computadores podem ter o mesmo nome, e qualquer aparelho pode declarar o
  de outro. O MAC muda entre o Wi-Fi e o cabo e também pode ser imitado.

### D. Endereço fixo no roteador

- Vantagens: o aplicativo não precisa procurar o computador.
- Desvantagens: exige que o usuário configure o roteador, o que nem todo roteador permite, não vale em outra rede e não
  reconhece o computador.

### E. Certificado como identidade e procura na rede local

O certificado que o celular já fixa passa a ser a identidade do computador. O celular procura na rede local, o
computador responde onde está, e a identidade é conferida no TLS.

- Vantagens: a identidade já existe e é provada pelo TLS em toda conexão; o host não ganha segredo nem dado novo; a
  resposta da procura só diz onde tentar; nada a configurar no roteador.
- Desvantagens: o host passa a responder a perguntas da rede; o celular guarda mais dados de cada computador.

### F. Impressão digital dentro do QR Code (adiada)

- Vantagens: elimina a interposição no primeiro pareamento pelo QR Code.
- Desvantagens: deixa o QR Code maior que a janela comum do terminal e não cobre o endereço digitado. Não substitui a
  procura. Fica para outro ADR.

### Como procurar

Em qualquer um destes modos, a identidade é conferida no TLS, e a procura só diz onde tentar.

**1. Pergunta própria por UDP, respondida pelo host.** O celular pergunta por broadcast, e o programa do computador
responde.

- Vantagens: usa o mesmo firewall da conexão (deduzido das regras observadas) e, onde ela já passa, não pede
  administrador; não pede biblioteca nem, com o `targetSdk` 35, permissão que o usuário conceda; vale do Android 10 em
  diante; só quem pergunta recebe a resposta, e só o que ela leva; as mensagens se testam sem rede.
- Desvantagens: um protocolo novo, sem autenticação, para especificar e manter; a pergunta mostra à rede que o
  aplicativo está aberto; no Android 17, pede a permissão de rede local.

**2. DNS-SD pela API do Windows e `NsdManager`.**

- Vantagens: padrão conhecido; as regras de mDNS do Windows estão ativas nos três perfis de rede (observado); no Android
  17, o seletor do sistema dispensa a permissão para o computador que o usuário escolher.
- Desvantagens: a documentação da função do Windows não diz se ela pede administrador nem quem responde (não
  confirmado), e em Go sem CGO ela exige um aviso de conclusão com `syscall.NewCallback`; o `NsdManager` muda com a
  versão do Android e, até o 12 ou o 13, pede mais uma permissão; nome, endereços e porta vão por multicast a toda a
  rede; difícil de testar sem rede. Uma biblioteca de mDNS em Go dividiria a porta 5353 com o serviço do Windows.

**3. Nome `.local`.**

- Vantagens: nada a escrever no host.
- Desvantagens: depende de o Windows responder ao próprio nome (não confirmado) e de o Android resolvê-lo, o que não
  está confirmado para as versões antigas que o produto aceita; o aplicativo teria de aprender o nome do computador; e é
  só um nome declarado.

**4. Tentar todos os endereços da sub-rede.**

- Vantagens: o host não muda.
- Desvantagens: centenas de conexões a cada procura, parecidas com uma varredura de portas; só serve a sub-redes
  pequenas; não acha um host em uma porta que o celular não conhece.

Dentro da pergunta própria, ficaram de fora:

- **Perguntar pela identidade do computador procurado:** só ele responderia, mas a rede saberia qual computador o
  celular usa. A pergunta é genérica.
- **Perguntar só depois de os endereços guardados falharem**, como a RES-008 sugere: menos perguntas na rede, mas um
  endereço que ninguém usa mais leva o prazo inteiro para falhar. O celular tenta e pergunta ao mesmo tempo.

## Decisão

Adotar a **alternativa E**, procurando com a **pergunta própria por UDP** (modo 1):

1. **Identidade.** A identidade do computador é a impressão digital SHA-256 do certificado do host, a mesma da
   [SPEC-002](../../specs/SPEC-002-connection-pairing-and-session.md). O aplicativo guarda um computador por identidade.
   Os endereços, até quatro, são só caminhos até ele, e um endereço é de um computador só.
2. **Conferência.** A identidade é conferida dentro do TLS, depois de o computador provar o certificado e antes de a
   chave do celular sair e de qualquer mensagem do protocolo. É aí que o aplicativo escolhe a conexão que segue: a
   chave só sai por ela, e as outras são fechadas sem recebê-la.
3. **Computador conhecido.** O aplicativo tenta os endereços guardados e pergunta na rede ao mesmo tempo. A primeira
   conexão que apresenta a identidade segue. O endereço dela só é guardado depois de `SessionAccepted`, sem perguntar ao
   usuário.
4. **Endereço digitado ou lido.** Só os endereços escolhidos são tentados, e o certificado diz qual é o computador. A
   procura não participa: a tela de PIN só é pulada quando um deles está guardado para um computador que autorizou o
   celular.
5. **Procura na rede.** A pergunta tem 64 bytes, com um número aleatório; a resposta, 55, com o número, a porta TCP e a
   identidade. As mensagens têm versão própria, que não depende do protocolo da sessão. O host escuta UDP no número da
   porta TCP, só responde a quem é da rede local, no máximo 20 vezes por segundo, e nunca se anuncia. O celular pergunta
   por broadcast, em cada rede local, e direto aos endereços guardados, e em cada tentativa aceita, além dos guardados,
   no máximo quatro endereços das respostas. A resposta não prova nada.
6. **Rede do celular.** O celular tem rede local quando o Android informa uma rede Wi-Fi ou de cabo, ou quando outra
   interface dele, que não é de dados móveis nem de VPN, tem endereço IPv4 privado e de broadcast, como a do ponto de
   acesso. A procura e as conexões saem pela rede local que alcança o computador, mesmo sem internet; quando o Android
   não deixa usar a rede que informa, vale o caminho padrão. O aplicativo declara `CHANGE_NETWORK_STATE`.
7. **Chave, autorização e nome.** A chave do celular e a autorização são por computador. O nome que o Windows dá ao
   computador vai em `SessionAccepted`, o que leva o protocolo à versão 4: host e aplicativo são atualizados juntos.
8. **QR Code.** Leva até três endereços do computador e uma porta, sem PIN nem outro dado.
9. **Parear pela procura fica de fora.** Um nome que qualquer aparelho pode declarar facilitaria alguém se passar pelo
   computador. Parear com um computador achado na rede pede antes a conferência de um mesmo código nas duas telas.

O comportamento detalhado, com o formato das mensagens, está na
[SPEC-012](../../specs/SPEC-012-known-computers.md).

### O que muda nas decisões aceitas

| Decisão aceita | Mudança |
|---|---|
| [ADR-0001](ADR-0001-transport-and-session-protocol.md), contexto: "sem descoberta automática" | O aplicativo procura o computador na rede local |
| ADR-0001, uma conexão TCP por sessão | Continua. Antes dela, o cliente pode abrir conexões com vários endereços, e só uma recebe a chave do celular e segue com o protocolo |
| ADR-0001, alternativa C: UDP descartado para o vídeo, também por abrir uma segunda porta | O host abre uma porta UDP, no mesmo número, só para a procura. Sessão, vídeo e entrada continuam no TCP |
| ADR-0001, item 9: o QR Code codifica `IP:porta` | Codifica até três endereços do computador e uma porta |
| [ADR-0004](ADR-0004-pairing-and-session-security.md), item 2: fixação associada ao endereço; outro certificado interrompe antes do PIN, é mostrado como troca, e o usuário pode esquecer o host e parear de novo | A fixação é por computador, e o endereço é só um caminho até ele. Quem não é o computador esperado continua sem receber o PIN. O aviso segue a linha do ADR-0007, abaixo; com um endereço digitado ou lido, dá para parear com o computador novo sem esquecer o outro |
| ADR-0004, consequência sobre a troca de IP | Resolvida: a identidade do computador é o certificado fixado |
| [ADR-0006](ADR-0006-android-client-architecture.md), item 8: o QR Code traz somente `IP:porta` | Traz um ou mais endereços e uma porta |
| [ADR-0007](ADR-0007-client-session-states.md), item 4: certificado diferente fecha a conexão, volta a `Idle` e mostra o aviso | A conexão continua sendo fechada antes de qualquer mensagem. O aviso só aparece quando um computador desconhecido responde onde se esperava um conhecido e este não é encontrado; na reconexão, só no fim das tentativas, se o desconhecido respondeu no endereço da sessão. Com um endereço digitado ou lido, a ação é `"Parear mesmo assim"`, sem apagar o outro. Uma entrada sem PIN que chega a um computador conhecido que não a autorizou volta de `Connecting` para `Pairing` |
| [ADR-0014](ADR-0014-authorized-phones.md), itens 2 e 5: chave e autorização de cada computador | O computador é o da identidade, e não o do endereço |
| ADR-0014, consequência: "A autorização segue o endereço" | A autorização segue a identidade: pela lista, um endereço novo não pede PIN; digitado ou lido, pede enquanto não estiver guardado |
| ADR-0014, risco aceito 2: a oportunidade de interposição se repete a cada endereço novo | Voltar pela lista não abre outro primeiro pareamento. Um computador desconhecido em um endereço digitado ou lido continua passando por ele |

O resto continua em vigor.

## Justificativa

- Uma identidade que o computador prova vale mais que uma que ele declara. O certificado já é conferido em toda conexão,
  e reconhecer o computador por ele não cria segredo nem dado novo no host.
- A procura só aponta onde tentar. Uma resposta mentirosa custa uma conexão fechada, sem nada do protocolo.
- A pergunta própria usa o mesmo firewall da conexão, não pede administrador onde ela já passa, não pede biblioteca nem
  permissão que o usuário conceda, vale do Android 10 em diante e se testa sem rede. O DNS-SD fica como alternativa se
  o projeto quiser o seletor do sistema para parear pelo nome; ele não livra o aplicativo da permissão de rede local do
  Android 17, que o endereço digitado e o QR Code também pedem.
- Nada depende do roteador, da internet ou de um servidor.
- A impressão digital no QR Code fica para depois porque o QR Code deixaria de caber na janela comum do terminal.

## Consequências

**Boas:**

- O computador é reconhecido com qualquer endereço: pela lista, um celular autorizado não volta a pedir PIN, e ela não
  ganha linha repetida.
- A tela inicial diz quais computadores conhecidos estão na rede.
- Um computador em mais de uma rede pode ser alcançado por mais de um endereço do QR Code.
- Com o Wi-Fi sem internet e os dados móveis ligados, a conexão sai pela rede local.

**Ruins:**

- **O que um aparelho da rede consegue saber:** perguntando, ele descobre que há um Lazy Remote naquele IP, a porta e a
  identidade, que não muda e permite reconhecer o mesmo computador em outra rede. Sem a procura, ele teria de achar a
  porta e conectar. O nome e a existência de uma sessão não saem na resposta.
- **O que a pergunta do celular mostra:** quem está na rede percebe que há um celular com o aplicativo aberto, na tela
  inicial ou conectando. A pergunta direta chega a quem tiver, naquele momento, o endereço guardado. Ela não diz qual
  computador o celular procura. Em outra rede, as perguntas diretas e as conexões mostram os endereços guardados a quem
  está nela.
- **Sem rede local:** tocar em um computador ainda tenta os endereços guardados, e a tentativa sai pelos dados móveis ou
  pela VPN.
- **O que um aparelho consegue fingir:** responder com a identidade de um computador, que ele obtém perguntando ao
  próprio computador, e o próprio endereço. A lista mostra "Disponível" sem ser verdade, o "visto" muda, e a tentativa
  ganha um endereço que o TLS recusa. Ele pode fazer o celular abrir até quatro conexões por tentativa a endereços
  locais que escolher, e a cada um só chega o começo do TLS. Sem a chave privada do computador, ele não recebe o PIN, a
  chave do celular nem entrada, e o endereço não é guardado.
- **Repassar a conexão:** um aparelho pode repassar os bytes até o computador de verdade, sem conseguir lê-los nem
  alterá-los. Se a sessão chega a abrir por ele, o endereço é guardado, e ele pode derrubar a conexão depois; quem a
  derruba antes de `SessionAccepted` não fica guardado.
- **Atrapalhar a procura:** muitas perguntas gastam as 20 respostas por segundo do host. E bastam quatro respostas
  falsas, com endereços diferentes, antes da verdadeira, para um computador que mudou de endereço ficar fora daquela
  tentativa. Restam os endereços guardados, o digitado e o QR Code. O limite do host é do computador todo, porque um
  limite por IP não detém quem forja o endereço de origem.
- **Uma porta a mais no computador:** o host lê datagramas da rede, sem autenticação. O formato é fixo, só se responde a
  endereço privado ou local, e a resposta é menor que a pergunta, para não servir de amplificador.
- **Alcance:** o broadcast não atravessa um roteador: atrás de um, o computador só é achado no endereço guardado. Em uma
  rede que não deixa o broadcast passar, ou com a porta UDP em uso no computador, não há procura para quem muda de IP.
- **Android 17:** quando o aplicativo mirar essa versão, ele inteiro pede a permissão de rede local, também para o
  endereço digitado e o QR Code.
- **Primeiro pareamento:** continua sem proteção contra interposição ativa, o risco que o
  [ADR-0004](ADR-0004-pairing-and-session-security.md) aceitou. Com até três endereços, há mais de um que um aparelho da
  rede pode ocupar para responder antes do computador.
- **Atualização:** host e aplicativo são atualizados juntos. Um aplicativo anterior não lê o QR Code com mais de um
  endereço.
- **Mais estado:** o celular guarda nome, endereços e datas de cada computador, e junta na atualização as entradas que
  eram por endereço.
- **Terminal:** com três endereços, o QR Code tem 19 linhas e pode não caber na janela de tamanho comum, onde dá lugar
  ao texto ([SPEC-002](../../specs/SPEC-002-connection-pairing-and-session.md#interface)).

**Falta confirmar antes de virar produto:**

| O que | Situação | Como confirmar |
|---|---|---|
| A pergunta chegar ao host e a resposta ao celular | Broadcast e socket documentados; a resposta chegar sem `MulticastLock`, deduzido | RES-008, E1 |
| O firewall deixar a pergunta passar, sem novo aviso | Regras observadas, uma TCP e uma UDP do programa; cobrirem a porta da procura, deduzido | RES-008, E2 |
| Achar o computador que mudou de IP | Não confirmado | RES-008, E3 |
| Sair pela rede local com o Wi-Fi sem internet | Amarrar o socket à rede, documentado; o desvio sem amarrar, deduzido | RES-008, E4 |
| Esperar a rede voltar, na reconexão | Avisos documentados; o modo de esperar, deduzido | RES-008, E7 |
| Ponto de acesso do celular e cabo USB: o aplicativo enxergar as interfaces e o caminho padrão chegar a elas | Não confirmado | RES-008, E9 |
| VPN no celular que não deixa usar a rede | Não confirmado | RES-008, E10 |
| No `SSLSocket`, escolher a conexão que segue e a chave dela depois de ver o certificado e antes de a chave sair | Observado no código do Android 13; não confirmado no aparelho | [RES-006](../../knowledge/research/RES-006-android-keystore-client-key.md), E5. Sem isso, outra conexão antes do `Hello` |
| Nome lido do Windows igual ao "Nome do dispositivo" | Não confirmado | Conferência no computador (`VAL`) |
| Leitura, no celular, do QR Code com três endereços | Não confirmado | Conferência no aparelho (`VAL`) |

Com a aceitação, estes documentos mudam junto com o código:

| Documento | O que muda |
|---|---|
| [SPEC-012](../../specs/SPEC-012-known-computers.md) | O comportamento desta decisão |
| [SPEC-001](../../specs/SPEC-001-session-protocol.md) | Versão 4, `computer_name`, conexões em paralelo |
| [SPEC-002](../../specs/SPEC-002-connection-pairing-and-session.md) | Fixação por computador, aviso de computador diferente, QR Code com até três endereços, volta depois de uma queda, aviso de porta UDP em uso |
| [SPEC-006](../../specs/SPEC-006-session-termination.md) | `"Conectar de novo"` e o nome do computador nas telas |
| [SPEC-011](../../specs/SPEC-011-authorized-phones.md) | Chave e autorização por computador |
| [Requisitos](../../product/requirements.md) e [glossário](../../product/glossary.md) | FR-001, FR-011 e os termos novos |
| [Visão da arquitetura](../overview.md) | A procura na rede como contrato entre o aplicativo e o computador |
| [Roadmap](../../product/roadmap.md) | A permissão de rede local do Android 17 |

## Referências

- [FR-001, FR-010 e FR-011](../../product/requirements.md), [RULE-001 e RULE-002](../../product/rules.md).
- [ADR-0001](ADR-0001-transport-and-session-protocol.md), [ADR-0004](ADR-0004-pairing-and-session-security.md),
  [ADR-0006](ADR-0006-android-client-architecture.md), [ADR-0007](ADR-0007-client-session-states.md) e
  [ADR-0014](ADR-0014-authorized-phones.md).
- [RES-006](../../knowledge/research/RES-006-android-keystore-client-key.md),
  [RES-007](../../knowledge/research/RES-007-real-input-on-windows.md) e
  [RES-008](../../knowledge/research/RES-008-finding-the-computer-on-the-local-network.md).
- [SPEC-012](../../specs/SPEC-012-known-computers.md).
