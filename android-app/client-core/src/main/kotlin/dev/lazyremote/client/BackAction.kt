package dev.lazyremote.client

/** What Android's Back does inside the app. */
enum class BackAction {
    /** Leave the PIN screen, keeping the address. */
    EDIT_ADDRESS,

    /** Stop the connection attempt and return to the PIN. */
    CANCEL_CONNECTING,

    /** Ask before ending the session: the gesture can be accidental, so it never ends it by itself. */
    CONFIRM_END,

    /** Leave the ended session, like the action of that screen. */
    LEAVE_ENDED,
}

/** The action for [state], or null when Back belongs to the system, which leaves the app. */
fun backAction(state: SessionState): BackAction? = when (state) {
    SessionState.IDLE -> null
    SessionState.PAIRING -> BackAction.EDIT_ADDRESS
    SessionState.CONNECTING -> BackAction.CANCEL_CONNECTING
    SessionState.ACTIVE, SessionState.RECONNECTING -> BackAction.CONFIRM_END
    SessionState.ENDED -> BackAction.LEAVE_ENDED
}
