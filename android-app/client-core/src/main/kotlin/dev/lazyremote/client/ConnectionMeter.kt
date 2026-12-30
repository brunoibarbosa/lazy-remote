package dev.lazyremote.client

/** How soon the computer answers. */
enum class ConnectionQuality { GOOD, SLOW }

/** Measures how soon the computer answers each `Ping`. The caller sends one every second. */
class ConnectionMeter {
    /** [isFirst] while the phone is still opening the session, and may itself be late. */
    private class Sent(val id: Long, val atMs: Long, val isFirst: Boolean, var answerMs: Long? = null)

    private val last = ArrayDeque<Sent>()
    private var count = 0

    /** Null until the first answer. */
    var quality: ConnectionQuality? = null
        private set

    fun sent(id: Long, nowMs: Long) {
        last += Sent(id, nowMs, isFirst = count++ < FIRST)
        if (last.size > COUNT) last.removeFirst()
        if (quality != null) judge(nowMs)
    }

    fun answered(id: Long, nowMs: Long) {
        val ping = last.firstOrNull { it.id == id && it.answerMs == null } ?: return
        ping.answerMs = nowMs - ping.atMs
        judge(nowMs)
    }

    /** Another connection. */
    fun reset() {
        last.clear()
        count = 0
        quality = null
    }

    private fun judge(nowMs: Long) {
        val times = last.mapNotNull {
            val ms = it.answerMs ?: (nowMs - it.atMs)
            // A late one without an answer counts too, so a connection that stops is slow before it drops.
            val counts = if (ms > SLOW_MS) !it.isFirst else it.answerMs != null
            ms.takeIf { counts }
        }.sorted()
        // Of two in the middle, the best one: a single bad moment isn't a slow connection.
        val medianMs = times.getOrNull((times.size - 1) / 2) ?: return
        quality = when {
            medianMs > SLOW_MS -> ConnectionQuality.SLOW
            medianMs < GOOD_MS -> ConnectionQuality.GOOD
            else -> quality ?: ConnectionQuality.GOOD
        }
    }

    private companion object {
        const val COUNT = 5
        const val FIRST = 2
        const val SLOW_MS = 150L

        /** Lower than the limit above, so that the text doesn't change back and forth. */
        const val GOOD_MS = 100L
    }
}
