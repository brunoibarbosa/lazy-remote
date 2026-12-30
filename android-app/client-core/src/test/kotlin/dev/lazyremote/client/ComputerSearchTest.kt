package dev.lazyremote.client

import dev.lazyremote.protocol.SEARCH_NONCE_BYTES
import dev.lazyremote.protocol.SearchAnswer
import dev.lazyremote.protocol.SearchQuestion
import dev.lazyremote.protocol.decodeSearchQuestion
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals

private val FINGERPRINT = ByteArray(32) { it.toByte() }
private val KNOWN = ComputerId.of(FINGERPRINT)
private const val SOURCE = "192.168.0.77"
private val ANYWHERE = listOf(Destination(Route.Default, null, "255.255.255.255", 47_321))
private val WIFI = LocalNetworks(
    listOf(PhoneNetwork(1, NetworkKind.WIFI, "wlan0", listOf(LocalAddress("192.168.0.5", 24, "192.168.0.255")))),
    emptyList(),
)

/** A search of which the test sees what it sends, with a clock of its own. */
private class SearchBench(private val now: () -> Long) {
    val askedAtMs = mutableListOf<Long>()
    val nonces = mutableListOf<ByteArray>()
    private var made = 0

    val search = ComputerSearch(
        sender = { datagram, _ ->
            askedAtMs += now()
            nonces += checkNotNull(decodeSearchQuestion(datagram)).nonce
        },
        clock = { now() },
        newNonce = {
            made++
            ByteArray(SEARCH_NONCE_BYTES) { made.toByte() }
        },
        isKnown = { it == KNOWN },
    )

    fun ask() = search.ask(ANYWHERE)

    /** A valid answer to the last question. */
    fun answer(port: Int = 47_321, nonce: ByteArray = nonces.last(), fingerprint: ByteArray = FINGERPRINT) =
        SearchAnswer(nonce, port, fingerprint).encode()

    fun receive(datagram: ByteArray = answer(), from: String = SOURCE) = search.received(datagram, from)
}

@OptIn(ExperimentalCoroutinesApi::class)
class ComputerSearchTest {

    /** Everything that [bench] finds from now on. */
    private fun TestScope.found(bench: SearchBench): List<Found> {
        val found = mutableListOf<Found>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { bench.search.found.toList(found) }
        return found
    }

    /** SPEC-012 AC-34. */
    @Test
    fun `an answer that counts is the computer at the IP it came from, with the port it says`() = runTest {
        val bench = SearchBench { currentTime }
        val found = found(bench)
        bench.ask()

        bench.receive(bench.answer(port = 5_000))

        assertEquals(listOf(Found(KNOWN, "$SOURCE:5000")), found)
    }

    /** SPEC-012 AC-33: size, magic, version, port, nonce and identity. */
    @Test
    fun `what is not a valid answer to a question is ignored`() = runTest {
        val bench = SearchBench { currentTime }
        val found = found(bench)
        bench.ask()
        val valid = bench.answer()
        fun changed(at: Int, value: Int) = valid.copyOf().also { it[at] = value.toByte() }

        listOf(
            ByteArray(0),
            valid.copyOf(20),
            valid.copyOf(54),
            valid.copyOf(56),
            changed(0, 'X'.code),
            changed(4, 2),
            changed(21, 0).also { it[22] = 0 },
            bench.answer(nonce = ByteArray(SEARCH_NONCE_BYTES) { 99 }),
            bench.answer(fingerprint = ByteArray(32)),
            SearchQuestion(bench.nonces.last()).encode(),
        ).forEach { bench.receive(it) }

        assertEquals(emptyList(), found)
        bench.receive(valid)
        assertEquals(1, found.size)
    }

    /** SPEC-012 AC-33: the edges of the private and local ranges of SPEC-001. */
    @Test
    fun `only an answer from a private or local origin counts`() = runTest {
        val bench = SearchBench { currentTime }
        val found = found(bench)
        val accepted = listOf(
            "10.0.0.0", "10.255.255.255", "172.16.0.0", "172.31.255.255", "192.168.0.0", "192.168.255.255",
            "169.254.0.0", "169.254.255.255", "127.0.0.1", "fe80:0:0:0:0:0:0:1", "fd00:0:0:0:0:0:0:1",
        )
        val refused = listOf(
            "9.255.255.255", "11.0.0.0", "172.15.255.255", "172.32.0.0", "192.167.255.255", "192.169.0.0",
            "169.253.255.255", "169.255.0.0", "100.64.0.1", "8.8.8.8", "255.255.255.255",
            "2001:db8:0:0:0:0:0:1", "desktop", "",
        )

        for (from in accepted + refused) {
            bench.ask()
            bench.receive(from = from)
        }

        assertEquals(accepted.size, found.size, "${found.map { it.address }}")
    }

    /** SPEC-012 AC-33. */
    @Test
    fun `only the answers to a question of the last 10 s count`() = runTest {
        var timeMs = 0L
        val bench = SearchBench { timeMs }
        val found = found(bench)
        bench.ask()

        timeMs = 10_000
        bench.receive()
        assertEquals(1, found.size)

        timeMs = 10_001
        bench.receive()
        assertEquals(1, found.size)
    }

