# Regras de negócio

<!-- Documento vivo, sem cabeçalho YAML. Consolida as invariantes e regras de negócio (RULE) do produto sem status manual por item: o histórico fica no Git. -->

## Como registrar

- Use identificadores sequenciais estáveis (`RULE-001`) e nunca reaproveite um número removido.
- Descreva o que sempre ou nunca deve acontecer no produto, o motivo, como aplicar e eventuais exceções.
- Formato aceito para validação automática: linha de tabela começando com `| RULE-001 |` ou subseção `### RULE-001 — Título`.

## Regras

### RULE-001 — Autenticação local obrigatória e revogação imediata

#### Regra

O produto deve exigir autenticação local no momento do pareamento entre o cliente e o hospedeiro, e o usuário do computador Windows deve poder revogar/interromper a sessão remota imediatamente através de ação local no hospedeiro.

#### Motivo

Protege o usuário contra acesso não autorizado ao computador e garante controle total pelo proprietário do host. Como o produto é para uso doméstico/pessoal, a segurança depende da autenticação local.

#### Como aplicar

- O pareamento só é concluído quando o cliente informa o PIN numérico de 6 dígitos gerado e exibido pelo hospedeiro.
- Quem decide se um celular já pareado precisa de um novo PIN em cada sessão é o computador acessado, e o aplicativo
  segue a escolha ([FR-010](requirements.md)). O usuário do computador pode remover na hora um celular dispensado do
  PIN: a sessão dele termina, e a próxima exige um PIN.
- Ao revogar/encerrar, o hospedeiro interrompe imediatamente a aceitação de novos comandos/transmissão.
- O hospedeiro envia aviso de encerramento quando o canal ainda permitir, e fecha a conexão.
- O cliente exibe estado de sessão encerrada ao receber o aviso ou detectar a queda do canal.
- A capacidade de encerramento (FR-005) permite ao usuário do hospedeiro enviar um comando local para revogar a sessão; a revogação é imediata, sem confirmação adicional além da ação do usuário no host.

### RULE-002 — Isolamento de entrada real em testes

#### Regra

Testes automatizados nunca injetam entrada real (mouse, teclado, toque) na sessão interativa do usuário, nem se
comunicam com ambiente real, dados reais ou serviços de produção.

#### Motivo

Protege quem está usando o computador contra cliques, digitação e perda de dados inesperados, e mantém os testes
repetíveis e determinísticos. Detalha a política já fixada em `docs/governance/safety.md` (seção Testes) e em
`docs/quality/test-strategy.md`.

#### Como aplicar

- Testes de unidade, contrato e integração usam dados de referência, mocks, gravações e estados em memória.
- Testes de interface abrem fora da área visível e sem tomar foco; cliques e capturas são feitos pelo próprio
  aplicativo e o cursor do usuário nunca é movido.
- Nos testes automatizados, a entrada é simulada no limite do aplicativo, nunca no sistema operacional.
- Testes que gravam dados usam pasta temporária e limpam o que criaram, inclusive quando falham.
- Entrada real só acontece em validação manual registrada (`VAL`), liberada pelo gate de operação irreversível.
