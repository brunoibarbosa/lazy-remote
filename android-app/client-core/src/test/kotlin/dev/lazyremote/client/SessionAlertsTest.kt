package dev.lazyremote.client

import dev.lazyremote.client.SessionBench.Companion.KEYS
import dev.lazyremote.client.SessionBench.Companion.LETTER_A
import dev.lazyremote.client.SessionBench.Companion.MOUSE
import dev.lazyremote.client.SessionBench.Companion.SIDEWAYS
import dev.lazyremote.client.SessionBench.Companion.UPRIGHT
import dev.lazyremote.protocol.MouseButton
import dev.lazyremote.protocol.VideoState
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

/** The immersive mode, and what the session tells the user on its own. */
class SessionAlertsTest {
    private val bench = SessionBench().start()
    private val session = bench.session

    private fun mode(mode: ScreenMode) = assertEquals(mode, bench.view.mode)

    private fun notice(notice: Notice?) = assertEquals(notice, bench.view.notice)

    private companion object {
        /** The numbers of Android's `InputDevice`. */
        const val SOURCE_KEYBOARD = 0x0000_0101
        const val SOURCE_MOUSE = 0x0000_2002
    }

    // ---------------------------------------------------------------- the immersive mode

    /** SPEC-008 AC-1. */
    @Test
    fun `the button and the keys begin the immersive mode, and the keys end it`() {
        session.enterImmersive(bench.now)
        mode(ScreenMode.IMMERSIVE)
        bench.immersiveShortcut()
        mode(ScreenMode.PORTRAIT)
        bench.immersiveShortcut()
        mode(ScreenMode.IMMERSIVE)
        bench.drop()
        bench.immersiveShortcut()
        mode(ScreenMode.IMMERSIVE)
        bench.back()
        bench.immersiveShortcut()
        session.enterImmersive(bench.now)
        mode(ScreenMode.PORTRAIT)
    }

    /** SPEC-008 AC-2. */
    @Test
    fun `the immersive mode lets go of everything and keeps the session as it was`() {
        session.toggleControlMode(bench.now)
        bench.pinch()
        bench.openKeyboard()
        session.act(bench.now) { longPressModifier(KeyModifier.CTRL) }
        bench.take()
        session.enterImmersive(bench.now)
        assertNull(bench.view.open)
        assertEquals(listOf<ClientInput>(ClientInput.Key(KeyCodes.CTRL, false)), bench.take())

        bench.key(LETTER_A)
        bench.take()
        bench.back()
        assertEquals(listOf<ClientInput>(ClientInput.ReleaseAll), bench.take())
        assertEquals(ControlMode.DIRECT, bench.view.controlMode)
        assertEquals(2f, session.scene().geometry.zoom, 0.01f)
    }

    /** SPEC-008 AC-16. */
    @Test
    fun `the immersive mode asks for landscape and gives back what the user had`() {
        session.enterImmersive(bench.now)
        assertEquals(Orientation.LANDSCAPE, bench.view.orientation)
        bench.back()
        assertNull(bench.view.orientation)
        session.turnTo(Orientation.PORTRAIT, bench.now)
        session.enterImmersive(bench.now)
        assertEquals(Orientation.LANDSCAPE, bench.view.orientation)
        bench.back()
        assertEquals(Orientation.PORTRAIT, bench.view.orientation)
    }

    /** SPEC-008 AC-6. */
    @Test
    fun `the mode ends with the last device and comes back with it when nothing is open`() {
        bench.devices(MOUSE)
        session.enterImmersive(bench.now)
        bench.devices()
        mode(ScreenMode.PORTRAIT)
        bench.toggle(Panel.SHORTCUTS)
        bench.devices(MOUSE)
        mode(ScreenMode.PORTRAIT)
        bench.toggle(Panel.SHORTCUTS)
        mode(ScreenMode.IMMERSIVE)
        notice(null)
    }

