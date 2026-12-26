package dev.lazyremote.client

/** A keyboard or a mouse connected to the phone. */
data class ConnectedDevice(
    /** The same every time that the device is connected. */
    val key: String,
    val keyboard: Boolean,
    val mouse: Boolean,
    /** Android takes it for a keyboard, and keeps its own closed, also when it counts only as a mouse. */
    val presentsKeyboard: Boolean = keyboard,
) {
    companion object {
        /**
         * What an input device is for the session, or null if it is neither a keyboard with letters nor a mouse that was
         * connected to the phone. [sources] and [keyboardType] are the numbers of Android's `InputDevice`.
         */
        fun of(key: String, name: String?, external: Boolean, sources: Int, keyboardType: Int): ConnectedDevice? {
            val presentsKeyboard = sources.has(SOURCE_KEYBOARD) && keyboardType == KEYBOARD_WITH_LETTERS
            // Some mice present themselves as a keyboard with letters too, and only the name tells them apart.
            val isOnlyMouse = presentsKeyboard && saysMouse(name)
            val keyboard = presentsKeyboard && !isOnlyMouse
            val mouse = isOnlyMouse || sources.has(SOURCE_MOUSE) || sources.has(SOURCE_TOUCHPAD)
            return ConnectedDevice(key, keyboard, mouse, presentsKeyboard).takeIf { external && (keyboard || mouse) }
        }

        /** SPEC-008 AC-20. Linux can add `Keyboard` to the name of that part of a device that has more than one. */
        private fun saysMouse(name: String?): Boolean {
            val given = name.orEmpty().lowercase().trimEnd().removeSuffix("keyboard")
            return "mouse" in given && "keyboard" !in given && "teclado" !in given
        }

        private fun Int.has(source: Int): Boolean = this and source == source

        private const val SOURCE_KEYBOARD = 0x0000_0101
        private const val SOURCE_MOUSE = 0x0000_2002
        private const val SOURCE_TOUCHPAD = 0x0010_0008
        private const val KEYBOARD_WITH_LETTERS = 2
    }
}

/**
 * Whether the session shows only the video, and what the keyboards and mice connected to the phone have to do with it.
 *
 * A wireless mouse can turn itself off when it is idle. The mode ends when the last device goes away, so that the user
 * isn't left without controls, and comes back with the next one. It never comes back by itself after the user left it.
 */
class ImmersiveMode(
    /** The user wants the mode to begin by itself whenever there is a keyboard or a mouse. */
    private val automatic: Boolean,
) {
    var isOn = false
        private set

    private var connected = emptyMap<String, ConnectedDevice>()

    /** Every device that was connected during the session. */
    private val known = mutableSetOf<String>()

    /** The ones that the user doesn't need to be told about any more. */
    private val told = mutableSetOf<String>()
    private var leftByUser = false
    private var endedWithDevice = false

    /** The mode has to begin as soon as nothing is in the way. */
    private var wanted = false

    val hasKeyboard: Boolean get() = connected.values.any { it.keyboard }

    /** Whether Android has a reason not to open its own keyboard. */
    val presentsKeyboard: Boolean get() = connected.values.any { it.presentsKeyboard }

    /** What [device] is now, with all its parts that arrived so far, or null if it is gone. */
    fun current(device: ConnectedDevice): ConnectedDevice? = connected[device.key]

    fun enter() {
        told += connected.keys
        isOn = true
        leftByUser = false
        endedWithDevice = false
        wanted = false
    }

    /** The user left the mode. */
    fun leave() {
        isOn = false
        leftByUser = true
        endedWithDevice = false
        wanted = false
    }

    /** Begins the mode if it was only waiting for this moment. Returns whether it did. */
    fun enterIfWanted(): Boolean = wanted.also { if (it) enter() }

    /** The user had the time to read about [devices]. */
    fun told(devices: Collection<ConnectedDevice>) {
        told += devices.map { it.key }
    }

    /** What is connected now. Returns the devices to tell the user about, among the ones that have just arrived. */
    fun devices(now: Collection<ConnectedDevice>): Set<ConnectedDevice> {
        val next = now.groupBy { it.key }.mapValues { (key, parts) ->
            val keyboard = parts.any { it.keyboard }
            ConnectedDevice(key, keyboard, parts.any { it.mouse }, parts.any { it.presentsKeyboard })
        }
        val arrived = next.values.filter { it.key !in connected }
        val hasNew = arrived.count { known.add(it.key) } > 0
        val lostAll = connected.isNotEmpty() && next.isEmpty()
        connected = next
        if (lostAll) {
            endedWithDevice = endedWithDevice || isOn
            isOn = false
            wanted = false
        } else if (!isOn && arrived.isNotEmpty()) {
            wanted = wanted || endedWithDevice || (automatic && (hasNew || !leftByUser))
        }
        // With the mode on, or about to be, there is nothing to offer.
        if (isOn || wanted || automatic) told(arrived)
        return arrived.filterTo(mutableSetOf()) { it.key !in told }
    }
}
