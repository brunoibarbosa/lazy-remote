package dev.lazyremote.client

import dev.lazyremote.protocol.AuthRejectReason
import dev.lazyremote.protocol.Close
import dev.lazyremote.protocol.CloseReason
import dev.lazyremote.protocol.Hello
import dev.lazyremote.protocol.PROTOCOL_VERSION
import dev.lazyremote.protocol.ResumeRequest
import dev.lazyremote.protocol.Role
import dev.lazyremote.protocol.SessionAccepted
import java.util.Base64
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val HOME = "192.168.0.10:47321"
private const val SECOND = "192.168.0.11:47321"
private const val ELSEWHERE = "192.168.0.20:47321"

/** The session, its end and the way back after a drop (SPEC-002 and SPEC-006). */
@OptIn(ExperimentalCoroutinesApi::class)
class ConnectFlowSessionTest {

    private val desk = FakeComputer(1, "DESKTOP-SALA")
    private val laptop = FakeComputer(2, "NOTEBOOK")
    private val stranger = FakeComputer(3)

    /** In session with the desk at [HOME], which authorized the phone unless [authorizes] says otherwise. */
    private fun TestScope.session(authorizes: Boolean = true): Phone {
        desk.authorizesOnPairing = authorizes
        // Each phone numbers its keys from one.
        desk.authorizedKeys.clear()
        val phone = Phone(this)
        phone.start()
        phone.pair(desk, HOME)
        phone.world.sockets.clear()
        return phone
    }

    private val Phone.link get() = host.link!!
    private val Phone.reconnecting get() = view<ConnectView.InSession>().reconnecting!!

    private fun Phone.drop() {
        flow.connectionLost(link)
        settle()
    }

    private fun Phone.resumes() = world.requests(desk).filterIsInstance<ResumeRequest>()

    // ------------------------------------------------------------ the session and its end

    /** SPEC-006 AC-1 and SPEC-002: ending says goodbye, forgets the token and the computer stays as it was. */
    @Test
    fun `ending the session says goodbye and ends it`() = runTest {
        val phone = session()
        val link = phone.link

        phone.flow.endSession()
        phone.settle()

        val ended = phone.view<ConnectView.Ended>()
        assertEquals("DESKTOP-SALA" to EndReason.ENDED_BY_CLIENT, ended.computer to ended.reason)
        assertNull(ended.returnText)
        assertEquals(listOf("connected", "ended", "farewell ENDED_BY_CLIENT"), phone.host.calls)
        assertEquals(Close(CloseReason.ENDED_BY_CLIENT), link.socket.sent.last())
        assertTrue(link.socket.isClosed)
        phone.flow.connectionLost(link)
        phone.pass(40_000)
        assertEquals(emptyList(), phone.world.dialed)
    }

    /** SPEC-006 AC-6: a `Close` of the computer ends the session, and the closing connection is not a drop. */
    @Test
    fun `the computer ending the session ends it for good`() = runTest {
        for (reason in listOf(CloseReason.ENDED_BY_HOST, CloseReason.HOST_SHUTDOWN)) {
            val phone = session()
            val link = phone.link

            phone.flow.closedByComputer(link, reason)
            phone.flow.connectionLost(link)
            phone.pass(40_000)

            assertEquals(EndReason.of(reason), phone.view<ConnectView.Ended>().reason)
            assertEquals(listOf("connected", "ended"), phone.host.calls)
            assertTrue(link.socket.isClosed)
            assertEquals(emptyList(), phone.world.dialed)
        }
    }

    /** SPEC-006: `replaced` in the session is a drop. */
    @Test
    fun `replaced in the session is a drop`() = runTest {
        val phone = session()

        phone.flow.closedByComputer(phone.link, CloseReason.REPLACED)
        phone.pass(600)

        assertEquals(listOf("connected", "dropped", "resumed"), phone.host.calls)
        assertEquals(1, phone.resumes().size)
    }

