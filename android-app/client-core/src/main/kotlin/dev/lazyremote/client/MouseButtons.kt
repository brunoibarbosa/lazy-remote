package dev.lazyremote.client

import dev.lazyremote.protocol.MouseButton

/**
 * The mouse buttons of the computer, which fingers and mice hold down. A press uses the modifiers that are active for
 * one key, as a key does, and comes after what is still being typed.
 */
class MouseButtons(
    private val port: InputPort,
    private val keyboard: KeyboardController,
    private val modifiers: ModifierBar,
) {
    private val held = Held<MouseButton>()

    val isEmpty: Boolean get() = held.isEmpty

    fun isHeldBy(button: MouseButton, holder: Holder): Boolean = held.isHeldBy(button, holder)

    fun isHeldBy(holder: Holder): Boolean = held.isHeldBy(holder)

    /** [beforePress] takes the cursor to the place of the press. */
    fun press(button: MouseButton, holder: Holder, beforePress: () -> Unit = {}) {
        keyboard.finishTyping().forEach(port::send)
        beforePress()
        if (held.press(button, holder)) port.send(ClientInput.Button(button, true))
        modifiers.serve(button to holder)
    }

    /** Does nothing if [holder] doesn't hold the button. */
    fun release(button: MouseButton, holder: Holder) {
        if (!held.isHeldBy(button, holder)) return
        keyboard.finishTyping().forEach(port::send)
        if (held.release(button, holder)) port.send(ClientInput.Button(button, false))
        modifiers.served(button to holder).forEach(port::send)
    }

    /** Lets go of everything that [holder] holds. */
    fun release(holder: Holder) = held.items.forEach { release(it, holder) }

    fun click(button: MouseButton, holder: Holder, beforePress: () -> Unit = {}) {
        press(button, holder, beforePress)
        release(button, holder)
    }

    /** The buttons went up on the computer by other means. */
    fun forget() = held.clear()
}
