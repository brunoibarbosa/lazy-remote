package dev.lazyremote.client

import dev.lazyremote.protocol.AuthRejectReason
import dev.lazyremote.protocol.AuthorizedRequest
import dev.lazyremote.protocol.Close
import dev.lazyremote.protocol.CloseReason
import dev.lazyremote.protocol.Message
import dev.lazyremote.protocol.PairRequest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val HOME = "192.168.0.10:47321"
private const val SECOND = "192.168.0.11:47321"
private const val THIRD = "192.168.0.12:47321"
private const val ELSEWHERE = "192.168.0.20:47321"
private const val QR_OF_TWO = "192.168.0.10/192.168.0.11:47321"
private const val QR_OF_THREE = "192.168.0.10/192.168.0.11/192.168.0.12:47321"

/** What each choice leads to: the PIN screen or an attempt, and what the screens say on the way. */
@OptIn(ExperimentalCoroutinesApi::class)
class ConnectFlowChoiceTest {

    private val desk = FakeComputer(1, "DESKTOP-SALA")
    private val laptop = FakeComputer(2, "NOTEBOOK")
    private val stranger = FakeComputer(3, "DESKTOP-SALA")
    private val other = FakeComputer(4)

    // ------------------------------------------------------------ the list and "Conectar de novo"

    /** SPEC-011 AC-12; SPEC-012 AC-12 and AC-18. */
    @Test
    fun `a computer of the list that authorized the phone is entered without a PIN`() = runTest {
        val phone = Phone(this)
        phone.knows(desk, HOME)
        phone.world.spots[HOME] = Spot.At(desk)
        phone.start()

        phone.tap(desk)
        assertEquals("DESKTOP-SALA", phone.view<ConnectView.Connecting>().computer)
        phone.pass(100)

        assertEquals(listOf<Message>(AuthorizedRequest), phone.world.requests(desk))
        val session = phone.view<ConnectView.InSession>()
        assertEquals("DESKTOP-SALA", session.computer)
        assertEquals(ReturnText.WITHOUT_PIN, session.endText)
        assertNull(session.reconnecting)
        assertEquals(listOf("connected"), phone.host.calls)
    }

    /** SPEC-012 AC-18 and AC-38; SPEC-002 AC-18. */
    @Test
    fun `a computer of the list that did not authorize the phone opens its PIN screen before the network`() = runTest {
        val phone = Phone(this)
        phone.knows(desk, HOME, authorized = false)
        desk.authorizesOnPairing = false
        phone.world.spots[HOME] = Spot.At(desk)
        phone.start()

        phone.tap(desk)
        phone.pass(5_000)

        assertEquals("DESKTOP-SALA", phone.pinScreen.computer)
        assertNull(phone.pinScreen.line)
        assertEquals(HomePage.HOME, phone.pinScreen.back)
        assertEquals(emptyList(), phone.world.dialed)

        phone.enterPin()
        phone.pass(100)
        assertEquals("123456", assertIs<PairRequest>(phone.world.requests(desk).single()).pin)
        assertEquals(ReturnText.NEW_PIN, phone.view<ConnectView.InSession>().endText)
    }

    /** SPEC-006 AC-14. */
    @Test
    fun `connect again enters an authorized computer straight, and else asks its PIN, held to it`() = runTest {
        val phone = Phone(this)
        phone.start()
        phone.pair(desk, HOME)
        phone.flow.closedByComputer(phone.host.link!!, CloseReason.ENDED_BY_HOST)
        phone.flow.connectAgain()
        phone.pass(100)
        assertEquals(AuthorizedRequest, phone.world.requests(desk).last())
        phone.view<ConnectView.InSession>()

        laptop.authorizesOnPairing = false
        phone.flow.endSession()
        phone.flow.leaveEnded()
        phone.pair(laptop, SECOND)
        phone.flow.closedByComputer(phone.host.link!!, CloseReason.ENDED_BY_HOST)
        phone.flow.connectAgain()
        phone.settle()
        assertEquals("NOTEBOOK", phone.pinScreen.computer)
        assertNull(phone.pinScreen.line)
        assertEquals(HomePage.HOME, phone.pinScreen.back)
    }

