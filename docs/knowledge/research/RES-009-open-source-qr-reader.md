---
id: RES-009
title: Leitor de QR Code de código aberto para o app
status: Done
created: 2026-12-26
updated: 2026-12-30
related: [FR-001, SPEC-002, ADR-0006, VAL-005]
---

# RES-009 — Leitor de QR Code de código aberto para o app

## Pergunta

Qual biblioteca de código aberto lê o QR Code do nosso terminal com CameraX, sem rede, com licença compatível e
manutenção aceitável?

## Contexto

O app lê o endereço pelo QR Code ([FR-001](../../product/requirements.md),
[SPEC-002](../../specs/SPEC-002-connection-pairing-and-session.md)) com CameraX e o ML Kit
(`com.google.mlkit:barcode-scanning:17.3.0`). A
[ADR-0006](../../architecture/adr/ADR-0006-android-client-architecture.md) deixa a escolha da biblioteca para a
especificação ou o plano. O mantenedor aprovou a troca em 2026-12-25, por dois motivos:

- os componentes do Google têm [termos próprios][termos];
- no registro do celular, logo depois de uma leitura, o app fez um pedido a
  `https://firebaselogging.googleapis.com/v0cc/log/batch` (`TransportRuntime.CctTransportBackend`, resposta 200).
  Esse fato foi informado no pedido desta pesquisa.

O host desenha o código preto sobre branco, com meios blocos e correção Medium. Hoje põe um endereço; a revisão da
SPEC-002 em andamento põe até três (`192.168.0.10/10.0.0.5:47321`). O app usa `minSdk` 29, `compileSdk` 35,
AGP 8.7.3, Kotlin 2.1.0 e CameraX 1.4.1.

## Método

Feito em 2026-12-26. Os passos 1 a 4, sem celular, `adb` nem Gradle, e sem instalar nada.