    /** SPEC-008 AC-11. */
    @Test
    fun `the mode goes on through a drop, the background and a new window`() {
        bench.window(SIDEWAYS)
        session.enterImmersive(bench.now)
        bench.drop()
        mode(ScreenMode.IMMERSIVE)
        bench.comeBack()
        mode(ScreenMode.IMMERSIVE)
        session.toBackground(bench.now)
        session.toForeground(bench.now)
        mode(ScreenMode.IMMERSIVE)
        bench.window(UPRIGHT)
        bench.window(SIDEWAYS)
        mode(ScreenMode.IMMERSIVE)
    }

    /** SPEC-008 AC-9 and Cenário 6. */
    @Test
    fun `the automatic mode begins with the session, and only once`() {
        val automatic = SessionBench(AppSettings(autoImmersive = true))
        automatic.devices(KEYS)
        assertEquals(ScreenMode.PORTRAIT, automatic.view.mode)
        automatic.start()
        assertEquals(ScreenMode.IMMERSIVE, automatic.view.mode)
        assertTrue(automatic.view.exitHint)
        assertNull(automatic.view.notice)
        automatic.back()
        automatic.pass(60_000)
        automatic.devices()
        automatic.devices(KEYS)
        assertEquals(ScreenMode.PORTRAIT, automatic.view.mode)
        automatic.devices(KEYS, MOUSE)
        assertEquals(ScreenMode.IMMERSIVE, automatic.view.mode)
    }

    /** SPEC-008 AC-9. */
    @Test
    fun `the automatic mode waits for what is open and for the connection`() {
        for (panel in Panel.entries) {
            val automatic = SessionBench(AppSettings(autoImmersive = true)).start(monitors = 2)
            automatic.toggle(panel)
            automatic.devices(MOUSE)
            assertEquals(ScreenMode.PORTRAIT, automatic.view.mode)
            automatic.session.close(automatic.now)
            assertEquals(ScreenMode.IMMERSIVE, automatic.view.mode)
        }
        val automatic = SessionBench(AppSettings(autoImmersive = true)).start()
        automatic.drop()
        automatic.devices(MOUSE)
        assertEquals(ScreenMode.PORTRAIT, automatic.view.mode)
        automatic.comeBack()
        assertEquals(ScreenMode.IMMERSIVE, automatic.view.mode)
    }

    /** SPEC-008 AC-15. */
    @Test
    fun `without the option every session begins with its controls`() {
        session.enterImmersive(bench.now)
        val next = SessionBench()
        next.devices(KEYS, MOUSE)
        next.start()
        assertEquals(ScreenMode.PORTRAIT, next.view.mode)
    }

    /** SPEC-008 AC-17. */
    @Test
    fun `the way out shows for 4 seconds with the window in focus`() {
        bench.window(SIDEWAYS)
        session.enterImmersive(bench.now)
        assertTrue(bench.view.exitHint)
        assertFalse(bench.view.hasKeyboard)
        bench.pass(1_000)
        // Android's own notice about the whole screen.
        session.focusChanged(false, bench.now)
        bench.pass(30_000)
        assertTrue(bench.view.exitHint)
        bench.devices(KEYS)
        assertTrue(bench.view.hasKeyboard)
        session.focusChanged(true, bench.now)
        bench.pass(2_999)
        assertTrue(bench.view.exitHint)
        bench.pass(1)
        assertFalse(bench.view.exitHint)

        session.enterImmersive(bench.now)
        assertFalse(bench.view.exitHint)
        bench.back()
        session.enterImmersive(bench.now)
        assertTrue(bench.view.exitHint)
        bench.back()
        assertFalse(bench.view.exitHint)
    }

    /** SPEC-008, "Casos-limite": they have the same place on the screen. */
    @Test
    fun `the other notices wait for the way out`() {
        session.enterImmersive(bench.now)
        bench.monitors(2)
        bench.stream(desktopW = 3840)
        bench.image()
        bench.pass(3_999)
        notice(null)
        bench.pass(1)
        notice(Notice.Overview)
    }

    // ---------------------------------------------------------------- the notice about devices

