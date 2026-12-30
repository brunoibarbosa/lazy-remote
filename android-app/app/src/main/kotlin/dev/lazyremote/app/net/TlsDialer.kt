package dev.lazyremote.app.net

import android.annotation.SuppressLint
import android.net.Network
import dev.lazyremote.client.AbortHandle
import dev.lazyremote.client.ComputerId
import dev.lazyremote.client.Dialer
import dev.lazyremote.client.HostAddress
import dev.lazyremote.client.Link
import dev.lazyremote.client.Route
import dev.lazyremote.client.Verdict
import dev.lazyremote.client.abortable
import dev.lazyremote.client.parseAddress
import dev.lazyremote.protocol.FrameReader
import dev.lazyremote.protocol.FrameWriter
import dev.lazyremote.protocol.Message
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.security.KeyStore
import java.security.MessageDigest
import java.security.Principal
import java.security.PrivateKey
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509TrustManager
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers

/** How long a read waits, in TLS and after, until the session sets its own: the handshake's deadline (SPEC-002). */
private const val READ_TIMEOUT_MS = 10_000

/**
 * TCP and TLS 1.3 to the computers, on the sockets of Android. Whether a connection goes on, and with which key, only
 * its judge decides (SPEC-012). [clientKey] reads the key under an alias and throws when it can't; [bind] ties a socket
 * to the network with a handle, and throws when Android doesn't allow it. A read gives up after [readTimeoutMs].
 */
class TlsDialer(
    private val clientKey: (alias: String) -> KeyStore.PrivateKeyEntry,
    private val bind: (Socket, Long) -> Unit = { socket, handle ->
        Network.fromNetworkHandle(handle).bindSocket(socket)
    },
    private val newSocket: () -> Socket = ::Socket,
    private val readTimeoutMs: Int = READ_TIMEOUT_MS,
) : Dialer {
    override suspend fun open(
        address: String,
        route: Route,
        connectTimeoutMs: Int,
        judge: (ComputerId) -> Verdict,
    ): Link {
        val handle = AbortHandle()
        var opened: Link? = null
        try {
            return abortable(Dispatchers.IO, handle::abort) {
                dial(address, route, connectTimeoutMs, judge, handle).also { opened = it }
            }
        } catch (e: CancellationException) {
            // Cancelled when the link was already there: nobody is going to get it, and its thread is done with it.
            opened?.close()
            throw e
        }
    }

    /** Blocking. */
    private fun dial(
        address: String,
        route: Route,
        connectTimeoutMs: Int,
        judge: (ComputerId) -> Verdict,
        handle: AbortHandle,
    ): Link {
        val to = parseAddress(address) ?: throw IOException("not an address")
        val (transport, taken) = connect(to, route, connectTimeoutMs, handle)
        try {
            // During TLS a cancellation only shuts the connection down, and this thread closes it: closed from another
            // one, its number could go to a new socket while TLS still writes to it.
            handle.attach {
                runCatching { transport.shutdownInput() }
                runCatching { transport.shutdownOutput() }
            }
            val questions = TlsQuestions(judge, clientKey)
            // A context of its own: a resumed session would skip the certificate, and the question with it.
            val context = SSLContext.getInstance("TLSv1.3")
            context.init(arrayOf(questions), arrayOf(questions), null)
            val socket = context.socketFactory.createSocket(transport, to.host, to.port, true) as SSLSocket
            socket.enabledProtocols = arrayOf("TLSv1.3")
            socket.useClientMode = true
            // A computer that stays silent doesn't hold the thread, even when nobody cancels.
            socket.soTimeout = readTimeoutMs
            socket.startHandshake()
            // A server that asked for no key is judged only now.
            if (questions.verdict() == Verdict.Stop) {
                socket.close()
                throw IOException("the connection was not to go on")
            }
            return TlsLink(transport, socket, checkNotNull(questions.computer), address, taken)
        } catch (e: Exception) {
            runCatching { transport.close() }
            throw e
        }
    }

    /** TCP by [route]; when Android refuses that network, by the default way, on a new socket. */
    private fun connect(to: HostAddress, route: Route, timeoutMs: Int, handle: AbortHandle): Pair<Socket, Route> {
        var socket = newSocket()
        var taken = route
        handle.attach(socket)
        try {
            if (route is Route.Through && runCatching { bind(socket, route.handle) }.isFailure) {
                // The network is gone, or a VPN keeps the app from it (SPEC-012).
                socket.close()
                socket = newSocket()
                handle.attach(socket)
                taken = Route.Default
            }
            socket.tcpNoDelay = true
            socket.connect(InetSocketAddress(to.host, to.port), timeoutMs)
        } catch (e: Exception) {
            runCatching { socket.close() }
            throw e
        }
        return socket to taken
    }
}

