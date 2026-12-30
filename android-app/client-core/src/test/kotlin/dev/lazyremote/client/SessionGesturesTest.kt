package dev.lazyremote.client

import dev.lazyremote.client.GestureAction.Click
import dev.lazyremote.client.GestureAction.MoveBy
import dev.lazyremote.client.GestureAction.MoveTo
import dev.lazyremote.client.GestureAction.Pan
import dev.lazyremote.client.GestureAction.Press
import dev.lazyremote.client.GestureAction.Release
import dev.lazyremote.client.GestureAction.Scroll
import dev.lazyremote.client.GestureAction.Zoom
import dev.lazyremote.protocol.MouseButton
import dev.lazyremote.protocol.WheelAxis
import org.junit.jupiter.api.Test
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private const val AREA_W = 1080f
private const val AREA_H = 2000f
private const val FRAME_W = 1920
private const val FRAME_H = 1080

/** Density of the phone used in the validations: 8 dp are 22 px. */
private const val DENSITY = 2.75f

/** What the enlarged image shows: the size and the pixel of the frame in the corner. */
private data class Look(val zoom: Float = 1f, val left: Float = 0f, val top: Float = 0f)

/** Plays a gesture with simulated times, the way the screen does. */
private class Touch(
    mode: ControlMode,
    look: Look = Look(),
    private val density: Float = DENSITY,
    speed: Float = 1f,
    landscape: Boolean = false,
    pinchFocus: FramePoint? = null,
) {
    private val room = if (landscape) Rect(0f, 0f, AREA_H, AREA_W) else Rect(0f, 0f, AREA_W, AREA_H)

    /** The place of the image at 100%. The rest of the room is bars. */
    val viewport = VideoGeometry(VideoPlace(room), FRAME_W, FRAME_H).image
    var geometry = seen(look)
        private set
    val actions = mutableListOf<GestureAction>()

    private val gestures = SessionGestures(mode, density) { GestureContext(geometry, speed, pinchFocus) }

    /** The user or the cursor changed what shows. */
    fun show(look: Look) {
        geometry = seen(look)
    }

    private fun seen(look: Look) = VideoGeometry(
        VideoPlace(viewport),
        FRAME_W,
        FRAME_H,
        zoom = look.zoom,
        centreX = look.left + FRAME_W / look.zoom / 2f,
        centreY = look.top + FRAME_H / look.zoom / 2f,
    )

    /** Another finger pressed a mouse button. */
    fun buttonDown() = gestures.onlySlides()

    fun down(atMs: Long, x: Float, y: Float, onlySlides: Boolean = false) =
        gestures.begin(atMs, Finger(1, x, y), onlySlides)

    fun move(atMs: Long, x: Float, y: Float) = moveAll(atMs, Finger(1, x, y))

    fun moveBoth(atMs: Long, a: Finger, b: Finger) = moveAll(atMs, a, b)

    fun moveAll(atMs: Long, vararg fingers: Finger) {
        actions += gestures.move(listOf(TouchSample(atMs, fingers.toList())))
    }

    /** Several positions of one finger that Android delivered in a single event. */
    fun moveInOneEvent(vararg samples: Pair<Long, Float>, y: Float = 900f) {
        actions += gestures.move(samples.map { (atMs, x) -> TouchSample(atMs, listOf(Finger(1, x, y))) })
    }

    /** The screen's timer: it only runs while the machine is waiting for it. */
    fun waitForHold(nowMs: Long) {
        assertEquals(0L, gestures.holdRemainingMs(nowMs), "the screen would not be waiting for the hold")
        actions += gestures.hold(nowMs)
    }

    fun holdRemainingMs(nowMs: Long): Long? = gestures.holdRemainingMs(nowMs)

    /** The host reported where the cursor is, with no finger on the image (SPEC-004 AC-6). */
    fun cursorArrives(at: FramePoint) {
        geometry = geometry.following(at)
    }

    fun up(atMs: Long) {
        actions += gestures.end(atMs)
    }

    fun cancel() {
        actions += gestures.cancel()
    }

    /** A pair of fingers 200 px apart that slides by ([dxDp], [dyDp]) in small steps. */
    fun slideTwoFingers(dxDp: Float, dyDp: Float, steps: Int = 50) {
        down(0, 400f, 1000f)
        for (step in 0..steps) {
            val dx = dxDp * density * step / steps
            val dy = dyDp * density * step / steps
            moveBoth(20L + step, Finger(1, 400f + dx, 1000f + dy), Finger(2, 600f + dx, 1000f + dy))
        }
        up(500)
    }

    fun totalMove(): Pair<Int, Int> {
        val moves = actions.filterIsInstance<MoveBy>()
        return moves.sumOf { it.dx } to moves.sumOf { it.dy }
    }

    /** Where the cursor stops, whatever the number of steps, and everything that is not movement. */
    fun outcome(): List<Any?> = listOf(
        totalMove(),
        actions.filterIsInstance<MoveTo>().lastOrNull(),
        actions.filterNot { it is MoveBy || it is MoveTo },
    )
}

/** SPEC-004: one-finger gestures in both control modes. */
class OneFingerGesturesTest {

    /** SPEC-004 AC-1, AC-2. */
    @Test
    fun `trackpad tap clicks where the cursor is as soon as the finger lifts`() {
        val touch = Touch(ControlMode.TRACKPAD)
        touch.down(0, 500f, 900f)
        touch.move(40, 505f, 903f)
        assertEquals(emptyList<GestureAction>(), touch.actions)
        touch.up(120)
        assertEquals(listOf<GestureAction>(Click(MouseButton.LEFT)), touch.actions)

        touch.down(300, 502f, 901f)
        touch.up(380)
        assertEquals(listOf<GestureAction>(Click(MouseButton.LEFT), Click(MouseButton.LEFT)), touch.actions)
    }

    /** SPEC-004 AC-1. */
    @Test
    fun `trackpad hold and slide drags with the left button`() {
        val touch = Touch(ControlMode.TRACKPAD)
        touch.down(0, 500f, 900f)
        touch.waitForHold(350)
        touch.move(400, 510f, 900f)
        touch.move(420, 510f, 880f)
        touch.up(500)
        assertEquals(listOf(Press(), MoveBy(16, 0), MoveBy(0, -32), Release), touch.actions)
    }

    /** SPEC-004, "Casos-limite": holding without moving is a press and a release, never a stuck button. */
    @Test
    fun `hold without moving presses and releases`() {
        val touch = Touch(ControlMode.TRACKPAD)
        touch.down(0, 500f, 900f)
        touch.waitForHold(350)
        touch.up(800)
        assertEquals(listOf(Press(), Release), touch.actions)
    }

    /** Cenário 5. */
    @Test
    fun `direct tap clicks on the pixel under the finger`() {
        val touch = Touch(ControlMode.DIRECT)
        touch.down(0, 540f, 1000f)
        touch.up(100)
        val click = touch.actions.single() as Click
        assertEquals(MouseButton.LEFT, click.button)
        assertEquals(960f, assertNotNull(click.at).x, 1f)
        assertEquals(540f, assertNotNull(click.at).y, 1f)
    }

    @Test
    fun `second direct tap reuses the point of the first`() {
        val touch = Touch(ControlMode.DIRECT)
        touch.down(0, 540f, 1000f)
        touch.up(100)
        touch.down(200, 550f, 1008f)
        touch.up(280)
        assertEquals(touch.actions[0], touch.actions[1])
    }

    /** SPEC-004 AC-23: an unhurried double tap, with 280 ms between the taps and a second one that lasts 200 ms. */
    @Test
    fun `direct double tap counts the interval between the taps and not their length`() {
        val touch = Touch(ControlMode.DIRECT)
        touch.down(0, 540f, 1000f)
        touch.up(100)
        touch.down(380, 550f, 1008f)
        touch.up(580)
        assertEquals(touch.actions[0], touch.actions[1])
    }

