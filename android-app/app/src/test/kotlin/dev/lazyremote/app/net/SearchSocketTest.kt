package dev.lazyremote.app.net

import android.os.Looper
import dev.lazyremote.client.Destination
import dev.lazyremote.client.Route
import java.io.Closeable
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetwork

/** The datagrams of the search (SPEC-012, "Procura na rede") between sockets on 127.0.0.1. */
class SearchSocketTest {
    private val computer = Answering()
    private val made = CopyOnWriteArrayList<Breakable>()
    private val searches = mutableListOf<SearchSocket>()

    /** What waits for the main thread of the tests, which [hear] runs. */
    private val posted = LinkedBlockingQueue<Runnable>()
    private val heard = mutableListOf<Pair<ByteArray, String>>()

    @After
    fun closeAll() {
        searches.forEach(SearchSocket::close)
        computer.close()
    }

    @Test
    fun `SPEC-012 - the question leaves, and the answer comes back on the main thread with who sent it`() {
        search().send(QUESTION, listOf(to()))
        val question = computer.question()
        assertArrayEquals(QUESTION, question.data.copyOf(question.length))
        computer.answer(question, datagram(55, 7))
        val delivery = checkNotNull(posted.poll(5, TimeUnit.SECONDS))
        assertTrue(heard.isEmpty())
        delivery.run()
        val (answer, from) = heard.single()
        assertArrayEquals(datagram(55, 7), answer)
        assertEquals("127.0.0.1", from)
    }

    @Test
    fun `SPEC-012 AC-33 - a datagram without the size of an answer doesn't leave the read thread`() {
        search().send(QUESTION, listOf(to()))
        val question = computer.question()
        listOf(0, 54, 56, 500, 55).forEach { computer.answer(question, datagram(it)) }
        hear(1)
        assertEquals(55, heard.single().first.size)
        assertNull(posted.poll(300, TimeUnit.MILLISECONDS))
    }

    @Test
    fun `SPEC-012 AC-33 - at most 64 answers of a socket reach the receiver after each question`() {
        val search = search()
        for (question in 1..2) {
            search.send(QUESTION, listOf(to()))
            val asked = computer.question()
            repeat(100) { computer.answer(asked, datagram(55, it)) }
            hear(64 * question)
            assertNull(posted.poll(300, TimeUnit.MILLISECONDS))
        }
    }

    @Test
    fun `SPEC-012 AC-35 - one socket for each way out, tied to its network`() {
        val bound = CopyOnWriteArrayList<Long>()
        val search = search(bind = { _, handle -> bound.add(handle) })
        val ways = listOf(to(), to(Route.Through(1)), to(Route.Through(2)), to(from = "127.0.0.1"))
        repeat(2) { search.send(QUESTION, ways) }
        val ports = List(8) { computer.question().port }
        assertEquals(4, ports.toSet().size)
        assertEquals(4, made.size)
        assertEquals(listOf(1L, 2L), bound)
    }

    @Test
    fun `SPEC-012 AC-36 - a network that Android refuses is left for the default way`() {
        val search = search(bind = { _, _ -> throw IOException("EPERM") })
        search.send(QUESTION, listOf(to(Route.Through(7)), to()))
        assertEquals(computer.question().port, computer.question().port)
        assertEquals(2, made.size)
        assertTrue(made.first().isClosed)
    }

    @Test
    fun `SPEC-012 AC-36 - a socket by which nothing leaves any more gives way to a new one at once`() {
        val isGone = AtomicBoolean()
        val search = search(bind = { _, _ -> if (isGone.get()) throw IOException("ENONET") })
        search.send(QUESTION, listOf(to(Route.Through(7))))
        computer.question()
        // The network goes while its socket is still open.
        isGone.set(true)
        made.single().isBroken = true
        search.send(QUESTION, listOf(to(Route.Through(7))))
        val from = computer.question().port
        assertEquals(made.last().localPort, from)
        assertEquals(listOf(true, true, false), made.map { it.isClosed })
    }

    @Test
    fun `SPEC-012 - a socket by which nothing left isn't kept open`() {
        search().send(QUESTION, listOf(to(port = 0)))
        eventually { made.singleOrNull()?.isClosed == true }
    }

    @Test
    fun `SPEC-012 AC-32 - a way or a destination that fails doesn't stop the others`() {
        // No interface has 192.0.2.1, nothing is sent to port 0, and a socket on 127.0.0.1 doesn't reach ::1.
        search().send(QUESTION, listOf(to(from = "192.0.2.1"), to(port = 0), to(host = "::1"), to()))
        assertEquals(64, computer.question().length)
    }

    @Test
    fun `SPEC-012 - send() doesn't wait for the network`() {
        val release = CountDownLatch(1)
        val search = search(bind = { _, _ -> release.await(10, TimeUnit.SECONDS) })
        val start = System.nanoTime()
        repeat(2) { search.send(QUESTION, listOf(to(Route.Through(7)))) }
        assertTrue(System.nanoTime() - start < TimeUnit.SECONDS.toNanos(2))
        release.countDown()
        computer.question()
    }

