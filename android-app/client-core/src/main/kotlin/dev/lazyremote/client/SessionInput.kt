package dev.lazyremote.client

import dev.lazyremote.protocol.MouseButton

/**
 * Everything that the user does to the computer: fingers, the phone's keyboard, the bar of special keys, the shortcuts
 * and the keyboards and mice connected to the phone. They share what is down on the computer, so that a key or a button
 * held in two places only goes up when both let go of it, and nothing stays down when something interrupts the user.
 */
class SessionInput(
    private val stage: VideoStage,
    private val port: InputPort,
    private val host: InputHost,
) {
    private val modifiers = ModifierBar()
    private val ime = ImeCapture()
    private val keys = Held<Int>()
    private val keyboard = KeyboardController(modifiers, ime) { modifier ->
        KeyPositions.of(modifier).any { it in keys }
    }
    private val buttons = MouseButtons(port, keyboard, modifiers)

    private val physicalKeyboard = PhysicalKeyboard(
        port,
        keyboard,
        modifiers,
        keys,
        target = { host.target },
        onImmersiveShortcut = {
            releaseAll()
            host.onImmersiveShortcut()
        },
        onCtrlAltDel = host::onCtrlAltDel,
    )
    private val mouse = PhysicalMouse(
        stage,
        buttons,
        port,
        ::moveTo,
        target = { host.target },
        canPoint = { host.canPoint },
        isApp = host::isApp,
    )

    val touch = SessionTouch(stage, buttons, port, host, ::moveTo, mouseIsPressing = { mouse.isPressing })

    /** How many pixels a dp has: how far something has to move depends on it. */
    var density = 1f
        set(value) {
            field = value
            touch.density = value
            mouse.density = value
        }

    /** The stream whose frames the user sees, which gives a meaning to a point of the image. */
    private var stream: Stream? = null

    private data class Stream(val configId: Long, val width: Int, val height: Int)

    /** The bar of special keys shows what is really down. */
    val modifierModes: Map<KeyModifier, ModifierMode> get() = KeyModifier.entries.associateWith(modifiers::mode)

    /** Whether a finger drags with the left button. */
    val isDragging: Boolean
        get() = buttons.isHeldBy(MouseButton.LEFT, Holder.Gesture) ||
            buttons.isHeldBy(MouseButton.LEFT, Holder.ClickButton)

    /** The computer announced images of another size, or of another screen. */
    fun stream(configId: Long, width: Int, height: Int) {
        stream = Stream(configId, width, height)
    }

    // ---------------------------------------------------------------- the phone's keyboard and the special keys

    /** What the invisible text field has to show, and how many times it started over ([ImeCapture.generation]). */
    val imeText: String get() = ime.displayedValue()
    val imeGeneration: Int get() = ime.generation

    /** The field is a new one. */
    fun newImeField() = ime.reset()

    /** The phone's keyboard changed the field. Returns false if the change came too late to count. */
    fun imeChanged(value: String, compositionStart: Int, compositionEnd: Int, generation: Int): Boolean {
        if (host.target != InputTarget.COMPUTER) return false
        val events = keyboard.imeChanged(value, compositionStart, compositionEnd, generation) ?: return false
        events.forEach(port::send)
        return true
    }

    fun specialKey(code: Int) {
        if (host.target != InputTarget.COMPUTER) return
        val outcome = keyboard.specialKey(code)
        outcome.events.forEach(port::send)
        if (outcome.warning == KeyOutcome.Warning.CTRL_ALT_DEL) host.onCtrlAltDel()
    }

    fun tapModifier(modifier: KeyModifier, nowMs: Long) {
        if (host.target == InputTarget.COMPUTER) keyboard.tapModifier(modifier, nowMs).forEach(port::send)
    }

    fun longPressModifier(modifier: KeyModifier) {
        if (host.target == InputTarget.COMPUTER) keyboard.longPressModifier(modifier).forEach(port::send)
    }

    /** The phone's keyboard and the bar close: what was being typed goes, and no modifier stays down. */
    fun closeKeyboard() = keyboard.hideKeyboard().forEach(port::send)

    fun shortcut(shortcut: Shortcut) {
        if (host.target != InputTarget.COMPUTER) return
        (keyboard.finishTyping() + shortcut.inputs).forEach(port::send)
    }

    // ---------------------------------------------------------------- keyboards and mice connected to the phone

    /** Returns whether the key ends here. Otherwise it goes on to Android or to the dialog that is open. */
    fun onKey(event: HardwareKey): Boolean = physicalKeyboard.onKey(event)

    /** Returns whether the event ends here. Otherwise it goes on to the controls of the app. */
    fun onMouse(event: MouseEvent): Boolean = mouse.onEvent(event)

    fun onSideKey(device: Int, button: MouseButton, pressed: Boolean, atMs: Long) =
        mouse.onSideKey(device, button, pressed, atMs)

    /** Whether Android's pointer hides at this place of the screen. */
    fun hidesPointer(x: Float, y: Float): Boolean = mouse.hidesPointer(x, y)

    /** Moves the image under a pointer that stands next to a side of it. */
    fun moveAtEdge(nowMs: Long) {
        if (host.target == InputTarget.COMPUTER && host.canPoint) stage.moveAtEdge(nowMs)?.let(::moveTo)
    }

    /** A keyboard or a mouse is gone. */
    fun deviceRemoved(id: Int) {
        physicalKeyboard.removed(id)
        mouse.removed(id)
    }

    // ---------------------------------------------------------------- nothing stays down

    /**
     * Something takes the input away from the computer, or moves the image under the pointer: everything goes up. What
     * the user still holds means nothing until it is pressed again.
     */
    fun releaseAll() {
        touch.cancel()
        val held = !keys.isEmpty || !buttons.isEmpty || KeyModifier.entries.any(modifiers::isPressed)
        if (held) port.send(ClientInput.ReleaseAll)
        forget()
    }

    /** The connection is gone, and the host lets go of everything by itself. */
    fun disconnected() {
        touch.cancel()
        ime.reset()
        forget()
    }

    private fun forget() {
        physicalKeyboard.forget()
        mouse.forget()
        buttons.forget()
        modifiers.clear()
    }

    private fun moveTo(point: FramePoint) {
        val now = stream ?: return
        val x = point.x.toInt().coerceIn(0, now.width - 1)
        val y = point.y.toInt().coerceIn(0, now.height - 1)
        port.send(ClientInput.MoveTo(now.configId, x, y))
    }
}
