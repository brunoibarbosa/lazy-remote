package dev.lazyremote.client

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class BackActionTest {

    /** SPEC-006 AC-11. */
    @Test
    fun `back asks before ending the session, also while reconnecting`() {
        assertEquals(BackAction.CONFIRM_END, backAction(SessionState.ACTIVE))
        assertEquals(BackAction.CONFIRM_END, backAction(SessionState.RECONNECTING))
    }

    /** SPEC-006 AC-11. */
    @Test
    fun `back leaves the ended session`() {
        assertEquals(BackAction.LEAVE_ENDED, backAction(SessionState.ENDED))
    }

    /** SPEC-002 AC-18. */
    @Test
    fun `back follows the screen before the session`() {
        assertEquals(BackAction.EDIT_ADDRESS, backAction(SessionState.PAIRING))
        assertEquals(BackAction.CANCEL_CONNECTING, backAction(SessionState.CONNECTING))
    }

    @Test
    fun `back on the first screen belongs to the system`() {
        assertNull(backAction(SessionState.IDLE))
    }
}
