package dev.lazyremote.client

import dev.lazyremote.client.SessionBench.Companion.ENTER
import dev.lazyremote.client.SessionBench.Companion.KEYBOARD
import dev.lazyremote.client.SessionBench.Companion.KEYS
import dev.lazyremote.client.SessionBench.Companion.LETTER_A
import dev.lazyremote.client.SessionBench.Companion.MOUSE
import dev.lazyremote.client.SessionBench.Companion.SIDEWAYS
import dev.lazyremote.client.SessionBench.Companion.UPRIGHT
import dev.lazyremote.protocol.Codec
import dev.lazyremote.protocol.KeyframeRequest
import dev.lazyremote.protocol.Message
import dev.lazyremote.protocol.MonitorSelect
import dev.lazyremote.protocol.MouseButton
import dev.lazyremote.protocol.VideoPause
import dev.lazyremote.protocol.VideoResume
import dev.lazyremote.protocol.VideoState
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

/** The shape of the session's screen and what is open on it. */
class SessionScreenTest {
    private val bench = SessionBench().start(monitors = 2)
    private val session = bench.session

    private fun open(panel: Panel?) = assertEquals(panel, bench.view.open)

    // ---------------------------------------------------------------- the modes

    /** SPEC-009 AC-1. */
    @Test
    fun `the mode goes with the shape of the window, and a button turns the screen`() {
        assertEquals(ScreenMode.PORTRAIT, bench.view.mode)
        assertNull(bench.view.orientation)
        session.turnTo(Orientation.LANDSCAPE, bench.now)
        assertEquals(Orientation.LANDSCAPE, bench.view.orientation)
        assertEquals(ScreenMode.PORTRAIT, bench.view.mode)
        bench.window(SIDEWAYS)
        assertEquals(ScreenMode.LANDSCAPE, bench.view.mode)
        assertTrue(bench.view.canTurn)
        session.autoRotateChanged(true, bench.now)
        session.phoneHeld(Orientation.LANDSCAPE, bench.now)
        assertNull(bench.view.orientation)
    }

    /** SPEC-009 AC-1. */
    @Test
    fun `beside another app the buttons that turn the screen do nothing`() {
        bench.window(UPRIGHT.copy(isShared = true))
        assertFalse(bench.view.canTurn)
        session.turnTo(Orientation.LANDSCAPE, bench.now)
        assertNull(bench.view.orientation)
    }

    /** SPEC-009 AC-2. */
    @ParameterizedTest
    @EnumSource(Panel::class, names = ["KEYBOARD", "SHORTCUTS", "SCREENS"])
    fun `another mode keeps the session as it was and closes what is open`(panel: Panel) {
        session.toggleControlMode(bench.now)
        bench.pinch()
        assertEquals(2f, session.scene().geometry.zoom, 0.01f)
        bench.toggle(panel)
        open(panel)
        bench.window(SIDEWAYS)
        open(null)
        assertEquals(ControlMode.DIRECT, bench.view.controlMode)
        assertEquals(2f, session.scene().geometry.zoom, 0.01f)
        assertEquals(0, bench.view.screens.source)
    }

    /** SPEC-009 AC-2. */
    @Test
    fun `another mode lets go of everything and clicks nothing`() {
        val pad = assertNotNull(bench.view.layout.pad)
        bench.key(LETTER_A)
        bench.take()
        session.act(bench.now) { touch.begin(TouchZone.PAD, bench.now, Finger(1, pad.middleX, pad.middleY)) }
        bench.window(SIDEWAYS)
        session.act(bench.now) { touch.end(TouchZone.PAD, bench.now + 50) }
        assertEquals(listOf<ClientInput>(ClientInput.ReleaseAll), bench.take())
    }