    @Test
    fun `SPEC-012 - a socket stays while it is asked through, and closes itself after`() {
        val search = search(keepMs = 2_000)
        repeat(2) {
            search.send(QUESTION, listOf(to()))
            computer.question()
            Thread.sleep(1_100)
        }
        assertEquals(1, made.size)
        assertFalse(made.single().isClosed)
        eventually { made.single().isClosed }
        search.send(QUESTION, listOf(to()))
        computer.question()
        assertEquals(2, made.size)
    }

    @Test
    fun `SPEC-012 - close() closes every socket now, and a later send does nothing`() {
        val search = search()
        search.send(QUESTION, listOf(to(), to(from = "127.0.0.1")))
        repeat(2) { computer.question() }
        search.close()
        eventually { made.all { it.isClosed } }
        search.send(QUESTION, listOf(to()))
        assertThrows(SocketTimeoutException::class.java) { computer.question(waitMs = 300) }
        assertEquals(2, made.size)
    }

    @Test
    fun `SPEC-012 - close() while a question waits to leave opens nothing for what comes after`() {
        val release = CountDownLatch(1)
        val search = search(bind = { _, _ -> release.await(10, TimeUnit.SECONDS) })
        search.send(QUESTION, listOf(to(Route.Through(7))))
        search.close()
        search.send(QUESTION, listOf(to()))
        release.countDown()
        computer.question()
        eventually { made.all { it.isClosed } }
        assertThrows(SocketTimeoutException::class.java) { computer.question(waitMs = 300) }
        assertEquals(1, made.size)
    }

    private fun search(
        bind: (DatagramSocket, Long) -> Unit = { _, _ -> error("no network in this test") },
        keepMs: Long = 60_000,
    ) = SearchSocket(
        received = { datagram, from -> heard.add(datagram to from) },
        main = { posted.add(it) },
        bind = bind,
        openSocket = { from -> Breakable(from ?: "127.0.0.1").also { made.add(it) } },
        keepMs = keepMs,
    ).also(searches::add)

    private fun to(
        route: Route = Route.Default,
        from: String? = null,
        host: String = "127.0.0.1",
        port: Int = computer.port,
    ) = Destination(route, from, host, port)

    /** Runs what waits for the main thread until [count] answers were heard. */
    private fun hear(count: Int) {
        while (heard.size < count) checkNotNull(posted.poll(5, TimeUnit.SECONDS)) { "no answer" }.run()
    }
}

/** What only Android has: its network and its main thread. */
@RunWith(RobolectricTestRunner::class)
class SearchSocketAndroidTest {
    @Test
    @Config(shadows = [RecordingNetwork::class])
    fun `SPEC-012 AC-35 - the socket is tied to Android's network, and the answers come on its main thread`() {
        val looper = shadowOf(Looper.getMainLooper())
        looper.idle()
        RecordingNetwork.bound.clear()
        val heard = mutableListOf<String>()
        val handle = ShadowNetwork.newInstance(7).networkHandle
        Answering().use { computer ->
            SearchSocket(
                received = { _, from -> heard.add(from) },
                openSocket = { DatagramSocket(InetSocketAddress("127.0.0.1", 0)) },
            ).use { search ->
                search.send(QUESTION, listOf(Destination(Route.Through(handle), null, "127.0.0.1", computer.port)))
                computer.answer(computer.question(), datagram(55))
                eventually { !looper.isIdle }
                assertTrue(heard.isEmpty())
                looper.idle()
                assertEquals(listOf("127.0.0.1"), heard)
                assertEquals(handle, RecordingNetwork.bound.single().first)
            }
        }
    }
}

/** A socket by which nothing leaves once it is broken, as when its network is gone. */
private class Breakable(from: String) : DatagramSocket(InetSocketAddress(from, 0)) {
    @Volatile
    var isBroken = false

    override fun send(packet: DatagramPacket) {
        if (isBroken) throw IOException("ENONET")
        super.send(packet)
    }
}

private val QUESTION = ByteArray(64) { it.toByte() }

private fun datagram(size: Int, fill: Int = 1) = ByteArray(size) { fill.toByte() }

/** A computer of the tests that hears the questions and answers them. */
private class Answering : Closeable {
    private val socket = DatagramSocket(InetSocketAddress("127.0.0.1", 0))
    val port = socket.localPort

    fun question(waitMs: Int = 5_000): DatagramPacket {
        socket.soTimeout = waitMs
        return DatagramPacket(ByteArray(256), 256).also(socket::receive)
    }

    fun answer(question: DatagramPacket, datagram: ByteArray) =
        socket.send(DatagramPacket(datagram, datagram.size, question.socketAddress))

    override fun close() = socket.close()
}