    /** SPEC-004 AC-1, AC-23: the limits are 24 dp and 300 ms. */
    @Test
    fun `direct double tap needs a second tap that is near and soon`() {
        fun samePoint(distanceDp: Float, waitMs: Long): Boolean {
            val touch = Touch(ControlMode.DIRECT)
            touch.down(0, 540f, 1000f)
            touch.up(100)
            touch.down(100 + waitMs, 540f + distanceDp * DENSITY, 1000f)
            touch.up(150 + waitMs)
            return touch.actions[0] == touch.actions[1]
        }
        assertTrue(samePoint(distanceDp = 23.9f, waitMs = 300))
        assertFalse(samePoint(distanceDp = 24.1f, waitMs = 300))
        assertFalse(samePoint(distanceDp = 5f, waitMs = 301))
    }

    /** SPEC-004 AC-23: the second tap only repeats the pixel of the first while the user leaves the image alone. */
    @Test
    fun `direct tap after a pinch or a slide of the image clicks on what is under the finger`() {
        for (pinch in listOf(false, true)) {
            val touch = Touch(ControlMode.DIRECT, look = Look(2f, 480f, 270f))
            touch.down(0, 300f, 900f)
            touch.up(40)
            touch.down(90, 440f, 1000f)
            touch.moveBoth(100, Finger(1, 440f, 1000f), Finger(2, 640f, 1000f))
            if (pinch) {
                touch.moveBoth(160, Finger(1, 390f, 1000f), Finger(2, 690f, 1000f))
                touch.show(Look(3f, 640f, 360f))
            } else {
                touch.moveBoth(160, Finger(1, 340f, 1000f), Finger(2, 540f, 1000f))
                touch.show(Look(2f, 569f, 270f))
            }
            touch.up(200)
            touch.down(240, 300f, 900f)
            touch.up(280)

            val (first, second) = touch.actions.filterIsInstance<Click>()
            assertEquals(touch.geometry.toFrame(300f, 900f), second.at)
            assertNotEquals(first, second)
        }
    }

    /** SPEC-004 AC-23: the image can follow the cursor between the two taps, and the second must not miss. */
    @Test
    fun `direct double tap clicks twice on the same pixel anywhere in the enlarged video`() {
        for (ix in 1..19) for (iy in 1..19) {
            val touch = Touch(ControlMode.DIRECT, look = Look(2f, 480f, 270f))
            val x = touch.viewport.x + touch.viewport.w * ix / 20f
            val y = touch.viewport.y + touch.viewport.h * iy / 20f
            touch.down(0, x, y)
            touch.up(80)
            touch.cursorArrives(assertNotNull((touch.actions[0] as Click).at))
            touch.down(180, x, y)
            touch.up(260)
            assertEquals(touch.actions[0], touch.actions[1], "at $x, $y")
        }
    }

    /** SPEC-004 AC-24. */
    @Test
    fun `direct hold with a finger that rolls does not move the item`() {
        val touch = Touch(ControlMode.DIRECT, look = Look(2f, 480f, 270f))
        val middle = touch.viewport.y + touch.viewport.h / 2f
        touch.down(0, 1050f, middle)
        touch.waitForHold(350)
        for (step in 1..20) touch.move(350L + step * 33L, 1050f + step % 3 * 9f, middle - step % 2 * 9f)
        touch.up(1100)
        assertEquals(listOf<GestureAction>(Release), touch.actions.drop(1))
    }

    /** SPEC-004 AC-24: past 8 dp the item is under the finger again, even if it comes back near the start. */
    @Test
    fun `direct drag follows the finger after it leaves the place of the press`() {
        val touch = Touch(ControlMode.DIRECT)
        touch.down(0, 540f, 1000f)
        touch.waitForHold(350)
        touch.move(400, 560f, 1000f)
        assertTrue(touch.actions.single() is Press)
        touch.move(420, 563f, 1000f)
        touch.move(440, 545f, 1000f)
        touch.up(500)
        val moves = touch.actions.filterIsInstance<MoveTo>().map { it.at.x }
        assertEquals(2, moves.size)
        assertEquals(960f + 23f * 1920f / 1080f, moves[0], 1f)
        assertEquals(960f + 5f * 1920f / 1080f, moves[1], 1f)
        assertEquals(Release, touch.actions.last())
    }

    /** SPEC-004 AC-18, Cenário 8. */
    @Test
    fun `direct drag released outside the video releases the button at the last valid point`() {
        val touch = Touch(ControlMode.DIRECT)
        val top = touch.viewport.y
        touch.down(0, 540f, top + 60f)
        touch.waitForHold(350)
        touch.move(400, 540f, top + 10f)
        val insideMoves = touch.actions.toList()
        touch.move(450, 540f, top - 40f)
        touch.move(480, 540f, top - 200f)
        touch.up(520)

        assertTrue(insideMoves.first() is Press)
        assertTrue(insideMoves.last() is MoveTo)
        assertEquals(insideMoves + Release, touch.actions)

        // The next slide only moves the cursor.
        touch.actions.clear()
        touch.down(900, 540f, top + 60f)
        touch.move(950, 540f, top + 160f)
        touch.up(1000)
        assertTrue(touch.actions.isNotEmpty() && touch.actions.all { it is MoveTo })
    }

    /** SPEC-004 AC-18. */
    @Test
    fun `direct tap that slips out of the video clicks at the last valid point`() {
        val touch = Touch(ControlMode.DIRECT)
        val top = touch.viewport.y
        touch.down(0, 540f, top + 5f)
        touch.move(40, 540f, top - 5f)
        touch.up(100)
        val click = touch.actions.single() as Click
        assertTrue(assertNotNull(click.at).y in 0f..20f)
    }

    /** SPEC-004 AC-18: the finger can leave the video before the hold time ends. */
    @Test
    fun `direct hold that slips out of the video presses at the last valid point`() {
        val touch = Touch(ControlMode.DIRECT)
        val top = touch.viewport.y
        touch.down(0, 540f, top + 5f)
        touch.move(100, 540f, top - 5f)
        touch.waitForHold(350)
        touch.up(600)
        val press = touch.actions.first() as Press
        assertTrue(assertNotNull(press.at).y in 0f..20f)
        assertEquals(Release, touch.actions.last())
    }

    /** SPEC-004 AC-19. */
    @Test
    fun `slow slide loses less than one pixel`() {
        val touch = Touch(ControlMode.TRACKPAD)
        touch.down(0, 100f, 900f)
        touch.move(10, 100f + 22f, 900f)
        touch.actions.clear()
        var x = 122f
        var y = 900f
        repeat(401) { step ->
            x += 0.3f
            y -= 0.2f
            touch.move(20L + step * 8L, x, y)
        }
        val (dx, dy) = touch.totalMove()
        assertTrue(abs(dx - (x - 122f) * 1.6f) < 1f, "dx = $dx")
        assertTrue(abs(dy - (y - 900f) * 1.6f) < 1f, "dy = $dy")
    }

    /** SPEC-004 AC-19. */
    @Test
    fun `moving and dragging have the same sensitivity`() {
        fun travel(dragging: Boolean): Pair<Int, Int> {
            val touch = Touch(ControlMode.TRACKPAD, speed = 2f)
            touch.down(0, 100f, 900f)
            if (dragging) touch.waitForHold(350) else touch.move(10, 122f, 900f)
            val from = if (dragging) 100f else 122f
            for (step in 1..20) touch.move(400L + step * 8L, from + step * 6.9f, 900f + step * 3.1f)
            touch.up(700)
            return touch.totalMove()
        }
        assertEquals(441 to 198, travel(dragging = false))
        assertEquals(travel(dragging = false), travel(dragging = true))
    }

