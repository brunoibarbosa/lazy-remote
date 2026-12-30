package dev.lazyremote.client

import dev.lazyremote.protocol.Message
import java.io.IOException
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

private val DESK = ComputerId("desk")
private val LAPTOP = ComputerId("laptop")
private val STRANGER = ComputerId("stranger")
private val OTHER_STRANGER = ComputerId("other stranger")

private const val HOME = "192.168.0.10:47321"
private const val SECOND = "192.168.0.11:47321"
private const val THIRD = "192.168.0.12:47321"
private const val ELSEWHERE = "192.168.0.20:47321"
private const val CABLE = "10.0.0.5:47321"

/** A race with the computers of a test, on virtual time. */
@OptIn(ExperimentalCoroutinesApi::class)
private class RaceBench(private val scope: TestScope) {
    val dialer = FakeDialer { scope.currentTime }
    val search = MutableSharedFlow<Found>(extraBufferCapacity = 64)
    val askedAtMs = mutableListOf<Long>()
    var onAsk: () -> Unit = {}
    var onStopListening: () -> Unit = {}

    /** The known computers, and whether each one authorized this phone. */
    val known = mutableMapOf(DESK to true)
    val owners = mutableMapOf<String, ComputerId>()

    /** Each time a key was asked for. */
    val keys = mutableListOf<Pair<ComputerId, String>>()
    val sightings = Sightings()

    private val race = ConnectionRace(
        dialer = dialer,
        found = search.onCompletion { onStopListening() },
        ask = {
            askedAtMs += scope.currentTime
            onAsk()
        },
        routeTo = { host -> if (host.startsWith("10.")) Route.Default else Route.Through(1) },
        isKnown = { it in known },
        isAuthorized = { known[it] == true },
        ownerOf = { owners[it] },
        chooseKey = { id, address ->
            keys += id to address
            "key of ${id.hex}"
        },
    )

    suspend fun run(goal: Goal, connectTimeoutMs: Int = 5_000): RaceResult = race.run(goal, connectTimeoutMs, sightings)

    fun answers(address: String, id: ComputerId, proofMs: Long = 10, readyMs: Long = 10) {
        dialer.peers[address] = Peer.Answers(id, proofMs, readyMs)
    }

    fun silent(address: String) {
        dialer.peers[address] = Peer.Silent
    }

    /** The search finds [id] at [address], [atMs] from now. */
    fun finds(atMs: Long, address: String, id: ComputerId = DESK) {
        scope.launch {
            delay(atMs)
            search.emit(Found(id, address))
        }
    }

    fun socket(address: String) = dialer.sockets.single { it.address == address }

    val dialed get() = dialer.sockets.map { it.address }
    val letThrough get() = dialer.sockets.filter { it.isLetThrough }.map { it.address }
    val open get() = dialer.sockets.filterNot { it.isClosed }.map { it.address }
}

private fun known(vararg addresses: String, warnsAt: Set<String> = addresses.toSet()) =
    Goal.Known(DESK, addresses.toList(), warnsAt)

private fun typed(vararg addresses: String, hasPin: Boolean = true) = Goal.Chosen(addresses.toList(), hasPin)

private fun RaceResult.link(): Link = assertIs<RaceResult.Won>(this).link

private fun assertStranger(result: RaceResult, address: String, id: ComputerId) {
    val stranger = assertIs<RaceResult.Stranger>(result)
    assertEquals(address to id, stranger.address to stranger.id)
}

/** The connections and the search are simulated (SPEC-012, AC-37). */
@OptIn(ExperimentalCoroutinesApi::class)
class ConnectionRaceTest {

    // ------------------------------------------------------------ who goes on

    /** SPEC-012 AC-6, AC-12: the key leaves by the one connection that goes on, chosen before it does. */
    @Test
    fun `of two connections to the computer only the first to prove itself gets the key`() = runTest {
        val bench = RaceBench(this)
        bench.answers(HOME, DESK, proofMs = 30)
        bench.answers(SECOND, DESK, proofMs = 20)

        val link = bench.run(known(HOME, SECOND)).link()

        assertEquals(SECOND to DESK, link.address to link.computer)
        assertEquals(listOf(SECOND), bench.letThrough)
        assertEquals(Verdict.GoOn("key of desk"), bench.socket(SECOND).verdict)
        assertEquals(listOf(DESK to SECOND), bench.keys)
        assertEquals(listOf(SECOND), bench.open)
    }

