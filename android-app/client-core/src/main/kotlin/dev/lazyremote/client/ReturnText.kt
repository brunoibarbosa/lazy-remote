package dev.lazyremote.client

/** What a text about the end of a session says about coming back to the computer. */
enum class ReturnText {
    /** A new PIN is needed. */
    NEW_PIN,

    /** The computer authorized this phone, so it comes back without one. */
    WITHOUT_PIN,

    /** The computer ended the session: nothing is said about a PIN. */
    SESSION_OVER,
}

/** For the question before ending a session. */
fun endDialogText(authorized: Boolean): ReturnText = if (authorized) ReturnText.WITHOUT_PIN else ReturnText.NEW_PIN

/**
 * For a lost connection. When the attempts to return run out, the session only dropped; when the computer
 * refused the token instead, it ended the session on purpose, and coming back may not be allowed.
 */
fun connectionLostText(authorized: Boolean, attemptsExhausted: Boolean): ReturnText = when {
    !authorized -> ReturnText.NEW_PIN
    attemptsExhausted -> ReturnText.WITHOUT_PIN
    else -> ReturnText.SESSION_OVER
}
