package dev.lazyremote.client

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private const val HOME = "192.168.0.10:47321"
private const val SECOND = "192.168.0.11:47321"
private const val MINUTE = 60_000L

/** The home screen: when it asks the network, and what its rows say (SPEC-012, "Lista" and "Quando pergunta"). */
@OptIn(ExperimentalCoroutinesApi::class)
class ConnectFlowHomeTest {

    private val desk = FakeComputer(1, "DESKTOP-SALA")
    private val laptop = FakeComputer(2, "NOTEBOOK")

    private val Phone.asked get() = world.questions.size

    /** SPEC-012 AC-30: on appearing, when a network comes back and every 5 s. */
    @Test
    fun `asks when it appears, every five seconds and when a network comes back`() = runTest {
        val phone = Phone(this)
        phone.knows(desk, HOME)
        phone.start()
        assertEquals(1, phone.asked)

        phone.pass(4_999)
        assertEquals(1, phone.asked)
        phone.pass(1)
        assertEquals(2, phone.asked)
        phone.pass(5_000)
        assertEquals(3, phone.asked)

        phone.noNetwork()
        phone.pass(20_000)
        assertEquals(3, phone.asked)
        phone.wifi(handle = 2)
        assertEquals(4, phone.asked)
        phone.pass(2_000)
        phone.wifi(handle = 3)
        assertEquals(5, phone.asked)
        phone.pass(5_000)
        assertEquals(6, phone.asked)
    }

    /** SPEC-012 AC-31: nothing without a known computer, off the screen, in the background or without a network. */
    @Test
    fun `asks only with the screen in sight, a network and a known computer`() = runTest {
        val empty = Phone(this)
        empty.start()
        empty.pass(20_000)
        assertEquals(0, empty.asked)

        val phone = Phone(this)
        phone.knows(desk, HOME, authorized = false)
        phone.flow.foreground(true)
        phone.pass(20_000)
        assertEquals(0, phone.asked)
        phone.wifi()

        val leaving: List<Pair<String, () -> Unit>> = listOf(
            "background" to { phone.flow.foreground(false) },
            "settings" to { phone.flow.open(HomePage.SETTINGS) },
            "address" to { phone.flow.open(HomePage.ADDRESS) },
            "PIN screen" to { phone.flow.connectTo(desk.id) },
        )
        val returning: List<() -> Unit> = listOf(
            { phone.flow.foreground(true) },
            { phone.flow.back() },
            { phone.flow.back() },
            { phone.flow.back() },
        )
        for ((leave, back) in leaving.zip(returning)) {
            leave.second()
            phone.settle()
            val before = phone.asked
            phone.pass(20_000)
            assertEquals(before, phone.asked, leave.first)
            back()
            phone.settle()
            assertEquals(before + 1, phone.asked, leave.first)
        }
    }

    /** SPEC-012 AC-31: in a session, nothing is asked. */
    @Test
    fun `nothing is asked in a session`() = runTest {
        val phone = Phone(this)
        phone.start()
        phone.pair(desk, HOME)
        val before = phone.asked

        phone.pass(30_000)

        assertEquals(before, phone.asked)
    }

    /** SPEC-012 AC-19: an answer makes the row available; rows change on their own at the right time. */
    @Test
    fun `an answer changes its row, and the rows change by themselves on time`() = runTest {
        val phone = Phone(this)
        phone.knows(desk, HOME)
        phone.knows(laptop, SECOND)
        phone.world.answering[desk] = HOME
        phone.start()
        assertEquals(RowStatus.SEARCHING, phone.row(desk).status)

        phone.pass(100)
        assertEquals(RowStatus.AVAILABLE, phone.row(desk).status)
        assertEquals(RowStatus.SEARCHING, phone.row(laptop).status)
        phone.pass(1_899)
        assertEquals(RowStatus.SEARCHING, phone.row(laptop).status)
        phone.pass(1)
        assertEquals(RowStatus.OUT_OF_REACH, phone.row(laptop).status)

        phone.world.answering.clear()
        phone.pass(8_099)
        assertEquals(RowStatus.AVAILABLE, phone.row(desk).status)
        phone.pass(1)
        assertEquals(RowStatus.OUT_OF_REACH, phone.row(desk).status)
    }

    /** SPEC-012 AC-22: the order of the last use, fixed while the screen is open. */
    @Test
    fun `the rows keep the order of the last use while the screen is open`() = runTest {
        val phone = Phone(this)
        phone.knows(desk, HOME)
        phone.pass(1_000)
        phone.knows(laptop, SECOND)
        phone.world.spots[HOME] = Spot.At(desk)
        phone.start()
        assertEquals(listOf(laptop.id, desk.id), phone.flow.rows.value.map { it.id })

        phone.tap(desk)
        phone.pass(100)
        phone.flow.endSession()
        phone.flow.leaveEnded()

        assertEquals(listOf(desk.id, laptop.id), phone.flow.rows.value.map { it.id })
    }

    /** SPEC-012 AC-21 and F: back by any way is appearing again, also after cancelling an attempt. */
    @Test
    fun `coming back after cancelling searches again`() = runTest {
        val phone = Phone(this)
        phone.knows(desk, HOME)
        phone.world.spots[HOME] = Spot.Silent
        phone.start()
        phone.pass(3_000)
        assertEquals(RowStatus.OUT_OF_REACH, phone.row(desk).status)

        phone.tap(desk)
        phone.pass(1_000)
        val before = phone.asked
        phone.flow.cancel()
        phone.settle()

        assertEquals(HomePage.HOME, phone.home.page)
        assertNull(phone.home.failure)
        assertEquals(RowStatus.SEARCHING, phone.row(desk).status)
        assertEquals(before + 1, phone.asked)
    }

    /** SPEC-012 AC-20: the date of the last answer is only written when the minute changes. */
    @Test
    fun `answers write when the computer was seen only when the minute changes`() = runTest {
        val phone = Phone(this)
        phone.knows(desk, HOME)
        phone.world.answering[desk] = HOME
        phone.start()

        phone.pass(30_000)
        assertEquals(WALL_START, phone.computers.find(desk.id)!!.lastSeenAt)
        phone.pass(MINUTE - 30_000 + 200)
        val seen = phone.computers.find(desk.id)!!.lastSeenAt!!
        assertEquals(1L, (seen - WALL_START) / MINUTE)
        phone.pass(30_000)
        assertEquals(seen, phone.computers.find(desk.id)!!.lastSeenAt)
    }

    /** SPEC-012 AC-30: an attempt with a known computer asks at its start, at 0.5 s and at 1.5 s. */
    @Test
    fun `an attempt with a known computer asks three times`() = runTest {
        val phone = Phone(this)
        phone.knows(desk, HOME)
        phone.start()
        val before = phone.asked

        phone.tap(desk)
        phone.pass(2_000)

        val asks = phone.world.questions.drop(before).map { it.atMs - phone.world.questions[before].atMs }
        assertEquals(listOf(0L, 500, 1_500), asks.take(3))
    }
}
