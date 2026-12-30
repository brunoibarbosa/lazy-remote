package dev.lazyremote.client

import dev.lazyremote.protocol.AuthRejectReason
import dev.lazyremote.protocol.AuthRejected
import dev.lazyremote.protocol.AuthorizedRequest
import dev.lazyremote.protocol.Close
import dev.lazyremote.protocol.Codec
import dev.lazyremote.protocol.Hello
import dev.lazyremote.protocol.Message
import dev.lazyremote.protocol.PROTOCOL_VERSION
import dev.lazyremote.protocol.PairRequest
import dev.lazyremote.protocol.ProtocolException
import dev.lazyremote.protocol.ResumeRequest
import dev.lazyremote.protocol.Role
import dev.lazyremote.protocol.SearchAnswer
import dev.lazyremote.protocol.SessionAccepted
import dev.lazyremote.protocol.TruncatedFrameException
import dev.lazyremote.protocol.decodeSearchQuestion
import java.io.IOException
import java.nio.ByteBuffer
import java.time.ZoneOffset
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.assertIs
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.withContext

/** 2026-12-26 14:30 UTC. */
internal const val WALL_START = 1_798_295_400_000L

internal val WIFI_ADDRESS = LocalAddress("192.168.0.50", 24, "192.168.0.255")

internal fun wifiNetwork(handle: Long = 1) = PhoneNetwork(handle, NetworkKind.WIFI, "wlan0", listOf(WIFI_ADDRESS))

/** What a computer of the tests does with a request. */
internal sealed interface Reply {
    class Send(val message: Message) : Reply

    /** The connection ends, or is cut in the middle of a message, before the answer. */
    data object Eof : Reply
    data object Cut : Reply

    /** What cannot be read. */
    data object Garbled : Reply

    /** Nothing comes, ever. */
    data object Never : Reply
}

/** A computer of the tests, which answers as the host does (SPEC-001 and SPEC-011). */
internal class FakeComputer(private val number: Int, var name: String = "") {
    val fingerprint = ByteArray(32) { number.toByte() }
    val id = ComputerId.of(fingerprint)
    var pin = "123456"

    /** Whether a pairing puts the key of the phone on its list. */
    var authorizesOnPairing = true
    val authorizedKeys = mutableSetOf<String>()
    var version = PROTOCOL_VERSION
    var codecs = listOf(Codec.H264, Codec.JPEG)

    /** Of the session in course. */
    var token: ByteArray? = null
        private set
    private var isAuthorizedSession = false
    private var sessions = 0

    /** What it does with the next requests instead of what it would, one each. */
    val next = ArrayDeque<Reply>()

    fun hello(): Reply = Reply.Send(Hello(version, Role.HOST, codecs))

    fun answer(request: Message, key: String?): Reply = next.removeFirstOrNull() ?: Reply.Send(decide(request, key))

    fun rejects(reason: AuthRejectReason, retryAfterMs: Long = 0) {
        next += Reply.Send(AuthRejected(reason, retryAfterMs))
    }

    /** Ends the session without a word, as after its window. */
    fun forgetsSession() {
        token = null
    }

    private fun decide(request: Message, key: String?): Message = when (request) {
        is PairRequest ->
            if (request.pin != pin) {
                AuthRejected(AuthRejectReason.PIN_INVALID, 0)
            } else {
                if (authorizesOnPairing && key != null) authorizedKeys += key
                accept(key != null && key in authorizedKeys)
            }
        AuthorizedRequest ->
            if (key != null && key in authorizedKeys) {
                accept(true)
            } else {
                AuthRejected(AuthRejectReason.PIN_REQUIRED, 0)
            }
        is ResumeRequest ->
            if (token?.contentEquals(request.token) == true) {
                accept(isAuthorizedSession)
            } else {
                AuthRejected(AuthRejectReason.TOKEN_INVALID, 0)
            }
        else -> error("a computer was not asked for $request")
    }

    private fun accept(authorized: Boolean): SessionAccepted {
        sessions++
        val new = ByteArray(32) { if (it == 0) number.toByte() else (sessions + it).toByte() }
        token = new
        isAuthorizedSession = authorized
        return SessionAccepted(new, HEARTBEAT_MS, SESSION_TIMEOUT_MS, 30_000, authorized, name)
    }

