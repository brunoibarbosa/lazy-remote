package dev.lazyremote.client

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Runs the [ReconnectPolicy] (SPEC-002, "Token e reconexão no cliente"): a wait before each attempt, a deadline for
 * each one and a window counted from the drop, which interrupts the wait or the attempt under way.
 *
 * The [clock] is the monotonic one of the phone, which goes on counting while it sleeps.
 */
class Reconnector(private val policy: ReconnectPolicy, private val clock: Clock) {

    /**
     * [attempt] gives back the definitive result, or null to try again, and has to answer to cancellation (see
     * [abortable]). Returns null when the attempts or the window run out.
     *
     * [network] says whether the phone has a local network. It comes when the connection that dropped left by a network
     * of Android, and then no attempt starts without one: the one that waits starts as soon as a network comes back.
     * Without it there is no network to wait for. [onWaiting] tells when the network is what is being waited for.
     *
     * What [attempt] gives back is lost when its deadline passes at that moment: [late] says what it had got by then.
     */
    suspend fun <T : Any> run(
        detectedAtMs: Long,
        onAttempt: (Int) -> Unit,
        network: StateFlow<Boolean>? = null,
        onWaiting: (Boolean) -> Unit = {},
        late: () -> T? = { null },
        attempt: suspend () -> T?,
    ): T? {
        fun remainingMs() = policy.windowMs - (clock.monotonicMs() - detectedAtMs)
        return withTimeoutOrNull(remainingMs()) {
            var result: T? = null
            var number = 0
            for (waitMs in policy.delaysMs) {
                pause(waitMs, network, onWaiting)
                val left = remainingMs()
                if (left <= 0) break
                number += 1
                onAttempt(number)
                result = withTimeoutOrNull(minOf(policy.attemptTimeoutMs, left)) { attempt() } ?: late()
                if (result != null) break
            }
            result
        }
    }

    /** Waits [waitMs], or, when the local network is gone at any moment of it, until one comes back. */
    private suspend fun pause(waitMs: Long, network: StateFlow<Boolean>?, onWaiting: (Boolean) -> Unit) {
        if (network == null) return delay(waitMs)
        val lost = withTimeoutOrNull(waitMs) { network.first { !it } }
        if (lost == null && network.value) return
        onWaiting(true)
        try {
            network.first { it }
        } finally {
            onWaiting(false)
        }
    }
}