    /** SPEC-008 AC-8. */
    @Test
    fun `devices that come together go in one notice, for 10 seconds and once each`() {
        bench.devices(KEYS)
        bench.pass(1_999)
        bench.devices(KEYS, MOUSE)
        val both = assertNotNull(bench.view.notice as? Notice.Devices)
        assertTrue(both.keyboard && both.mouse)
        bench.pass(9_999)
        notice(both)
        bench.pass(1)
        notice(null)
        bench.devices()
        bench.devices(KEYS, MOUSE)
        notice(null)
    }

    /** SPEC-008 AC-8. */
    @Test
    fun `devices that come apart have a notice each`() {
        bench.devices(KEYS)
        bench.pass(2_000)
        bench.devices(KEYS, MOUSE)
        notice(Notice.Devices(setOf(KEYS)))
        bench.pass(8_000)
        notice(Notice.Devices(setOf(MOUSE)))
    }

    /** SPEC-008 AC-8: a wireless keyboard can drop and come back while it connects. */
    @Test
    fun `a device that goes away before its notice ends is told again`() {
        bench.devices(KEYS)
        bench.pass(500)
        bench.devices()
        notice(null)
        bench.pass(3_000)
        bench.devices(KEYS)
        notice(Notice.Devices(setOf(KEYS)))
        bench.pass(10_000)
        notice(null)
        bench.devices()
        bench.devices(KEYS)
        notice(null)

        // The notice still waited for its turn.
        bench.toggle(Panel.END)
        bench.devices(KEYS, MOUSE)
        bench.devices(KEYS)
        bench.toggle(Panel.END)
        notice(null)
        bench.devices(KEYS, MOUSE)
        notice(Notice.Devices(setOf(MOUSE)))
    }

    /** SPEC-008 AC-8. */
    @Test
    fun `a device that drops and comes back doesn't make the other one be told twice`() {
        bench.devices(KEYS, MOUSE)
        bench.pass(500)
        bench.devices(KEYS)
        notice(Notice.Devices(setOf(KEYS)))
        bench.pass(300)
        bench.devices(KEYS, MOUSE)
        notice(Notice.Devices(setOf(KEYS, MOUSE)))
        bench.pass(10_000)
        notice(null)
    }

    /** SPEC-008 AC-8. */
    @Test
    fun `a device from before the immersive mode isn't told with one from after it`() {
        bench.devices(KEYS)
        session.enterImmersive(bench.now)
        bench.back()
        bench.devices(KEYS, MOUSE)
        notice(Notice.Devices(setOf(MOUSE)))
    }

    /** SPEC-008 AC-8: from then on there is nothing to offer. */
    @Test
    fun `a device that was there in the immersive mode isn't told later`() {
        bench.devices(KEYS)
        session.enterImmersive(bench.now)
        bench.pass(5_000)
        bench.back()
        bench.devices()
        bench.devices(KEYS)
        notice(null)
    }

    /** SPEC-008 AC-8 and SPEC-009 AC-16: the way to connect a wireless keyboard goes through Android's settings. */
    @Test
    fun `the notices wait for the app to be in sight and in focus`() {
        val absences = listOf<Pair<() -> Unit, () -> Unit>>(
            { session.toBackground(bench.now) } to { session.toForeground(bench.now) },
            { session.focusChanged(false, bench.now) } to { session.focusChanged(true, bench.now) },
        )
        for ((device, absence) in listOf(KEYS, MOUSE) zip absences) {
            val (leave, comeBack) = absence
            leave()
            bench.devices(KEYS, device)
            bench.pass(60_000)
            notice(null)
            comeBack()
            notice(Notice.Devices(setOf(device)))
            bench.pass(9_000)
            leave()
            notice(null)
            comeBack()
            // Interrupted, so it has its whole time again.
            bench.pass(9_999)
            notice(Notice.Devices(setOf(device)))
            bench.pass(1)
            notice(null)
        }
    }

