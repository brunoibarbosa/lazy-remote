package dev.lazyremote.client

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.Test
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val RUNS = 4_000

private val EXPECTED = ComputerId("expected")
private val IDS = listOf(EXPECTED, ComputerId("another"), ComputerId("a third"), ComputerId("a fourth"))
private val SAVED = listOf("192.168.0.1:47321", "192.168.0.2:47321", "192.168.0.3:47321")
private val MOVED = (11..17).map { "192.168.0.$it:47321" }

/**
 * A situation drawn from a seed: who is at each address and how long each takes, what the phone knows of each
 * computer, what is looked for, what the search finds, and whether the user gives up.
 */
private class Situation(seed: Int) {
    private val random = Random(seed)

    val goal: Goal = goal()

    /** The known computers, and whether each one authorized this phone. */
    val known: Map<ComputerId, Boolean> = IDS
        .filter { random.nextBoolean() || (goal is Goal.Known && it == EXPECTED) }
        .associateWith { random.nextBoolean() }

    /** The computer saved at an address, for the warning of a chosen one. */
    val owners: Map<String, ComputerId> =
        known.keys.filter { random.nextInt(3) == 0 }.associateBy { SAVED.random(random) }

    val peers: Map<String, Peer> = (SAVED + MOVED).associateWith { peer() }

    val timeoutMs = listOf(3_000, 5_000).random(random)
    val refusesTheNetwork = random.nextBoolean()
    val found: List<Pair<Long, Found>> = List(random.nextInt(12)) {
        val id = if (random.nextInt(4) == 0) IDS.random(random) else EXPECTED
        random.nextLong(timeoutMs + 500L) to Found(id, (MOVED + SAVED).random(random))
    }
    val givesUpAtMs: Long? = if (random.nextInt(4) == 0) random.nextLong(timeoutMs.toLong()) else null

    private fun goal(): Goal = when (random.nextInt(3)) {
        0 -> some(SAVED, atLeast = 0).let { Goal.Known(EXPECTED, it, warnsAt = some(it, atLeast = 0).toSet()) }
        1 -> Goal.Chosen(some(SAVED), hasPin = random.nextBoolean())
        else -> Goal.Bound(IDS.random(random), some(SAVED))
    }

    private fun some(addresses: List<String>, atLeast: Int = 1): List<String> =
        addresses.shuffled(random).take(random.nextInt(atLeast.coerceAtMost(addresses.size), addresses.size + 1))

    private fun peer(): Peer = when (random.nextInt(9)) {
        0 -> Peer.Refuses(time())
        1 -> Peer.Silent
        2 -> Peer.Refuses()
        3 -> Peer.ProvesAsItCloses(who())
        else -> Peer.Answers(who(), time(), time(), dropsAfterKey = random.nextInt(10) == 0)
    }

    private fun who(): ComputerId = if (random.nextBoolean()) EXPECTED else IDS.random(random)

    // Round figures, so that things happen at the same instant and in every order.
    private fun time(): Long = if (random.nextBoolean()) {
        listOf(0L, 10L, 500L, 1_500L, 2_000L).random(random)
    } else {
        random.nextLong(3_500)
    }

    // ------------------------------------------------------------ the rule, as SPEC-012 and ADR-0015 state it

    private val hasSavedAddress = goal is Goal.Chosen && goal.addresses.any { it in owners }

    /** Whether the key and the PIN may go to [id]. */
    fun mayGoTo(id: ComputerId): Boolean = when (goal) {
        is Goal.Known -> id == goal.id
        is Goal.Bound -> id == goal.id
        is Goal.Chosen -> when (known[id]) {
            true -> true
            false -> goal.hasPin
            else -> goal.hasPin && !hasSavedAddress
        }
    }

    /** Whether [id] at [address] is a computer that the user is warned about. */
    fun warns(id: ComputerId, address: String): Boolean = id !in known && when (goal) {
        is Goal.Known -> address in goal.warnsAt && id != goal.id
        is Goal.Bound -> false
        is Goal.Chosen -> hasSavedAddress
    }

    /** Whether [id] is a computer that only a PIN would open. */
    fun needsPin(id: ComputerId): Boolean = goal is Goal.Chosen && !goal.hasPin && known[id] == false
}