    /** SPEC-012 AC-12: the other one can prove itself at the same time; it gets no key. */
    @Test
    fun `a computer that proves itself once another connection goes on is turned down`() = runTest {
        val bench = RaceBench(this)
        bench.answers(HOME, DESK)
        bench.answers(SECOND, DESK)

        bench.run(known(HOME, SECOND))

        assertEquals(Verdict.Stop, bench.socket(SECOND).verdict)
        assertEquals(listOf(DESK to HOME), bench.keys)
    }

    /** SPEC-012 AC-12. */
    @Test
    fun `the others are closed as soon as one goes on, also the ones still in TCP`() = runTest {
        val bench = RaceBench(this)
        bench.silent(HOME)
        bench.answers(SECOND, DESK, proofMs = 100, readyMs = 1_000)

        bench.run(known(HOME, SECOND))

        assertEquals(100, bench.socket(HOME).closedAtMs)
        assertNull(bench.socket(HOME).verdict)
        assertEquals(1_100, currentTime)
    }

    /** SPEC-012 AC-6, AC-12. */
    @Test
    fun `when the connection that went on drops, no other one takes its place`() = runTest {
        val bench = RaceBench(this)
        bench.dialer.peers[HOME] = Peer.Answers(DESK, dropsAfterKey = true)
        bench.answers(SECOND, DESK, proofMs = 500)
        bench.finds(100, ELSEWHERE)

        assertSame(RaceResult.NoAnswer, bench.run(known(HOME, SECOND)))

        assertEquals(listOf(HOME), bench.letThrough)
        assertEquals(1, bench.keys.size)
        assertEquals(listOf(HOME, SECOND), bench.dialed)
        assertEquals(2_000, currentTime)
    }

    // ------------------------------------------------------------ the search

    /** SPEC-012 AC-13, AC-34: a computer that moved is entered at the address where its identity was checked. */
    @Test
    fun `a computer that moved is connected at the address the search found`() = runTest {
        val bench = RaceBench(this)
        bench.answers(ELSEWHERE, DESK)
        bench.finds(300, ELSEWHERE)

        val link = bench.run(known(HOME)).link()

        assertEquals(ELSEWHERE, link.address)
        assertEquals(320, currentTime)
    }

    /** SPEC-012 AC-13: the first question leaves only after the race is listening. */
    @Test
    fun `an answer that comes at once is not lost`() = runTest {
        val bench = RaceBench(this)
        bench.answers(ELSEWHERE, DESK)
        bench.onAsk = { bench.search.tryEmit(Found(DESK, ELSEWHERE)) }

        assertEquals(ELSEWHERE, bench.run(known(HOME)).link().address)
    }

    /** SPEC-012 AC-14. */
    @Test
    fun `an address is tried once, even if saved twice or found again after it failed`() = runTest {
        val bench = RaceBench(this)
        bench.finds(100, HOME)
        bench.finds(200, ELSEWHERE)
        bench.finds(300, ELSEWHERE)

        assertSame(RaceResult.NoAnswer, bench.run(known(HOME, HOME)))

        assertEquals(listOf(HOME, ELSEWHERE), bench.dialed)
    }

    /** SPEC-012 AC-39. */
    @Test
    fun `at most four addresses of the search come besides the saved ones, the first to answer`() = runTest {
        val bench = RaceBench(this)
        val found = (1..6).map { "192.168.0.10$it:47321" }
        bench.finds(50, HOME)
        found.forEachIndexed { index, address -> bench.finds(100L + index, address) }

        bench.run(known(HOME, SECOND))

        assertEquals(listOf(HOME, SECOND) + found.take(4), bench.dialed)
    }

    /** SPEC-012 AC-12: an answer with the identity of another computer is not for this attempt. */
    @Test
    fun `answers of other computers are not tried`() = runTest {
        val bench = RaceBench(this)
        bench.finds(100, ELSEWHERE, LAPTOP)

        bench.run(known(HOME))

        assertEquals(listOf(HOME), bench.dialed)
    }

