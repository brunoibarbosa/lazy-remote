---
id: SPEC-010
title: Configurações do aplicativo
status: Implemented
created: 2026-12-23
updated: 2026-12-24
related: [FR-003, FR-007, FR-009, RULE-002, ADR-0006, ADR-0013, SPEC-002, SPEC-004, SPEC-007, SPEC-008, SPEC-009]
superseded_by:
---

# SPEC-010 — Configurações do aplicativo

## Resumo

Descreve a tela `"Configurações"` do aplicativo Android: como abrir, as opções, o que cada uma muda, como as escolhas
são guardadas e as informações que ela mostra (licenças de terceiros e versão).

## Escopo

**Dentro:**

- Velocidade do cursor, tema e a chave do modo imersivo automático.
- Licenças de terceiros e versão do aplicativo.
- O que acontece com as escolhas ao fechar, atualizar ou remover o aplicativo.

**Fora:**

- O que o modo imersivo automático faz ([SPEC-008](SPEC-008-immersive-mode.md#modo-imersivo-automático)).
- Opções do programa do Windows.
- Opções diferentes para cada computador.
- Idioma do aplicativo.

## Comportamento

### Abrir e sair

- A engrenagem no topo da [tela inicial](SPEC-002-connection-pairing-and-session.md#cliente-android) abre as
  configurações. Durante a sessão, elas não são acessíveis.
- A seta do topo e o Voltar do Android voltam à tela inicial. Em `"Licenças de terceiros"`, voltam às configurações.
- Cada mudança vale na hora e é guardada em seguida, sem esperar o aplicativo fechar. Não há botão de salvar.

### Opções

| Opção | Valores | Padrão |
|---|---|---|
| `"Modo imersivo automático"` | Ligado ou desligado | Desligado |
| `"Velocidade do cursor"` | Cinco posições | `"Normal"` |
| `"Tema"` | `"Igual ao do celular"`, `"Claro"` ou `"Escuro"` | `"Igual ao do celular"` |

### Velocidade do cursor

| Posição | Multiplicador |
|---|---|
| `"Muito lenta"` | 0,5 |
| `"Lenta"` | 0,75 |
| `"Normal"` | 1 |
| `"Rápida"` | 1,5 |
| `"Muito rápida"` | 2 |

- O valor multiplica a sensibilidade da [SPEC-004](SPEC-004-touch-cursor-control.md#modo-trackpad), ao mover e ao
  arrastar, no trackpad do modo retrato e sobre o vídeo no modo Trackpad.
- Ele não muda o Toque direto, a rolagem, o zoom nem um mouse ligado ao celular
  ([SPEC-007](SPEC-007-physical-keyboard-and-mouse.md)), que apontam ou contam de outra forma.
- O controle para só nas cinco posições, e o nome da atual aparece ao lado.

### Tema

- `"Igual ao do celular"` segue o tema claro ou escuro do Android e muda junto com ele, sem reabrir o aplicativo.
- O tema vale para todas as telas fora da sessão. A sessão e o leitor de QR Code são sempre escuros.
- A tela de abertura, que o Android mostra antes de o aplicativo começar, usa o tema escolhido do Android 12 em diante.
  No 10 e no 11, ela segue o tema do celular, e pode haver uma troca de cor ao abrir.
- Tocar em `"Tema"` abre uma janela com as três opções. Escolher uma aplica na hora e fecha a janela. `"Cancelar"`, um
  toque fora dela e o Voltar do Android fecham sem mudar nada.

### Licenças de terceiros

- A tela mostra um texto só: a lista dos componentes que vão dentro do aplicativo, com nome, versão e licença, e, depois
  dela, o texto de cada licença. Um componente com termos próprios, que não são de código aberto, mostra o nome e o
  endereço dos termos.
- O conteúdo é gerado pelo mesmo comando do [aviso de terceiros](../../THIRD_PARTY_NOTICES.md), a parte do aplicativo, e
  vai dentro do aplicativo: a tela funciona sem rede. O texto oficial de cada licença de código aberto fica no
  repositório e entra também no aviso.

### Versão

Mostra a versão do aplicativo instalado.

### O que acontece com as escolhas

- Elas ficam nas preferências do aplicativo, no celular ([ADR-0013](../architecture/adr/ADR-0013-app-preferences.md)).
  Nada é enviado ao computador.
- Continuam depois de fechar o aplicativo, reiniciar o celular e atualizar o aplicativo.
- Somem ao remover o aplicativo ou limpar os dados dele, e não vão para as cópias de segurança nem para outro celular.
- `"Esquecer computador"` não mexe nelas.
- Um valor guardado que o aplicativo não reconhece conta como o padrão.

## Cenários

### Cenário 1 — Cursor mais rápido

- **Dado** a velocidade em `"Normal"` e um deslize que leva o cursor 400 pixels para a direita
- **Quando** o usuário escolhe `"Muito rápida"`, conecta e repete o deslize no trackpad
- **Então** o cursor anda 800 pixels

### Cenário 2 — Tema do celular muda

- **Dado** o tema em `"Igual ao do celular"`, com as configurações abertas
- **Quando** o Android passa do tema claro para o escuro
- **Então** a tela fica escura, na mesma posição, e continua aberta

### Cenário 3 — Licenças sem rede

- **Dado** o celular em modo avião
- **Quando** o usuário abre `"Licenças de terceiros"`
- **Então** a lista e os textos aparecem inteiros

### Cenário 4 — Valor desconhecido

- **Dado** um valor de tema guardado que esta versão do aplicativo não conhece
- **Quando** o aplicativo abre
- **Então** vale `"Igual ao do celular"`, sem erro na tela

## Critérios de aceite

| ID | Critério | Requisitos | Verificação |
|---|---|---|---|
| AC-1 | Cada opção muda na hora e continua como o usuário deixou depois de fechar o aplicativo à força e abrir de novo. | FR-009, ADR-0013 | Leitura e gravação em teste de unidade de `:client-core`, com armazenamento simulado; validação no aparelho (`VAL`) |
| AC-2 | Sem valor guardado, ou com um valor desconhecido, valem os padrões da tabela. | FR-009, ADR-0013 | Teste de unidade em `:client-core` |
| AC-3 | Cada posição da velocidade multiplica pelo valor da tabela o deslocamento de mover e de arrastar no trackpad; a soma enviada difere do esperado em menos de 1 px por eixo, e nenhum evento passa de 2048. | FR-009, FR-003 | Teste de unidade em `:client-core` |
| AC-4 | A velocidade não muda os eventos do Toque direto, da rolagem, da pinça nem do mouse ligado ao celular. | FR-009, FR-003 | Teste de unidade em `:client-core` |
| AC-5 | O tema escolhido vale em todas as telas fora da sessão; `"Igual ao do celular"` acompanha a mudança com o aplicativo aberto; a sessão e o leitor de QR Code são sempre escuros. Do Android 12 em diante, a tela de abertura usa o tema escolhido, também quando ele é diferente do tema do celular, salvo o caso-limite do celular que escurece aplicativos claros. | FR-009 | Teste de unidade da decisão em `:client-core` e validação no aparelho (`VAL`) |
| AC-6 | Os componentes, versões e licenças da tela são os mesmos da parte do aplicativo no aviso de terceiros, e toda licença listada tem o texto ou, com termos próprios, o endereço. | FR-009 | Comparação automática no comando que gera o aviso |
| AC-7 | A tela de licenças abre sem rede. | FR-009 | Validação no aparelho (`VAL`) |
| AC-8 | A versão mostrada é a do aplicativo instalado. | FR-009 | Validação no aparelho (`VAL`) |
| AC-9 | As escolhas ficam fora das cópias de segurança e da transferência do Android, e `"Esquecer computador"` não as apaga. | FR-009, ADR-0013 | Revisão das regras de cópia e teste de unidade em `:client-core` |
| AC-10 | Todo controle tem nome, estado e área de toque de 48 dp ou mais, e o controle de velocidade informa o nome da posição ao leitor de tela. | FR-009 | Validação no aparelho (`VAL`) |
| AC-11 | Nenhum teste automatizado desta especificação usa rede real ou `SendInput` real. | RULE-002 | Verificação automática em `scripts/verify.sh` e revisão |

## Casos-limite

- **Celular deitado ou letra grande:** a tela rola, e nenhuma opção fica cortada.
- **Virar o celular com a janela de tema aberta:** ela continua aberta.
- **Tema do celular mudado com `"Claro"` ou `"Escuro"` escolhido:** nada muda no aplicativo.
- **Celular que escurece aplicativos claros por conta própria**, como o HyperOS em modo escuro: com o tema `"Claro"`,
  a tela de abertura aparece escura. As telas do aplicativo seguem a escolha.
- **Aplicativo fechado logo depois de uma mudança:** ela já começou a ser guardada e vale na próxima abertura, salvo a
  falha descrita em [Erros](#erros).

## Erros

| Situação | O usuário vê | Estado |
|---|---|---|
| O Android não consegue gravar a escolha, por falta de espaço | Nada; a escolha vale até o aplicativo fechar | Na próxima abertura, vale a escolha anterior |

## Interface

- **Aprovação:** tela no tema escuro aprovada pelo mantenedor em 2026-12-23; tema claro, janela de tema e tela de
  licenças, em 2026-12-24.
- **Referência externa:** documento do OpenPencil do mantenedor, página "App Android".

### Estrutura e layout

- Seta e título no topo. Abaixo, quatro grupos: `"Teclado e mouse ligados ao celular"`, `"Toque"`, `"Aparência"` e
  `"Sobre"`.
- **Modo imersivo automático:** nome, descrição e chave.
- **Velocidade do cursor:** nome, posição atual à direita e controle deslizante embaixo, com `"Normal"` no meio.
- **Tema:** nome e escolha atual.
- **Licenças de terceiros:** abre outra tela. **Versão:** só leitura.

### Estados visíveis

| Estado | Comportamento visual e texto exibido |
|---|---|
| Normal | Os quatro grupos, com as escolhas atuais |
| Janela de tema | `"Tema"`, as três opções com a atual marcada, `"A tela da sessão é sempre escura."` e `"Cancelar"` |
| Licenças de terceiros | Título, `"O Lazy Remote usa os componentes abaixo, que mantêm as próprias licenças."`, a lista e os textos |

### Textos visíveis principais

- `"Configurações"`, `"Teclado e mouse ligados ao celular"`, `"Modo imersivo automático"` e `"Entra sozinho ao ligar um
  teclado ou um mouse. O Voltar sai do modo."`.
- `"Toque"`, `"Velocidade do cursor"`, `"Muito lenta"`, `"Lenta"`, `"Normal"`, `"Rápida"` e `"Muito rápida"`.
- `"Aparência"`, `"Tema"`, `"Igual ao do celular"`, `"Claro"`, `"Escuro"`, `"A tela da sessão é sempre escura."` e
  `"Cancelar"`.
- `"Sobre"`, `"Licenças de terceiros"` e `"Versão"`.
- Leitor de tela: `"Abrir configurações"` na engrenagem e `"Voltar"` na seta.

## Histórico

- 2026-12-23 — Todas — configurações do aplicativo em uma tela
- 2026-12-24 — Abrir e sair, Licenças de terceiros — tela inicial nova; texto oficial de cada licença no aviso
- 2026-12-24 — AC-5, Casos-limite — tela de abertura em celular que escurece aplicativos claros
