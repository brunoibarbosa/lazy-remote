package dev.lazyremote.app.net

import dev.lazyremote.protocol.FrameReader
import dev.lazyremote.protocol.FrameWriter
import dev.lazyremote.protocol.Message
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

/**
 * Conexão TLS 1.3 com o host, com fixação da impressão digital do certificado
 * (ADR-0004). No primeiro pareamento a impressão é aprendida (TOFU) e guardada
 * pelo chamador após a autenticação bem-sucedida.
 */
class HostConnection private constructor(
    private val socket: SSLSocket,
    private val writer: FrameWriter,
    val reader: FrameReader,
) {
    fun send(message: Message) = writer.write(message)

    fun close() {
        runCatching { socket.close() }
    }

    companion object {
        fun parseAddress(address: String): Pair<String, Int> {
            val trimmed = address.trim()
            val separator = trimmed.lastIndexOf(':')
            require(separator > 0) { "endereço deve ser IP:porta" }
            val host = trimmed.substring(0, separator).trim('[', ']')
            val port = trimmed.substring(separator + 1).toIntOrNull()
                ?: throw IllegalArgumentException("porta inválida")
            require(port in 1..65535) { "porta inválida" }
            return host to port
        }

        fun connect(address: String, expectedFingerprint: ByteArray?, timeoutMs: Int = 10_000): HostConnection {
            val (host, port) = parseAddress(address)
            val context = SSLContext.getInstance("TLSv1.3")
            context.init(null, arrayOf(PinningTrustManager(expectedFingerprint)), null)
            val socket = context.socketFactory.createSocket() as SSLSocket
            socket.connect(InetSocketAddress(host, port), timeoutMs)
            socket.soTimeout = timeoutMs
            socket.useClientMode = true
            socket.startHandshake()
            return HostConnection(
                socket = socket,
                writer = FrameWriter(socket.outputStream),
                reader = FrameReader(socket.inputStream),
            )
        }

        /** Impressão digital SHA-256 do certificado apresentado, em hex. */
        fun fingerprintOf(certificate: X509Certificate): ByteArray =
            MessageDigest.getInstance("SHA-256").digest(certificate.encoded)
    }
}

/** Aceita qualquer certificado no primeiro pareamento; depois exige a impressão fixada. */
class PinningTrustManager(private val expected: ByteArray?) : X509TrustManager {
    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        throw CertificateException("o host não autentica clientes")
    }

    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        val certificate = chain?.firstOrNull() ?: throw CertificateException("host sem certificado")
        if (expected == null) return // TOFU: primeiro pareamento
        val actual = HostConnection.fingerprintOf(certificate)
        if (!actual.contentEquals(expected)) {
            throw CertificateException("impressão digital do host diferente da esperada")
        }
    }

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}