    /** SPEC-012 AC-30. */
    @Test
    fun `an attempt with a known computer asks at 0, 500 and 1500 ms`() = runTest {
        val bench = RaceBench(this)
        bench.silent(HOME)

        bench.run(known(HOME))

        assertEquals(listOf(0L, 500L, 1_500L), bench.askedAtMs)
    }

    /** SPEC-012 AC-31. */
    @Test
    fun `an attempt that ends stops asking`() = runTest {
        val bench = RaceBench(this)
        bench.answers(HOME, DESK)

        bench.run(known(HOME))
        delay(5_000)

        assertEquals(listOf(0L), bench.askedAtMs)
    }

    /** SPEC-012 AC-16: with chosen addresses, or a screen bound to an unknown computer, the search stays out. */
    @Test
    fun `chosen and bound addresses neither ask nor take what the search finds`() = runTest {
        for (goal in listOf(typed(HOME), Goal.Bound(DESK, listOf(HOME)))) {
            val bench = RaceBench(this)
            bench.silent(HOME)
            bench.answers(ELSEWHERE, DESK)
            bench.finds(100, ELSEWHERE)

            assertSame(RaceResult.NoAnswer, bench.run(goal))

            assertEquals(listOf(HOME), bench.dialed)
            assertEquals(emptyList(), bench.askedAtMs)
        }
    }

    // ------------------------------------------------------------ the time

    /** SPEC-012 AC-14: the search has 2 s to answer, also when every address refuses at once. */
    @Test
    fun `an answer that comes after every address failed, before 2 s, is still tried`() = runTest {
        val bench = RaceBench(this)
        bench.answers(ELSEWHERE, DESK)
        bench.finds(1_999, ELSEWHERE)

        assertEquals(ELSEWHERE, bench.run(known(HOME)).link().address)
        assertEquals(2_019, currentTime)
    }

    /** SPEC-012 AC-14. */
    @Test
    fun `an attempt with nothing left fails at 2 s, and an answer after that is too late`() = runTest {
        val bench = RaceBench(this)
        bench.answers(ELSEWHERE, DESK)
        bench.finds(2_001, ELSEWHERE)

        assertSame(RaceResult.NoAnswer, bench.run(known(HOME)))

        assertEquals(2_000, currentTime)
        assertEquals(listOf(HOME), bench.dialed)
    }

    /** SPEC-012 AC-14: a computer without any address is only reached by the search. */
    @Test
    fun `a computer without addresses is waited for 2 s`() = runTest {
        val bench = RaceBench(this)

        assertSame(RaceResult.NoAnswer, bench.run(known()))

        assertEquals(2_000, currentTime)
    }

    /** SPEC-012 AC-14: 2 s is the least an attempt takes, not the time the search has. */
    @Test
    fun `an answer that comes while a connection is still being made is tried, also after 2 s`() = runTest {
        val bench = RaceBench(this)
        bench.silent(HOME)
        bench.answers(ELSEWHERE, DESK)
        bench.finds(3_000, ELSEWHERE)

        assertEquals(ELSEWHERE, bench.run(known(HOME)).link().address)
        assertEquals(3_020, currentTime)
    }

    /** SPEC-012 AC-14: 5 s to connect, or 3 s when coming back after a drop. */
    @Test
    fun `what is not ready within the time to connect is closed`() = runTest {
        for (timeout in listOf(5_000, 3_000)) {
            val bench = RaceBench(this)
            bench.silent(HOME)
            // Let through in time, but ready too late.
            bench.answers(SECOND, DESK, proofMs = timeout - 10L, readyMs = 20)
            val startedAt = currentTime

            assertSame(RaceResult.NoAnswer, bench.run(known(HOME, SECOND), timeout))

            assertEquals(startedAt + timeout, currentTime)
            assertEquals(emptyList(), bench.open)
            assertTrue(bench.dialer.sockets.all { it.connectTimeoutMs == timeout })
        }
    }

    /** SPEC-012 AC-14. */
    @Test
    fun `what is ready just in time goes on`() = runTest {
        val bench = RaceBench(this)
        bench.answers(HOME, DESK, proofMs = 4_000, readyMs = 999)

        assertEquals(HOME, bench.run(known(HOME)).link().address)
    }

