package dev.lazyremote.client

import org.junit.jupiter.api.Test
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertNull

private const val HOME = "192.168.0.10:47321"
private const val OFFICE = "10.0.0.5:47321"

private val DESKTOP = ComputerId.of(ByteArray(32) { 1 })
private val NOTEBOOK = ComputerId.of(ByteArray(32) { 2 })

private const val MINUTE = 60_000L
private const val HOUR = 60 * MINUTE

/** The instant of a time in UTC, such as `2026-12-26T14:32`. */
private fun utc(time: String) = LocalDateTime.parse(time).toInstant(ZoneOffset.UTC).toEpochMilli()

/** SPEC-012 AC-19 to AC-22: the lines of the home screen. */
class ComputerListTest {

    private var wall = utc("2026-12-26T14:32")
    private var monotonic = 50_000L
    private var zone = ZoneId.of("UTC")
    private val computers = KnownComputers(FakeStorage()) { wall }
    private val list = ComputerList(computers, { monotonic }, { wall }, { zone })

    private fun pass(ms: Long) {
        monotonic += ms
        wall += ms
    }

    private fun save(id: ComputerId, address: String = HOME, name: String = "DESKTOP-SALA") =
        computers.sessionAccepted(id, address, name, false)

    /** The home screen comes up with a local network, a minute after what was saved. */
    private fun open() {
        pass(MINUTE)
        list.networkChanged(true)
        list.appeared()
    }

    private fun status(id: ComputerId = DESKTOP) = list.rows().single { it.id == id }.status

    private fun lastSeen(id: ComputerId = DESKTOP) = list.rows().single { it.id == id }.lastSeen

    // ---------------------------------------------------------------- the four situations

    /** SPEC-012 AC-19. */
    @Test
    fun `searching for two seconds after the screen comes up, then out of reach`() {
        save(DESKTOP)
        open()

        assertEquals(RowStatus.SEARCHING, status())
        pass(1_999)
        assertEquals(RowStatus.SEARCHING, status())
        pass(1)
        assertEquals(RowStatus.OUT_OF_REACH, status())
    }

    /** SPEC-012 AC-19. */
    @Test
    fun `available for ten seconds after an answer`() {
        save(DESKTOP)
        open()
        pass(500)
        list.answered(DESKTOP)

        assertEquals(RowStatus.AVAILABLE, status())
        pass(9_999)
        assertEquals(RowStatus.AVAILABLE, status())
        pass(1)
        assertEquals(RowStatus.OUT_OF_REACH, status())
    }

    /** SPEC-012 AC-19 and Scenario 9. */
    @Test
    fun `without a local network it is out of reach at once, even after an answer`() {
        save(DESKTOP)
        open()
        list.answered(DESKTOP)

        list.networkChanged(false)

        assertEquals(RowStatus.OUT_OF_REACH, status())
        assertEquals(LastSeen.Today(14, 33), lastSeen())
    }

    @Test
    fun `nothing is searched before the phone says it has a local network`() {
        save(DESKTOP)
        list.appeared()

        assertEquals(RowStatus.OUT_OF_REACH, status())
        list.networkChanged(true)
        assertEquals(RowStatus.SEARCHING, status())
    }

    /** SPEC-012 AC-19: the network that comes back searches again. */
    @Test
    fun `searching again for two seconds when the network comes back`() {
        save(DESKTOP)
        open()
        list.networkChanged(false)
        pass(30_000)

        list.networkChanged(true)
        assertEquals(RowStatus.SEARCHING, status())
        pass(2_000)
        assertEquals(RowStatus.OUT_OF_REACH, status())

        list.networkReturned()
        assertEquals(RowStatus.SEARCHING, status())
        pass(2_000)
        assertEquals(RowStatus.OUT_OF_REACH, status())
    }

    /** SPEC-012 AC-19. */
    @Test
    fun `coming back to the screen searches again, and a recent answer still counts`() {
        save(DESKTOP)
        save(NOTEBOOK, OFFICE, "NOTEBOOK")
        open()
        pass(3_000)
        list.answered(DESKTOP)

        list.left()
        pass(5_000)
        list.appeared()

        assertEquals(RowStatus.AVAILABLE, status(DESKTOP))
        assertEquals(RowStatus.SEARCHING, status(NOTEBOOK))
    }

