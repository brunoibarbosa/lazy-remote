package dev.lazyremote.client

import dev.lazyremote.protocol.MouseButton.LEFT
import dev.lazyremote.protocol.MouseButton.RIGHT
import dev.lazyremote.protocol.WheelAxis
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

class SessionTouchTest {
    private val bench = InputBench()
    private val touch = bench.touch

    private fun finger(x: Float, y: Float, id: Long = 1) = Finger(id, x, y)

    private fun begin(zone: TouchZone, atMs: Long, x: Float, y: Float) = touch.begin(zone, atMs, finger(x, y))

    private fun move(zone: TouchZone, atMs: Long, vararg fingers: Finger) =
        touch.move(zone, listOf(TouchSample(atMs, fingers.toList())))

    private fun tap(zone: TouchZone, atMs: Long, x: Float, y: Float) {
        begin(zone, atMs, x, y)
        touch.end(zone, atMs + 50)
    }

    private fun drag(zone: TouchZone, atMs: Long, x: Float, y: Float) {
        begin(zone, atMs, x, y)
        touch.hold(zone, atMs + 350)
    }

    private fun wheel(delta: Int) = ClientInput.Wheel(WheelAxis.VERTICAL, delta)

    /** Every gesture of the trackpad, each one from the first finger to the last. */
    private fun gestures(zone: TouchZone): List<List<ClientInput>> {
        val a = finger(500f, 200f)
        return listOf<() -> Unit>(
            { tap(zone, 0, 500f, 200f) },
            {
                begin(zone, 1_000, 500f, 200f)
                move(zone, 1_020, finger(520f, 210f))
                move(zone, 1_040, finger(560f, 260f))
                touch.end(zone, 1_060)
            },
            {
                drag(zone, 2_000, 500f, 200f)
                move(zone, 2_400, finger(530f, 200f))
                touch.end(zone, 2_500)
            },
            {
                begin(zone, 3_000, 500f, 200f)
                move(zone, 3_010, a, finger(560f, 200f, id = 2))
                touch.end(zone, 3_100)
            },
            {
                begin(zone, 4_000, 500f, 200f)
                move(zone, 4_010, a, finger(560f, 200f, id = 2))
                move(zone, 4_200, finger(500f, 260f), finger(560f, 260f, id = 2))
                touch.end(zone, 4_300)
            },
        ).map { gesture ->
            gesture()
            bench.take()
        }
    }

    /** SPEC-009 AC-7. */
    @ParameterizedTest
    @EnumSource
    fun `the trackpad does what the video does in Trackpad mode`(mode: ControlMode) {
        val overVideo = gestures(TouchZone.VIDEO)
        assertTrue(overVideo.all { it.isNotEmpty() })
        bench.controlMode = mode
        touch.modeChanged()
        assertEquals(overVideo, gestures(TouchZone.PAD))
    }

    /** SPEC-009 AC-7. */
    @Test
    fun `a pinch on the trackpad enlarges around the cursor`() {
        bench.stage.cursorMoved(400, 800, visible = true, nowMs = 0)
        begin(TouchZone.PAD, 0, 500f, 200f)
        move(TouchZone.PAD, 10, finger(500f, 200f), finger(600f, 200f, id = 2))
        move(TouchZone.PAD, 200, finger(450f, 200f), finger(650f, 200f, id = 2))
        touch.end(TouchZone.PAD, 300)

        val geometry = bench.stage.geometry
        assertTrue(geometry.zoom > 1.5f)
        assertEquals(emptyList(), bench.take())
        val before = VideoGeometry(geometry.place, 1920, 1080).toScreen(FramePoint(400.5f, 800.5f))!!
        val after = geometry.toScreen(FramePoint(400.5f, 800.5f))!!
        assertEquals(before.x, after.x, 0.5f)
        assertEquals(before.y, after.y, 0.5f)
    }

    /** SPEC-009 AC-7: with the image enlarged, two fingers on the trackpad move it. */
    @Test
    fun `two fingers on the trackpad move the enlarged image`() {
        bench.stage.zoom(2f, FramePoint(960f, 540f))
        val before = bench.stage.geometry
        begin(TouchZone.PAD, 0, 500f, 200f)
        move(TouchZone.PAD, 10, finger(500f, 200f), finger(560f, 200f, id = 2))
        move(TouchZone.PAD, 200, finger(500f, 260f), finger(560f, 260f, id = 2))
        touch.end(TouchZone.PAD, 300)
        assertEquals(-60f, bench.stage.geometry.viewY - before.viewY, 0.01f)
        assertEquals(emptyList(), bench.take())
    }

