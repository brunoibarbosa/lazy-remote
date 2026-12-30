package dev.lazyremote.app.session

import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import dev.lazyremote.client.HardwareKey
import dev.lazyremote.client.MouseEvent
import dev.lazyremote.protocol.MouseButton

/**
 * Hands the session what Android says of the keyboards and mice connected to the phone.
 *
 * Each function returns whether the event ends there. The others go on to Android and to the controls of the app.
 */
class HardwareInput(private val session: () -> LiveSession?) {
    /** The last key that [onKeyFirst] saw: Android delivers the same event once more after it. */
    private var seen: KeyEvent? = null

    /** A finger on the screen, or a mouse with a button down. */
    fun onTouch(event: MotionEvent): Boolean {
        val session = session() ?: return false
        val isMouse = event.isFromSource(InputDevice.SOURCE_MOUSE)
        if (event.actionMasked == MotionEvent.ACTION_DOWN) session.isMouseGesture = isMouse
        return isMouse && session.onMouse(event)
    }

    /** A mouse that moves without a button, turns its wheel or presses a button. */
    fun onMotion(event: MotionEvent): Boolean {
        val session = session() ?: return false
        return event.isFromSource(InputDevice.SOURCE_MOUSE) && session.onMouse(event)
    }

    /** A key, before the phone's keyboard gets it. */
    fun onKeyFirst(event: KeyEvent): Boolean {
        seen = event
        return handle(event)
    }

    /** A key that got as far as the app. It only counts here if nothing had the focus for [onKeyFirst] to see it. */
    fun onKey(event: KeyEvent): Boolean = event !== seen && handle(event)

    private fun handle(event: KeyEvent): Boolean {
        val session = session() ?: return false
        val pressed = when (event.action) {
            KeyEvent.ACTION_DOWN -> true
            KeyEvent.ACTION_UP -> false
            else -> return false
        }
        val button = SIDE_KEYS[event.keyCode]
        if (button != null && event.isFromSource(InputDevice.SOURCE_MOUSE)) {
            session.act { onSideKey(event.deviceId, button, pressed, event.eventTime) }
            return true
        }
        // The keys of the phone itself and of its keyboard are Android's. The device of a key that goes up because it
        // was disconnected may not exist any more.
        if (event.device?.isExternal == false) return false
        val key = HardwareKey(event.deviceId, event.scanCode, pressed, event.repeatCount > 0, event.isCanceled)
        return session.act { onKey(key) }
    }

    private fun LiveSession.onMouse(event: MotionEvent): Boolean {
        // From Android 14 on, a touchpad says which gesture it is. These have no meaning for the computer.
        if (event.classification in IGNORED_GESTURES) return true
        val mouse = event.toMouseEvent() ?: return false
        return act { onMouse(mouse) }
    }

    private fun MotionEvent.toMouseEvent(): MouseEvent? {
        val kind = when (actionMasked) {
            MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE -> MouseEvent.Kind.HOVER
            MotionEvent.ACTION_HOVER_EXIT -> MouseEvent.Kind.HOVER_EXIT
            MotionEvent.ACTION_DOWN -> MouseEvent.Kind.DOWN
            MotionEvent.ACTION_MOVE,
            MotionEvent.ACTION_POINTER_DOWN,
            MotionEvent.ACTION_POINTER_UP,
            -> MouseEvent.Kind.MOVE
            MotionEvent.ACTION_UP -> MouseEvent.Kind.UP
            MotionEvent.ACTION_CANCEL -> MouseEvent.Kind.CANCEL
            MotionEvent.ACTION_BUTTON_PRESS -> MouseEvent.Kind.PRESS
            MotionEvent.ACTION_BUTTON_RELEASE -> MouseEvent.Kind.RELEASE
            MotionEvent.ACTION_SCROLL -> MouseEvent.Kind.WHEEL
            else -> return null
        }
        return MouseEvent(
            kind,
            deviceId,
            eventTime,
            x,
            y,
            buttons = buttonsIn(buttonState),
            button = buttonsIn(actionButton).firstOrNull(),
            wheelX = getAxisValue(MotionEvent.AXIS_HSCROLL),
            wheelY = getAxisValue(MotionEvent.AXIS_VSCROLL),
            fingers = pointerCount,
            scrolls = classification == TWO_FINGER_SWIPE,
        )
    }

    private fun buttonsIn(state: Int): Set<MouseButton> = BUTTONS.filterKeys { state and it != 0 }.values.toSet()

    private companion object {
        val BUTTONS = mapOf(
            MotionEvent.BUTTON_PRIMARY to MouseButton.LEFT,
            MotionEvent.BUTTON_SECONDARY to MouseButton.RIGHT,
            MotionEvent.BUTTON_TERTIARY to MouseButton.MIDDLE,
            MotionEvent.BUTTON_BACK to MouseButton.BACK,
            MotionEvent.BUTTON_FORWARD to MouseButton.FORWARD,
        )

        /** The buttons on the side of a mouse, which Android can deliver as keys. */
        val SIDE_KEYS = mapOf(
            KeyEvent.KEYCODE_BACK to MouseButton.BACK,
            KeyEvent.KEYCODE_FORWARD to MouseButton.FORWARD,
        )

        // The names of these gestures only exist from Android 14 on: `CLASSIFICATION_TWO_FINGER_SWIPE`, and then
        // `CLASSIFICATION_MULTI_FINGER_SWIPE` and `CLASSIFICATION_PINCH`.
        const val TWO_FINGER_SWIPE = 3
        val IGNORED_GESTURES = setOf(4, 5)
    }
}