    /** SPEC-004 AC-19. */
    @Test
    fun `long jump is split into valid events without losing movement`() {
        val touch = Touch(ControlMode.TRACKPAD, speed = 3f)
        touch.down(0, 0f, 0f)
        touch.move(16, 1000f, -500f)
        val moves = touch.actions.filterIsInstance<MoveBy>()
        assertTrue(moves.size > 1 && moves.all { abs(it.dx) <= 2048 && abs(it.dy) <= 2048 })
        // 1118 px of finger travel, minus the 22 px that tell the slide from a tap.
        val part = 1f - 22f / hypot(1000f, 500f)
        val (dx, dy) = touch.totalMove()
        assertEquals(1000f * part * 4.8f, dx.toFloat(), 1f)
        assertEquals(-500f * part * 4.8f, dy.toFloat(), 1f)
    }

    /** SPEC-004 AC-19: how Android splits the slide into events does not change where the cursor stops. */
    @Test
    fun `distance that starts a slide does not move the cursor`() {
        fun travel(steps: Int): Pair<Int, Int> {
            val touch = Touch(ControlMode.TRACKPAD)
            touch.down(0, 100f, 900f)
            for (step in 1..steps) touch.move(step * 200L / steps, 100f + 222f * step / steps, 900f)
            return touch.totalMove()
        }
        for (steps in listOf(1, 2, 5, 37, 200)) {
            val (dx, dy) = travel(steps)
            assertEquals(320f, dx.toFloat(), 1f, "in $steps events")
            assertEquals(0, dy)
        }
    }

    /** SPEC-004 AC-20. */
    @Test
    fun `movement at the end of the hold time does not cancel the drag`() {
        val touch = Touch(ControlMode.TRACKPAD)
        touch.down(0, 500f, 900f)
        touch.move(349, 503f, 901f)
        touch.waitForHold(352)
        assertEquals(listOf<GestureAction>(Press()), touch.actions)
    }

    /** SPEC-004 AC-20: a still finger also trembles, and its events can arrive before the timer. */
    @Test
    fun `finger that is still after the hold time starts the drag without the timer`() {
        val touch = Touch(ControlMode.TRACKPAD)
        touch.down(0, 500f, 900f)
        touch.move(360, 510f, 900f)
        touch.move(380, 550f, 900f)
        touch.up(400)
        assertEquals(listOf(Press(), MoveBy(64, 0), Release), touch.actions)
    }

    /** SPEC-004 AC-25: the app was busy and got the whole slide in one late event, without the way there. */
    @Test
    fun `slide that arrives after the hold time never presses the button`() {
        for (mode in ControlMode.entries) {
            val touch = Touch(mode)
            touch.down(0, 500f, 900f)
            touch.move(400, 900f, 900f)
            touch.up(420)
            assertTrue(touch.actions.isNotEmpty() && touch.actions.all { it is MoveBy || it is MoveTo }, "$mode")
        }
    }

    /** SPEC-004 AC-25: the way there tells that the finger left before the hold time. */
    @Test
    fun `positions grouped in one event are read in order`() {
        val slide = Touch(ControlMode.TRACKPAD)
        slide.down(0, 500f, 900f)
        slide.moveInOneEvent(60L to 540f, 200L to 520f, 400L to 505f)
        slide.up(420)
        assertTrue(slide.actions.none { it is Press || it is Click }, "${slide.actions}")

        val drag = Touch(ControlMode.TRACKPAD)
        drag.down(0, 500f, 900f)
        drag.moveInOneEvent(100L to 503f, 355L to 505f, 380L to 545f)
        // Once the gesture is known, the newest position is enough: one event, one message.
        drag.moveInOneEvent(390L to 550f, 400L to 560f, 410L to 570f)
        drag.up(420)
        assertEquals(listOf(Press(), MoveBy(64, 0), MoveBy(40, 0), Release), drag.actions)
    }

    /** SPEC-004 AC-25: the timer of a busy app can run before the events that were already waiting. */
    @Test
    fun `late timer waits for the queue before pressing`() {
        val slide = Touch(ControlMode.TRACKPAD)
        slide.down(0, 500f, 900f)
        slide.waitForHold(500)
        assertEquals(emptyList<GestureAction>(), slide.actions)
        assertTrue(assertNotNull(slide.holdRemainingMs(500)) in 16L..50L)
        slide.move(330, 700f, 900f)
        slide.up(480)
        assertTrue(slide.actions.isNotEmpty() && slide.actions.all { it is MoveBy })

        val tap = Touch(ControlMode.TRACKPAD)
        tap.down(0, 500f, 900f)
        tap.waitForHold(500)
        tap.up(120)
        assertEquals(listOf<GestureAction>(Click(MouseButton.LEFT)), tap.actions)

        // The wait happens once, even if the app is still busy at the end of it.
        for (extraMs in listOf(0L, 200L)) {
            val still = Touch(ControlMode.TRACKPAD)
            still.down(0, 500f, 900f)
            still.waitForHold(500)
            still.waitForHold(500 + assertNotNull(still.holdRemainingMs(500)) + extraMs)
            assertEquals(listOf<GestureAction>(Press()), still.actions)
        }
    }

    /** SPEC-004 AC-21. */
    @Test
    fun `trackpad works from the neutral bars`() {
        val touch = Touch(ControlMode.TRACKPAD)
        touch.down(0, 500f, 50f)
        touch.up(80)
        touch.down(400, 500f, 50f)
        touch.move(420, 622f, 50f)
        touch.up(450)
        assertEquals(listOf(Click(MouseButton.LEFT), MoveBy(160, 0)), touch.actions)
    }

    /** SPEC-004 AC-4, AC-21. */
    @Test
    fun `direct mode ignores a gesture that starts in the neutral bars`() {
        val touch = Touch(ControlMode.DIRECT)
        touch.down(0, 540f, 50f)
        touch.move(50, 540f, 1000f)
        touch.moveBoth(80, Finger(1, 500f, 1000f), Finger(2, 600f, 1000f))
        touch.moveBoth(120, Finger(1, 300f, 1000f), Finger(2, 800f, 1000f))
        touch.up(200)
        touch.down(400, 540f, 50f)
        touch.up(450)
        assertEquals(emptyList<GestureAction>(), touch.actions)
    }

    /** SPEC-004 AC-9 and "Casos-limite": the system can take the finger, as in the Back gesture. */
    @Test
    fun `touch taken by the system does not click and frees the button`() {
        val tap = Touch(ControlMode.TRACKPAD)
        tap.down(0, 5f, 900f)
        tap.cancel()
        assertEquals(emptyList<GestureAction>(), tap.actions)

        val drag = Touch(ControlMode.TRACKPAD)
        drag.down(0, 500f, 900f)
        drag.waitForHold(350)
        drag.cancel()
        drag.cancel()
        assertEquals(listOf(Press(), Release), drag.actions)
    }
}

/** SPEC-004: two-finger gestures in both control modes. */
class TwoFingerActionsTest {

    /** SPEC-004 AC-1. */
    @Test
    fun `trackpad tap with two fingers is a right click where the cursor is`() {
        val touch = Touch(ControlMode.TRACKPAD)
        touch.down(0, 400f, 1000f)
        touch.moveBoth(20, Finger(1, 400f, 1000f), Finger(2, 600f, 1000f))
        touch.up(150)
        assertEquals(listOf<GestureAction>(Click(MouseButton.RIGHT)), touch.actions)
    }