    /** SPEC-012 Scenario 10: it turns available where it is. */
    @Test
    fun `a computer turned on with the screen open becomes available without moving`() {
        save(DESKTOP)
        pass(MINUTE)
        save(NOTEBOOK, OFFICE, "NOTEBOOK")
        open()
        pass(20_000)

        list.answered(DESKTOP)

        assertEquals(listOf(NOTEBOOK, DESKTOP), list.rows().map { it.id })
        assertEquals(RowStatus.AVAILABLE, status(DESKTOP))
        assertEquals(RowStatus.OUT_OF_REACH, status(NOTEBOOK))
    }

    // ---------------------------------------------------------------- no answer

    /** SPEC-012 AC-21. */
    @Test
    fun `no answer stays over the other situations until another attempt`() {
        save(DESKTOP)
        save(NOTEBOOK, OFFICE, "NOTEBOOK")
        open()
        list.attemptStarted()

        list.noAnswer(DESKTOP)
        list.answered(DESKTOP)
        pass(60_000)
        list.answered(DESKTOP)

        assertEquals(RowStatus.NO_ANSWER, status(DESKTOP))
        assertEquals(RowStatus.OUT_OF_REACH, status(NOTEBOOK))
        list.attemptStarted()
        assertEquals(RowStatus.AVAILABLE, status(DESKTOP))
    }

    /** SPEC-012 AC-21. */
    @Test
    fun `no answer goes when the user leaves the screen and comes back`() {
        save(DESKTOP)
        open()
        list.noAnswer(DESKTOP)

        list.left()
        list.appeared()

        assertEquals(RowStatus.SEARCHING, status())
    }

    /** SPEC-012 AC-21: the attempt itself goes through other screens before the list shows again. */
    @Test
    fun `no answer of an attempt made away from the screen shows when it comes back`() {
        save(DESKTOP)
        open()

        list.attemptStarted()
        list.left()
        pass(5_000)
        list.noAnswer(DESKTOP)
        list.appeared()

        assertEquals(RowStatus.NO_ANSWER, status())
    }

    // ---------------------------------------------------------------- the order

    /** SPEC-012 AC-22. */
    @Test
    fun `the order is that of the last use and stays while the screen is open`() {
        save(DESKTOP)
        pass(MINUTE)
        save(NOTEBOOK, OFFICE, "NOTEBOOK")
        open()
        assertEquals(listOf(NOTEBOOK, DESKTOP), list.rows().map { it.id })

        pass(MINUTE)
        save(DESKTOP)
        assertEquals(listOf(NOTEBOOK, DESKTOP), list.rows().map { it.id })

        list.left()
        list.appeared()
        assertEquals(listOf(DESKTOP, NOTEBOOK), list.rows().map { it.id })
    }

    @Test
    fun `a computer forgotten with the screen open leaves and the others stay in place`() {
        save(DESKTOP)
        pass(MINUTE)
        save(NOTEBOOK, OFFICE, "NOTEBOOK")
        open()

        computers.forget(NOTEBOOK)

        assertEquals(listOf(DESKTOP), list.rows().map { it.id })
    }

    /** SPEC-012 AC-10 and Scenario 6. */
    @Test
    fun `the lines carry the names, with the addresses when two share one`() {
        save(DESKTOP, HOME, "NOTEBOOK")
        pass(MINUTE)
        save(NOTEBOOK, OFFICE, "NOTEBOOK")
        open()

        assertEquals(listOf("NOTEBOOK ($OFFICE)", "NOTEBOOK ($HOME)"), list.rows().map { it.name })
    }

    // ---------------------------------------------------------------- when it was last seen

    private fun seenAt(seen: String, now: String): LastSeen? {
        wall = utc(seen)
        save(DESKTOP)
        wall = utc(now)
        return lastSeen()
    }

    /** SPEC-012 AC-20. */
    @Test
    fun `last seen by the phone's calendar`() {
        assertEquals(LastSeen.Today(14, 32), seenAt("2026-12-26T14:32", "2026-12-26T23:59"))
        assertEquals(LastSeen.Today(0, 5), seenAt("2026-12-26T00:05", "2026-12-26T00:05"))
        assertEquals(LastSeen.Yesterday, seenAt("2026-12-25T23:59", "2026-12-26T00:00"))
        assertEquals(LastSeen.Yesterday, seenAt("2026-12-25T00:00", "2026-12-26T23:59"))
        assertEquals(LastSeen.Date(24, 12), seenAt("2026-12-24T23:59", "2026-12-26T00:00"))
        assertEquals(LastSeen.Date(1, 1), seenAt("2026-01-01T10:00", "2026-12-26T10:00"))
        assertEquals(LastSeen.Yesterday, seenAt("2026-12-31T22:00", "2027-01-01T01:00"))
        assertEquals(LastSeen.FullDate(30, 12, 2026), seenAt("2026-12-30T22:00", "2027-01-01T01:00"))
        assertEquals(LastSeen.FullDate(12, 12, 2025), seenAt("2025-12-12T10:00", "2026-12-26T10:00"))
    }

