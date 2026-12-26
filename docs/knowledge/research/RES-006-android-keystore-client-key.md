---
id: RES-006
title: Chave do Android Keystore como certificado do cliente no TLS 1.3
status: In Progress
created: 2026-12-24
updated: 2026-12-26
related: [FR-010, FR-011, ADR-0004, ADR-0014, ADR-0015, SPEC-011, SPEC-012]
---

# RES-006 — Chave do Android Keystore como certificado do cliente no TLS 1.3

## Pergunta

O celular consegue provar ao computador que é o mesmo da vez anterior com uma chave que não sai dele, usando só o TLS
1.3 e as bibliotecas padrão do Go e do Android? E consegue escolher qual chave mostrar depois de ver qual computador
respondeu?

## Contexto

[FR-010](../../product/requirements.md) pede que um celular já pareado possa entrar sem PIN, quando o computador
permite. O host usa `crypto/tls`, e o aplicativo, `SSLSocket`, com TLS 1.3 nos dois lados
([ADR-0004](../../architecture/adr/ADR-0004-pairing-and-session-security.md)). Antes da
[ADR-0014](../../architecture/adr/ADR-0014-authorized-phones.md), só o host apresentava certificado.

A segunda pergunta vem da [ADR-0015](../../architecture/adr/ADR-0015-computer-identity-and-search.md): o celular tem uma
chave para cada computador e, com um endereço digitado ou lido por QR Code, só sabe qual computador respondeu pelo
certificado dele. A chave de um computador não pode chegar a outro.

## Método

1. Leitura da documentação oficial do Android, do Go e da RFC 8446.
2. Teste em Go, **fora do repositório**, com as opções de TLS do host, uma conexão local e um cliente também em Go no
   lugar do celular.
3. Experimento no celular do mantenedor, em 2026-12-24: Redmi Note 11 (`2201117TL`), Android 13 com HyperOS. Um
   aplicativo de teste próprio conectou, pelo cabo USB, a um servidor de teste em Go com as opções de TLS do host.
4. Leitura, em 2026-12-26, do código de TLS do Android 13 (BoringSSL e Conscrypt), sem executar.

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
| E2 | Repetir depois de fechar o aplicativo à força e de reiniciar o celular | A chave é a mesma nos dois casos |
| E3 | Medir sete conexões com a chave e sete sem ela, duas vezes | Mediana sem a chave: 22,8 e 28,9 ms. Com a chave: 63,3 e 49,1 ms. São 20 a 40 ms a mais |
| E3 | Medir a criação da chave e uma assinatura de teste | Criar: 270 ms, uma vez. Assinar: mediana de 25 e 40 ms, com um caso de 202 ms |
| E4 | Apagar a chave e, com a referência antiga, assinar e conectar | A assinatura falha com `KeyPermanentlyInvalidatedException`, e a conexão, com `SSLHandshakeException`. Conectar sem a chave logo depois funciona |

O certificado que o Android cria tem o nome `CN=Fake` e validade de 1970 a 2048.

### Quando o Android pede a chave do celular (observado em 2026-12-26, no código do Android 13)

No TLS 1.3, o Android faz, nesta ordem:

1. recebe o certificado do computador e pergunta ao aplicativo se o aceita (`X509TrustManager`,
   [conferência do certificado]);
2. confere a assinatura que prova que o computador tem a chave desse certificado, e o fim da mensagem dele
   ([conferência do computador]);
3. só então pede ao aplicativo o nome da chave do celular (`X509KeyManager.chooseClientAlias`) e a usa
   ([pedido da chave], [chamada ao aplicativo], [escolha da chave]).

Sem nome nenhum na resposta, a conexão termina de ser aberta sem certificado do celular ([resposta sem chave]).

**Deduzido:** o aplicativo pode escolher a chave pelo certificado que acabou de aceitar na mesma conexão. Um aparelho
que copie o certificado de um computador, sem ter a chave dele, para no passo 2 e não recebe a chave do celular.

### Experimento a fazer

| # | Roteiro | Sucesso |
|---|---|---|
| E5 | Um aplicativo de teste conecta, ao mesmo tempo, a dois servidores com certificados diferentes, cada um com uma chave própria no celular, e escolhe a chave pelo certificado aceito naquela conexão. Um terceiro servidor apresenta um certificado copiado, sem a chave dele. Repetir respondendo sem chave nenhuma | O Android pede a chave só depois de o servidor provar o certificado. Cada servidor recebe só a chave dele, e o do certificado copiado, nenhuma. Sem chave, a conexão abre e pode ser fechada sem mandar nada |

Se o E5 falhar, o aplicativo abre uma conexão sem chave para ver o certificado, a fecha e abre outra com a chave certa.
Custa mais uma abertura, de 20 a 30 ms pelo cabo (E3).

## Conclusões

1. O caminho funciona dos dois lados: a chave é opcional, chega ao host, e uma cópia do certificado não entra.
2. A retomada de sessões precisa ficar desligada, para a chave ser provada em cada conexão.
3. O custo, de 20 a 40 ms por conexão, não é percebido por quem conecta.
4. Uma chave inutilizada derruba a conexão com um erro que não diz o motivo. Uma assinatura de teste, feita antes,
   mostra o problema e permite conectar com o PIN.
5. Pelo código, o celular pode escolher a chave depois de o computador provar quem é. O produto só usa isso depois do
   E5.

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

[conferência do computador]: https://android.googlesource.com/platform/external/boringssl/+/refs/tags/android-13.0.0_r1/src/ssl/tls13_client.cc#710
[conferência do certificado]: https://android.googlesource.com/platform/external/conscrypt/+/refs/tags/android-13.0.0_r1/common/src/main/java/org/conscrypt/ConscryptEngine.java#1642
[escolha da chave]: https://android.googlesource.com/platform/external/conscrypt/+/refs/tags/android-13.0.0_r1/common/src/main/java/org/conscrypt/ConscryptEngineSocket.java#601
[pedido da chave]: https://android.googlesource.com/platform/external/boringssl/+/refs/tags/android-13.0.0_r1/src/ssl/tls13_client.cc#829
[chamada ao aplicativo]: https://android.googlesource.com/platform/external/conscrypt/+/refs/tags/android-13.0.0_r1/common/src/jni/main/cpp/conscrypt/native_crypto.cc#6725
[resposta sem chave]: https://android.googlesource.com/platform/external/conscrypt/+/refs/tags/android-13.0.0_r1/common/src/main/java/org/conscrypt/NativeSsl.java#233
