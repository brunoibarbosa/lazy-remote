package dev.lazyremote.app

import android.content.Context
import android.os.SystemClock
import dev.lazyremote.client.ConnectView
import dev.lazyremote.client.EndReason
import dev.lazyremote.client.HomePage
import dev.lazyremote.client.LocalAddress
import dev.lazyremote.client.PhoneInterface
import dev.lazyremote.client.PinLine
import dev.lazyremote.client.Route
import dev.lazyremote.client.RowStatus
import dev.lazyremote.client.ScreenMode
import dev.lazyremote.client.SessionWindow
import dev.lazyremote.client.WarningAction
import dev.lazyremote.protocol.AuthorizedRequest
import dev.lazyremote.protocol.Close
import dev.lazyremote.protocol.CloseReason
import dev.lazyremote.protocol.KeyframeRequest
import dev.lazyremote.protocol.PairRequest
import dev.lazyremote.protocol.Ping
import dev.lazyremote.protocol.Pong
import dev.lazyremote.protocol.ProtocolException
import dev.lazyremote.protocol.ResumeRequest
import dev.lazyremote.protocol.TruncatedFrameException
import dev.lazyremote.protocol.VideoPause
import dev.lazyremote.protocol.VideoResume
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

private val ACCESS_POINT =
    PhoneInterface("ap0", listOf(LocalAddress("192.168.43.1", 24, "192.168.43.255")))

/**
 * The view model as the app makes it, with the flow, the session and the Android parts wired together, on a phone whose
 * computers, search, interfaces and keys are made up.
 */
@RunWith(RobolectricTestRunner::class)
class SessionViewModelTest {
    private val phone = FakePhone()
    private val computer = phone.computer(1, "192.168.0.10:47321")

    @Before
    fun onWifi() = phone.wifiUp()

    @After
    fun close() = phone.close()

    // ---------------------------------------------------------------- from the first screen to the session

    @Test
    fun `SPEC-002 AC-16 - the address and the PIN lead to a session, which pings and answers the computer`() {
        val vm = open()
        vm.onWindow(SessionWindow(width = 720f, height = 1600f, density = 2f))
        vm.enterAddress(computer.address)
        assertEquals(PinLine.FIRST_CONNECTION_TO_ADDRESS, (vm.screen as ConnectView.Pin).line)
        vm.enterPin(computer.pin)
        waitFor("the session") { vm.screen is ConnectView.InSession }

        assertEquals("PC-1", (vm.screen as ConnectView.InSession).computer)
        // What the activity said before the session began: without a window, the session would take it for lying down.
        assertEquals(ScreenMode.PORTRAIT, checkNotNull(vm.session.value).view.mode)
        val link = computer.link
        assertEquals(computer.pin, (link.sent[1] as PairRequest).pin)
        waitFor("a ping") { link.sent.any { it is Ping } }
        link.push(Ping(7))
        waitFor("its answer") { link.sent.any { it is Pong && it.echoUs == 7L } }
        // The key that the computer saw stays in the phone.
        assertEquals(setOf(link.key), phone.keys.toSet())
    }

    @Test
    fun `SPEC-011 AC-12 SPEC-012 AC-4 - at the next start the computer is listed, and connects without a PIN`() {
        val first = open()
        first.pairWith(computer)
        val key = computer.link.key
        first.leaveSession()
        phone.closeApp()

        val again = open()
        waitFor("the list") { again.flow!!.rows.value.isNotEmpty() }
        assertEquals("PC-1", again.flow!!.rows.value.single().name)
        again.flow!!.connectTo(computer.id)
        waitFor("the session") { again.screen is ConnectView.InSession }
        assertEquals(AuthorizedRequest, computer.link.sent[1])
        assertEquals(key, computer.link.key)
        // The file keeps the name that it always had, which the computers and keys of the phone are in.
        val app = RuntimeEnvironment.getApplication()
        assertFalse(app.getSharedPreferences("lazy-remote", Context.MODE_PRIVATE).all.isEmpty())
    }

