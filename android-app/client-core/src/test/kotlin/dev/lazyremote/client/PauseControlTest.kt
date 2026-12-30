package dev.lazyremote.client

import dev.lazyremote.protocol.KeyframeRequest
import dev.lazyremote.protocol.Message
import dev.lazyremote.protocol.VideoPause
import dev.lazyremote.protocol.VideoResume
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private val NOTHING = emptyList<Message>()

class PauseControlTest {
    /** A session that already shows an image. */
    private fun started() = PauseControl().apply {
        assertEquals(NOTHING, onConnected(resumed = false))
        assertEquals(NOTHING, onImage())
    }

    /** SPEC-003 AC-10. */
    @Test
    fun `user pauses and resumes`() {
        val pause = started()
        assertEquals(listOf<Message>(VideoPause), pause.toggle())
        assertTrue(pause.paused)
        assertEquals(listOf<Message>(VideoResume), pause.toggle())
        assertFalse(pause.paused)
    }

    /** SPEC-006 AC-12. */
    @Test
    fun `app in background pauses, and resumes when it is back`() {
        val pause = started()
        assertEquals(listOf<Message>(VideoPause), pause.onBackground())
        assertTrue(pause.paused)
        assertEquals(listOf(VideoResume, KeyframeRequest), pause.onForeground())
        assertFalse(pause.paused)
    }

    /** SPEC-006 AC-12. */
    @Test
    fun `coming back does not undo the pause of the user`() {
        val pause = started()
        pause.toggle()
        assertEquals(NOTHING, pause.onBackground())
        assertEquals(NOTHING, pause.onForeground())
        assertTrue(pause.paused)
        assertEquals(listOf<Message>(VideoResume), pause.toggle())
    }

    /** SPEC-003 AC-28: the host starts each connection sending video, and the first image has to be seen. */
    @Test
    fun `pause of the user goes on after a reconnection`() {
        val pause = started()
        pause.toggle()
        pause.onDisconnected()
        assertEquals(NOTHING, pause.onConnected(resumed = true))
        assertTrue(pause.paused)
        assertEquals(listOf<Message>(VideoPause), pause.onImage())
        assertEquals(NOTHING, pause.onImage())
        assertEquals(listOf<Message>(VideoResume), pause.toggle())
    }

    /** SPEC-003 AC-28. */
    @Test
    fun `resuming before the first image leaves the video running`() {
        val pause = started()
        pause.toggle()
        pause.onDisconnected()
        pause.onConnected(resumed = true)
        assertEquals(NOTHING, pause.toggle())
        assertFalse(pause.paused)
        assertEquals(NOTHING, pause.onImage())
    }

    /** SPEC-003 AC-28. */
    @Test
    fun `pause before the first image of the session waits for it`() {
        val pause = PauseControl()
        pause.onConnected(resumed = false)
        assertEquals(NOTHING, pause.toggle())
        assertTrue(pause.paused)
        assertEquals(listOf<Message>(VideoPause), pause.onImage())
    }

    /** SPEC-006 AC-12: nobody decodes the video in background, so that pause does not wait for an image. */
    @Test
    fun `connection that comes back in background is paused at once`() {
        val app = started()
        app.onDisconnected()
        assertEquals(NOTHING, app.onBackground())
        assertEquals(listOf<Message>(VideoPause), app.onConnected(resumed = true))
        assertEquals(listOf(VideoResume, KeyframeRequest), app.onForeground())
        assertFalse(app.paused)

        // With the pause of the user the screen still needs one image of this connection.
        val user = started()
        user.toggle()
        user.onDisconnected()
        user.onBackground()
        assertEquals(listOf<Message>(VideoPause), user.onConnected(resumed = true))
        assertEquals(listOf(VideoResume, KeyframeRequest), user.onForeground())
        assertTrue(user.paused)
        assertEquals(listOf<Message>(VideoPause), user.onImage())
    }

    /** SPEC-003 AC-28: however the last session ended, even with another computer at the same address. */
    @Test
    fun `new session starts with the video running`() {
        val pause = started()
        pause.toggle()
        pause.onDisconnected()
        assertEquals(NOTHING, pause.onConnected(resumed = false))
        assertFalse(pause.paused)
        assertEquals(NOTHING, pause.onImage())
    }

    /** Every sequence of 7 events: the host ends up as the screen says, and is never told the same twice. */
    @Test
    fun `host always follows what the screen shows`() {
        val sequences = 823_543 // 7 kinds of event, 7 times
        for (sequence in 0..<sequences) {
            val pause = PauseControl()
            var byUser = false
            var connected = false
            var hostPaused = false
            var image = false
            fun deliver(messages: List<Message>) {
                for (message in messages) {
                    assertTrue(connected, "message without a connection")
                    if (message == KeyframeRequest) continue
                    assertEquals(!hostPaused, message == VideoPause, "the host was told the same again")
                    hostPaused = message == VideoPause
                }
            }

            var rest = sequence
            repeat(7) {
                val kind = rest % 7
                rest /= 7
                when (kind) {
                    0 -> if (connected) {
                        byUser = !byUser
                        deliver(pause.toggle())
                    }
                    1 -> deliver(pause.onBackground())
                    2 -> deliver(pause.onForeground())
                    3 -> if (connected) {
                        connected = false
                        pause.onDisconnected()
                    }
                    4 -> if (connected && !hostPaused) {
                        image = true
                        deliver(pause.onImage())
                    }
                    else -> if (!connected) {
                        val resumed = kind == 5
                        byUser = byUser && resumed
                        connected = true
                        hostPaused = false
                        image = false
                        deliver(pause.onConnected(resumed))
                    }
                }
                assertEquals(byUser || pause.inBackground, pause.paused, "sequence $sequence")
                if (connected) {
                    // The user's pause waits for an image; the one of the app in background doesn't.
                    val expected = pause.inBackground || (pause.paused && image)
                    assertEquals(expected, hostPaused, "sequence $sequence")
                }
            }
        }
    }
}