    @Test
    fun `the notice leaves with the device`() {
        bench.devices(KEYS, MOUSE)
        bench.devices(MOUSE)
        notice(Notice.Devices(setOf(MOUSE)))
        bench.devices()
        notice(null)
    }

    /** SPEC-008 AC-8. */
    @Test
    fun `what came with a dialog open or without a connection is told later`() {
        bench.toggle(Panel.END)
        bench.devices(KEYS)
        notice(null)
        bench.pass(60_000)
        bench.toggle(Panel.END)
        notice(Notice.Devices(setOf(KEYS)))
        bench.pass(10_000)

        bench.drop()
        bench.devices(KEYS, MOUSE)
        notice(null)
        bench.comeBack()
        notice(Notice.Devices(setOf(MOUSE)))
    }

    /** SPEC-008 AC-8. */
    @Test
    fun `the first notice of the session tells what was already connected`() {
        val next = SessionBench()
        next.devices(KEYS, MOUSE)
        next.pass(20_000)
        assertNull(next.view.notice)
        next.start()
        assertEquals(Notice.Devices(setOf(KEYS, MOUSE)), next.view.notice)
    }

    /** SPEC-008 AC-8. */
    @Test
    fun `the notice has nothing to offer in the immersive mode`() {
        bench.devices(KEYS)
        session.enterImmersive(bench.now)
        bench.devices(KEYS, MOUSE)
        bench.pass(5_000)
        notice(null)
        bench.back()
        notice(null)
    }

    // ---------------------------------------------------------------- a device that comes in parts

    private val keysPart = ConnectedDevice("combo", keyboard = true, mouse = false)
    private val whole = keysPart.copy(mouse = true)

    /** SPEC-008 AC-19. */
    @Test
    fun `another part changes what the notice on the screen says, and not the time that it has left`() {
        bench.devices(keysPart)
        bench.pass(4_000)
        bench.devices(whole)
        notice(Notice.Devices(setOf(whole)))
        bench.pass(2_000)
        // The same again changes nothing.
        bench.devices(whole)
        bench.pass(3_999)
        notice(Notice.Devices(setOf(whole)))
        bench.pass(1)
        notice(null)
    }

    /** SPEC-008 AC-19. */
    @Test
    fun `another part changes the notice that waits for its turn`() {
        bench.toggle(Panel.END)
        bench.devices(keysPart)
        bench.devices(whole)
        bench.toggle(Panel.END)
        notice(Notice.Devices(setOf(whole)))
        bench.pass(9_999)
        notice(Notice.Devices(setOf(whole)))
        bench.pass(1)
        notice(null)
    }

    /** SPEC-008 AC-19. */
    @Test
    fun `a part that comes after the end of the notice doesn't bring another`() {
        bench.devices(keysPart)
        bench.pass(10_000)
        bench.devices(whole)
        notice(null)
    }

    /** SPEC-008 AC-8 and AC-19. */
    @Test
    fun `after another part, a device that comes right away still joins the notice`() {
        bench.devices(keysPart)
        bench.pass(500)
        bench.devices(whole)
        bench.pass(500)
        bench.devices(whole, MOUSE)
        notice(Notice.Devices(setOf(whole, MOUSE)))
        bench.pass(10_000)
        notice(null)
    }

    /** What Android tells of a mouse that it also takes for a keyboard, with the name of that part. */
    private fun mouseAsKeyboard(sources: Int) =
        assertNotNull(ConnectedDevice.of("combo", "Basic Mouse Keyboard", true, sources, keyboardType = 2))

    /** SPEC-008 AC-20. */
    @Test
    fun `a mouse taken for a keyboard is told as a mouse, and the way out doesn't cite the keys`() {
        val asMouse = ConnectedDevice("combo", keyboard = false, mouse = true, presentsKeyboard = true)
        val told = Notice.Devices(setOf(asMouse))
        // Only the keyboard part so far.
        bench.devices(mouseAsKeyboard(SOURCE_KEYBOARD))
        notice(told)
        bench.devices(mouseAsKeyboard(SOURCE_KEYBOARD or SOURCE_MOUSE))
        notice(told)
        session.enterImmersive(bench.now)
        assertTrue(bench.view.exitHint)
        assertFalse(bench.view.hasKeyboard)
    }

