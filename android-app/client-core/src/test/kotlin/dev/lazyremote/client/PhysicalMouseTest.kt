package dev.lazyremote.client

import dev.lazyremote.client.MouseEvent.Kind
import dev.lazyremote.protocol.MouseButton.BACK
import dev.lazyremote.protocol.MouseButton.FORWARD
import dev.lazyremote.protocol.MouseButton.LEFT
import dev.lazyremote.protocol.MouseButton.MIDDLE
import dev.lazyremote.protocol.MouseButton.RIGHT
import dev.lazyremote.protocol.WheelAxis
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class PhysicalMouseTest {
    private val bench = InputBench()

    private fun wheel(delta: Int, axis: WheelAxis = WheelAxis.VERTICAL) = ClientInput.Wheel(axis, delta)

    /** SPEC-007 AC-5. */
    @Test
    fun `the pointer takes the cursor to the pixel under it`() {
        for ((x, y) in listOf(80f to 0f, 560f to 270f, 1039f to 539f)) {
            bench.hover(x, y)
            val at = bench.take().single() as ClientInput.MoveTo
            assertEquals((x - 80f) * 2f, at.x.toFloat(), 1f)
            assertEquals(y * 2f, at.y.toFloat(), 1f)
        }

        bench.stage.zoom(3f, FramePoint(400f, 300f))
        bench.hover(560f, 270f)
        val under = bench.stage.geometry.toFrame(560f, 270f)!!
        assertEquals(listOf(moveTo(under.x.toInt(), under.y.toInt())), bench.take())
    }

    /** SPEC-007 AC-5: the cursor reaches the sides of the computer's screen. */
    @Test
    fun `beside the image the pointer means the closest point of it`() {
        val tall = InputBench(VideoPlace(Rect(80f, 0f, 1000f, 540f)))
        tall.hover(81f, 100f)
        assertEquals(listOf(moveTo(0, 200)), tall.take())
        tall.hover(1079f, 539f)
        assertEquals(listOf(moveTo(1919, 1078)), tall.take())
    }

    /** SPEC-007 AC-5. */
    @Test
    fun `without an image to trust only a release goes out`() {
        bench.press(LEFT, 560f, 270f)
        bench.take()
        bench.canPoint = false

        bench.mouse(Kind.MOVE, 600f, 270f, setOf(LEFT))
        bench.wheel(600f, 270f, vertical = 1f)
        bench.mouse(Kind.PRESS, 600f, 270f, setOf(LEFT, RIGHT), RIGHT)
        assertEquals(emptyList(), bench.take())
        bench.mouse(Kind.RELEASE, 600f, 270f, setOf(LEFT), RIGHT)
        bench.release(LEFT, 600f, 270f)
        assertEquals(listOf(up(LEFT)), bench.take())
    }

    /** SPEC-007 AC-6. */
    @Test
    fun `each button goes down and up by itself after the movement`() {
        for (button in listOf(LEFT, RIGHT, MIDDLE)) {
            bench.press(button, 100f, 50f)
            assertEquals(listOf(moveTo(40, 100), down(button)), bench.take())
            bench.mouse(Kind.MOVE, 110f, 50f, setOf(button))
            bench.release(button, 110f, 50f)
            assertEquals(listOf(moveTo(60, 100), up(button)), bench.take())
        }
    }

    /** SPEC-007 AC-6. */
    @Test
    fun `a second button goes down and up while the first one drags`() {
        bench.press(LEFT, 100f, 50f)
        bench.take()
        bench.mouse(Kind.MOVE, 100f, 50f, setOf(LEFT, RIGHT))
        bench.mouse(Kind.PRESS, 100f, 50f, setOf(LEFT, RIGHT), RIGHT)
        bench.mouse(Kind.RELEASE, 100f, 50f, setOf(RIGHT), LEFT)
        bench.mouse(Kind.MOVE, 100f, 60f, setOf(RIGHT))
        bench.release(RIGHT, 100f, 60f)
        assertEquals(
            listOf(moveTo(40, 100), down(RIGHT), up(LEFT), moveTo(40, 120), up(RIGHT)),
            bench.take(),
        )
    }

    /** SPEC-007 AC-6: some phones deliver a click on their sides without the events of the button. */
    @Test
    fun `a click that comes only as a state counts once`() {
        bench.mouse(Kind.HOVER_EXIT, 100f, 50f, setOf(LEFT))
        assertTrue(bench.mouse(Kind.DOWN, 100f, 50f, setOf(LEFT)))
        assertTrue(bench.mouse(Kind.UP, 100f, 50f))
        assertEquals(listOf(moveTo(40, 100), down(LEFT), up(LEFT)), bench.take())
    }

    /** SPEC-007 AC-6: as a button, as a key, or both. */
    @Test
    fun `a button on the side reaches the computer once`() {
        for (side in listOf(BACK, FORWARD)) {
            bench.hover(100f, 50f)
            bench.take()
            for (way in listOf(true to false, false to true, true to true)) {
                val (asButton, asKey) = way
                if (asButton) bench.mouse(Kind.PRESS, 100f, 50f, setOf(side), side)
                if (asKey) bench.input.onSideKey(InputBench.MOUSE, side, pressed = true, bench.now)
                assertEquals(listOf(moveTo(40, 100), down(side)), bench.take(), "$side $way")
                // It drags too, whether or not Android counts it among the buttons.
                bench.mouse(Kind.HOVER, 110f, 50f, if (asButton) setOf(side) else emptySet())
                assertEquals(listOf(moveTo(60, 100)), bench.take())
                bench.mouse(Kind.HOVER, 100f, 50f, if (asButton) setOf(side) else emptySet())
                bench.take()
                if (asButton) bench.mouse(Kind.RELEASE, 100f, 50f, emptySet(), side)
                if (asKey) bench.input.onSideKey(InputBench.MOUSE, side, pressed = false, bench.now)
                assertEquals(listOf(up(side)), bench.take(), "$side $way")
            }
        }
    }

    /** SPEC-007 AC-6: over the controls the side buttons do nothing, not even in the app. */
    @Test
    fun `a button on the side does nothing over the controls`() {
        bench.hover(40f, 50f)
        bench.input.onSideKey(InputBench.MOUSE, BACK, pressed = true, bench.now)
        bench.hover(100f, 50f)
        bench.input.onSideKey(InputBench.MOUSE, BACK, pressed = false, bench.now)
        assertEquals(emptyList(), bench.take())
    }

    /** SPEC-007 AC-7. */
    @Test
    fun `a step of the wheel is 120 with the signs of Windows`() {
        bench.hover(100f, 50f)
        bench.take()
        assertTrue(bench.wheel(100f, 50f, vertical = 1f))
        bench.wheel(100f, 50f, vertical = -2f)
        bench.wheel(100f, 50f, horizontal = 1f)
        bench.wheel(100f, 50f, vertical = 12f)
        assertEquals(
            listOf(wheel(120), wheel(-240), wheel(120, WheelAxis.HORIZONTAL), wheel(1200), wheel(240)),
            bench.take(),
        )
    }

    /** SPEC-007 AC-7. */
    @Test
    fun `fractions of a step add up`() {
        bench.hover(100f, 50f)
        bench.take()
        repeat(1_000) { bench.wheel(100f, 50f, vertical = 1 / 32f, horizontal = -1 / 128f) }
        val sent = bench.take().filterIsInstance<ClientInput.Wheel>()
        assertEquals(3_750, sent.filter { it.axis == WheelAxis.VERTICAL }.sumOf { it.delta }, "vertical")
        assertEquals(-937, sent.filter { it.axis == WheelAxis.HORIZONTAL }.sumOf { it.delta }, "horizontal")
    }

    /** SPEC-007 "Ordem". */
    @Test
    fun `the wheel turns where the pointer is`() {
        bench.wheel(100f, 50f, vertical = 1f)
        assertEquals(listOf(moveTo(40, 100), wheel(120)), bench.take())
        bench.wheel(100f, 50f, vertical = 1f)
        assertEquals(listOf(wheel(120)), bench.take())
        // Somebody moved the cursor on the computer.
        bench.now = 1_000
        bench.stage.cursorMoved(900, 900, visible = true, bench.now)
        bench.wheel(100f, 50f, vertical = 1f)
        assertEquals(listOf(moveTo(40, 100), wheel(120)), bench.take())
    }

    /** SPEC-007 AC-8. */
    @Test
    fun `a tap on a touchpad clicks`() {
        bench.hover(100f, 50f)
        bench.take()
        assertTrue(bench.mouse(Kind.DOWN, 100f, 50f))
        bench.now += 100
        bench.mouse(Kind.MOVE, 104f, 50f)
        assertTrue(bench.mouse(Kind.UP, 104f, 50f))
        assertEquals(listOf(moveTo(40, 100), down(LEFT), up(LEFT)), bench.take())
    }

    /** SPEC-007 AC-8, from Android 10 to 13. */
    @Test
    fun `a slide on a touchpad scrolls and never presses a button`() {
        bench.hover(100f, 50f)
        bench.take()
        bench.mouse(Kind.DOWN, 100f, 50f)
        for (step in 1..10) bench.mouse(Kind.MOVE, 100f + step, 50f - 6f * step)
        bench.now += 1_000
        bench.mouse(Kind.UP, 110f, -10f)
        // 60 pixels up, in steps of 15. The axis stays the one of the beginning.
        assertEquals(List(4) { wheel(-120) }, bench.take())

        bench.mouse(Kind.DOWN, 100f, 50f)
        bench.mouse(Kind.MOVE, 130f, 55f)
        bench.mouse(Kind.UP, 130f, 55f)
        assertEquals(listOf(wheel(-240, WheelAxis.HORIZONTAL)), bench.take())
    }

    /** SPEC-007 AC-8, from Android 14 on: it says that the fingers scroll, however little they move. */
    @Test
    fun `a scroll too short to turn the wheel isn't a tap`() {
        bench.hover(100f, 50f)
        bench.take()
        bench.mouse(Kind.DOWN, 100f, 50f, scrolls = true)
        bench.mouse(Kind.MOVE, 100f, 45f, scrolls = true)
        bench.now += 100
        assertTrue(bench.mouse(Kind.UP, 100f, 45f))
        assertEquals(emptyList(), bench.take())

        bench.mouse(Kind.DOWN, 100f, 50f, scrolls = true)
        bench.mouse(Kind.MOVE, 100f, 20f, scrolls = true)
        bench.mouse(Kind.UP, 100f, 20f, scrolls = true)
        assertEquals(listOf(wheel(-240)), bench.take())
    }

    /** SPEC-007 AC-8, on a screen where a dp has two pixels. */
    @Test
    fun `the distances of a touchpad are in dp`() {
        bench.input.density = 2f
        bench.mouse(Kind.DOWN, 100f, 50f)
        bench.mouse(Kind.MOVE, 100f, 36f)
        bench.mouse(Kind.UP, 100f, 36f)
        assertEquals(listOf(moveTo(40, 100), down(LEFT), up(LEFT)), bench.take(), "still a tap")

        bench.mouse(Kind.DOWN, 100f, 50f)
        bench.mouse(Kind.MOVE, 100f, 21f)
        assertEquals(emptyList(), bench.take(), "less than a step of the wheel")
        bench.mouse(Kind.MOVE, 100f, 20f)
        bench.mouse(Kind.UP, 100f, 20f)
        assertEquals(listOf(wheel(-120)), bench.take())
    }

    /** SPEC-007 AC-8. */
    @Test
    fun `a pinch or a long touch on a touchpad does nothing`() {
        bench.mouse(Kind.DOWN, 100f, 50f)
        bench.mouse(Kind.MOVE, 100f, 50f, fingers = 2)
        bench.mouse(Kind.MOVE, 200f, 150f, fingers = 2)
        bench.mouse(Kind.MOVE, 200f, 190f)
        bench.mouse(Kind.UP, 200f, 190f)
        bench.mouse(Kind.DOWN, 100f, 50f)
        bench.now += 350
        bench.mouse(Kind.UP, 100f, 50f)
        assertEquals(emptyList(), bench.take())
    }

    /** SPEC-007 AC-8, from Android 14 on. */
    @Test
    fun `a slide with the button of the touchpad down drags`() {
        bench.press(LEFT, 100f, 50f)
        bench.mouse(Kind.MOVE, 200f, 50f, setOf(LEFT))
        bench.release(LEFT, 200f, 50f)
        assertEquals(listOf(moveTo(40, 100), down(LEFT), moveTo(240, 100), up(LEFT)), bench.take())
    }

    /** SPEC-007 AC-10. */
    @Test
    fun `a mouse that goes away lets go of what only it held`() {
        bench.press(LEFT, 100f, 50f)
        bench.touch.clickDown(RIGHT)
        bench.take()
        bench.input.deviceRemoved(InputBench.MOUSE)
        assertEquals(listOf(up(LEFT)), bench.take())
        assertFalse(bench.input.hidesPointer(40f, 50f))
    }

    /** SPEC-007 AC-10. */
    @Test
    fun `what was down when the input went elsewhere means nothing until it is pressed again`() {
        bench.press(LEFT, 100f, 50f)
        bench.take()
        bench.input.releaseAll()
        assertEquals(listOf<ClientInput>(ClientInput.ReleaseAll), bench.take())

        bench.mouse(Kind.MOVE, 100f, 50f, setOf(LEFT))
        bench.release(LEFT, 100f, 50f)
        assertFalse(bench.take().any { it is ClientInput.Button })
        bench.press(LEFT, 100f, 50f)
        assertTrue(down(LEFT) in bench.take())
    }

    /** SPEC-007 AC-10 and AC-15. */
    @Test
    fun `a button that went down for a dialog or without a connection never reaches the computer`() {
        for (elsewhere in listOf(InputTarget.APP, InputTarget.NOBODY)) {
            bench.target = elsewhere
            assertEquals(listOf(false, false, false), bench.press(LEFT, 100f, 50f))
            bench.wheel(100f, 50f, vertical = 1f)
            bench.target = InputTarget.COMPUTER
            bench.mouse(Kind.MOVE, 120f, 50f, setOf(LEFT))
            bench.release(LEFT, 120f, 50f)
            assertFalse(bench.take().any { it !is ClientInput.MoveTo }, "$elsewhere")
        }
    }

    /** Android can take a gesture for itself at any moment. */
    @Test
    fun `a gesture that Android takes lets go of the button`() {
        bench.press(LEFT, 100f, 50f)
        bench.take()
        assertTrue(bench.mouse(Kind.CANCEL, 100f, 50f, setOf(LEFT)))
        assertEquals(listOf(up(LEFT)), bench.take())
        bench.release(LEFT, 100f, 50f)
        assertFalse(up(LEFT) in bench.take())
    }

    /** A release can be lost on the way: a pointer that hovers has no button down. */
    @Test
    fun `no button stays down when the pointer hovers`() {
        bench.press(LEFT, 100f, 50f)
        bench.take()
        bench.hover(120f, 50f)
        assertEquals(listOf(moveTo(80, 100), up(LEFT)), bench.take())
    }

    /** SPEC-007 AC-14. */
    @Test
    fun `a modifier of the bar serves the next click and goes up after it`() {
        val ctrl = KeyCodes.CTRL
        bench.input.tapModifier(KeyModifier.CTRL, nowMs = 0)
        bench.press(LEFT, 100f, 50f)
        bench.mouse(Kind.MOVE, 110f, 50f, setOf(LEFT))
        bench.release(LEFT, 110f, 50f)
        assertEquals(
            listOf(
                ClientInput.Key(ctrl, true),
                moveTo(40, 100),
                down(LEFT),
                moveTo(60, 100),
                up(LEFT),
                ClientInput.Key(ctrl, false),
            ),
            bench.take(),
        )
    }

    /** SPEC-007 AC-14. */
    @Test
    fun `a button held in two places goes up when both let go of it`() {
        bench.touch.clickDown(LEFT)
        bench.press(LEFT, 100f, 50f)
        bench.touch.clickUp(LEFT)
        assertEquals(1, bench.take().count { it == down(LEFT) })
        bench.release(LEFT, 100f, 50f)
        assertEquals(listOf(up(LEFT)), bench.take())
    }

    /** SPEC-007 AC-15. */
    @Test
    fun `a finger waits while a mouse holds a button over the video`() {
        bench.press(LEFT, 100f, 50f)
        for (zone in TouchZone.entries) assertFalse(bench.touch.begin(zone, 0, Finger(1, 500f, 200f)))
        bench.release(LEFT, 100f, 50f)
        assertTrue(bench.touch.begin(TouchZone.VIDEO, 0, Finger(1, 500f, 200f)))
    }

    /** SPEC-007 AC-19. */
    @Test
    fun `a click on a control over the video is the app's`() {
        bench.controls += Rect(500f, 200f, 100f, 50f)
        assertEquals(listOf(false, false, false), bench.press(LEFT, 520f, 220f))
        // It began on the control, and stays there.
        assertFalse(bench.mouse(Kind.MOVE, 300f, 220f, setOf(LEFT)))
        assertEquals(listOf(false, false, false), bench.release(LEFT, 300f, 220f))
        assertEquals(listOf(moveTo(440, 440)), bench.take())
    }

    /** SPEC-007 AC-19. */
    @Test
    fun `a drag that began in the video goes on over the controls`() {
        bench.controls += Rect(500f, 200f, 100f, 50f)
        assertEquals(listOf(false, true, true), bench.press(LEFT, 300f, 220f))
        bench.take()
        assertTrue(bench.mouse(Kind.MOVE, 520f, 220f, setOf(LEFT)))
        assertEquals(listOf(moveTo(880, 440)), bench.take())
        assertTrue(bench.mouse(Kind.MOVE, 40f, 220f, setOf(LEFT)))
        assertEquals(listOf(true, true, false), bench.release(LEFT, 40f, 220f))
        assertEquals(listOf(moveTo(0, 440), up(LEFT)), bench.take())
    }

    /** SPEC-007 AC-19. */
    @Test
    fun `Android's pointer only shows where the mouse is the app's`() {
        bench.controls += Rect(500f, 200f, 100f, 50f)
        assertTrue(bench.input.hidesPointer(300f, 220f))
        assertFalse(bench.input.hidesPointer(520f, 220f))
        assertFalse(bench.input.hidesPointer(40f, 220f))
        bench.press(LEFT, 300f, 220f)
        assertTrue(bench.input.hidesPointer(40f, 220f))
        bench.release(LEFT, 40f, 220f)
        bench.target = InputTarget.NOBODY
        assertFalse(bench.input.hidesPointer(300f, 220f))
    }

    /** SPEC-007 AC-21. */
    @Test
    fun `a word still being typed goes before the click`() {
        bench.hover(100f, 50f)
        bench.take()
        bench.input.newImeField()
        val sentinel = ImeCapture.SENTINEL
        assertTrue(bench.input.imeChanged("${sentinel}ola", 1, 4, bench.input.imeGeneration))
        assertEquals(emptyList(), bench.take())
        bench.press(LEFT, 100f, 50f)
        assertEquals(listOf(ClientInput.TypedText("ola"), moveTo(40, 100), down(LEFT)), bench.take())
    }

    /** SPEC-007 "Laterais da tela em celulares Xiaomi": the phone says where the pointer left the window. */
    @Test
    fun `the arrow stops where the pointer left the window`() {
        bench.hover(100f, 50f)
        bench.mouse(Kind.HOVER_EXIT, 90f, 50f)
        assertEquals(listOf(moveTo(20, 100)), bench.take())
        assertNull(bench.stage.moveAtEdge(bench.now))
    }
}