1. Páginas oficiais, POMs, código-fonte e bases de falhas (OSV, avisos do GitHub e NVD).
2. Artefatos do Maven Central e do PyPI baixados para fora do repositório e conferidos ([somas](#evidências)).
3. [Teste de leitura no computador](#teste-no-computador), fora do repositório, com JDK 25 (sem o 17) e Python 3.13.
4. Artefatos do ML Kit no cache do Gradle e APK de depuração de 2026-12-24.
5. Com o leitor já trocado, os experimentos E1 a E5 e E7 [no aparelho](#no-aparelho-com-a-primeira-versão-2026-12-26).
6. Como E4 e E5 falharam, uma [segunda medida no aparelho](#no-aparelho-com-a-luz-e-o-desenho-corrigidos-2026-12-26),
   para achar a causa e conferir a correção.

## Resultados

### Candidatas

| | ZXing `core` | `zxing-android-embedded` | `zxing-cpp`, pacote Android | BoofCV |
|---|---|---|---|---|
| Licença | Apache-2.0 | Apache-2.0 | Apache-2.0 | Apache-2.0, mas traz `trove4j` (LGPL 2.1) |
| Última versão | 3.6.0, 2026-12-19 | 4.3.0, 2021-10-25 | 3.2.2, 2026-12-10 | 1.6.0, 2026-10-23 |
| Manutenção | Modo de manutenção, declarado | Sem versão desde 2021; 126 itens abertos | Ativa | Ativa |
| Dependências | Nenhuma | `zxing:core` 3.4.1 | `camera-core` e `kotlin-stdlib` | 15 outras |
| Tamanho no Maven Central | 630 KB (JAR) | 152 KB (AAR), mais o `core` | 2,71 MB (2.3.0); 1,95 MB (3.2.2) | 10,9 MB (16 JARs) |
| `minSdk` | Java 8, não declara | 19; na prática, 24 | 21 | Não conferido |
| Código nativo | Não | Não | Sim, quatro arquiteturas | Biblioteca Java; JARs não abertos |
| Rede | Não usa | Não usa | Não usa | Não conferido |
| Falhas publicadas | Nenhuma achada | Nenhuma achada | Nenhuma CVE; ver adiante | CVE-2023-39010, fora do leitor de QR |
| Links | [GitHub](https://github.com/zxing/zxing), [Maven](https://repo1.maven.org/maven2/com/google/zxing/core/3.6.0/) | [GitHub](https://github.com/journeyapps/zxing-android-embedded), [Maven](https://repo1.maven.org/maven2/com/journeyapps/zxing-android-embedded/4.3.0/) | [GitHub](https://github.com/zxing-cpp/zxing-cpp), [Maven](https://repo1.maven.org/maven2/io/github/zxing-cpp/android/) | [GitHub](https://github.com/lessthanoptimal/BoofCV), [Maven](https://repo1.maven.org/maven2/org/boofcv/boofcv-recognition/1.6.0/) |

- **ZXing:** o [README] diz “The project is in maintenance mode […] Only bug fixes and minor enhancements will be
  considered.” Houve versões em 2025-11 (3.5.4) e 2026-12 (3.6.0, com várias correções de leitura fora dos limites).
- **Rede, medido:** no `core`, só `java.net.URI` e `URLDecoder`, para interpretar texto. Nos AARs, nenhuma referência
  de rede; nas bibliotecas nativas da `zxing-cpp`, nenhum símbolo de _socket_.
- **`zxing-android-embedded`:** tem tela e câmera próprias, com a API
  [`android.hardware.Camera`](https://developer.android.com/reference/android/hardware/Camera), obsoleta desde a API
  21. Não usa o CameraX.
- **[Barleader]**, porte da `zxing-cpp` para Java, foi visto e descartado sem teste: criado em 2026-10, versão 0.6.1.

### A `zxing-cpp` e as ferramentas do projeto

As versões novas pedem ferramentas mais novas que as do projeto. Medido nos AARs e POMs:

| Pacote Android | Exige | No projeto de hoje |
|---|---|---|
| 2.3.0 (2025-02) | CameraX 1.4.1; Kotlin 1.9 | Entra como está |
| 3.0.2 | CameraX 1.5.2; Kotlin 2.2 | Sobe o CameraX; ler Kotlin 2.2 com o 2.1 não é garantido |
| 3.1.1 | CameraX 1.5.2; Kotlin 2.3 | Exige subir o CameraX e o Kotlin |
| 3.2.2 | CameraX 1.6.2; Kotlin 2.4; `compileSdk` 37 | Exige subir CameraX, Kotlin, AGP e SDK |

A [documentação do Kotlin][kotlin] diz, sem garantir, que o compilador lê a versão seguinte, “but not later ones”.

- A [falha 1087][hang] é uma espera sem fim no detector de QR, achada por _fuzzing_. A correção saiu na 3.1.0.
  Conferido no código: a 2.3.0 e a 3.0.2 têm o laço sem a correção. Não reproduzi a falha.
- A [3.2.0][cpp320] diz “Fixed 2 externally reported security vulnerabilities”, sem dar detalhes.
- Bibliotecas de 64 bits da 2.3.0, 3.0.2, 3.1.1 e 3.2.2: alinhadas a 16 KB, inclusive o RELRO (medido).

### O que o Google diz sobre os dados do ML Kit

Nos [termos do ML Kit][termos] (modificados em 2025-05-14):

> When you use ML Kit APIs, processing of the input data (e.g. images, video, text) fully happens on-device, and ML Kit
> does not send that data and the resultant outputs to Google servers. […] The ML Kit APIs also send metrics about the
> performance and utilization of the APIs in your app to Google.

O texto também diz que as APIs podem contatar o Google de tempos em tempos, para receber correções e modelos, e que
informar os usuários é dever do app.

A [página de divulgação de dados][dados] lista: fabricante, modelo e versão do sistema; aceleradores de ML; nome do
pacote e versões do app; identificadores por instalação “not intended to uniquely identify a user or physical device”;
desempenho, configuração da API, eventos e códigos de erro. O envio usa HTTPS e não vai a terceiros.

Observado no cache do Gradle: `com.google.mlkit:common` e `vision-common` dependem de `transport-backend-cct`, a
biblioteca da etiqueta vista no registro. Ela declara as permissões de rede; a `transport-runtime`, os serviços de
envio agendado. O conteúdo do pedido visto não foi examinado.

### Integração com o CameraX

- **Quadro:** o `ImageAnalysis` entrega YUV_420_888 e, sem pedido, mira 640×480 ([documentação][analyze]); o app de
  hoje não pede outra. Copiar o plano Y (`planes[0]`) para um `ByteArray`: o passo entre pixels é sempre 1
  ([`ImageFormat`][formato]), mas `rowStride` pode ser maior que a largura.
- **ZXing:** [`PlanarYUVLuminanceSource`][planar] recebe `rowStride` como `dataWidth`, a altura e o retângulo
  `cropRect`. O teste usou esse caminho, com linha 64 bytes maior que a largura e última linha curta.
- **Rotação:** não precisa girar. O teste leu o código a 0°, 10°, 45°, 90° e 180° sem tratamento.
- **Cores invertidas:** o `QRCodeReader` não tenta sozinho. Uma tentativa com `source.invert()` resolve: de 0% para
  90% com as tentativas abaixo. O custo é uma passada a mais quando nada é achado (cerca de 2 ms em 1280×720 no
  computador).
- **Código do app:** a leitura é síncrona, na thread do analisador; o quadro é fechado ao fim dela. Não achar o código
  é uma `ReaderException`. Convém tratar também erro inesperado, para um código malformado não derrubar o app.
- **`zxing-cpp`:** `BarcodeReader().read(imageProxy)` já trata `rowStride`, recorte e rotação
  ([código][wrapper]). No pacote Android, `tryHarder`, `tryRotate`, `tryInvert` e `tryDownscale` vêm desligados.

### Teste no computador

- **Imagens:** a matriz saiu do `go-qrcode` do host, desenhada por uma cópia do `renderQR`. Cada caractere é uma célula
  de 8×16 px em uma janela de 160×50, com texto ao redor e as cores [Campbell] (#0C0C0C e #CCCCCC).
- **Câmera simulada:** quadros de 1280×720 e 640×480, campo de visão de 60°, módulo de 2, 3, 4, 6 e 10 px, 14
  variações e três conteúdos (versões 1, 2 e 3): 420 imagens, mais 28 sem código. Sementes fixas; tudo roda em 23 s.
  São imagens sintéticas, sem moiré, reflexo, foco nem tremor de uma câmera real.
- **ZXing simples:** `QRCodeReader` com `HybridBinarizer`. `TRY_HARDER` não ajudou (65,0% contra 65,5%).
- **ZXing com tentativas:** em ordem, parando na primeira que lê: quadro inteiro híbrido; metade (média 2×2) com
  histograma global; inteiro invertido; inteiro com histograma global; um terço híbrido; inteiro invertido com
  histograma global. A ordem foi escolhida **nestas mesmas imagens**, então a taxa dela é otimista.
- **`zxing-cpp`:** pacote Python 2.3.0 e 3.2.2, só QR, com as tentativas extras ligadas. O C++ é o do pacote Android,
  mas a ligação não é. O Python não expõe o `tryHarder`.

Nenhum leitor devolveu conteúdo errado, nem leu algo nas imagens sem código. Taxa de leitura em %, por variação (30
imagens cada):

| Variação | ZXing simples | ZXing com tentativas | `zxing-cpp` 2.3.0 | `zxing-cpp` 3.2.2 |
|---|---|---|---|---|
| Reta | 90,0 | 90,0 | 96,7 | 96,7 |
| Girada 10° | 80,0 | 80,0 | 100,0 | 100,0 |
| Girada 45° | 83,3 | 96,7 | 96,7 | 96,7 |
| Girada 90° | 90,0 | 90,0 | 100,0 | 100,0 |
| Girada 180° | 90,0 | 90,0 | 96,7 | 96,7 |
| Perspectiva (25° e 15°) | 63,3 | 70,0 | 96,7 | 100,0 |
| Desfoque leve (σ 0,8 px) | 80,0 | 80,0 | 96,7 | 96,7 |
| Desfoque médio (σ 1,6 px) | 43,3 | 43,3 | 60,0 | 60,0 |
| Ruído (σ 20) | 83,3 | 86,7 | 100,0 | 100,0 |
| Contraste baixo (90 a 150, luz desigual) | 26,7 | 76,7 | 100,0 | 100,0 |
| Cores invertidas | 0,0 | 90,0 | 100,0 | 96,7 |
| Falha de 1 px escura entre as linhas | 80,0 | 90,0 | 83,3 | 90,0 |
| Falha de 1 px clara, dentro dos blocos | 50,0 | 90,0 | 80,0 | 93,3 |
| “Foto” (giro, perspectiva, desfoque, ruído, contraste e falha) | 56,7 | 73,3 | 83,3 | 83,3 |
| **Todas (420)** | **65,5** | **81,9** | **92,1** | **93,6** |

Por tamanho do módulo no quadro (84 imagens cada):

| Módulo | ZXing simples | ZXing com tentativas | `zxing-cpp` 2.3.0 | `zxing-cpp` 3.2.2 |
|---|---|---|---|---|
| 2 px | 27,4 | 34,5 | 78,6 | 79,8 |
| 3 px | 76,2 | 89,3 | 91,7 | 90,5 |
| 4 px | 82,1 | 92,9 | 94,0 | 98,8 |
| 6 px | 72,6 | 97,6 | 96,4 | 98,8 |
| 10 px | 69,0 | 95,2 | 100,0 | 100,0 |
| 3 px ou mais (336) | 75,0 | 93,8 | 95,5 | 97,0 |

Para situar: um código que ocupa um terço dos 480 px do lado menor tem módulo de 4 a 5,5 px. A versão do código quase
não muda a taxa. O quadro de 1280×720 lê um pouco mais que o de 640×480 com o mesmo módulo. Sem as tentativas de giro
e redução, a `zxing-cpp` cai para 83,8% (2.3.0) e 78,6% (3.2.2, que aí também não tenta invertido).

Tempo por quadro, em ms, mediana / p95. **É o tempo deste computador (Ryzen 5 3600, uma thread), não do celular:**

| Leitor | 640×480 | 1280×720 | 1280×720 sem código (mediana) |
|---|---|---|---|
| ZXing simples | 0,8 / 1,3 | 2,3 / 3,9 | 1,9 |
| ZXing com tentativas | 1,0 / 3,8 | 2,6 / 8,9 | 8,1 |
| `zxing-cpp` 2.3.0 | 1,1 / 2,8 | 3,2 / 9,4 | 2,9 |
| `zxing-cpp` 3.2.2 | 1,1 / 2,8 | 3,0 / 9,4 | 2,7 |

O ML Kit só roda no Android e não foi medido; não há comparação com o leitor de hoje.

### Google Play e regras do projeto

- **Termos:** nenhuma candidata exige aceitar termos do Google. Devem sair os 10 componentes com termos próprios, e
  também `datatransport` e `firebase`, que entram pelo ML Kit (E6).
- **Aviso de terceiros:** o plugin `com.jaredsburrows.license` 0.9.91 [procura a licença no POM pai][plugin]. A do
  `core` está lá (“The Apache Software License, Version 2.0”), e o `generate-notices.sh` a converte em Apache-2.0. A da
  `zxing-cpp` está no próprio POM, e o script também a reconhece. Visto no código do plugin e do script; o relatório
  não foi gerado (E6).
- **NOTICE:** o repositório da ZXing tem um [`NOTICE`][notice], que cita o Barcode4J. O `core` tem codificadores
  derivados dele, e o JAR não leva o arquivo. Pelos
  [padrões](../../governance/coding-standards.md#versionamento), Apache-2.0 com `NOTICE` vai para o mantenedor. Ele
  aceitou em 2026-12-30, e o texto da licença e o `NOTICE` estão reproduzidos no
  [aviso de terceiros](../../../THIRD_PARTY_NOTICES.md).
- **16 KB:** o Google Play exige páginas de 16 KB, em aparelhos de 64 bits, de apps para Android 15 ou mais novo.
  [A partir de 2027-02-01][16kb], não aceita atualização sem isso. O `core` é só Java. As bibliotecas do CameraX no APK
  de hoje estão alinhadas.
- **Tamanho:** saem, no APK de depuração, 21,1 MB de bibliotecas e modelos do ML Kit nas quatro arquiteturas (4,9 MB
  da biblioteca arm64 e 0,9 MB de modelos; o Google [anuncia cerca de 2,4 MB][mlkit]). Entra um JAR de 630 KB. Com a
  `zxing-cpp` 2.3.0, entrariam 6,2 MB de bibliotecas nativas (1,6 MB em arm64).

### No aparelho, com a primeira versão (2026-12-26)

Medido no celular da [VAL-005](../../quality/validations/VAL-005-known-computers-on-device.md), com um APK de depuração
do código `dc109db` que anota no registro o tempo de cada quadro. O mantenedor segurou o celular em pé, a uns dois
palmos de uma janela do `conhost` com o código; o leitor anterior foi medido antes, do mesmo jeito. O tempo de leitura
conta do primeiro quadro analisado até a leitura.

| Experimento | Medida | Resultado |
|---|---|---|
| E1 | Um endereço: 10 de 10, mediana 0,62 s, máximo 1,44 s. Três endereços: 10 de 10, mediana 0,56 s, máximo 0,76 s. Quadro de 1280×720 | atende, só no `conhost` |
| E2 | Pedidos 1280×720 e 640×480, e cada um foi o entregue. Os dois leram a letra 16 (módulo de 8 px na tela do computador), em 0,54 s e em 0,38 s, e nenhum leu a 12 (6 px) | não separa os tamanhos |
| E3 | Com um código à vista, que o app recusa para continuar lendo: 414 quadros (390 lidos), mediana 26,2 ms, p95 75,5 ms, máximo 149,5 ms. Sem código: 276 quadros, mediana 75,9 ms, p95 77,9 ms, máximo 80,2 ms | atende (APK de depuração) |
| E4 | Inclinado (um palmo para o lado; o ângulo não foi medido), 2 de 3, em 0,66 s e 3,1 s. Deitado, 3 de 3, até 0,96 s. De cabeça para baixo, 3 de 3, até 0,77 s | não atende (inclinado) |
| E5 | Cores trocadas, 3 de 3, até 1,14 s. Falha entre as linhas, com Consolas 14 e com NSimSun 16: 0 de 3 em cada | não atende |
| E7 | Nenhuma linha `TransportRuntime` do app no registro; com o leitor anterior, 136 | atende |

O E2 não separa os dois tamanhos de quadro: nenhum leu a letra 12, cujo desenho no `conhost` deixa falhas claras entre
as linhas. O leitor anterior leu até a letra 8 (módulo de 4 px) e não a 6. Os tempos dele foram medidos pela tela, da
abertura do leitor até o PIN, e não se comparam com os de cima. Só o `conhost` foi testado: o Windows Terminal não está
instalado no computador.

### No aparelho, com a luz e o desenho corrigidos (2026-12-26)

Dois defeitos se somavam na primeira versão:

- **Luz demais, no app.** Sem pedido, a câmera mede a luz na imagem inteira, quase sempre mais escura que a tela do
  computador. O branco do código sai estourado e cresce sobre o preto.
- **Falhas no desenho, no host.** O `renderQR` desenhava o preto com blocos, que em algumas letras não enchem a célula
  do caractere. Entre duas linhas de texto sobrava uma linha clara, que a luz demais alarga.

Para separar os dois, um APK de medida leu 175 quadros de 1280×720 e guardou o meio de cada um, de 640×640: cinco de
cada um de sete códigos, em cinco modos de luz, com o mantenedor segurando o celular sempre à mesma distância. As
imagens foram apagadas depois da análise. "Meio" é medir a luz só em um quarto da largura e da altura, no centro.
"Ponto" é a compensação de exposição (EV). "Sem falhas" é o desenho em que o preto que segue para a linha de baixo é
sempre o fundo da célula, que a enche em qualquer letra. Quadros lidos pelo app no celular, de 5:

| Código (Consolas) | Módulo na tela | Luz da câmera | −1 ponto | −2 pontos | Meio | Meio, −1 ponto |
|---|---|---|---|---|---|---|
| Desenho anterior, letra 16 | 8 px | 5 | 5 | 4 | 5 | 5 |
| Desenho anterior, letra 14 | 7 px | 0 | 0 | 0 | 0 | 0 |
| Desenho anterior, letra 12 | 6 px | 0 | 0 | 4 | 0 | 5 |
| Sem falhas, letra 14 | 7 px | 2 | 5 | 5 | 5 | 5 |
| Sem falhas, letra 12 | 6 px | 4 | 3 | 5 | 5 | 5 |
| Sem falhas, letra 8 | 4 px | 1 | 0 | 4 | 4 | 5 |
| Desenho anterior, letra 16, cores trocadas | 8 px | 5 | 5 | 5 | 5 | 5 |
| Pixels estourados no centro do quadro (250 ou mais, de 255) | | 10% a 51% | 2% a 11% | até 0,5% | 2% a 4% | até 0,2% |

Só a luz não resolve a letra 14, e só o desenho não resolve a letra 8. A `zxing-cpp` (2.3.0 e 3.2.2), no computador e
nas imagens guardadas, também não leu nenhuma do desenho anterior nas letras 14 e 12 com a luz da câmera. No desenho sem
falhas com essa luz, ela leu mais (letra 8: 4 de 5). Com a luz medida no meio e um ponto a menos, as duas bibliotecas
leram tudo no desenho sem falhas.

Depois, com essa luz, o leitor foi aberto de novo para cada código. Tempo até ler, uma leitura de cada:

| Letra (módulo na tela) | 16 (8 px) | 14 (7 px) | 12 (6 px) | 10 (5 px) | 8 (4 px) | 6 (3 px) |
|---|---|---|---|---|---|---|
| Desenho sem falhas | 0,35 s | 0,65 s | 0,77 s | 0,72 s | 0,63 s | 0,92 s |
| Desenho anterior | 0,28 s | 3,84 s | 0,59 s | 0,72 s | 0,87 s | 3,33 s |

No desenho sem falhas, os seis tamanhos foram lidos na primeira das seis tentativas. Nele também foram lidos: três
endereços, 3 de 3, em até 0,64 s; cores trocadas, 3 de 3, em até 0,46 s; e inclinado, com o celular um palmo para o
lado, 5 de 5, em até 0,49 s.

O app passou a pedir essa luz, e o host, a desenhar sem falhas. O CameraX 1.4.1 desfaz os dois pedidos de luz quando o
app sai da tela (visto no código, em `ExposureControl` e `FocusMeteringControl`); por isso o app os repete a cada
abertura da câmera. Uma câmera que não aceite um deles continua com a luz que tem. O desenho do host é igual, byte a
byte, ao da janela medida. Com os dois já corrigidos, a câmera do celular recebeu o pedido ao abrir o leitor e na volta
do segundo plano, e o código do computador de verdade foi lido uma vez
([VAL-005](../../quality/validations/VAL-005-known-computers-on-device.md#leitor-de-qr-code)).

Não medido: letra com falha maior (NSimSun 16) no desenho novo, celular deitado e de cabeça para baixo com a luz nova,
640×480 com a luz nova, outro celular e o Windows Terminal.

## Conclusões

1. Das duas testadas, a `zxing-cpp` é a que mais lê, sobretudo com código pequeno, inclinado ou em contraste baixo.
2. Sem mexer em outra dependência ou ferramenta, a `zxing-cpp` mais nova que entra é a 2.3.0, sem a correção da espera
   sem fim. Com a correção (3.1.0 ou mais nova), é preciso subir o CameraX e o Kotlin.
3. No computador, a ZXing `core`, com tentativas no app, lê 93,8% dos quadros com 3 px por módulo ou mais, e 34,5% com
   2 px.
4. Ficam fora a `zxing-android-embedded` (câmera obsoleta, sem versões) e o BoofCV (tamanho e LGPL).
5. No aparelho, a leitura dependeu mais da luz e do desenho do código que da biblioteca. Com os dois corrigidos, a ZXing
   lê até a letra 6 (módulo de 3 px), e o leitor anterior parava na 8 (4 px).

## Recomendação

**Usar a `com.google.zxing:core` 3.6.0.** O leitor é só Java: a imagem não é interpretada por código nativo. Entra sem
mudar ferramenta, não usa rede, é Apache-2.0, pesa 630 KB e teve versão em 2026-12. O preço é ler menos por quadro que
a `zxing-cpp`. Como a câmera entrega muitos quadros, isso não apareceu no uso, com a luz e o desenho corrigidos: E1, E4
e E5 foram atendidos no aparelho, só no `conhost`, e o que ficou sem medir está
[acima](#no-aparelho-com-a-luz-e-o-desenho-corrigidos-2026-12-26). A troca pela `zxing-cpp`, que pede atualizar CameraX
e Kotlin, não é necessária.

O que muda no app, depois de a especificação ser aprovada:

- sai `com.google.mlkit:barcode-scanning:17.3.0`; entra `com.google.zxing:core:3.6.0`;
- `QrScanner.kt` passa a ler o plano Y, com as tentativas acima, e continua aceitando uma leitura só;
- a análise passa a pedir 1280×720 com `ResolutionSelector`; o E2 não mostrou diferença, e o tempo por quadro cabe (E3);
- a luz é medida no meio da imagem, com um ponto a menos, e o host desenha o código sem falhas entre as linhas;
- nada visual muda, e a função que vai do plano Y ao texto pode ter teste no JVM, sem aparelho;
- no mesmo trabalho: visão da arquitetura, perfil (pendência e dados do usuário), roadmap e, na versão, o aviso de
  terceiros;
- o mantenedor decide sobre o `NOTICE`.

## Experimentos

Feitos em 2026-12-26: E1 a E5 e E7 no aparelho, E6 e E8 no computador. O E4 e o E5 falharam com a
[primeira versão](#no-aparelho-com-a-primeira-versão-2026-12-26) e foram refeitos com
[a luz e o desenho corrigidos](#no-aparelho-com-a-luz-e-o-desenho-corrigidos-2026-12-26).

| Nº | Roteiro | Sucesso | Resultado em 2026-12-26 |
|---|---|---|---|
| E1 | Protótipo com a ZXing e o app de hoje, no mesmo celular, à distância normal, no Windows Terminal e no `conhost`; 10 leituras de cada, com um endereço e, quando o host permitir, três | Toda leitura da ZXing em até 2 s | Atende no `conhost`; Windows Terminal não testado |
| E2 | Anotar o tamanho do quadro entregue; comparar 640×480 e 1280×720 na maior distância que lê e no tempo | 1280×720 lê de mais longe, sem ficar lento ao uso | Não separa os dois tamanhos; não foi refeito com a luz nova. O app pede 1280×720 |
| E3 | Medir o tempo por quadro das seis tentativas, com e sem código à vista | p95 abaixo de 100 ms; senão, uma tentativa por quadro, em rodízio | Atende |
| E4 | Ler inclinado (cerca de 30°), com o celular deitado e de cabeça para baixo, e de longe, até parar de ler | Lê em até 2 s nas posições; a distância não fica pior que a de hoje de modo que incomode | Atende: inclinado, 5 de 5 em até 0,49 s; deitado e de cabeça para baixo, 3 de 3 em até 0,96 s, na primeira versão. À mesma distância, lê módulo de 3 px, e o leitor anterior, de 4 px |
| E5 | Cores do terminal invertidas, e fontes ou altura de linha que deixem falha entre as linhas | Lê em até 2 s | Atende com Consolas, da letra 6 à 16, em até 0,92 s, e com as cores trocadas, em até 0,46 s. A NSimSun 16, de falha maior, não foi refeita |
| E6 | `sh scripts/generate-notices.sh` no ramo da troca | ZXing como Apache-2.0; somem os 10 componentes, `datatransport` e `firebase` | Atende: ZXing 3.6.0 como Apache-2.0, e nenhum dos outros no aviso |
| E7 | Ler um código e olhar o registro do celular | Nenhum pedido ao Google e nenhuma linha `TransportRuntime` | Atende, pelo registro |
| E8 | Gerar o APK e rodar `zipalign -c -P 16 -v 4` | Passa | Passa, nos APKs de depuração dos códigos `dc109db` e `7fa40e6` |

## Evidências

Páginas lidas em 2026-12-26: os links deste documento, as versões da [ZXing](https://github.com/zxing/zxing/releases)
e da [`zxing-cpp`](https://github.com/zxing-cpp/zxing-cpp/releases) e a
[CVE-2023-39010](https://nvd.nist.gov/vuln/detail/CVE-2023-39010).

SHA-256 dos arquivos usados. “Sim”: igual ao publicado. “Não”: sem SHA-256 publicado; conferidos o SHA-1 e a PGP.

| Arquivo | SHA-256 | Publicado |
|---|---|---|
| `core-3.6.0.jar` | `79f35eddfe9d72b3a0c84324a712d6fd4c14263e34cff15cb2ab1f3fad6e5392` | não |
| `zxing-cpp` `android-2.3.0.aar` | `1d7ca3d9f8227ca20455a6d9f748df477d5adda2e1e7696944fdb8152b93db94` | sim |
| `zxing-cpp` `android-3.2.2.aar` | `49e564701dd828aecc5e30b3b332369cf90f0de4a1dd84ccf4da32aff5e01c2c` | não |
| `zxing-android-embedded-4.3.0.aar` | `4ab03353127c34e55cbb80fbc9a34031decbcfb1ec5e8f991944d2d494621a33` | sim |
| `zxing_cpp-2.3.0-cp313-cp313-win_amd64.whl` | `971dad40c4765eeb74a4f4557889053b934484ad8c7f9d64c412d3a3d8441f3f` | sim |
| `zxing_cpp-3.2.2-cp312-abi3-win_amd64.whl` | `54788ed1f06d6f9aedbd2bc43c3b1d49aba368248c02e3b769b4281e7b1def37` | sim |

[README]: https://github.com/zxing/zxing#readme
[Barleader]: https://github.com/kamilkrzywanski/barleader
[kotlin]: https://kotlinlang.org/docs/kotlin-evolution-principles.html
[hang]: https://github.com/zxing-cpp/zxing-cpp/issues/1087
[cpp320]: https://github.com/zxing-cpp/zxing-cpp/releases/tag/v3.2.0
[termos]: https://developers.google.com/ml-kit/terms
[dados]: https://developers.google.com/ml-kit/android-data-disclosure
[mlkit]: https://developers.google.com/ml-kit/vision/barcode-scanning/android
[analyze]: https://developer.android.com/media/camera/camerax/analyze
[formato]: https://developer.android.com/reference/android/graphics/ImageFormat#YUV_420_888
[planar]:
  https://github.com/zxing/zxing/blob/zxing-3.6.0/core/src/main/java/com/google/zxing/PlanarYUVLuminanceSource.java
[wrapper]: https://github.com/zxing-cpp/zxing-cpp/tree/v2.3.0/wrappers/android
[Campbell]: https://github.com/microsoft/terminal/blob/main/src/cascadia/TerminalSettingsModel/defaults.json
[plugin]: https://github.com/jaredsburrows/gradle-license-plugin/tree/0.9.91
[notice]: https://github.com/zxing/zxing/blob/zxing-3.6.0/NOTICE
[16kb]: https://developer.android.com/guide/practices/page-sizes
