package dev.lazyremote.client

import java.time.Instant
import java.time.ZoneId

/** The situation of a computer on the home screen (SPEC-012, "Lista de computadores"). */
enum class RowStatus { SEARCHING, AVAILABLE, OUT_OF_REACH, NO_ANSWER }

/** When a computer was last seen, by the phone's calendar. */
sealed interface LastSeen {
    data class Today(val hour: Int, val minute: Int) : LastSeen
    data object Yesterday : LastSeen
    data class Date(val day: Int, val month: Int) : LastSeen
    data class FullDate(val day: Int, val month: Int, val year: Int) : LastSeen
}

/** A line of the list of computers. [lastSeen] is null when the phone has no date for it. */
data class ComputerRow(val id: ComputerId, val name: String, val status: RowStatus, val lastSeen: LastSeen?)

private const val SEARCHING_MS = 2_000L
private const val AVAILABLE_MS = 10_000L
private const val MINUTE_MS = 60_000L

/**
 * What the home screen says of each known computer. [clock] measures the waits; [wallClock] and [zone] give the dates
 * on screen. For the main thread only.
 */
class ComputerList(
    private val computers: KnownComputers,
    private val clock: Clock,
    private val wallClock: () -> Long,
    private val zone: () -> ZoneId,
) {
    /** When each computer last answered the search, by [clock]. */
    private val answeredAt = mutableMapOf<ComputerId, Long>()

    /** Null until the phone says. */
    private var hasLocalNetwork: Boolean? = null

    /** When the screen came up or the network came back, whichever was last. */
    private var searchingSince: Long? = null

    private var unanswered: ComputerId? = null

    /** The order on screen, kept while it is open, so that nothing moves from under the finger. */
    private var order = emptyList<ComputerId>()

    /** The home screen came up. */
    fun appeared() {
        order = computers.all().map { it.id }
        searchingSince = clock.monotonicMs()
    }

    /** The home screen went away. */
    fun left() {
        unanswered = null
    }

    fun networkChanged(hasLocalNetwork: Boolean) {
        if (hasLocalNetwork && this.hasLocalNetwork == false) networkReturned()
        this.hasLocalNetwork = hasLocalNetwork
    }

    fun networkReturned() {
        searchingSince = clock.monotonicMs()
    }

    /** An answer to the search, which also counts as seeing the computer. */
    fun answered(id: ComputerId) {
        answeredAt[id] = clock.monotonicMs()
        // The screen shows the minute: writing the same one again at each answer would be a waste of the disk.
        val seenAt = computers.find(id)?.lastSeenAt
        if (seenAt == null || seenAt / MINUTE_MS != wallClock() / MINUTE_MS) computers.seen(id)
    }

    /** What the last attempt left on a row goes. */
    fun attemptStarted() {
        unanswered = null
    }

    /** The attempt to reach [id] failed for lack of an answer. */
    fun noAnswer(id: ComputerId) {
        unanswered = id
    }

    fun rows(): List<ComputerRow> {
        val all = computers.all()
        val now = wallClock()
        val zone = zone()
        return all
            // Whoever the screen didn't have when it came up goes last.
            .sortedBy { computer -> order.indexOf(computer.id).let { if (it < 0) order.size else it } }
            .map { computer ->
                val seen = computer.lastSeenAt?.let { lastSeen(it, now, zone) }
                ComputerRow(computer.id, shownName(computer, all), status(computer.id), seen)
            }
    }

    /** How long until a row changes by itself, or null if none will. */
    fun nextChangeInMs(): Long? {
        val rows = rows()
        val waits = rows.mapNotNull { row ->
            when (row.status) {
                RowStatus.SEARCHING -> msLeft(searchingSince, SEARCHING_MS)
                RowStatus.AVAILABLE -> msLeft(answeredAt[row.id], AVAILABLE_MS)
                RowStatus.OUT_OF_REACH, RowStatus.NO_ANSWER -> null
            }
        }
        // The words about a date change with the day.
        val midnight = if (rows.any { it.lastSeen != null }) msToMidnight() else null
        return (waits + listOfNotNull(midnight)).minOrNull()
    }

    private fun status(id: ComputerId): RowStatus = when {
        unanswered == id -> RowStatus.NO_ANSWER
        hasLocalNetwork != true -> RowStatus.OUT_OF_REACH
        msLeft(answeredAt[id], AVAILABLE_MS) > 0 -> RowStatus.AVAILABLE
        msLeft(searchingSince, SEARCHING_MS) > 0 -> RowStatus.SEARCHING
        else -> RowStatus.OUT_OF_REACH
    }

    /** What is left of [durationMs] counted from [since], or zero. */
    private fun msLeft(since: Long?, durationMs: Long): Long =
        if (since == null) 0 else maxOf(0, since + durationMs - clock.monotonicMs())

    private fun msToMidnight(): Long {
        val zone = zone()
        val now = wallClock()
        val tomorrow = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().plusDays(1)
        return tomorrow.atStartOfDay(zone).toInstant().toEpochMilli() - now
    }
}

/** A date ahead of today, left by a clock that was set back since, shows as it is. */
private fun lastSeen(at: Long, now: Long, zone: ZoneId): LastSeen {
    val seen = Instant.ofEpochMilli(at).atZone(zone)
    val day = seen.toLocalDate()
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    return when {
        day == today -> LastSeen.Today(seen.hour, seen.minute)
        day == today.minusDays(1) -> LastSeen.Yesterday
        day.year == today.year -> LastSeen.Date(day.dayOfMonth, day.monthValue)
        else -> LastSeen.FullDate(day.dayOfMonth, day.monthValue, day.year)
    }
}
