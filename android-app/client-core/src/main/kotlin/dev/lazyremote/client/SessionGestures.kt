package dev.lazyremote.client

import dev.lazyremote.protocol.MouseButton
import dev.lazyremote.protocol.WheelAxis
import kotlin.math.abs
import kotlin.math.hypot

/** How a finger on the video drives the cursor. */
enum class ControlMode { TRACKPAD, DIRECT }

/** A finger on the video area, in pixels of the phone's screen. */
data class Finger(val id: Long, val x: Float, val y: Float)

/** Every finger still on the screen at one moment. */
data class TouchSample(val atMs: Long, val fingers: List<Finger>)

/** What a gesture needs to know about the session at the moment it happens. */
data class GestureContext(
    val geometry: VideoGeometry,
    /** How much the cursor moves, relative to the normal speed on a desktop of the reference width. */
    val speed: Float = 1f,
    /** Where a pinch enlarges when the fingers aren't over the image. Null means between the fingers. */
    val pinchFocus: FramePoint? = null,
)

/** What a gesture asks the session to do. Frame positions are always over the video. */
sealed interface GestureAction {
    /** Click [at] a frame pixel, or where the cursor already is when null. */
    data class Click(val button: MouseButton, val at: FramePoint? = null) : GestureAction

    /** Press the left button to drag; same meaning of [at] as in [Click]. */
    data class Press(val at: FramePoint? = null) : GestureAction

    /** Release the left button pressed by [Press]. */
    data object Release : GestureAction

    /** Move the cursor by desktop pixels, within the limit of one protocol event. */
    data class MoveBy(val dx: Int, val dy: Int) : GestureAction

    /** Move the cursor to a frame pixel. */
    data class MoveTo(val at: FramePoint) : GestureAction

    /** Turn the wheel by [delta], in the units and signs Windows uses. */
    data class Scroll(val axis: WheelAxis, val delta: Short) : GestureAction

    /** Move the enlarged view by frame pixels. Nothing is sent to the host. */
    data class Pan(val dx: Float, val dy: Float) : GestureAction

    /** Enlarge or reduce the view around a frame pixel. Nothing is sent to the host. */
    data class Zoom(val factor: Float, val focus: FramePoint) : GestureAction
}

/**
 * Touch gestures over the video or on the trackpad, from the first finger down to the last one up. It knows nothing
 * about Android: whoever uses it feeds finger positions with their event times, calls [hold] when [holdRemainingMs]
 * runs out, and carries out the actions returned.
 *
 * One instance serves one control mode: another one takes its place when the mode changes, after [cancel].
 */
