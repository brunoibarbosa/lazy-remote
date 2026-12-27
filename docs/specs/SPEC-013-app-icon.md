---
id: SPEC-013
title: Ícone do aplicativo
status: Implemented
created: 2026-12-27
updated: 2026-12-27
related: [FR-012, SPEC-010]
superseded_by:
---

# SPEC-013 — Ícone do aplicativo

## Resumo

Descreve o ícone do aplicativo Android: o desenho, as camadas que o Android combina, as cores e onde ele aparece.

## Escopo

**Dentro:**

- O ícone na tela inicial, na lista de aplicativos e nos outros lugares em que o Android mostra o ícone do aplicativo.
- O desenho em uma cor só, para os ícones temáticos do Android 13 em diante.
- O ícone na tela de abertura, do Android 12 em diante.

**Fora:**

- Ícone do programa do Windows.
- Escolher outro ícone dentro do aplicativo.
- As cores da tela de abertura ([SPEC-010](SPEC-010-app-settings.md#tema)).

## Comportamento

### Desenho

Um cursor de mouse deitado em uma poltrona vista de lado: o computador controlado sem se levantar. A poltrona tem o
encosto inclinado, o assento e dois pés. O cursor se apoia nela, com uma folga que separa os dois.

### Camadas e cores

O ícone é adaptativo: o Android junta as camadas e recorta o resultado na forma que o aparelho usa.

| Camada | Conteúdo | Cores |
|---|---|---|
| Fundo | Cor única | `#242A2E` |
| Frente | Poltrona e cursor | `#5FD3B2` na poltrona e `#E9EDEF` no cursor |
| Uma cor | O mesmo desenho da frente | A que o Android escolher |

- Cada camada tem 108 × 108 dp, e o Android mostra os 72 dp do meio. O desenho fica inteiro no círculo central de 66 dp,
  dentro da área que nenhum recorte alcança
  ([documentação do Android](https://developer.android.com/develop/ui/views/launch/icon_design_adaptive)).
- Entre o cursor e a poltrona há 3 dp ou mais, para os dois continuarem separados em uma cor só e em tamanho pequeno.
- As cores são as mesmas com o celular no tema claro ou no escuro, e com qualquer
  [tema](SPEC-010-app-settings.md#tema) escolhido no aplicativo.
- As camadas não têm sombra, borda nem recorte próprios.

### Onde aparece

- **Tela inicial, lista de aplicativos e aplicativos recentes:** o ícone recortado na forma do aparelho, com o nome
  `"Lazy Remote"` onde o Android mostra nomes.
- **Ícones temáticos:** do Android 13 em diante, com a opção ligada no celular, o desenho aparece em uma cor só,
  escolhida pelo Android. Isso depende também do programa de tela inicial do aparelho.
- **Tela de abertura:** do Android 12 em diante, o ícone aparece no meio da tela enquanto o aplicativo começa. O Android
  só mostra o fundo do ícone quando ele contrasta com a cor da tela
  ([documentação do Android](https://developer.android.com/develop/ui/views/launch/splash-screen)): no tema escuro, em
  que as duas cores são parecidas, pode aparecer só o desenho. No 10 e no 11, a abertura mostra só a cor da tela.

## Cenários

### Cenário 1 — Achar o aplicativo

- **Dado** o aplicativo instalado em um aparelho que recorta os ícones em círculo
- **Quando** o usuário abre a lista de aplicativos
- **Então** vê a poltrona e o cursor inteiros sobre o fundo escuro, com o nome `"Lazy Remote"`

### Cenário 2 — Ícones temáticos

- **Dado** um aparelho com Android 13 e os ícones temáticos ligados
- **Quando** o usuário olha a tela inicial
- **Então** a poltrona e o cursor aparecem na mesma cor, ainda separados um do outro

### Cenário 3 — Abrir o aplicativo

- **Dado** um aparelho com Android 12 ou mais novo e o aplicativo fechado por completo
- **Quando** o usuário abre o aplicativo
- **Então** a tela de abertura mostra o desenho inteiro no meio, com ou sem o fundo do ícone

## Critérios de aceite

| ID | Critério | Requisitos | Verificação |
|---|---|---|---|
| AC-1 | O aplicativo tem um ícone adaptativo com fundo, frente e camada de uma cor, e o desenho dessa camada é o mesmo da frente. | FR-012 | Teste em `:app`; o lint recusa o aplicativo sem ícone |
| AC-2 | O desenho fica inteiro no círculo central de 66 dp. | FR-012 | Teste em `:app`, que desenha a camada |
| AC-3 | As cores são as da tabela com o celular no tema claro e no escuro. | FR-012 | Teste em `:app`, que desenha a camada |
| AC-4 | O cursor e a poltrona ficam a 3 dp ou mais um do outro. | FR-012 | Teste em `:app`, que desenha a camada |
| AC-5 | Na tela inicial, na lista de aplicativos e na tela de abertura de um aparelho, o ícone é o do design aprovado, com o desenho inteiro. | FR-012 | Validação no aparelho (`VAL`) |

## Casos-limite

- **Papel de parede escuro:** o fundo do ícone quase se confunde com ele, e a poltrona e o cursor continuam visíveis.
- **Aparelho sem ícones temáticos, ou com a opção desligada:** aparece o ícone colorido.
- **Aparelho que deixa trocar a forma dos ícones:** muda só o recorte.

## Erros

Nenhum: o ícone vai dentro do aplicativo, e quem o mostra é o Android.

## Interface

- **Aprovação:** versão com pés, aprovada pelo mantenedor em 2026-12-27.
- **Referência externa:** documento do OpenPencil do mantenedor só para o ícone, páginas "Ícone" (versão "A · Com pés")
  e "Camadas". No desenho da tela de abertura, o fundo do ícone aparece também no tema escuro; no aparelho, quem decide
  é o Android ([Onde aparece](#onde-aparece)).

### Estrutura e layout

- O encosto desce do alto, à esquerda, até o assento, que segue na horizontal para a direita. Embaixo dele, dois pés
  curtos, abertos para fora.
- O cursor fica à direita do encosto, acima do assento, com a ponta para o alto e o lado reto paralelo ao encosto.
- Todas as pontas são arredondadas.

### Estados visíveis

| Estado | Comportamento visual e texto exibido |
|---|---|
| Colorido | Poltrona verde e cursor claro sobre o fundo escuro, no recorte do aparelho |
| Uma cor, celular no tema claro | Desenho escuro sobre fundo claro, nas cores escolhidas pelo Android |
| Uma cor, celular no tema escuro | Desenho claro sobre fundo escuro, nas cores escolhidas pelo Android |
| Tela de abertura no tema claro | Ícone com o fundo, sobre a cor clara da tela |
| Tela de abertura no tema escuro | Desenho sobre a cor escura da tela, com ou sem o fundo do ícone |

### Textos visíveis principais

- `"Lazy Remote"`, o nome do aplicativo, onde o Android o mostra junto do ícone.

## Histórico

- 2026-12-27 — Especificação nova — o aplicativo passa a ter um ícone próprio
