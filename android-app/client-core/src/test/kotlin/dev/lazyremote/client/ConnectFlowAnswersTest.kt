package dev.lazyremote.client

import dev.lazyremote.protocol.AuthRejectReason
import dev.lazyremote.protocol.Close
import dev.lazyremote.protocol.CloseReason
import dev.lazyremote.protocol.Hello
import dev.lazyremote.protocol.PROTOCOL_VERSION
import dev.lazyremote.protocol.PairRequest
import dev.lazyremote.protocol.Role
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val HOME = "192.168.0.10:47321"
private const val SECOND = "192.168.0.11:47321"
private const val ELSEWHERE = "192.168.0.20:47321"

/** What each answer, or none, means: where the flow goes and what it says there (SPEC-002 and SPEC-012, "Erros"). */
@OptIn(ExperimentalCoroutinesApi::class)
class ConnectFlowAnswersTest {

    private val desk = FakeComputer(1, "DESKTOP-SALA")
    private val laptop = FakeComputer(2, "NOTEBOOK")
    private val stranger = FakeComputer(3)
    private val other = FakeComputer(4)

    // ------------------------------------------------------------ failures to connect

    /** SPEC-002, "Erros", and AC-20: said at the field, and gone when another address is typed. */
    @Test
    fun `a badly written address is said at the field and nothing is sent`() = runTest {
        val phone = Phone(this)
        phone.start()

        phone.type("192.168.0.10")

        assertEquals(Failure(FailureCause.BAD_ADDRESS, null), phone.home.failure)
        assertEquals(HomePage.ADDRESS, phone.home.page)
        assertEquals(emptyList(), phone.world.dialed)
        phone.flow.typeAddress("192.168.0.10:47321")
        assertNull(phone.home.failure)
    }

    /** SPEC-012 AC-14: 5 s to connect. */
    @Test
    fun `an address that never completes fails after five seconds`() = runTest {
        val phone = Phone(this)
        phone.world.spots[HOME] = Spot.Silent
        phone.start()
        phone.type(HOME)
        phone.enterPin()

        phone.pass(4_999)
        assertIs<ConnectView.Connecting>(phone.flow.view.value)
        phone.pass(1)

        assertEquals(Failure(FailureCause.NO_ANSWER, null), phone.home.failure)
        assertEquals(HomePage.ADDRESS to HOME, phone.home.page to phone.home.address)
        assertEquals(listOf(5_000), phone.world.sockets.map { it.connectTimeoutMs })
        assertEquals(emptyList(), phone.world.open)
    }

    /** SPEC-012 AC-14: 10 s for everything up to the authentication. */
    @Test
    fun `an authentication that takes too long fails after ten seconds`() = runTest {
        val phone = Phone(this)
        phone.world.spots[HOME] = Spot.At(desk, answerMs = 12_000)
        phone.start()
        phone.type(HOME)
        phone.enterPin()

        phone.pass(9_999)
        assertIs<ConnectView.Connecting>(phone.flow.view.value)
        phone.pass(1)

        assertEquals(Failure(FailureCause.NO_ANSWER, null), phone.home.failure)
        assertEquals(emptyList(), phone.world.open)
        assertEquals(emptyList(), phone.computers.all())
    }

    /** SPEC-012 AC-14 and AC-21, "Erros": not before 2 s, under the row, "Não respondeu", nothing saved changes. */
    @Test
    fun `a computer of the list that does not answer says so under its row`() = runTest {
        val phone = Phone(this)
        phone.knows(desk, HOME)
        val saved = phone.storage.values.toMap()
        phone.start()

        phone.tap(desk)
        phone.pass(1_999)
        assertIs<ConnectView.Connecting>(phone.flow.view.value)
        phone.pass(1)

        assertEquals(Failure(FailureCause.NO_ANSWER, desk.id), phone.home.failure)
        assertEquals(HomePage.HOME, phone.home.page)
        assertEquals(RowStatus.NO_ANSWER, phone.row(desk).status)
        assertEquals(saved, phone.storage.values)
    }

