package dev.lazyremote.client

import dev.lazyremote.protocol.AuthRejectReason
import dev.lazyremote.protocol.CloseReason

/** Estados do cliente Android (ADR-0007). */
enum class SessionState { IDLE, PAIRING, CONNECTING, ACTIVE, RECONNECTING, ENDED }

/** Eventos que movem a máquina de estados. */
sealed interface SessionEvent {
    data class AddressConfirmed(val address: String) : SessionEvent
    data class PinConfirmed(val pin: String) : SessionEvent

    /** A computer that authorized this phone is chosen: it is entered without a PIN. */
    data class AuthorizedConnect(val address: String) : SessionEvent
    data class Accepted(val token: ByteArray) : SessionEvent
    data class Rejected(val reason: AuthRejectReason) : SessionEvent

    /** Only a computer that didn't authorize this phone answered an entry without PIN (SPEC-011). */
    data object PinNeeded : SessionEvent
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

    /** The connection started without a PIN screen, so cancelling it has none to return to. */
    private var withoutPinScreen = false

    /** Volta ao início depois de um encerramento ou de um computador diferente (ADR-0007). */
    fun reset() {
        state = SessionState.IDLE
        address = null
        token = null
        lastReject = null
        withoutPinScreen = false
    }

    /**
     * Whether [event] means anything in the present state. It can come late: a tap on a screen that is going away, or
     * the answer to something that the user gave up.
     */
    fun takes(event: SessionEvent): Boolean = when (event) {
        is SessionEvent.AddressConfirmed -> state == SessionState.IDLE
        is SessionEvent.AuthorizedConnect -> state == SessionState.IDLE || state == SessionState.ENDED
        is SessionEvent.PinConfirmed -> state == SessionState.PAIRING
        SessionEvent.PinNeeded -> state == SessionState.CONNECTING
        SessionEvent.Cancelled -> state == SessionState.PAIRING || state == SessionState.CONNECTING
        is SessionEvent.Accepted, is SessionEvent.Rejected, SessionEvent.FingerprintMismatch ->
            state == SessionState.CONNECTING || state == SessionState.RECONNECTING
        SessionEvent.ConnectionLost -> state == SessionState.CONNECTING || state == SessionState.ACTIVE
        SessionEvent.Resumed -> state == SessionState.RECONNECTING
        is SessionEvent.Ended ->
            state == SessionState.CONNECTING || state == SessionState.ACTIVE || state == SessionState.RECONNECTING
    }

    /** What the present state doesn't take changes nothing. */
    fun on(event: SessionEvent): SessionState {
        if (takes(event)) state = after(event)
        return state
    }

    private fun after(event: SessionEvent): SessionState = when (event) {
        is SessionEvent.AddressConfirmed -> {
            address = event.address
            SessionState.PAIRING
        }
        is SessionEvent.PinConfirmed -> {
            withoutPinScreen = false
            SessionState.CONNECTING
        }
        SessionEvent.PinNeeded -> SessionState.PAIRING
        is SessionEvent.AuthorizedConnect -> {
            address = event.address
            token = null
            lastReject = null
            withoutPinScreen = true
            SessionState.CONNECTING
        }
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
                        AuthRejectReason.PIN_REQUIRED,
                    ) -> SessionState.PAIRING
                else -> state
            }
        }
        SessionEvent.Cancelled ->
            if (state == SessionState.PAIRING || withoutPinScreen) SessionState.IDLE else SessionState.PAIRING
        SessionEvent.ConnectionLost ->
            if (state == SessionState.ACTIVE) SessionState.RECONNECTING else SessionState.IDLE
        SessionEvent.FingerprintMismatch -> {
            token = null
            SessionState.IDLE
        }
        SessionEvent.Resumed -> SessionState.ACTIVE
        is SessionEvent.Ended -> {
            token = null
            SessionState.ENDED
        }
    }
}
