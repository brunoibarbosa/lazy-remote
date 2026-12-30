---
id: RES-008
title: Como o celular acha o computador na rede local
status: In Progress
created: 2026-12-26
updated: 2026-12-26
related: [FR-001, FR-010, RULE-002, ADR-0001, ADR-0004, ADR-0014, SPEC-002, SPEC-011, SPEC-012, VAL-005]
---

# RES-008 — Como o celular acha o computador na rede local

## Pergunta

Que mecanismo, disponível no Windows 10 e 11 e no Android 10 ou mais novo, sem servidor externo, permite ao celular
achar o computador na rede local? Com que permissões e com que limites?

## Contexto

O aplicativo guarda cada computador pelo endereço `IP:porta`. Se o roteador troca o IP, o aplicativo não o acha e o
trata como outro. Reconhecê-lo já é possível: o certificado dele é fixo, e a impressão digital SHA-256 é conferida no
TLS, antes do PIN ([SPEC-002](../../specs/SPEC-002-connection-pairing-and-session.md)). Falta achar o endereço novo. O
que é guardado por endereço, inclusive a chave do celular ([FR-010](../../product/requirements.md),
[SPEC-011](../../specs/SPEC-011-authorized-phones.md) e
[ADR-0014](../../architecture/adr/ADR-0014-authorized-phones.md)), passa a ter de valer por computador.

Quando a pesquisa começou, o FR-001 e o [ADR-0001](../../architecture/adr/ADR-0001-transport-and-session-protocol.md)
previam só o endereço digitado ou lido por QR Code. Esta pesquisa serve também a outra mudança aprovada: sem rede, a
reconexão espera a rede voltar. O app tem `minSdk` 29 e `targetSdk` 35, e o host escuta TCP na porta 47321.

## Método

1. Leitura: documentação oficial (Android, AOSP, Microsoft, RFCs e Go); código de outros programas, só para estudo;
   registro e portas UDP deste computador (Windows 10, 10.0.19045); e uma medição com um programa Go, fora do
   repositório.
2. Experimentos E1 a E4, E7 e E9, liberados pelo mantenedor e feitos em 2026-12-26 no celular dele: Redmi Note 11
   (`2201117TL`), Android 13 com HyperOS.
   - O celular estava no Wi-Fi do roteador e, pelo cabo USB, compartilhava a internet com o computador. O computador
     estava ligado ao roteador por cabo, em uma rede Pública para o Windows; a do cabo USB era Particular.
   - Um programa de teste em Go, com certificado próprio, ocupou os dois caminhos que o firewall já liberava, um para
     cada rede. Conferiam-se a origem da resposta e, na conexão, a impressão digital do certificado.
   - Dois aplicativos de teste perguntavam e conectavam: um declara `CHANGE_NETWORK_STATE`, o outro não.
   - O Wi-Fi sem internet foi simulado: durante o E4, o celular teve endereços inválidos para a conferência da internet.
     Tudo o que mudou foi devolvido e conferido no fim.
3. Conferência do aplicativo, já com a procura, em 2026-12-26 e no mesmo celular
   ([VAL-005](../../quality/validations/VAL-005-known-computers-on-device.md)): com o computador e o host de verdade e
   com o ponto de acesso do celular ligado. O APK usado anota no registro a rede que o Android informa ao aplicativo.

Cada resultado é **documentado** (na fonte, com link), **observado** (neste computador), **confirmado** (no aparelho),
**deduzido** ou **não confirmado**.

## Resultados

### Android: permissão de acesso à rede local

Documentado, na [página da permissão][lnp] e na [definição de rede local][lnd]:

- "local network protections are enforced for apps targeting Android 17 or higher" (API 37).
- A permissão é [`ACCESS_LOCAL_NETWORK`][perm], pedida ao usuário em execução ("Protection level: dangerous"), no grupo
  `NEARBY_DEVICES`.
- Alcança TCP de saída e de entrada, UDP unicast, multicast e broadcast, o `NsdManager` e os nomes `.local`: as regras
  "apply to **all networking APIs**". Rede local é a de interface com broadcast (Wi-Fi, Ethernet), fora a móvel e a VPN:
  faixas privadas IPv4, link-local, `100.64.0.0/10`, multicast e `255.255.255.255`.
- Até o `targetSdk` 36, "local network access is implicitly granted using the INTERNET permission". **Com o 35, nada
  muda hoje.** O teste opcional do Android 16 está obsoleto. Sem a permissão, o TCP "will typically result in a
  **timeout error**", e o UDP, em `EPERM`.
- Exceções: o DNS em rede local (porta 53), o seletor de saída de mídia e o seletor do sistema do `NsdManager`. Com
  `FLAG_SHOW_PICKER` ([`DiscoveryRequest`][dr], API 37 ou T Extensions 22), a permissão "is *not* necessary": o usuário
  escolhe um serviço, a escolha "persists across reboots" ([`NsdManager`][nsd]), e `FLAG_USER_APPROVED_ONLY` o
  reencontra sem tela.

