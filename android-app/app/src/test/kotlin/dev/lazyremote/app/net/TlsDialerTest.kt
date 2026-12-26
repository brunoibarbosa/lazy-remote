package dev.lazyremote.app.net

import dev.lazyremote.client.ComputerId
import dev.lazyremote.client.Link
import dev.lazyremote.client.Route
import dev.lazyremote.client.Verdict
import dev.lazyremote.protocol.FrameWriter
import dev.lazyremote.protocol.Message
import dev.lazyremote.protocol.Ping
import dev.lazyremote.protocol.encode
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketAddress
import java.net.SocketException
import java.net.SocketTimeoutException
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.KeyStoreException
import java.security.MessageDigest
import java.security.Principal
import java.security.PrivateKey
import java.security.Security
import java.security.Signature
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509TrustManager
import kotlin.concurrent.thread
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetwork

/**
 * The connections of SPEC-012 against computers on 127.0.0.1, with keys made in the test. The computers speak the
 * TLS of the JVM; the phone, the one that each subclass runs with.
 */
abstract class TlsDialerContract {
    protected val phone = identity("phone")
    private val opened = CopyOnWriteArrayList<Closeable>()
    private val scope = CoroutineScope(Dispatchers.Default)

    @After
    fun closeAll() = opened.forEach { it.close() }

    @Test
    fun `SPEC-012 AC-6 - the computer proves its certificate, then the judge is asked, then the key leaves`() {
        val computer = computer()
        val events = CopyOnWriteArrayList<String>()
        val judged = AtomicReference<ComputerId>()
        val shaken = AtomicInteger(-1)
        val dialer = dialer(keys = { events.add("key of $it"); phone })
        val link = open(dialer, computer.address) {
            events.add("judge")
            judged.set(it)
            // The computer can't have ended TLS: the phone's half hasn't left.
            Thread.sleep(200)
            shaken.set(computer.handshakes.get())
            Verdict.GoOn("phone")
        }
        assertEquals(listOf("judge", "key of phone"), events)
        assertEquals(computer.id, judged.get())
        assertEquals(0, shaken.get())
        assertEquals(computer.id, link.computer)
        assertEquals(computer.address, link.address)
        assertEquals(Route.Default, link.route)
        link.close()
        assertEquals(phone.certificate, computer.session().shown)
    }

    /** Judged at the certificate alone, whoever copied it would take the only GoOn of a race. */
    @Test
    fun `SPEC-012 AC-6 - a copy of a certificate, without its key, is never judged`() {
        val copy = KeyStore.PrivateKeyEntry(identity("thief").privateKey, identity("computer").certificateChain)
        val computer = computer(copy)
        var judged = 0
        var reads = 0
        val dialer = dialer(keys = { reads++; phone })
        assertThrows(IOException::class.java) { open(dialer, computer.address) { judged++; Verdict.GoOn("phone") } }
        assertEquals(0, judged)
        assertEquals(0, reads)
    }

    @Test
    fun `SPEC-012 AC-6 AC-12 - Stop ends TLS without a key, sends nothing and fails`() {
        val computer = computer()
        var reads = 0
        val dialer = dialer(keys = { reads++; phone })
        assertThrows(IOException::class.java) { open(dialer, computer.address) { Verdict.Stop } }
        val session = computer.session()
        assertEquals(1, computer.handshakes.get())
        assertNull(session.shown)
        assertEquals(0, session.received.size)
        assertEquals(0, reads)
    }

    @Test
    fun `SPEC-012 AC-6 AC-12 - a judge that fails is asked once, no key leaves and the connection closes`() {
        val computer = computer()
        var asked = 0
        var reads = 0
        val sockets = CopyOnWriteArrayList<Watched>()
        val dialer = dialer(keys = { reads++; phone }, sockets = sockets)
        assertThrows(Exception::class.java) { open(dialer, computer.address) { asked++; error("no verdict") } }
        val session = computer.session()
        assertNull(session.shown)
        assertEquals(0, session.received.size)
        assertEquals(1, asked)
        assertEquals(0, reads)
        assertTrue(sockets.single().isClosed)
    }