    @Test
    fun `SPEC-012 AC-13 - a computer that changed address is found by the search and connected without a PIN`() {
        val vm = open()
        vm.pairWith(computer)
        vm.leaveSession()
        computer.address = "192.168.0.77:47321"
        phone.answersSearch(computer)
        vm.flow!!.connectTo(computer.id)
        waitFor("the session") { vm.screen is ConnectView.InSession }
        assertEquals(computer.address, computer.link.address)
        assertEquals(AuthorizedRequest, computer.link.sent[1])
    }

    // ---------------------------------------------------------------- drops

    @Test
    fun `SPEC-002 AC-11 - a drop brings back the same session, on a new connection, with the token`() {
        val vm = open()
        vm.pairWith(computer)
        val session = vm.session.value
        val first = computer.link
        first.breakWith()
        waitFor("the return") { computer.links.size == 2 && vm.isConnected }

        assertTrue(first.isClosed)
        assertSame(session, vm.session.value)
        val second = computer.link
        assertTrue(second.sent[1] is ResumeRequest)
        // Only the new connection is pinged, once a second.
        waitFor("a ping on it") { second.sent.any { it is Ping } }
        val pings = second.sent.count { it is Ping }
        advance(4_000)
        assertTrue(second.sent.count { it is Ping } - pings <= 5)
    }

    @Test
    fun `SPEC-002 AC-11 - a connection that can't be written to is a drop too`() {
        val vm = open()
        vm.pairWith(computer)
        val first = computer.link
        first.failsWrites = true
        waitFor("the return") { computer.links.size == 2 && vm.isConnected }
        assertTrue(first.isClosed)
    }

    @Test
    fun `SPEC-001 AC-10 - the computer is pinged once a second, and its silence for the time it set is a drop`() {
        // The clock of the phone goes by faster than this one: a second of it takes much less than this.
        computer.timeoutMs = 1_000
        val vm = open()
        vm.pairWith(computer)
        val first = computer.link
        val before = first.sent.count { it is Ping }
        advance(10_000)
        assertTrue(first.sent.count { it is Ping } - before in 9..11)
        assertTrue(vm.isConnected)

        computer.isMute = true
        waitFor("the drop") { vm.reconnecting != null }
        assertTrue(first.isClosed)
        computer.isMute = false
        waitFor("the return") { computer.links.size == 2 && vm.isConnected }
    }

    @Test
    fun `SPEC-001 AC-18 - a connection cut in the middle of a message is a drop, not a protocol error`() {
        val vm = open()
        vm.pairWith(computer)
        val session = vm.session.value
        computer.link.breakWith(TruncatedFrameException("cut"))
        waitFor("the return") { computer.links.size == 2 && vm.isConnected }
        assertTrue(computer.link.sent[1] is ResumeRequest)
        assertSame(session, vm.session.value)
    }

    @Test
    fun `SPEC-006 - a replaced connection is a drop, not the end of the session`() {
        val vm = open()
        vm.pairWith(computer)
        val session = vm.session.value
        computer.link.push(Close(CloseReason.REPLACED))
        waitFor("the return") { computer.links.size == 2 && vm.isConnected }
        assertSame(session, vm.session.value)
    }

    @Test
    fun `SPEC-002 AC-27 - without a local network the return waits, and goes on when one comes back`() {
        val vm = open()
        vm.pairWith(computer)
        phone.wifiDown()
        computer.link.breakWith()
        waitFor("the wait") { vm.reconnecting?.isWaitingForNetwork == true }
        advance(10_000)
        assertEquals(1, computer.links.size)

        phone.wifiUp(id = 2)
        waitFor("the return") { computer.links.size == 2 && vm.isConnected }
        assertEquals(Route.Through(phone.network(2).networkHandle), computer.link.route)
    }

    // ---------------------------------------------------------------- the end