    /** Android's "display size" changes how many pixels a dp has, and the session goes on. */
    @Test
    fun `with another density every measure is another one`() {
        fun Rect.twice() = Rect(x * 2, y * 2, w * 2, h * 2)
        fun parts(layout: SessionLayout): List<Rect> = with(layout) {
            listOfNotNull(video.area, topBar, pad, strip, leftClick, rightClick) + tools
        }
        val before = bench.view
        bench.holdLeftClick()
        bench.take()
        bench.window(SessionWindow(800f, 1_740f, Edges(top = 48f, bottom = 32f), labelLine = 28f, density = 2f))
        assertEquals(listOf<ClientInput>(ClientInput.ReleaseAll), bench.take())
        assertEquals(10, parts(before.layout).size)
        assertEquals(parts(before.layout).map { it.twice() }, parts(bench.view.layout))
        assertEquals(before.reserved.map { it.twice() }, bench.view.reserved)

        // What a finger or the pointer has to go for something to happen is another distance too.
        session.act(bench.now) { touch.stripBegin(bench.now, 200f, 600f) }
        session.act(bench.now) { touch.stripMove(171f) }
        assertEquals(emptyList(), bench.take())
        session.act(bench.now) { touch.stripMove(170f) }
        assertEquals(1, bench.take().size)
        val area = bench.view.layout.video.area
        val places = mapOf(TouchZone.PAD to assertNotNull(bench.view.layout.pad), TouchZone.VIDEO to area)
        for ((zone, place) in places) {
            session.act(bench.now) { touch.begin(zone, bench.now, Finger(1, place.middleX, place.middleY)) }
            val near = Finger(1, place.middleX + 15f, place.middleY)
            session.act(bench.now) { touch.move(zone, listOf(TouchSample(bench.now + 10, listOf(near)))) }
            session.act(bench.now) { touch.end(zone, bench.now + 50) }
            assertEquals(listOf<ClientInput>(down(MouseButton.LEFT), up(MouseButton.LEFT)), bench.take(), "$zone")
        }
        bench.pinch()
        val still = session.scene().geometry
        session.act(bench.now) { onMouse(MouseEvent(MouseEvent.Kind.HOVER, 20, bench.now, area.x + 31f, area.middleY)) }
        bench.pass(160)
        assertEquals(600f * 0.16f, (still.viewX - session.scene().geometry.viewX) * still.scale, 1f, "at the side")
    }

    /** SPEC-006, "Casos-limite": the question goes on, whatever happens around it. */
    @Test
    fun `the question about the end stays open`() {
        bench.toggle(Panel.END)
        bench.window(SIDEWAYS)
        open(Panel.END)
        bench.drop()
        open(Panel.END)
        bench.comeBack()
        open(Panel.END)
        session.toBackground(bench.now)
        session.toForeground(bench.now)
        open(Panel.END)
    }

    // ---------------------------------------------------------------- what is open

    /** SPEC-009 AC-17. */
    @Test
    fun `one thing at a time is open`() {
        for (first in Panel.entries) for (second in Panel.entries.filter { it != first }) {
            bench.toggle(first)
            bench.toggle(second)
            open(second)
            bench.toggle(second)
            open(null)
        }
    }

    /** SPEC-009 AC-17, SPEC-008 AC-5 and SPEC-006 AC-11. */
    @Test
    fun `Back closes what is open, then leaves the immersive mode and only then asks about the end`() {
        for (panel in Panel.entries) {
            bench.toggle(panel)
            bench.back()
            open(null)
        }
        session.enterImmersive(bench.now)
        assertEquals(ScreenMode.IMMERSIVE, bench.view.mode)
        bench.back()
        assertEquals(ScreenMode.PORTRAIT, bench.view.mode)
        open(null)
        bench.back()
        open(Panel.END)
        bench.back()
        open(null)

        bench.drop()
        bench.back()
        open(Panel.END)
    }

    /** SPEC-009 AC-12. */
    @Test
    fun `the panel of shortcuts stays after a shortcut and closes in each of the other cases`() {
        val closes = listOf<() -> Unit>(
            { session.close(bench.now) },
            { bench.toggle(Panel.SHORTCUTS) },
            { bench.back() },
            { bench.toggle(Panel.KEYBOARD) },
            { bench.toggle(Panel.SCREENS) },
            { bench.toggle(Panel.END) },
            { bench.window(SIDEWAYS) },
            { bench.window(UPRIGHT) },
            {
                bench.drop()
                bench.comeBack(monitors = 2)
            },
            { session.enterImmersive(bench.now) },
        )
        for (close in closes) {
            session.close(bench.now)
            bench.toggle(Panel.SHORTCUTS)
            session.act(bench.now) { shortcut(Shortcut.COPY) }
            open(Panel.SHORTCUTS)
            assertNotNull(bench.view.layout.shortcuts)
            close()
            assertTrue(bench.view.open != Panel.SHORTCUTS)
        }
    }