    /** As a key of the Android Keystore that passed its test and then fails. */
    @Test
    fun `SPEC-012 AC-12 - a key that fails to sign ends the connection, which closes`() {
        val broken = object : PrivateKey {
            override fun getAlgorithm() = "EC"

            override fun getFormat(): String? = null

            override fun getEncoded(): ByteArray? = null
        }
        val computer = computer()
        val sockets = CopyOnWriteArrayList<Watched>()
        val dialer = dialer(keys = { KeyStore.PrivateKeyEntry(broken, phone.certificateChain) }, sockets = sockets)
        assertThrows(IOException::class.java) { open(dialer, computer.address) { Verdict.GoOn("phone") } }
        val session = computer.session()
        assertNull(session.shown)
        assertEquals(0, session.received.size)
        assertTrue(sockets.single().isClosed)
    }

    @Test
    fun `SPEC-012 AC-6 - without an alias, or with a key that can't be read, the connection goes on without one`() {
        val computer = computer()
        val dialer = dialer(keys = { throw KeyStoreException("broken") })
        for (alias in listOf(null, "phone")) {
            open(dialer, computer.address) { Verdict.GoOn(alias) }.close()
            assertNull(computer.session().shown)
        }
    }

    @Test
    fun `SPEC-012 AC-6 - a server that asks for no key is judged when TLS ends`() {
        val computer = computer(asksForKey = false)
        val judged = CopyOnWriteArrayList<ComputerId>()
        var reads = 0
        val dialer = dialer(keys = { reads++; phone })
        open(dialer, computer.address) { judged.add(it); Verdict.GoOn("phone") }.close()
        assertNull(computer.session().shown)
        assertEquals(listOf(computer.id), judged)
        assertThrows(IOException::class.java) { open(dialer, computer.address) { judged.add(it); Verdict.Stop } }
        assertEquals(0, computer.session().received.size)
        assertEquals(listOf(computer.id, computer.id), judged)
        assertEquals(0, reads)
    }

    /** A resumed session would skip the certificate, and the judge with it. */
    @Test
    fun `SPEC-012 AC-6 - every connection sees the certificate and asks again`() {
        val computer = computer(greeting = Ping(1))
        var judged = 0
        val dialer = dialer()
        repeat(2) {
            val link = open(dialer, computer.address) { judged++; Verdict.GoOn("phone") }
            // Reading lets in a session ticket, if the computer sends one.
            assertEquals(Ping(1), link.receive())
            link.close()
            assertEquals(phone.certificate, computer.session().shown)
        }
        assertEquals(2, judged)
    }

    @Test
    fun `SPEC-002 - only TLS 1_3`() {
        val computer = computer(version = "TLSv1.2")
        var judged = 0
        assertThrows(IOException::class.java) { open(dialer(), computer.address) { judged++; Verdict.GoOn("phone") } }
        assertEquals(0, judged)
    }

    @Test
    fun `SPEC-001 - the link carries the protocol, gives up a silent read and ends one when closed`() {
        val computer = computer(greeting = Ping(7))
        val link = open(dialer(), computer.address) { Verdict.GoOn(null) }
        assertEquals(Ping(7), link.receive())
        link.send(Ping(42))
        link.setReadTimeout(200)
        assertThrows(SocketTimeoutException::class.java) { link.receive() }
        link.setReadTimeout(0)
        val reading = CompletableFuture.supplyAsync { runCatching { link.receive() } }
        Thread.sleep(200)
        link.close()
        assertNull(reading.get(5, TimeUnit.SECONDS).getOrNull())
        assertArrayEquals(encode(Ping(42)), computer.session().received)
    }

    @Test
    fun `SPEC-012 AC-35 AC-36 - a network that Android refuses is left for the default way, on a new socket`() {
        val computer = computer()
        val sockets = CopyOnWriteArrayList<Watched>()
        val dialer = dialer(bind = { _, _ -> throw SocketException("EPERM") }, sockets = sockets)
        val link = open(dialer, computer.address, Route.Through(7)) { Verdict.GoOn("phone") }
        assertEquals(Route.Default, link.route)
        assertEquals(2, sockets.size)
        assertTrue(sockets.first().isClosed)
        link.close()
        assertEquals(phone.certificate, computer.session().shown)
    }

