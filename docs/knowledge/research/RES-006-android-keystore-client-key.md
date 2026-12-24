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
3. Experimento no celular do mantenedor, em 2026-12-24: Redmi Note 11 (`2201117TL`), Android 13 com HyperOS. Um
   aplicativo de teste próprio conectou, pelo cabo USB, a um servidor de teste em Go com as opções de TLS do host.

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

### Android com o servidor em Go (confirmado em 2026-12-24, só nesse celular)

Chave de curva elíptica P-256, com `DIGEST_NONE` e SHA-256, sem pedir senha nem digital para o uso.

| # | O que foi feito | Resultado |
|---|---|---|
| E1 | Criar a chave no Android Keystore e apresentá-la com `SSLSocket` | Funciona em TLS 1.3. A chave fica no TEE e não sai dele, e o servidor recebe a mesma chave pública |
| E2 | Repetir depois de fechar o aplicativo à força | A chave é a mesma. Reiniciar o celular: **ainda não feito** |
| E3 | Medir sete conexões com a chave e sete sem ela, duas vezes | Mediana sem a chave: 22,8 e 28,9 ms. Com a chave: 63,3 e 49,1 ms. São 20 a 40 ms a mais |
| E3 | Medir a criação da chave e uma assinatura de teste | Criar: 270 ms, uma vez. Assinar: mediana de 25 e 40 ms, com um caso de 202 ms |
| E4 | Apagar a chave e, com a referência antiga, assinar e conectar | A assinatura falha com `KeyPermanentlyInvalidatedException`, e a conexão, com `SSLHandshakeException`. Conectar sem a chave logo depois funciona |

O certificado que o Android cria tem o nome `CN=Fake` e validade de 1970 a 2048.

## Conclusões

1. O caminho funciona dos dois lados: a chave é opcional, chega ao host, e uma cópia do certificado não entra.
2. A retomada de sessões precisa ficar desligada, para a chave ser provada em cada conexão.
3. O custo, de 20 a 40 ms por conexão, não é percebido por quem conecta.
4. Uma chave inutilizada derruba a conexão com um erro que não diz o motivo. Uma assinatura de teste, feita antes,
   mostra o problema e permite conectar com o PIN.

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