    /** SPEC-009 AC-8. */
    @Test
    fun `a new touch waits for the gesture that goes on elsewhere`() {
        for ((busy, other) in listOf(TouchZone.PAD to TouchZone.VIDEO, TouchZone.VIDEO to TouchZone.PAD)) {
            assertTrue(begin(busy, 0, 500f, 200f))
            assertFalse(begin(other, 10, 300f, 100f))
            move(other, 20, finger(400f, 100f))
            touch.end(other, 30)
            assertEquals(emptyList(), bench.take())
            move(busy, 40, finger(540f, 200f))
            assertTrue(bench.take().single() is ClientInput.MoveBy)
            touch.end(busy, 50)
            assertTrue(begin(other, 100, 300f, 100f))
            touch.cancel()
        }
    }

    /** SPEC-009 AC-8. */
    @Test
    fun `a finger that leaves its place goes on with the same gesture`() {
        begin(TouchZone.PAD, 0, 500f, 200f)
        move(TouchZone.PAD, 20, finger(540f, 200f))
        bench.take()
        move(TouchZone.PAD, 40, finger(-300f, -900f))
        val moved = bench.take().single() as ClientInput.MoveBy
        assertEquals(-1_344f, moved.dx.toFloat(), 1f)
        assertEquals(-1_760f, moved.dy.toFloat(), 1f)
    }

    /** SPEC-009 AC-8. */
    @Test
    fun `a gesture that something interrupts ends without a click`() {
        begin(TouchZone.VIDEO, 0, 500f, 200f)
        touch.cancel()
        move(TouchZone.VIDEO, 20, finger(540f, 200f))
        touch.end(TouchZone.VIDEO, 50)
        assertEquals(emptyList(), bench.take())

        drag(TouchZone.VIDEO, 1_000, 500f, 200f)
        touch.cancel()
        assertEquals(listOf(down(LEFT), up(LEFT)), bench.take())
        touch.end(TouchZone.VIDEO, 1_500)
        assertEquals(emptyList(), bench.take())
    }

    /** SPEC-009 AC-9. */
    @Test
    fun `the buttons click where the cursor is`() {
        for (button in listOf(LEFT, RIGHT)) {
            touch.clickDown(button)
            assertEquals(listOf(down(button)), bench.take())
            touch.clickUp(button)
            assertEquals(listOf(up(button)), bench.take())
        }
        touch.click(RIGHT)
        assertEquals(listOf(down(RIGHT), up(RIGHT)), bench.take())
    }

    /** SPEC-009 AC-9 and Cenário 1. */
    @ParameterizedTest
    @EnumSource
    fun `a slide drags with a button held by another finger`(zone: TouchZone) {
        touch.clickDown(LEFT)
        begin(zone, 0, 500f, 200f)
        move(zone, 20, finger(528f, 200f))
        touch.end(zone, 40)
        touch.clickUp(LEFT)
        assertEquals(listOf(down(LEFT), ClientInput.MoveBy(32, 0), up(LEFT)), bench.take())
    }

    /** SPEC-009 AC-9. */
    @ParameterizedTest
    @EnumSource
    fun `with a button held only a slide counts`(mode: ControlMode) {
        bench.controlMode = mode
        touch.modeChanged()
        touch.clickDown(LEFT)
        bench.take()
        val whole = bench.stage.geometry
        for (zone in TouchZone.entries) {
            tap(zone, 0, 500f, 200f)
            begin(zone, 1_000, 500f, 200f)
            assertEquals(null, touch.holdRemainingMs(zone, 1_010))
            touch.hold(zone, 1_360)
            move(zone, 1_400, finger(503f, 200f))
            touch.end(zone, 1_500)
            begin(zone, 2_000, 500f, 200f)
            move(zone, 2_010, finger(500f, 200f), finger(560f, 200f, id = 2))
            touch.end(zone, 2_050)
            for (second in listOf(finger(760f, 200f, id = 2), finger(560f, 400f, id = 2))) {
                begin(zone, 3_000, 500f, 200f)
                move(zone, 3_010, finger(500f, 200f), finger(560f, 200f, id = 2))
                move(zone, 3_200, finger(500f, second.y), second)
                touch.end(zone, 3_300)
            }
        }
        assertEquals(emptyList(), bench.take())
        assertEquals(whole, bench.stage.geometry)
    }