    /** SPEC-008, "Aviso de teclado e mouse": what a device counts as never changes what its keys and buttons do. */
    @Test
    fun `the keys, the buttons and the shortcut of a mouse taken for a keyboard work as with any other`() {
        bench.devices(mouseAsKeyboard(SOURCE_KEYBOARD or SOURCE_MOUSE))
        bench.immersiveShortcut()
        mode(ScreenMode.IMMERSIVE)
        bench.take()

        bench.key(LETTER_A)
        bench.key(LETTER_A, pressed = false)
        assertEquals(
            listOf<ClientInput>(ClientInput.Position(LETTER_A, true), ClientInput.Position(LETTER_A, false)),
            bench.take(),
        )
        val area = bench.view.layout.video.area
        for (kind in listOf(MouseEvent.Kind.PRESS, MouseEvent.Kind.RELEASE)) {
            val down = if (kind == MouseEvent.Kind.PRESS) setOf(MouseButton.LEFT) else emptySet()
            session.act(bench.now) {
                onMouse(MouseEvent(kind, 20, bench.now, area.middleX, area.middleY, down, MouseButton.LEFT))
            }
        }
        assertEquals(
            listOf(ClientInput.Button(MouseButton.LEFT, true), ClientInput.Button(MouseButton.LEFT, false)),
            bench.take().filterIsInstance<ClientInput.Button>(),
        )

        bench.immersiveShortcut()
        mode(ScreenMode.PORTRAIT)

        // Android keeps its own keyboard closed for it, so the special keys don't wait for that one.
        bench.toggle(Panel.KEYBOARD)
        assertNotNull(bench.view.layout.keys)
    }

    // ---------------------------------------------------------------- the other notices

    /** SPEC-009 AC-16. */
    @Test
    fun `the notices about the size come once in a session`() {
        repeat(2) { time ->
            bench.monitors(2)
            bench.stream(desktopW = 3840)
            bench.image()
            notice(Notice.Overview.takeIf { time == 0 })
            bench.pass(5_000)
            bench.monitors(1)
            bench.stream(1024, 768)
            bench.image()
            notice(Notice.SmallScreen.takeIf { time == 0 })
            bench.pass(5_000)
        }
    }

    /** SPEC-009 AC-16. */
    @Test
    fun `a screen that is unplugged is told every time, while all of them show`() {
        repeat(2) {
            bench.monitors(2)
            session.select(2, bench.now)
            bench.monitors(2, source = 2)
            bench.stream()
            bench.image()
            notice(null)
            bench.monitors(1)
            notice(Notice.ScreenGone)
            bench.pass(5_000)
        }
        // The user picked another screen while the notice waited.
        bench.monitors(3)
        session.select(3, bench.now)
        bench.monitors(3, source = 3)
        bench.stream()
        bench.image()
        bench.toggle(Panel.END)
        bench.monitors(2)
        bench.toggle(Panel.END)
        session.select(1, bench.now)
        bench.toggle(Panel.END)
        bench.toggle(Panel.END)
        notice(null)
    }

    /** SPEC-009 AC-16 and Cenário 6. */
    @Test
    fun `the answer to the user goes ahead of the others`() {
        bench.window(SIDEWAYS)
        bench.monitors(2)
        bench.stream(desktopW = 3840)
        bench.image()
        for (id in 1L..3L) session.pinged(id, bench.now)
        bench.pass(2_000)
        session.ponged(1, bench.now)
        notice(Notice.Overview)
        session.act(bench.now) {
            tapModifier(KeyModifier.CTRL, bench.now)
            tapModifier(KeyModifier.ALT, bench.now)
            specialKey(KeyCodes.DELETE)
        }
        notice(Notice.CtrlAltDel)
        bench.pass(5_000)
        notice(Notice.Overview)
        bench.pass(5_000)
        notice(Notice.SlowConnection)
        bench.pass(5_000)
        notice(null)
    }