/**
 * SPEC-012 AC-6, AC-12, AC-15 to AC-18, AC-38, AC-39: whatever the order in which things happen, one connection at
 * most goes on, and only to whom the rule lets the key and the PIN go.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RaceAnyOrderTest {

    /** What happened in one run. */
    private class Run(val situation: Situation, val dialer: FakeDialer) {
        var result: RaceResult? = null
        var tookMs = 0L
        val keys = mutableListOf<Pair<ComputerId, String>>()
        val sightings = Sightings()
    }

    private suspend fun TestScope.play(seed: Int): Run {
        val situation = Situation(seed)
        val dialer = FakeDialer { currentTime }
        dialer.peers.putAll(situation.peers)
        if (situation.refusesTheNetwork) dialer.actualRoute = { Route.Default }
        val run = Run(situation, dialer)
        val search = MutableSharedFlow<Found>(extraBufferCapacity = 64)
        val race = ConnectionRace(
            dialer = dialer,
            found = search,
            ask = {},
            routeTo = { Route.Through(1) },
            isKnown = { it in situation.known },
            isAuthorized = { situation.known[it] == true },
            ownerOf = { situation.owners[it] },
            chooseKey = { id, address ->
                run.keys += id to address
                null
            },
        )
        val startedAt = currentTime
        val job = launch {
            run.result = race.run(situation.goal, situation.timeoutMs, run.sightings)
            run.tookMs = currentTime - startedAt
        }
        val others = situation.found.map { (atMs, found) ->
            launch {
                delay(atMs)
                search.emit(found)
            }
        } + listOfNotNull(
            situation.givesUpAtMs?.let {
                launch {
                    delay(it)
                    job.cancel()
                }
            },
        )
        assertNotNull(withTimeoutOrNull(60_000) { job.join() }, "seed $seed: the race never ended")
        others.forEach { it.join() }
        return run
    }

    @Test
    fun `one connection at most goes on, and only to whom the rule allows`() = runTest {
        val ends = mutableMapOf<String, Int>()
        for (seed in 1..RUNS) {
            val run = play(seed)
            val situation = run.situation
            val goal = situation.goal
            val letThrough = run.dialer.sockets.filter { it.isLetThrough }

            assertTrue(letThrough.size <= 1, "seed $seed: ${letThrough.size} went on")
            letThrough.forEach { assertTrue(situation.mayGoTo(checkNotNull(it.computer)), "seed $seed: went on") }
            assertEquals(letThrough.map { it.computer to it.address }, run.keys, "seed $seed: keys asked")
            // By then the race is over, or another connection went on.
            letThrough.forEach {
                assertTrue(situation.peers[it.address] !is Peer.ProvesAsItCloses, "seed $seed: went on as it closed")
            }

            // Until one goes on, nobody who may is turned down.
            val turnedDown = run.dialer.judged.takeWhile { !it.isLetThrough }
            if (situation.givesUpAtMs == null) {
                turnedDown.forEach { assertTrue(!situation.mayGoTo(checkNotNull(it.computer)), "seed $seed: stopped") }
            }

            val link = (run.result as? RaceResult.Won)?.link
            val stillOpen = run.dialer.sockets.filterNot { it.isClosed }.map { it.address }
            assertEquals(listOfNotNull(link?.address), stillOpen, "seed $seed: what stayed open")
            run.dialer.judges.forEach { assertEquals(Verdict.Stop, it(EXPECTED), "seed $seed: a late judge") }

            val dialed = run.dialer.sockets.map { it.address }
            assertEquals(dialed.distinct(), dialed, "seed $seed: an address was tried twice")
            val extra = dialed - goal.addresses.toSet()
            assertTrue(extra.size <= 4, "seed $seed: ${extra.size} besides the saved ones")
            val foundOfGoal = if (goal is Goal.Known) {
                situation.found.map { it.second }.filter { it.id == goal.id }.map { it.address }
            } else {
                emptyList()
            }
            assertTrue(foundOfGoal.containsAll(extra), "seed $seed: $extra did not come from the search")
            assertTrue(run.tookMs <= situation.timeoutMs, "seed $seed: took ${run.tookMs} ms")

            val stranger = turnedDown.firstOrNull { situation.warns(checkNotNull(it.computer), it.address) }
            val pinless = turnedDown.firstOrNull { situation.needsPin(checkNotNull(it.computer)) }
            assertEquals(stranger?.address, run.sightings.stranger?.address, "seed $seed: the stranger seen")
            val identified = letThrough.singleOrNull()?.let { Identified(checkNotNull(it.computer), it.address) }
            assertEquals(identified, run.sightings.identified.value, "seed $seed: identified")

            val end = when (val result = run.result) {
                null -> {
                    assertNotNull(situation.givesUpAtMs, "seed $seed: no result")
                    "gave up"
                }
                is RaceResult.Won -> {
                    assertEquals(letThrough.single().address, result.link.address, "seed $seed")
                    assertEquals(letThrough.single().computer, result.link.computer, "seed $seed")
                    if (result.link.address in goal.addresses) "won" else "won where the search said"
                }
                is RaceResult.NeedsPin -> {
                    assertTrue(letThrough.isEmpty(), "seed $seed: asked for the PIN after one went on")
                    assertEquals(pinless?.computer, result.id, "seed $seed: who needs the PIN")
                    assertEquals(pinless?.address, result.address, "seed $seed: who needs the PIN")
                    "needs PIN"
                }
                is RaceResult.Stranger -> {
                    assertTrue(letThrough.isEmpty(), "seed $seed: warned after one went on")
                    assertNull(pinless, "seed $seed: warned when a known computer answered")
                    assertEquals(stranger?.computer, result.id, "seed $seed: who is warned about")
                    assertEquals(stranger?.address, result.address, "seed $seed: who is warned about")
                    "warned"
                }
                RaceResult.NoAnswer -> {
                    if (letThrough.isEmpty()) {
                        assertNull(stranger, "seed $seed: a warning was lost")
                        assertNull(pinless, "seed $seed: the PIN was not asked")
                    }
                    if (goal is Goal.Known) assertTrue(run.tookMs >= 2_000, "seed $seed: ended at ${run.tookMs}")
                    "no answer"
                }
            }
            ends.merge(end, 1, Int::plus)
        }
        // The seeds reach every end.
        val all = listOf("gave up", "won", "won where the search said", "needs PIN", "warned", "no answer")
        assertTrue(all.all { (ends[it] ?: 0) > 30 }, "$ends")
    }
}
