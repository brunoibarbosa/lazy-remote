package dev.lazyremote.client

import dev.lazyremote.protocol.AuthRejectReason
import dev.lazyremote.protocol.PIN_LENGTH
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * The state of the PIN screen: what is typed, what the computer said of it and how long it takes no PIN (SPEC-002,
 * "Tela PIN" and "Erros"). The waits of the computers are remembered from one choice to the next.
 */
internal class PinScreen(
    private val scope: CoroutineScope,
    private val clock: Clock,
    /** The number on screen changed. */
    private val onTick: () -> Unit,
) {
    private val lockouts = Lockouts(clock)
    private var digits = ""
    private var problem: PinProblem? = null
    private var isNewPinAsked = false
    private var lockoutSeconds = 0
    private var ticking: Job? = null

    fun type(value: String) {
        if (value.length > PIN_LENGTH || value.any { it !in '0'..'9' }) return
        digits = value
        problem = null
    }

    /** The six digits, while the computer of [target] takes a PIN; otherwise null. */
    fun toSend(target: Target): String? = digits.takeIf { it.length == PIN_LENGTH && lockouts.leftMs(target) == 0L }

    /** The PIN left: nothing is said of it until the answer comes. */
    fun sent() {
        problem = null
        stopCountdown()
    }

    /** The attempt was given up: the digits are typed again. */
    fun erase() {
        digits = ""
        problem = null
    }

    /** What the computer answered that brings the user back here. */
    fun refused(reason: AuthRejectReason, retryAfterMs: Long, computer: Identified?) {
        digits = ""
        when (reason) {
            AuthRejectReason.PIN_INVALID -> problem = PinProblem.WRONG_PIN
            AuthRejectReason.PIN_EXPIRED -> problem = PinProblem.EXPIRED_PIN
            AuthRejectReason.PIN_REQUIRED -> isNewPinAsked = true
            AuthRejectReason.LOCKED_OUT -> {
                if (retryAfterMs > 0 && computer != null) lockouts.start(computer, retryAfterMs)
                problem = PinProblem.LOCKED_OUT.takeIf { retryAfterMs <= 0 }
            }
            // These lead elsewhere.
            AuthRejectReason.SESSION_BUSY, AuthRejectReason.TOKEN_INVALID -> Unit
        }
    }

    /** Counts down what is left of the wait of the computer of [target], if anything. */
    fun countDown(target: Target) {
        stopCountdown()
        val leftMs = lockouts.leftMs(target)
        if (leftMs <= 0) return
        ticking = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            countdown(clock, leftMs) {
                lockoutSeconds = it
                onTick()
            }
        }
    }

    /** The choice is over, and the next one starts with nothing typed and nothing said. */
    fun clear() {
        erase()
        isNewPinAsked = false
        stopCountdown()
    }

    private fun stopCountdown() {
        ticking?.cancel()
        ticking = null
        lockoutSeconds = 0
    }

    fun view(target: Target, computers: KnownComputers) = ConnectView.Pin(
        computer = target.name(computers),
        line = if (isNewPinAsked) PinLine.NEW_PIN_ASKED else target.firstConnectionLine(computers),
        digits = digits,
        problem = problem,
        lockoutSeconds = lockoutSeconds,
        back = target.from,
    )
}
