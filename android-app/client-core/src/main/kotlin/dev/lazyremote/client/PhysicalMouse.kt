package dev.lazyremote.client

import dev.lazyremote.protocol.MouseButton
import dev.lazyremote.protocol.WheelAxis
import kotlin.math.abs
import kotlin.math.hypot

/** What a mouse or a touchpad connected to the phone did, as Android reports it. */
data class MouseEvent(
    val kind: Kind,
    val device: Int,
    val atMs: Long,
    val x: Float = 0f,
    val y: Float = 0f,
    /** The buttons that Android says are down. Some phones leave out the ones on the sides. */
    val buttons: Set<MouseButton> = emptySet(),
    /** The button of a [Kind.PRESS] or a [Kind.RELEASE]. */
    val button: MouseButton? = null,
    /** Steps of the wheel: up and to the right are positive, as in Windows. */
    val wheelX: Float = 0f,
    val wheelY: Float = 0f,
    /** How many fingers a touchpad reports as touching the screen. */
    val fingers: Int = 1,
    /** Android knows that the fingers on a touchpad scroll, which it only tells from Android 14 on. */
    val scrolls: Boolean = false,
) {
    enum class Kind {
        HOVER,

        /** The pointer left the window, or a button is about to go down. */
        HOVER_EXIT,

        /** Android treats a held button, or a gesture on a touchpad, as a finger on the screen. */
        DOWN,
        MOVE,
        UP,

        /** Android took the gesture for itself. */
        CANCEL,

        PRESS,
        RELEASE,
        WHEEL,
    }
}

/**
 * The mice and touchpads connected to the phone. They act by the position of the pointer: over the video they are the
 * computer's, and over the controls of the app they are Android's ([isApp]). Whose they are is decided when the first
 * button goes down and stays until the last one goes up, so that a drag can leave the video.
 *
 * A button that was already down when the computer became the target means nothing until it is pressed again.
 */