    /** SPEC-001 and SPEC-006: what cannot be read in the session ends it, and the computer is told. */
    @Test
    fun `a protocol error in the session ends it and tells the computer`() = runTest {
        val phone = session()
        val link = phone.link

        phone.flow.protocolError(link)
        phone.settle()

        assertEquals(EndReason.PROTOCOL_ERROR, phone.view<ConnectView.Ended>().reason)
        assertEquals(listOf("connected", "ended", "farewell PROTOCOL_ERROR"), phone.host.calls)
        assertEquals(Close(CloseReason.PROTOCOL_ERROR), link.socket.sent.last())
        assertTrue(link.socket.isClosed)
    }

    /** SPEC-002 AC-18: Back in the session is not the flow's, which asks before ending it. */
    @Test
    fun `back in the session and while coming back is not the flow's`() = runTest {
        val phone = session()
        assertFalse(phone.flow.back())
        phone.world.spots.clear()
        phone.drop()
        assertFalse(phone.flow.back())
        assertIs<ConnectView.InSession>(phone.flow.view.value)
    }

    /** SPEC-002 AC-16: a tap or an answer that comes late changes nothing. */
    @Test
    fun `what does not belong to the screen changes nothing`() = runTest {
        val phone = session()
        val inSession = phone.flow.view.value
        val link = phone.link
        val attempts: List<ConnectFlow.() -> Unit> = listOf(
            { connectTo(desk.id) },
            { forget(desk.id) },
            { typeAddress(SECOND) },
            { confirmAddress() },
            { qrScanned(SECOND) },
            { typePin("1") },
            { confirmPin() },
            { cancel() },
            { connectAgain() },
            { leaveEnded() },
            { dismissWarning() },
            { pairAnyway() },
            { forgetAndPair() },
        )
        attempts.forEach { phone.flow.it() }
        phone.pass(1_000)
        assertEquals(inSession, phone.flow.view.value)
        assertEquals(listOf("connected"), phone.host.calls)
        assertEquals(emptyList(), phone.world.dialed)

        phone.drop()
        phone.pass(600)
        phone.flow.connectionLost(link)
        phone.flow.closedByComputer(link, CloseReason.ENDED_BY_HOST)
        phone.flow.protocolError(link)
        phone.pass(100)
        assertEquals(listOf("connected", "dropped", "resumed"), phone.host.calls)
    }

    /** SPEC-002, "Casos-limite": cancelling as the computer accepts has no effect, and the session starts. */
    @Test
    fun `cancelling after the computer accepted has no effect`() = runTest {
        val phone = Phone(this)
        phone.world.spots[HOME] = Spot.At(desk)
        phone.start()
        phone.type(HOME)
        phone.world.onKept = { phone.flow.cancel() }

        phone.enterPin()
        phone.pass(100)

        assertIs<ConnectView.InSession>(phone.flow.view.value)
        assertEquals(listOf("connected"), phone.host.calls)
        assertEquals(listOf(HOME), phone.world.open)
    }

    /** The same from the first thing that is written about the acceptance, since writing takes time. */
    @Test
    fun `cancelling while what the acceptance brought is written has no effect`() = runTest {
        var hasAnswered = false
        var cancelled = 0
        lateinit var phone: Phone
        phone = Phone(this, preferences = { kept ->
            object : KeyValueStorage by kept {
                override fun write(changes: Map<String, String?>) {
                    if (hasAnswered && cancelled++ == 0) phone.flow.cancel()
                    kept.write(changes)
                }
            }
        })
        phone.world.spots[HOME] = Spot.At(desk)
        phone.start()
        phone.type(HOME)
        phone.world.onReply = { _, message -> hasAnswered = message is SessionAccepted }

        phone.enterPin()
        phone.pass(100)

        assertTrue(cancelled > 0)
        assertIs<ConnectView.InSession>(phone.flow.view.value)
        assertEquals(listOf("connected"), phone.host.calls)
        assertEquals(listOf(HOME), phone.world.open)
        assertEquals(listOf(desk.id), phone.computers.all().map { it.id })
    }