    companion object {
        const val HEARTBEAT_MS = 2_000
        const val SESSION_TIMEOUT_MS = 6_000
    }
}

/** What is at an address. */
internal sealed interface Spot {
    data class Refused(val afterMs: Long = 0) : Spot

    /** TCP that never completes. */
    data object Silent : Spot

    /**
     * A computer that proves who it is after [proofMs], is ready [readyMs] later and takes [answerMs] to answer the
     * authentication.
     */
    data class At(
        val computer: FakeComputer,
        val proofMs: Long = 10,
        val readyMs: Long = 10,
        val answerMs: Long = 10,
    ) : Spot
}

/** A connection that was opened, and what became of it. */
internal class Socket(val address: String, val route: Route, val connectTimeoutMs: Int, val openedAtMs: Long) {
    var computer: FakeComputer? = null

    /** The key of the phone that the computer saw. */
    var key: String? = null
    var wasLetThrough = false
    var closedAtMs: Long? = null
    var readTimeoutMs: Int? = null
    val sent = mutableListOf<Message>()

    val isClosed get() = closedAtMs != null
}

/** A question of the search that left the phone. */
internal class Asked(val atMs: Long, val nonce: ByteArray, val to: List<Destination>)

/** The computers and the network of the tests, on virtual time. */
@OptIn(ExperimentalCoroutinesApi::class)
internal class World(private val test: TestScope, private val io: CoroutineDispatcher) {
    val spots = mutableMapOf<String, Spot>()
    val sockets = mutableListOf<Socket>()

    /** Which computers answer the search, and the address that each one answers from. */
    val answering = mutableMapOf<FakeComputer, String>()
    var searchDelayMs = 100L
    val questions = mutableListOf<Asked>()
    private var nonces = 0

    /** The way a connection really leaves by, for when Android doesn't take the one that was asked. */
    var actualRoute: (Route) -> Route = { it }

    /** Run when a computer gets a request, on the thread of what blocks, before it answers. */
    var onRequest: (Socket, Message) -> Unit = { _, _ -> }

    /** Run when a connection is allowed to go on, with the key of the phone, and when an answer reaches it. */
    var onLetThrough: (Socket) -> Unit = {}
    var onReply: (Socket, Message) -> Unit = { _, _ -> }

    /** The connections that were judged, in that order. */
    val judged = mutableListOf<Socket>()

    /** Run when the phone has kept what an accepted session brought. */
    var onKept: () -> Unit = {}

    lateinit var search: ComputerSearch

    val open get() = sockets.filterNot { it.isClosed }.map { it.address }
    val dialed get() = sockets.map { it.address }

    /** What left the phone for [computer], whatever the connection. */
    fun received(computer: FakeComputer): List<Message> =
        sockets.filter { it.computer === computer }.flatMap { it.sent }

    fun requests(computer: FakeComputer): List<Message> = received(computer).filterNot { it is Hello || it is Close }

    fun nonce(): ByteArray = ByteBuffer.allocate(16).putInt(++nonces).array()

    val sender = SearchSender { datagram, to ->
        val nonce = checkNotNull(decodeSearchQuestion(datagram)).nonce
        questions += Asked(test.currentTime, nonce, to)
        answering.toMap().forEach { (computer, address) ->
            test.backgroundScope.launch {
                delay(searchDelayMs)
                answer(computer, address, nonce)
            }
        }
    }

    fun answer(computer: FakeComputer, address: String, nonce: ByteArray = questions.last().nonce) {
        val at = checkNotNull(parseAddress(address))
        search.received(SearchAnswer(nonce, at.port, computer.fingerprint).encode(), at.host)
    }

    val dialer = Dialer { address, route, connectTimeoutMs, judge ->
        val socket = Socket(address, route, connectTimeoutMs, test.currentTime)
        sockets += socket
        try {
            open(socket, judge)
        } catch (e: Throwable) {
            close(socket)
            throw e
        }
    }