    /** SPEC-012 AC-21: the row and its message stay until the user leaves the screen. */
    @Test
    fun `leaving the first screen clears the message of the row`() = runTest {
        val phone = Phone(this)
        phone.knows(desk, HOME)
        phone.start()
        phone.tap(desk)
        phone.pass(2_100)

        phone.flow.open(HomePage.SETTINGS)
        phone.flow.back()

        assertNull(phone.home.failure)
        assertEquals(RowStatus.SEARCHING, phone.row(desk).status)
    }

    /** SPEC-012 AC-15: another known computer proved who it is, so there is nothing to warn about. */
    @Test
    fun `another known computer where the chosen one was is a failure without warning`() = runTest {
        val phone = Phone(this)
        phone.knows(desk, HOME)
        phone.knows(laptop, SECOND)
        phone.world.spots[HOME] = Spot.At(laptop)
        phone.start()

        phone.tap(desk)
        phone.pass(2_100)

        assertEquals(Failure(FailureCause.NO_ANSWER, desk.id), phone.home.failure)
        assertNull(phone.home.warning)
        assertEquals(emptyList(), phone.world.received(laptop))
        assertEquals(listOf(null), phone.world.sockets.map { it.key })
    }

    /** SPEC-002, "Erros": each refusal of the PIN goes back to its screen, with the digits gone. */
    @Test
    fun `a refused PIN goes back to the PIN screen`() = runTest {
        val cases = listOf(
            AuthRejectReason.PIN_INVALID to PinProblem.WRONG_PIN,
            AuthRejectReason.PIN_EXPIRED to PinProblem.EXPIRED_PIN,
            AuthRejectReason.LOCKED_OUT to PinProblem.LOCKED_OUT,
        )
        for ((reason, problem) in cases) {
            val phone = Phone(this)
            phone.world.spots[HOME] = Spot.At(desk)
            phone.start()
            phone.type(HOME)
            desk.rejects(reason)

            phone.enterPin()
            phone.pass(100)

            assertEquals(problem, phone.pinScreen.problem)
            assertEquals("", phone.pinScreen.digits)
            assertEquals(0, phone.pinScreen.lockoutSeconds)
            assertEquals(emptyList(), phone.world.open)
            phone.flow.typePin("1")
            assertNull(phone.pinScreen.problem)
        }
    }

    /** SPEC-002, "Erros": session_busy goes back to the first screen, with the address kept. */
    @Test
    fun `a computer in session with another phone sends back to where it was chosen`() = runTest {
        val phone = Phone(this)
        phone.knows(desk, HOME)
        phone.world.spots[HOME] = Spot.At(desk)
        phone.world.spots[SECOND] = Spot.At(laptop)
        phone.start()

        desk.rejects(AuthRejectReason.SESSION_BUSY)
        phone.tap(desk)
        phone.pass(100)
        assertEquals(Failure(FailureCause.SESSION_BUSY, desk.id), phone.home.failure)
        assertEquals(HomePage.HOME, phone.home.page)

        laptop.rejects(AuthRejectReason.SESSION_BUSY)
        phone.type(SECOND)
        assertNull(phone.pinScreen.problem)
        phone.enterPin()
        phone.pass(100)
        assertEquals(Failure(FailureCause.SESSION_BUSY, null), phone.home.failure)
        assertEquals(HomePage.ADDRESS to SECOND, phone.home.page to phone.home.address)
    }

    /** SPEC-002 AC-20: choosing another computer clears the message. */
    @Test
    fun `choosing another computer clears the message`() = runTest {
        val phone = Phone(this)
        phone.knows(desk, HOME)
        phone.knows(laptop, SECOND, authorized = false)
        phone.start()
        phone.tap(desk)
        phone.pass(2_100)

        phone.tap(laptop)
        phone.flow.back()

        assertNull(phone.home.failure)
    }

    /** SPEC-006: `replaced`, a cut connection or its end are a failure to connect before the session. */
    @Test
    fun `a connection that ends before the session is a failure to connect`() = runTest {
        for (reply in listOf(Reply.Send(Close(CloseReason.REPLACED)), Reply.Eof, Reply.Cut)) {
            val phone = Phone(this)
            phone.world.spots[HOME] = Spot.At(desk)
            phone.start()
            phone.type(HOME)
            desk.next += reply

            phone.enterPin()
            phone.pass(100)

            assertEquals(Failure(FailureCause.NO_ANSWER, null), phone.home.failure)
            assertEquals(emptyList(), phone.world.open)
        }
    }