    /**
     * The user gives up as the computer accepts, before the phone knows of it: the computer is told, or it would take
     * it for a drop and hold the session (SPEC-006).
     */
    @Test
    fun `an acceptance that comes after giving up is said goodbye to`() = runTest {
        val givingUp = listOf<ConnectFlow.() -> Unit>({ cancel() }, { close() })
        for (giveUp in givingUp) {
            val phone = Phone(this)
            phone.world.spots[HOME] = Spot.At(desk)
            phone.start()
            phone.type(HOME)
            phone.world.onRequest = { _, _ -> phone.flow.giveUp() }

            phone.enterPin()
            phone.pass(100)

            assertEquals(listOf("farewell ENDED_BY_CLIENT"), phone.host.calls)
            assertEquals(emptyList(), phone.world.open)
        }
    }

    @Test
    fun `a session that comes back after it was ended is said goodbye to`() = runTest {
        val phone = session()
        phone.world.onRequest = { _, _ -> phone.flow.endSession() }

        phone.drop()
        phone.pass(600)

        assertEquals(listOf("connected", "dropped", "ended", "farewell ENDED_BY_CLIENT"), phone.host.calls)
        assertEquals(emptyList(), phone.world.open)
    }

    /** SPEC-012 AC-12: cancelling leaves nothing open, also when an answer that ends the attempt comes just then. */
    @Test
    fun `an answer that cannot be read as the user cancels leaves nothing open`() = runTest {
        val phone = Phone(this)
        phone.world.spots[HOME] = Spot.At(desk)
        phone.start()
        phone.type(HOME)
        desk.next += Reply.Garbled
        phone.world.onRequest = { _, _ -> phone.flow.cancel() }

        phone.enterPin()
        phone.pass(100)

        assertIs<ConnectView.Pin>(phone.flow.view.value)
        assertEquals(emptyList(), phone.world.open)
    }

    /** SPEC-006: leaving the app for good says goodbye, also to a session that was just accepted. */
    @Test
    fun `closing the app says goodbye to the session, also one just accepted`() = runTest {
        for (justAccepted in listOf(false, true)) {
            val phone = Phone(this)
            phone.world.spots[HOME] = Spot.At(desk)
            phone.start()
            phone.type(HOME)
            if (justAccepted) phone.world.onKept = { phone.flow.close() }

            phone.enterPin()
            phone.pass(100)
            if (!justAccepted) phone.flow.close()
            phone.settle()

            assertEquals(1, phone.host.calls.count { it == "farewell ENDED_BY_CLIENT" })
            assertFalse("farewell lost" in phone.host.calls)
            assertEquals(emptyList(), phone.world.open)
        }
    }

    /** SPEC-006: Android cancels the scope of a view model before it tells it that it is going away. */
    @Test
    fun `closing after the scope was cancelled still says goodbye`() = runTest {
        val scope = CoroutineScope(backgroundScope.coroutineContext + Job())
        val phone = Phone(this, scope = scope)
        phone.start()
        phone.pair(desk, HOME)

        scope.cancel()
        phone.flow.close()

        assertEquals("farewell ENDED_BY_CLIENT", phone.host.calls.last())
        assertEquals(emptyList(), phone.world.open)
    }

    /** SPEC-002, "Token e reconexão no cliente": the token stays in memory, never in storage. */
    @Test
    fun `the token is kept in memory only`() = runTest {
        val phone = session()
        val token = desk.token!!

        phone.drop()
        phone.pass(600)

        assertContentEquals(token, phone.resumes().single().token)
        val stored = phone.storage.values.entries.joinToString { "${it.key}=${it.value}" }
        val hex = token.joinToString("") { "%02x".format(it) }
        for (written in listOf(Base64.getEncoder().encodeToString(token), hex)) assertFalse(written in stored)
    }

    // ------------------------------------------------------------ coming back after a drop

    /** What happens to the network after a drop, and when the attempts and the end are expected. */
    private class Timeline(
        val name: String,
        val attemptsAt: List<Long>,
        val endsAt: Long,
        val goneAt: Long? = null,
        val backAt: Long? = null,
        val spot: Spot = Spot.Refused(),
        val byDefaultRoute: Boolean = false,
    )