    private suspend fun open(socket: Socket, judge: (ComputerId) -> Verdict): Link =
        when (val spot = spots[socket.address] ?: Spot.Refused()) {
            is Spot.Refused -> {
                delay(spot.afterMs)
                throw IOException("refused")
            }
            Spot.Silent -> awaitCancellation()
            is Spot.At -> {
                delay(spot.proofMs)
                socket.computer = spot.computer
                // As in TLS: off the main thread.
                val verdict = withContext(io) { judge(spot.computer.id) }
                judged += socket
                if (verdict !is Verdict.GoOn) throw IOException("turned down")
                socket.wasLetThrough = true
                socket.key = verdict.keyAlias
                onLetThrough(socket)
                delay(spot.readyMs)
                WorldLink(socket, spot.computer, actualRoute(socket.route), spot.answerMs)
            }
        }

    private fun close(socket: Socket) {
        if (!socket.isClosed) socket.closedAtMs = test.currentTime
    }

    /**
     * What runs the talk before the session, with what [abortable] does: a computer that takes its time, or never
     * answers, and a talk that is given up.
     */
    val converse: suspend (Link, () -> Unit, () -> Handshake) -> Handshake = { link, giveUp, talk ->
        try {
            delay((link as WorldLink).answerMs)
            try {
                withContext(io) { talk() }
            } catch (e: NothingComes) {
                awaitCancellation()
            }
        } catch (e: CancellationException) {
            giveUp()
            throw e
        }
    }

    private class NothingComes : IOException("nothing comes")

    inner class WorldLink(
        val socket: Socket,
        val fake: FakeComputer,
        override val route: Route,
        val answerMs: Long,
    ) : Link {
        override val computer get() = fake.id
        override val address get() = socket.address
        private val inbox = ArrayDeque<Reply>()

        override fun send(message: Message) {
            if (socket.isClosed) throw IOException("closed")
            socket.sent += message
            when (message) {
                is Hello -> inbox += fake.hello()
                is PairRequest, is ResumeRequest, AuthorizedRequest -> {
                    onRequest(socket, message)
                    inbox += fake.answer(message, socket.key)
                }
                else -> Unit
            }
        }

        override fun receive(): Message? {
            if (socket.isClosed) throw IOException("closed")
            return when (val next = inbox.removeFirstOrNull() ?: Reply.Never) {
                is Reply.Send -> next.message.also { onReply(socket, it) }
                Reply.Eof -> null
                Reply.Cut -> throw TruncatedFrameException("cut")
                Reply.Garbled -> throw ProtocolException("garbled")
                Reply.Never -> throw NothingComes()
            }
        }

        override fun setReadTimeout(ms: Int) {
            socket.readTimeoutMs = ms
            onKept()
        }

        override fun close() = close(socket)
    }
}

/** The dispatcher of what blocks, on the virtual time of the test, which tells whether something runs on it. */
internal class MarkedDispatcher(private val under: CoroutineDispatcher) : CoroutineDispatcher() {
    var isRunning = false
        private set

    private var held: MutableList<Pair<CoroutineContext, Runnable>>? = null

    val isHolding get() = held != null

    /** What blocks waits from now on. */
    fun hold() {
        if (held == null) held = mutableListOf()
    }

    /** What waited runs, the newest first: the threads of Android keep no order. */
    fun release() {
        val waiting = held ?: return
        held = null
        waiting.asReversed().forEach { (context, block) -> dispatch(context, block) }
    }

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        held?.let {
            it += context to block
            return
        }
        under.dispatch(context) {
            isRunning = true
            try {
                block.run()
            } finally {
                isRunning = false
            }
        }
    }
}

/** The vault of the phone, which notes what was done with the keys, and where. */
internal class WatchedVault(private val vault: FakeVault, private val io: MarkedDispatcher) : KeyVault {
    val log = mutableListOf<String>()
    val onMain = mutableListOf<String>()

    private fun note(what: String) {
        log += what
        if (!io.isRunning) onMain += what
    }

    override fun create(alias: String) {
        note("create $alias")
        vault.create(alias)
    }

    override fun testSignature(alias: String) {
        note("sign $alias")
        vault.testSignature(alias)
    }

    override fun delete(alias: String) {
        note("delete $alias")
        vault.delete(alias)
    }
}

/** What the app would do with the session. */
internal class FakeHost : SessionHost {
    val calls = mutableListOf<String>()
    var link: World.WorldLink? = null
    var accepted: SessionAccepted? = null

