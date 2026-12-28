---
id: ADR-0017
title: Versões na página do GitHub, com o aplicativo assinado pela chave do mantenedor
status: Accepted
created: 2026-12-27
updated: 2026-12-27
related: [ADR-0016, SPEC-010, SPEC-014]
superseded_by:
---

# ADR-0017 — Versões na página do GitHub, com o aplicativo assinado pela chave do mantenedor

## Contexto

A 0.2.0 é a primeira versão com arquivos prontos para instalar: até aqui, quem quer usar o Lazy Remote compila o código.
O mantenedor decidiu em 2026-12-27 que ela sai com o aplicativo (APK) e com o programa do Windows (EXE), e que o
aplicativo não vai para a Play Store no início.

O que pesa nesta escolha:

- O Android só instala um aplicativo assinado e só aceita uma atualização assinada com a mesma chave. Sem ela, o
  aplicativo não é mais atualizado ([assinatura de aplicativos][assinatura]).
- O Android passou a conferir quem é o desenvolvedor de um aplicativo. Hoje isso vale para algumas lojas em quatro
  países, o Brasil entre eles. Em 2027, sem dia marcado, passa a valer para todos os aplicativos, no mundo todo, e
  registrar um aplicativo vai pedir a chave dele ([verificação de desenvolvedores][verificação]).
- O programa do Windows é um arquivo só, que abre sem instalador nem administrador
  ([ADR-0016](ADR-0016-windows-window.md)).
- O Windows desconfia de um programa baixado que ele não conhece. Uma assinatura ajuda, mas custa a partir de US$ 9,99
  por mês, pede validação de identidade e não tira o aviso de imediato ([reputação no SmartScreen][smartscreen]).
- As licenças das bibliotecas pedem que o texto delas acompanhe o programa. O aplicativo mostra as dele em uma tela
  ([SPEC-010](../../specs/SPEC-010-app-settings.md)); a janela do Windows não mostra as do programa.

## Problema

Por onde as versões chegam a quem usa, o que vai em cada uma e quem assina o aplicativo?

## Alternativas consideradas

### A. Só o código

- Vantagens: nada muda, e não há chave para guardar.
- Desvantagens: quem só quer usar precisa instalar o Go, o JDK e o Android SDK e compilar.

### B. Página de versões do GitHub, com os arquivos feitos no computador do mantenedor

- Vantagens: sem conta em loja; a chave fica só com o mantenedor; os arquivos publicados são os mesmos que ele testou.
- Desvantagens: a instalação mostra avisos do Android e do Windows; quem usa precisa buscar cada versão nova; publicar
  depende do mantenedor.

### C. Página de versões do GitHub, com os arquivos feitos e assinados pelo CI

- Vantagens: toda versão sai do mesmo ambiente, sem depender do computador do mantenedor.
- Desvantagens: a chave e a senha ficariam guardadas no GitHub, e quem conseguisse mudar o CI poderia assinar outro
  aplicativo com elas.

### D. Lojas da Google e da Microsoft

- Vantagens: instalação sem esses avisos e atualização automática.
- Desvantagens: contas verificadas, página em cada loja e análise de cada versão, para um produto que ainda não tem
  versão pronta para instalar.

## Decisão

Adotar a **alternativa B**:

1. **Arquivos.** Cada versão publica o APK, um ZIP com o EXE, a licença do projeto e o aviso de terceiros, e o SHA-256
   dos dois, para conferir o que foi baixado.
2. **Origem.** Os arquivos saem de um commit, no computador do mantenedor, por `scripts/package-release.sh`. O teste
   final usa esses arquivos, e são eles que vão para a página.
3. **Chave do aplicativo.** Só o mantenedor tem a chave e a senha. Ele guarda uma cópia da chave fora do computador e
   digita a senha a cada versão. As duas nunca entram no repositório, no CI nem em outro serviço, e o script não grava a
   senha.
4. **Certificado do aplicativo.** Leva só o nome do produto, porque qualquer pessoa com o APK consegue lê-lo. O script
   guarda a impressão digital dele e recusa outra chave.