    /** SPEC-006 AC-14: the attempt ended before the computer was ever paired. */
    @Test
    fun `connect again without a known computer is the address, filled in`() = runTest {
        val phone = Phone(this)
        phone.world.spots[HOME] = Spot.At(desk)
        phone.start()
        desk.next += Reply.Send(Close(CloseReason.HOST_SHUTDOWN))
        phone.type(HOME)
        phone.enterPin()
        phone.pass(100)
        assertEquals(EndReason.HOST_SHUTDOWN, phone.view<ConnectView.Ended>().reason)

        phone.flow.connectAgain()

        assertEquals(HomePage.ADDRESS to HOME, phone.home.page to phone.home.address)
        assertEquals(1, phone.world.dialed.size)
    }

    /** SPEC-006 AC-14; SPEC-002 AC-16: with another version or format, the only way out is the first screen. */
    @Test
    fun `an incompatible computer only leaves to the first screen`() = runTest {
        desk.version = 3
        laptop.codecs = emptyList()
        val cases = listOf(desk to EndReason.VERSION_INCOMPATIBLE, laptop to EndReason.NO_COMMON_CODEC)
        for ((computer, reason) in cases) {
            val phone = Phone(this)
            phone.world.spots[HOME] = Spot.At(computer)
            phone.start()
            phone.type(HOME)
            phone.enterPin()
            phone.pass(100)
            assertEquals(reason, phone.view<ConnectView.Ended>().reason)
            assertEquals(listOf("farewell ${reason.closeReason}"), phone.host.calls)

            phone.flow.connectAgain()

            assertEquals(HomePage.HOME to "", phone.home.page to phone.home.address)
            assertEquals(1, phone.world.dialed.size)
        }
    }

    // ------------------------------------------------------------ typed or scanned addresses

    /** SPEC-012 AC-17: a known computer is that computer, with its key and without another row. */
    @Test
    fun `a known computer at an address that is not saved gets the PIN with its key`() = runTest {
        val phone = Phone(this)
        phone.knows(desk, HOME, authorized = false)
        phone.world.spots[ELSEWHERE] = Spot.At(desk)
        phone.start()

        phone.type(ELSEWHERE)
        assertEquals(PinLine.FIRST_CONNECTION_TO_ADDRESS, phone.pinScreen.line)
        phone.enterPin()
        phone.pass(100)

        phone.view<ConnectView.InSession>()
        assertEquals("saved-01", phone.world.sockets.single().key)
        assertEquals(listOf(desk.id), phone.computers.all().map { it.id })
        assertEquals(listOf(ELSEWHERE, HOME), phone.computers.find(desk.id)!!.addresses)
    }

    /** SPEC-012 AC-17, AC-18 and Scenario 11: nothing is sent to an unknown one at a saved address. */
    @Test
    fun `an unknown computer where a chosen address is saved gets nothing, and the warning offers to pair`() = runTest {
        for (content in listOf(HOME, "192.168.0.11/192.168.0.10:47321", QR_OF_THREE)) {
            val phone = Phone(this)
            phone.knows(desk, HOME, authorized = false)
            phone.world.spots[HOME] = Spot.At(stranger)
            phone.start()

            phone.scan(content)
            assertEquals(ConnectView.Pin::class, phone.flow.view.value::class)
            assertNull(phone.pinScreen.line)
            phone.enterPin()
            phone.pass(5_100)

            assertEquals(Warning(HOME, "DESKTOP-SALA", WarningAction.PAIR_ANYWAY), phone.home.warning)
            assertEquals(emptyList(), phone.world.received(stranger))
            assertTrue(phone.world.sockets.none { it.wasLetThrough })
        }
    }

    /** SPEC-012 AC-17; SPEC-002 AC-24: a first pairing with whoever proves itself first, and only with it. */
    @Test
    fun `with no chosen address saved, the first unknown computer is paired and no other gets anything`() = runTest {
        for (content in listOf(HOME, QR_OF_TWO, QR_OF_THREE)) {
            val phone = Phone(this)
            phone.world.spots[HOME] = Spot.At(desk, proofMs = 30)
            phone.world.spots[SECOND] = Spot.At(other, proofMs = 50)
            phone.world.spots[THIRD] = Spot.At(laptop, proofMs = 60)
            phone.start()

            phone.scan(content)
            assertEquals(PinLine.FIRST_CONNECTION_TO_ADDRESS, phone.pinScreen.line)
            phone.enterPin()
            phone.pass(200)

            assertEquals("DESKTOP-SALA", phone.view<ConnectView.InSession>().computer)
            assertEquals(listOf(HOME), phone.world.sockets.filter { it.wasLetThrough }.map { it.address })
            assertEquals(emptyList(), phone.world.received(other) + phone.world.received(laptop))
            assertEquals(listOf(HOME), phone.world.open)
        }
    }

