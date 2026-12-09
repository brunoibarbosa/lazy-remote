---
id: ADR-0003
title: Protocolo de eventos de entrada e injeção no Windows
status: Proposed
created: 2026-12-09
updated: 2026-12-09
related: [FR-003, FR-004, FR-005, NFR-001, RULE-001, RULE-002, ADR-0001, ADR-0002, ADR-0005, ADR-0006]
superseded_by:
---

# ADR-0003 — Protocolo de eventos de entrada e injeção no Windows

## Contexto

[FR-003](../../product/requirements/FR-003-touch-cursor-control.md) define dois modos de controle (Trackpad e Toque
Direto), cliques esquerdo, direito e duplo, arrastar, rolagem e precisão de 5 px em 1920×1080.
[FR-004](../../product/requirements/FR-004-virtual-keyboard-and-special-keys.md) exige texto sem perda, modificadores
(Ctrl, Alt, Shift, Win), Esc, Tab, Backspace, Enter, Del, setas e F1–F12, com 100% dos comandos confirmados.
[NFR-001](../../product/requirements/NFR-001-interactivity-latency-and-responsiveness.md) limita a latência de entrada
a 50 ms e mede perda como eventos não confirmados pelo host.

A entrada executa ações reais no Windows do usuário ([perfil do projeto](../../governance/project-profile.md)):
cliques e atalhos podem fechar janelas ou apagar arquivos. Por isso, o protocolo precisa evitar ações não
intencionais (teclas presas, repetição de eventos após queda) e permitir testes sem `SendInput` real
([RULE-002](../../product/rules/RULE-002-test-input-isolation.md)).

Fatos documentados (não confirmados neste projeto):

- `SendInput` aceita movimento relativo (sujeito à aceleração do ponteiro do Windows) e absoluto normalizado em
  0–65535, opcionalmente sobre o desktop virtual (`MOUSEEVENTF_VIRTUALDESK`).
- `KEYEVENTF_UNICODE` injeta caracteres UTF-16 independentemente do layout de teclado; teclas como setas e Del exigem
  `KEYEVENTF_EXTENDEDKEY`.
- A injeção não alcança janelas de processos com integridade mais alta (UIPI) e não pode gerar a sequência de
  atenção segura (Ctrl+Alt+Del).

## Problema

Em que nível de abstração os gestos e o teclado viajam do cliente ao host, e como o host os converte em `SendInput`
com precisão, sem perda e sem ações não intencionais?

## Alternativas consideradas

### A. Gestos de alto nível enviados ao host

O cliente envia "toque", "toque duplo", "pinça", e o host interpreta.

- Vantagens: cliente fino.
- Desvantagens: a interpretação de gestos depende de tempo e de coordenadas do toque, que são do cliente; latência
  maior para reconhecer gestos no host; mistura regras de interface com injeção.

### B. Eventos de baixo nível de mouse e teclado, gestos interpretados no cliente

O cliente reconhece gestos e envia movimento, botão, rolagem, tecla e texto; o host só aplica.

- Vantagens: o host fica simples e testável (uma tradução direta de evento para `SendInput`); a interpretação de
  gestos, que depende de toque, tempo e zoom, fica onde esses dados existem; o protocolo é o mesmo para os dois modos.
- Desvantagens: regras de gesto (por exemplo, 300 ms do duplo toque) ficam no cliente e precisam de testes lá.

### C. Repassar códigos de tecla do Android (keycodes) ao host

- Desvantagens: o mapeamento de keycode Android para tecla Windows depende de layout e do teclado virtual; texto
  digitado por IME (sugestões, acentos) não vira keycodes de forma confiável. Descartada para texto.

## Decisão

Adotar a **alternativa B**, com as regras abaixo. Tipos e campos exatos ficam na SPEC de protocolo.

1. **Eventos:**
   - `MouseMoveRelative(dx, dy)` — modo Trackpad;
   - `MouseMoveAbsolute(x, y)` — modo Toque Direto, em pixels do **quadro de vídeo** em exibição, com a identificação
     da configuração do fluxo a que se referem ([ADR-0002](ADR-0002-video-pipeline.md));
   - `MouseButton(botão, pressionado|solto)` — esquerdo, direito, meio;
   - `MouseWheel(eixo, delta)` — vertical e horizontal;
   - `Key(tecla, pressionada|solta)` — conjunto fechado de teclas do protocolo (modificadores, especiais, F1–F12,
     letras e números para atalhos), mapeado no host para códigos virtuais do Windows, com a marca de tecla estendida
     quando aplicável;
   - `Text(texto)` — texto Unicode digitado, injetado com `KEYEVENTF_UNICODE`;
   - `ReleaseAll` — solta todas as teclas e botões pressionados.
2. **Clique e duplo clique** são sequências de `MouseButton`; o duplo clique respeita o tempo de duplo clique do
   Windows porque os quatro eventos são enviados em sequência imediata.
3. **Trackpad sem aceleração do Windows:** o host converte o movimento relativo em absoluto (posição atual do cursor
   + delta, limitada ao desktop virtual) antes de chamar `SendInput`. A curva de aceleração do trackpad é do cliente.
   Assim o mesmo gesto produz o mesmo deslocamento, independente da opção "Aumentar precisão do ponteiro".
