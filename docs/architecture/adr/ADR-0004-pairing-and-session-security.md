---
id: ADR-0004
title: Pareamento por PIN e segurança da sessão
status: Accepted
created: 2026-12-09
updated: 2026-12-09
related: [FR-001, FR-005, NFR-001, RULE-001, ADR-0001, ADR-0003, ADR-0006]
superseded_by:
---

# ADR-0004 — Pareamento por PIN e segurança da sessão

## Contexto

[FR-001](../../product/requirements/FR-001-local-connection.md) define o pareamento: PIN numérico de 6 dígitos gerado
e exibido pelo host, válido por 10 minutos ou até a primeira conexão bem-sucedida; bloqueio de 5 minutos por IP do
cliente após 5 tentativas inválidas consecutivas, com contador zerado ao fim do bloqueio; QR Code contendo apenas
`IP:porta`, sem o PIN; nenhuma dependência de internet ou servidor externo.
[RULE-001](../../product/rules/RULE-001-local-authentication-and-revocation.md) exige autenticação local e revogação
imediata pelo host.

O que trafega na sessão é sensível: a imagem da tela e tudo o que o usuário digita, inclusive senhas. Em uma LAN
doméstica, o Wi-Fi protege contra quem está fora da rede, mas qualquer dispositivo dentro dela pode, em princípio,
observar ou interceptar tráfego (por exemplo, com envenenamento de ARP). Os requisitos não exigem cifragem; também
não a proíbem.

A [ADR-0001](ADR-0001-transport-and-session-protocol.md) precisa de um token para reconexão sem novo PIN.

## Problema

Como autenticar o cliente com o PIN, proteger o conteúdo da sessão na LAN e permitir reconexão, sem servidor externo
e sem contrariar FR-001 (QR Code só com `IP:porta`)?

## Alternativas consideradas

### A. TCP sem cifragem, PIN e token em texto claro (LAN confiável)

- Vantagens: mais simples; nenhuma configuração de certificado.
- Desvantagens: qualquer dispositivo na LAN que observe o tráfego vê a tela, as teclas digitadas e o PIN; um
  observador pode capturar o token e assumir a sessão.

### B. TLS 1.3 com certificado autoassinado do host, PIN verificado dentro do canal cifrado, fixação do certificado após o primeiro pareamento

- Vantagens: TLS está na biblioteca padrão do Go e no Android, sem CGO; protege contra observação passiva; o PIN e o
  token nunca trafegam em claro; o custo de CPU e de latência do TLS é baixo frente ao orçamento de NFR-001
  (a confirmar por medição).
- Desvantagens: no primeiro pareamento com um host, o cliente não tem como verificar o certificado (QR Code e
  endereço manual não carregam a impressão digital, por FR-001); um atacante ativo na LAN poderia se interpor nesse
  momento e capturar o PIN.

### C. TLS com a impressão digital do certificado no QR Code

- Vantagens: elimina o risco do primeiro pareamento quando o QR Code é usado.
- Desvantagens: contraria FR-001, que restringe o QR Code a `IP:porta`; não cobre a entrada manual do endereço.
  Exigiria mudança de requisito.

### D. Troca de chaves autenticada por senha (PAKE, por exemplo SPAKE2 ou CPace) usando o PIN

- Vantagens: protege contra interposição ativa mesmo no primeiro pareamento, sem impressão digital fora de banda;
  impede ataque de força bruta offline ao PIN.
- Desvantagens: não existe na biblioteca padrão do Go nem do Android; exigiria biblioteca de terceiros nos dois
  lados ou implementação própria de criptografia, o que é um risco maior do que o que resolve no MVP.

## Decisão

Adotar a **alternativa B**, com as regras abaixo.

1. **Canal:** toda sessão usa TLS 1.3 sobre a conexão TCP da ADR-0001. O host gera, na primeira execução, um par de
   chaves e um certificado autoassinado, guardados na pasta de configuração do usuário do host.
2. **Fixação no cliente:** após um pareamento bem-sucedido, o cliente guarda a impressão digital do certificado
   associada ao endereço do host. Em conexões seguintes ao mesmo endereço, uma impressão digital diferente
   interrompe a conexão antes do envio do PIN e é mostrada ao usuário como possível troca de host ou interceptação.
   O usuário pode esquecer o host e parear de novo.
3. **PIN:** 6 dígitos gerados com gerador criptográfico (`crypto/rand`), distribuição uniforme. Válido por 10 minutos
   desde a geração ou até a primeira conexão bem-sucedida. O PIN é enviado pelo cliente dentro do canal TLS e
   comparado pelo host em tempo constante.
4. **Bloqueio por IP:** o host conta falhas consecutivas por endereço IP de origem; na 5ª falha, recusa tentativas
   desse IP por 5 minutos, sem verificar o PIN, e zera o contador ao fim do bloqueio. Um sucesso zera o contador do
   IP. O estado do bloqueio fica só em memória.
