package dev.lazyremote.client

/**
 * The waits that computers asked after wrong PINs. Each belongs to the computer where the PIN was wrong: it goes on
 * when the user comes back to it, and another computer does not show it (SPEC-002, "Casos-limite").
 */
internal class Lockouts(private val clock: Clock) {
    private class Wait(val address: String, val endsAtMs: Long)

    private val waits = mutableMapOf<ComputerId, Wait>()

    fun start(computer: Identified, durationMs: Long) {
        waits[computer.id] = Wait(computer.address, clock.monotonicMs() + durationMs)
    }

    /** How much longer the PIN screen of [target] has to wait, or 0. */
    fun leftMs(target: Target): Long {
        val computer = target.computer
        // Until the certificate tells who it is, the address does.
        val wait = if (computer != null) waits[computer.id] else waits.values.find { it.address in target.addresses }
        return maxOf(0, (wait?.endsAtMs ?: 0) - clock.monotonicMs())
    }
}