    /** SPEC-009 AC-8 and AC-9. */
    @ParameterizedTest
    @EnumSource(Panel::class)
    fun `what opens ends the gesture without a click`(panel: Panel) {
        val pad = assertNotNull(bench.view.layout.pad)
        session.act(bench.now) { touch.begin(TouchZone.PAD, bench.now, Finger(1, pad.middleX, pad.middleY)) }
        bench.toggle(panel)
        session.act(bench.now) { touch.end(TouchZone.PAD, bench.now + 50) }
        assertEquals(emptyList(), bench.take())
    }

    /** SPEC-009 AC-8: the phone's keyboard shows a moment after the user asks for it, and the trackpad moves. */
    @Test
    fun `a gesture that began before the keyboard showed ends with it`() {
        bench.toggle(Panel.KEYBOARD)
        bench.pass(100)
        val pad = assertNotNull(bench.view.layout.pad)
        session.act(bench.now) { touch.begin(TouchZone.PAD, bench.now, Finger(1, pad.middleX, pad.middleY)) }
        bench.window(UPRIGHT.copy(keyboard = KEYBOARD))
        session.act(bench.now) { touch.end(TouchZone.PAD, bench.now + 50) }
        assertEquals(emptyList(), bench.take())
    }

    /** SPEC-009 AC-8 and AC-18. */
    @Test
    fun `a finger on the strip that scrolls does nothing after an interruption`() {
        val interruptions = Panel.entries.map { panel -> { bench.toggle(panel) } } + listOf(
            { session.focusChanged(false, bench.now) },
            { session.toBackground(bench.now) },
            { bench.window(SIDEWAYS) },
            { bench.drop() },
            {
                bench.drop()
                bench.comeBack(monitors = 2)
            },
        )
        for (slides in listOf(true, false)) for ((index, interrupt) in interruptions.withIndex()) {
            session.act(bench.now) { touch.stripBegin(bench.now, 100f, 300f) }
            if (slides) {
                session.act(bench.now) { touch.stripMove(130f) }
                assertEquals(1, bench.take().size)
            }
            interrupt()
            if (slides) session.act(bench.now) { touch.stripMove(200f) }
            session.act(bench.now) { touch.stripEnd(bench.now + 50) }
            assertEquals(emptyList(), bench.take(), "interruption $index, slides: $slides")

            // As it was.
            if (!bench.view.isActive) bench.comeBack(monitors = 2)
            session.toForeground(bench.now)
            session.focusChanged(true, bench.now)
            bench.window(UPRIGHT)
            session.close(bench.now)
            bench.take()
        }
    }

    /** SPEC-009 AC-9 and Cenário 7. */
    @ParameterizedTest
    @EnumSource(Panel::class)
    fun `a button that clicks goes up when it leaves the screen or a dialog opens`(panel: Panel) {
        bench.holdLeftClick()
        assertEquals(listOf<ClientInput>(down(MouseButton.LEFT)), bench.take())
        if (panel == Panel.KEYBOARD) bench.openKeyboard() else bench.toggle(panel)
        assertEquals(1, bench.take().size)
        session.act(bench.now) { touch.clickUp(MouseButton.LEFT) }
        assertEquals(emptyList(), bench.take())
    }

    /** SPEC-009, "Lista de telas e pausa", and SPEC-007 AC-10 and AC-15. */
    @Test
    fun `the list of screens takes the keyboard and the mouse from the computer, and the panel doesn't`() {
        bench.key(LETTER_A)
        bench.take()
        bench.toggle(Panel.SCREENS)
        assertEquals(listOf<ClientInput>(ClientInput.ReleaseAll), bench.take())
        bench.key(LETTER_A, pressed = false)
        bench.key(LETTER_A)
        bench.key(LETTER_A, pressed = false)
        assertEquals(emptyList(), bench.take())

        bench.toggle(Panel.SHORTCUTS)
        bench.key(LETTER_A)
        assertEquals(1, bench.take().size)
    }

    // ---------------------------------------------------------------- the screens and the pause