    /** SPEC-012 AC-17 and AC-18: a saved address of an authorized computer goes straight, and only it goes on. */
    @Test
    fun `without a PIN, only the computer that authorized the phone goes on`() = runTest {
        val phone = Phone(this)
        phone.knows(desk, HOME)
        phone.knows(laptop, ELSEWHERE, authorized = false)
        phone.world.spots[HOME] = Spot.At(desk, proofMs = 2_000)
        phone.world.spots[SECOND] = Spot.At(laptop)
        phone.world.spots[THIRD] = Spot.At(stranger)
        phone.start()

        phone.scan(QR_OF_THREE)
        assertIs<ConnectView.Connecting>(phone.flow.view.value)
        phone.pass(2_100)

        phone.view<ConnectView.InSession>()
        assertEquals(listOf<Message>(AuthorizedRequest), phone.world.requests(desk))
        assertEquals(emptyList(), phone.world.received(laptop) + phone.world.received(stranger))
    }

    /** SPEC-012 AC-18: another known computer answers, and the PIN screen opens with its name, after all did. */
    @Test
    fun `without a PIN, a known computer that did not authorize opens its PIN screen`() = runTest {
        for (content in listOf(QR_OF_TWO, QR_OF_THREE)) {
            val phone = Phone(this)
            phone.knows(desk, HOME)
            phone.knows(laptop, SECOND, authorized = false)
            phone.world.spots[HOME] = Spot.Refused(afterMs = 1_000)
            phone.world.spots[SECOND] = Spot.At(laptop)
            phone.start()

            phone.scan(content)
            phone.pass(500)
            assertIs<ConnectView.Connecting>(phone.flow.view.value)
            phone.pass(600)

            assertEquals("NOTEBOOK", phone.pinScreen.computer)
            assertNull(phone.pinScreen.line)
            assertEquals(HomePage.ADDRESS, phone.pinScreen.back)
            assertEquals(emptyList(), phone.world.received(laptop))

            phone.enterPin()
            phone.pass(100)
            assertEquals("NOTEBOOK", phone.view<ConnectView.InSession>().computer)
        }
    }

    /** SPEC-012 AC-18: only unknown ones answer, where a saved address was chosen: the warning. */
    @Test
    fun `without a PIN, only unknown computers bring the warning`() = runTest {
        val phone = Phone(this)
        phone.knows(desk, HOME)
        phone.world.spots[HOME] = Spot.At(stranger)
        phone.world.spots[SECOND] = Spot.At(other, proofMs = 20)
        phone.start()

        phone.scan(QR_OF_TWO)
        phone.pass(100)

        assertEquals(Warning(HOME, "DESKTOP-SALA", WarningAction.PAIR_ANYWAY), phone.home.warning)
        assertEquals(emptyList(), phone.world.received(stranger) + phone.world.received(other))
    }

    /** SPEC-012 AC-18: nobody answers: the message at the field, with the first address. */
    @Test
    fun `without a PIN, no computer answering is a failure at the field`() = runTest {
        val phone = Phone(this)
        phone.knows(desk, SECOND)
        phone.start()

        phone.scan(QR_OF_TWO)
        phone.pass(100)

        assertEquals(Failure(FailureCause.NO_ANSWER, null), phone.home.failure)
        assertEquals(HomePage.ADDRESS to HOME, phone.home.page to phone.home.address)
    }

    /** SPEC-012 AC-16; SPEC-011: what the search found neither skips the PIN nor takes part in the attempt. */
    @Test
    fun `the search has no part in a typed address`() = runTest {
        val phone = Phone(this)
        phone.knows(desk, HOME)
        phone.world.answering[desk] = ELSEWHERE
        phone.start()
        phone.pass(1_000)
        assertEquals(RowStatus.AVAILABLE, phone.row(desk).status)

        // Where the search finds it is not saved: the PIN screen, not straight in.
        phone.type(ELSEWHERE)
        assertEquals(PinLine.FIRST_CONNECTION_TO_ADDRESS, phone.pinScreen.line)
        phone.flow.back()

        // Its saved address, where it is not any more: nothing is asked and no other address is tried.
        phone.flow.open(HomePage.ADDRESS)
        val asked = phone.world.questions.size
        phone.type(HOME)
        phone.pass(10_000)

        assertEquals(asked, phone.world.questions.size)
        assertEquals(listOf(HOME), phone.world.dialed)
        assertEquals(Failure(FailureCause.NO_ANSWER, null), phone.home.failure)
    }