class PhysicalMouse(
    private val stage: VideoStage,
    private val buttons: MouseButtons,
    private val port: InputPort,
    private val moveTo: (FramePoint) -> Unit,
    private val target: () -> InputTarget,
    /** Whether there is an image that the mouse can point at. */
    private val canPoint: () -> Boolean,
    private val isApp: (x: Float, y: Float) -> Boolean,
) {
    private enum class Owner { COMPUTER, APP }

    private class Device(val holder: Holder.Device) {
        var owner: Owner? = null
        var reported = emptySet<MouseButton>()

        /** Every button that is down, and whether the computer has it down too. */
        val down = mutableMapOf<MouseButton, Boolean>()

        /** Something other than a button touches the screen: two fingers that scroll on a touchpad, or a tap on it. */
        var finger = false
        var gesture: Gesture? = null
    }

    private class Gesture(val atMs: Long, val x: Float, val y: Float) {
        var axis: WheelAxis? = null
        var travel = 0f
        var isScroll = false
    }

    /** How many pixels a dp has. */
    var density = 1f
        set(value) {
            if (value == field) return
            field = value
            slid = slides()
        }

    private val devices = mutableMapOf<Int, Device>()

    /** Every mouse moves the same pointer. */
    private var pointer = ScreenPoint(0f, 0f)
    private val turned = mutableMapOf<WheelAxis, Float>()
    private var slid = slides()

    /** Whether a mouse is using the video, and a finger has to wait. */
    val isPressing: Boolean get() = devices.values.any { it.owner == Owner.COMPUTER && it.down.isNotEmpty() }

    /** Whether Android's pointer hides at this place, where the arrow of the computer takes over. */
    fun hidesPointer(x: Float, y: Float): Boolean = when (devices.values.firstNotNullOfOrNull { it.owner }) {
        Owner.COMPUTER -> true
        Owner.APP -> false
        null -> isComputer(x, y)
    }

    /** Returns whether the event ends here. Otherwise it goes on to the controls of the app. */
    fun onEvent(event: MouseEvent): Boolean {
        val device = devices.getOrPut(event.device) { Device(Holder.Device(event.device)) }
        pointer = ScreenPoint(event.x, event.y)
        val before = device.owner
        when (event.kind) {
            MouseEvent.Kind.CANCEL -> letGo(device)
            MouseEvent.Kind.WHEEL -> return wheel(device, event)
            else -> {
                if (event.kind == MouseEvent.Kind.DOWN) device.finger = true
                val pressed = event.pressed(device)
                if (device.owner == null && (device.finger || pressed.isNotEmpty())) {
                    device.owner = ownerAt(event.x, event.y)
                }
                when {
                    event.isGesture(device) -> gesture(device, event)
                    pressed.isEmpty() -> point(device, event.atMs)
                    else -> pressed.forEach { press(device, it, event.atMs) }
                }
                event.released(device).forEach { release(device, it) }
                if (event.kind == MouseEvent.Kind.UP) device.finger = false
            }
        }
        val hovers = event.kind == MouseEvent.Kind.HOVER || event.kind == MouseEvent.Kind.HOVER_EXIT
        // A pointer that hovers has none of the main buttons down, even if the state is ahead of the event.
        device.reported = if (hovers) event.buttons - MAIN_BUTTONS else event.buttons
        val owner = device.owner ?: before
        if (device.down.isEmpty() && !device.finger) device.owner = null
        if (event.kind == MouseEvent.Kind.HOVER_EXIT) stage.mouseLeft()
        return owner == Owner.COMPUTER && !hovers
    }

    /**
     * A button on the side of the mouse that Android delivered as a key. It never means Android's own Back, so it always
     * ends here. The phone can report the same press as a button too.
     */
    fun onSideKey(id: Int, button: MouseButton, pressed: Boolean, atMs: Long) {
        val device = devices.getOrPut(id) { Device(Holder.Device(id)) }
        if (pressed) {
            if (device.owner == null) device.owner = ownerAt(pointer.x, pointer.y)
            press(device, button, atMs)
        } else {
            release(device, button)
        }
        if (device.down.isEmpty() && !device.finger) device.owner = null
    }

    /** The device is gone: what only it held goes up. */
    fun removed(id: Int) {
        devices.remove(id)?.let(::letGo)
    }

    /** The buttons went up on the computer by other means. The ones still down mean nothing from now on. */
    fun forget() {
        for (device in devices.values) {
            device.down.replaceAll { _, _ -> false }
            device.gesture = null
        }
        stage.mouseLeft()
    }

    private fun slides() = WheelAccumulator(stepPx = 15f * density)

    private fun isComputer(x: Float, y: Float): Boolean = target() == InputTarget.COMPUTER && !isApp(x, y)

    private fun ownerAt(x: Float, y: Float): Owner = if (isComputer(x, y)) Owner.COMPUTER else Owner.APP

    /** The buttons that went down with this event. A finger's worth of buttons may come only as a state. */
    private fun MouseEvent.pressed(device: Device): Set<MouseButton> = when (kind) {
        MouseEvent.Kind.PRESS -> setOfNotNull(button)
        MouseEvent.Kind.DOWN, MouseEvent.Kind.MOVE -> (buttons - device.reported) intersect MAIN_BUTTONS
        else -> emptySet()
    }.filterTo(mutableSetOf()) { it !in device.down }

    private fun MouseEvent.released(device: Device): Set<MouseButton> = when (kind) {
        MouseEvent.Kind.RELEASE -> setOfNotNull(button)
        MouseEvent.Kind.HOVER -> MAIN_BUTTONS
        else -> emptySet()
    } + (device.reported - buttons)

    private fun press(device: Device, button: MouseButton, atMs: Long) {
        if (button in device.down) return
        device.gesture = null
        val counts = device.owner == Owner.COMPUTER && target() == InputTarget.COMPUTER && canPoint()
        device.down[button] = counts
        // The cursor can have moved without the mouse, and the click belongs where the pointer is.
        if (counts) buttons.press(button, device.holder) { moveTo(stage.mouseAt(pointer.x, pointer.y, atMs)) }
    }

    private fun release(device: Device, button: MouseButton) {
        if (device.down.remove(button) == true) buttons.release(button, device.holder)
    }

    private fun letGo(device: Device) {
        device.down.keys.toList().forEach { release(device, it) }
        device.finger = false
        device.gesture = null
        device.owner = null
        stage.mouseLeft()
    }

    /** The pointer moved, or stands still under a button. */
    private fun point(device: Device, atMs: Long) {
        val owner = device.owner ?: ownerAt(pointer.x, pointer.y)
        if (owner == Owner.COMPUTER && target() == InputTarget.COMPUTER && canPoint()) {
            stage.mouseMoved(pointer.x, pointer.y, atMs)?.let(moveTo)
        } else {
            stage.mouseLeft()
        }
    }

    // ---------------------------------------------------------------- wheel and touchpad

    private fun wheel(device: Device, event: MouseEvent): Boolean {
        val owner = device.owner ?: ownerAt(event.x, event.y)
        if (owner != Owner.COMPUTER) return false
        if (target() == InputTarget.COMPUTER && canPoint()) {
            stage.mouseMoved(event.x, event.y, event.atMs)?.let(moveTo)
            turn(WheelAxis.VERTICAL, event.wheelY)
            turn(WheelAxis.HORIZONTAL, event.wheelX)
        }
        return true
    }

    private fun turn(axis: WheelAxis, steps: Float) {
        if (steps == 0f) return
        val total = (turned[axis] ?: 0f) + steps * UNITS_PER_STEP
        val units = total.toInt()
        turned[axis] = total - units
        scroll(axis, units)
    }

    private fun scroll(axis: WheelAxis, units: Int) {
        var left = units
        while (left != 0) {
            val part = left.coerceIn(-MAX_UNITS, MAX_UNITS)
            port.send(ClientInput.Wheel(axis, part))
            left -= part
        }
    }

    /** A finger without a button only comes from a touchpad. */
    private fun MouseEvent.isGesture(device: Device): Boolean =
        device.finger && buttons.isEmpty() && device.down.isEmpty() && kind != MouseEvent.Kind.RELEASE

    /**
     * Up to Android 13 a touchpad says the same of a tap, of two fingers that scroll and of a tap followed by a slide.
     * A slide always scrolls, so that scrolling never drags a window or a file by mistake.
     */
    private fun gesture(device: Device, event: MouseEvent) {
        if (event.kind == MouseEvent.Kind.DOWN) {
            device.gesture = Gesture(event.atMs, event.x, event.y)
            slid.reset()
        }
        val gesture = device.gesture ?: return
        if (event.scrolls) gesture.isScroll = true
        if (event.fingers > 1 || device.owner != Owner.COMPUTER || target() != InputTarget.COMPUTER || !canPoint()) {
            device.gesture = null
            return
        }
        if (event.kind == MouseEvent.Kind.UP) {
            device.gesture = null
            if (gesture.axis == null && !gesture.isScroll && event.atMs - gesture.atMs < TAP_MS) {
                buttons.click(MouseButton.LEFT, device.holder) {
                    moveTo(stage.mouseAt(gesture.x, gesture.y, event.atMs))
                }
            }
            return
        }
        slide(gesture, event)
    }

    private fun slide(gesture: Gesture, event: MouseEvent) {
        val dx = event.x - gesture.x
        val dy = event.y - gesture.y
        val axis = gesture.axis ?: when {
            hypot(dx, dy) < TAP_DP * density -> return
            abs(dy) >= abs(dx) -> WheelAxis.VERTICAL
            else -> WheelAxis.HORIZONTAL
        }
        if (gesture.axis == null) {
            gesture.axis = axis
            stage.mouseMoved(gesture.x, gesture.y, event.atMs)?.let(moveTo)
        }
        // The page follows the fingers. Windows scrolls right with a positive value, which takes the page to the left.
        val travel = if (axis == WheelAxis.VERTICAL) dy else -dx
        slid.add(travel - gesture.travel).forEach { scroll(axis, it.toInt()) }
        gesture.travel = travel
    }

    private companion object {
        /** The buttons that Android treats as a finger on the screen. */
        val MAIN_BUTTONS = setOf(MouseButton.LEFT, MouseButton.RIGHT, MouseButton.MIDDLE)

        /** A finger that moves less than this, and leaves within this time, taps. */
        const val TAP_DP = 8f
        const val TAP_MS = 350L
        const val UNITS_PER_STEP = 120

        /** Limit of one wheel event. */
        const val MAX_UNITS = 1_200
    }
}