    @Test
    fun `direct tap with two fingers is a right click at the midpoint`() {
        val touch = Touch(ControlMode.DIRECT)
        touch.down(0, 440f, 1000f)
        touch.moveBoth(20, Finger(1, 440f, 1000f), Finger(2, 640f, 1000f))
        touch.up(150)
        val click = touch.actions.single() as Click
        assertEquals(MouseButton.RIGHT, click.button)
        assertEquals(960f, assertNotNull(click.at).x, 1f)
    }

    /** SPEC-004 AC-1, AC-14: 12 dp for a pinch, 10 dp for a slide and 300 ms for a right click, in any density. */
    @Test
    fun `two fingers tap, pinch or slide by the limits of the specification`() {
        for (density in listOf(1f, DENSITY, 4f)) {
            fun play(spreadDp: Float = 0f, slideDp: Float = 0f, upAtMs: Long = 150): GestureAction? {
                val touch = Touch(ControlMode.TRACKPAD, look = Look(2f, 480f, 270f), density = density)
                touch.down(0, 300f, 1000f)
                touch.moveBoth(20, Finger(1, 300f, 1000f), Finger(2, 700f, 1000f))
                val y = 1000f + slideDp * density
                val apart = spreadDp * density / 2
                touch.moveBoth(130, Finger(1, 300f - apart, y), Finger(2, 700f + apart, y))
                touch.up(upAtMs)
                return touch.actions.singleOrNull()
            }
            val rightClick = Click(MouseButton.RIGHT)
            assertEquals(rightClick, play(spreadDp = 11.9f))
            assertTrue(play(spreadDp = 12.1f) is Zoom)
            assertEquals(rightClick, play(slideDp = 9.9f))
            assertTrue(play(slideDp = 10.1f) is Pan)
            assertEquals(rightClick, play(upAtMs = 300))
            assertEquals(null, play(upAtMs = 301))
        }
    }

    /** SPEC-004 AC-22, in screens of several densities. */
    @Test
    fun `scroll follows the fingers with one step for each 15 dp`() {
        for (density in listOf(1f, 1.5f, DENSITY, 4f)) {
            fun scroll(dxDp: Float, dyDp: Float): List<GestureAction> {
                val touch = Touch(ControlMode.TRACKPAD, density = density)
                touch.slideTwoFingers(dxDp, dyDp)
                return touch.actions
            }

            fun steps(axis: WheelAxis, delta: Short) = List<GestureAction>(4) { Scroll(axis, delta) }
            assertEquals(steps(WheelAxis.VERTICAL, -120), scroll(0f, -62f), "up at $density")
            assertEquals(steps(WheelAxis.VERTICAL, 120), scroll(0f, 62f), "down at $density")
            assertEquals(steps(WheelAxis.HORIZONTAL, 120), scroll(-62f, 0f), "left at $density")
            assertEquals(steps(WheelAxis.HORIZONTAL, -120), scroll(62f, 0f), "right at $density")
        }
    }

    /** SPEC-004 AC-22: 14 dp are less than a step, and what is left of one scroll is not for the next. */
    @Test
    fun `each scroll starts from zero`() {
        val touch = Touch(ControlMode.TRACKPAD)
        repeat(3) { touch.slideTwoFingers(dxDp = 0f, dyDp = 14f) }
        assertEquals(emptyList<GestureAction>(), touch.actions)
    }

    /** SPEC-004 AC-22: fingers never move in a perfectly straight line. */
    @Test
    fun `sideways noise does not lose vertical scroll`() {
        val touch = Touch(ControlMode.TRACKPAD, density = 1f)
        touch.down(0, 400f, 1000f)
        var y = 1000f
        for (step in 0..60) {
            // One step in three goes only sideways; the others go up 1.5 dp.
            val x = 400f + step % 3
            if (step % 3 != 0) y -= 1.5f
            touch.moveBoth(20L + step, Finger(1, x, y), Finger(2, x + 200f, y))
        }
        val scrolls = touch.actions.filterIsInstance<Scroll>()
        assertEquals(List(4) { Scroll(WheelAxis.VERTICAL, -120) }, scrolls)
        assertEquals<List<GestureAction>>(scrolls, touch.actions)
    }

    /** SPEC-004 AC-14, Cenário 7. */
    @Test
    fun `with zoom two fingers move the image in both modes and send nothing`() {
        for (mode in ControlMode.entries) {
            val touch = Touch(mode, look = Look(2f, 480f, 270f))
            touch.slideTwoFingers(dxDp = -40f, dyDp = 0f)
            val pans = touch.actions.map { it as Pan }
            // 110 px of finger travel, 1080 px of video for half of the 1920 px frame.
            assertEquals(110f * 960f / 1080f, pans.sumOf { it.dx.toDouble() }.toFloat(), 0.5f)
            assertEquals(0f, pans.sumOf { it.dy.toDouble() }.toFloat(), 0.01f)
        }
    }

    /** SPEC-004 AC-14. */
    @Test
    fun `direct slide with two fingers does nothing at 100 percent`() {
        val touch = Touch(ControlMode.DIRECT)
        touch.slideTwoFingers(dxDp = 0f, dyDp = -80f)
        assertEquals(emptyList<GestureAction>(), touch.actions)
    }

    /** SPEC-004 AC-5, AC-14; SPEC-003 AC-21, AC-22. */
    @Test
    fun `pinch only changes the zoom, even with the focus on the bars`() {
        for (mode in ControlMode.entries) {
            val touch = Touch(mode)
            val top = touch.viewport.y
            touch.down(0, 500f, top + 20f)
            touch.moveBoth(20, Finger(1, 500f, top + 20f), Finger(2, 600f, top - 40f))
            touch.moveBoth(60, Finger(1, 450f, top + 20f), Finger(2, 650f, top - 80f))
            touch.up(200)
            assertTrue(touch.actions.isNotEmpty())
            for (action in touch.actions) {
                val zoom = action as Zoom
                assertTrue(zoom.factor > 1f)
                assertEquals(0f, zoom.focus.y, 0.5f)
            }
        }
    }

    /** SPEC-004, "Foco da pinça": with the phone in landscape the bars are at the sides. */
    @Test
    fun `pinch with the focus on a side bar uses the edge of the video`() {
        for ((x, edge) in listOf(20f to 0f, 1980f to FRAME_W.toFloat())) {
            val touch = Touch(ControlMode.TRACKPAD, landscape = true)
            assertEquals(40f, touch.viewport.x)
            touch.down(0, x, 500f)
            touch.moveBoth(20, Finger(1, x, 500f), Finger(2, x, 600f))
            touch.moveBoth(60, Finger(1, x, 450f), Finger(2, x, 650f))
            touch.up(200)
            val zoom = touch.actions.single() as Zoom
            assertEquals(edge, zoom.focus.x, 0.5f)
            assertEquals(550f, zoom.focus.y, 0.5f)
        }
    }

    /** SPEC-004 AC-15, enlarged or not. */
    @Test
    fun `only the finger that pressed the button drags`() {
        for (look in listOf(Look(), Look(2f, 480f, 270f))) for (mode in ControlMode.entries) {
            val touch = Touch(mode, look)
            touch.down(0, 400f, 1000f)
            touch.waitForHold(350)
            // The second finger pinches, slides and leaves, with the first one still.
            touch.moveBoth(400, Finger(1, 400f, 1000f), Finger(2, 600f, 1000f))
            touch.moveBoth(440, Finger(1, 400f, 1000f), Finger(2, 900f, 1000f))
            touch.moveBoth(480, Finger(1, 400f, 1000f), Finger(2, 900f, 1200f))
            touch.move(500, 400f, 1000f)
            assertTrue(touch.actions.single() is Press, "$mode: ${touch.actions}")

            touch.move(520, 500f, 1000f)
            assertTrue(touch.actions.last() is MoveBy || touch.actions.last() is MoveTo)
            touch.up(560)
            assertEquals(Release, touch.actions.last())
        }
    }