    /** SPEC-009 AC-14. */
    @Test
    fun `choosing a screen closes the list`() {
        bench.toggle(Panel.SCREENS)
        session.select(2, bench.now)
        open(null)
        assertEquals(listOf<Message>(MonitorSelect(2)), bench.takeMessages())
        assertEquals(StateNotice.SWITCHING, bench.view.covered)
        bench.monitors(2, source = 2)
        bench.stream()
        bench.image()
        assertNull(bench.view.covered)
        assertEquals(2, bench.view.screens.source)
    }

    /** SPEC-009 AC-14: a tap outside only closes the list. */
    @Test
    fun `closing the list changes nothing`() {
        bench.toggle(Panel.SCREENS)
        session.close(bench.now)
        open(null)
        assertEquals(emptyList(), bench.takeMessages())
        assertEquals(emptyList(), bench.take())
    }

    /** SPEC-009 AC-14. */
    @Test
    fun `with one screen left there is no list`() {
        bench.toggle(Panel.SCREENS)
        bench.monitors(1)
        open(null)
        assertFalse(bench.view.screens.selectorVisible)
        bench.toggle(Panel.SCREENS)
        open(null)
    }

    /** SPEC-009 AC-14. */
    @Test
    fun `the video stops and goes on by its own buttons`() {
        bench.toggle(Panel.SCREENS)
        session.pauseVideo(bench.now)
        open(null)
        assertEquals(StateNotice.PAUSED, bench.view.covered)
        assertTrue(bench.view.canPoint)
        bench.toggle(Panel.SCREENS)
        open(null)
        session.pauseVideo(bench.now)
        session.resumeVideo(bench.now)
        session.resumeVideo(bench.now)
        assertFalse(bench.view.isPaused)
        assertEquals(listOf<Message>(VideoPause, VideoResume), bench.takeMessages())
    }

    /** SPEC-009 AC-14 and AC-22. */
    @ParameterizedTest
    @EnumSource(StateNotice::class, names = ["CAPTURE_FAILED", "PROTECTED"])
    fun `a pause that began with nothing to see ends like the others`(problem: StateNotice) {
        val state = if (problem == StateNotice.PROTECTED) VideoState.PROTECTED_SCREEN else VideoState.CAPTURE_FAILED
        bench.state(state)
        assertEquals(problem, bench.view.covered)
        session.pauseVideo(bench.now)
        assertEquals(StateNotice.PAUSED, bench.view.covered)
        assertEquals(problem == StateNotice.PROTECTED, bench.view.canPoint)
        session.resumeVideo(bench.now)
        bench.state(state)
        assertEquals(problem, bench.view.covered)
        bench.state(VideoState.STREAMING)
        bench.image()
        assertNull(bench.view.covered)
    }

    /** SPEC-009 AC-23. */
    @Test
    fun `without an image to point at only what points at it stops`() {
        session.toggleControlMode(bench.now)
        bench.tapVideo()
        assertEquals(listOf(true, false), bench.take().filterIsInstance<ClientInput.Button>().map { it.pressed })
        bench.pass(1_000)

        val area = bench.view.layout.video.area
        session.act(bench.now) { touch.begin(TouchZone.VIDEO, bench.now, Finger(1, area.middleX, area.middleY)) }
        session.act(bench.now) { touch.hold(TouchZone.VIDEO, bench.now + 350) }
        assertTrue(session.scene().isDragging)
        bench.take()
        bench.state(VideoState.CAPTURE_FAILED)
        assertEquals(listOf<ClientInput>(up(MouseButton.LEFT)), bench.take())
        bench.tapVideo()
        assertEquals(emptyList(), bench.take())

        val pad = assertNotNull(bench.view.layout.pad)
        bench.tap(pad.middleX, pad.middleY, TouchZone.PAD)
        session.act(bench.now) { touch.click(MouseButton.RIGHT) }
        session.act(bench.now) { touch.scrollStep(up = true) }
        session.act(bench.now) { shortcut(Shortcut.START_MENU) }
        bench.key(LETTER_A)
        assertEquals(2 + 2 + 1 + 2 + 1, bench.take().size)
    }

    // ---------------------------------------------------------------- the connection