    /** SPEC-002 AC-11 and AC-27 to AC-30, with the whole flow and the table of "Token e reconexão no cliente". */
    @Test
    fun `the attempts and the end come when the policy and the network say`() = runTest {
        val silent = Spot.Silent
        val all = listOf(500L, 3_500, 7_500, 13_500, 22_500)
        val timelines = listOf(
            Timeline("network all along", all, 24_500),
            Timeline("default route", all, 24_500, goneAt = 100, byDefaultRoute = true),
            Timeline("gone until 12 s", listOf(12_000, 15_000, 19_000, 25_000), 30_000, 100, 12_000),
            Timeline("blink in a wait", listOf(500, 3_200, 7_200, 13_200, 22_200), 24_200, 2_800, 3_200),
            Timeline("gone in an attempt", listOf(500, 10_000, 14_000, 20_000, 29_000), 30_000, 1_000, 10_000),
            Timeline("never back", emptyList(), 30_000, 100),
            Timeline("gone after the first", listOf(500), 30_000, 3_000),
            Timeline("three seconds each", listOf(500, 4_500, 9_500, 16_500, 26_500), 29_500, spot = silent),
            Timeline("three, late", listOf(12_000, 16_000, 21_000, 28_000), 30_000, 100, 12_000, spot = silent),
        )
        for (timeline in timelines) {
            val phone = Phone(this)
            if (timeline.byDefaultRoute) phone.world.actualRoute = { Route.Default }
            desk.authorizedKeys.clear()
            phone.start()
            phone.pair(desk, HOME)
            phone.world.spots[HOME] = timeline.spot
            phone.world.sockets.clear()
            val droppedAt = phone.now
            val numbers = mutableSetOf<Int>()
            var waited = false

            phone.drop()
            var endedAt: Long? = null
            for (at in 100L..31_000 step 100) {
                phone.pass(100)
                if (at == timeline.goneAt) phone.noNetwork()
                if (at == timeline.backAt) phone.wifi(handle = 2)
                val view = phone.flow.view.value
                if (view is ConnectView.InSession) {
                    numbers += view.reconnecting!!.attempt
                    waited = waited || view.reconnecting!!.isWaitingForNetwork
                } else if (endedAt == null) {
                    endedAt = at
                }
            }

            val starts = phone.world.sockets.map { it.openedAtMs - droppedAt }
            assertEquals(timeline.attemptsAt, starts, timeline.name)
            assertEquals(timeline.endsAt, endedAt, timeline.name)
            assertEquals((0..timeline.attemptsAt.size).toSet(), numbers, timeline.name)
            val isWaitingExpected = timeline.goneAt != null && !timeline.byDefaultRoute
            assertEquals(isWaitingExpected, waited, timeline.name)
            val ended = phone.view<ConnectView.Ended>()
            assertEquals(EndReason.CONNECTION_LOST to ReturnText.WITHOUT_PIN, ended.reason to ended.returnText)
            assertTrue(phone.world.sockets.all { it.connectTimeoutMs == 3_000 })
            assertEquals(emptyList(), phone.world.open)
        }
    }

    /** SPEC-002 AC-32: any local network serves, and the attempt that waits starts at once. */
    @Test
    fun `a cable in place of the wifi starts the attempt that waits`() = runTest {
        val phone = session()
        phone.world.spots[HOME] = Spot.Refused()
        phone.noNetwork()
        phone.drop()
        phone.pass(5_000)
        assertTrue(phone.reconnecting.isWaitingForNetwork)

        val cable = PhoneNetwork(9, NetworkKind.CABLE, "eth0", listOf(WIFI_ADDRESS))
        phone.flow.networksChanged(listOf(cable), emptyList())
        phone.settle()

        assertFalse(phone.reconnecting.isWaitingForNetwork)
        assertEquals(listOf(phone.now), phone.world.sockets.map { it.openedAtMs })
        assertEquals(Route.Through(9), phone.world.sockets.single().route)
    }

    /** SPEC-002: the network is waited for by the way of the latest connection, not of the first. */
    @Test
    fun `each return waits for the network by the way of the new connection`() = runTest {
        val phone = Phone(this)
        phone.world.actualRoute = { Route.Default }
        phone.start()
        phone.pair(desk, HOME)
        phone.world.actualRoute = { it }
        phone.noNetwork()
        phone.drop()
        phone.pass(600)
        assertEquals(listOf("connected", "dropped", "resumed"), phone.host.calls)

        phone.world.sockets.clear()
        phone.wifi()
        phone.drop()
        phone.pass(600)
        phone.noNetwork()
        phone.drop()
        phone.pass(5_000)

        assertTrue(phone.reconnecting.isWaitingForNetwork)
    }