5. **Token de sessão:** após o pareamento, o host emite um token aleatório de 256 bits, mantido só em memória nos
   dois lados e nunca escrito em log. Ele autoriza reconexão dentro da janela da ADR-0001 e é invalidado por
   encerramento explícito, revogação no host, expiração da janela ou reinício do host.
6. **Uma sessão por vez:** o host aceita uma única sessão ativa. Tentativas de pareamento durante uma sessão ativa
   são recusadas com motivo explícito. (Os requisitos não tratam de sessões simultâneas; esta restrição precisa da
   confirmação do mantenedor na aprovação deste ADR.)
7. **Somente LAN:** o host recusa conexões cuja origem não seja endereço privado ou local (faixas privadas IPv4,
   link-local e endereços locais únicos IPv6), antes do handshake TLS.
8. **Revogação:** a ação local de revogação no host invalida o token, marca a sessão como encerrada (nenhum evento de
   entrada é aplicado depois disso, ver [ADR-0003](ADR-0003-input-event-protocol.md)), envia o aviso de encerramento
   quando o canal permitir e fecha a conexão.

## Justificativa

- A sessão carrega senhas digitadas e a imagem da tela; a alternativa A as exporia a qualquer observador na LAN.
- TLS 1.3 vem das bibliotecas padrão dos dois lados, mantém o host sem CGO e não depende de servidor externo.
- A alternativa C exigiria mudar FR-001; a D exigiria criptografia de terceiros ou própria. Ambas ficam registradas
  como evolução possível.
- O risco restante da alternativa B (interposição ativa durante o primeiro pareamento) exige um atacante ativo na
  LAN doméstica no momento exato do pareamento; o PIN de uso único e com validade curta limita o que ele obtém.

## Consequências

- **Risco aceito, a confirmar pelo mantenedor:** um atacante ativo na LAN durante o primeiro pareamento com um host
  pode se interpor, capturar o PIN e controlar a sessão. Como cada sessão usa um PIN novo, a fixação protege as
  conexões seguintes ao mesmo endereço contra troca de certificado, mas não substitui uma verificação fora de banda.
  Mitigações futuras, em novo ADR: impressão digital no QR Code (exige mudar FR-001), código curto de verificação
  exibido nos dois lados, ou PAKE.
- A fixação é associada a `IP:porta`. Se o IP do host mudar (por exemplo, por DHCP), o cliente trata o endereço
  como novo e volta ao primeiro pareamento, sem a proteção da fixação. Vincular a fixação a uma identidade do host
  ou avisar o usuário fica para a SPEC ou para novo ADR.
- **Pendente de SPEC:** reconexão com token válido enquanto a conexão anterior ainda é considerada ativa (ver
  [ADR-0001](ADR-0001-transport-and-session-protocol.md)); ciclo de vida do PIN após expiração ou primeiro uso
  (quando o host gera e exibe um novo PIN e como recusa o antigo).
- **TLS 1.3 no Android:** documentado como nativo a partir do Android 10 (API 29). O `minSdk` ainda não foi fixado
  ([ADR-0006](ADR-0006-android-client-architecture.md)); se for menor que 29, é preciso elevar o mínimo ou avaliar
  um provedor TLS de terceiros (por exemplo, Conscrypt), conforme os padrões de código.
- O bloqueio por IP pode ser contornado por quem trocar de IP na LAN; com 10⁶ PINs, 5 tentativas por IP a cada 5
  minutos e validade de 10 minutos, o risco é baixo, mas não nulo. Um limite global de tentativas seria um novo
  requisito.
- O host grava a chave privada do certificado em disco, na pasta de configuração do usuário. Essa escrita cria um
  arquivo próprio do produto e não altera dados existentes; a SPEC define o caminho, as permissões e como
  regenerar.
- Testes usam certificados gerados no próprio teste e relógio simulado para validade do PIN, bloqueio e janela de
  reconexão.
- **Pendente de confirmação:** custo de TLS na latência e na CPU com o fluxo de vídeo (medição na validação de
  NFR-001); comportamento do `SSLSocket` do Android com gerenciador de confiança que aceita o certificado no primeiro
  pareamento e o fixa depois.

## Referências

- [FR-001](../../product/requirements/FR-001-local-connection.md), [FR-005](../../product/requirements/FR-005-session-termination.md),
  [RULE-001](../../product/rules/RULE-001-local-authentication-and-revocation.md).
- [ADR-0001](ADR-0001-transport-and-session-protocol.md), [ADR-0003](ADR-0003-input-event-protocol.md).
- RFC 8446 (TLS 1.3); RFC 1918 (endereços privados IPv4); RFC 4193 (endereços locais únicos IPv6).
