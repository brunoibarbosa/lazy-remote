---
id: ADR-0014
title: Celular autorizado reconhecido por uma chave própria
status: Accepted
created: 2026-12-24
updated: 2026-12-24
related: [ADR-0004, ADR-0006, ADR-0007, ADR-0012, FR-001, FR-010, RULE-001, RES-006, SPEC-001, SPEC-002, SPEC-006, SPEC-011]
superseded_by:
---

# ADR-0014 — Celular autorizado reconhecido por uma chave própria

## Contexto

O mantenedor decidiu que o computador acessado escolhe se um celular precisa de um PIN em toda sessão ou só na primeira
vez ([FR-010](../../product/requirements.md)). Hoje toda sessão nova começa com um PIN.

O que já está decidido e pesa nesta escolha:

- O [ADR-0004](ADR-0004-pairing-and-session-security.md) verifica o PIN dentro do TLS 1.3 e fixa no celular o
  certificado do computador. O celular não prova quem é: para o computador, um celular que volta é igual a um
  desconhecido. O token de reconexão fica só em memória e vale por 30 s depois de uma queda.
- A sessão dá o controle completo do computador. O que libera a entrada sem PIN vale tanto quanto uma senha.
- A [RULE-001](../../product/rules.md) exige que o usuário do computador possa interromper o acesso na hora.

## Problema

Como o computador reconhece, sem PIN, um celular que já entrou com um, de modo que copiar os dados do aplicativo não
baste para entrar no lugar dele?

## Alternativas consideradas

### A. Código secreto guardado nos dois lados

Depois do PIN, o computador entrega um código longo, que o celular apresenta nas outras vezes.

- Vantagens: repete o formato do token de reconexão; nada muda no TLS.
- Desvantagens: quem copia o código entra de qualquer aparelho; o celular passa a guardar um segredo em disco, o que o
  projeto evitou para o token.

### B. Chave do celular, com a prova em mensagens do nosso protocolo

- Vantagens: a chave não sai do celular; não depende de como o Android usa chaves no TLS.
- Desvantagens: o projeto teria de criar a própria prova criptográfica: o que assinar, como ligar a assinatura à
  conexão e como impedir que ela seja repetida. Um erro ali é fácil de cometer e difícil de notar.

### C. Chave do celular, apresentada como certificado do cliente no TLS 1.3

- Vantagens: a chave não sai do celular; o próprio TLS faz a prova, com as bibliotecas padrão dos dois lados; o
  computador só compara a impressão digital da chave.
- Desvantagens: falta confirmar no aparelho que o TLS do Android usa uma chave do Android Keystore; o celular apresenta
  a chave em toda conexão, mesmo quando o computador pede o PIN.

## Decisão

Adotar a **alternativa C**:

1. **A escolha é do computador.** Ela fica no programa dele, vale para todos os celulares e tem dois valores: PIN em
   toda sessão, que é o padrão, ou só na primeira vez. Nenhuma mensagem do protocolo a muda.
2. **Uma chave por computador.** O aplicativo cria no Android Keystore uma chave ECDSA P-256 para cada computador, sem
   permitir exportá-la, e a apresenta em toda conexão com ele. `"Esquecer computador"` apaga a chave. Uma chave que não
   funciona é trocada antes de conectar, porque derrubaria a conexão durante o TLS.
3. **Autorização.** Com a escolha em "só na primeira vez", o celular que acerta o PIN entra na lista do computador. A
   lista guarda o nome do celular, o SHA-256 da chave pública e datas: nada que sirva para entrar.
4. **Entrada sem PIN.** Exige a escolha em "só na primeira vez", a chave na lista e, no celular, o certificado do
   computador igual ao fixado. Sem as três, vale o PIN.
5. **Fim da autorização.** Ela não vence. Acaba quando alguém remove o celular no computador ou quando o celular esquece
   o computador e a chave deixa de existir. Remover tira o celular da lista e encerra a sessão dele em uma operação só,
   e conferir a lista e começar uma sessão também: um celular removido nunca continua conectado.
6. **TLS.** O computador pede o certificado do celular sem exigi-lo, para um celular novo poder parear, e não aceita a
   retomada de sessões do TLS: a chave é provada em cada conexão.
7. **Protocolo.** As mensagens novas sobem a versão, pela regra do
   [ADR-0012](ADR-0012-physical-keyboard-and-mouse.md). Se os dois trabalhos forem entregues juntos, uma versão só
   serve aos dois.
8. **Estados no celular.** Um celular autorizado passa direto de `Idle` ou `Ended` para `Connecting`. Se o computador
   pedir o PIN, ele vai a `Pairing`. Cancelar em `Connecting` sem ter passado pela tela de PIN volta a `Idle`.
9. **Sessão do mesmo celular.** Um pedido sem PIN do celular que já tem uma sessão encerra a antiga e começa outra. Sem
   isso, quem fecha o aplicativo à força esperaria 30 s para voltar. Outro celular continua recusado.
10. **Limite de PINs errados.** Com o PIN só na primeira vez, acertá-lo dá acesso até a remoção. Por isso, depois de 20
    PINs errados em 5 minutos, somando todos os IPs, o computador recusa PINs por 5 minutos. Os celulares autorizados
    continuam entrando.