    /** SPEC-002 AC-31 and SPEC-012 AC-13: found at its new address and resumed with the token, without a PIN. */
    @Test
    fun `a computer that moved is found by the search and resumed`() = runTest {
        val phone = session()
        phone.world.spots.remove(HOME)
        phone.world.spots[ELSEWHERE] = Spot.At(desk)
        phone.world.answering[desk] = ELSEWHERE

        phone.drop()
        phone.pass(1_000)

        assertEquals(listOf("connected", "dropped", "resumed"), phone.host.calls)
        assertNull(phone.view<ConnectView.InSession>().reconnecting)
        assertEquals(listOf(ELSEWHERE, HOME), phone.computers.find(desk.id)!!.addresses)
        assertEquals(1, phone.resumes().size)

        // The address of the session is now that one.
        phone.world.sockets.clear()
        phone.drop()
        phone.pass(600)
        assertEquals(setOf(HOME, ELSEWHERE), phone.world.dialed.toSet())
    }

    /** SPEC-002, "Erros": a refused token ends the session, which the computer may have ended on purpose. */
    @Test
    fun `a refused token ends the session at once`() = runTest {
        for (authorizes in listOf(true, false)) {
            val phone = session(authorizes)
            desk.forgetsSession()

            phone.drop()
            phone.pass(600)

            val ended = phone.view<ConnectView.Ended>()
            assertEquals(EndReason.CONNECTION_LOST, ended.reason)
            assertEquals(if (authorizes) ReturnText.SESSION_OVER else ReturnText.NEW_PIN, ended.returnText)
            assertEquals(1, phone.world.sockets.size)
        }
    }

    /** SPEC-002 AC-11 and SPEC-006: the other ends of a return, each with its reason. */
    @Test
    fun `a return ends with the reason of the computer`() = runTest {
        val cases = listOf(
            Reply.Send(Close(CloseReason.HOST_SHUTDOWN)) to EndReason.HOST_SHUTDOWN,
            Reply.Send(Close(CloseReason.ENDED_BY_HOST)) to EndReason.ENDED_BY_HOST,
            Reply.Garbled to EndReason.PROTOCOL_ERROR,
        )
        for ((reply, reason) in cases) {
            val phone = session()
            desk.next += reply

            phone.drop()
            phone.pass(600)

            assertEquals(reason, phone.view<ConnectView.Ended>().reason)
            assertEquals(emptyList(), phone.world.open)
        }
    }

    /** SPEC-002 AC-11: what is not an answer to the return calls for another attempt. */
    @Test
    fun `an answer out of turn on the way back calls for another attempt`() = runTest {
        val phone = session()
        desk.next += Reply.Send(Hello(PROTOCOL_VERSION, Role.HOST, emptyList()))

        phone.drop()
        phone.pass(2_600)
        assertEquals(listOf("connected", "dropped"), phone.host.calls)
        assertEquals(emptyList(), phone.world.open)
        phone.pass(1_000)

        assertEquals(listOf("connected", "dropped", "resumed"), phone.host.calls)
    }

    /** SPEC-002, "Duração": `AuthRejected` ends the attempt at once; else it does not fail before 2 s. */
    @Test
    fun `an attempt that fails on the way back lasts two seconds`() = runTest {
        val phone = session()
        desk.next += Reply.Eof

        phone.drop()
        phone.pass(2_400)
        assertEquals(1, phone.reconnecting.attempt)
        phone.pass(1_200)

        assertEquals(listOf("connected", "dropped", "resumed"), phone.host.calls)
        val first = phone.world.sockets.first().openedAtMs
        assertEquals(listOf(500L, 3_500), phone.world.sockets.map { it.openedAtMs - first + 500 })
    }