/**
 * What TLS asks in one connection: whether to take the computer's certificate, and which key to show it. Any
 * certificate is taken, since each computer signs its own, and who it is, the judge decides. The judge is asked when
 * TLS wants the key, not when the certificate arrives: only by then has the computer proved that it holds the key of
 * the certificate, without which anyone could show a copy of it and be judged in its place (RES-006, E5).
 */
@SuppressLint("CustomX509TrustManager") // Android's own trust manager doesn't know the computers; the judge does.
private class TlsQuestions(
    private val judge: (ComputerId) -> Verdict,
    private val clientKey: (String) -> KeyStore.PrivateKeyEntry,
) : X509ExtendedKeyManager(), X509TrustManager {
    /** Who showed the certificate of this connection. */
    var computer: ComputerId? = null
        private set
    private var verdict: Verdict? = null
    private var shown: String? = null
    private var key: KeyStore.PrivateKeyEntry? = null

    /** What the judge says, asked only once. */
    fun verdict(): Verdict = verdict ?: run {
        val computer = checkNotNull(computer) { "no certificate" }
        // A judge that fails is not asked again, and nothing goes on.
        verdict = Verdict.Stop
        judge(computer).also { verdict = it }
    }

    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        val certificate = chain?.firstOrNull() ?: throw CertificateException("no certificate")
        computer = ComputerId.of(MessageDigest.getInstance("SHA-256").digest(certificate.encoded))
    }

    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        throw CertificateException("the phone is the client")
    }

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()

    override fun chooseClientAlias(types: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?) =
        keyToShow()

    override fun chooseEngineClientAlias(
        types: Array<out String>?,
        issuers: Array<out Principal>?,
        engine: SSLEngine?,
    ) = keyToShow()

    /** The alias of the key to show, or null for none, also when it can't be read, so that the connection goes on. */
    private fun keyToShow(): String? {
        if (verdict == null) {
            val chosen = (verdict() as? Verdict.GoOn)?.keyAlias
            key = chosen?.let { runCatching { clientKey(it) }.getOrNull() }
            shown = chosen.takeIf { key != null }
        }
        return shown
    }

    override fun getCertificateChain(alias: String?): Array<X509Certificate>? =
        key?.takeIf { alias == shown }?.let { arrayOf(it.certificate as X509Certificate) }

    override fun getPrivateKey(alias: String?): PrivateKey? = key?.takeIf { alias == shown }?.privateKey

    override fun getClientAliases(keyType: String?, issuers: Array<out Principal>?): Array<String>? = null

    override fun getServerAliases(keyType: String?, issuers: Array<out Principal>?): Array<String>? = null

    override fun chooseServerAlias(keyType: String?, issuers: Array<out Principal>?, socket: Socket?): String? = null
}

/** A connection that went on. */
private class TlsLink(
    private val transport: Socket,
    private val socket: SSLSocket,
    override val computer: ComputerId,
    override val address: String,
    override val route: Route,
) : Link {
    private val reader = FrameReader(socket.inputStream)
    private val writer = FrameWriter(socket.outputStream)

    /** One writer at a time: the heartbeat and the input share the socket. */
    override fun send(message: Message) = synchronized(writer) { writer.write(message) }

    override fun receive(): Message? = reader.read()

    override fun setReadTimeout(ms: Int) {
        socket.soTimeout = ms
    }

    /**
     * Closes the TCP under TLS: it doesn't block, and it ends the reads and the writes. What TLS itself holds goes
     * with this object.
     */
    override fun close() {
        runCatching { transport.close() }
    }
}