    @Test
    fun `SPEC-012 AC-35 - the socket is tied to the network before it connects, and the link says it left by it`() {
        val computer = computer()
        val bound = CopyOnWriteArrayList<Pair<Long, Boolean>>()
        val sockets = CopyOnWriteArrayList<Watched>()
        val dialer = dialer(bind = { socket, handle -> bound.add(handle to socket.isConnected) }, sockets = sockets)
        val link = open(dialer, computer.address, Route.Through(7)) { Verdict.GoOn(null) }
        assertEquals(Route.Through(7), link.route)
        assertEquals(listOf(7L to false), bound)
        assertEquals(1, sockets.size)
        link.close()
    }

    @Test
    fun `SPEC-012 AC-14 - a silent computer doesn't keep the connection open`() {
        ServerSocket(0, 50, LOOPBACK).use { silent ->
            val sockets = CopyOnWriteArrayList<Watched>()
            val dialer = TlsDialer({ phone }, newSocket = { Watched().also(sockets::add) }, readTimeoutMs = 500)
            val start = System.nanoTime()
            assertThrows(IOException::class.java) {
                open(dialer, "127.0.0.1:${silent.localPort}") { Verdict.GoOn(null) }
            }
            assertTrue(System.nanoTime() - start < TimeUnit.SECONDS.toNanos(5))
            assertTrue(sockets.single().isClosed)
        }
    }

    @Test
    fun `SPEC-012 AC-12 - cancelling before TCP closes the socket at once, and nothing connects`() {
        val computer = computer()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val sockets = CopyOnWriteArrayList<Watched>()
        val dialer = dialer(
            bind = { _, _ ->
                entered.countDown()
                release.await(10, TimeUnit.SECONDS)
            },
            sockets = sockets,
        )
        val job = scope.launch { dialer.open(computer.address, Route.Through(7), 5_000) { Verdict.GoOn("phone") } }
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        job.cancel()
        eventually { sockets.single().isClosed }
        release.countDown()
        join(job)
        assertEquals(0, computer.handshakes.get())
        assertNull(computer.sessions.poll(300, TimeUnit.MILLISECONDS))
    }

    @Test
    fun `SPEC-012 AC-12 - cancelling in the middle of TCP closes the socket, which ends the connect`() {
        val stuck = object : Watched() {
            val connecting = CountDownLatch(1)
            private val closed = CountDownLatch(1)

            override fun connect(endpoint: SocketAddress?, timeout: Int) {
                connecting.countDown()
                if (closed.await(30, TimeUnit.SECONDS)) throw SocketException("closed")
            }

            override fun close() {
                super.close()
                closed.countDown()
            }
        }
        val dialer = TlsDialer({ phone }, newSocket = { stuck })
        val job = scope.launch { dialer.open("127.0.0.1:9", Route.Default, 30_000) { Verdict.GoOn(null) } }
        assertTrue(stuck.connecting.await(5, TimeUnit.SECONDS))
        job.cancel()
        join(job)
        assertTrue(stuck.isClosed)
    }

    @Test
    fun `SPEC-012 AC-12 - cancelling during TLS only shuts the connection down, and its own thread closes it`() {
        val silent = Silent().also(opened::add)
        val sockets = CopyOnWriteArrayList<Watched>()
        val dialer = dialer(sockets = sockets)
        val job = scope.launch { dialer.open(silent.address, Route.Default, 30_000) { Verdict.GoOn(null) } }
        assertTrue(silent.hello.await(5, TimeUnit.SECONDS))
        job.cancel()
        join(job)
        assertTrue(silent.ended.await(5, TimeUnit.SECONDS))
        val socket = sockets.single()
        assertTrue(socket.wasShutDown.get())
        assertEquals(setOf(socket.connectedBy.get()), socket.closedBy.toSet())
        assertTrue(socket.isClosed)
    }