    /** SPEC-009 AC-18 and Cenário 8. */
    @Test
    fun `without a connection only the button that ends the session works`() {
        bench.toggle(Panel.SHORTCUTS)
        bench.drop()
        assertFalse(bench.view.isActive)
        assertEquals(StateNotice.RECONNECTING, bench.view.covered)
        open(null)
        bench.take()
        bench.takeMessages()

        for (panel in Panel.entries - Panel.END) {
            bench.toggle(panel)
            open(null)
        }
        session.toggleControlMode(bench.now)
        session.turnTo(Orientation.LANDSCAPE, bench.now)
        session.enterImmersive(bench.now)
        session.pauseVideo(bench.now)
        session.select(2, bench.now)
        bench.holdLeftClick()
        bench.tapVideo()
        bench.key(LETTER_A)
        val view = bench.view
        assertEquals(ControlMode.TRACKPAD, view.controlMode)
        assertNull(view.orientation)
        assertEquals(ScreenMode.PORTRAIT, view.mode)
        assertFalse(view.isPaused)
        assertEquals(emptyList(), bench.take())
        assertEquals(emptyList(), bench.takeMessages())
        bench.toggle(Panel.END)
        open(Panel.END)
    }

    /** SPEC-007, "Quando vale": the question goes on without a connection, and the keyboard answers to it. */
    @Test
    fun `the keyboard answers to the question about the end without a connection too`() {
        bench.toggle(Panel.END)
        assertFalse(bench.key(ENTER))
        assertFalse(bench.key(ENTER, pressed = false))
        bench.drop()
        assertFalse(bench.key(ENTER))
        assertFalse(bench.key(ENTER, pressed = false))
        bench.toggle(Panel.END)
        // Nobody gets this one, not even a button of the app.
        assertTrue(bench.key(ENTER))
        assertEquals(emptyList(), bench.take())
    }

    /** SPEC-009, "Fora de Active". */
    @Test
    fun `the session comes back in the same mode, and paused if it was`() {
        session.toggleControlMode(bench.now)
        session.turnTo(Orientation.LANDSCAPE, bench.now)
        bench.window(SIDEWAYS)
        session.pauseVideo(bench.now)
        bench.drop()
        bench.takeMessages()
        bench.comeBack(monitors = 2)
        assertEquals(listOf(KeyframeRequest, VideoPause), bench.takeMessages())
        assertEquals(ControlMode.DIRECT, bench.view.controlMode)
        assertEquals(Orientation.LANDSCAPE, bench.view.orientation)
        assertEquals(StateNotice.PAUSED, bench.view.covered)
    }

    /** SPEC-007 AC-11. */
    @Test
    fun `nothing is down after the connection comes back`() {
        bench.key(LETTER_A)
        bench.holdLeftClick()
        session.act(bench.now) { longPressModifier(KeyModifier.CTRL) }
        bench.drop()
        bench.comeBack()
        bench.take()
        bench.key(LETTER_A, pressed = false)
        session.act(bench.now) { touch.clickUp(MouseButton.LEFT) }
        assertEquals(emptyList(), bench.take())
        assertEquals(ModifierMode.INACTIVE, bench.view.modifiers[KeyModifier.CTRL])
    }

    /** SPEC-006 AC-12. */
    @Test
    fun `in the background the video stops and nothing stays down`() {
        bench.openKeyboard()
        bench.key(LETTER_A)
        bench.take()
        session.toBackground(bench.now)
        session.toBackground(bench.now)
        assertEquals(listOf<ClientInput>(ClientInput.ReleaseAll), bench.take())
        assertEquals(listOf<Message>(VideoPause), bench.takeMessages())
        open(null)
        session.toForeground(bench.now)
        assertEquals(listOf(VideoResume, KeyframeRequest), bench.takeMessages())
    }

    // ---------------------------------------------------------------- the keyboard

    /** SPEC-009, "Modo retrato", and SPEC-005 AC-7. */
    @Test
    fun `the special keys go over the phone's keyboard and leave with it`() {
        bench.toggle(Panel.KEYBOARD)
        assertNull(bench.view.layout.keys)
        bench.pass(200)
        bench.window(UPRIGHT.copy(keyboard = KEYBOARD))
        assertEquals(870f - KEYBOARD, bench.view.layout.keys?.bottom)
        assertEquals(emptyList(), bench.view.layout.tools)
        session.act(bench.now) { tapModifier(KeyModifier.CTRL, bench.now) }
        assertEquals(1, bench.take().size)

        // Android's own button hides the keyboard.
        bench.window(UPRIGHT)
        bench.pass(299)
        open(Panel.KEYBOARD)
        bench.pass(1)
        open(null)
        assertEquals(listOf<ClientInput>(ClientInput.Key(KeyCodes.CTRL, false)), bench.take())
        assertEquals(4, bench.view.layout.tools.size)
    }