    /** SPEC-004 AC-15: nothing stays pressed under a finger that only rests on the screen. */
    @Test
    fun `lifting the finger that drags releases the button at once`() {
        for (mode in ControlMode.entries) {
            val touch = Touch(mode)
            touch.down(0, 400f, 1000f)
            touch.waitForHold(350)
            touch.moveBoth(400, Finger(1, 400f, 1000f), Finger(2, 800f, 1050f))
            touch.moveAll(600, Finger(2, 800f, 1050f))
            assertEquals(Release, touch.actions.last())

            val released = touch.actions.toList()
            touch.moveAll(5_000, Finger(2, 600f, 1050f))
            touch.moveBoth(5_100, Finger(2, 600f, 1050f), Finger(3, 700f, 1000f))
            touch.up(5_200)
            assertEquals(released, touch.actions)
        }
    }

    /** SPEC-004, "Fora": three or more fingers mean nothing, whatever the order they leave in. */
    @Test
    fun `third finger cancels the gesture`() {
        val a = Finger(1, 300f, 1000f)
        val b = Finger(2, 500f, 1000f)
        val c = Finger(3, 700f, 1000f)
        for (mode in ControlMode.entries) {
            val touch = Touch(mode)
            touch.down(0, a.x, a.y)
            touch.moveAll(20, a, b)
            touch.moveAll(40, a, b, c)
            touch.moveAll(100, b, c)
            touch.moveAll(110, c)
            touch.up(120)
            assertEquals(emptyList<GestureAction>(), touch.actions)
        }
    }

    /** SPEC-004 AC-14: the fingers can bounce at the end of a quick pinch. */
    @Test
    fun `pinch does not end in a right click when a finger comes back`() {
        val touch = Touch(ControlMode.TRACKPAD)
        touch.down(0, 400f, 1000f)
        touch.moveBoth(20, Finger(1, 400f, 1000f), Finger(2, 600f, 1000f))
        touch.moveBoth(60, Finger(1, 300f, 1000f), Finger(2, 700f, 1000f))
        touch.move(100, 300f, 1000f)
        touch.moveBoth(140, Finger(1, 300f, 1000f), Finger(3, 650f, 1000f))
        touch.up(200)
        assertTrue(touch.actions.single() is Zoom)
    }

    /** SPEC-004 AC-14. */
    @Test
    fun `second finger at the end of a quick slide is not a right click`() {
        val touch = Touch(ControlMode.TRACKPAD)
        touch.down(0, 400f, 1000f)
        touch.move(40, 462f, 1000f)
        touch.moveBoth(80, Finger(1, 462f, 1000f), Finger(2, 662f, 1000f))
        touch.up(160)
        assertEquals(listOf<GestureAction>(MoveBy(64, 0)), touch.actions)
    }

    /** SPEC-004 AC-29: the other finger lands before the slide is 8 dp long, and leaves in the middle of it. */
    @Test
    fun `finger that brushes the start of a slide does not turn it into a right click`() {
        val brushes = listOf(20L to 280L, 40L to 280L, 90L to 280L, 20L to 1100L, 90L to 1100L)
        for (mode in ControlMode.entries) for ((brushMs, lastsMs) in brushes) {
            val touch = Touch(mode)
            val x = 300f
            fun y(atMs: Long) = 1200f - 196f * DENSITY * atMs / lastsMs
            val landsAt = 5L * lastsMs / 280L
            touch.down(0, x, y(0))
            touch.moveBoth(landsAt, Finger(1, x, y(landsAt)), Finger(2, x + 300f, 1150f))
            for (atMs in landsAt + 5..<landsAt + brushMs step 5) {
                touch.moveBoth(atMs, Finger(1, x, y(atMs)), Finger(2, x + 300f, 1150f))
            }
            for (atMs in landsAt + brushMs..lastsMs step 10) touch.move(atMs, x, y(atMs))
            touch.move(lastsMs, x, y(lastsMs))
            touch.up(lastsMs)

            val label = "$mode, brush of $brushMs ms in $lastsMs ms: ${touch.actions}"
            assertTrue(touch.actions.isNotEmpty() && touch.actions.all { it is MoveBy || it is MoveTo }, label)
            if (mode == ControlMode.TRACKPAD) {
                // Only the 8 dp that tell a slide are missing, as without the other finger.
                assertEquals(196f - 8f, -touch.totalMove().second / 1.6f / DENSITY, 0.5f, label)
            }
        }
    }

    /** SPEC-004 AC-29: the cursor stops at the same place, even when the slide ends during the brush. */
    @Test
    fun `finger that brushes the middle of a slide does not change where the cursor stops`() {
        fun slide(mode: ControlMode, brush: IntRange, at: ScreenPoint): List<Any?> {
            val touch = Touch(mode)
            touch.down(0, 300f, 1200f)
            for (step in 1..30) {
                val finger = Finger(1, 300f, 1200f - 15f * step)
                val other = Finger(2, at.x, at.y + 2f * (step - brush.first))
                if (step in brush) touch.moveBoth(step * 10L, finger, other) else touch.moveAll(step * 10L, finger)
            }
            touch.up(310)
            return touch.outcome()
        }
        // Beside the slide, ahead of it and behind it.
        for (at in listOf(ScreenPoint(700f, 1000f), ScreenPoint(300f, 700f), ScreenPoint(300f, 1350f))) {
            for (mode in ControlMode.entries) for (from in 5..29) for (lasts in 1..10) {
                val brush = from..<minOf(from + lasts, 31)
                val label = "$mode, other finger at $at in ${brush.first * 10}..${brush.last * 10} ms"
                assertEquals(slide(mode, IntRange.EMPTY, at), slide(mode, brush, at), label)
            }
        }
    }

    /** SPEC-004 AC-29: the 100 ms count for each finger that brushes, not for all of them together. */
    @Test
    fun `two brushes in the same slide are still only brushes`() {
        fun slide(mode: ControlMode, vararg brushes: IntRange): List<Any?> {
            val touch = Touch(mode)
            touch.down(0, 300f, 1200f)
            for (step in 1..30) {
                val finger = Finger(1, 300f, 1200f - 15f * step)
                val which = brushes.indexOfFirst { step in it }
                if (which < 0) {
                    touch.moveAll(step * 10L, finger)
                } else {
                    touch.moveBoth(step * 10L, finger, Finger(2L + which, 700f, 1000f))
                }
            }
            touch.up(310)
            return touch.outcome()
        }
        for (mode in ControlMode.entries) {
            // One right after the other, and with the finger that slides alone in between.
            assertEquals(slide(mode), slide(mode, 5..11, 12..18), "$mode")
            assertEquals(slide(mode), slide(mode, 5..11, 15..21), "$mode")
        }
    }

    /** SPEC-004 AC-29: a quick adjustment of the cursor with a palm that lands before it is a slide and leaves last. */
    @Test
    fun `short slide beside a finger that rests moves the cursor and never clicks`() {
        fun slide(mode: ControlMode, dp: Int, palm: ScreenPoint?, palmLeavesAt: Long): List<Any?> {
            val touch = Touch(mode)
            touch.down(0, 300f, 1000f)
            for (atMs in 10L..80L step 10) {
                val finger = Finger(1, 300f, 1000f - (dp + 0.1f) * DENSITY * atMs / 80)
                if (palm != null && atMs >= 20) {
                    touch.moveBoth(atMs, finger, Finger(2, palm.x, palm.y))
                } else {
                    touch.moveAll(atMs, finger)
                }
            }
            if (palm != null && palmLeavesAt > 90) touch.moveAll(90, Finger(2, palm.x, palm.y))
            touch.up(palmLeavesAt)
            return touch.outcome()
        }
        for (mode in ControlMode.entries) for (dp in 8..40) {
            val alone = slide(mode, dp, palm = null, palmLeavesAt = 90)
            for (palm in listOf(ScreenPoint(700f, 1000f), ScreenPoint(300f, 700f), ScreenPoint(300f, 1300f))) {
                for (palmLeavesAt in listOf(90L, 110L, 290L)) {
                    val label = "$mode, $dp dp, palm at $palm until $palmLeavesAt ms"
                    assertEquals(alone, slide(mode, dp, palm, palmLeavesAt), label)
                }
            }
        }
    }

