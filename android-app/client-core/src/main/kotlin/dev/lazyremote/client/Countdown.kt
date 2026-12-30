package dev.lazyremote.client

import kotlinx.coroutines.delay

/**
 * Tells how many seconds are left of [durationMs], rounded up, each time that the number changes, and zero at the end.
 * [clock] has to be the one that goes on while the phone sleeps: a coroutine that waits doesn't.
 */
suspend fun countdown(clock: Clock, durationMs: Long, onSeconds: (Int) -> Unit) {
    val endsAtMs = clock.monotonicMs() + durationMs
    while (true) {
        val leftMs = endsAtMs - clock.monotonicMs()
        if (leftMs <= 0) return onSeconds(0)
        val seconds = (leftMs + 999) / 1_000
        onSeconds(seconds.toInt())
        delay(leftMs - (seconds - 1) * 1_000)
    }
}
