package dev.lazyremote.client

import dev.lazyremote.protocol.MouseButton
import dev.lazyremote.protocol.WheelAxis
import kotlin.math.abs

/** The places of the session's screen where fingers move the cursor. */
enum class TouchZone { VIDEO, PAD }

/** What the fingers, the keys and the mice need to know of the session, and what they tell it. */
interface InputHost {
    /** Whose the input is now. */
    val target: InputTarget

    /** Whether there is an image to point at: a current one, with the capture working. */
    val canPoint: Boolean

    /** What a finger on the video does. */
    val controlMode: ControlMode

    /** How far the cursor goes with a slide, relative to the normal speed on a desktop of the reference width. */
    val cursorSpeed: Float

    /** Whether a mouse at this place of the screen is for the controls of the app. */
    fun isApp(x: Float, y: Float): Boolean

    /** The user pressed the keys that change the immersive mode. */
    fun onImmersiveShortcut()

    /** `Ctrl`+`Alt`+`Del` was refused. */
    fun onCtrlAltDel()

    /** A finger that held still began to drag. */
    fun onDragStart()

    /** A finger began to point at the image. */
    fun onPointed()

    /** A gesture that changed the size of the image ended. */
    fun onPinched()
}

/**
 * The fingers on the session's screen: the gestures over the video and on the trackpad, the buttons that click and the
 * strip that scrolls.
 *
 * There is one gesture at a time over the video and the trackpad, and it stays with the place where it began. The
 * buttons and the strip work together with it: with one of the buttons down, a slide drags.
 */