    /** SPEC-009 AC-9: also when the button goes down in the middle of the gesture. */
    @Test
    fun `a button pressed during a gesture takes away its click`() {
        begin(TouchZone.PAD, 0, 500f, 200f)
        touch.clickDown(LEFT)
        touch.hold(TouchZone.PAD, 350)
        touch.clickUp(LEFT)
        touch.end(TouchZone.PAD, 380)
        assertEquals(listOf(down(LEFT), up(LEFT)), bench.take())
    }

    /** SPEC-009 AC-9 and Cenário 7. */
    @Test
    fun `a button that leaves the screen goes up and the finger on it does nothing else`() {
        touch.clickDown(LEFT)
        touch.clickButtonsLeft()
        assertEquals(listOf(down(LEFT), up(LEFT)), bench.take())
        touch.clickUp(LEFT)
        assertEquals(emptyList(), bench.take())
    }

    /** SPEC-009 AC-9. */
    @Test
    fun `a list or a dialog lets go of the button once`() {
        touch.clickDown(LEFT)
        bench.input.releaseAll()
        touch.clickUp(LEFT)
        assertEquals(listOf(down(LEFT), ClientInput.ReleaseAll), bench.take())
    }

    /** SPEC-009 AC-9. */
    @Test
    fun `a button held by a finger that drags and by the button goes up once`() {
        drag(TouchZone.PAD, 0, 500f, 200f)
        assertTrue(bench.input.isDragging)
        assertEquals(1, bench.dragStarts)
        touch.clickDown(LEFT)
        touch.end(TouchZone.PAD, 1_000)
        assertEquals(listOf(down(LEFT)), bench.take())
        assertTrue(bench.input.isDragging)
        touch.clickUp(LEFT)
        assertEquals(listOf(up(LEFT)), bench.take())
        assertFalse(bench.input.isDragging)
    }

    /** SPEC-009 AC-10 and Cenário 2. */
    @Test
    fun `the strip turns the wheel 120 for each 15 dp`() {
        bench.stage.zoom(2f, FramePoint(960f, 540f))
        val before = bench.stage.geometry
        touch.stripBegin(0, 200f, 300f)
        for (y in 199 downTo 170) touch.stripMove(y.toFloat())
        touch.stripEnd(600)
        assertEquals(-240, bench.take().sumOf { (it as ClientInput.Wheel).delta })
        assertEquals(before, bench.stage.geometry)

        // The fraction of a step waits for the rest of the slide, out of the strip too.
        touch.stripBegin(1_000, 200f, 300f)
        touch.stripMove(222f)
        assertEquals(listOf(wheel(120)), bench.take())
        touch.stripMove(400f)
        assertEquals(12 * 120, bench.take().sumOf { (it as ClientInput.Wheel).delta })
        touch.stripEnd(1_100)
        assertEquals(emptyList(), bench.take())
    }

    /** SPEC-009 AC-10. */
    @Test
    fun `a tap on the strip turns one step to the side of the half it touched`() {
        touch.stripBegin(0, 149f, 300f)
        touch.stripMove(142f)
        touch.stripEnd(349)
        assertEquals(listOf(wheel(120)), bench.take())
        touch.stripBegin(1_000, 151f, 300f)
        touch.stripEnd(1_100)
        assertEquals(listOf(wheel(-120)), bench.take())
        touch.scrollStep(up = true)
        touch.scrollStep(up = false)
        assertEquals(listOf(wheel(120), wheel(-120)), bench.take())
    }

    /** SPEC-009 AC-10. */
    @Test
    fun `a finger that holds still on the strip or that Android takes does nothing`() {
        touch.stripBegin(0, 100f, 300f)
        touch.stripEnd(350)
        touch.stripBegin(1_000, 100f, 300f)
        touch.stripCancel()
        touch.stripMove(200f)
        touch.stripEnd(1_010)
        assertEquals(emptyList(), bench.take())
    }

    /** SPEC-009 AC-10: the strip works at the same time as the trackpad. */
    @Test
    fun `the strip and the trackpad do not wait for each other`() {
        begin(TouchZone.PAD, 0, 500f, 200f)
        touch.stripBegin(10, 200f, 300f)
        touch.stripMove(185f)
        move(TouchZone.PAD, 20, finger(518f, 200f))
        assertEquals(listOf(wheel(-120), ClientInput.MoveBy(16, 0)), bench.take())
    }