    @Test
    fun `SPEC-006 AC-1 - ending the session says goodbye last, and closes`() {
        val vm = open()
        vm.pairWith(computer)
        val link = computer.link
        waitFor("a ping") { link.sent.any { it is Ping } }
        vm.flow!!.endSession()
        waitFor("the connection to close") { link.isClosed }
        assertEquals(Close(CloseReason.ENDED_BY_CLIENT), link.sent.last())
        assertNull(vm.session.value)
        assertEquals(EndReason.ENDED_BY_CLIENT, (vm.screen as ConnectView.Ended).reason)
    }

    @Test
    fun `SPEC-006 AC-6 - the computer ending the session ends it here, without coming back`() {
        val vm = open()
        vm.pairWith(computer)
        val link = computer.link
        link.push(Close(CloseReason.ENDED_BY_HOST))
        waitFor("the end") { vm.screen is ConnectView.Ended }
        assertEquals(EndReason.ENDED_BY_HOST, (vm.screen as ConnectView.Ended).reason)
        assertNull(vm.session.value)
        assertTrue(link.isClosed)
        advance(20_000)
        assertEquals(1, computer.links.size)
    }

    @Test
    fun `SPEC-001 - what can't be read ends the session with a protocol error, said to the computer`() {
        val vm = open()
        vm.pairWith(computer)
        val link = computer.link
        link.breakWith(ProtocolException("garbled"))
        waitFor("the end") { vm.screen is ConnectView.Ended }
        assertEquals(EndReason.PROTOCOL_ERROR, (vm.screen as ConnectView.Ended).reason)
        waitFor("the connection to close") { link.isClosed }
        assertEquals(Close(CloseReason.PROTOCOL_ERROR), link.sent.last())
    }

    @Test
    fun `SPEC-006 AC-14 - Conectar de novo goes back to the computer, in a session of its own`() {
        val vm = open()
        vm.pairWith(computer)
        val old = vm.session.value
        computer.link.push(Close(CloseReason.ENDED_BY_HOST))
        waitFor("the end") { vm.screen is ConnectView.Ended }
        vm.flow!!.connectAgain()
        waitFor("the session") { vm.screen is ConnectView.InSession }
        assertEquals(AuthorizedRequest, computer.link.sent[1])
        assertNotSame(old, checkNotNull(vm.session.value))
    }

    // ---------------------------------------------------------------- the warning of a different computer

    @Test
    fun `SPEC-012 AC-15 - a stranger in place of a known computer gets nothing until Esquecer e parear de novo`() {
        val vm = open()
        vm.pairWith(computer)
        val key = computer.link.key
        vm.leaveSession()
        phone.unplug(computer)
        val stranger = phone.computer(2, computer.address)

        vm.flow!!.connectTo(computer.id)
        waitFor("the warning") { vm.warning != null }
        assertEquals(WarningAction.FORGET_AND_PAIR, vm.warning!!.action)
        assertTrue(stranger.links.isEmpty())
        assertEquals(setOf(key), phone.keys.toSet())

        vm.flow!!.forgetAndPair()
        waitFor("the key of the forgotten one to go") { key !in phone.keys }
        vm.enterPin(stranger.pin)
        waitFor("the session") { vm.screen is ConnectView.InSession }
        assertEquals("PC-2", (vm.screen as ConnectView.InSession).computer)
    }

    @Test
    fun `SPEC-012 AC-40 - Parear mesmo assim pairs with who answered, and forgets nothing`() {
        val vm = open()
        vm.pairWith(computer)
        val key = computer.link.key
        vm.leaveSession()
        phone.unplug(computer)
        val stranger = phone.computer(2, computer.address)

        // The address of a computer that authorized the phone goes straight to connecting.
        vm.enterAddress(computer.address)
        waitFor("the warning") { vm.warning != null }
        assertEquals(WarningAction.PAIR_ANYWAY, vm.warning!!.action)
        assertTrue(stranger.links.isEmpty())
        vm.flow!!.pairAnyway()
        vm.enterPin(stranger.pin)
        waitFor("the session") { vm.screen is ConnectView.InSession }
        assertEquals("PC-2", (vm.screen as ConnectView.InSession).computer)
        assertTrue(key in phone.keys)
    }

