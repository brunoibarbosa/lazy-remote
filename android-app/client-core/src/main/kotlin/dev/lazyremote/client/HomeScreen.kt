package dev.lazyremote.client

/** The warning of a different computer, with what its actions need. */
internal data class Doubt(
    val stranger: Identified,
    val expected: ComputerId,
    val action: WarningAction,
    val target: Target,
)

/**
 * What the first screen holds besides the list: its page, the address field, why a choice failed and the warning of a
 * different computer. It stays while the user chooses.
 */
internal class HomeScreen(private val computers: KnownComputers) {
    var page = HomePage.HOME
    var address = ""
    var failure: Failure? = null
    var doubt: Doubt? = null
    private var wasInSight = false

    /** To be told at each change whether the list is on screen. */
    fun noteInSight(isInSight: Boolean) {
        // The card of "Não respondeu" goes with the status of the row when the user leaves the screen (AC-21).
        if (wasInSight && !isInSight && failure?.cause == FailureCause.NO_ANSWER && failure?.computer != null) {
            failure = null
        }
        wasInSight = isInSight
    }

    /** "Esquecer computador": nothing on screen speaks of it any more. */
    fun forgot(id: ComputerId) {
        if (failure?.computer == id) failure = null
        if (doubt?.expected == id) doubt = null
    }

    fun view() = ConnectView.Home(page, address, failure, doubt?.let(::warningOf))

    private fun warningOf(asked: Doubt): Warning {
        val hasName = computers.find(asked.expected)?.name != null
        val name = computers.shownName(asked.expected).takeIf { hasName }
        return Warning(asked.stranger.address, name, asked.action)
    }
}