    @Test
    fun `SPEC-012 AC-12 - cancelling while the judge decides ends the connection at once, and no key leaves`() {
        val computer = computer()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val sockets = CopyOnWriteArrayList<Watched>()
        val dialer = dialer(sockets = sockets)
        val job = scope.launch {
            dialer.open(computer.address, Route.Default, 30_000) {
                entered.countDown()
                release.await(10, TimeUnit.SECONDS)
                Verdict.GoOn("phone")
            }
        }
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        job.cancel()
        // The computer sees the end while the judge is still deciding.
        assertNull(computer.session().shown)
        release.countDown()
        join(job)
        val socket = sockets.single()
        assertEquals(setOf(socket.connectedBy.get()), socket.closedBy.toSet())
        assertTrue(socket.isClosed)
    }

    /** Cancelled between the end of TLS and the caller getting the link: nobody else would close it. */
    @Test
    fun `SPEC-012 AC-12 - a link that is ready when the cancellation comes is closed`() {
        val computer = computer()
        val sockets = CopyOnWriteArrayList<Watched>()
        val dialer = dialer(sockets = sockets)
        val caller = Executors.newSingleThreadExecutor()
        val busy = CountDownLatch(1)
        val job = CoroutineScope(caller.asCoroutineDispatcher()).launch {
            dialer.open(computer.address, Route.Default, 5_000) { Verdict.GoOn("phone") }
        }
        // Holds the thread of the caller, so that the link waits to be handed over.
        caller.execute { busy.await(10, TimeUnit.SECONDS) }
        eventually { computer.handshakes.get() == 1 }
        Thread.sleep(200)
        job.cancel()
        busy.countDown()
        join(job)
        assertTrue(sockets.single().isClosed)
        caller.shutdown()
    }

    @Test
    fun `SPEC-012 AC-6 - connections at the same time show each computer its own key`() {
        val first = computer(identity("first"))
        val second = computer(identity("second"))
        val keys = mapOf("for first" to identity("phone 1"), "for second" to identity("phone 2"))
        val together = CyclicBarrier(2)
        val threads = ConcurrentHashMap.newKeySet<Thread>()
        val dialer = dialer(keys = { keys.getValue(it) })
        val judge = { id: ComputerId ->
            threads.add(Thread.currentThread())
            together.await(10, TimeUnit.SECONDS)
            Verdict.GoOn(if (id == first.id) "for first" else "for second")
        }
        val links = runBlocking {
            listOf(first, second)
                .map { async(Dispatchers.Default) { dialer.open(it.address, Route.Default, 5_000, judge) } }
                .awaitAll()
        }
        assertEquals(listOf(first.id, second.id), links.map { it.computer })
        links.forEach(Link::close)
        assertEquals(keys.getValue("for first").certificate, first.session().shown)
        assertEquals(keys.getValue("for second").certificate, second.session().shown)
        assertEquals(2, threads.size)
    }

    private fun dialer(
        keys: (String) -> KeyStore.PrivateKeyEntry = { phone },
        bind: (Socket, Long) -> Unit = { _, _ -> error("no network in this test") },
        sockets: MutableList<Watched> = CopyOnWriteArrayList(),
    ) = TlsDialer(keys, bind, newSocket = { Watched().also(sockets::add) })

    protected fun open(
        dialer: TlsDialer,
        address: String,
        route: Route = Route.Default,
        judge: (ComputerId) -> Verdict,
    ): Link = runBlocking { dialer.open(address, route, 5_000, judge) }.also { opened.add(Closeable(it::close)) }

    internal fun computer(
        identity: KeyStore.PrivateKeyEntry = identity("computer"),
        asksForKey: Boolean = true,
        version: String = "TLSv1.3",
        greeting: Message? = null,
    ) = Computer(identity, asksForKey, version, greeting).also(opened::add)

    private fun join(job: Job) = runBlocking { withTimeout(5_000) { job.join() } }
}