4. **Toque Direto com precisão:** o cliente converte o toque em pixel do quadro considerando zoom, deslocamento e
   barras laterais; o host converte pixel do quadro → pixel do desktop capturado (escala da ADR-0002) → coordenada
   normalizada 0–65535 do desktop virtual. Em 1920×1080 a normalização tem resolução abaixo de 1 px, então o erro
   de 5 px fica restrito à conversão do toque no cliente, que é testável por unidade. O host é DPI-aware por
   monitor (ADR-0002).
5. **Sequência e confirmação:** todo evento tem número de sequência crescente; o host confirma cumulativamente o
   último aplicado ([ADR-0001](ADR-0001-transport-and-session-protocol.md)). Movimentos consecutivos podem ser
   agrupados pelo cliente antes do envio; botões, rolagem, teclas e texto nunca são agrupados nem descartados.
6. **Aplicação serializada:** um único executor no host aplica os eventos na ordem recebida.
7. **Sem repetição após queda:** eventos não confirmados quando a conexão cai **não são reenviados** na reconexão.
   Eles são registrados pelo cliente como não confirmados. Reaplicar entrada antiga sobre uma tela que pode ter
   mudado arrisca ações não intencionais.
8. **Teclas e botões presos:** o host mantém o conjunto de teclas e botões pressionados pela sessão e os solta
   quando a conexão cai, quando a sessão é encerrada ou revogada
   ([FR-005](../../product/requirements/FR-005-session-termination.md),
   [RULE-001](../../product/rules/RULE-001-local-authentication-and-revocation.md)), e ao receber `ReleaseAll`.
   Após encerramento ou revogação, nenhum evento é aplicado.
9. **Validação:** o host rejeita evento com tecla fora do conjunto, coordenada fora do quadro, delta acima do limite
   da SPEC ou texto acima do tamanho máximo, sem aplicá-lo, e responde com erro de protocolo.
10. **Porta de injeção:** a aplicação usa a interface `Injector` ([ADR-0005](ADR-0005-host-boundaries-and-packages.md));
    só a implementação real chama `SendInput`, e ela nunca é usada em teste automatizado.

## Justificativa

- Eventos de baixo nível mantêm o host como um tradutor direto e verificável, e deixam no cliente as regras de gesto
  que dependem de dados que só ele tem.
- Texto via Unicode é independente do layout de teclado do host e funciona com IME; teclas especiais e atalhos
  precisam de códigos virtuais, por isso as duas formas convivem.
- Converter relativo em absoluto no host evita a aceleração do Windows, que tornaria o trackpad imprevisível.
- Não repetir eventos após queda e soltar teclas presas protegem o domínio do usuário, prioridade do
  [princípio 13](../../governance/principles.md).

## Consequências

- O cliente concentra o reconhecimento de gestos e a conversão de coordenadas; ambos são lógica pura, testável em
  JVM ([ADR-0006](ADR-0006-android-client-architecture.md)).
- O host tem uma tabela de mapeamento tecla do protocolo → código virtual do Windows, coberta por testes de unidade
  com um `Injector` simulado que registra as entradas geradas.
- Limitações conhecidas e documentadas, a registrar na SPEC e exibir ao usuário quando aplicável: janelas
  elevadas (UIPI) não recebem entrada se o host não estiver elevado; Ctrl+Alt+Del não pode ser enviado; a área de
  trabalho segura não recebe entrada.
- Atalhos que o Windows reserva (por exemplo, combinações com Win) podem não chegar ao destino; o comportamento real
  não foi observado neste projeto.
- **Pendente de confirmação**, por validação manual registrada (`VAL`) liberada pelo gate de operação irreversível,
  porque envolve entrada real: movimento absoluto com `MOUSEEVENTF_VIRTUALDESK` sob DPI por monitor; `KEYEVENTF_UNICODE`
  nos aplicativos usados pelo mantenedor; teclas estendidas; soltura de teclas presas após queda; medição de 5 px.
- A taxa de agrupamento de movimentos e os limites de validação ficam na SPEC.

## Referências

- [FR-003](../../product/requirements/FR-003-touch-cursor-control.md), [FR-004](../../product/requirements/FR-004-virtual-keyboard-and-special-keys.md),
  [FR-005](../../product/requirements/FR-005-session-termination.md), [NFR-001](../../product/requirements/NFR-001-interactivity-latency-and-responsiveness.md),
  [RULE-001](../../product/rules/RULE-001-local-authentication-and-revocation.md), [RULE-002](../../product/rules/RULE-002-test-input-isolation.md).
- [ADR-0001](ADR-0001-transport-and-session-protocol.md), [ADR-0002](ADR-0002-video-pipeline.md),
  [ADR-0005](ADR-0005-host-boundaries-and-packages.md), [ADR-0006](ADR-0006-android-client-architecture.md).
- Documentação Microsoft: `SendInput`, `MOUSEINPUT`, `KEYBDINPUT`, UIPI (documentado).