    override fun connected(link: Link, accepted: SessionAccepted, resumed: Boolean) {
        this.link = link as World.WorldLink
        this.accepted = accepted
        calls += if (resumed) "resumed" else "connected"
    }

    override fun dropped() {
        calls += "dropped"
    }

    override fun ended() {
        calls += "ended"
    }

    override fun farewell(link: Link, message: Close) {
        calls += "farewell ${message.reason}"
        runCatching { link.send(message) }.onFailure { calls += "farewell lost" }
        link.close()
    }
}

/** A phone with the flow and everything it uses, on virtual time. */
@OptIn(ExperimentalCoroutinesApi::class)
internal class Phone(
    private val test: TestScope,
    val storage: FakeStorage = FakeStorage(),
    val keyStore: FakeVault = FakeVault(),
    /** What stands between the app and its preferences. */
    preferences: (FakeStorage) -> KeyValueStorage = { it },
    /** The scope of the screen that owns the flow. */
    scope: CoroutineScope = test.backgroundScope,
) {
    val io = MarkedDispatcher(StandardTestDispatcher(test.testScheduler))
    val world = World(test, io)
    val vault = WatchedVault(keyStore, io)
    private val clock = Clock { test.currentTime }
    private val wallClock = { WALL_START + test.currentTime }
    val computers = KnownComputers(preferences(storage), wallClock)
    private var aliases = 0
    val phoneKeys = PhoneKeys(computers, vault) { "key-${++aliases}" }
    val search = ComputerSearch(world.sender, clock, world::nonce) { computers.find(it) != null }
    val connector = Connector(
        computers,
        phoneKeys,
        world.dialer,
        search,
        io,
        setOf(Codec.H264, Codec.JPEG),
        clock,
        { test.currentTime * 1_000 },
        world.converse,
    )
    val list = ComputerList(computers, clock, wallClock) { ZoneOffset.UTC }
    val host = FakeHost()
    val flow: ConnectFlow

    init {
        world.search = search
        flow = ConnectFlow(scope, connector, list, host, { "Celular de teste" })
    }

    val now get() = test.currentTime

    fun settle() = test.runCurrent()

    fun pass(ms: Long) {
        test.advanceTimeBy(ms)
        test.runCurrent()
    }

    /** The app on screen, with Wi-Fi. */
    fun start() {
        flow.foreground(true)
        wifi()
    }

    fun wifi(handle: Long = 1) {
        flow.networksChanged(listOf(wifiNetwork(handle)), emptyList())
        settle()
    }

    fun noNetwork() {
        flow.networksChanged(emptyList(), emptyList())
        settle()
    }

    /** A computer that this phone entered before; [authorized], it has the key of the phone on its list. */
    fun knows(computer: FakeComputer, vararg addresses: String, authorized: Boolean = true) {
        if (addresses.isEmpty()) error("a computer is saved with an address")
        addresses.reversed().forEach { computers.sessionAccepted(computer.id, it, computer.name, authorized) }
        val alias = "saved-${computer.id.hex.take(2)}"
        computers.setKey(KeySlot.Own(computer.id), alias)
        keyStore.keys += alias
        if (authorized) computer.authorizedKeys += alias
    }

    inline fun <reified T : ConnectView> view(): T = assertIs<T>(flow.view.value)

    val home get() = view<ConnectView.Home>()
    val pinScreen get() = view<ConnectView.Pin>()

    fun row(computer: FakeComputer) = flow.rows.value.single { it.id == computer.id }

    fun tap(computer: FakeComputer) {
        flow.connectTo(computer.id)
        settle()
    }

    fun type(address: String) {
        flow.open(HomePage.ADDRESS)
        flow.typeAddress(address)
        flow.confirmAddress()
        settle()
    }

    fun scan(content: String) {
        flow.open(HomePage.SCANNER)
        flow.qrScanned(content)
        settle()
    }

    fun enterPin(pin: String = "123456") {
        flow.typePin(pin)
        flow.confirmPin()
        settle()
    }

    /** To the session of [computer] at [address], by the typed address and its PIN. */
    fun pair(computer: FakeComputer, address: String) {
        world.spots[address] = Spot.At(computer)
        type(address)
        enterPin(computer.pin)
        pass(100)
        check(flow.view.value is ConnectView.InSession) { "no session: ${flow.view.value}" }
    }
}