class SessionTouch(
    private val stage: VideoStage,
    private val buttons: MouseButtons,
    private val port: InputPort,
    private val host: InputHost,
    private val moveTo: (FramePoint) -> Unit,
    /** Whether a mouse holds a button over the video. */
    private val mouseIsPressing: () -> Boolean,
) {
    /** How many pixels a dp has. It only changes with no finger at work ([cancel]). */
    var density = 1f
        set(value) {
            if (value == field) return
            field = value
            pad = padGestures()
            video = videoGestures(host.controlMode)
            strip = ScrollStrip(value)
        }

    private var pad = padGestures()
    private var video = videoGestures(host.controlMode)
    private var strip = ScrollStrip(density)

    /** The gesture that goes on, and its place. */
    private var gesture: SessionGestures? = null
    private var zone: TouchZone? = null
    private var pinched = false

    /** The first finger landed. Returns whether the gesture counts; if not, the finger does nothing until it leaves. */
    fun begin(place: TouchZone, atMs: Long, finger: Finger): Boolean {
        if (gesture != null || host.target != InputTarget.COMPUTER || mouseIsPressing()) return false
        val direct = place == TouchZone.VIDEO && host.controlMode == ControlMode.DIRECT
        // The finger points at the image: beside it, or without one to trust, there is nothing to touch.
        if (direct && (!host.canPoint || stage.geometry.toFrame(finger.x, finger.y) == null)) return false
        stage.mouseLeft()
        if (direct) {
            stage.fingerOnImage(true)
            host.onPointed()
        }
        zone = place
        gesture = if (place == TouchZone.PAD) pad else video
        gesture?.begin(atMs, finger, onlySlides = buttons.isHeldBy(Holder.ClickButton))
        return true
    }

    fun holdRemainingMs(place: TouchZone, nowMs: Long): Long? = of(place)?.holdRemainingMs(nowMs)

    fun hold(place: TouchZone, nowMs: Long) = act(of(place)?.hold(nowMs))

    fun move(place: TouchZone, samples: List<TouchSample>) = act(of(place)?.move(samples))

    /** The last finger left the screen. */
    fun end(place: TouchZone, atMs: Long) = finish(of(place)) { it.end(atMs) }

    /** Android took the gesture, or the screen changed under it: it ends without a click. */
    fun cancel(place: TouchZone) = finish(of(place)) { it.cancel() }

    /** The same for whatever goes on, over the video, on the trackpad and on the strip that scrolls. */
    fun cancel() {
        finish(gesture) { it.cancel() }
        strip.cancel()
    }

    /** What a finger on the video does is another thing from now on. */
    fun modeChanged() {
        cancel()
        video = videoGestures(host.controlMode)
    }

    private fun of(place: TouchZone): SessionGestures? = gesture.takeIf { zone == place }

    private fun padGestures() = SessionGestures(ControlMode.TRACKPAD, density) {
        GestureContext(stage.geometry, host.cursorSpeed, stage.pinchFocus())
    }

    private fun videoGestures(mode: ControlMode) = SessionGestures(mode, density) {
        GestureContext(stage.geometry, host.cursorSpeed)
    }

    private fun finish(current: SessionGestures?, last: (SessionGestures) -> List<GestureAction>) {
        if (current == null) return
        act(last(current))
        gesture = null
        zone = null
        stage.fingerOnImage(false)
        if (pinched) host.onPinched()
        pinched = false
    }

    private fun act(actions: List<GestureAction>?) = actions.orEmpty().forEach(::act)

    private fun act(action: GestureAction) {
        when (action) {
            is GestureAction.Click -> buttons.click(action.button, Holder.Gesture) { action.at?.let(::go) }
            is GestureAction.Press -> {
                buttons.press(MouseButton.LEFT, Holder.Gesture) { action.at?.let(::go) }
                host.onDragStart()
            }
            GestureAction.Release -> buttons.release(MouseButton.LEFT, Holder.Gesture)
            is GestureAction.MoveBy -> {
                stage.touchMovedCursor()
                port.send(ClientInput.MoveBy(action.dx, action.dy))
            }
            is GestureAction.MoveTo -> go(action.at)
            is GestureAction.Scroll -> port.send(ClientInput.Wheel(action.axis, action.delta.toInt()))
            is GestureAction.Pan -> stage.pan(action.dx, action.dy)
            is GestureAction.Zoom -> {
                pinched = true
                stage.zoom(action.factor, action.focus)
            }
        }
    }

    private fun go(at: FramePoint) {
        stage.touchMovedCursor()
        moveTo(at)
    }

    // ---------------------------------------------------------------- the buttons that click

    fun clickDown(button: MouseButton) {
        if (host.target != InputTarget.COMPUTER) return
        buttons.press(button, Holder.ClickButton)
        gesture?.onlySlides()
    }

    /** Does nothing if the button was let go of before the finger left. */
    fun clickUp(button: MouseButton) = buttons.release(button, Holder.ClickButton)

    /** The buttons left the screen: the fingers still on them do nothing else. */
    fun clickButtonsLeft() = buttons.release(Holder.ClickButton)

    /** A whole click, for the screen reader. */
    fun click(button: MouseButton) {
        clickDown(button)
        clickUp(button)
    }

    // ---------------------------------------------------------------- the strip that scrolls

    fun stripBegin(atMs: Long, y: Float, height: Float) {
        if (host.target == InputTarget.COMPUTER) strip.begin(atMs, y, height)
    }

    fun stripMove(y: Float) = scroll(strip.move(y))

    fun stripEnd(atMs: Long) = scroll(strip.end(atMs))

    fun stripCancel() = strip.cancel()

    /** One step of the wheel, for the screen reader. */
    fun scrollStep(up: Boolean) {
        if (host.target == InputTarget.COMPUTER) scroll(listOf(if (up) ScrollStrip.STEP else -ScrollStrip.STEP))
    }

    private fun scroll(units: List<Int>) = units.forEach { port.send(ClientInput.Wheel(WheelAxis.VERTICAL, it)) }
}

/**
 * The strip that turns the wheel. The page follows the finger that slides, and a short tap turns one step: up the page
 * on the upper half, and down on the lower one.
 */
class ScrollStrip(density: Float) {
    private val tapPx = 8f * density
    private val wheel = WheelAccumulator(stepPx = 15f * density)

    private var touching = false
    private var slides = false
    private var atMs = 0L
    private var start = 0f
    private var last = 0f
    private var upper = false

    fun begin(atMs: Long, y: Float, height: Float) {
        touching = true
        slides = false
        this.atMs = atMs
        start = y
        last = y
        upper = y < height / 2f
        wheel.reset()
    }

    /** Returns how much to turn the wheel, in the units of Windows. */
    fun move(y: Float): List<Int> {
        if (!touching) return emptyList()
        slides = slides || abs(y - start) >= tapPx
        if (!slides) return emptyList()
        return wheel.add(y - last).map { it.toInt() }.also { last = y }
    }

    fun end(atMs: Long): List<Int> {
        val tap = touching && !slides && atMs - this.atMs < TAP_MS
        cancel()
        return if (tap) listOf(if (upper) STEP else -STEP) else emptyList()
    }

    fun cancel() {
        touching = false
    }

    companion object {
        const val STEP = 120
        private const val TAP_MS = 350L
    }
}