    // ------------------------------------------------------------ the line of the PIN screen

    /** SPEC-012 AC-38; SPEC-002, "Tela PIN": the line of each case. */
    @Test
    fun `the line of the PIN screen tells a first connection by what is known`() = runTest {
        val phone = Phone(this)
        phone.knows(desk, HOME, authorized = false)
        phone.world.spots[SECOND] = Spot.At(stranger)
        phone.start()

        phone.type(SECOND)
        assertEquals(PinLine.FIRST_CONNECTION_TO_ADDRESS, phone.pinScreen.line)
        assertEquals(SECOND, phone.pinScreen.computer)
        phone.enterPin("000000")
        phone.pass(100)
        assertEquals(PinLine.FIRST_CONNECTION_TO_COMPUTER, phone.pinScreen.line)
        assertEquals(PinProblem.WRONG_PIN, phone.pinScreen.problem)

        phone.flow.back()
        phone.type(HOME)
        assertNull(phone.pinScreen.line)
        assertEquals(HOME, phone.pinScreen.computer)

        phone.flow.back()
        phone.flow.back()
        phone.tap(desk)
        assertNull(phone.pinScreen.line)
    }

    /** SPEC-011 AC-13: the text of a new PIN only comes with `pin_required`, and stays. */
    @Test
    fun `only pin_required says that the computer asked for a new PIN`() = runTest {
        val phone = Phone(this)
        phone.knows(desk, HOME)
        phone.world.spots[HOME] = Spot.At(desk)
        phone.start()
        desk.rejects(AuthRejectReason.PIN_REQUIRED)

        phone.tap(desk)
        phone.pass(100)

        assertEquals(PinLine.NEW_PIN_ASKED, phone.pinScreen.line)
        assertEquals("DESKTOP-SALA", phone.pinScreen.computer)
        assertNull(phone.pinScreen.problem)
        phone.enterPin("000000")
        phone.pass(100)
        assertEquals(PinLine.NEW_PIN_ASKED, phone.pinScreen.line)
        assertEquals(PinProblem.WRONG_PIN, phone.pinScreen.problem)
    }

    /** SPEC-002 AC-16: the PIN takes six digits, and only the button with them connects. */
    @Test
    fun `only six digits connect`() = runTest {
        val phone = Phone(this)
        phone.world.spots[HOME] = Spot.At(desk)
        phone.start()
        phone.type(HOME)

        phone.enterPin("12345")
        phone.enterPin("12345a")
        phone.enterPin("1234567")
        assertEquals("12345", phone.pinScreen.digits)
        assertEquals(emptyList(), phone.world.dialed)

        phone.enterPin("123456")
        phone.pass(100)
        phone.view<ConnectView.InSession>()
    }

    // ------------------------------------------------------------ the PIN screen held to a computer

    /** SPEC-012 AC-38: held as soon as the certificate says who it is, also when the user gives up right then. */
    @Test
    fun `the PIN screen is held to the computer once identified, even if cancelled before the answer`() = runTest {
        val phone = Phone(this)
        phone.world.spots[HOME] = Spot.At(desk, answerMs = 3_000)
        phone.start()
        phone.type(HOME)
        phone.enterPin()
        phone.pass(30)

        phone.flow.cancel()
        phone.settle()

        assertEquals(PinLine.FIRST_CONNECTION_TO_COMPUTER, phone.pinScreen.line)
        assertEquals(HOME, phone.pinScreen.computer)

        // Another certificate at that address: nothing is sent to it, and nothing is warned about.
        phone.world.spots[HOME] = Spot.At(stranger)
        phone.enterPin()
        phone.pass(100)
        assertEquals(Failure(FailureCause.NO_ANSWER, null), phone.home.failure)
        assertNull(phone.home.warning)
        assertEquals(emptyList(), phone.world.received(stranger))
    }