    /** SPEC-012 AC-6, AC-14: the time to connect is over, and the connections are not closed yet. */
    @Test
    fun `a computer that proves itself after the time to connect gets no key`() = runTest {
        val bench = RaceBench(this)
        bench.dialer.peers[HOME] = Peer.ProvesAsItCloses(DESK)

        assertSame(RaceResult.NoAnswer, bench.run(known(HOME)))

        assertEquals(Verdict.Stop, bench.socket(HOME).verdict)
        assertEquals(emptyList(), bench.keys)
    }

    /** SPEC-002 AC-24, SPEC-012 AC-17: chosen addresses have no 2 s to wait for. */
    @Test
    fun `chosen and bound addresses that all refuse fail at once`() = runTest {
        val bench = RaceBench(this)

        assertSame(RaceResult.NoAnswer, bench.run(typed(HOME, SECOND)))
        assertSame(RaceResult.NoAnswer, bench.run(Goal.Bound(STRANGER, listOf(HOME))))

        assertEquals(0, currentTime)
    }

    // ------------------------------------------------------------ who is not the expected computer

    /** SPEC-012 AC-15: nothing goes to an unknown computer at a saved address, and it is warned about. */
    @Test
    fun `an unknown computer at a saved address of the chosen one is the warning`() = runTest {
        val bench = RaceBench(this)
        bench.answers(HOME, STRANGER)

        assertStranger(bench.run(known(HOME)), HOME, STRANGER)

        assertEquals(emptyList(), bench.letThrough)
        assertEquals(emptyList(), bench.keys)
        assertEquals(2_000, currentTime)
    }

    /** SPEC-002 AC-9: with more than one, the first that answered is the one cited. */
    @Test
    fun `the warning cites the first unknown computer that answered`() = runTest {
        val bench = RaceBench(this)
        bench.answers(HOME, STRANGER, proofMs = 30)
        bench.answers(SECOND, OTHER_STRANGER, proofMs = 20)

        assertStranger(bench.run(known(HOME, SECOND)), SECOND, OTHER_STRANGER)
        assertEquals(SECOND, bench.sightings.stranger?.address)
    }

    /** SPEC-012 AC-15. */
    @Test
    fun `the warning waits for the other addresses`() = runTest {
        val bench = RaceBench(this)
        bench.answers(HOME, STRANGER)
        bench.silent(SECOND)

        assertStranger(bench.run(known(HOME, SECOND)), HOME, STRANGER)
        assertEquals(5_000, currentTime)
    }

    /** SPEC-012 AC-15, AC-34: a false answer of the search gets nothing, and no warning either. */
    @Test
    fun `no warning when the computer is elsewhere, or the unknown one came only from the search`() = runTest {
        val elsewhere = RaceBench(this)
        elsewhere.answers(HOME, STRANGER)
        elsewhere.answers(ELSEWHERE, DESK)
        elsewhere.finds(300, ELSEWHERE)
        assertEquals(ELSEWHERE, elsewhere.run(known(HOME)).link().address)

        val falseAnswer = RaceBench(this)
        falseAnswer.answers(ELSEWHERE, STRANGER)
        falseAnswer.finds(300, ELSEWHERE)
        assertSame(RaceResult.NoAnswer, falseAnswer.run(known(HOME)))
        assertEquals(emptyList(), falseAnswer.letThrough)
    }

    /** SPEC-012 AC-15: another known computer proved who it is. */
    @Test
    fun `another known computer at a saved address is not a warning`() = runTest {
        val bench = RaceBench(this)
        bench.known[LAPTOP] = true
        bench.answers(HOME, LAPTOP)

        assertSame(RaceResult.NoAnswer, bench.run(known(HOME)))

        assertEquals(emptyList(), bench.letThrough)
        assertNull(bench.sightings.stranger)
    }

