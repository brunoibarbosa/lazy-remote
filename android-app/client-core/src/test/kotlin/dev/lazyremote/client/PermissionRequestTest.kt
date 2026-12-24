package dev.lazyremote.client

import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

/** SPEC-002 AC-19. */
class PermissionRequestTest {
    private val request = PermissionRequest()

    private fun opensSettings(before: Boolean, granted: Boolean, after: Boolean): Boolean {
        assertTrue(request.begin(explains = before))
        return request.end(granted, explains = after)
    }

    @Test
    fun `without a question from Android only its settings can grant it`() {
        assertTrue(opensSettings(before = false, granted = false, after = false))
    }

    @Test
    fun `an answer to the question is enough`() {
        assertFalse(opensSettings(before = false, granted = true, after = false))
        assertFalse(opensSettings(before = true, granted = true, after = false))
        // The first refusal, one in the middle, and the last that Android asks for.
        assertFalse(opensSettings(before = false, granted = false, after = true))
        assertFalse(opensSettings(before = true, granted = false, after = true))
        assertFalse(opensSettings(before = true, granted = false, after = false))
    }

    /** Android refuses at once a second question while the first one is open. */
    @Test
    fun `a second tap doesn't ask while the question is open`() {
        assertTrue(request.begin(explains = false))
        assertFalse(request.begin(explains = false))
        assertFalse(request.end(granted = false, explains = true))
        assertTrue(request.begin(explains = true))
    }

    @Test
    fun `a question that the user didn't ask for never leads to the settings`() {
        assertFalse(request.end(granted = false, explains = false))
    }

    @Test
    fun `a screen that Android makes again waits for the same answer`() {
        request.begin(explains = false)
        val again = PermissionRequest(request.explainedBefore)
        assertFalse(again.begin(explains = false))
        assertTrue(again.end(granted = false, explains = false))
    }
}