class SessionGestures(
    private val mode: ControlMode,
    density: Float,
    private val context: () -> GestureContext,
) {
    private enum class Phase { IDLE, IGNORED, UNDECIDED, MOVING, DRAGGING, TWO_FINGERS }

    private val moveSlopPx = 8f * density
    private val twoFingers = TwoFingerGesture(pinchThresholdPx = 12f * density, moveSlopPx = 10f * density)
    private val doubleTap = DoubleTapTracker(tolerancePx = 24f * density)
    private val wheel = WheelAccumulator(stepPx = 15f * density)

    private var phase = Phase.IDLE
    private var buttonHeld = false

    /** Another finger holds a mouse button down: the slide of one finger drags with it, and nothing else counts. */
    private var onlySlides = false

    /** Whether the finger that drags in Direct mode already left the place where it pressed. */
    private var leftPress = false

    /** Whether the gesture already moved something, and so can no longer end in a click. */
    private var moved = false
    private var downAtMs = 0L

    /** When the screen's timer turns a still finger into a drag. */
    private var holdAtMs = 0L
    private var first = Finger(0L, 0f, 0f)
    private var last = first

    /** Last position over the video: where Direct mode acts when the finger slips out of it. */
    private var inside = ScreenPoint(0f, 0f)

    /** Where each finger of the gesture touched the screen. */
    private val landed = mutableMapOf<Long, Finger>()
    private var pair = emptySet<Long>()
    private var pairAtMs = 0L

    /**
     * What each finger of the pair would have done alone since it left the place where it landed. Nothing is sent while
     * it is not clear whose gesture it is, and all of it counts if the gesture turns out to be the slide of one finger.
     */
    private val waiting = mutableMapOf<Long, Slide>()

    /** Whether two fingers already moved or enlarged something: nothing one of them does alone counts any more. */
    private var pairActed = false
    private var centre = ScreenPoint(0f, 0f)
    private var wheelAxis: WheelAxis? = null

    /** Movement not sent yet because it is smaller than a pixel. */
    private var restX = 0f
    private var restY = 0f

    /** The first finger landed. See [onlySlides] for the other parameter. */
    fun begin(atMs: Long, finger: Finger, onlySlides: Boolean = false) {
        // In Direct mode the finger points at the video, so the neutral bars do nothing.
        val dead = mode == ControlMode.DIRECT && frameAt(ScreenPoint(finger.x, finger.y)) == null
        phase = if (dead) Phase.IGNORED else Phase.UNDECIDED
        buttonHeld = false
        this.onlySlides = onlySlides
        moved = false
        downAtMs = atMs
        holdAtMs = atMs + HOLD_MS
        first = finger
        last = finger
        inside = ScreenPoint(finger.x, finger.y)
        landed.clear()
        landed[finger.id] = finger
        pair = emptySet()
        waiting.clear()
        pairActed = false
        restX = 0f
        restY = 0f
    }

    /** A mouse button went down elsewhere on the screen: from here on only slides count, until every finger leaves. */
    fun onlySlides() {
        onlySlides = true
    }

    /** Time left until a still finger starts dragging, or null when it no longer can. */
    fun holdRemainingMs(nowMs: Long): Long? =
        if (phase == Phase.UNDECIDED && !onlySlides) (holdAtMs - nowMs).coerceAtLeast(0L) else null

    /** [holdRemainingMs] ran out with no news from the finger: press the button. */
    fun hold(nowMs: Long): List<GestureAction> {
        if (phase != Phase.UNDECIDED || onlySlides) return emptyList()
        if (nowMs - holdAtMs > LATE_MS && holdAtMs == downAtMs + HOLD_MS) {
            // The app was busy, so a slide or a tap can still be in the queue: let it arrive first.
            holdAtMs = nowMs + QUEUE_MS
            return emptyList()
        }
        return press()
    }

    /**
     * New positions, oldest first. A busy app gets several at once: they all count to tell a slide from a
     * hold, and after that only the newest matters.
     */
    fun move(samples: List<TouchSample>): List<GestureAction> {
        val actions = mutableListOf<GestureAction>()
        for ((index, sample) in samples.withIndex()) {
            if (phase == Phase.UNDECIDED || index == samples.lastIndex) actions += move(sample)
        }
        return actions
    }

    /** The last finger left the screen. */
    fun end(atMs: Long): List<GestureAction> {
        val actions = when {
            buttonHeld -> listOf(GestureAction.Release)
            phase == Phase.UNDECIDED && !onlySlides -> pointingAt(inside) { at ->
                GestureAction.Click(MouseButton.LEFT, at?.let { doubleTap.reuse(downAtMs, atMs, inside, it) })
            }
            phase == Phase.TWO_FINGERS -> endTwo(atMs)
            else -> emptyList()
        }
        phase = Phase.IDLE
        buttonHeld = false
        return actions
    }

    /** The system or the app took the gesture: no click, and no button stays pressed. */
    fun cancel(): List<GestureAction> {
        val actions = if (buttonHeld) listOf(GestureAction.Release) else emptyList()
        phase = Phase.IDLE
        buttonHeld = false
        return actions
    }

    private fun press(): List<GestureAction> {
        phase = Phase.DRAGGING
        leftPress = false
        return pointingAt(inside) { GestureAction.Press(it) }.also { buttonHeld = it.isNotEmpty() }
    }

    private fun move(sample: TouchSample): List<GestureAction> {
        if (phase == Phase.IDLE || phase == Phase.IGNORED) return emptyList()
        val fingers = sample.fingers
        val finger = fingers.firstOrNull { it.id == first.id }
        if (phase == Phase.UNDECIDED && finger != null && distance(first, finger) < moveSlopPx) {
            last = finger
            val at = ScreenPoint(finger.x, finger.y)
            if (frameAt(at) != null) inside = at
            if (sample.atMs - downAtMs >= HOLD_MS && !onlySlides) return press()
            if (fingers.size == 1) return emptyList()
        }
        return when {
            phase == Phase.DRAGGING -> drag(finger)
            fingers.size > 2 -> emptyList<GestureAction>().also { phase = Phase.IGNORED }
            fingers.size == 2 -> moveTwo(sample.atMs, fingers)
            // After a pair, the finger that stays may be either of them.
            phase == Phase.TWO_FINGERS -> fingers.firstOrNull()?.let(::moveOne).orEmpty()
            else -> finger?.let(::moveOne).orEmpty()
        }
    }

    /** Only the finger that pressed the button drags; the others mean nothing until all of them leave. */
    private fun drag(finger: Finger?): List<GestureAction> {
        if (finger == null) return cancel().also { phase = Phase.IGNORED }
        if (mode == ControlMode.DIRECT && !leftPress) {
            // A finger rolls while it holds, and the item must not go with it.
            if (distance(last, finger) < moveSlopPx) return emptyList()
            leftPress = true
        }
        return follow(finger)
    }

    /** Only this finger is on the screen: the cursor goes with it once it leaves the place where it landed. */
    private fun moveOne(finger: Finger): List<GestureAction> {
        if (phase == Phase.MOVING) return follow(finger)
        if (pairActed) return emptyList()
        val own = waiting.remove(finger.id)
        // With both fingers sliding, only the one that stays goes on.
        if (own != null && !driverInPair()) waiting.clear()
        val other = endPair()
        val slide = extend(own, finger) ?: return other
        phase = Phase.MOVING
        return other + send(slide)
    }

    /** The two fingers did nothing together. If only one of them was sliding, the gesture was its own. */
    private fun endPair(): List<GestureAction> {
        val slide = if (driverInPair()) waiting[first.id] else waiting.values.singleOrNull()
        waiting.clear()
        return slide?.let(::send).orEmpty()
    }

    /** Whether one of the two already moved the cursor. A finger that leaves and comes back is another finger. */
    private fun driverInPair(): Boolean = moved && first.id in pair

    private fun send(slide: Slide): List<GestureAction> {
        moved = true
        first = landed.getValue(slide.from.id)
        last = slide.from
        return slide.to?.let(::follow).orEmpty()
    }

    /** The slide of this finger up to here, or null if it is still in the place where it landed. */
    private fun extend(slide: Slide?, finger: Finger): Slide? {
        val from = slide?.from ?: startOf(finger) ?: return null
        // In Direct mode the cursor stays at the last point over the video.
        val follows = mode == ControlMode.TRACKPAD || frameAt(ScreenPoint(finger.x, finger.y)) != null
        return Slide(from, if (follows) finger else slide?.to)
    }

    /** Where the movement of this finger starts to count, or null if there is none. */
    private fun startOf(finger: Finger): Finger? {
        if (moved && finger.id == first.id) return last.takeIf { it != finger }
        if (!hasLeftItsPlace(finger)) return null
        // The distance that tells a slide from a tap does not move the cursor.
        val place = landed.getValue(finger.id)
        val part = moveSlopPx / distance(place, finger)
        return Finger(place.id, place.x + (finger.x - place.x) * part, place.y + (finger.y - place.y) * part)
    }

    private fun follow(finger: Finger): List<GestureAction> {
        val dx = finger.x - last.x
        val dy = finger.y - last.y
        last = finger
        return when (mode) {
            ControlMode.TRACKPAD -> moveBy(dx, dy)
            ControlMode.DIRECT ->
                listOfNotNull(frameAt(ScreenPoint(finger.x, finger.y))?.let { GestureAction.MoveTo(it) })
        }
    }

    private fun moveBy(dx: Float, dy: Float): List<GestureAction> {
        val scale = TRACKPAD_SENSITIVITY * context().speed
        restX += dx * scale
        restY += dy * scale
        val moves = mutableListOf<GestureAction>()
        while (abs(restX) >= 1f || abs(restY) >= 1f) {
            val stepX = restX.toInt().coerceIn(-MAX_MOVE, MAX_MOVE)
            val stepY = restY.toInt().coerceIn(-MAX_MOVE, MAX_MOVE)
            restX -= stepX
            restY -= stepY
            moves += GestureAction.MoveBy(stepX, stepY)
        }
        return moves
    }

    private fun moveTwo(atMs: Long, fingers: List<Finger>): List<GestureAction> {
        val (a, b) = fingers
        var alone = emptyList<GestureAction>()
        if (pair != setOf(a.id, b.id)) {
            // Up to here, the finger that was sliding did it alone.
            alone = if (phase == Phase.MOVING) fingers.filter { it.id == first.id }.flatMap(::follow) else endPair()
            // A finger that leaves and comes back starts over, or its new place would look like a jump.
            pair = setOf(a.id, b.id)
            pairAtMs = atMs
            for (finger in fingers) landed.getOrPut(finger.id) { finger }
            wheelAxis = null
            twoFingers.begin(a.x, a.y, b.x, b.y)
        }
        phase = Phase.TWO_FINGERS
        centre = ScreenPoint((a.x + b.x) / 2f, (a.y + b.y) / 2f)
        // A finger that only brushes the screen soon leaves. Until then, the gesture belongs to two if both move.
        val together = atMs - pairAtMs >= BRUSH_MS || fingers.all { hasLeftItsPlace(it) }
        val step = twoFingers.move(a.x, a.y, b.x, b.y, together)
        if (step.kind == TwoFingerGesture.Kind.UNDECIDED) {
            if (pairActed) return emptyList()
            for (finger in fingers) extend(waiting[finger.id], finger)?.let { waiting[finger.id] = it }
            return alone
        }
        waiting.clear()
        moved = true
        pairActed = true
        if (onlySlides) return emptyList()
        return if (step.kind == TwoFingerGesture.Kind.PINCH) pinch(step) else slide(step.panDx, step.panDy)
    }

    private fun endTwo(atMs: Long): List<GestureAction> {
        // One finger that slides while the other holds still is not a tap with two.
        val tap = twoFingers.end(atMs - downAtMs) && !moved && waiting.size != 1 && !onlySlides
        return if (tap) pointingAt(centre) { GestureAction.Click(MouseButton.RIGHT, it) } else endPair()
    }

    private fun hasLeftItsPlace(finger: Finger): Boolean =
        distance(landed[finger.id] ?: finger, finger) >= moveSlopPx

    private fun pinch(step: TwoFingerGesture.Step): List<GestureAction> {
        if (step.zoomFactor == 1f) return emptyList()
        doubleTap.reset()
        val now = context()
        // Between the fingers there may be no image: the closest point of it will do.
        val focus = now.pinchFocus ?: now.geometry.nearest(step.focusX, step.focusY)
        return listOf(GestureAction.Zoom(step.zoomFactor, focus))
    }

    private fun slide(dx: Float, dy: Float): List<GestureAction> {
        val view = context().geometry
        if (view.zoom > 1f) {
            doubleTap.reset()
            // The image follows the fingers, so the view goes the other way.
            return listOf(GestureAction.Pan(-dx / view.scale, -dy / view.scale))
        }
        if (mode == ControlMode.DIRECT) return emptyList()
        val axis = wheelAxis ?: startScroll(dx, dy)
        // The page follows the fingers. Windows scrolls right with a positive horizontal delta,
        // which takes the page to the left.
        val travel = if (axis == WheelAxis.VERTICAL) dy else -dx
        return wheel.add(travel).map { GestureAction.Scroll(axis, it) }
    }

    /** The first step carries the whole movement since the fingers landed, so it gives the direction. */
    private fun startScroll(dx: Float, dy: Float): WheelAxis {
        wheel.reset()
        val axis = if (abs(dy) >= abs(dx)) WheelAxis.VERTICAL else WheelAxis.HORIZONTAL
        wheelAxis = axis
        return axis
    }

    /** In Trackpad mode the cursor acts where it is; in Direct mode, only over the video. */
    private fun pointingAt(point: ScreenPoint, action: (FramePoint?) -> GestureAction): List<GestureAction> =
        when (mode) {
            ControlMode.TRACKPAD -> listOf(action(null))
            ControlMode.DIRECT -> listOfNotNull(frameAt(point)?.let(action))
        }

    private fun frameAt(point: ScreenPoint): FramePoint? = context().geometry.toFrame(point.x, point.y)

    private fun distance(a: Finger, b: Finger): Float = hypot(b.x - a.x, b.y - a.y)

    /** Movement of one finger, from where it starts to count to the last place where the cursor follows it, if any. */
    private class Slide(val from: Finger, val to: Finger?)

    private companion object {
        const val HOLD_MS = 350L

        /** How late the screen's timer can be before the queue is worth a look. */
        const val LATE_MS = 8L

        /** Two frames at 60 Hz: Android hands over the waiting touches at the start of a frame. */
        const val QUEUE_MS = 33L

        /** How long a finger that is not part of the gesture can stay on the screen. */
        const val BRUSH_MS = 100L

        /** Desktop pixels per pixel of finger travel on a 1920 px wide desktop. */
        const val TRACKPAD_SENSITIVITY = 1.6f

        /** Limit of `dx` and `dy` in `MouseMoveRelative`. */
        const val MAX_MOVE = 2048
    }
}