O que esta decisão muda nas já aceitas:

| Decisão aceita | Mudança |
|---|---|
| [ADR-0004](ADR-0004-pairing-and-session-security.md), item 3 | O PIN deixa de ser a única forma de começar uma sessão |
| ADR-0004, item 4, que bloqueia por IP | Ganha o limite do item 10, só com o PIN na primeira vez |
| ADR-0004, item 6, que recusa tentativas durante uma sessão | Passa a valer só para outros celulares e para quem usa o PIN |
| [ADR-0007](ADR-0007-client-session-states.md), itens 1 e 2 | Ganha as passagens diretas de `Idle` e `Ended` para `Connecting` |
| ADR-0007, item 4, em que cancelar em `Connecting` volta a `Pairing` | Sem tela de PIN, volta a `Idle` |

O resto dos dois continua em vigor.

## Justificativa

- Na alternativa A, o acesso ao computador vira um arquivo que pode ser copiado. Na C, uma cópia dos dados do aplicativo
  não entra.
- A B e a C protegem igual, mas na C a prova já existe, é padrão e foi testada por muito mais gente.
- O padrão com PIN mantém o comportamento atual para quem atualiza. Dispensar o PIN é um ato consciente de quem usa o
  computador.
- Com uma chave por computador, esquecer um não afeta os outros, e dois computadores não reconhecem o mesmo celular
  pela chave.

## Consequências

- Mais simples: quem usa o mesmo celular todo dia não precisa ir ao computador ler um PIN, e o computador sabe qual
  celular está conectado.
- Mais difícil: o computador passa a guardar uma lista de celulares, que precisa ser mostrada, corrigida e protegida
  contra gravação pela metade.
- **Riscos aceitos pelo mantenedor em 2026-12-24.** Em todos, o acesso indevido dura até alguém remover o celular na
  lista:
  1. Com o PIN só na primeira vez, quem pega o celular desbloqueado entra no computador.
  2. Um atacante ativo na rede durante o primeiro pareamento, risco que o ADR-0004 aceitou por uma sessão, pode ser
     autorizado no lugar do celular, com o nome que quiser. A oportunidade se repete a cada endereço novo do computador
     e a cada `"Esquecer computador"`. Conferir um mesmo código nas duas telas evitaria isso; pede mudança de tela e
     outro ADR.
  3. Quem recebe um PIN para uma vez só controla o computador durante a sessão e pode, por ele, mudar a escolha ou a
     lista e voltar sem PIN, mesmo que a escolha seja o PIN em toda sessão. Já hoje ele poderia instalar outro programa
     de acesso; a lista torna isso mais fácil.
  4. Alguém na rede pode acertar o PIN por tentativa. Só com o bloqueio por IP, 250 IPs da rede local fariam 2.500
     tentativas por PIN: 0,25% de chance a cada 10 minutos e cerca de 30% em 24 h com o computador esperando. O limite
     do item 10 baixa isso para cerca de 0,6% em 24 h. Em troca, alguém na rede pode impedir pareamentos novos enquanto
     insistir.
- O nome do celular passa a ir para o computador, dentro do TLS, e a ficar guardado nele.
- A autorização segue o endereço, como a fixação: se o computador muda de IP, o celular volta a precisar de um PIN.
- **Falta confirmar** no aparelho ([RES-006](../../knowledge/research/RES-006-android-keystore-client-key.md)): a chave
  do Android Keystore no `SSLSocket` com TLS 1.3, a chave depois de fechar o aplicativo e de reiniciar o celular, uma
  chave com defeito e o tempo a mais em cada conexão. Se ela não funcionar no TLS, a alternativa B volta à mesa, em um
  novo ADR.

Com a aceitação, estes documentos mudam junto com o código:

| Documento | O que muda |
|---|---|
| [SPEC-001](../../specs/SPEC-001-session-protocol.md) | Versão, `AuthorizedRequest`, nome do celular em `PairRequest`, `authorized` em `SessionAccepted`, motivo `pin_required`, o segundo uso de `Close(replaced)`, que ali invalida o token, e o certificado do celular no TLS |
| [SPEC-002](../../specs/SPEC-002-connection-pairing-and-session.md) | A segunda forma de começar uma sessão, com os estados e as falhas; a sessão antiga do mesmo celular, que dá lugar à nova; o limite de PINs errados de todos os IPs; o terminal com a lista; o aviso na tela de PIN |
| [SPEC-006](../../specs/SPEC-006-session-termination.md) | A tecla que encerra e remove o celular; os textos que hoje prometem um novo PIN; `"Conectar de novo"` sem a tela de PIN |
| [Visão da arquitetura](../overview.md) | Pareamento, nas fronteiras e no fluxo de dados |

## Referências

- [FR-001 e FR-010](../../product/requirements.md), [RULE-001](../../product/rules.md).
- [ADR-0004](ADR-0004-pairing-and-session-security.md), [ADR-0006](ADR-0006-android-client-architecture.md),
  [ADR-0007](ADR-0007-client-session-states.md).
- [RES-006](../../knowledge/research/RES-006-android-keystore-client-key.md), com as fontes e os testes.
- [SPEC-011](../../specs/SPEC-011-authorized-phones.md).