    /** SPEC-002, "Erros", and SPEC-012: what cannot be read, or has no place, ends with a protocol error. */
    @Test
    fun `what cannot be read ends with a protocol error that the computer is told`() = runTest {
        for (reply in listOf(Reply.Garbled, Reply.Send(Hello(PROTOCOL_VERSION, Role.HOST, emptyList())))) {
            val phone = Phone(this)
            phone.world.spots[HOME] = Spot.At(desk)
            phone.start()
            phone.type(HOME)
            desk.next += reply

            phone.enterPin()
            phone.pass(100)

            assertEquals(EndReason.PROTOCOL_ERROR, phone.view<ConnectView.Ended>().reason)
            assertNull(phone.view<ConnectView.Ended>().returnText)
            assertEquals(listOf("farewell PROTOCOL_ERROR"), phone.host.calls)
            assertEquals(Close(CloseReason.PROTOCOL_ERROR), phone.world.received(desk).last())
            assertEquals(emptyList(), phone.world.open)
        }
    }

    /** SPEC-006: the computer closing before the session ends it with its reason. */
    @Test
    fun `the computer closing before the session ends with its reason`() = runTest {
        val cases = listOf(
            CloseReason.HOST_SHUTDOWN to EndReason.HOST_SHUTDOWN,
            CloseReason.ENDED_BY_HOST to EndReason.ENDED_BY_HOST,
        )
        for ((close, reason) in cases) {
            val phone = Phone(this)
            phone.world.spots[HOME] = Spot.At(desk)
            phone.start()
            phone.type(HOME)
            desk.next += Reply.Send(Close(close))

            phone.enterPin()
            phone.pass(100)

            assertEquals(reason, phone.view<ConnectView.Ended>().reason)
            assertEquals(emptyList(), phone.world.open)
        }
    }

    /** SPEC-012 Scenario 9: without a local network the rows say so, and a tap still tries. */
    @Test
    fun `without a local network the computer is out of reach and a tap tries anyway`() = runTest {
        val phone = Phone(this)
        phone.knows(desk, HOME)
        phone.flow.foreground(true)
        phone.noNetwork()
        assertEquals(RowStatus.OUT_OF_REACH, phone.row(desk).status)

        phone.tap(desk)
        phone.pass(2_100)

        assertEquals(RowStatus.NO_ANSWER, phone.row(desk).status)
        assertEquals(Failure(FailureCause.NO_ANSWER, desk.id), phone.home.failure)
        assertEquals(emptyList(), phone.world.questions)
    }

    /** SPEC-011 AC-12 and AC-19: a PIN left without answer keeps its key, which only that computer sees again. */
    @Test
    fun `a PIN without answer keeps the key for that computer`() = runTest {
        val phone = Phone(this)
        phone.world.spots[HOME] = Spot.At(desk)
        phone.start()
        phone.type(HOME)
        desk.next += Reply.Eof
        phone.enterPin()
        phone.pass(100)
        val key = phone.world.sockets.single().key!!
        assertTrue(key in phone.keyStore.keys)

        phone.type(HOME)
        phone.enterPin()
        phone.pass(100)

        assertEquals(key, phone.world.sockets.last().key)
        phone.view<ConnectView.InSession>()
        assertEquals(setOf(key), phone.keyStore.keys)
    }

    // ------------------------------------------------------------ the warning of a different computer

    /** SPEC-012 AC-15; SPEC-002 AC-9: at a saved address, when the right one is nowhere; nothing was sent. */
    @Test
    fun `an unknown computer at a saved address of the chosen one brings the warning`() = runTest {
        val phone = Phone(this)
        phone.knows(desk, HOME, SECOND)
        phone.world.spots[HOME] = Spot.At(stranger, proofMs = 20)
        phone.world.spots[SECOND] = Spot.At(other, proofMs = 40)
        val saved = phone.storage.values.toMap()
        phone.start()

        phone.tap(desk)
        phone.pass(2_100)

        assertEquals(Warning(HOME, "DESKTOP-SALA", WarningAction.FORGET_AND_PAIR), phone.home.warning)
        assertEquals(emptyList(), phone.world.received(stranger) + phone.world.received(other))
        assertEquals(saved, phone.storage.values)
        assertNull(phone.home.failure)
    }