    /** SPEC-012 AC-38: leaving the PIN screen or choosing another address lets go of the computer. */
    @Test
    fun `leaving the PIN screen lets go of the computer`() = runTest {
        val phone = Phone(this)
        phone.world.spots[HOME] = Spot.At(desk)
        phone.start()
        phone.type(HOME)
        phone.enterPin("000000")
        phone.pass(100)
        assertEquals(PinLine.FIRST_CONNECTION_TO_COMPUTER, phone.pinScreen.line)

        phone.flow.back()
        phone.world.spots[HOME] = Spot.At(stranger)
        phone.type(HOME)
        assertEquals(PinLine.FIRST_CONNECTION_TO_ADDRESS, phone.pinScreen.line)
        phone.enterPin()
        phone.pass(100)

        assertEquals("DESKTOP-SALA", phone.view<ConnectView.InSession>().computer)
        assertIs<PairRequest>(phone.world.requests(stranger).single())
    }

    /** SPEC-012 AC-38: held to a known computer, its saved addresses, the chosen ones and the search count. */
    @Test
    fun `held to a known computer, the next attempt looks everywhere it can be`() = runTest {
        val phone = Phone(this)
        phone.knows(desk, HOME, authorized = false)
        phone.world.spots[ELSEWHERE] = Spot.At(desk)
        phone.start()
        phone.type(ELSEWHERE)
        phone.enterPin("000000")
        phone.pass(100)
        assertEquals("DESKTOP-SALA", phone.pinScreen.computer)

        // Gone from the chosen address, and found by the search at another.
        phone.world.spots.remove(ELSEWHERE)
        phone.world.spots[THIRD] = Spot.At(desk)
        phone.world.answering[desk] = THIRD
        phone.world.sockets.clear()
        phone.enterPin()
        phone.pass(500)

        phone.view<ConnectView.InSession>()
        assertEquals(setOf(HOME, ELSEWHERE, THIRD), phone.world.dialed.toSet())
        assertEquals(listOf(THIRD, HOME), phone.computers.find(desk.id)!!.addresses)
    }

    /** SPEC-012 AC-38: held to an unknown computer, only the chosen addresses count. */
    @Test
    fun `held to an unknown computer, only the chosen addresses are tried`() = runTest {
        val phone = Phone(this)
        phone.knows(laptop, SECOND)
        phone.world.spots[HOME] = Spot.At(desk)
        phone.start()
        phone.type(HOME)
        phone.enterPin("000000")
        phone.pass(100)
        phone.world.spots.remove(HOME)
        phone.world.answering[desk] = ELSEWHERE
        phone.world.spots[ELSEWHERE] = Spot.At(desk)
        phone.world.sockets.clear()
        val asked = phone.world.questions.size

        phone.enterPin()
        phone.pass(5_100)

        assertEquals(listOf(HOME), phone.world.dialed)
        assertEquals(asked, phone.world.questions.size)
        assertEquals(Failure(FailureCause.NO_ANSWER, null), phone.home.failure)
    }

    // ------------------------------------------------------------ names

    /** SPEC-012 AC-11: the first chosen address until the certificate tells; then the name of the known one. */
    @Test
    fun `the screens say the address until the certificate says who it is`() = runTest {
        val phone = Phone(this)
        phone.knows(desk, SECOND)
        phone.world.spots[SECOND] = Spot.At(desk, proofMs = 1_000, answerMs = 1_000)
        phone.start()

        phone.scan(QR_OF_TWO)
        assertEquals(HOME, phone.view<ConnectView.Connecting>().computer)
        phone.pass(1_100)
        assertEquals("DESKTOP-SALA", phone.view<ConnectView.Connecting>().computer)
        phone.pass(1_000)
        assertEquals("DESKTOP-SALA", phone.view<ConnectView.InSession>().computer)
    }

    /** SPEC-012 AC-11: an unknown computer is called by where it answered. */
    @Test
    fun `an unknown computer is called by the address where it answered`() = runTest {
        val phone = Phone(this)
        phone.world.spots[SECOND] = Spot.At(desk, proofMs = 1_000, answerMs = 1_000)
        phone.start()

        phone.scan(QR_OF_TWO)
        assertEquals(HOME, phone.pinScreen.computer)
        phone.enterPin()
        assertEquals(HOME, phone.view<ConnectView.Connecting>().computer)
        phone.pass(1_100)
        assertEquals(SECOND, phone.view<ConnectView.Connecting>().computer)
    }

    /** SPEC-012 AC-10 and AC-11: two computers of the same name are told apart by the address. */
    @Test
    fun `two computers of the same name show their address`() = runTest {
        val phone = Phone(this)
        phone.knows(desk, HOME, authorized = false)
        phone.knows(stranger, SECOND, authorized = false)
        phone.start()

        phone.tap(desk)

        assertEquals("DESKTOP-SALA ($HOME)", phone.pinScreen.computer)
    }
}
