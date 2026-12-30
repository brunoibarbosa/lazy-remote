package dev.lazyremote.app.net

import android.net.Network
import android.os.Handler
import android.os.Looper
import dev.lazyremote.client.Destination
import dev.lazyremote.client.Route
import dev.lazyremote.client.SearchSender
import dev.lazyremote.protocol.SEARCH_ANSWER_BYTES
import java.io.Closeable
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.Executor
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/** How long a socket stays open after its last question: a later answer to it is worth nothing (SPEC-012). */
private const val KEEP_MS = 10_000L

/** Answers of a socket that reach the receiver after each question, so that a flood doesn't take the main thread. */
private const val MAX_ANSWERS = 64

/**
 * The datagrams of the search (SPEC-012): one UDP socket for each way out, which takes the answers to its questions and
 * hands them to [received] on [main], with the IPv4 address they came from. Nothing goes to the log.
 *
 * [bind] ties a socket to the network with a handle, and [openSocket] makes one on the address of an interface, or on
 * any.
 */
class SearchSocket(
    private val received: (datagram: ByteArray, from: String) -> Unit,
    private val main: Executor = mainThread(),
    private val bind: (DatagramSocket, Long) -> Unit = { socket, handle ->
        Network.fromNetworkHandle(handle).bindSocket(socket)
    },
    private val openSocket: (from: String?) -> DatagramSocket = ::udpSocket,
    private val keepMs: Long = KEEP_MS,
) : SearchSender, Closeable {
    // Everything is sent from this thread, off the main one; it also closes the sockets that nobody asks through.
    private val worker = ScheduledThreadPoolExecutor(1) { Thread(it, "lazy-remote-search").apply { isDaemon = true } }
        .apply { removeOnCancelPolicy = true }

    // Only the worker touches them.
    private val ways = HashMap<Way, Open>()
    private var closed = false

    private data class Way(val route: Route, val from: String?)

    private class Open(val socket: DatagramSocket) {
        /** How many more answers reach the receiver until the next question. */
        val room = AtomicInteger()
        var expiry: ScheduledFuture<*>? = null
    }

    override fun send(datagram: ByteArray, to: List<Destination>) {
        val question = datagram.copyOf()
        val destinations = to.toList()
        // After close() the worker takes nothing more, and whoever asks must not fail for that.
        runCatching { worker.execute { if (!closed) ask(question, destinations) } }
    }

    private fun ask(question: ByteArray, to: List<Destination>) {
        to.groupBy { Way(it.route, it.from) }.forEach { (way, destinations) ->
            // A socket of an earlier question may be of a network that is gone: a new one still finds a way out.
            val kept = ways[way]
            if (kept != null && ask(kept, question, destinations)) return@forEach
            runCatching { openFor(way) }.getOrNull()?.let { ask(it, question, destinations) }
        }
    }

    /** Whether the question left by [open] to any of them. If not, the socket is of no use, and goes. */
    private fun ask(open: Open, question: ByteArray, to: List<Destination>): Boolean {
        open.room.set(MAX_ANSWERS)
        val sent = to.count { destination ->
            runCatching {
                val host = InetAddress.getByName(destination.host)
                open.socket.send(DatagramPacket(question, question.size, host, destination.port))
            }.isSuccess
        }
        if (sent == 0) {
            forget(open)
            return false
        }
        open.expiry?.cancel(false)
        open.expiry = worker.schedule({ forget(open) }, keepMs, TimeUnit.MILLISECONDS)
        return true
    }

    /** The socket of [way], made when none is open. A network that Android refuses is left for the default way. */
    private fun openFor(way: Way): Open {
        ways[way]?.takeUnless { it.socket.isClosed }?.let { return it }
        val socket = openSocket(way.from)
        try {
            socket.broadcast = true
            if (way.route is Route.Through) bind(socket, way.route.handle)
        } catch (e: Exception) {
            socket.close()
            if (way.route is Route.Through) return openFor(way.copy(route = Route.Default))
            throw e
        }
        val open = Open(socket)
        ways[way] = open
        thread(name = "lazy-remote-search-read", isDaemon = true) { read(open) }
        return open
    }

    /** Reads until the socket closes. Only a datagram with the size of an answer leaves this thread. */
    private fun read(open: Open) {
        // One byte more than an answer: DatagramPacket cuts what doesn't fit, and a longer datagram must not pass.
        val buffer = ByteArray(SEARCH_ANSWER_BYTES + 1)
        while (true) {
            val packet = DatagramPacket(buffer, buffer.size)
            if (runCatching { open.socket.receive(packet) }.isFailure) break
            if (packet.length != SEARCH_ANSWER_BYTES) continue
            val from = (packet.address as? Inet4Address)?.hostAddress ?: continue
            if (open.room.getAndDecrement() <= 0) continue
            val answer = buffer.copyOf(SEARCH_ANSWER_BYTES)
            main.execute { received(answer, from) }
        }
        // Nobody reads it any more: the next question opens another.
        open.socket.close()
    }

    private fun forget(open: Open) {
        open.expiry?.cancel(false)
        open.socket.close()
        ways.values.remove(open)
    }

    /** Closes every socket now. */
    override fun close() {
        // The worker ends itself: shut down from outside, older Androids drop the tasks that still wait.
        runCatching {
            worker.execute {
                closed = true
                ways.values.toList().forEach(::forget)
                worker.shutdown()
            }
        }
    }
}

private fun mainThread(): Executor {
    val handler = Handler(Looper.getMainLooper())
    return Executor { handler.post(it) }
}

private fun udpSocket(from: String?): DatagramSocket =
    if (from == null) DatagramSocket() else DatagramSocket(InetSocketAddress(from, 0))