    @Test
    fun `changing from one keyboard to another doesn't close it`() {
        bench.openKeyboard()
        bench.window(UPRIGHT)
        bench.pass(200)
        bench.window(UPRIGHT.copy(keyboard = 320f))
        bench.pass(1_000)
        open(Panel.KEYBOARD)
    }

    /** Android hides the keyboard while something of its own is over the app, and brings it back later. */
    @Test
    fun `the keyboard has time to come back with the window`() {
        bench.openKeyboard()
        session.focusChanged(false, bench.now)
        bench.window(UPRIGHT)
        bench.pass(5_000)
        open(Panel.KEYBOARD)
        session.focusChanged(true, bench.now)
        bench.pass(200)
        open(Panel.KEYBOARD)
        bench.pass(100)
        open(null)
    }

    /** SPEC-007 AC-21 and SPEC-009, "Casos-limite". */
    @Test
    fun `without the phone's keyboard the special keys show by themselves`() {
        bench.toggle(Panel.KEYBOARD)
        bench.pass(499)
        assertNull(bench.view.layout.keys)
        bench.pass(1)
        assertNotNull(bench.view.layout.keys)
        assertEquals(4, bench.view.layout.tools.size)
        bench.toggle(Panel.KEYBOARD)

        bench.devices(KEYS)
        bench.toggle(Panel.KEYBOARD)
        assertNotNull(bench.view.layout.keys)
        bench.pass(10_000)
        open(Panel.KEYBOARD)
    }

    /** SPEC-007 AC-21 and SPEC-009, "Casos-limite": with a keyboard connected, the phone's own one may show no keys. */
    @ParameterizedTest
    @EnumSource(Orientation::class)
    fun `a strip without keys isn't the phone's keyboard`(orientation: Orientation) {
        val window = if (orientation == Orientation.PORTRAIT) UPRIGHT else SIDEWAYS
        bench.window(window)
        bench.devices(KEYS)
        bench.toggle(Panel.KEYBOARD)
        val before = bench.view.layout
        bench.window(window.copy(keyboard = 48f))
        val layout = bench.view.layout
        assertEquals(window.height - 48f, layout.keys?.bottom)
        for (part in listOf(SessionLayout::tools, SessionLayout::cameraSide, SessionLayout::otherSide)) {
            assertEquals(part(before).size, part(layout).size)
        }
        bench.pass(10_000)
        open(Panel.KEYBOARD)

        // Android's Back takes the strip away, and what the user opened goes with it.
        bench.window(window)
        bench.pass(300)
        open(null)
    }

    /** With the letters of the phone's keyboard on the screen again, the sides give their place to it. */
    @Test
    fun `the phone's keyboard can grow from the strip`() {
        bench.window(SIDEWAYS)
        bench.toggle(Panel.KEYBOARD)
        bench.window(SIDEWAYS.copy(keyboard = 48f))
        assertEquals(4, bench.view.layout.cameraSide.size)
        bench.window(SIDEWAYS.copy(keyboard = 200f))
        assertEquals(emptyList(), bench.view.layout.cameraSide)
        assertEquals(200f, bench.view.layout.keys?.bottom)
    }

    /** SPEC-009 AC-13. */
    @Test
    fun `in landscape the keyboard doesn't change the size of the image`() {
        bench.window(SIDEWAYS)
        val before = session.scene().geometry
        bench.openKeyboard(SIDEWAYS)
        val open = session.scene().geometry
        assertEquals(before.scale, open.scale)
        assertEquals(1f, open.zoom)
        assertFalse(bench.view.hasZoomButton)
        assertTrue(open.area.h < before.area.h)
        bench.toggle(Panel.KEYBOARD)
        bench.window(SIDEWAYS)
        assertEquals(before, session.scene().geometry)
    }

    // ---------------------------------------------------------------- the image