    // ---------------------------------------------------------------- the app and the phone

    @Test
    fun `SPEC-006 AC-12 - in the background the session pauses the video, and resumes it on the way back`() {
        val vm = open()
        vm.pairWith(computer)
        val session = vm.session.value
        val link = computer.link
        vm.onAppBackground()
        waitFor("the pause") { VideoPause in link.sent }
        vm.onAppForeground()
        waitFor("the video back") { VideoResume in link.sent && KeyframeRequest in link.sent }
        assertSame(session, vm.session.value)
    }

    @Test
    fun `SPEC-012 AC-30 AC-31 - the list asks the network about the computers, only in the foreground`() {
        phone.answersSearch(computer)
        val vm = open()
        vm.pairWith(computer)
        vm.leaveSession()
        val wifi = Route.Through(phone.network(1).networkHandle)
        waitFor("a question by the Wi-Fi network") { phone.questions.any { to -> to.any { it.route == wifi } } }
        waitFor("the answer on the row") { vm.flow!!.rows.value.single().status == RowStatus.AVAILABLE }

        vm.onAppBackground()
        advance(500)
        val asked = phone.questions.size
        advance(15_000)
        assertEquals(asked, phone.questions.size)
        vm.onAppForeground()
        advance(100)
        assertTrue(phone.questions.size > asked)
    }

    @Test
    fun `SPEC-012 AC-30 AC-31 - without a network nothing is asked, and one that comes back is asked at once`() {
        val vm = open()
        vm.pairWith(computer)
        vm.leaveSession()
        waitFor("a question") { phone.questions.isNotEmpty() }

        phone.wifiDown()
        advance(500)
        val asked = phone.questions.size
        advance(12_000)
        assertEquals(asked, phone.questions.size)

        phone.wifiUp(id = 2)
        advance(100)
        assertTrue(phone.questions.size > asked)
        val wifi = Route.Through(phone.network(2).networkHandle)
        assertTrue(phone.questions.last().any { it.route == wifi })
    }

    @Test
    fun `SPEC-012 AC-31 - the access point of the phone, which no notice tells of, is found within a second`() {
        phone.wifiDown()
        val vm = open()
        vm.pairWith(computer)
        vm.leaveSession()
        advance(500)
        val asked = phone.questions.size
        advance(3_000)
        assertEquals(asked, phone.questions.size)

        phone.interfaces = listOf(ACCESS_POINT)
        val since = SystemClock.elapsedRealtime()
        waitFor("a question by the access point") { phone.questions.size > asked }
        assertTrue(SystemClock.elapsedRealtime() - since <= 2_000)
        assertTrue(phone.questions.last().any { it.from == "192.168.43.1" })
    }

    @Test
    fun `SPEC-012 - the interfaces are read each second in the foreground, not with a session nor in the background`() {
        val vm = open()
        assertReadEachSecond()

        vm.pairWith(computer)
        advance(500)
        var before = phone.readings.get()
        advance(10_000)
        assertEquals(before, phone.readings.get())

        vm.flow!!.endSession()
        vm.onAppBackground()
        advance(500)
        before = phone.readings.get()
        advance(10_000)
        assertEquals(before, phone.readings.get())

        vm.onAppForeground()
        waitFor("a reading at once") { phone.readings.get() > before }
    }

    @Test
    fun `SPEC-012 - on the way back from a drop the interfaces are read each second, also in the background`() {
        val vm = open()
        vm.pairWith(computer)
        vm.onAppBackground()
        phone.unplug(computer)
        computer.link.breakWith()
        waitFor("the drop") { vm.reconnecting != null }
        assertReadEachSecond()

        phone.plug(computer)
        waitFor("the return") { vm.isConnected }
        advance(500)
        val before = phone.readings.get()
        advance(5_000)
        assertEquals(before, phone.readings.get())
    }

    // ---------------------------------------------------------------- closing the app

