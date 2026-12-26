package dev.lazyremote.app

import android.app.Application
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import dev.lazyremote.app.net.capabilitiesOf
import dev.lazyremote.app.net.linksOf
import dev.lazyremote.client.ComputerId
import dev.lazyremote.client.Destination
import dev.lazyremote.client.Dialer
import dev.lazyremote.client.KeyVault
import dev.lazyremote.client.Link
import dev.lazyremote.client.PhoneInterface
import dev.lazyremote.client.Route
import dev.lazyremote.client.SearchSender
import dev.lazyremote.client.Verdict
import dev.lazyremote.client.parseAddress
import dev.lazyremote.protocol.AuthRejectReason
import dev.lazyremote.protocol.AuthRejected
import dev.lazyremote.protocol.AuthorizedRequest
import dev.lazyremote.protocol.Codec
import dev.lazyremote.protocol.Hello
import dev.lazyremote.protocol.Message
import dev.lazyremote.protocol.PROTOCOL_VERSION
import dev.lazyremote.protocol.PairRequest
import dev.lazyremote.protocol.Ping
import dev.lazyremote.protocol.Pong
import dev.lazyremote.protocol.ResumeRequest
import dev.lazyremote.protocol.Role
import dev.lazyremote.protocol.SearchAnswer
import dev.lazyremote.protocol.SessionAccepted
import dev.lazyremote.protocol.decodeSearchQuestion
import java.io.IOException
import java.net.SocketTimeoutException
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowNetwork

/** Lets the main thread run what is due, with the time going by, until [condition] holds. */
internal fun waitFor(what: String, condition: () -> Boolean) {
    val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
    while (!condition()) {
        check(System.nanoTime() < end) { "it did not happen: $what" }
        advance(10)
    }
}

/** Lets [ms] go by on the clock of the phone, in short steps, so that the other threads do their part in between. */
internal fun advance(ms: Long) {
    var left = ms
    while (left > 0) {
        val step = minOf(left, 100)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(step))
        Thread.sleep(2)
        left -= step
    }
}

/**
 * A phone for a test. Its computers answer as the host does, and its search, interfaces and keys are made up, so
 * nothing reaches a real network or key. The app on it is the real one, from the view model up.
 */
internal class FakePhone {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val connectivity = shadowOf(app.getSystemService(ConnectivityManager::class.java))
    private val store = ViewModelStore()
    private val main = Handler(Looper.getMainLooper())
    private val computers = CopyOnWriteArrayList<FakeComputer>()
    private val links = CopyOnWriteArrayList<FakeLink>()
    private val searched = CopyOnWriteArrayList<FakeComputer>()

    /** The keys that are in the phone. */
    val keys: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** The addresses that a connection was opened to. */
    val dialed = CopyOnWriteArrayList<String>()

    /** Where each question of the search went. */
    val questions = CopyOnWriteArrayList<List<Destination>>()

    @Volatile
    var interfaces = emptyList<PhoneInterface>()

    /** How many times the interfaces were read. */
    val readings = AtomicInteger()

    private val adapters = PhoneAdapters(
        keyVault = object : KeyVault {
            override fun create(alias: String) {
                keys += alias
            }

            override fun testSignature(alias: String) = check(alias in keys)

            override fun delete(alias: String) {
                keys -= alias
            }
        },
        dialer = Dialer { address, route, _, judge -> open(address, route, judge) },
        searchSender = { received -> SearchSender { datagram, to -> ask(received, datagram, to) } },
        interfaces = {
            readings.incrementAndGet()
            interfaces
        },
    )

    init {
        connectivity.clearAllNetworks()
    }

    /** A computer at [address], with the certificate of [number]. */
    fun computer(number: Int, address: String) = FakeComputer(number, address).also(computers::add)

    /** Takes [computer] off the network: its address refuses connections until another takes it. */
    fun unplug(computer: FakeComputer) {
        computers -= computer
    }

    fun plug(computer: FakeComputer) {
        computers += computer
    }

    /** [computer] answers the search from now on, from the address it has. */
    fun answersSearch(computer: FakeComputer) {
        searched += computer
    }

    /** The view model of the app, made as the activity makes it, on this phone. */
    fun viewModel(): SessionViewModel = ViewModelProvider(
        store,
        viewModelFactory { initializer { SessionViewModel(app, adapters) } },
    )[SessionViewModel::class.java]

    /** The app is closed for good. */
    fun closeApp() = store.clear()

    /** Ends what a test left, so that no thread of it stays waiting. */
    fun close() {
        closeApp()
        links.forEach(FakeLink::close)
    }

    /** A connection to [computer] that nothing opened. */
    fun link(
        computer: FakeComputer,
        address: String = computer.address,
        route: Route = Route.Default,
        key: String? = null,
    ) = FakeLink(computer, address, route, key).also(links::add)

    /** A Wi-Fi network comes up with the phone at [address], and Android tells of it. */
    fun wifiUp(id: Int = 1, address: String = "192.168.0.50") {
        val network = network(id)
        val capabilities = capabilitiesOf(NetworkCapabilities.TRANSPORT_WIFI)
        val properties = linksOf("wlan0", address to 24)
        connectivity.addNetwork(network, null)
        connectivity.setNetworkCapabilities(network, capabilities)
        connectivity.setLinkProperties(network, properties)
        connectivity.networkCallbacks.toList().forEach {
            it.onCapabilitiesChanged(network, capabilities)
            it.onLinkPropertiesChanged(network, properties)
        }
    }

    fun wifiDown(id: Int = 1) {
        connectivity.removeNetwork(network(id))
        connectivity.networkCallbacks.toList().forEach { it.onLost(network(id)) }
    }