    /** SPEC-012 AC-33. */
    @Test
    fun `each question has a nonce of its own, and the answers of all the recent ones count`() = runTest {
        var timeMs = 0L
        val bench = SearchBench { timeMs }
        val found = found(bench)
        bench.ask()
        timeMs = 5_000
        bench.ask()

        val (first, second) = bench.nonces
        assertNotEquals(first.toList(), second.toList())
        bench.receive(bench.answer(nonce = first))
        bench.receive(bench.answer(nonce = second))
        assertEquals(2, found.size)

        timeMs = 12_000
        bench.receive(bench.answer(nonce = first))
        bench.receive(bench.answer(nonce = second))
        assertEquals(3, found.size)
    }

    /** SPEC-012 AC-33. */
    @Test
    fun `a question takes 64 datagrams, also the ones that are not valid`() = runTest {
        val bench = SearchBench { currentTime }
        val found = found(bench)
        bench.ask()
        val noPort = bench.answer().also {
            it[21] = 0
            it[22] = 0
        }

        repeat(60) { bench.receive(noPort) }
        bench.receive(from = "8.8.8.8")
        bench.receive(bench.answer(fingerprint = ByteArray(32)))
        bench.receive(bench.answer().copyOf(60))
        // Another nonce is not of this question.
        repeat(10) { bench.receive(bench.answer(nonce = ByteArray(SEARCH_NONCE_BYTES) { 99 })) }
        bench.receive()
        assertEquals(1, found.size, "the 64th")

        bench.receive()
        assertEquals(1, found.size, "the 65th")

        bench.ask()
        repeat(65) { bench.receive() }
        assertEquals(65, found.size)
    }

    /** SPEC-012 AC-31. */
    @Test
    fun `nothing is asked when there is nowhere to ask`() {
        val bench = SearchBench { 0 }

        bench.search.ask(emptyList())

        assertEquals(emptyList(), bench.askedAtMs)
    }

    /** SPEC-012 AC-30. */
    @Test
    fun `the home screen asks as it appears, when a network comes back and every 5 s, while in sight`() = runTest {
        val bench = SearchBench { currentTime }
        val networkReturned = MutableSharedFlow<Unit>()
        val screen = launch { bench.search.askWhileInSight(networkReturned) { ANYWHERE } }

        delay(12_000)
        networkReturned.emit(Unit)
        delay(11_000)
        screen.cancel()
        delay(20_000)

        assertEquals(listOf(0L, 5_000L, 10_000L, 12_000L, 17_000L, 22_000L), bench.askedAtMs)
    }

    /** SPEC-012 AC-31: no local network or no known computer, and nothing leaves. */
    @Test
    fun `the home screen asks nothing while there is nowhere to ask`() = runTest {
        val bench = SearchBench { currentTime }
        var destinations = emptyList<Destination>()
        val screen = launch { bench.search.askWhileInSight(MutableSharedFlow()) { destinations } }

        delay(7_000)
        destinations = ANYWHERE
        delay(4_000)
        screen.cancel()

        assertEquals(listOf(10_000L), bench.askedAtMs)
    }

    /** SPEC-012 AC-31, AC-32. */
    @Test
    fun `a former address adds its port, and nothing is asked without known computers`() {
        assertEquals(emptyList(), WIFI.questionDestinations(emptyList(), emptyList()))

        val destinations = WIFI.questionDestinations(listOf("192.168.0.10:5000"), listOf("192.168.0.30:6000"))

        val broadcasts = destinations.filter { it.host.endsWith(".255") }
        assertEquals(setOf(47_321, 5_000, 6_000), broadcasts.map { it.port }.toSet())
        val straight = listOf(Destination(Route.Through(1), null, "192.168.0.10", 5_000))
        assertEquals(straight, destinations - broadcasts.toSet())
        assertEquals(
            listOf("255.255.255.255", "192.168.0.255").size,
            WIFI.questionDestinations(emptyList(), listOf("192.168.0.30:47321")).size,
        )
    }

    /** SPEC-012 AC-12, AC-13: the question of an attempt finds a computer that moved, and it is connected to. */
    @Test
    fun `an attempt finds by asking a computer that moved`() = runTest {
        val saved = "192.168.0.10:47321"
        val dialer = FakeDialer { currentTime }
        dialer.peers["$SOURCE:47321"] = Peer.Answers(KNOWN)
        lateinit var search: ComputerSearch
        search = ComputerSearch(
            sender = { datagram, _ ->
                val nonce = checkNotNull(decodeSearchQuestion(datagram)).nonce
                launch {
                    delay(50)
                    search.received(SearchAnswer(nonce, 47_321, FINGERPRINT).encode(), SOURCE)
                }
            },
            clock = { currentTime },
            newNonce = { ByteArray(SEARCH_NONCE_BYTES) },
            isKnown = { it == KNOWN },
        )
        val race = ConnectionRace(
            dialer = dialer,
            found = search.found,
            ask = { search.ask(WIFI.questionDestinations(listOf(saved), emptyList())) },
            routeTo = WIFI::routeTo,
            isKnown = { it == KNOWN },
            isAuthorized = { true },
            ownerOf = { null },
            chooseKey = { _, _ -> "its key" },
        )

        val result = race.run(Goal.Known(KNOWN, listOf(saved), setOf(saved)), 5_000)

        val link = assertIs<RaceResult.Won>(result).link
        assertEquals("$SOURCE:47321", link.address)
        assertEquals(Route.Through(1), link.route)
    }
}