    /** SPEC-009 AC-16. */
    @Test
    fun `the first finger on a paused image is told that it can be old`() {
        fun whilePaused(): Notice? {
            bench.pass(6_000)
            bench.tapVideo()
            return bench.view.notice
        }
        session.pauseVideo(bench.now)
        assertNull(whilePaused())
        session.toggleControlMode(bench.now)
        assertEquals(Notice.PausedImage, whilePaused())
        assertNull(whilePaused())
        session.resumeVideo(bench.now)
        assertNull(whilePaused())
        session.pauseVideo(bench.now)
        assertEquals(Notice.PausedImage, whilePaused())
    }

    /** SPEC-009 AC-16. */
    @Test
    fun `the notices wait for the connection, for a dialog and for the video to recover`() {
        bench.monitors(2)
        bench.stream(desktopW = 3840)
        bench.image()
        bench.pass(4_000)
        bench.drop()
        notice(null)
        bench.pass(60_000)
        bench.comeBack(monitors = 2)
        // Interrupted, so it has its whole time again.
        bench.stream(desktopW = 3840)
        bench.image()
        notice(Notice.Overview)
        bench.pass(4_999)
        notice(Notice.Overview)
        bench.toggle(Panel.END)
        notice(null)
        bench.toggle(Panel.END)
        notice(Notice.Overview)

        session.decodingFailed(bench.now)
        bench.pass(1_000)
        assertTrue(bench.view.isRecovering)
        notice(null)
        bench.image()
        assertFalse(bench.view.isRecovering)
        notice(Notice.Overview)
    }

    /** SPEC-009 AC-16: the phone's keyboard leaves a video too low for both. */
    @Test
    fun `a notice waits while it would hide what covers the image`() {
        bench.window(SIDEWAYS)
        bench.monitors(2)
        bench.stream(desktopW = 3840)
        bench.image()
        session.pauseVideo(bench.now)
        notice(Notice.Overview)
        bench.openKeyboard(SIDEWAYS)
        notice(null)
        session.act(bench.now) {
            tapModifier(KeyModifier.CTRL, bench.now)
            tapModifier(KeyModifier.ALT, bench.now)
            specialKey(KeyCodes.DELETE)
        }
        notice(Notice.CtrlAltDel)
        bench.pass(5_000)
        notice(null)
        session.resumeVideo(bench.now)
        notice(Notice.Overview)
    }

    /** SPEC-009 AC-16: what is at the bottom of the video pushes the notice up. */
    @Test
    fun `the button of the zoom and the panel leave less room for a notice`() {
        bench.window(SIDEWAYS)
        session.pauseVideo(bench.now)
        bench.devices(KEYS)
        val keys = Notice.Devices(setOf(KEYS))
        notice(keys)
        bench.pinch()
        assertTrue(bench.view.hasZoomButton)
        notice(null)
        session.resetZoom(bench.now)
        notice(keys)
        bench.toggle(Panel.SHORTCUTS)
        notice(null)
        bench.toggle(Panel.SHORTCUTS)
        notice(keys)
    }

    /** SPEC-009 AC-16: Android's settings make everything larger, or only the letters. */
    @Test
    fun `the room for a notice depends on the size of what is on the screen`() {
        session.pauseVideo(bench.now)
        bench.devices(KEYS)
        for (large in listOf(SIDEWAYS.copy(labelLine = 26f), SIDEWAYS.copy(labelLine = 19.6f, density = 1.4f))) {
            bench.window(SIDEWAYS)
            notice(Notice.Devices(setOf(KEYS)))
            bench.window(large)
            notice(null)
        }
    }

    /** SPEC-009 AC-16: what covers the image already says it. */
    @Test
    fun `without room, a finger on a paused image isn't told that it can be old`() {
        bench.window(SIDEWAYS)
        session.toggleControlMode(bench.now)
        session.pauseVideo(bench.now)
        bench.openKeyboard(SIDEWAYS)
        bench.tapVideo()
        notice(null)
        bench.toggle(Panel.KEYBOARD)
        bench.window(SIDEWAYS)
        notice(null)
        bench.tapVideo()
        notice(Notice.PausedImage)
    }

