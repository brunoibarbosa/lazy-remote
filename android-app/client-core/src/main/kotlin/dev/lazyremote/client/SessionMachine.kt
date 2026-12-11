package dev.lazyremote.client

import dev.lazyremote.protocol.AuthRejectReason
import dev.lazyremote.protocol.CloseReason

/** Estados do cliente Android (ADR-0007). */
enum class SessionState { IDLE, PAIRING, CONNECTING, ACTIVE, RECONNECTING, ENDED }

/** Eventos que movem a máquina de estados. */
sealed interface SessionEvent {
    data class AddressConfirmed(val address: String) : SessionEvent
    data class PinConfirmed(val pin: String) : SessionEvent
    data class Accepted(val token: ByteArray) : SessionEvent
    data class Rejected(val reason: AuthRejectReason) : SessionEvent
    data object Cancelled : SessionEvent
    data object ConnectionLost : SessionEvent
    /** O certificado do host difere do fixado (SPEC-002). */
    data object FingerprintMismatch : SessionEvent
    data object Resumed : SessionEvent
    data class Ended(val reason: CloseReason? = null) : SessionEvent
}

/**
 * Máquina de estados do cliente conforme ADR-0007:
 * Idle → Pairing → Connecting → Active → Reconnecting → Active/Ended.
 *
 * Não é thread-safe: o dono a usa em um único dispatcher.
 */
class SessionMachine {
    var state: SessionState = SessionState.IDLE
        private set
    var address: String? = null
        private set
    var token: ByteArray? = null
        private set
    var lastReject: AuthRejectReason? = null
        private set

    /** Volta ao início depois de um encerramento ou de um computador diferente (ADR-0007). */
    fun reset() {
        state = SessionState.IDLE
        address = null
        token = null
        lastReject = null
    }

    fun on(event: SessionEvent): SessionState {
        state = when (event) {
            is SessionEvent.AddressConfirmed -> {
                address = event.address
                SessionState.PAIRING
            }
            is SessionEvent.PinConfirmed -> SessionState.CONNECTING
            is SessionEvent.Accepted -> {
                token = event.token.copyOf()
                lastReject = null
                SessionState.ACTIVE
            }
            is SessionEvent.Rejected -> {
                lastReject = event.reason
                when {
                    state == SessionState.RECONNECTING && event.reason == AuthRejectReason.TOKEN_INVALID ->
                        SessionState.ENDED
                    event.reason == AuthRejectReason.SESSION_BUSY -> SessionState.IDLE
                    state == SessionState.CONNECTING &&
                        event.reason in setOf(
                            AuthRejectReason.PIN_INVALID,
                            AuthRejectReason.PIN_EXPIRED,
                            AuthRejectReason.LOCKED_OUT,
                        ) -> SessionState.PAIRING
                    else -> state
                }
            }
            SessionEvent.Cancelled -> when (state) {
                SessionState.PAIRING -> SessionState.IDLE
                SessionState.CONNECTING -> SessionState.PAIRING
                else -> state
            }
            SessionEvent.ConnectionLost -> when (state) {
                SessionState.ACTIVE -> SessionState.RECONNECTING
                SessionState.CONNECTING -> SessionState.IDLE
                else -> state
            }
            SessionEvent.FingerprintMismatch -> when (state) {
                SessionState.CONNECTING, SessionState.RECONNECTING -> {
                    token = null
                    SessionState.IDLE
                }
                else -> state
            }
            SessionEvent.Resumed -> if (state == SessionState.RECONNECTING) SessionState.ACTIVE else state
            is SessionEvent.Ended -> {
                token = null
                SessionState.ENDED
            }
        }
        return state
    }
}