    /** SPEC-002, "Política": 3 s for each attempt on the way back. */
    @Test
    fun `each attempt on the way back has three seconds`() = runTest {
        val phone = session()
        phone.world.spots[HOME] = Spot.At(desk, answerMs = 2_900)
        phone.drop()
        phone.pass(3_600)
        assertEquals(listOf("connected", "dropped", "resumed"), phone.host.calls)

        phone.world.spots[HOME] = Spot.At(desk, answerMs = 3_100)
        phone.drop()
        phone.pass(30_000)

        assertEquals(EndReason.CONNECTION_LOST, phone.view<ConnectView.Ended>().reason)
    }

    /** SPEC-002, "Política": the computer accepts as the 3 s end, and the session is back without another wait. */
    @Test
    fun `an acceptance as the deadline of an attempt passes resumes at once`() = runTest {
        val phone = session()
        phone.world.spots[HOME] = Spot.At(desk, answerMs = 2_900)
        // The deadline passes while the phone writes what the acceptance brought.
        phone.world.onKept = { testScheduler.advanceTimeBy(200) }

        phone.drop()
        phone.pass(3_700)

        assertEquals(listOf("connected", "dropped", "resumed"), phone.host.calls)
        assertEquals(1, phone.resumes().size)
        assertEquals(listOf(HOME), phone.world.open)
    }

    /** SPEC-006: ending the session while coming back stops the attempts and ends it. */
    @Test
    fun `ending while coming back stops the attempts`() = runTest {
        val phone = session()
        phone.world.spots[HOME] = Spot.Silent
        phone.drop()
        phone.pass(1_000)

        phone.flow.endSession()
        phone.pass(30_000)

        assertEquals(EndReason.ENDED_BY_CLIENT, phone.view<ConnectView.Ended>().reason)
        assertEquals(1, phone.world.sockets.size)
        assertEquals(emptyList(), phone.world.open)
    }

    // ------------------------------------------------------------ the warning at the end of a return

    /** SPEC-002 AC-33: the computer never proved who it is, and an unknown one answered at its address. */
    @Test
    fun `the warning comes at the end of a return, and the token goes`() = runTest {
        val phone = session()
        phone.world.spots[HOME] = Spot.At(stranger)

        phone.drop()
        phone.pass(24_400)
        assertIs<ConnectView.InSession>(phone.flow.view.value)
        phone.pass(100)

        assertEquals(Warning(HOME, "DESKTOP-SALA", WarningAction.FORGET_AND_PAIR), phone.home.warning)
        assertEquals(HomePage.HOME, phone.home.page)
        assertEquals(listOf("connected", "dropped", "ended"), phone.host.calls)
        assertEquals(emptyList(), phone.world.received(stranger))
        assertEquals(5, phone.world.sockets.size)

        phone.flow.forgetAndPair()
        phone.settle()
        assertEquals(HomePage.HOME, phone.pinScreen.back)
        assertEquals(PinLine.FIRST_CONNECTION_TO_COMPUTER, phone.pinScreen.line)
        phone.enterPin()
        phone.pass(100)
        assertEquals(emptyList(), phone.world.requests(stranger).filterIsInstance<ResumeRequest>())
    }

    /** SPEC-002 AC-33: proved once, or an unknown only elsewhere: the connection is lost, without a warning. */
    @Test
    fun `no warning when the computer proved itself once or the unknown was elsewhere`() = runTest {
        val proved = session()
        proved.world.spots[HOME] = Spot.At(stranger)
        proved.world.spots[ELSEWHERE] = Spot.At(desk)
        proved.world.answering[desk] = ELSEWHERE
        desk.next += List(5) { Reply.Eof }
        proved.drop()
        proved.pass(30_000)
        assertEquals(EndReason.CONNECTION_LOST, proved.view<ConnectView.Ended>().reason)

        val phone = Phone(this)
        phone.knows(desk, SECOND)
        phone.start()
        phone.pair(desk, HOME)
        phone.world.spots[SECOND] = Spot.At(stranger)
        phone.world.spots.remove(HOME)
        phone.drop()
        phone.pass(30_000)

        assertEquals(EndReason.CONNECTION_LOST, phone.view<ConnectView.Ended>().reason)
    }
}
