---
id: RES-006
title: Chave do Android Keystore como certificado do cliente no TLS 1.3
status: In Progress
created: 2026-12-24
updated: 2026-12-24
related: [FR-010, ADR-0004, ADR-0014, SPEC-011]
---

# RES-006 — Chave do Android Keystore como certificado do cliente no TLS 1.3

## Pergunta

O celular consegue provar ao computador que é o mesmo da vez anterior com uma chave que não sai dele, usando só o TLS
1.3 e as bibliotecas padrão do Go e do Android?

## Contexto

[FR-010](../../product/requirements.md) pede que um celular já pareado possa entrar sem PIN, quando o computador
permite. O host usa `crypto/tls`, e o aplicativo, `SSLSocket`, com TLS 1.3 nos dois lados
([ADR-0004](../../architecture/adr/ADR-0004-pairing-and-session-security.md)). Hoje só o host apresenta certificado.

## Método

1. Leitura da documentação oficial do Android, do Go e da RFC 8446.
2. Teste em Go, **fora do repositório**, com as opções de TLS do host, uma conexão local e um cliente também em Go no
   lugar do celular.
3. Experimento no aparelho com um aplicativo de teste próprio, que fala só com o computador, pelo cabo USB: **ainda não
   feito**.

## Resultados

### Android (documentado)

- Uma chave do Android Keystore não pode ser exportada e nunca entra no processo do aplicativo. Só o aplicativo que a
  guardou a usa. Com o Android comprometido, um atacante pode usar a chave naquele celular, mas não levá-la para outro.
- A documentação prevê o uso em autenticação TLS e avisa que a chave costuma precisar aceitar assinatura sem resumo
  (`KeyProperties.DIGEST_NONE`).
- O sistema cria, junto com a chave, um certificado autoassinado, com nome e validade padrão que o aplicativo pode
  mudar. O computador não pode se guiar por eles, só pela chave pública.
- As páginas lidas não dizem se a chave some ao desinstalar o aplicativo nem se vai para uma cópia de segurança.

### TLS e Go (documentado)

- No TLS 1.3, quem apresenta um certificado assina a conexão com a chave dele, e o outro lado é obrigado a conferir a
  assinatura.
- `tls.RequestClientCert` pede o certificado do cliente sem exigi-lo. `SessionTicketsDisabled` desliga a retomada de
  sessões.

### Teste em Go (observado em 2026-12-24, no computador do mantenedor)

| Situação | Resultado |
|---|---|
| Cliente com certificado | O host lê a chave pública dele |
| Cliente sem certificado | A conexão é aceita, sem chave |
| Certificado copiado, sem a chave dele | O host recusa a conexão |
| Segunda conexão, com a retomada ligada | A sessão é retomada, sem prova nova |
| Segunda conexão, com a retomada desligada | A prova é feita de novo |

## Conclusões

1. Pelo lado do computador, o caminho funciona: a chave é opcional, chega ao host e uma cópia do certificado não entra.
2. A retomada de sessões precisa ficar desligada, para a chave ser provada em cada conexão.
3. Pelo lado do Android, o uso é previsto na documentação, mas **não está confirmado**. O código só começa depois do
   experimento.

## Experimento no aparelho

| # | O que fazer | O que confirma |
|---|---|---|
| E1 | Criar a chave no Android Keystore e apresentá-la com `SSLSocket` em TLS 1.3 | Que o Android usa essa chave no TLS e que o computador recebe a mesma chave pública |
| E2 | Repetir depois de fechar o aplicativo à força e de reiniciar o celular | Que a chave continua a mesma |
| E3 | Medir sete conexões com a chave e sete sem ela, a criação da chave e uma assinatura de teste | O tempo a mais em cada conexão e na primeira |
| E4 | Apagar a chave e, com a referência antiga, assinar um texto de teste e conectar | Que a chave inutilizada derruba a conexão durante o TLS e que a assinatura de teste mostra isso antes |

## Evidências

- Saída do teste em Go (`go1.27.5`):

```text
copied certificate: tls: invalid signature by the client certificate: ECDSA verification failure
tickets off=false: second connection resumed=true, certificate=true, same key=true
tickets off=true: second connection resumed=false, certificate=true, same key=true
```

- Android: [Android Keystore](https://developer.android.com/privacy-and-security/keystore) e
  [`KeyGenParameterSpec.Builder`](https://developer.android.com/reference/android/security/keystore/KeyGenParameterSpec.Builder).
- Go: [`crypto/tls`](https://pkg.go.dev/crypto/tls).
- [RFC 8446](https://datatracker.ietf.org/doc/html/rfc8446#section-4.4.3), seção 4.4.3. Ela foi substituída pela
  RFC 9846, que não foi lida.
- [ADR-0014](../../architecture/adr/ADR-0014-authorized-phones.md), que usa este resultado.