    fun network(id: Int): Network = ShadowNetwork.newInstance(id)

    private suspend fun open(address: String, route: Route, judge: (ComputerId) -> Verdict): Link {
        dialed += address
        val computer = computers.find { it.address == address } ?: throw IOException("refused")
        // As in TLS: off the main thread.
        val verdict = withContext(Dispatchers.IO) { judge(computer.id) }
        if (verdict !is Verdict.GoOn) throw IOException("turned down")
        return link(computer, address, route, verdict.keyAlias).also { computer.links += it }
    }

    private fun ask(received: (ByteArray, String) -> Unit, datagram: ByteArray, to: List<Destination>) {
        questions += to
        val nonce = checkNotNull(decodeSearchQuestion(datagram)).nonce
        searched.forEach { computer ->
            val at = checkNotNull(parseAddress(computer.address))
            // As the real search does: the answer comes later, on the main thread.
            main.post { received(SearchAnswer(nonce, at.port, computer.fingerprint).encode(), at.host) }
        }
    }
}

/** A computer of a test, which answers as the host does (SPEC-001 and SPEC-011). */
internal class FakeComputer(number: Int, var address: String) {
    val fingerprint = ByteArray(32) { number.toByte() }
    val id = ComputerId.of(fingerprint)
    val name = "PC-$number"
    val pin = "123456"

    /** Whether a pairing puts the key of the phone on its list, for it to come back without a PIN. */
    var authorizesOnPairing = true

    /** What it says in place of its `Hello`, when there is something else to say. */
    var greeting: Message? = null

    /** What it answers the next request for a session with, instead of what it would. */
    @Volatile
    var nextAnswer: Message? = null

    /** The silence that it tells the phone to take for a drop. No test lasts as long as this one. */
    var timeoutMs = 60_000

    private val authorized: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private var token: ByteArray? = null
    private var sessions = 0

    /** Every connection that reached it, in order. */
    val links = CopyOnWriteArrayList<FakeLink>()
    val link: FakeLink get() = links.last()

    /** While set, it takes a request for a session and says nothing. */
    @Volatile
    var isSilent = false

    /** While set, it says nothing during a session. */
    @Volatile
    var isMute = false

    /** Run as the phone keeps a session that it accepted, on the thread that keeps it. */
    @Volatile
    var onKept: () -> Unit = {}

    @Synchronized
    fun answer(message: Message, from: FakeLink) {
        when (message) {
            is Hello -> from.push(greeting ?: Hello(PROTOCOL_VERSION, Role.HOST, listOf(Codec.H264, Codec.JPEG)))
            is PairRequest, AuthorizedRequest, is ResumeRequest ->
                if (!isSilent) from.push(nextAnswer?.also { nextAnswer = null } ?: decide(message, from.key))
            is Ping -> if (!isMute) from.push(Pong(message.sentUs, message.sentUs))
            else -> Unit
        }
    }

    private fun decide(request: Message, key: String?): Message = when {
        request is PairRequest && request.pin != pin -> AuthRejected(AuthRejectReason.PIN_INVALID, 0)
        request is PairRequest -> {
            if (authorizesOnPairing && key != null) authorized += key
            accept(key)
        }
        request is ResumeRequest && token?.contentEquals(request.token) != true ->
            AuthRejected(AuthRejectReason.TOKEN_INVALID, 0)
        request is AuthorizedRequest && (key == null || key !in authorized) ->
            AuthRejected(AuthRejectReason.PIN_REQUIRED, 0)
        else -> accept(key)
    }

    private fun accept(key: String?): SessionAccepted {
        sessions++
        val new = ByteArray(32) { sessions.toByte() }
        token = new
        return SessionAccepted(new, 2_000, timeoutMs, 30_000, key != null && key in authorized, name)
    }
}

/**
 * A connection to a [FakeComputer]. As on a socket, a read waits until something comes, the connection closes or the
 * time set for it is over.
 */
internal class FakeLink(
    private val fake: FakeComputer,
    override val address: String,
    override val route: Route,
    /** The alias of the key of the phone that the computer saw, or none. */
    val key: String?,
) : Link {
    override val computer get() = fake.id

    /** What the phone wrote, in order. */
    val sent = CopyOnWriteArrayList<Message>()

    @Volatile
    var isClosed = false
        private set

    /** While set, nothing that the phone writes leaves. */
    @Volatile
    var failsWrites = false

    private val incoming = LinkedBlockingQueue<Result<Message>>()

    /** Zero for no limit. */
    @Volatile
    private var readTimeoutMs = 0

    override fun send(message: Message) {
        if (isClosed || failsWrites) throw IOException("closed")
        sent += message
        fake.answer(message, this)
    }

    override fun receive(): Message {
        val limit = if (readTimeoutMs == 0) Long.MAX_VALUE else readTimeoutMs.toLong()
        val next = incoming.poll(limit, TimeUnit.MILLISECONDS) ?: throw SocketTimeoutException("silence")
        // A failure stays for whoever reads again.
        if (next.isFailure) incoming.add(next)
        return next.getOrThrow()
    }

    fun push(message: Message) {
        incoming.add(Result.success(message))
    }

    /** The connection breaks: every read from now on fails with [error]. */
    fun breakWith(error: Exception = IOException("reset")) {
        incoming.add(Result.failure(error))
    }

    override fun setReadTimeout(ms: Int) {
        readTimeoutMs = ms
        fake.onKept()
    }

    override fun close() {
        if (isClosed) return
        isClosed = true
        incoming.clear()
        breakWith(IOException("closed"))
    }
}
