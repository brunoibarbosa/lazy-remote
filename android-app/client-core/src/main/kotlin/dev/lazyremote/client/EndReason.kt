package dev.lazyremote.client

import dev.lazyremote.protocol.CloseReason

/** Why a session, or the attempt to start one, ended for good (SPEC-006, "Cliente (Android)"). */
enum class EndReason(
    /** What goes with it to the [SessionMachine], or null for a connection that was lost. */
    val closeReason: CloseReason?,
) {
    ENDED_BY_CLIENT(CloseReason.ENDED_BY_CLIENT),
    ENDED_BY_HOST(CloseReason.ENDED_BY_HOST),
    HOST_SHUTDOWN(CloseReason.HOST_SHUTDOWN),
    CONNECTION_LOST(null),
    PROTOCOL_ERROR(CloseReason.PROTOCOL_ERROR),
    VERSION_INCOMPATIBLE(CloseReason.VERSION_INCOMPATIBLE),
    NO_COMMON_CODEC(CloseReason.NO_COMMON_CODEC);

    /** The two programs cannot work together as they are, so the only way out is the first screen. */
    val isIncompatible: Boolean get() = this == VERSION_INCOMPATIBLE || this == NO_COMMON_CODEC

    internal companion object {
        /** `replaced` says nothing of its own: the connection is lost. */
        fun of(reason: CloseReason): EndReason = entries.firstOrNull { it.closeReason == reason } ?: CONNECTION_LOST
    }
}