5. **Programa do Windows sem assinatura.** O README diz o que o Windows mostra na primeira abertura.
6. **Código do APK sem redução.** O R8, o redutor de código do Android, fica desligado: ele altera o código que os
   testes conferem. Ligá-lo pede conferir o aplicativo de novo no aparelho.

Levar a chave para outro lugar, assinar o programa do Windows ou publicar em uma loja pede outro ADR.

## Justificativa

- Perder a chave ou deixá-la vazar não tem conserto. A alternativa B é a única que entrega o aplicativo pronto sem
  confiar a chave a um serviço.
- O ZIP cumpre as licenças sem mudar a janela, que tem design aprovado.
- Testar os mesmos arquivos que serão publicados evita uma diferença entre o que foi conferido e o que as pessoas
  baixam.

## Consequências

**Boas:**

- Quem usa instala os dois programas sem compilar nada.
- Uma versão assinada com a chave errada, ou com a versão diferente em um dos arquivos, não chega a ser montada.

**Preço:**

- Se a chave ou a senha se perder, quem usa precisa desinstalar o aplicativo, instalar outro e parear de novo. Vale o
  mesmo para quem tem hoje o aplicativo de teste.
- **Aviso do Windows:** na primeira abertura, ele diz que protegeu o computador, e a pessoa precisa escolher executar
  assim mesmo. Sem assinatura, isso se repete a cada versão.
- **Bloqueio no Windows 11:** onde o Smart App Control está ligado, um programa sem assinatura e desconhecido não abre,
  e não há como liberar um só ([Smart App Control][sac]). Nesses computadores, o Lazy Remote só abre com ele desligado.
- O firewall e o início com o Windows guardam o lugar do EXE. Quem muda o arquivo de pasta precisa autorizar e ligar a
  opção de novo.
- Quem usa não é avisado de uma versão nova.
- O APK tem cerca de 23 MB. Com o R8, teria menos de 4 MB.
- Em 2027, o aplicativo vai depender de o mantenedor se registrar no Android, com validação de identidade e uma taxa de
  US$ 25. Sem isso, cada celular precisa ligar antes a opção de instalar aplicativos não verificados
  ([perguntas e respostas][perguntas]).

**Falta confirmar:**

| O que | Situação | Como confirmar |
|---|---|---|
| Instalar o APK assinado no celular | Assinatura conferida no computador com uma chave de teste; não instalado | Teste final da versão |
| O que o Windows mostra ao abrir o EXE baixado da página | Documentado; não visto | Primeira abertura depois de baixar |
| O bloqueio do Smart App Control | Documentado; não testado, porque o computador do mantenedor tem o Windows 10 | `VAL`, quando houver onde |

Com a aceitação, o [perfil do projeto](../../governance/project-profile.md) ganha o comando, e o
[README](../../../README.md), as instruções para instalar cada arquivo.

## Referências

- [ADR-0016](ADR-0016-windows-window.md), [SPEC-010](../../specs/SPEC-010-app-settings.md) e
  [SPEC-014](../../specs/SPEC-014-windows-window.md), que deixa de fora o instalador e a atualização automática.
- [Versões no processo do projeto](../../governance/process.md#versões).
- Documentação do Android, lida em 2026-12-27: [assinatura de aplicativos][assinatura],
  [verificação de desenvolvedores][verificação] e [perguntas e respostas][perguntas].
- Documentação da Microsoft, lida em 2026-12-27: [reputação no SmartScreen][smartscreen] e [Smart App Control][sac].

[assinatura]: https://developer.android.com/studio/publish/app-signing
[verificação]: https://developer.android.com/developer-verification
[perguntas]: https://developer.android.com/developer-verification/guides/faq
[smartscreen]: https://learn.microsoft.com/en-us/windows/apps/package-and-deploy/smartscreen-reputation
[sac]: https://support.microsoft.com/en-us/windows/what-is-smart-app-control-285ea03d-fa88-4d56-882e-6698afdb7003