    /** SPEC-004 AC-16 and SPEC-009, "Painel de atalhos". */
    @Test
    fun `the button that shows the whole image is there while it is enlarged and nothing covers its place`() {
        bench.window(SIDEWAYS)
        assertFalse(bench.view.hasZoomButton)
        bench.pinch()
        assertTrue(bench.view.hasZoomButton)
        assertEquals(Confirmation.Zoom(200), bench.view.confirmation)
        bench.toggle(Panel.SHORTCUTS)
        assertFalse(bench.view.hasZoomButton)
        bench.toggle(Panel.SHORTCUTS)
        session.enterImmersive(bench.now)
        assertFalse(bench.view.hasZoomButton)
        assertEquals(2f, session.scene().geometry.zoom, 0.01f)
        bench.back()
        session.resetZoom(bench.now)
        assertEquals(1f, session.scene().geometry.zoom)
        assertFalse(bench.view.hasZoomButton)
    }

    /** SPEC-009, "Painel de atalhos": in the place of the trackpad, the panel leaves the button where it is. */
    @Test
    fun `only a panel over the video takes the place of the button that shows the whole image`() {
        bench.pinch()
        bench.toggle(Panel.SHORTCUTS)
        assertTrue(bench.view.hasZoomButton)

        val low = SessionBench(window = UPRIGHT.copy(height = 420f)).start()
        assertNull(low.view.layout.pad)
        low.pinch()
        assertTrue(low.view.hasZoomButton)
        low.toggle(Panel.SHORTCUTS)
        assertFalse(low.view.hasZoomButton)
    }

    /** SPEC-009, "Estados visíveis": nothing points at an image that is leaving, or at one that nobody controls. */
    @Test
    fun `the arrow goes with an image that can be pointed at`() {
        fun arrow() = session.scene().arrow
        bench.cursor(960, 540)
        assertNotNull(arrow())
        session.pauseVideo(bench.now)
        assertNotNull(arrow())
        session.resumeVideo(bench.now)

        bench.state(VideoState.PROTECTED_SCREEN)
        assertNull(arrow())
        bench.state(VideoState.STREAMING)
        bench.image()
        assertNotNull(arrow())

        session.select(2, bench.now)
        assertNull(arrow())
        bench.monitors(2, source = 2)
        bench.stream()
        bench.cursor(100, 100)
        assertNull(arrow())
        bench.image()
        assertNotNull(arrow())

        bench.state(VideoState.CAPTURE_FAILED)
        assertNull(arrow())
        bench.state(VideoState.STREAMING)
        bench.image()
        bench.drop()
        assertNull(arrow())
    }

    /** SPEC-003 AC-23 and SPEC-004 AC-16. */
    @Test
    fun `another screen shows whole`() {
        bench.pinch()
        bench.stream(desktopW = 3840)
        assertEquals(1f, session.scene().geometry.zoom)
    }

    /** SPEC-004, "Interface", and SPEC-003, "Exibição no cliente". */
    @Test
    fun `each quick answer takes the place of the one before it`() {
        session.toggleControlMode(bench.now)
        assertEquals(Confirmation.Mode(ControlMode.DIRECT), bench.view.confirmation)
        bench.pinch()
        assertEquals(Confirmation.Zoom(200), bench.view.confirmation)
        bench.pass(999)
        assertNotNull(bench.view.confirmation)
        bench.pass(1)
        assertNull(bench.view.confirmation)
        session.toggleControlMode(bench.now)
        bench.pass(1_499)
        assertEquals(Confirmation.Mode(ControlMode.TRACKPAD), bench.view.confirmation)
        bench.pass(1)
        assertNull(bench.view.confirmation)

        bench.stream(codec = Codec.H264)
        bench.image()
        bench.pinch()
        assertNull(bench.view.confirmation)
    }

    /** SPEC-004 AC-9, AC-15 and AC-26. */
    @Test
    fun `another control mode or another stream ends a drag`() {
        fun hold() {
            val area = bench.view.layout.video.area
            session.act(bench.now) { touch.begin(TouchZone.VIDEO, bench.now, Finger(1, area.middleX, area.middleY)) }
            session.act(bench.now) { touch.hold(TouchZone.VIDEO, bench.now + 350) }
            assertEquals(down(MouseButton.LEFT), bench.take().last())
        }
        hold()
        session.toggleControlMode(bench.now)
        assertEquals(listOf<ClientInput>(up(MouseButton.LEFT)), bench.take())
        hold()
        bench.stream()
        assertEquals(listOf<ClientInput>(up(MouseButton.LEFT)), bench.take())
        assertNull(session.scene().arrow)

        // A finger points at the image in this mode, and the one on the screen is still the old one.
        bench.tapVideo()
        assertEquals(emptyList(), bench.take())
        bench.image()
        bench.tapVideo()
        assertEquals(listOf(true, false), bench.take().filterIsInstance<ClientInput.Button>().map { it.pressed })
    }

