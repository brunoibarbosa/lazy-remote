# Glossário do Lazy Remote

Este documento define os termos principais do domínio do produto Lazy Remote.

## Conceitos

**Cliente Android**  
Aplicativo que roda no dispositivo móvel Android e se conecta ao computador hospedeiro para visualizar a tela e enviar controle.

**Computador hospedeiro (Host)**  
O computador Windows que oferece sua tela e recebe o controle remoto pelo cliente Android.

**Sessão remota**  
Conexão ativa entre o cliente e o hospedeiro, incluindo transmissão de tela e canal de entrada.

**Pareamento**  
Processo de estabelecer conexão entre cliente e hospedeiro, envolvendo troca de endereço (IP:porta via QR Code ou manual) e PIN numérico de 6 dígitos para autenticação.

**Celular autorizado**  
Celular que já entrou com um PIN em um computador configurado para pedir o PIN só na primeira vez. Ele começa outras
sessões sem PIN, até ser removido no computador ([SPEC-011](../specs/SPEC-011-authorized-phones.md)).

**Computador conhecido**  
Computador que já aceitou uma sessão deste celular. O aplicativo o reconhece pela identidade, mesmo em outro endereço
([SPEC-012](../specs/SPEC-012-known-computers.md)).

**Identidade do computador**  
Impressão digital SHA-256 do certificado do host. Não muda com o endereço, o nome nem a reinicialização; muda se alguém
apagar os arquivos do certificado.

**Procura na rede**  
Pergunta que o celular faz na rede local para achar computadores com o Lazy Remote, e a resposta deles. A resposta não
prova quem é o computador.

**QR Code**  
Código de barras bidimensional que codifica os endereços de conexão local do hospedeiro, até três, com a porta,
permitindo conexão por leitura de câmera.

**Rede local (LAN)**  
Rede de computadores local ao usuário (ex: Wi-Fi em casa), onde os dispositivos se comunicam diretamente sem depender da internet.

**Teclado virtual**  
Interface no cliente Android que simula teclas do teclado físico do computador, incluindo letras, números, símbolos e teclas especiais.

**Modo Trackpad**  
Modo de controle onde o usuário move o cursor com gestos na tela, simulando um trackpad de laptop.

**Modo Toque Direto**  
Modo de controle onde o usuário toca diretamente na posição tocada na tela recebida.

**Modo retrato**  
Tela da sessão com o celular em pé: vídeo em cima e controles embaixo
([SPEC-009](../specs/SPEC-009-session-screen.md)).

**Modo paisagem**  
Tela da sessão com o celular deitado: vídeo no centro e controles nas laterais
([SPEC-009](../specs/SPEC-009-session-screen.md)).

**Modo imersivo**  
Tela da sessão com o celular deitado e só o vídeo, sem controles do aplicativo nem barras do Android. Serve a quem usa um
teclado e um mouse ligados ao celular ([SPEC-008](../specs/SPEC-008-immersive-mode.md)).

**Voltar do Android**  
Botão ou gesto do sistema que volta à tela anterior. É diferente do botão lateral "voltar" de um mouse, que age no
computador.

**Posição da tecla**  
Lugar físico da tecla no teclado, igual em qualquer idioma. O caractere que ela produz depende do idioma configurado no
Windows.

**Latência**  

- **Latência de vídeo**: tempo entre captura de tela no hospedeiro e exibição no cliente Android.  
- **Latência de entrada**: tempo entre toque/gesto no cliente e injeção de evento no hospedeiro.

**Gestos de toque**  
Movimentos do dedo na tela do dispositivo Android para controlar o cursor, clicar e rolar.

**PIN de pareamento**  
Código numérico de 6 dígitos exibido pelo hospedeiro e informado pelo cliente para autenticação no momento do pareamento.

**Revogação de sessão**  
Encerramento imediato de uma sessão remota pelo usuário do computador hospedeiro.

## Acrônimos

**LAN**  
Local Area Network (Rede de Área Local).

**FR**  
Functional Requirement (Requisito Funcional).

**NFR**  
Non-Functional Requirement (Requisito Não Funcional).

**RULE**  
Business Rule (Regra de Negócio).