    /** SPEC-009, "Avisos": only a notice that shows has a place for the others to wait for. */
    @Test
    fun `a recovery that a pause hides doesn't hold the notices`() {
        session.decodingFailed(bench.now)
        session.pauseVideo(bench.now)
        bench.pass(1_000)
        assertEquals(StateNotice.PAUSED, bench.view.covered)
        assertFalse(bench.view.isRecovering)
        bench.devices(KEYS)
        notice(Notice.Devices(setOf(KEYS)))
        session.resumeVideo(bench.now)
        assertTrue(bench.view.isRecovering)
        notice(null)
    }

    /** SPEC-009, "Avisos": both have the same place. */
    @Test
    fun `the recovery waits for the way out of the immersive mode`() {
        session.decodingFailed(bench.now)
        bench.pass(1_000)
        session.enterImmersive(bench.now)
        assertTrue(bench.view.exitHint)
        assertFalse(bench.view.isRecovering)
        bench.pass(4_000)
        assertFalse(bench.view.exitHint)
        assertTrue(bench.view.isRecovering)
    }

    /** SPEC-009, "Avisos": what darkens the image has the place of what doesn't. */
    @Test
    fun `the video recovers in silence under another notice`() {
        session.decodingFailed(bench.now)
        bench.pass(1_000)
        assertTrue(bench.view.isRecovering)
        bench.state(VideoState.PROTECTED_SCREEN)
        assertFalse(bench.view.isRecovering)
        assertEquals(StateNotice.PROTECTED, bench.view.covered)
    }

    /** SPEC-009, "Estados visíveis". */
    @Test
    fun `the screen waits for the first image of the session, and only for that one`() {
        val next = SessionBench()
        next.session.connected(resumed = false, next.now)
        assertEquals(StateNotice.FIRST_FRAME, next.view.covered)
        next.monitors(1)
        next.stream()
        assertEquals(StateNotice.FIRST_FRAME, next.view.covered)
        assertFalse(next.view.canPoint)
        next.image()
        assertNull(next.view.covered)
        next.stream(1280, 720)
        assertNull(next.view.covered)
        assertFalse(next.view.canPoint)
    }

    // ---------------------------------------------------------------- the quality of the connection

    /** SPEC-009 AC-15. */
    @Test
    fun `a slow connection is told once a minute, and never in portrait`() {
        assertNull(bench.view.quality)
        bench.answers(afterMs = 20)
        assertEquals(ConnectionQuality.GOOD, bench.view.quality)
        bench.answers(afterMs = 400)
        assertEquals(ConnectionQuality.SLOW, bench.view.quality)
        notice(null)

        bench.window(SIDEWAYS)
        fun becomesSlow(): Boolean {
            bench.answers(afterMs = 20)
            repeat(5) {
                bench.answers(afterMs = 400)
                if (bench.view.notice == Notice.SlowConnection) return true
            }
            return false
        }
        assertTrue(becomesSlow())
        bench.pass(6_000)
        assertFalse(becomesSlow())
        bench.pass(60_000)
        assertTrue(becomesSlow())
    }

    /** SPEC-009 AC-15 and AC-16. */
    @Test
    fun `a connection that got better while the notice waited is not slow any more`() {
        bench.window(SIDEWAYS)
        bench.answers(afterMs = 20)
        bench.toggle(Panel.END)
        bench.answers(afterMs = 400)
        assertEquals(ConnectionQuality.SLOW, bench.view.quality)
        bench.answers(afterMs = 20)
        bench.toggle(Panel.END)
        notice(null)
    }

    /** SPEC-009, "Qualidade da conexão". */
    @Test
    fun `a new connection has nothing to say before the first answer`() {
        bench.answers(afterMs = 20)
        bench.drop()
        bench.comeBack()
        assertNull(bench.view.quality)
    }
}