    /** SPEC-002 AC-33. */
    @Test
    fun `coming back, only the address of the session warns`() = runTest {
        val atSession = RaceBench(this)
        atSession.answers(HOME, STRANGER)
        atSession.answers(SECOND, OTHER_STRANGER, proofMs = 5)
        assertStranger(atSession.run(known(HOME, SECOND, warnsAt = setOf(HOME)), 3_000), HOME, STRANGER)

        val atAnother = RaceBench(this)
        atAnother.silent(HOME)
        atAnother.answers(SECOND, STRANGER)
        assertSame(RaceResult.NoAnswer, atAnother.run(known(HOME, SECOND, warnsAt = setOf(HOME)), 3_000))
    }

    // ------------------------------------------------------------ typed addresses and QR Codes

    /** Who is at a chosen address, in the table of SPEC-012, "Endereço digitado ou lido por QR Code". */
    private enum class There { AUTHORIZED, NOT_AUTHORIZED, UNKNOWN, NOBODY }

    /**
     * SPEC-012 AC-6, AC-16 to AC-18 and SPEC-002 AC-24: one, two and three addresses, with everybody that can be at
     * each, with and without a PIN, with none of them saved or one saved, whoever answers first.
     */
    @Test
    fun `chosen addresses follow the table of who answers`() = runTest {
        var tuples = listOf(emptyList<There>())
        repeat(3) {
            tuples = tuples.flatMap { tuple -> There.entries.map { tuple + it } }
            for (there in tuples) {
                for (hasPin in listOf(false, true)) {
                    for (saved in setOf(null, 0, there.size - 1)) {
                        for (reversed in listOf(false, true)) checkTable(there, hasPin, saved, reversed)
                    }
                }
            }
        }
    }

    private suspend fun TestScope.checkTable(there: List<There>, hasPin: Boolean, saved: Int?, reversed: Boolean) {
        val case = "$there, pin=$hasPin, saved=$saved, reversed=$reversed"
        val addresses = there.indices.map { listOf(HOME, SECOND, THIRD)[it] }
        val ids = there.mapIndexed { index, who ->
            when (who) {
                There.AUTHORIZED -> DESK
                There.NOT_AUTHORIZED -> LAPTOP
                There.UNKNOWN -> if (index == 0) STRANGER else OTHER_STRANGER
                There.NOBODY -> null
            }
        }
        val bench = RaceBench(this)
        bench.known[LAPTOP] = false
        if (saved != null) bench.owners[addresses[saved]] = DESK
        val order = if (reversed) there.indices.reversed() else there.indices.toList()
        order.forEachIndexed { turn, index ->
            val id = ids[index] ?: return@forEachIndexed
            bench.answers(addresses[index], id, proofMs = 10L * (turn + 1))
        }

        val result = bench.run(Goal.Chosen(addresses, hasPin))

        // The first to answer of those that the table lets go on.
        val winner = order.firstOrNull {
            when (there[it]) {
                There.AUTHORIZED -> true
                There.NOT_AUTHORIZED -> hasPin
                There.UNKNOWN -> hasPin && saved == null
                There.NOBODY -> false
            }
        }
        val needsPin = order.firstOrNull { !hasPin && there[it] == There.NOT_AUTHORIZED }
        val stranger = order.firstOrNull { saved != null && there[it] == There.UNKNOWN }
        when {
            winner != null -> {
                assertEquals(addresses[winner], result.link().address, case)
                assertEquals(listOf(checkNotNull(ids[winner]) to addresses[winner]), bench.keys, case)
                assertEquals(listOf(addresses[winner]), bench.letThrough, case)
                assertEquals(listOf(addresses[winner]), bench.open, case)
                return
            }
            needsPin != null -> {
                val asked = assertIs<RaceResult.NeedsPin>(result, case)
                assertEquals(LAPTOP to addresses[needsPin], asked.id to asked.address, case)
            }
            stranger != null -> assertStranger(result, addresses[stranger], checkNotNull(ids[stranger]))
            else -> assertSame(RaceResult.NoAnswer, result, case)
        }
        assertEquals(emptyList(), bench.keys, case)
        assertEquals(emptyList(), bench.letThrough, case)
        assertEquals(emptyList(), bench.open, case)
    }

