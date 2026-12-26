package dev.lazyremote.client

import dev.lazyremote.protocol.Message
import java.io.IOException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay

/** What is at an address, for the connections of the tests. */
internal sealed interface Peer {
    /** The connection is refused after a while. */
    data class Refuses(val afterMs: Long = 0) : Peer

    /** TCP that never completes. */
    data object Silent : Peer

    /**
     * A computer that proves to be [id] after [proofMs] and, let through, is ready [readyMs] later, unless it drops the
     * connection by then.
     */
    data class Answers(
        val id: ComputerId,
        val proofMs: Long = 10,
        val readyMs: Long = 10,
        val dropsAfterKey: Boolean = false,
    ) : Peer

    /** One whose certificate is only checked as the connection is being closed, as a thread of TLS can do. */
    data class ProvesAsItCloses(val id: ComputerId) : Peer
}

/** A connection that was opened, and what became of it. */
internal class FakeSocket(val address: String, val route: Route, val connectTimeoutMs: Int, val openedAtMs: Long) {
    var verdict: Verdict? = null
    var computer: ComputerId? = null
    var closedAtMs: Long? = null

    val isClosed get() = closedAtMs != null
    val isLetThrough get() = verdict is Verdict.GoOn
}

/** The [Dialer] of the tests, on virtual time: what is at each address is in [peers], and nothing is at the others. */
internal class FakeDialer(private val now: () -> Long) : Dialer {
    val peers = mutableMapOf<String, Peer>()
    val sockets = mutableListOf<FakeSocket>()

    /** The connections that were judged, in that order. */
    val judged = mutableListOf<FakeSocket>()

    /** The judge of each connection, so that a test can ask it again when it is too late. */
    val judges = mutableListOf<(ComputerId) -> Verdict>()

    /** The way a connection really leaves by, for when Android doesn't take the one that was asked. */
    var actualRoute: (Route) -> Route = { it }

    /** Runs just before a link that is ready is handed to the race. */
    var beforeReady: () -> Unit = {}

    override suspend fun open(
        address: String,
        route: Route,
        connectTimeoutMs: Int,
        judge: (ComputerId) -> Verdict,
    ): Link {
        val socket = FakeSocket(address, route, connectTimeoutMs, now())
        sockets += socket
        judges += judge
        try {
            when (val peer = peers[address] ?: Peer.Refuses()) {
                is Peer.Refuses -> {
                    delay(peer.afterMs)
                    throw IOException("refused")
                }
                Peer.Silent -> awaitCancellation()
                is Peer.ProvesAsItCloses -> try {
                    awaitCancellation()
                } finally {
                    socket.computer = peer.id
                    socket.verdict = judge(peer.id)
                }
                is Peer.Answers -> {
                    delay(peer.proofMs)
                    socket.computer = peer.id
                    socket.verdict = judge(peer.id)
                    judged += socket
                    if (socket.verdict == Verdict.Stop) throw IOException("turned down")
                    delay(peer.readyMs)
                    if (peer.dropsAfterKey) throw IOException("dropped")
                    beforeReady()
                    return FakeLink(socket, peer.id, actualRoute(route), ::close)
                }
            }
        } catch (e: Throwable) {
            close(socket)
            throw e
        }
    }

    private fun close(socket: FakeSocket) {
        if (!socket.isClosed) socket.closedAtMs = now()
    }
}

internal class FakeLink(
    private val socket: FakeSocket,
    override val computer: ComputerId,
    override val route: Route,
    private val closing: (FakeSocket) -> Unit,
) : Link {
    override val address get() = socket.address

    override fun send(message: Message): Unit = error("a race sends nothing of the protocol")

    override fun receive(): Message? = null

    override fun setReadTimeout(ms: Int) = Unit

    override fun close() = closing(socket)
}
