package dev.lazyremote.client

import dev.lazyremote.protocol.AuthRejectReason
import dev.lazyremote.protocol.CloseReason
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

private const val ADDRESS = "192.168.0.10:47321"

/** SPEC-011 AC-12. */
class AuthorizedConnectTest {

    private fun authorized() = SessionMachine().apply { on(SessionEvent.AuthorizedConnect(ADDRESS)) }

    /** SPEC-011 AC-12. */
    @Test
    fun `from the first screen it goes straight to Connecting`() {
        val m = authorized()

        assertEquals(SessionState.CONNECTING, m.state)
        assertEquals(ADDRESS, m.address)
        assertNull(m.token)
    }

    /** SPEC-011 AC-12. */
    @Test
    fun `from an ended session it goes straight to Connecting`() {
        val m = authorized()
        m.on(SessionEvent.Accepted(ByteArray(32) { 1 }))
        m.on(SessionEvent.Ended(CloseReason.ENDED_BY_CLIENT))

        m.on(SessionEvent.AuthorizedConnect(ADDRESS))

        assertEquals(SessionState.CONNECTING, m.state)
        assertNull(m.lastReject)
    }

    @Test
    fun `the computer accepts and the session starts`() {
        val m = authorized()

        m.on(SessionEvent.Accepted(ByteArray(32) { 1 }))

        assertEquals(SessionState.ACTIVE, m.state)
        assertNotNull(m.token)
    }

    /** SPEC-011 AC-12: the PIN screen comes, and the next time the phone tries again without it. */
    @Test
    fun `a new PIN asked by the computer leads to Pairing, and the next time it tries again`() {
        val m = authorized()

        m.on(SessionEvent.Rejected(AuthRejectReason.PIN_REQUIRED))

        assertEquals(SessionState.PAIRING, m.state)
        assertEquals(AuthRejectReason.PIN_REQUIRED, m.lastReject)

        m.on(SessionEvent.Cancelled)
        assertEquals(SessionState.IDLE, m.state)
        m.on(SessionEvent.AuthorizedConnect(ADDRESS))
        assertEquals(SessionState.CONNECTING, m.state)
    }

    /** SPEC-011 AC-12: there was no PIN screen to return to. */
    @Test
    fun `cancelling returns to the first screen`() {
        assertEquals(SessionState.IDLE, authorized().on(SessionEvent.Cancelled))
    }

    @Test
    fun `cancelling after the PIN screen returns to it`() {
        val m = authorized()
        m.on(SessionEvent.Rejected(AuthRejectReason.PIN_REQUIRED))
        m.on(SessionEvent.PinConfirmed("123456"))

        assertEquals(SessionState.PAIRING, m.on(SessionEvent.Cancelled))
    }

    @Test
    fun `busy computer, network failure and another certificate return to the first screen`() {
        assertEquals(SessionState.IDLE, authorized().on(SessionEvent.Rejected(AuthRejectReason.SESSION_BUSY)))
        assertEquals(SessionState.IDLE, authorized().on(SessionEvent.ConnectionLost))
        assertEquals(SessionState.IDLE, authorized().on(SessionEvent.FingerprintMismatch))
    }

    @Test
    fun `it does not start over a connection or a session`() {
        val active = authorized()
        active.on(SessionEvent.Accepted(ByteArray(32) { 1 }))

        assertEquals(SessionState.ACTIVE, active.on(SessionEvent.AuthorizedConnect(ADDRESS)))
    }
}

/** SPEC-011 AC-13. */
class ReturnTextTest {

    /** SPEC-011 AC-13. */
    @Test
    fun `the end dialog promises the return only to an authorized session`() {
        assertEquals(ReturnText.NEW_PIN, endDialogText(authorized = false))
        assertEquals(ReturnText.WITHOUT_PIN, endDialogText(authorized = true))
    }

    /** SPEC-011 AC-13. */
    @Test
    fun `a lost connection promises the return only when the attempts ran out`() {
        assertEquals(ReturnText.NEW_PIN, connectionLostText(authorized = false, attemptsExhausted = false))
        assertEquals(ReturnText.NEW_PIN, connectionLostText(authorized = false, attemptsExhausted = true))
        assertEquals(ReturnText.WITHOUT_PIN, connectionLostText(authorized = true, attemptsExhausted = true))
        // The computer refused the token: it ended the session, and nothing is said about a PIN.
        assertEquals(ReturnText.SESSION_OVER, connectionLostText(authorized = true, attemptsExhausted = false))
    }
}
