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

/** The pages of the first screen, which are not session states. */
class PageBackTest {

    @Test
    fun `back returns to the page that opened this one`() {
        assertEquals(HomePage.HOME, pageBehind(HomePage.ADDRESS))
        assertEquals(HomePage.HOME, pageBehind(HomePage.SETTINGS))
        /** SPEC-010: from the licenses back to the settings. */
        assertEquals(HomePage.SETTINGS, pageBehind(HomePage.LICENSES))
    }

    /** SPEC-002: Back in the QR reader does what "Digitar endereço" does. */
    @Test
    fun `back on the QR reader opens the address`() {
        assertEquals(HomePage.ADDRESS, pageBehind(HomePage.SCANNER))
    }

    @Test
    fun `back on the home page belongs to the system`() {
        assertNull(pageBehind(HomePage.HOME))
    }
}