    /** SPEC-012 AC-20. */
    @Test
    fun `without a date there is nothing to say`() {
        val storage = FakeStorage("computer:aa" to "address=$HOME")
        val old = ComputerList(KnownComputers(storage) { wall }, { monotonic }, { wall }, { zone })

        assertNull(old.rows().single().lastSeen)
        assertNull(old.nextChangeInMs())
    }

    /** SPEC-012 AC-20: the day and the hour are those of the zone of the phone. */
    @Test
    fun `the day turns by the zone of the phone`() {
        wall = utc("2026-12-26T02:00")
        save(DESKTOP)
        wall = utc("2026-12-26T04:00")
        assertEquals(LastSeen.Today(2, 0), lastSeen())

        zone = ZoneId.of("America/Sao_Paulo")

        assertEquals(LastSeen.Yesterday, lastSeen())
        wall = utc("2026-12-26T02:30")
        assertEquals(LastSeen.Today(23, 0), lastSeen())
    }

    /** A clock set back since: the date shows as it was written. */
    @Test
    fun `a date ahead of the clock shows as it is`() {
        assertEquals(LastSeen.Today(18, 0), seenAt("2026-12-26T18:00", "2026-12-26T10:00"))
        assertEquals(LastSeen.Date(28, 12), seenAt("2026-12-28T18:00", "2026-12-26T10:00"))
        assertEquals(LastSeen.FullDate(2, 1, 2027), seenAt("2027-01-02T18:00", "2026-12-26T10:00"))
    }

    /** SPEC-012 AC-4 and AC-20: an answer to the search counts as seeing the computer. */
    @Test
    fun `an answer to the search updates when the computer was seen`() {
        save(DESKTOP)
        pass(2 * HOUR)
        list.networkChanged(true)

        list.answered(DESKTOP)

        assertEquals(LastSeen.Today(16, 32), lastSeen())
    }

    /** SPEC-012 AC-4: the search answers every few seconds, and the screen only shows the minute. */
    @Test
    fun `answers within the same minute do not write the date again`() {
        save(DESKTOP)
        pass(MINUTE)
        list.answered(DESKTOP)
        val first = computers.find(DESKTOP)!!.lastSeenAt
        assertEquals(wall, first)

        pass(5_000)
        list.answered(DESKTOP)
        assertEquals(first, computers.find(DESKTOP)!!.lastSeenAt)

        pass(MINUTE)
        list.answered(DESKTOP)
        assertEquals(wall, computers.find(DESKTOP)!!.lastSeenAt)
    }

    // ---------------------------------------------------------------- when to draw again

    private fun next() = list.nextChangeInMs()

    @Test
    fun `the next change is the end of the search, then the end of the day`() {
        wall = utc("2026-12-26T23:00")
        save(DESKTOP)
        open()
        pass(500)

        assertEquals(1_500, next())
        pass(1_500)
        assertEquals(utc("2026-12-27T00:00") - wall, next())
        pass(next()!!)
        assertEquals(LastSeen.Yesterday, lastSeen())
        assertEquals(24 * HOUR, next())
    }

    @Test
    fun `the next change is the end of the ten seconds of an answer`() {
        save(DESKTOP)
        save(NOTEBOOK, OFFICE, "NOTEBOOK")
        open()
        list.answered(DESKTOP)

        assertEquals(2_000, next(), "the other one is still searching")
        pass(2_000)
        assertEquals(8_000, next())
        pass(8_000)
        assertEquals(RowStatus.OUT_OF_REACH, status(DESKTOP))
    }

    @Test
    fun `nothing changes by itself without computers`() {
        list.networkChanged(true)
        list.appeared()

        assertNull(next())
    }

    /** SPEC-012 AC-20: the words change at the midnight of the phone. */
    @Test
    fun `the end of the day is that of the zone`() {
        zone = ZoneId.of("America/Sao_Paulo")
        wall = utc("2026-12-26T02:00")
        save(DESKTOP)

        assertEquals(HOUR, next())
    }
}