    /** SPEC-009 AC-11. */
    @Test
    fun `each shortcut presses its keys in order and lets go in the opposite one`() {
        val ctrl = KeyCodes.CTRL
        val keys = mapOf(
            Shortcut.COPY to listOf(ctrl, 'C'.code),
            Shortcut.PASTE to listOf(ctrl, 'V'.code),
            Shortcut.UNDO to listOf(ctrl, 'Z'.code),
            Shortcut.SELECT_ALL to listOf(ctrl, 'A'.code),
            Shortcut.SWITCH_WINDOW to listOf(KeyCodes.ALT, KeyCodes.TAB),
            Shortcut.TASK_VIEW to listOf(KeyCodes.WIN, KeyCodes.TAB),
            Shortcut.DESKTOP to listOf(KeyCodes.WIN, 'D'.code),
            Shortcut.START_MENU to listOf(KeyCodes.WIN),
        )
        assertEquals(Shortcut.entries.toSet(), keys.keys)
        for ((shortcut, codes) in keys) {
            bench.input.shortcut(shortcut)
            val expected = codes.map { ClientInput.Key(it, true) } + codes.reversed().map { ClientInput.Key(it, false) }
            assertEquals(expected, bench.take())
        }
    }

    /** SPEC-009 AC-23 and SPEC-004 AC-17. */
    @Test
    fun `without an image to trust a finger on it does nothing, and the rest goes on`() {
        bench.controlMode = ControlMode.DIRECT
        touch.modeChanged()
        drag(TouchZone.VIDEO, 0, 500f, 200f)
        bench.take()
        bench.canPoint = false
        touch.cancel()
        assertEquals(listOf(up(LEFT)), bench.take())
        assertFalse(begin(TouchZone.VIDEO, 1_000, 500f, 200f))

        tap(TouchZone.PAD, 2_000, 500f, 200f)
        touch.click(RIGHT)
        touch.scrollStep(up = true)
        bench.input.shortcut(Shortcut.START_MENU)
        bench.input.specialKey(KeyCodes.ESC)
        assertEquals(9, bench.take().size)

        bench.controlMode = ControlMode.TRACKPAD
        touch.modeChanged()
        tap(TouchZone.VIDEO, 3_000, 500f, 200f)
        assertEquals(listOf(down(LEFT), up(LEFT)), bench.take())
    }

    /** SPEC-004 "Gesto que começa fora da área útil": the bars beside the image do not keep the trackpad waiting. */
    @Test
    fun `a finger beside the image does nothing in Direct mode`() {
        val tall = InputBench(VideoPlace(Rect(0f, 0f, 1000f, 1000f)))
        tall.controlMode = ControlMode.DIRECT
        tall.touch.modeChanged()
        assertFalse(tall.touch.begin(TouchZone.VIDEO, 0, finger(500f, 50f)))
        assertTrue(tall.touch.begin(TouchZone.PAD, 10, finger(500f, 1_200f)))
    }

    /** SPEC-009 AC-18. */
    @Test
    fun `nothing works without a connection`() {
        bench.target = InputTarget.NOBODY
        for (zone in TouchZone.entries) assertFalse(begin(zone, 0, 500f, 200f))
        touch.click(LEFT)
        touch.scrollStep(up = true)
        touch.stripBegin(0, 100f, 300f)
        touch.stripEnd(10)
        bench.input.shortcut(Shortcut.COPY)
        bench.input.specialKey(KeyCodes.ESC)
        bench.input.tapModifier(KeyModifier.CTRL, 0)
        bench.input.longPressModifier(KeyModifier.CTRL)
        assertFalse(bench.input.imeChanged("a", -1, -1, bench.input.imeGeneration))
        assertEquals(emptyList(), bench.take())
    }

    /** SPEC-010 AC-3. */
    @Test
    fun `the speed the user chose changes how far the cursor goes`() {
        for (speed in CursorSpeed.entries) {
            bench.cursorSpeed = speed.factor
            begin(TouchZone.PAD, 0, 500f, 200f)
            move(TouchZone.PAD, 20, finger(608f, 200f))
            touch.end(TouchZone.PAD, 40)
            assertEquals(listOf<ClientInput>(ClientInput.MoveBy((160 * speed.factor).toInt(), 0)), bench.take())
        }
    }

    /** SPEC-007 AC-9: a finger takes the image back from the mouse. */
    @Test
    fun `a gesture stops the image that the mouse was moving`() {
        bench.stage.zoom(2f, FramePoint(960f, 540f))
        bench.hover(1_039f, 200f)
        assertTrue(bench.stage.movesAtEdge)
        begin(TouchZone.VIDEO, 0, 500f, 200f)
        assertFalse(bench.stage.movesAtEdge)
        touch.end(TouchZone.VIDEO, 50)
        assertFalse(bench.stage.movesAtEdge)
        bench.hover(1_038f, 200f)
        assertTrue(bench.stage.movesAtEdge)
    }
}