**Deduzido:** no `targetSdk` 37, o aplicativo inteiro precisa da permissão, e não só a procura: o endereço digitado e o
QR Code são conexões TCP comuns, que o seletor não cobre. O Google Play exige o 36 de aplicativos novos e atualizações
desde 31/08/2026 ([requisitos][play]); a página não fala do 37.

### Android: como procurar

**`NsdManager` (mDNS/DNS-SD).** Documentado ([referência][nsd], [guia][usensd]):

| Recurso | API |
|---|---|
| `discoverServices(tipo, protocolo, listener)` | 16 |
| `discoverServices` com `Network` ou `NetworkRequest` | 33 (T Ext 3) |
| `registerServiceInfoCallback` e `getHostAddresses`, que dá vários endereços | 34 (T Ext 7) |
| `discoverServices` com `DiscoveryRequest` | 35 (T Ext 12) |
| Seletor do sistema (`FLAG_SHOW_PICKER`) | 37 (T Ext 22) |

- A variante com `NetworkRequest` pede `ACCESS_NETWORK_STATE`. "Before T extensions 7" (Android 12 e anteriores, e o 13
  sem a atualização), receber mDNS exige um `MulticastLock`, com `CHANGE_WIFI_MULTICAST_STATE` (normal).
- `resolveService` está obsoleto desde a API 34: o resultado "may get stale at any time". Há os erros
  `FAILURE_ALREADY_ACTIVE` e `FAILURE_MAX_LIMIT`. A busca é cara e deve parar quando a tela sai da frente.

**Broadcast UDP com resposta unicast, em socket próprio.** Documentado:

- Bastam `INTERNET` e, para calcular o broadcast da sub-rede, `ACCESS_NETWORK_STATE`; o manifesto já tem as duas.
- "Where possible, a newly constructed `DatagramSocket` has the `SO_BROADCAST` socket option enabled"
  ([`DatagramSocket`][dgram]). O endereço sai de `LinkProperties` (API 21), e o socket se amarra ao Wi-Fi com
  `Network.bindSocket` (API 22).
- A resposta dispensa `MulticastLock`: o Wi-Fi filtra pacotes "not explicitly addressed to this device"
  ([`MulticastLock`][mlock]), e ela é endereçada ao celular (deduzido).

**`nome.local` pelo resolvedor do sistema.**

- Documentado ([resolvedor][resolver]): "Starting from November 2021, Android resolver supports mDNS .local resolution",
  pelo `getaddrinfo`; "VPN and mobile data connections are excluded". A página não diz a versão do Android. O código
  atual também exclui essas redes ([AOSP][aosp]). Para resolver no Wi-Fi, usar `Network.getByName` ([`Network`][netw]).
- Um site de terceiro ([esper.io][esper]) viu o recurso no Android 12 e diz que não chegou ao 10 e ao 11: **não
  confirmado**. E o celular teria de aprender o nome do computador, o que muda o protocolo.

### Android: por qual rede a conexão sai

- Documentado ([`WifiManager`][wifim]): o tráfego "will never use a Wi-Fi network that does not provide Internet
  access" se houver outra rede com internet, como a móvel. Quem precisa do Wi-Fi deve usar `Network.bindSocket` (com o
  socket ainda não conectado), `openConnection` ou `bindProcessToNetwork`. A documentação prefere amarrar socket a
  socket ao processo inteiro ([`ConnectivityManager`][cm]).
- Com o Wi-Fi sem internet e os dados móveis ligados, um `Socket()` sem amarrar sai pelos dados móveis e não alcança o
  computador. Amarrado ao Wi-Fi, conecta. Confirmado no aparelho (E4).
- Para achar a rede, com `TRANSPORT_WIFI`: `registerNetworkCallback` (`ACCESS_NETWORK_STATE`) ou `requestNetwork`, que
  exige `CHANGE_NETWORK_STATE`, permissão normal. O exemplo de Wi-Fi local tira `NET_CAPABILITY_INTERNET` do pedido
  ([guia][bootstrap]). "Binding to a background network requires the `CHANGE_NETWORK_STATE` permission"
  ([estado da rede][netstate]). No aparelho, o aplicativo sem a permissão também conectou amarrado ao Wi-Fi sem internet
  (E4). Como a documentação não garante isso, o aplicativo a declara.
- Ordem dos avisos: no registro, as redes que já existem são avisadas na hora ([estado da rede][netstate]). A partir do
  Android 8, `onAvailable` "will always immediately be followed by" `onCapabilitiesChanged`, `onLinkPropertiesChanged`
  e `onBlockedStatusChanged`, este do Android 10 ([`NetworkCallback`][cb]). Dentro dos avisos, não usar consultas
  síncronas. `onLost` avisa a queda.
