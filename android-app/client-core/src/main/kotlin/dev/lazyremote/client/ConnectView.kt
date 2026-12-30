package dev.lazyremote.client

/** What the [ConnectFlow] has on screen, as data: the app writes the texts and draws. */
sealed interface ConnectView {
    /** No session and no attempt: a page of the first screen, with what stays over it. */
    data class Home(
        val page: HomePage,
        /** What is in the field of "Digitar endereço". */
        val address: String,
        val failure: Failure?,
        val warning: Warning?,
    ) : ConnectView

    /** The PIN screen. [computer] is the name of the computer, or else its address. */
    data class Pin(
        val computer: String,
        val line: PinLine?,
        val digits: String,
        val problem: PinProblem?,
        /** How much longer the computer takes no PIN, or 0. */
        val lockoutSeconds: Int,
        /** Where Back goes. */
        val back: HomePage,
    ) : ConnectView

    /** "Conectando ao computador…", with "Cancelar". */
    data class Connecting(val computer: String) : ConnectView

    data class InSession(
        val computer: String,
        /** What the question before ending the session says. */
        val endText: ReturnText,
        /** Null while the session is connected. */
        val reconnecting: Reconnecting?,
    ) : ConnectView

    data class Ended(
        val computer: String,
        val reason: EndReason,
        /** What a lost connection says about coming back; null for the other reasons. */
        val returnText: ReturnText?,
    ) : ConnectView
}

/** The way back to a session: the attempt under way, of how many, and whether it waits for the network. */
data class Reconnecting(val attempt: Int, val total: Int, val isWaitingForNetwork: Boolean)

/** The first line of the PIN screen (SPEC-002, "Tela PIN"; SPEC-011, "Aplicativo"). */
enum class PinLine { FIRST_CONNECTION_TO_ADDRESS, FIRST_CONNECTION_TO_COMPUTER, NEW_PIN_ASKED }

/** What was wrong with the PIN. [LOCKED_OUT] only comes without a time to count down. */
enum class PinProblem { WRONG_PIN, EXPIRED_PIN, LOCKED_OUT }

/** Why connecting did not work: under the row of [computer] on the list, or else at the field of the address. */
data class Failure(val cause: FailureCause, val computer: ComputerId?)

enum class FailureCause { BAD_ADDRESS, NO_ANSWER, SESSION_BUSY }

/** An unknown computer answered at [address] (SPEC-002, "Aviso de computador diferente"). */
data class Warning(
    val address: String,
    /** The computer that was expected, when it has a name; the text without a name cites only [address]. */
    val computerName: String?,
    val action: WarningAction,
)

/** The action of the warning besides "Cancelar": `Esquecer e parear de novo` or `Parear mesmo assim`. */
enum class WarningAction { FORGET_AND_PAIR, PAIR_ANYWAY }
