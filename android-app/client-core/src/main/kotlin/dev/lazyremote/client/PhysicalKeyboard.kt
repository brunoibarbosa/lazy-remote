package dev.lazyremote.client

/** A key of a device connected to the phone, as Android reports it. */
data class HardwareKey(
    val device: Int,
    /** Android's number for the place of the key. */
    val scanCode: Int,
    val pressed: Boolean,
    /** Android repeats the press while the key is held. */
    val repeated: Boolean = false,
    /** Android took the key for itself after the press: the user may still be holding it. */
    val cancelled: Boolean = false,
)

/** Whose the keyboards and mice connected to the phone are at the moment. */
enum class InputTarget {
    COMPUTER,

    /** The dialog or the list that is open. */
    APP,

    /** Nobody's: the connection dropped. */
    NOBODY,
}

/**
 * The keyboards connected to the phone. Each key goes to the computer by its place on the keyboard, and Windows gives
 * it a meaning.
 *
 * What a key is for is decided when it goes down and stays until it goes up: a key pressed for a dialog doesn't end up
 * on the computer when the dialog closes, nor the other way round. A key that was already down when the computer became
 * the target, or whose press Android kept, means nothing until it is pressed again.
 */
class PhysicalKeyboard(
    private val port: InputPort,
    private val keyboard: KeyboardController,
    private val modifiers: ModifierBar,
    private val held: Held<Int>,
    private val target: () -> InputTarget,
    private val onImmersiveShortcut: () -> Unit,
    private val onCtrlAltDel: () -> Unit,
) {
    private data class Key(val device: Int, val position: Int)

    private enum class Role { COMPUTER, APP, NONE }

    /** Every key of the table that is down, sent or not. */
    private val down = mutableMapOf<Key, Role>()

    /** The number of the last press sent of each key. */
    private val presses = mutableMapOf<Int, Long?>()

    /** Returns whether the key ends here. Otherwise it goes on to Android or to the dialog. */
    fun onKey(event: HardwareKey): Boolean {
        val key = Key(event.device, KeyPositions.of(event.scanCode) ?: return false)
        val role = when {
            !event.pressed -> down.remove(key) ?: Role.NONE
            event.repeated -> down.getOrPut(key) { Role.NONE }
            else -> press(key).also { down[key] = it }
        }
        if (role == Role.COMPUTER) {
            if (!event.pressed) release(key, event.cancelled) else if (event.repeated) repeat(key.position)
        }
        return role != Role.APP
    }

    /** The device is gone: what only it held goes up. */
    fun removed(device: Int) {
        for (key in down.keys.filter { it.device == device }) {
            if (down.remove(key) == Role.COMPUTER) release(key, cancelled = false)
        }
    }

    /** The keys went up on the computer by other means. The ones still down mean nothing from now on. */
    fun forget() {
        held.clear()
        presses.clear()
        down.replaceAll { _, role -> if (role == Role.COMPUTER) Role.NONE else role }
    }

    private fun press(key: Key): Role {
        when (target()) {
            InputTarget.APP -> return Role.APP
            InputTarget.NOBODY -> return Role.NONE
            InputTarget.COMPUTER -> Unit
        }
        val position = key.position
        if (position in ENTERS && SHORTCUT.all { either -> either.any { it in held } }) {
            onImmersiveShortcut()
            return Role.NONE
        }
        if (position == KeyPositions.DELETE && keyboard.refusesDelete) {
            // It can still be down from before, if that release was lost on the way.
            release(key, cancelled = false)
            keyboard.refuseDelete().forEach(port::send)
            onCtrlAltDel()
            return Role.NONE
        }
        if (held.isHeldBy(position, Holder.Device(key.device))) {
            // The release was lost on the way.
            repeat(position)
            return Role.COMPUTER
        }
        keyboard.beforePosition(position).forEach(port::send)
        if (held.press(position, Holder.Device(key.device))) presses[position] = port.send(position, pressed = true)
        if (!KeyPositions.isModifier(position)) modifiers.serve(key)
        return Role.COMPUTER
    }

    /** On a slow network the repetitions would pile up and the key would go on acting after the user lets go of it. */
    private fun repeat(position: Int) {
        val confirmed = presses[position]?.let(port::isConfirmed) ?: false
        if (!confirmed || KeyPositions.isModifier(position)) return
        if (position == KeyPositions.DELETE && keyboard.refusesDelete) return
        keyboard.beforePosition(position).forEach(port::send)
        presses[position] = port.send(position, pressed = true)
    }

    private fun release(key: Key, cancelled: Boolean) {
        val position = key.position
        if (held.release(position, Holder.Device(key.device))) {
            presses.remove(position)
            // Windows opens a menu when `Alt` or `Win` goes up alone, which isn't what the user asked for.
            val covered = cancelled && position in MENU_KEYS && !keyboard.isDown(KeyModifier.CTRL)
            if (covered) port.send(KeyPositions.LEFT_CTRL, pressed = true)
            port.send(position, pressed = false)
            if (covered) port.send(KeyPositions.LEFT_CTRL, pressed = false)
        }
        modifiers.served(key).forEach(port::send)
    }

    private fun InputPort.send(position: Int, pressed: Boolean): Long? =
        send(ClientInput.Position(position, pressed))

    private companion object {
        val ENTERS = setOf(KeyPositions.ENTER, KeyPositions.KEYPAD_ENTER)

        /** What has to be down for `Enter` to change the immersive mode. AltGr types symbols: it isn't `Alt` here. */
        val SHORTCUT = listOf(
            KeyPositions.of(KeyModifier.CTRL),
            setOf(KeyPositions.LEFT_ALT),
            KeyPositions.of(KeyModifier.SHIFT),
        )

        val MENU_KEYS = KeyPositions.of(KeyModifier.ALT) + KeyPositions.of(KeyModifier.WIN)
    }
}