    /** SPEC-004 AC-16. */
    @Test
    fun `the other control mode keeps the zoom, and the button ends it in both`() {
        for (mode in listOf(ControlMode.DIRECT, ControlMode.TRACKPAD)) {
            bench.pinch()
            val enlarged = session.scene().geometry
            assertEquals(2f, enlarged.zoom, 0.01f)
            session.toggleControlMode(bench.now)
            assertEquals(mode, bench.view.controlMode)
            assertEquals(enlarged, session.scene().geometry)
            session.resetZoom(bench.now)
            assertEquals(1f, session.scene().geometry.zoom)
        }
    }

    /** SPEC-007 AC-9: next to a side of the enlarged image the pointer moves it until its end, and then nothing. */
    @Test
    fun `the pointer next to a side moves the image by itself`() {
        bench.devices(MOUSE)
        bench.pinch()
        val area = bench.view.layout.video.area
        fun hover(x: Float) = session.act(bench.now) {
            onMouse(MouseEvent(MouseEvent.Kind.HOVER, 20, bench.now, x, area.middleY, emptySet()))
        }
        hover(area.right - 2)
        bench.take()
        fun left() = session.scene().geometry.nearest(area.x, area.y).x
        val before = left()
        bench.pass(500)
        assertTrue(left() > before)
        assertTrue(bench.take().all { it is ClientInput.MoveTo })
        bench.pass(60_000)
        bench.take()
        assertNull(session.nextAtMs())
        hover(area.middleX)
        bench.take()
        bench.pass(1_000)
        assertEquals(emptyList(), bench.take())
    }

    /** SPEC-007 AC-9: a screen of more than 60 Hz has news of the mouse sooner than the image takes a step. */
    @Test
    fun `the image goes on while the pointer slides along the side`() {
        for (eventMs in listOf(5L, 11L, 20L)) {
            val bench = SessionBench().start()
            val session = bench.session
            bench.pinch()
            val area = bench.view.layout.video.area
            fun hover(y: Float) = session.act(bench.now) {
                onMouse(MouseEvent(MouseEvent.Kind.HOVER, 20, bench.now, area.right - 2, y))
            }
            hover(area.middleY)
            val before = session.scene().geometry
            for (step in 1..(440 / eventMs).toInt()) {
                bench.pass(eventMs)
                hover(area.middleY + step % 3)
            }
            val moved = (session.scene().geometry.viewX - before.viewX) * before.scale
            assertEquals(300f * 0.44f, moved, 1f, "an event each $eventMs ms")
        }
    }

    /** SPEC-007 AC-19. */
    @Test
    fun `Android's pointer shows over what the app put on the video`() {
        val area = bench.view.layout.video.area
        val button = Rect(area.right - 80f, area.bottom - 60f, 68f, 48f)
        assertTrue(session.hidesPointer(button.middleX, button.middleY))
        session.controlPlaced("100%", button)
        assertFalse(session.hidesPointer(button.middleX, button.middleY))
        assertTrue(session.hidesPointer(area.middleX, area.middleY))
        session.controlPlaced("100%", null)
        assertTrue(session.hidesPointer(button.middleX, button.middleY))
        bench.drop()
        assertFalse(session.hidesPointer(area.middleX, area.middleY))
    }

    /** The app learns the size of its window from Android, which can take a moment. */
    @Test
    fun `nothing breaks before the window has a size`() {
        val early = SessionBench(window = SessionWindow())
        early.start()
        early.toggle(Panel.KEYBOARD)
        early.pass(1_000)
        early.toggle(Panel.SHORTCUTS)
        early.tapVideo()
        early.window(UPRIGHT)
        assertEquals(ScreenMode.PORTRAIT, early.view.mode)
    }
}
