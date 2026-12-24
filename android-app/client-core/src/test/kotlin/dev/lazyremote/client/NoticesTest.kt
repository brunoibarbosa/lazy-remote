package dev.lazyremote.client

import dev.lazyremote.client.Notice.CtrlAltDel
import dev.lazyremote.client.Notice.Overview
import dev.lazyremote.client.Notice.PausedImage
import dev.lazyremote.client.Notice.ScreenGone
import dev.lazyremote.client.Notice.SlowConnection
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class NoticesTest {
    private val usual = NoticeTime { usualMs, _ -> usualMs }
    private val outdated = mutableSetOf<Notice>()
    private val queue = NoticeQueue(usual) { it !in outdated }

    private val mouse = ConnectedDevice("mouse", keyboard = false, mouse = true)
    private val devices = Notice.Devices(setOf(mouse))

    private fun shownAt(atMs: Long, free: Boolean = true, crowded: Boolean = false): Notice? {
        queue.advance(atMs, free, crowded)
        return queue.shown
    }

    /** SPEC-009 AC-16. */
    @Test
    fun `a notice stays 5 seconds, and the one with a button stays 10`() {
        queue.add(Overview)
        assertEquals(Overview, shownAt(1_000))
        assertEquals(6_000, queue.nextAtMs())
        assertEquals(Overview, shownAt(5_999))
        assertNull(shownAt(6_000))
        assertNull(queue.nextAtMs())

        queue.add(devices)
        assertEquals(devices, shownAt(7_000))
        assertEquals(17_000, queue.nextAtMs())
        assertNull(shownAt(17_000))
    }

    /** SPEC-009 AC-16: Android's accessibility settings. */
    @Test
    fun `the user can ask Android for more time`() {
        val slow = NoticeQueue({ ms, hasButton -> if (hasButton) ms * 3 else ms * 2 }) { true }
        slow.add(Overview)
        slow.add(devices)
        slow.advance(0, free = true)
        assertEquals(10_000, slow.nextAtMs())
        slow.advance(10_000, free = true)
        assertEquals(40_000, slow.nextAtMs())
    }

    /** SPEC-009 AC-16. */
    @Test
    fun `one at a time, in the order in which they came`() {
        queue.add(Overview)
        queue.add(SlowConnection)
        queue.add(Overview)
        assertEquals(Overview, shownAt(0))
        assertEquals(SlowConnection, shownAt(5_000))
        assertNull(shownAt(10_000))
    }

    /** SPEC-009 AC-16 and Cenário 6. */
    @Test
    fun `an answer to the user interrupts, and the interrupted one comes back with its whole time`() {
        queue.add(Overview)
        shownAt(0)
        queue.add(SlowConnection)
        queue.answer(CtrlAltDel)
        assertEquals(CtrlAltDel, shownAt(2_000))
        assertEquals(Overview, shownAt(7_000))
        assertEquals(Overview, shownAt(11_999))
        assertEquals(SlowConnection, shownAt(12_000))
    }

    /** SPEC-009 AC-16. */
    @Test
    fun `one that is no longer true when its turn comes doesn't show`() {
        queue.add(Overview)
        shownAt(0)
        queue.add(SlowConnection)
        queue.add(ScreenGone)
        outdated += SlowConnection
        assertEquals(ScreenGone, shownAt(5_000))

        // The interrupted one waits like the others.
        queue.answer(CtrlAltDel)
        shownAt(6_000)
        outdated += ScreenGone
        assertNull(shownAt(11_000))
    }

    /** SPEC-009 AC-16: `Reconnecting`, a dialog, or something else in the same place. */
    @Test
    fun `while they can't show they wait, and the one on the screen counts as interrupted`() {
        queue.add(Overview)
        shownAt(0)
        queue.add(SlowConnection)
        assertNull(shownAt(4_000, free = false))
        assertNull(queue.nextAtMs())
        assertNull(shownAt(60_000, free = false))
        assertEquals(Overview, shownAt(61_000))
        assertEquals(Overview, shownAt(65_999))
        assertEquals(SlowConnection, shownAt(66_000))
    }

    /** SPEC-009 AC-16: a video too low for a notice and for what covers the image. */
    @Test
    fun `where they would hide something else, only the answer to a key shows`() {
        queue.add(Overview)
        shownAt(0)
        assertNull(shownAt(1_000, crowded = true))
        queue.answer(CtrlAltDel)
        assertNull(shownAt(2_000, free = false, crowded = true))
        assertEquals(CtrlAltDel, shownAt(3_000, crowded = true))
        assertEquals(CtrlAltDel, shownAt(7_999, crowded = true))
        assertNull(shownAt(8_000, crowded = true))
        assertNull(queue.nextAtMs())
        assertEquals(Overview, shownAt(9_000))
        assertEquals(14_000, queue.nextAtMs())
    }

    @Test
    fun `one whose time is over doesn't come back after an interruption`() {
        queue.add(Overview)
        shownAt(0)
        assertNull(shownAt(5_000, free = false))
        assertNull(shownAt(6_000))
    }

    /** SPEC-009 AC-16: two answers. */
    @Test
    fun `the newest answer goes first and the same one starts over`() {
        queue.answer(CtrlAltDel)
        shownAt(0)
        queue.answer(CtrlAltDel)
        assertEquals(CtrlAltDel, shownAt(3_000))
        assertEquals(8_000, queue.nextAtMs())
        queue.answer(PausedImage)
        assertEquals(PausedImage, shownAt(4_000))
        assertEquals(CtrlAltDel, shownAt(9_000))
        assertNull(shownAt(14_000))
    }

    /** SPEC-008 AC-8: one more device joins the notice. */
    @Test
    fun `a notice changes where it is`() {
        val both = Notice.Devices(setOf(mouse, ConnectedDevice("keys", keyboard = true, mouse = false)))
        queue.add(devices)
        shownAt(0)
        queue.replace(devices, both)
        assertEquals(both, shownAt(1_000))
        assertEquals(11_000, queue.nextAtMs())

        queue.add(Overview)
        queue.answer(CtrlAltDel)
        shownAt(2_000)
        queue.replace(both, devices)
        assertEquals(devices, shownAt(7_000))
        assertEquals(Overview, shownAt(17_000))

        queue.replace(both, both)
        assertEquals(both, shownAt(22_000))
        queue.change { if (it is Notice.Devices) null else it }
        assertNull(shownAt(23_000))
    }

    // ---------------------------------------------------------------- how to leave the immersive mode

    /** SPEC-008 AC-17. */
    @Test
    fun `the way out shows for 4 seconds with the window in focus`() {
        val hint = ExitHint(usual)
        assertFalse(hint.isVisible)
        hint.show()
        hint.advance(0, focused = false)
        assertNull(hint.nextAtMs())
        hint.advance(30_000, focused = true)
        assertEquals(34_000, hint.nextAtMs())
        hint.advance(33_000, focused = false)
        hint.advance(90_000, focused = true)
        assertTrue(hint.isVisible)
        assertEquals(91_000, hint.nextAtMs())
        hint.advance(90_999, focused = true)
        assertTrue(hint.isVisible)
        hint.advance(91_000, focused = true)
        assertFalse(hint.isVisible)
        assertNull(hint.nextAtMs())
    }

    @Test
    fun `the way out starts over each time that the mode begins`() {
        val hint = ExitHint({ ms, hasButton -> if (hasButton) ms else ms * 2 })
        hint.show()
        hint.advance(0, focused = true)
        hint.advance(3_000, focused = true)
        hint.hide()
        assertFalse(hint.isVisible)
        hint.show()
        hint.advance(10_000, focused = true)
        assertEquals(18_000, hint.nextAtMs())
    }

    // ---------------------------------------------------------------- the situation of the video

    /** SPEC-009 AC-22. */
    @Test
    fun `only the first notice of the order shows`() {
        val all = VideoSituation(
            reconnecting = true,
            paused = true,
            captureFailed = true,
            protectedScreen = true,
            switching = true,
            firstFrame = true,
        )
        val order = listOf<Pair<StateNotice, (VideoSituation) -> VideoSituation>>(
            StateNotice.RECONNECTING to { it.copy(reconnecting = false) },
            StateNotice.PAUSED to { it.copy(paused = false) },
            StateNotice.CAPTURE_FAILED to { it.copy(captureFailed = false) },
            StateNotice.PROTECTED to { it.copy(protectedScreen = false) },
            StateNotice.SWITCHING to { it.copy(switching = false) },
            StateNotice.FIRST_FRAME to { it.copy(firstFrame = false) },
        )
        val last = order.fold(all) { now, (notice, end) ->
            assertEquals(notice, now.notice)
            end(now)
        }
        assertNull(last.notice)
    }
}
