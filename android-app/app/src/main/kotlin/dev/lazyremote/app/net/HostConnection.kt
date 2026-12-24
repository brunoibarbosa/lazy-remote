package dev.lazyremote.app.net

import android.annotation.SuppressLint
import dev.lazyremote.client.Connection
import dev.lazyremote.protocol.FrameReader
import dev.lazyremote.protocol.FrameWriter
import dev.lazyremote.protocol.Message
import java.io.Closeable
import java.net.InetSocketAddress
import java.net.Socket
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.KeyManager
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

/**
 * O host apresentou um certificado com impressão digital diferente da fixada (SPEC-002).
 * A conexão é fechada antes de qualquer `Hello` ou PIN.
 */
class HostChangedException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Conexão TLS 1.3 com o host, com fixação da impressão digital do certificado
 * (ADR-0004). No primeiro pareamento a impressão é aprendida (TOFU) e guardada pelo
 * chamador somente após `SessionAccepted`.
 *
 * The phone shows its own key when it has one, and the computer recognises it by that key.
 */
class HostConnection private constructor(
    private val transport: Socket,
    private val socket: SSLSocket,
    private val writer: FrameWriter,
    val reader: FrameReader,
    /** Impressão SHA-256 do certificado apresentado nesta conexão. */
    val fingerprint: ByteArray,
) : Connection {
    private val writeLock = Any()

    /** Escreve um quadro completo; protegido porque heartbeat e entrada compartilham o socket. */
    override fun send(message: Message) {
        synchronized(writeLock) { writer.write(message) }
    }

    /** Ajusta o prazo de leitura usado para detectar queda por silêncio (SPEC-001). */
    fun setReadTimeout(ms: Int) {
        socket.soTimeout = ms
    }

    /** Fecha o TCP por baixo do TLS: não bloqueia e destrava leituras e escritas. */
    override fun close() {
        runCatching { transport.close() }
    }

    companion object {
        /** Valida `IP:porta` (ou `[IPv6]:porta`), o único conteúdo aceito de um QR Code. */
        fun parseAddress(address: String): Pair<String, Int> {
            val trimmed = address.trim()
            val separator = trimmed.lastIndexOf(':')
            require(separator > 0) { "endereço deve ser IP:porta" }
            val host = trimmed.substring(0, separator).trim('[', ']')
            require(host.isNotEmpty()) { "endereço deve ser IP:porta" }
            require(isIpLiteral(host)) { "endereço deve ser um IP" }
            val port = trimmed.substring(separator + 1).toIntOrNull()
                ?: throw IllegalArgumentException("porta inválida")
            require(port in 1..65535) { "porta inválida" }
            return host to port
        }

        /** IPv4 com quatro octetos 0–255 ou IPv6 hexadecimal (FR-001 não aceita nomes). */
        private fun isIpLiteral(host: String): Boolean {
            val octets = host.split('.')
            if (octets.size == 4 && octets.all { part ->
                    part.isNotEmpty() &&
                        part.length <= 3 &&
                        part.all { it in '0'..'9' } &&
                        part.toInt() in 0..255
                }
            ) {
                return true
            }
            if (!host.contains(':')) return false
            return host.all { char ->
                char in '0'..'9' || char in 'a'..'f' || char in 'A'..'F' ||
                    char == ':' || char == '.'
            }
        }

        /** Endereço verdadeiro somente quando o texto é exatamente `IP:porta`. */
        fun isValidAddress(address: String): Boolean =
            runCatching { parseAddress(address) }.isSuccess

        /**
         * Abre TCP e TLS 1.3, conferindo a impressão digital fixada quando existir.
         * Lança [HostChangedException] quando o certificado difere do esperado.
         *
         * [clientKey] only leaves the phone after that check: TLS 1.3 sends it last.
         */
        fun connect(
            address: String,
            expectedFingerprint: ByteArray?,
            connectTimeoutMs: Int,
            readTimeoutMs: Int,
            onSocket: (Closeable) -> Unit,
            clientKey: KeyManager? = null,
        ): HostConnection {
            val (host, port) = parseAddress(address)
            val trust = PinningTrustManager(expectedFingerprint)
            val context = SSLContext.getInstance("TLSv1.3")
            context.init(clientKey?.let { arrayOf(it) }, arrayOf(trust), null)
            val transport = Socket()
            onSocket(transport)
            try {
                transport.tcpNoDelay = true
                transport.connect(InetSocketAddress(host, port), connectTimeoutMs)
                transport.soTimeout = readTimeoutMs
                val socket = context.socketFactory.createSocket(transport, host, port, true) as SSLSocket
                socket.enabledProtocols = arrayOf("TLSv1.3")
                socket.useClientMode = true
                socket.startHandshake()
                val presented = trust.presented
                    ?: throw CertificateException("host não apresentou certificado")
                return HostConnection(
                    transport = transport,
                    socket = socket,
                    writer = FrameWriter(socket.outputStream),
                    reader = FrameReader(socket.inputStream),
                    fingerprint = presented,
                )
            } catch (e: Exception) {
                runCatching { transport.close() }
                if (e.hasCause(FingerprintMismatchException::class.java)) {
                    throw HostChangedException("certificado do host diferente do esperado", e)
                }
                throw e
            }
        }

        /** Impressão digital SHA-256 do certificado apresentado, em bytes. */
        fun fingerprintOf(certificate: X509Certificate): ByteArray =
            MessageDigest.getInstance("SHA-256").digest(certificate.encoded)
    }
}

private fun Throwable.hasCause(type: Class<out Throwable>): Boolean {
    var current: Throwable? = this
    while (current != null) {
        if (type.isInstance(current)) return true
        current = current.cause
    }
    return false
}

private class FingerprintMismatchException(message: String) : CertificateException(message)

/** Aceita qualquer certificado no primeiro pareamento; depois exige a impressão fixada. */
// The host signs its own certificate, so no authority can vouch for it: what protects the connection is
// the pinned fingerprint, which Android's own trust manager does not know.
@SuppressLint("CustomX509TrustManager")
class PinningTrustManager(private val expected: ByteArray?) : X509TrustManager {
    @Volatile
    var presented: ByteArray? = null
        private set

    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        throw CertificateException("o host não autentica clientes")
    }

    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        val certificate = chain?.firstOrNull() ?: throw CertificateException("host sem certificado")
        val actual = HostConnection.fingerprintOf(certificate)
        presented = actual
        if (expected == null) return // TOFU: primeiro pareamento
        if (!actual.contentEquals(expected)) {
            throw FingerprintMismatchException("impressão digital do host diferente da esperada")
        }
    }

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}