    /** SPEC-012 AC-18: without a PIN only an authorized computer goes on, and it is waited for. */
    @Test
    fun `without a PIN the screen asks only after the other addresses, up to 5 s`() = runTest {
        val bench = RaceBench(this)
        bench.known[LAPTOP] = false
        bench.answers(HOME, LAPTOP)
        bench.silent(SECOND)

        assertIs<RaceResult.NeedsPin>(bench.run(typed(HOME, SECOND, hasPin = false)))
        assertEquals(5_000, currentTime)

        bench.answers(SECOND, DESK, proofMs = 4_000)
        assertEquals(SECOND, bench.run(typed(HOME, SECOND, hasPin = false)).link().address)
    }

    // ------------------------------------------------------------ the bound PIN screen

    /** SPEC-012 AC-38. */
    @Test
    fun `a screen bound to an unknown computer takes only it, and warns about nobody`() = runTest {
        val bench = RaceBench(this)
        bench.owners[HOME] = DESK
        bench.answers(HOME, OTHER_STRANGER)
        bench.answers(SECOND, DESK)
        bench.answers(THIRD, STRANGER, proofMs = 100)

        val link = bench.run(Goal.Bound(STRANGER, listOf(HOME, SECOND, THIRD))).link()

        assertEquals(THIRD, link.address)
        assertEquals(listOf(STRANGER to THIRD), bench.keys)
        assertSame(RaceResult.NoAnswer, bench.run(Goal.Bound(STRANGER, listOf(HOME, SECOND))))
        assertNull(bench.sightings.stranger)
    }

    // ------------------------------------------------------------ what was seen

    /** SPEC-012 AC-38: the screen can be bound to the computer before the connection is ready. */
    @Test
    fun `the computer is identified as soon as its certificate says who it is`() = runTest {
        val bench = RaceBench(this)
        bench.answers(HOME, STRANGER, readyMs = 1_000)

        val race = async { bench.run(typed(HOME)) }
        advanceTimeBy(11)

        assertEquals(Identified(STRANGER, HOME), bench.sightings.identified.value)
        race.cancelAndJoin()
    }

    /** SPEC-002 AC-33: the deadline of a reconnection cuts the race before its end. */
    @Test
    fun `who was seen is kept when whoever runs the race gives up`() = runTest {
        val bench = RaceBench(this)
        bench.answers(HOME, STRANGER)
        bench.silent(SECOND)

        assertNull(withTimeoutOrNull(2_500) { bench.run(known(HOME, SECOND)) })

        assertEquals(HOME, bench.sightings.stranger?.address)
        assertNull(bench.sightings.identified.value)
        assertEquals(emptyList(), bench.open)
    }

    /** SPEC-002 AC-33: what the end of a reconnection has to know, after attempts that all run out of time. */
    @Test
    fun `over the attempts of a reconnection the sightings tell whether to warn`() = runTest {
        val bench = RaceBench(this)
        bench.answers(HOME, STRANGER)
        bench.silent(SECOND)

        val link = Reconnector(ReconnectPolicy(), Clock { currentTime }).run(currentTime, onAttempt = {}) {
            (bench.run(known(HOME, SECOND, warnsAt = setOf(HOME)), 3_000) as? RaceResult.Won)?.link
        }

        assertNull(link)
        assertNull(bench.sightings.identified.value)
        assertEquals(HOME, bench.sightings.stranger?.address)
        assertEquals(emptyList(), bench.keys)
    }

    // ------------------------------------------------------------ cancelling

    /** SPEC-012 AC-6: cancelling closes every connection, and none is let through after it. */
    @Test
    fun `cancelling closes every connection and no judge says yes after it`() = runTest {
        val bench = RaceBench(this)
        bench.silent(HOME)
        bench.answers(SECOND, DESK, proofMs = 1_000)

        val race = launch { bench.run(known(HOME, SECOND, THIRD)) }
        delay(500)
        race.cancel()
        // Right away, before the race has had a turn to close anything.
        assertEquals(Verdict.Stop, bench.dialer.judges[1](DESK))
        race.join()

        assertEquals(emptyList(), bench.open)
        bench.dialer.judges.forEach { assertEquals(Verdict.Stop, it(DESK)) }
        assertEquals(emptyList(), bench.keys)
        delay(10_000)
        assertEquals(listOf(HOME, SECOND, THIRD), bench.dialed)
    }