    /** SPEC-004 AC-29: several small adjustments with a palm that stays. A finger that comes back is another finger. */
    @Test
    fun `each quick slide beside a palm that stays moves the cursor`() {
        for (mode in ControlMode.entries) for (palmFirst in listOf(false, true)) {
            val touch = Touch(mode)
            val palm = Finger(if (palmFirst) 1 else 2, 800f, 1200f)
            if (palmFirst) touch.down(0, palm.x, palm.y) else touch.down(0, 300f, 1000f)
            for ((turn, id) in listOf(if (palmFirst) 2L else 1L, 3L, 4L).withIndex()) {
                touch.actions.clear()
                val landsAt = 10L + turn * 100
                for (step in 0..6) {
                    touch.moveBoth(landsAt + step * 10, Finger(id, 300f, 1000f - 3f * DENSITY * step), palm)
                }
                touch.moveAll(landsAt + 70, palm)
                val label = "$mode, palm first: $palmFirst, slide ${turn + 1}"
                if (mode == ControlMode.TRACKPAD) {
                    // Of the 18 dp, 8 tell that the finger slides.
                    assertEquals(-10f * DENSITY * 1.6f, touch.totalMove().second.toFloat(), 1f, label)
                } else {
                    val y = 1000f - 18f * DENSITY
                    val under = touch.geometry.toFrame(300f, y)
                    assertEquals(under, (touch.actions.lastOrNull() as? MoveTo)?.at, label)
                }
                assertTrue(touch.actions.all { it is MoveBy || it is MoveTo }, "$label: ${touch.actions}")
            }
            touch.actions.clear()
            touch.up(320)
            assertEquals(emptyList<GestureAction>(), touch.actions, "$mode, palm first: $palmFirst")
        }
    }

    /** SPEC-004 AC-14, AC-29: a finger that went and came back beside one that holds still slid, and did not tap. */
    @Test
    fun `finger that slides a little and comes back ends like the same slide alone`() {
        val start = Finger(1, 440f, 1000f)
        val away = start.copy(y = start.y - 12f * DENSITY)
        val back = Finger(1, 443f, 1002f)
        val still = Finger(2, 640f, 1000f)
        for (mode in ControlMode.entries) {
            val alone = Touch(mode)
            alone.down(0, start.x, start.y)
            for ((atMs, finger) in listOf(50L to away, 80L to back)) alone.moveAll(atMs, finger)
            alone.up(120)
            // It comes back with the other finger still there or already alone, and leaves before or after it.
            for ((backAt, last) in listOf(80L to back, 80L to still, 90L to back)) {
                val touch = Touch(mode)
                touch.down(0, start.x, start.y)
                touch.moveBoth(20, start, still)
                touch.moveBoth(50, away, still)
                if (backAt == 80L) touch.moveBoth(80, back, still)
                touch.moveAll(90, last)
                touch.up(120)
                assertEquals(alone.outcome(), touch.outcome(), "$mode, back at $backAt, last ${last.id}")
            }
        }
    }

    /** SPEC-004 AC-29: a slide to the taskbar goes past the bottom of the video, and the way there still counts. */
    @Test
    fun `direct slide that leaves the video beside another finger stops where it would stop alone`() {
        // 15 px every 10 ms: the finger leaves the video at 210 ms and, in the second case, is back at 260 ms.
        fun slide(comesBack: Boolean, brush: IntRange, brushLeavesLast: Boolean): List<Any?> {
            val touch = Touch(ControlMode.DIRECT)
            val bottom = touch.viewport.y + touch.viewport.h
            val other = Finger(2, 800f, 1000f)
            touch.down(0, 300f, bottom - 302f)
            for (step in 1..30) {
                val finger = Finger(1, 300f, bottom - 302f + 15f * if (comesBack && step > 23) 46 - step else step)
                if (step in brush) touch.moveBoth(step * 10L, finger, other) else touch.moveAll(step * 10L, finger)
            }
            if (brushLeavesLast && brush.last >= 30) touch.moveAll(305, other)
            touch.up(310)
            return touch.outcome()
        }
        for (comesBack in listOf(false, true)) {
            val alone = slide(comesBack, IntRange.EMPTY, brushLeavesLast = false)
            for (from in 1..30) for (lasts in 1..10) for (leavesLast in listOf(false, true)) {
                val brush = from..<minOf(from + lasts, 31)
                val label = "other finger in ${brush.first * 10}..${brush.last * 10} ms, comes back: $comesBack"
                assertEquals(alone, slide(comesBack, brush, leavesLast), label)
            }
        }
    }

    /** SPEC-004 AC-29: any slide, straight or not, with other fingers that brush the screen for less than 100 ms. */
    @Test
    fun `slide with brushes ends like the same slide alone`() {
        val random = Random(29)
        repeat(20_000) { turn ->
            val mode = ControlMode.entries[turn % 2]
            // Up to 340 ms, before a still finger would drag. In Direct mode it often leaves the video and comes back.
            val times = generateSequence(0L) { it + random.nextLong(4, 18) }.takeWhile { it < 340 }.toList()
            val path = mutableListOf(Finger(1, random.nextInt(100, 980).toFloat(), random.nextInt(700, 1300).toFloat()))
            var speedX = random.nextInt(-20, 21)
            var speedY = random.nextInt(-20, 21)
            while (path.size < times.size) {
                speedX += random.nextInt(-6, 7)
                speedY += random.nextInt(-6, 7)
                path += path.last().run { copy(x = x + speedX, y = y + speedY) }
            }
            if (path.none { hypot(it.x - path[0].x, it.y - path[0].y) >= 8.1f * DENSITY }) return@repeat
            val brushes = mutableMapOf<Int, Finger>()
            var next = random.nextInt(1, 12)
            while (next < times.size) {
                val landsAt = times[next]
                val other = Finger(2L + next, random.nextInt(0, 1080).toFloat(), random.nextInt(0, 2000).toFloat())
                val lasts = random.nextLong(1, 100)
                while (next < times.size && times[next] - landsAt < lasts) brushes[next++] = other
                next += random.nextInt(0, 8)
            }
            fun play(others: Map<Int, Finger>): Touch {
                val touch = Touch(mode)
                touch.down(0, path[0].x, path[0].y)
                for (i in 1..<times.size) touch.moveAll(times[i], *listOfNotNull(path[i], others[i]).toTypedArray())
                // The finger that brushes may be the last one to leave.
                others[times.lastIndex]?.let { if (turn % 3 == 0) touch.moveAll(345, it) }
                touch.up(350)
                return touch
            }
            val alone = play(emptyMap())
            val brushed = play(brushes)
            val label = "turn $turn, $mode, $path at $times with $brushes"
            assertEquals(alone.outcome().drop(1), brushed.outcome().drop(1), label)
            val (dx, dy) = alone.totalMove()
            val (brushedDx, brushedDy) = brushed.totalMove()
            // The fractions of a pixel are added in another order.
            assertTrue(abs(dx - brushedDx) <= 1 && abs(dy - brushedDy) <= 1, label)
        }
    }