class TlsDialerTest : TlsDialerContract() {
    @Test
    fun `the phone speaks the TLS of the JVM`() =
        assertEquals("SunJSSE", SSLContext.getInstance("TLSv1.3").provider.name)

    companion object {
        /** Robolectric leaves its providers, Android's TLS among them, in the JVM of the classes that ran before. */
        @BeforeClass
        @JvmStatic
        fun onlyTheJdk() = listOf("Conscrypt", "BC").forEach(Security::removeProvider)
    }
}

/** With Conscrypt, the TLS of Android, which Robolectric puts first. */
@RunWith(RobolectricTestRunner::class)
class TlsDialerConscryptTest : TlsDialerContract() {
    @Test
    fun `the phone speaks the TLS of Android`() =
        assertEquals("Conscrypt", SSLContext.getInstance("TLSv1.3").provider.name)

    @Test
    @Config(shadows = [RecordingNetwork::class])
    fun `SPEC-012 AC-35 - by default the socket is tied to Android's network, by the handle that Android informs`() {
        RecordingNetwork.bound.clear()
        val computer = computer()
        val handle = ShadowNetwork.newInstance(7).networkHandle
        val link = open(TlsDialer({ phone }), computer.address, Route.Through(handle)) { Verdict.GoOn(null) }
        assertEquals(Route.Through(handle), link.route)
        assertEquals(handle, RecordingNetwork.bound.single().first)
    }

    companion object {
        /**
         * The computers of the tests speak the TLS of the JVM, which can't start with Android's provider in front: it
         * fails on the binary curves. It is started without it, once.
         */
        @BeforeClass
        @JvmStatic
        fun startTheJdkTls() {
            val android = Security.getProvider("Conscrypt")
            val position = Security.getProviders().indexOf(android) + 1
            Security.removeProvider("Conscrypt")
            Class.forName("sun.security.ssl.SignatureScheme", true, null)
            android?.let { Security.insertProviderAt(it, position) }
        }
    }
}

private val LOOPBACK: InetAddress = InetAddress.getByName("127.0.0.1")

/** A socket that says who did what to it. */
private open class Watched : Socket() {
    val connectedBy = AtomicReference<Thread>()
    val closedBy = CopyOnWriteArrayList<Thread>()
    val wasShutDown = AtomicBoolean()

    override fun connect(endpoint: SocketAddress?, timeout: Int) {
        connectedBy.set(Thread.currentThread())
        super.connect(endpoint, timeout)
    }

    override fun shutdownInput() {
        wasShutDown.set(true)
        super.shutdownInput()
    }

    override fun close() {
        closedBy.add(Thread.currentThread())
        super.close()
    }
}

/** A computer of the tests: a TLS server that keeps what the phone showed and sent. */
internal class Computer(
    identity: KeyStore.PrivateKeyEntry,
    asksForKey: Boolean,
    version: String,
    private val greeting: Message?,
) : Closeable {
    class Session(val shown: Certificate?, val received: ByteArray)

    val id = ComputerId.of(MessageDigest.getInstance("SHA-256").digest(identity.certificate.encoded))

    /** Connections whose TLS handshake ended. */
    val handshakes = AtomicInteger()

    /** One for each connection, once it ended. */
    val sessions = LinkedBlockingQueue<Session>()
    private val listener: SSLServerSocket

    val address: String

    init {
        val context = SSLContext.getInstance("TLSv1.3", "SunJSSE")
        context.init(arrayOf(Shows(identity)), arrayOf(TakesAny), null)
        listener = context.serverSocketFactory.createServerSocket(0, 50, LOOPBACK) as SSLServerSocket
        listener.wantClientAuth = asksForKey
        listener.enabledProtocols = arrayOf(version)
        address = "127.0.0.1:${listener.localPort}"
        thread(isDaemon = true) {
            while (true) {
                val socket = runCatching { listener.accept() as SSLSocket }.getOrNull() ?: break
                thread(isDaemon = true) { serve(socket) }
            }
        }
    }

    private fun serve(socket: SSLSocket) {
        var shown: Certificate? = null
        val received = ByteArrayOutputStream()
        runCatching {
            socket.use {
                it.soTimeout = 10_000
                it.startHandshake()
                handshakes.incrementAndGet()
                shown = runCatching { it.session.peerCertificates.first() }.getOrNull()
                greeting?.let { message -> FrameWriter(it.outputStream).write(message) }
                it.inputStream.copyTo(received)
            }
        }
        sessions.add(Session(shown, received.toByteArray()))
    }

    fun session(): Session = checkNotNull(sessions.poll(5, TimeUnit.SECONDS)) { "no connection ended" }

    override fun close() = listener.close()
}