    /** SPEC-012 AC-12: cancelling leaves nothing open. */
    @Test
    fun `a link that is ready as the race is cancelled is closed`() = runTest {
        val bench = RaceBench(this)
        bench.answers(HOME, DESK)

        val race = launch { bench.run(known(HOME)) }
        bench.dialer.beforeReady = { race.cancel() }
        race.join()

        assertEquals(1, bench.letThrough.size)
        assertEquals(emptyList(), bench.open)
    }

    /** SPEC-012 AC-12: cancelling leaves nothing open. */
    @Test
    fun `a link the race already took is closed when the cancel comes before the caller has it`() = runTest {
        val bench = RaceBench(this)
        bench.answers(HOME, DESK)
        var result: RaceResult? = null

        val race = launch { result = bench.run(known(HOME)) }
        // The last thing a race does is to stop listening to the search.
        bench.onStopListening = { race.cancel() }
        race.join()

        assertNull(result)
        assertEquals(emptyList(), bench.open)
    }

    /** SPEC-012 AC-12: cancelling leaves nothing open. */
    @Test
    fun `a link handed to the race just as it is cancelled is closed`() = runTest {
        val bench = RaceBench(this)
        bench.answers(HOME, DESK)
        val scope = this

        val race = launch { bench.run(known(HOME)) }
        // The cancel runs after the link is handed over, and before the race takes it.
        bench.dialer.beforeReady = { scope.launch { race.cancel() } }
        race.join()

        assertEquals(1, bench.letThrough.size)
        assertEquals(emptyList(), bench.open)
    }

    // ------------------------------------------------------------ the way out

    /** SPEC-012 AC-35, AC-36: each connection leaves by the way of its address, and the link says which it took. */
    @Test
    fun `each connection leaves by the route of its address`() = runTest {
        val bench = RaceBench(this)
        bench.silent(HOME)
        bench.answers(CABLE, DESK)

        val link = bench.run(known(HOME, CABLE)).link()

        assertEquals(Route.Through(1), bench.socket(HOME).route)
        assertEquals(Route.Default, bench.socket(CABLE).route)
        assertEquals(Route.Default, link.route)

        bench.answers(HOME, DESK)
        bench.dialer.actualRoute = { Route.Default }
        assertEquals(Route.Default, bench.run(known(HOME)).link().route)
    }
}

/** SPEC-012 AC-6, with the real threads that certificates are checked on. */
class ConnectionRaceThreadsTest {
    private class NoLink(override val computer: ComputerId, override val address: String) : Link {
        override val route: Route = Route.Default
        override fun send(message: Message) = Unit
        override fun receive(): Message? = null
        override fun setReadTimeout(ms: Int) = Unit
        override fun close() = Unit
    }

    private fun <T> slowly(value: T): T = value.also { Thread.sleep(1) }

    @Test
    fun `only one connection goes on when two are judged at once on different threads`() {
        // Two unknown computers at the first pairing, and the computer at two of its addresses.
        for (goal in listOf(typed(HOME, SECOND), known(HOME, SECOND))) {
            repeat(200) {
                val together = CyclicBarrier(2)
                val verdicts = ConcurrentLinkedQueue<Verdict>()
                val keys = AtomicInteger()
                val dialer = Dialer { address, _, _, judge ->
                    withContext(Dispatchers.IO) {
                        together.await(5, TimeUnit.SECONDS)
                        val stranger = if (address == HOME) STRANGER else OTHER_STRANGER
                        val id = if (goal is Goal.Known) goal.id else stranger
                        val verdict = judge(id)
                        verdicts += verdict
                        if (verdict == Verdict.Stop) throw IOException("turned down")
                        NoLink(id, address)
                    }
                }
                val race = ConnectionRace(
                    dialer = dialer,
                    found = emptyFlow(),
                    ask = {},
                    routeTo = { Route.Default },
                    isKnown = { slowly(false) },
                    isAuthorized = { false },
                    ownerOf = { null },
                    chooseKey = { _, _ ->
                        keys.incrementAndGet()
                        slowly(null)
                    },
                )

                val result = runBlocking { race.run(goal, 10_000) }

                assertEquals(1, verdicts.count { it is Verdict.GoOn }, "$goal")
                assertEquals(1, keys.get(), "$goal")
                assertIs<RaceResult.Won>(result)
            }
        }
    }
}