    /** SPEC-004 AC-29: who takes the cursor to a list and adds a finger to scroll it stays on the list. */
    @Test
    fun `second finger that starts a scroll does not let the cursor go`() {
        for (look in listOf(Look(), Look(2f, 480f, 270f))) {
            val touch = Touch(ControlMode.TRACKPAD, look)
            touch.down(0, 400f, 1500f)
            for (step in 1..10) touch.move(step * 10L, 400f, 1500f - 6f * step)
            touch.moveBoth(110, Finger(1, 400f, 1410f), Finger(2, 600f, 1410f))
            assertEquals(-(90f - 22f) * 1.6f, touch.totalMove().second.toFloat(), 1f, "where the finger took it")
            touch.actions.clear()
            // 90 dp upwards with both fingers, in 300 ms.
            for (step in 1..30) {
                val y = 90f * DENSITY * step / 30
                touch.moveBoth(110L + step * 10, Finger(1, 400f, 1410f - y), Finger(2, 600f, 1410f - y))
            }
            touch.up(420)
            assertTrue(touch.actions.all { it is Scroll || it is Pan }, "${touch.actions}")
            if (look.zoom == 1f) {
                assertEquals(-6 * 120, touch.actions.sumOf { (it as Scroll).delta.toInt() })
            } else {
                // The frame is 1080 px wide on the phone at 100%, and twice that here.
                val moved = touch.actions.sumOf { (it as Pan).dy.toDouble() } * 1080 / FRAME_W * 2
                assertEquals(90.0 * DENSITY, moved, 0.5)
            }
        }
    }

    /** SPEC-004 AC-29: past 100 ms with a finger that rests, the image follows what both did, and the cursor stays. */
    @Test
    fun `movement made while waiting for the second finger counts once`() {
        val touch = Touch(ControlMode.TRACKPAD, look = Look(2f, 480f, 270f))
        touch.down(0, 300f, 1500f)
        for (step in 1..5) touch.move(step * 10L, 300f, 1500f - 20f * step)
        touch.actions.clear()
        for (step in 0..20) {
            touch.moveBoth(60L + step * 10, Finger(1, 300f, 1400f - 20f * step), Finger(2, 700f, 1400f))
            if (step < 10) assertEquals(emptyList<GestureAction>(), touch.actions, "$step")
        }
        touch.up(270)
        assertTrue(touch.actions.isNotEmpty() && touch.actions.all { it is Pan }, "${touch.actions}")
        // One of the two fingers moved 400 px: half of that for the point between them.
        assertEquals(200.0, touch.actions.sumOf { (it as Pan).dy.toDouble() } * 1080 / FRAME_W * 2, 0.5)
    }

    /** SPEC-004 AC-29: a palm that is still there when the finger that slides leaves. */
    @Test
    fun `cursor does not go to a finger that only rests on the screen`() {
        for (mode in ControlMode.entries) {
            val touch = Touch(mode)
            touch.down(0, 300f, 900f)
            touch.move(20, 400f, 900f)
            touch.moveBoth(40, Finger(1, 400f, 900f), Finger(2, 900f, 1100f))
            touch.actions.clear()
            touch.moveAll(60, Finger(2, 900f, 1100f))
            touch.moveAll(80, Finger(2, 900f + 7f * DENSITY, 1100f))
            touch.up(100)
            assertEquals(emptyList<GestureAction>(), touch.actions, "$mode")
        }
    }

    /** SPEC-004 AC-29. */
    @Test
    fun `two fingers that move together act at once`() {
        val touch = Touch(ControlMode.TRACKPAD, look = Look(2f, 480f, 270f))
        touch.down(0, 400f, 1000f)
        touch.moveBoth(20, Finger(1, 400f, 1000f), Finger(2, 600f, 1000f))
        touch.moveBoth(30, Finger(1, 400f, 970f), Finger(2, 600f, 970f))
        assertTrue(touch.actions.single() is Pan, "${touch.actions}")
    }

    /** SPEC-004 AC-29: a thumb that holds still while the other finger opens the pinch. */
    @Test
    fun `pinch with a still finger waits 100 ms and loses nothing`() {
        val touch = Touch(ControlMode.TRACKPAD)
        touch.down(0, 400f, 1000f)
        touch.moveBoth(20, Finger(1, 400f, 1000f), Finger(2, 600f, 1000f))
        touch.moveBoth(119, Finger(1, 400f, 1000f), Finger(2, 700f, 1000f))
        assertEquals(emptyList<GestureAction>(), touch.actions)
        touch.moveBoth(120, Finger(1, 400f, 1000f), Finger(2, 800f, 1000f))
        assertEquals(2f, (touch.actions.single() as Zoom).factor, 0.001f)
    }

    /** SPEC-004 AC-1, AC-29: the limits of a tap count for the whole gesture. */
    @Test
    fun `two fingers of which one moves and comes back are not a right click`() {
        val touch = Touch(ControlMode.TRACKPAD)
        touch.down(0, 400f, 1000f)
        touch.moveBoth(10, Finger(1, 400f, 1000f), Finger(2, 600f, 1000f))
        touch.moveBoth(40, Finger(1, 400f, 900f), Finger(2, 600f, 1000f))
        touch.moveBoth(70, Finger(1, 400f, 1000f), Finger(2, 600f, 1000f))
        touch.up(90)
        assertTrue(touch.actions.all { it is MoveBy }, "${touch.actions}")
    }

    /** SPEC-004 AC-29: the finger that stays is not always the one that came first. */
    @Test
    fun `slide goes on with the finger that stays`() {
        for (sliding in listOf(false, true)) for (rests in listOf(false, true)) {
            fun play(mode: ControlMode): Touch {
                val touch = Touch(mode)
                touch.down(0, 300f, 1200f)
                if (sliding) touch.move(20, 300f, 1100f)
                touch.moveBoth(40, Finger(1, 300f, 1100f), Finger(2, 700f, 1100f))
                if (rests) touch.moveAll(60, Finger(2, 700f, 1100f))
                touch.moveAll(80, Finger(2, 700f, 1000f))
                return touch
            }
            // In Direct mode the cursor is under the finger that stays as soon as it slides, and not under the other.
            val direct = play(ControlMode.DIRECT)
            val under = direct.geometry.toFrame(700f, 1000f)
            assertEquals(under, (direct.actions.last() as MoveTo).at)

            val touch = play(ControlMode.TRACKPAD)
            touch.moveAll(100, Finger(2, 700f, 900f))
            touch.up(120)
            assertEquals(0, touch.totalMove().first, "the cursor must not jump to the finger that stayed")
            // 100 px of one finger and 200 px of the other, except the 22 px that tell each one is sliding.
            assertEquals(-256f * 1.6f, touch.totalMove().second.toFloat(), 1f)
            assertTrue(touch.actions.all { it is MoveBy }, "${touch.actions}")
        }
    }

    /** SPEC-004 AC-29: a slow start, with a brush for each 6 dp. */
    @Test
    fun `finger brushed again and again is still sliding`() {
        val touch = Touch(ControlMode.TRACKPAD)
        touch.down(0, 300f, 1200f)
        for (step in 1..3) {
            val finger = Finger(1, 300f, 1200f - 6f * DENSITY * step)
            touch.moveBoth(step * 40L, finger, Finger(1L + step, 700f, 1100f))
            touch.moveAll(step * 40L + 20L, finger)
        }
        touch.up(200)
        assertTrue(touch.actions.isNotEmpty() && touch.actions.all { it is MoveBy }, "${touch.actions}")
    }

