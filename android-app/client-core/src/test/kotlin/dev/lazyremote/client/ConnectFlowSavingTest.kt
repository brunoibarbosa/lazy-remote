package dev.lazyremote.client

import dev.lazyremote.protocol.AuthRejectReason
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val HOME = "192.168.0.10:47321"
private const val SECOND = "192.168.0.11:47321"
private const val ELSEWHERE = "192.168.0.20:47321"

/** What is kept, when, and what happens to the keys of the phone on the way (SPEC-012, AC-3 and AC-8). */
@OptIn(ExperimentalCoroutinesApi::class)
class ConnectFlowSavingTest {

    private val desk = FakeComputer(1, "DESKTOP-SALA")
    private val laptop = FakeComputer(2, "NOTEBOOK")

    /** SPEC-012 AC-3; SPEC-002 AC-10: who the computer is, alone, changes nothing about it. */
    @Test
    fun `nothing about a computer changes before it accepts a session`() = runTest {
        val phone = Phone(this)
        phone.knows(desk, HOME, authorized = false)
        phone.world.spots[ELSEWHERE] = Spot.At(desk)
        phone.start()
        val saved = phone.computers.all()

        phone.type(ELSEWHERE)
        phone.enterPin("000000")
        phone.pass(100)
        desk.rejects(AuthRejectReason.SESSION_BUSY)
        phone.enterPin()
        phone.pass(100)

        assertEquals(saved, phone.computers.all())
        phone.type(ELSEWHERE)
        phone.enterPin()
        phone.pass(100)
        assertEquals(listOf(ELSEWHERE, HOME), phone.computers.find(desk.id)!!.addresses)
    }

    /** SPEC-012 AC-5, AC-7 and AC-8: every use of the keystore is off the main thread. */
    @Test
    fun `the keys are only touched off the main thread`() = runTest {
        val keyStore = FakeVault().apply { keys += "key-of-before" }
        val phone = Phone(this, FakeStorage("leftover-key:key-of-before" to "true"), keyStore)
        phone.start()
        assertEquals(emptySet(), keyStore.keys)

        phone.pair(desk, HOME)
        phone.flow.connectionLost(phone.host.link!!)
        phone.pass(600)
        phone.flow.endSession()
        phone.flow.connectAgain()
        phone.pass(100)
        phone.flow.endSession()
        phone.flow.leaveEnded()
        phone.flow.forget(desk.id)
        phone.settle()

        assertEquals(emptyList(), phone.vault.onMain)
        assertTrue(phone.vault.log.size > 5)
        assertEquals(emptySet(), keyStore.keys)
        assertEquals(emptyMap(), phone.storage.values)
    }

    /** SPEC-012 AC-8: the row goes at once, and the keys and everything else after. */
    @Test
    fun `forgetting deletes everything of that computer and nothing of the others`() = runTest {
        val phone = Phone(this)
        phone.knows(desk, HOME)
        phone.knows(laptop, SECOND)
        phone.start()
        phone.io.hold()

        phone.flow.forget(desk.id)
        phone.settle()
        assertEquals(listOf(laptop.id), phone.flow.rows.value.map { it.id })
        // Gone from the screen, it cannot be tapped while its key is being deleted.
        phone.tap(desk)
        assertEquals(emptyList(), phone.world.dialed)
        phone.io.release()
        phone.settle()

        assertNull(phone.computers.find(desk.id))
        assertEquals(setOf("saved-02"), phone.keyStore.keys)
        assertTrue(phone.storage.values.keys.none { desk.id.hex in it })
        assertEquals(listOf(laptop.id), phone.flow.rows.value.map { it.id })
    }

    /** As the single queue of the keys of before: an attempt starts after what was asked of them. */
    @Test
    fun `an attempt starts after what was asked of the keys`() = runTest {
        val phone = Phone(this)
        phone.knows(desk, HOME)
        phone.world.spots[HOME] = Spot.At(desk)
        phone.start()
        phone.io.hold()

        phone.flow.forget(desk.id)
        phone.type(HOME)
        phone.enterPin()
        phone.pass(1_000)
        assertEquals(emptyList(), phone.world.dialed)
        phone.io.release()
        phone.pass(100)

        phone.view<ConnectView.InSession>()
        val log = phone.vault.log
        assertTrue(log.indexOf("delete saved-01") < log.indexOf("create key-1"), "$log")
        assertEquals("key-1", phone.world.sockets.single().key)
    }

    /**
     * SPEC-012 AC-5: a cancelled attempt leaves no provisional key behind, and the next ones wait for it to delete
     * its own, also when one in between is given up before it could start.
     */
    @Test
    fun `attempts given up one after another delete their keys before the next makes its own`() = runTest {
        val phone = Phone(this)
        phone.world.spots[HOME] = Spot.At(desk, answerMs = 5_000)
        phone.start()
        phone.type(HOME)
        phone.enterPin()
        phone.pass(100)
        phone.io.hold()

        phone.flow.cancel()
        phone.enterPin()
        phone.flow.cancel()
        phone.enterPin()
        phone.settle()
        phone.io.release()
        phone.pass(6_000)

        phone.view<ConnectView.InSession>()
        assertEquals(listOf("create key-1", "create key-2"), phone.vault.log.filter { it.startsWith("create") })
        assertEquals("key-2", phone.world.sockets.last().key)
        assertEquals(setOf("key-2"), phone.keyStore.keys)
        assertNull(phone.storage.values["provisional-key"])
    }

    /** SPEC-012 AC-5 and SPEC-011: cancelling, the key of a first pairing goes. */
    @Test
    fun `cancelling a first pairing leaves no provisional key`() = runTest {
        val phone = Phone(this)
        phone.world.spots[HOME] = Spot.At(desk, answerMs = 5_000)
        phone.start()
        phone.type(HOME)
        phone.enterPin()
        phone.pass(100)
        assertEquals(1, phone.keyStore.keys.size)

        phone.flow.cancel()
        phone.settle()

        assertEquals(emptySet(), phone.keyStore.keys)
        assertEquals(emptyMap(), phone.storage.values)
        assertEquals(emptyList(), phone.world.open)
    }
}
