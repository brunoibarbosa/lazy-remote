package dev.lazyremote.client

/** Who can keep a key or a button down. */
sealed interface Holder {
    /** The finger that drags, over the video or on the trackpad. */
    data object Gesture : Holder

    /** The buttons "Clique esquerdo" and "Clique direito" of the session's screen. */
    data object ClickButton : Holder

    /** A keyboard, a mouse or a touchpad connected to the phone. */
    data class Device(val id: Int) : Holder
}

/**
 * What is down on the computer and who holds it. The same button can be down in two places: it goes down with the first
 * one and up only when the last one lets go.
 */
class Held<T> {
    private val holders = linkedMapOf<T, MutableSet<Holder>>()

    /** What is down, in the order in which it went down. */
    val items: Set<T> get() = holders.keys.toSet()

    val isEmpty: Boolean get() = holders.isEmpty()

    operator fun contains(item: T): Boolean = item in holders

    fun isHeldBy(item: T, holder: Holder): Boolean = holders[item]?.contains(holder) == true

    fun isHeldBy(holder: Holder): Boolean = holders.values.any { holder in it }

    /** Returns whether it has to go down on the computer. */
    fun press(item: T, holder: Holder): Boolean {
        val first = item !in holders
        holders.getOrPut(item) { mutableSetOf() } += holder
        return first
    }

    /** Returns whether it has to go up on the computer: [holder] had it, and was the last one. */
    fun release(item: T, holder: Holder): Boolean {
        val who = holders[item] ?: return false
        if (!who.remove(holder) || who.isNotEmpty()) return false
        holders.remove(item)
        return true
    }

    /** What [holder] was holding goes. Returns what has to go up on the computer. */
    fun release(holder: Holder): List<T> = holders.keys.toList().filter { release(it, holder) }

    /** Everything went up on the computer by other means. */
    fun clear() = holders.clear()
}