    /** SPEC-012 AC-11: the text of a computer without a name cites only the address. */
    @Test
    fun `the warning of a computer without a name cites only the address`() = runTest {
        val unnamed = FakeComputer(5)
        val phone = Phone(this)
        phone.knows(unnamed, HOME)
        phone.world.spots[HOME] = Spot.At(stranger)
        phone.start()

        phone.tap(unnamed)
        phone.pass(2_100)

        assertEquals(Warning(HOME, null, WarningAction.FORGET_AND_PAIR), phone.home.warning)
    }

    /** SPEC-012 AC-15: found somewhere else, or an unknown that only the search knows of: no warning. */
    @Test
    fun `no warning when the right computer is found or the unknown only came from the search`() = runTest {
        val found = Phone(this)
        found.knows(desk, HOME)
        found.world.spots[HOME] = Spot.At(stranger)
        found.world.spots[ELSEWHERE] = Spot.At(desk)
        found.world.answering[desk] = ELSEWHERE
        found.start()
        found.tap(desk)
        found.pass(500)
        found.view<ConnectView.InSession>()

        val searched = Phone(this)
        searched.knows(laptop, HOME)
        searched.world.spots[ELSEWHERE] = Spot.At(stranger)
        searched.world.answering[laptop] = ELSEWHERE
        searched.start()
        searched.tap(laptop)
        searched.pass(2_100)
        assertNull(searched.home.warning)
        assertEquals(Failure(FailureCause.NO_ANSWER, laptop.id), searched.home.failure)
        assertEquals(emptyList(), searched.world.received(stranger))
    }

    /** SPEC-002, "Cancelar" and Back: the warning goes and nothing changes. */
    @Test
    fun `cancelling the warning keeps everything as it was`() = runTest {
        for (dismiss in listOf<ConnectFlow.() -> Unit>({ dismissWarning() }, { check(back()) })) {
            val phone = Phone(this)
            phone.knows(desk, HOME)
            phone.world.spots[HOME] = Spot.At(stranger)
            phone.start()
            phone.tap(desk)
            phone.pass(2_100)
            val saved = phone.storage.values.toMap()

            phone.flow.dismiss()

            assertNull(phone.home.warning)
            assertEquals(HomePage.HOME, phone.home.page)
            assertEquals(saved, phone.storage.values)
        }
    }

    /** SPEC-012 AC-40: "Parear mesmo assim" deletes nothing; the address moves only with the new session. */
    @Test
    fun `pair anyway holds the PIN screen to who answered and deletes nothing`() = runTest {
        val phone = Phone(this)
        phone.knows(desk, HOME, authorized = false)
        phone.world.spots[HOME] = Spot.At(stranger)
        phone.start()
        phone.type(HOME)
        phone.enterPin()
        phone.pass(100)
        val saved = phone.storage.values.toMap()
        // The other action is not offered on this warning.
        phone.flow.forgetAndPair()

        phone.flow.pairAnyway()
        phone.settle()

        assertEquals(PinLine.FIRST_CONNECTION_TO_COMPUTER, phone.pinScreen.line)
        assertEquals(HOME, phone.pinScreen.computer)
        assertEquals(saved, phone.storage.values)
        phone.enterPin("000000")
        phone.pass(100)
        assertEquals(PinProblem.WRONG_PIN, phone.pinScreen.problem)
        phone.enterPin()
        phone.pass(100)

        phone.view<ConnectView.InSession>()
        val before = phone.computers.find(desk.id)!!
        assertEquals(emptyList<String>() to HOME, before.addresses to before.formerAddress)
        assertEquals(listOf(HOME), phone.computers.find(stranger.id)!!.addresses)
    }

