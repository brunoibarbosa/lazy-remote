# Vetores de referência do protocolo

Dados de referência compartilhados entre o host Go (`host-windows/internal/protocol`) e o cliente Android Kotlin
(`android-app/protocol`), derivados da [especificação do protocolo](../../docs/specs/SPEC-001-session-protocol.md) e, no
caso da procura na rede, da
[especificação de computadores conhecidos](../../docs/specs/SPEC-012-known-computers.md#mensagens).

## Regras de uso

- Estes arquivos são **fixos**: nunca devem ser regerados a partir do código que testam
  ([estratégia de testes](../../docs/quality/test-strategy.md)).
- Qualquer mudança no formato do protocolo exige atualização prévia da especificação e revisão manual destes vetores.
- Não contêm dados pessoais nem credenciais reais.

## Arquivos

### `valid-frames.json`

Lista de quadros válidos cobrindo todos os 28 tipos de mensagem da versão 4 do protocolo. Cada item tem:

| Campo | Tipo | Descrição |
|---|---|---|
| `name` | string | Identificador único do caso de teste |
| `type` | string | Nome da mensagem (`Hello`, `PairRequest`, `VideoFrame`, etc.) |
| `hex` | string | Quadro completo em hexadecimal minúsculo (`tipo \| flags \| tamanho \| payload`) |
| `fields` | object | Valores decodificados esperados; campos de bytes (`token`, `data`) usam hexadecimal minúsculo |

As suítes de contrato em Go e Kotlin devem verificar nas duas direções:

1. Decodificar `hex` resulta exatamente em `type` + `fields`.
2. Codificar `type` + `fields` resulta exatamente nos bytes de `hex`.

### `invalid-frames.json`

Lista de quadros que não podem ser aceitos nem aplicados. Todos são erro de protocolo (`Close(protocol_error)`), exceto os
de categoria `truncated_stream`: neles a conexão acaba no meio do quadro, o que é queda e mantém o token. Cada item tem:

| Campo | Tipo | Descrição |
|---|---|---|
| `name` | string | Identificador único do caso inválido |
| `hex` | string | Sequência de bytes entregue ao leitor de quadros/mensagens |
| `error` | string | Categoria de erro esperada (`payload_too_large`, `nonzero_flags`, `unknown_type`, `malformed_frame`, `invalid_utf8`, `invalid_field_value`, `truncated_stream`) |
| `note` | string | Motivo da rejeição segundo a especificação |

### `search-messages.json`

As duas mensagens da [procura na rede](../../docs/specs/SPEC-012-known-computers.md#mensagens), um datagrama cada. O
`version` do arquivo é o da procura, e não o do protocolo da sessão. Cada item de `vectors` tem:

| Campo | Tipo | Descrição |
|---|---|---|
| `name` | string | Identificador único do caso de teste |
| `type` | string | `SearchQuestion` ou `SearchAnswer` |
| `hex` | string | Datagrama inteiro em hexadecimal minúsculo |
| `fields` | object | Valores decodificados esperados; `nonce` e `fingerprint` usam hexadecimal minúsculo |
| `read_only` | boolean | Opcional. O datagrama é lido, mas nenhum lado o escreve (enchimento diferente de zero) |

Os dois lados decodificam `hex` em `fields` e, sem `read_only`, codificam `fields` nos mesmos bytes. Cada item de
`invalid` tem `name`, `type`, `hex` e `note`, e quem lê aquele tipo o recusa.

### `key-positions.json`

As 107 teclas físicas aceitas em `KeyPosition`, na tabela da
[especificação de teclado e mouse](../../docs/specs/SPEC-007-physical-keyboard-and-mouse.md#posições-das-teclas). O
aplicativo confere por ela a conversão do número do Android, e o host, as posições que aceita. Cada item de `keys` tem:

| Campo | Tipo | Descrição |
|---|---|---|
| `key` | string | Nome da tecla, para a mensagem de erro do teste |
| `android` | número | Número que o Android informa (`getScanCode()`) |
| `position` | string | `position` da mensagem, em hexadecimal com `0x` |