- Depois de `onLost`, esperar; tentar de novo só quando `onLinkPropertiesChanged` trouxer um IPv4, sem bloqueio.
  Confirmado no aparelho (E7). Não esperar `NET_CAPABILITY_VALIDATED`, que um Wi-Fi sem internet não ganha, nem usar o
  aviso da rede padrão, que pode ser a móvel.
- Com o celular como ponto de acesso do computador, o serviço achado vem sem `Network`: a interface é "a network
  interface that does not have a `Network`" ([`NsdServiceInfo`][nsi]). No Android 15 ou mais novo, o ponto de acesso
  pode ser uma rede `NET_CAPABILITY_LOCAL_NETWORK` ([`NetworkCapabilities`][caps]). No 13, o Android não informa rede
  para o ponto de acesso, só a interface: confirmado na conferência do aplicativo (E9,
  [No aparelho](#no-aparelho-confirmado-em-2026-12-26-só-nesse-celular)).
- O cabo USB que compartilha a internet do celular é um caso igual: o Android 13 não informa rede nenhuma para ele, só a
  interface. Confirmado no aparelho (E9).
- Por isso, amarrar ao Wi-Fi e esperar a rede não podem ser obrigatórios. Sem `Network`, usar o socket solto, tentar
  como hoje e calcular o broadcast de cada interface ([`NetworkInterface`][iface], `getBroadcast`). Confirmado pelo cabo
  (E9).

### Windows: como o computador responde

**DNS-SD pela API do Windows.** Documentado ([`DnsServiceRegister`][reg]):

- `dnsapi.dll`, com cliente mínimo "Windows 10", sem dizer a versão. É assíncrona, e "The registration is tied to the
  lifetime of the calling process." A página não diz se precisa de administrador nem que serviço responde: **não
  confirmado** (E5).
- O mDNS nativo existe desde o Windows 10 1703, com regras "mDNS (UDP-In)" nos perfis Público, Particular e Domínio
  ([blog da Microsoft][blog]). **Observado:** as regras `MDNS-In-UDP-*`, do serviço `Dnscache` (UDP 5353), estão ativas
  nos três; no Público e no Particular, só para a sub-rede. **Deduzido:** se o `Dnscache` responder pelo programa, o
  firewall já deixa.
- Em Go sem CGO, o aviso de conclusão pede `syscall.NewCallback`, com número limitado e memória que não é liberada
  ([Go][gocb]). O Sunshine põe um texto vazio no TXT porque, sem ele, o Windows manda um TXT inválido
  ([código][sunshine], [RFC 6763][rfc6763] §6).
- Para o `nome.local`, não achei documentação da Microsoft dizendo que o Windows responde ao próprio nome: **não
  confirmado** (E6).

**O programa responde a um broadcast**, escutando UDP (por exemplo, no mesmo número, 47321).

- **Observado:** as regras de firewall do programa são uma TCP e uma UDP, sem limite de porta. **Deduzido:** a regra UDP
  já cobre a porta nova (E1 e E2).
- Documentado: o broadcast limitado "will not be forwarded outside that network" ([RFC 1122][rfc1122]). O mDNS também é
  do enlace local ([RFC 6762][rfc6762]). Nenhum dos dois atravessa um roteador.
- Cuidados: aceitar só origem privada, como o TCP já faz
  ([ADR-0004](../../architecture/adr/ADR-0004-pairing-and-session-security.md)); limitar a taxa; não responder com mais
  bytes que os da pergunta. O IP de origem da resposta é um endereço que o celular alcança (deduzido).

**Bibliotecas Go puras de mDNS** (2026-12-26; todas MIT; pendências são issues e PRs abertos):

| Módulo | Última versão | Último push | Pendências | Observação |
|---|---|---|---|---|
| [`hashicorp/mdns`](https://pkg.go.dev/github.com/hashicorp/mdns) | v1.0.7 (2026-06) | 2026-12 | 39 | |
| [`brutella/dnssd`](https://pkg.go.dev/github.com/brutella/dnssd) | v1.2.14 (2024-10) | 2026-02 | 15 | |
| [`libp2p/zeroconf`](https://pkg.go.dev/github.com/libp2p/zeroconf/v2) | v2.2.0 (2022-08) | 2025-08 | 18 | |
| [`betamos/zeroconf`](https://pkg.go.dev/github.com/betamos/zeroconf) | v0.1.7 (2025-02) | 2025-02 | 0 | |
| [`grandcat/zeroconf`](https://pkg.go.dev/github.com/grandcat/zeroconf) | v1.0.0 (2020-01) | 2023-12 | 57 | Parada na prática |
| [`pion/mdns`](https://pkg.go.dev/github.com/pion/mdns/v2) | v2.2.2 (2026-10) | 2026-11 | 5 | Só cita a RFC 6762, sem DNS-SD |

Porta 5353: o Go liga `SO_REUSEADDR` no socket multicast, e o `Dnscache` e um navegador já a usam juntos (observado).
Pela [RFC 6762][rfc6762] (§15), o unicast costuma chegar só ao primeiro que a abriu; o ideal é um só mDNS por máquina.

### Windows: firewall

- Documentado ([regras][fwr]): o aviso aparece quando não há regra e o programa tenta usar a rede. Se o administrador
  responde Não ou cancela, "block rules are created. Two rules are typically created, one each for TCP and UDP traffic".
  Com quem não é administrador, "block rules are created. It doesn't matter what option is selected". O aviso só volta
  depois que as regras são apagadas. A regra usa o caminho completo do programa. A página **não diz** o que o botão de
  permitir cria.
- **Observado** no registro: para cada cópia permitida, duas regras de entrada, TCP e UDP, no perfil escolhido, pelo
  caminho, sem limite de porta nem de origem. Uma cópia tinha permissão no Particular e bloqueio no Público.
  **Deduzido:** a resposta UDP do próprio programa funciona onde a conexão TCP funciona. Um executável em outra pasta ou
  com outro nome faz o Windows perguntar de novo.

### Windows: perceber que o endereço mudou

- Documentado: [`NotifyUnicastIpAddressChange`][notifyu] e [`NotifyIpInterfaceChange`][notifyi] (`Iphlpapi.dll`, desde
  o Vista). Os avisos vêm um por vez ("serialized"), com "incomplete data", e não se cancelam de dentro do aviso. As
  páginas não citam administrador. Em Go sem CGO, pedem `NewCallback` e estruturas escritas à mão.
- **Observado** (`go1.27.5`, 5 interfaces, 3 ativas fora a de loopback; três execuções de três rodadas de 200 leituras):

| Leitura | Média | p95 |
|---|---|---|
| `net.Interfaces()` | 1,9 a 2,7 ms | 2,2 a 4,2 ms |
| `net.Interfaces()` e `Addrs()` das ativas, como o host faz | 7,6 a 9,8 ms | 8,7 a 12,5 ms |
| `net.Interfaces()` e `Addrs()` de todas | 11,8 a 15 ms | 12,9 a 19,1 ms |
| `net.InterfaceAddrs()`, uma chamada só | 1,9 a 2,5 ms | 2,3 a 3,9 ms |

- Cada `Addrs()` consulta todas as interfaces de novo (código do Go, `net/interface_windows.go`), então o custo cresce
  com o número de placas. **Deduzido:** reler a cada poucos segundos custa menos de 1% do tempo, é simples e testável.
  Hoje o host lê os endereços uma vez, ao abrir.

### Nome do computador

- `os.Hostname()` chama, no Windows, `GetComputerNameEx` com `ComputerNamePhysicalDnsHostname` (código do Go,
  `os/sys_windows.go`), sem o corte do NetBIOS. O NetBIOS vai até 15 caracteres e "may be a truncated version of the DNS
  host name" ([formatos][namefmt]); o nome DNS pode ser maior ([`GetComputerNameExW`][getname]).
- Limites: rótulo DNS até 63 octetos ([RFC 1035][rfc1035]); no DNS-SD, instância até 63 bytes em UTF-8 e serviço até 15
  caracteres ([RFC 6763][rfc6763] §4.1.1 e §7.2). Em mensagem própria, a especificação define o limite.
- **Observado:** aqui o nome tem 15 caracteres nos dois formatos, então o corte não pôde ser visto. **Não confirmado:**
  que seja o mesmo "Nome do dispositivo" das Configurações.

### No aparelho (confirmado em 2026-12-26, só nesse celular)

"Amarrado" é o socket preso à rede Wi-Fi que o Android informa; "solto", o que o Android manda pelo caminho padrão. Os
números são respostas por perguntas, com espera de 1 s por resposta.

| Para onde vai a pergunta | Wi-Fi com internet (E1) | Wi-Fi sem internet, dados móveis ligados (E4) | Cabo USB (E9) |
|---|---|---|---|
| `255.255.255.255`, amarrado | 10 de 10 | 10 de 10 | Não se aplica |
| Broadcast da sub-rede, amarrado | 10 de 10 | 10 de 10 | Não se aplica |
| `255.255.255.255`, solto | 9 de 10 | **0 de 3** | **0 de 3** |
| `255.255.255.255`, solto, com o endereço da interface | 10 de 10 | Não testado | 10 de 10 |
| Broadcast da sub-rede, solto | 9 de 10 | 10 de 10 | 10 de 10 |
| Broadcast da sub-rede, solto, com o endereço da interface | 10 de 10 | Não testado | 10 de 10 |
| Direto ao computador, amarrado | 10 de 10 | 10 de 10 | Não se aplica |
| Direto ao computador, solto | 10 de 10 | **0 de 3** | 10 de 10 |
| Conexão TCP, amarrada | 3 de 3 | 3 de 3 | Não se aplica |
| Conexão TCP, solta | 3 de 3 | **0 de 3** | 3 de 3 |

- A resposta chega sem `MulticastLock`. No Wi-Fi com internet, a mediana foi de 22 a 25 ms, e a resposta mais demorada
  levou 169 ms.
- A coluna do Wi-Fi sem internet é do aplicativo com `CHANGE_NETWORK_STATE`. A do cabo vale para as quatro combinações
  de Wi-Fi e dados móveis, ligados e desligados.
- **`255.255.255.255` sozinho não basta:** de um socket solto, nunca chegou pelo cabo. Com o Wi-Fi e os dados móveis
  desligados, nem saiu: o envio falhou com `ENETUNREACH`. A pergunta precisa ir também para o broadcast de cada
  sub-rede, ou sair de um socket com o endereço daquela interface, e a falha de um envio não pode impedir os outros.
- Escutar em UDP não mudou as regras do firewall de nenhum dos dois programas (E2).
- Com um endereço guardado que ninguém usa mais, a procura achou o computador nas 5 vezes, em 33 a 89 ms. Com o Wi-Fi
  desligado e só o endereço do Wi-Fi guardado, achou pelo cabo em 25 ms (E3).
- Cada volta do Wi-Fi é, para o Android, uma rede nova, com outro número. O IPv4 veio até 10 ms depois de `onAvailable`,
  e a primeira conexão funcionou nas 10 vezes, sem esperar o Android conferir a internet, o que leva de 0,5 a 0,9 s
  (E7).
- No meio do E4, o celular derrubou e refez sozinho o Wi-Fi sem internet, cerca de 20 s depois de ligá-lo. As perguntas
  voltaram a ter resposta em menos de 4 s. O motivo não foi apurado. Uma sessão aberta cairia nessa hora e dependeria da
  volta automática (deduzido).

Na conferência do aplicativo ([VAL-005](../../quality/validations/VAL-005-known-computers-on-device.md)):

- **O endereço do computador deixa de valer (E3).** O pareamento foi pela rede do cabo USB que compartilha a internet do
  celular. Desligada essa internet pelo cabo, o endereço guardado deixou de existir. Tocado na lista, o aplicativo achou
  o computador no outro endereço, o da rede do roteador, e conectou em 0,6 s, pedindo só o PIN, porque o host o pedia a
  cada sessão. O endereço guardado mudou. Uma troca de IP pelo roteador não foi provocada.
- **Ponto de acesso do celular (E9).** Só o que o Android informa: não havia computador com Wi-Fi para procurar nem
  conectar por ele.

| Situação | Redes que o Android informa | Interfaces com IPv4 | Interface sem rede informada | O app tem rede local |
|---|---|---|---|---|
| Cabo USB compartilhando a internet | 1, Wi-Fi | `wlan0`, `rndis0` | `rndis0`, pelo caminho padrão | sim |
| Antes do ponto de acesso, sem a internet pelo cabo | 1, Wi-Fi | `wlan0` | nenhuma | sim |
| Ponto de acesso, com o Wi-Fi desligado | nenhuma | `wlan1` | `wlan1`, pelo caminho padrão | sim |
| Ponto de acesso, com o Wi-Fi conectado | 1, Wi-Fi | `wlan1`, `wlan0` | `wlan1`, pelo caminho padrão | sim |
| Depois de desligar o ponto de acesso | 1, Wi-Fi | `wlan0` | nenhuma | sim |

Todas as interfaces eram `/24` e tinham endereço de broadcast. "Pelo caminho padrão" é por onde sairia uma conexão para
um endereço da faixa daquela interface. Não foi anotado se os dados móveis estavam ligados.

### Como outros programas fazem

| Programa | Mecanismo | Detalhe |
|---|---|---|
| KDE Connect | Broadcast UDP na porta 1716, com o socket amarrado à rede, e o outro lado conecta por TCP. Também `NsdManager` com `MulticastLock` e IPs digitados | No Android 17, confere `ACCESS_LOCAL_NETWORK` antes ([código][kde], [mDNS][kdemdns]) |
| Sunshine e Moonlight | O host anuncia `_nvstream._tcp` com `DnsServiceRegister`; o celular usa jmDNS antes do Android 14 e `NsdManager` a partir dele | O `NsdManager` antigo não dava vários endereços ([host][sunshine], [celular][moonlight]) |
| LocalSend | Multicast UDP `224.0.0.167:53317`; se falhar, pedido HTTP a todos os IPs locais | A identidade é o SHA-256 do certificado ([protocolo][localsend]) |
| Unified Remote | Não achei documentação pública do mecanismo | |

## Comparação e recomendação

Em qualquer alternativa, a impressão digital conferida no TLS decide quem é o computador, antes do PIN e da chave do
celular. Por isso a resposta da procura não precisa ser confiável: uma falsa não dá acesso a nada. No pior caso, a
tentativa falha, ou quem só repassa os bytes derruba a conexão.

**A:** DNS-SD pela API do Windows e `NsdManager`. **B:** pergunta por broadcast UDP e resposta do próprio programa.
**C:** `nome.local`. **D:** tentar conectar em todos os endereços da sub-rede.

| Critério | A | B | C | D |
|---|---|---|---|---|
| Rede Pública no Windows | Regras do `Dnscache` ativas; resposta não confirmada | Onde a conexão funciona (E1) | Como A; resposta ao nome não confirmada | Onde a conexão funciona |
| Administrador | Não documentado | Não, onde já existe a regra que permite o programa; sem ela, a conexão também não passa | Não | Não, como em B |
| Pergunta de permissão ao usuário (alvo 35) | Nenhuma. Até o 12 ou 13, declara `CHANGE_WIFI_MULTICAST_STATE` | Nenhuma. Para sair pelo Wi-Fi, declara `CHANGE_NETWORK_STATE` | Nenhuma | Nenhuma |
| No alvo 37 | O seletor a dispensa para o escolhido | Pede `ACCESS_LOCAL_NETWORK` | Pede | Pede |
| Dependência nova | Nenhuma | Nenhuma | Nenhuma | Nenhuma |
| O que a rede fica sabendo | Nome, IPs e porta, por multicast | Só quem pergunta recebe, e só o que a resposta levar | O nome, a quem perguntar | Nada além do que a porta já mostra |
| Duração | Não medida; respostas compartilhadas esperam 20 a 120 ms | Uma ida e volta, de 22 a 25 ms na mediana (E1) | Não medida | Até 2 s numa /24, por conta (254 endereços, 64 por vez, prazo de 0,5 s) |
| Android | 10 ou mais, com diferenças por versão | 10 ou mais | 12 ou mais, não confirmado | 10 ou mais |
| Teste sem rede real (RULE-002) | Difícil: API do sistema nos dois lados | Fácil: mensagens e `127.0.0.1` | Difícil | Médio |

**Recomendação: B, a pergunta por broadcast.**

1. Tentar primeiro os endereços guardados. Se nenhum responder, perguntar por broadcast (o limitado e o de cada
   interface), no Wi-Fi amarrado quando houver, e conectar ao IP de origem de quem responder. A
   [ADR-0015](../../architecture/adr/ADR-0015-computer-identity-and-search.md) escolheu fazer as duas coisas ao mesmo
   tempo, porque um endereço que ninguém usa mais leva o prazo inteiro para falhar.
2. Motivos: usa o mesmo firewall da conexão, não pede administrador onde ela já passa, não pede biblioteca nem resposta
   do usuário a uma permissão no alvo 35, vale do Android 10 em diante e se testa sem rede.
3. Custo: um protocolo novo, sem autenticação, a especificar. Uma pergunta genérica não revela o que o celular procura;
   uma com a impressão digital faz só o computador certo responder, mas a expõe na rede.
4. A é a alternativa se o projeto quiser o seletor do sistema para parear pelo nome. Ele não livra o app da permissão no
   alvo 37, que o endereço digitado e o QR Code continuam a pedir (deduzido). C e D ficam fora: C depende de o Windows
   responder ao nome e, ao que parece, de Android 12; D parece uma varredura de portas e só serve a sub-redes pequenas.

## Conclusões

1. Com o `targetSdk` 35, a procura não pergunta nada ao usuário. No 37, o aplicativo inteiro pede
   `ACCESS_LOCAL_NETWORK`.
2. A recomendação é o broadcast, confirmado no aparelho pelo Wi-Fi e pelo cabo USB, com as regras de firewall que a
   conexão já tem. A pergunta vai para `255.255.255.255` e para o broadcast de cada sub-rede.
3. Havendo Wi-Fi, a conexão e a procura devem sair por ele, com o socket amarrado; sem isso, um Wi-Fi sem internet perde
   para os dados móveis. O app passa a declarar `CHANGE_NETWORK_STATE`. Na reconexão, esperar a rede com
   `NetworkCallback` em vez de gastar tentativas, salvo quando a conexão que caiu saía pelo caminho padrão (ponto de
   acesso ou cabo USB).
4. No Windows, reler as interfaces a cada poucos segundos basta. O nome do computador vem de `os.Hostname()`.

Ficam sem confirmação: procurar e conectar com o celular como ponto de acesso do computador e com o computador ligado
por Wi-Fi, porque o computador do mantenedor não tem Wi-Fi; o comportamento com VPN ligada; se o `DnsServiceRegister`
pede administrador; se o Windows responde a `nome.local`; desde que versão o Android resolve `.local`; e o "Nome do
dispositivo".

## Experimentos

Feitos em 2026-12-26, no aparelho e do modo descritos no [método](#método), com os números em
[No aparelho](#no-aparelho-confirmado-em-2026-12-26-só-nesse-celular):

| Nº | O que foi feito | Resultado |
|---|---|---|
| E1 | O computador, por cabo e em rede Pública, escuta em UDP e responde; o celular pergunta pelo Wi-Fi, 10 vezes de cada modo | Amarrado ao Wi-Fi, 10 respostas em 10, todas em menos de 0,1 s, onde a conexão também funciona. Rede Particular: só pelo cabo USB (E9). Computador por Wi-Fi: não testado |
| E2 | O programa já liberado, no mesmo caminho, passa a escutar em UDP | As regras do registro não mudaram |
| E3 | O celular guarda um endereço que ninguém usa mais e procura; depois, com o Wi-Fi desligado, procura o computador pelo cabo | Achado nas 6 vezes, em menos de 0,1 s, com a impressão digital conferida. Na conferência do aplicativo, o endereço guardado do computador deixou de existir, e o app o achou em outro e conectou em 0,6 s |
| E4 | Wi-Fi sem internet e dados móveis ligados: perguntar e conectar com o socket solto e amarrado, com e sem `CHANGE_NETWORK_STATE` | Amarrado, conecta com e sem a permissão. Solto, só a pergunta ao broadcast da sub-rede chega: a conexão, a pergunta direta e a de `255.255.255.255` falham. Sem a permissão, a procura amarrada não foi medida inteira, porque o Wi-Fi caiu no meio |
| E7 | Desligar e religar o Wi-Fi 10 vezes com o aplicativo aberto | A primeira conexão depois de `onLinkPropertiesChanged` funcionou nas 10 vezes, e a procura também |
| E9 | Cabo USB que compartilha a internet do celular, nas quatro combinações de Wi-Fi e dados móveis | O computador é achado e a conexão abre pelo caminho padrão, desde que a pergunta vá para o broadcast da sub-rede ou saia com o endereço da interface |

Por fazer. Cada um passa pelo [gate do mantenedor](../../governance/safety.md#experimentos-em-ambiente-real). Um
programa de teste em caminho novo gera o aviso do firewall e regras novas, que só um administrador apaga.

| Nº | Roteiro | Sucesso |
|---|---|---|
| E5 | Se A for considerada: `DnsServiceRegister` sem administrador, em rede Pública e com placas virtuais presentes | Registro aceito, visto pelo celular, só com endereços que ele alcança |
| E6 | Se C for considerada: resolver `nome.local` pela rede Wi-Fi, no Android 13 | Devolve o IPv4 do computador |
| E8 | Antes de passar ao `targetSdk` 37: Android 17, aparelho ou emulador, com e sem a permissão e pelo seletor | Com a permissão, conecta e procura; sem ela, o app explica o motivo |
| E9, ponto de acesso | Celular como ponto de acesso, com o computador ligado nele: listar redes e interfaces, perguntar e conectar. Repetir com o Wi-Fi do celular ligado ao mesmo tempo. Precisa de um computador com Wi-Fi. O que o Android informa, sem computador, já foi visto ([No aparelho](#no-aparelho-confirmado-em-2026-12-26-só-nesse-celular)) | Nos dois casos, a procura acha o computador e a conexão abre pelo caminho padrão, sem amarrar o socket; registrar o que o Android informa e que endereços as interfaces têm |
| E10 | Com uma VPN ligada no celular, com e sem permissão para a rede local: conectar e perguntar com o socket amarrado ao Wi-Fi e pelo caminho padrão | Registrar qual dos dois funciona em cada caso e o erro que o Android dá quando não deixa amarrar |

## Evidências

Linha da medição de uma execução, como o programa a imprime:

```text
Interfaces+Addrs (host filter)   mean=8.34ms p50=7.84ms p95=11.84ms max=21.00ms
```

Regras de mDNS lidas do registro, sem os campos de texto. As três são de `svchost.exe`, serviço `dnscache`:

```text
MDNS-In-UDP-Private-Active: Action=Allow|Active=TRUE|Dir=In|Protocol=17|Profile=Private|LPort=5353|RA4=LocalSubnet
MDNS-In-UDP-Domain-Active:  Action=Allow|Active=TRUE|Dir=In|Protocol=17|Profile=Domain|LPort=5353
MDNS-In-UDP-Public-Active:  Action=Allow|Active=TRUE|Dir=In|Protocol=17|Profile=Public|LPort=5353|RA4=LocalSubnet
```

As regras do programa têm `Dir=In`, `Protocol=6` e `17`, o perfil e o caminho, sem `LPort`.

Linhas do relatório dos experimentos no aparelho, como o roteiro de teste as escreveu (`net:wifi` é o socket amarrado;
`loose`, o solto; `src:rndis0`, o solto com o endereço da interface do cabo):

```text
E1 ask net:wifi:limited: 10/10 from lan, p50 22.05 ms, max 27.5 ms
E3 find with a saved address that nobody uses: 5/5 found by the search
E4 networks: cellular rmnet_data1 [default validated internet]; wifi wlan0 [internet]
E4 with CHANGE_NETWORK_STATE: net:wifi connect 3/3; loose connect 0/3 (ECONNREFUSED)
E7 the first connection after each return of the Wi-Fi: 10/10
E9 Wi-Fi on, mobile data on: loose:subnet:rndis0 10/10; src:rndis0:limited 10/10; loose:limited 0/3; connect 3/3
```

Páginas e código lidos em 2026-12-25 e 2026-12-26.

[lnp]: https://developer.android.com/privacy-and-security/local-network-permission
[lnd]: https://developer.android.com/privacy-and-security/local-network-definition
[perm]: https://developer.android.com/reference/android/Manifest.permission#ACCESS_LOCAL_NETWORK
[play]: https://developer.android.com/google/play/requirements/target-sdk
[dr]: https://developer.android.com/reference/android/net/nsd/DiscoveryRequest
[nsd]: https://developer.android.com/reference/android/net/nsd/NsdManager
[usensd]: https://developer.android.com/develop/connectivity/wifi/use-nsd
[dgram]: https://developer.android.com/reference/java/net/DatagramSocket
[mlock]: https://developer.android.com/reference/android/net/wifi/WifiManager.MulticastLock
[netw]: https://developer.android.com/reference/android/net/Network
[resolver]: https://source.android.com/docs/core/ota/modular-system/dns-resolver
[nsi]: https://developer.android.com/reference/android/net/nsd/NsdServiceInfo#getNetwork()
[caps]: https://developer.android.com/reference/android/net/NetworkCapabilities#NET_CAPABILITY_LOCAL_NETWORK
[iface]: https://developer.android.com/reference/java/net/NetworkInterface
[aosp]: https://android.googlesource.com/platform/packages/modules/DnsResolver/+/refs/heads/main/res_cache.cpp
[esper]: https://www.esper.io/blog/android-dessert-bites-26-mdns-local-47912385
[wifim]: https://developer.android.com/reference/android/net/wifi/WifiManager
[cm]: https://developer.android.com/reference/android/net/ConnectivityManager
[cb]: https://developer.android.com/reference/android/net/ConnectivityManager.NetworkCallback
[netstate]: https://developer.android.com/develop/connectivity/network-ops/reading-network-state
[bootstrap]: https://developer.android.com/develop/connectivity/wifi/wifi-bootstrap
[reg]: https://learn.microsoft.com/en-us/windows/win32/api/windns/nf-windns-dnsserviceregister
[blog]: https://techcommunity.microsoft.com/blog/networkingblog/mdns-in-the-enterprise/3275777
[gocb]: https://pkg.go.dev/syscall?GOOS=windows#NewCallback
[sunshine]: https://github.com/LizardByte/Sunshine/blob/master/src/platform/windows/publish.cpp
[moonlight]: https://github.com/moonlight-stream/moonlight-android/blob/master/app/src/main/java/com/limelight/discovery/DiscoveryService.java
[kde]: https://github.com/KDE/kdeconnect-android/blob/master/src/main/java/org/kde/kdeconnect/backends/lan/LanLinkProvider.kt
[kdemdns]: https://github.com/KDE/kdeconnect-android/blob/master/src/main/java/org/kde/kdeconnect/backends/lan/MdnsDiscovery.kt
[localsend]: https://github.com/localsend/protocol
[fwr]: https://learn.microsoft.com/en-us/windows/security/operating-system-security/network-security/windows-firewall/rules
[notifyu]: https://learn.microsoft.com/en-us/windows/win32/api/netioapi/nf-netioapi-notifyunicastipaddresschange
[notifyi]: https://learn.microsoft.com/en-us/windows/win32/api/netioapi/nf-netioapi-notifyipinterfacechange
[namefmt]: https://learn.microsoft.com/en-us/windows/win32/api/sysinfoapi/ne-sysinfoapi-computer_name_format
[getname]: https://learn.microsoft.com/en-us/windows/win32/api/sysinfoapi/nf-sysinfoapi-getcomputernameexw
[rfc1035]: https://www.rfc-editor.org/rfc/rfc1035
[rfc1122]: https://www.rfc-editor.org/rfc/rfc1122#section-3.2.1.3
[rfc6762]: https://www.rfc-editor.org/rfc/rfc6762
[rfc6763]: https://www.rfc-editor.org/rfc/rfc6763