    /** SPEC-004 AC-29: a palm can roll 10 dp in a moment, and the cursor belongs to the finger that already slides. */
    @Test
    fun `other finger that slides a little does not take the cursor`() {
        for (mode in ControlMode.entries) {
            val touch = Touch(mode)
            touch.down(0, 300f, 900f)
            touch.move(20, 400f, 900f)
            touch.moveBoth(40, Finger(1, 400f, 900f), Finger(2, 900f, 1100f))
            touch.actions.clear()
            touch.moveBoth(60, Finger(1, 400f, 900f), Finger(2, 900f, 1100f + 10f * DENSITY))
            touch.move(80, 400f, 900f)
            touch.up(100)
            assertEquals(emptyList<GestureAction>(), touch.actions, "$mode")
        }
    }

    /** SPEC-004 AC-29: the two slide 10 dp to opposite sides, which is neither a pinch nor a slide of two fingers. */
    @Test
    fun `two fingers that slide and do nothing together leave the cursor to one of them`() {
        fun play(driving: Boolean, staying: Long?, driverLeft: Boolean = false): Int {
            val touch = Touch(ControlMode.TRACKPAD)
            touch.down(0, 400f, if (driving) 1000f + 8f * DENSITY else 1000f)
            if (driving) touch.move(10, 400f, 1000f)
            if (driverLeft) {
                // Sideways, because only the vertical movement is measured.
                for ((atMs, x) in listOf(5L to 800f, 10L to 900f)) {
                    touch.moveBoth(atMs, Finger(1, 400f, 1000f), Finger(3, x, 1000f))
                }
                touch.move(15, 400f, 1000f)
                assertTrue(touch.totalMove().first > 0, "the finger that left must have moved the cursor")
            }
            touch.moveBoth(20, Finger(1, 400f, 1000f), Finger(2, 600f, 1000f))
            val fingers = listOf(Finger(1, 400f, 1000f - 10f * DENSITY), Finger(2, 600f, 1000f + 10f * DENSITY))
            touch.moveBoth(60, fingers[0], fingers[1])
            if (staying != null) touch.moveAll(80, fingers.first { it.id == staying })
            touch.up(400)
            assertTrue(touch.actions.all { it is MoveBy }, "${touch.actions}")
            return touch.totalMove().second
        }
        // Down is positive. Of the 10 dp, 8 tell that a finger slides, unless it already did: 2 dp are 8 pixels.
        for (driverLeft in listOf(false, true)) {
            assertEquals(-8, play(driving = false, staying = 1, driverLeft))
            assertEquals(8, play(driving = false, staying = 2, driverLeft))
            assertEquals(0, play(driving = false, staying = null, driverLeft))
        }
        assertEquals(-44, play(driving = true, staying = 1))
        assertEquals(-44, play(driving = true, staying = null))
        assertEquals(-44 + 8, play(driving = true, staying = 2))
    }

    /** SPEC-004 AC-29: only the fingers of the pair can go on with the gesture. */
    @Test
    fun `finger that takes the place of the other two does nothing`() {
        for (mode in ControlMode.entries) {
            val touch = Touch(mode)
            touch.down(0, 440f, 1000f)
            touch.moveBoth(20, Finger(1, 440f, 1000f), Finger(2, 640f, 1000f))
            touch.moveAll(40, Finger(3, 500f, 900f))
            touch.moveAll(60, Finger(3, 500f, 1100f))
            touch.up(400)
            assertEquals(emptyList<GestureAction>(), touch.actions, "$mode")
        }
    }

    /** SPEC-004 AC-1, AC-29: fingers never leave together, and the last one rolls as it goes. */
    @Test
    fun `tap with two fingers that leave one after the other is a right click`() {
        for (mode in ControlMode.entries) for (last in 1L..2L) {
            val touch = Touch(mode)
            touch.down(0, 440f, 1000f)
            touch.moveBoth(20, Finger(1, 440f, 1000f), Finger(2, 640f, 1000f))
            val x = if (last == 1L) 440f else 640f
            touch.moveAll(90, Finger(last, x, 1000f))
            touch.moveAll(110, Finger(last, x + 7f * DENSITY, 1000f))
            touch.up(140)
            assertEquals(MouseButton.RIGHT, (touch.actions.single() as Click).button, "$mode, finger $last")
        }
    }

    /** SPEC-004 AC-14, AC-29: who lifts one finger after a scroll or a pinch is not starting a slide. */
    @Test
    fun `finger left after a scroll or a pinch does nothing`() {
        for (pinch in listOf(false, true)) for (look in listOf(Look(), Look(2f, 480f, 270f))) {
            val touch = Touch(ControlMode.TRACKPAD, look)
            touch.down(0, 400f, 1000f)
            touch.moveBoth(20, Finger(1, 400f, 1000f), Finger(2, 600f, 1000f))
            val x = if (pinch) 300f else 400f
            val y = if (pinch) 1000f else 900f
            touch.moveBoth(60, Finger(1, x, y), Finger(2, 1000f - x, y))
            assertTrue(touch.actions.isNotEmpty() && touch.actions.none { it is MoveBy })

            touch.actions.clear()
            touch.move(80, x, y)
            touch.move(100, x, y - 200f)
            // Another finger comes and goes: it still is the end of the same gesture.
            touch.moveBoth(120, Finger(1, x, y - 200f), Finger(3, 700f, 800f))
            touch.move(140, x, y - 200f)
            touch.move(160, x, y - 400f)
            touch.up(180)
            assertEquals(emptyList<GestureAction>(), touch.actions, "pinch = $pinch, zoom = ${look.zoom}")
        }
    }

    /** SPEC-004 AC-29: Android repeats the numbers of the fingers from one gesture to the next. */
    @Test
    fun `gesture does not depend on the one before it`() {
        fun Touch.rightClick() {
            down(1_000, 300f, 800f)
            moveBoth(1_020, Finger(1, 300f, 800f), Finger(2, 500f, 800f))
            moveAll(1_060, Finger(2, 505f, 800f))
            up(1_090)
        }

        fun Touch.brushedSlide() {
            down(1_000, 300f, 1200f)
            move(1_020, 300f, 1100f)
            moveBoth(1_040, Finger(1, 300f, 1000f), Finger(2, 700f, 1000f))
            move(1_060, 300f, 900f)
            up(1_080)
        }
        fun Touch.scroll() = slideTwoFingers(dxDp = 0f, dyDp = -80f)
        fun Touch.interruptedSlide() {
            down(0, 300f, 1200f)
            moveBoth(20, Finger(1, 300f, 1200f), Finger(2, 700f, 1000f))
            moveBoth(40, Finger(1, 300f, 1100f), Finger(2, 700f, 1000f))
            cancel()
        }

        val gestures = listOf(Touch::rightClick, Touch::brushedSlide)
        for (before in gestures + Touch::scroll + Touch::interruptedSlide) for (gesture in gestures) {
            val alone = Touch(ControlMode.TRACKPAD).also { gesture(it) }.actions
            assertTrue(alone.isNotEmpty())
            val touch = Touch(ControlMode.TRACKPAD)
            before(touch)
            touch.actions.clear()
            gesture(touch)
            assertEquals(alone, touch.actions)
        }
    }

    @Test
    fun `finger that comes back in another place does not jump the image`() {
        val touch = Touch(ControlMode.TRACKPAD, look = Look(2f, 480f, 270f))
        touch.down(0, 400f, 1000f)
        touch.moveBoth(20, Finger(1, 400f, 1000f), Finger(2, 600f, 1000f))
        touch.moveBoth(40, Finger(1, 300f, 1000f), Finger(2, 700f, 1000f))
        touch.move(60, 300f, 1000f)
        touch.actions.clear()
        touch.moveBoth(400, Finger(1, 300f, 1000f), Finger(3, 1000f, 1100f))
        assertEquals(emptyList<GestureAction>(), touch.actions)
    }
}