    @Test
    fun `SPEC-012 AC-3 - closing the app during an attempt drops its connection, and keeps nothing`() {
        computer.isSilent = true
        val vm = open()
        vm.enterAddress(computer.address)
        vm.enterPin(computer.pin)
        waitFor("the PIN to arrive") { computer.links.isNotEmpty() && computer.link.sent.any { it is PairRequest } }
        vm.onAppClosing()
        waitFor("the connection to close") { computer.link.isClosed }
        assertNull(vm.session.value)
        assertTrue(vm.screen is ConnectView.Home)
        assertTrue(computer.link.sent.none { it is Close })
        assertTrue(vm.flow!!.rows.value.isEmpty())
    }

    @Test
    fun `SPEC-006 AC-1 - closing the app just as the computer accepts says one goodbye`() {
        val kept = CountDownLatch(1)
        val closing = CountDownLatch(1)
        computer.onKept = {
            kept.countDown()
            closing.await(5, TimeUnit.SECONDS)
        }
        val vm = open()
        vm.enterAddress(computer.address)
        vm.enterPin(computer.pin)
        waitFor("the computer to accept") { kept.count == 0L }
        vm.onAppClosing()
        closing.countDown()
        waitFor("the connection to close") { computer.link.isClosed }
        assertEquals(listOf(Close(CloseReason.ENDED_BY_CLIENT)), computer.link.sent.filterIsInstance<Close>())
        assertNull(vm.session.value)
    }

    @Test
    fun `SPEC-006 AC-1 - a goodbye asked after the view model is gone still leaves`() {
        val vm = open()
        vm.pairWith(computer)
        phone.closeApp()
        waitFor("its own goodbye") { computer.link.isClosed }
        assertEquals(Close(CloseReason.ENDED_BY_CLIENT), computer.link.sent.last())

        // The flow can ask for one more, for a connection that the computer accepted just as the app was closed.
        val late = phone.link(computer)
        vm.wire.farewell(late, Close(CloseReason.ENDED_BY_CLIENT))
        waitFor("the late one") { late.isClosed }
        assertEquals(listOf(Close(CloseReason.ENDED_BY_CLIENT)), late.sent.toList())
    }

    // ---------------------------------------------------------------- helpers

    /** Opens the app: its view model, in the foreground, once the flow is there. */
    private fun open(): SessionViewModel = phone.viewModel().also { vm ->
        vm.onAppForeground()
        waitFor("the first screen") { vm.flow != null }
    }

    private val SessionViewModel.screen get() = flow!!.view.value
    private val SessionViewModel.reconnecting get() = (screen as ConnectView.InSession).reconnecting
    private val SessionViewModel.isConnected
        get() = (screen as? ConnectView.InSession)?.let { it.reconnecting == null } == true
    private val SessionViewModel.warning get() = (screen as? ConnectView.Home)?.warning

    private fun SessionViewModel.enterAddress(address: String) = with(flow!!) {
        open(HomePage.ADDRESS)
        typeAddress(address)
        confirmAddress()
    }

    private fun SessionViewModel.enterPin(pin: String) = with(flow!!) {
        typePin(pin)
        confirmPin()
    }

    /** From the first screen to a session with [computer], by its address and PIN. */
    private fun SessionViewModel.pairWith(computer: FakeComputer) {
        enterAddress(computer.address)
        enterPin(computer.pin)
        waitFor("the session") { screen is ConnectView.InSession }
    }

    private fun SessionViewModel.leaveSession() = with(flow!!) {
        endSession()
        leaveEnded()
    }

    /** About one reading of the interfaces each second: neither none nor many at a time. */
    private fun assertReadEachSecond() {
        advance(500)
        val before = phone.readings.get()
        val since = SystemClock.elapsedRealtime()
        waitFor("six readings") { phone.readings.get() - before >= 6 }
        // On a slow machine, two of them can still be of the start, which come at once.
        assertTrue(SystemClock.elapsedRealtime() - since in 3_500..8_000)
    }
}