/** A computer that takes the connection and never says anything. */
private class Silent : Closeable {
    private val listener = ServerSocket(0, 50, LOOPBACK)
    val address = "127.0.0.1:${listener.localPort}"
    val hello = CountDownLatch(1)
    val ended = CountDownLatch(1)

    init {
        thread(isDaemon = true) {
            runCatching {
                listener.accept().use { socket ->
                    val input = socket.getInputStream()
                    while (input.read() >= 0) hello.countDown()
                }
            }
            ended.countDown()
        }
    }

    override fun close() = listener.close()
}

private class Shows(private val identity: KeyStore.PrivateKeyEntry) : X509ExtendedKeyManager() {
    override fun chooseServerAlias(keyType: String?, issuers: Array<out Principal>?, socket: Socket?) =
        if (keyType == "EC") "computer" else null

    override fun getCertificateChain(alias: String?): Array<X509Certificate> =
        arrayOf(identity.certificate as X509Certificate)

    override fun getPrivateKey(alias: String?): PrivateKey = identity.privateKey

    override fun getServerAliases(keyType: String?, issuers: Array<out Principal>?): Array<String>? = null

    override fun getClientAliases(keyType: String?, issuers: Array<out Principal>?): Array<String>? = null

    override fun chooseClientAlias(types: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?) =
        null
}

private object TakesAny : X509TrustManager {
    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit

    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}

/**
 * An EC P-256 key with a certificate that it signs itself, in the DER of RFC 5280: the JDK has no public way to make
 * one.
 */
private fun identity(name: String): KeyStore.PrivateKeyEntry {
    val keys = KeyPairGenerator.getInstance("EC")
        .apply { initialize(ECGenParameterSpec("secp256r1")) }
        .generateKeyPair()
    val ecdsaWithSha256 = byteArrayOf(0x2a, 0x86.toByte(), 0x48, 0xce.toByte(), 0x3d, 0x04, 0x03, 0x02)
    val algorithm = der(0x30, der(0x06, ecdsaWithSha256))
    val commonName = der(0x06, byteArrayOf(0x55, 0x04, 0x03))
    val subject = der(0x30, der(0x31, der(0x30, commonName, der(0x0c, name.toByteArray()))))
    val validity = der(0x30, der(0x17, "250101000000Z".toByteArray()), der(0x17, "450101000000Z".toByteArray()))
    // Version 1: serial number, algorithm, issuer, validity, subject and public key.
    val body = der(0x30, der(0x02, byteArrayOf(1)), algorithm, subject, validity, subject, keys.public.encoded)
    val signature = Signature.getInstance("SHA256withECDSA").run {
        initSign(keys.private)
        update(body)
        sign()
    }
    val certificate = der(0x30, body, algorithm, der(0x03, byteArrayOf(0) + signature))
    val factory = CertificateFactory.getInstance("X.509", "SUN")
    return KeyStore.PrivateKeyEntry(keys.private, arrayOf(factory.generateCertificate(certificate.inputStream())))
}

private fun der(tag: Int, vararg content: ByteArray): ByteArray {
    val body = content.fold(ByteArray(0), ByteArray::plus)
    val length = when {
        body.size < 0x80 -> byteArrayOf(body.size.toByte())
        body.size < 0x100 -> byteArrayOf(0x81.toByte(), body.size.toByte())
        else -> byteArrayOf(0x82.toByte(), (body.size shr 8).toByte(), body.size.toByte())
    }
    return byteArrayOf(tag.toByte()) + length + body
}