    /** SPEC-002, "Esquecer e parear de novo"; SPEC-012 AC-8 and AC-38: a first pairing with who answered. */
    @Test
    fun `forget and pair again deletes the old computer and pairs who answered`() = runTest {
        val phone = Phone(this)
        phone.knows(desk, HOME, SECOND)
        phone.world.spots[SECOND] = Spot.At(stranger)
        phone.start()
        phone.tap(desk)
        phone.pass(2_100)
        assertEquals(SECOND, phone.home.warning!!.address)
        // The other action is not offered on this warning.
        phone.flow.pairAnyway()

        phone.flow.forgetAndPair()
        phone.settle()

        assertNull(phone.computers.find(desk.id))
        assertEquals(emptySet(), phone.keyStore.keys)
        assertEquals(SECOND, phone.pinScreen.computer)
        assertEquals(PinLine.FIRST_CONNECTION_TO_COMPUTER, phone.pinScreen.line)
        phone.world.sockets.clear()
        phone.enterPin()
        phone.pass(100)
        assertEquals(listOf(SECOND), phone.world.dialed)
        assertIs<PairRequest>(phone.world.requests(stranger).single())
        phone.view<ConnectView.InSession>()
        assertEquals(emptyList(), phone.vault.onMain)
    }

    /** SPEC-002: a PIN screen held to a known computer after a typed address has the actions of the list. */
    @Test
    fun `the warning of a PIN screen held to a known computer offers to forget it`() = runTest {
        val phone = Phone(this)
        phone.knows(desk, HOME, authorized = false)
        phone.world.spots[ELSEWHERE] = Spot.At(desk)
        phone.start()
        phone.type(ELSEWHERE)
        phone.enterPin("000000")
        phone.pass(100)
        phone.world.spots.remove(ELSEWHERE)
        phone.world.spots[HOME] = Spot.At(stranger)

        phone.enterPin()
        phone.pass(2_100)

        assertEquals(Warning(HOME, "DESKTOP-SALA", WarningAction.FORGET_AND_PAIR), phone.home.warning)
    }

    // ------------------------------------------------------------ the lockout

    /** SPEC-002, "Casos-limite": the countdown belongs to the computer where the PIN was wrong. */
    @Test
    fun `the lockout counts down and belongs to its computer`() = runTest {
        val phone = Phone(this)
        phone.knows(desk, HOME, authorized = false)
        phone.world.spots[HOME] = Spot.At(desk)
        phone.start()
        phone.tap(desk)
        desk.rejects(AuthRejectReason.LOCKED_OUT, retryAfterMs = 10_000)
        phone.enterPin()
        phone.pass(100)
        assertEquals(10, phone.pinScreen.lockoutSeconds)
        assertNull(phone.pinScreen.problem)

        // Nothing leaves while it counts.
        phone.enterPin()
        assertEquals(1, phone.world.sockets.size)

        phone.flow.back()
        phone.type(SECOND)
        assertEquals(0, phone.pinScreen.lockoutSeconds)
        phone.flow.back()
        phone.flow.back()
        phone.pass(3_000)
        phone.tap(desk)
        assertEquals(7, phone.pinScreen.lockoutSeconds)

        phone.pass(7_000)
        assertEquals(0, phone.pinScreen.lockoutSeconds)
        phone.enterPin()
        phone.pass(100)
        phone.view<ConnectView.InSession>()
    }

    /** SPEC-002, "Casos-limite": typed again, the same address keeps the wait; another one does not show it. */
    @Test
    fun `the lockout of a typed address comes back with it`() = runTest {
        val phone = Phone(this)
        phone.world.spots[HOME] = Spot.At(desk)
        phone.start()
        phone.type(HOME)
        desk.rejects(AuthRejectReason.LOCKED_OUT, retryAfterMs = 60_000)
        phone.enterPin()
        phone.pass(100)

        phone.flow.back()
        phone.type(ELSEWHERE)
        assertEquals(0, phone.pinScreen.lockoutSeconds)
        phone.flow.back()
        phone.type(HOME)
        assertEquals(60, phone.pinScreen.lockoutSeconds)
    }
}
