package dev.lazyremote.client

import dev.lazyremote.protocol.Message
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** An attempt with a known computer doesn't fail before this, which gives the search time to answer. */
internal const val KNOWN_MINIMUM_MS = 2_000L

/** The wait before each question of an attempt with a known computer: it asks at 0, 0.5 and 1.5 s. */
private val ASK_WAITS_MS = listOf(0L, 500L, 1_000L)

/** How many addresses of the search an attempt takes, besides the ones it starts with. */
private const val MAX_FOUND_ADDRESSES = 4

/** A connection in which the computer proved who it is. Nothing of the protocol was sent yet. */
interface Link : Connection {
    val computer: ComputerId
    val address: String

    /** The way it really left by: Android can refuse the one that was asked, and then it is the default. */
    val route: Route

    /** The next message, or null at the end. */
    fun receive(): Message?

    fun setReadTimeout(ms: Int)
}

/** What is decided about a connection in the middle of TLS, before the key of the phone leaves. */
sealed interface Verdict {
    data class GoOn(val keyAlias: String?) : Verdict

    data object Stop : Verdict
}

/** Opens connections to computers. */
fun interface Dialer {
    /**
     * TCP and TLS to [address] by [route]. [judge] is asked once, from any thread, after the computer proved its
     * certificate; on `Stop` the phone answers TLS without a key, the connection closes and this fails. Cancelling
     * closes the connection.
     */
    suspend fun open(address: String, route: Route, connectTimeoutMs: Int, judge: (ComputerId) -> Verdict): Link
}

/** What a race looks for, and where. The addresses are written as [HostAddress.toString] does. */
sealed interface Goal {
    val addresses: List<String>

    /** The computer chosen on the list, to connect again, bound to the PIN screen or of the session that dropped. */
    data class Known(val id: ComputerId, override val addresses: List<String>, val warnsAt: Set<String>) : Goal

    /** Addresses typed or read from a QR Code. */
    data class Chosen(override val addresses: List<String>, val hasPin: Boolean) : Goal

    /** The PIN screen bound to a computer that this phone doesn't know yet. */
    data class Bound(val id: ComputerId, override val addresses: List<String>) : Goal
}

/** How a race ended. */
sealed interface RaceResult {
    class Won(val link: Link) : RaceResult

    /** An unknown computer answered where a known one was expected: the warning. */
    class Stranger(val address: String, val id: ComputerId) : RaceResult

    /** Without a PIN, only a known computer that didn't authorize this phone answered. */
    class NeedsPin(val id: ComputerId, val address: String) : RaceResult

    data object NoAnswer : RaceResult
}

/** A computer whose certificate said who it is, at an address. */
data class Identified(val id: ComputerId, val address: String)

/**
 * What a race saw while it ran. It stays when whoever runs the race gives up before its end, as the [Reconnector] does
 * at the deadline of an attempt, and the same one can go through the races of all the attempts.
 */
class Sightings {
    private val taken = MutableStateFlow<Identified?>(null)

    /** The computer a race went on with, as soon as its certificate said who it is. */
    val identified: StateFlow<Identified?> = taken.asStateFlow()

    /** The first unknown computer that answered where it is not the one expected. */
    @Volatile
    var stranger: RaceResult.Stranger? = null
        private set

    internal fun wentOnWith(id: ComputerId, address: String) {
        taken.value = Identified(id, address)
    }

    internal fun saw(other: RaceResult.Stranger) {
        if (stranger == null) stranger = other
    }
}

/**
 * Opens connections at the same time and goes on with only one (SPEC-012, "Conectar a um computador conhecido" and
 * "Endereço digitado ou lido por QR Code"): the key of the phone, and what follows it, goes to the first computer that
 * proves who it is and that the [Goal] allows. Every other connection is closed without them.
 *
 * It knows neither the computers nor the keys: it asks. [isKnown], [isAuthorized] and [chooseKey] are called from the
 * threads of the connections.
 */
class ConnectionRace(
    private val dialer: Dialer,
    /** What the search finds. */
    private val found: Flow<Found>,
    /** Sends a question on the network. */
    private val ask: () -> Unit,
    private val routeTo: (host: String) -> Route,
    private val isKnown: (ComputerId) -> Boolean,
    private val isAuthorized: (ComputerId) -> Boolean,
    /** Whose saved address it is, or null. */
    private val ownerOf: (address: String) -> ComputerId?,
    /** Blocking: the alias of the key to show to a computer that answered at an address, or null for none. */
    private val chooseKey: (ComputerId, address: String) -> String?,
) {
    /**
     * Ends with a link that is ready, or when none can come any more, or after [connectTimeoutMs]. The link of
     * [RaceResult.Won] is the caller's, and cancelling closes everything. The deadline for the authentication is the
     * caller's too.
     */
    suspend fun run(goal: Goal, connectTimeoutMs: Int, sightings: Sightings = Sightings()): RaceResult =
        Race(goal, connectTimeoutMs, sightings).run()

    /** What a race hears of, taken in order by its own coroutine. */
    private sealed interface Event {
        /** The search found the computer at an address. */
        class Answered(val address: String) : Event

        /** A judge said yes to a connection. */
        data object Chose : Event

        class Opened(val address: String, val link: Link?) : Event

        data object MinimumOver : Event
    }

    private inner class Race(
        private val goal: Goal,
        private val connectTimeoutMs: Int,
        private val sightings: Sightings,
    ) {
        // A connection handed over as the race is given up never reaches it, and is closed all the same.
        private val events = Channel<Event>(Channel.UNLIMITED) { (it as? Event.Opened)?.link?.close() }
        private val dials = mutableMapOf<String, Job>()
        private var pending = 0
        private var ready: Link? = null

        private val hasSavedAddress = goal is Goal.Chosen && goal.addresses.any { ownerOf(it) != null }

        // What the judges decide, on any thread, under [lock].
        private val lock = Any()
        private var isOver = false
        private var chosen: String? = null
        private var stranger: RaceResult.Stranger? = null
        private var needsPin: RaceResult.NeedsPin? = null

        suspend fun run(): RaceResult {
            var isHandedOver = false
            try {
                val result = coroutineScope {
                    val scope = this
                    try {
                        start(scope)
                        withTimeoutOrNull(connectTimeoutMs.toLong()) { follow(scope) }
                    } finally {
                        synchronized(lock) { isOver = true }
                    }
                    coroutineContext.cancelChildren()
                    result()
                }
                isHandedOver = true
                return result
            } finally {
                // Only the link of a result that reaches the caller stays open.
                if (!isHandedOver) ready?.close()
                generateSequence { events.tryReceive().getOrNull() }
                    .filterIsInstance<Event.Opened>()
                    .forEach { it.link?.close() }
            }
        }

        private fun start(scope: CoroutineScope) {
            if (goal is Goal.Known) {
                // Listening before asking, so that no answer is lost.
                scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    found.collect { if (it.id == goal.id) events.trySend(Event.Answered(it.address)) }
                }
                scope.launch {
                    ASK_WAITS_MS.forEach {
                        delay(it)
                        ask()
                    }
                }
                scope.launch {
                    delay(KNOWN_MINIMUM_MS)
                    events.trySend(Event.MinimumOver)
                }
            }
            goal.addresses.forEach { dial(scope, it) }
        }

        /** Takes the events until a link is ready, or until nothing can bring one any more. */
        private suspend fun follow(scope: CoroutineScope) {
            var isEarly = goal is Goal.Known
            var isLost = false
            var extra = 0
            while (isEarly || (pending > 0 && !isLost)) {
                when (val event = events.receive()) {
                    is Event.Answered ->
                        if (extra < MAX_FOUND_ADDRESSES && chosenAddress() == null && event.address !in dials) {
                            extra++
                            dial(scope, event.address)
                        }
                    Event.Chose -> dials.filterKeys { it != chosenAddress() }.values.forEach { it.cancel() }
                    is Event.Opened -> {
                        pending--
                        when {
                            event.address != chosenAddress() -> event.link?.close()
                            event.link == null -> isLost = true
                            else -> {
                                ready = event.link
                                return
                            }
                        }
                    }
                    Event.MinimumOver -> isEarly = false
                }
            }
        }

        /** Opens a connection to [address], once in each race. */
        private fun dial(scope: CoroutineScope, address: String) {
            if (address in dials) return
            pending++
            dials[address] = scope.launch {
                val link = try {
                    val host = parseAddress(address)?.host ?: address
                    dialer.open(address, routeTo(host), connectTimeoutMs) { judge(scope, address, it) }
                } catch (e: Exception) {
                    // One that fails, or is turned down, leaves the others to go on. A cancelled one ends here.
                    ensureActive()
                    null
                }
                events.trySend(Event.Opened(address, link))
            }
        }

        /** Asked from any thread: only the first connection that may go on does, and only it gets a key. */
        private fun judge(scope: CoroutineScope, address: String, id: ComputerId): Verdict {
            synchronized(lock) {
                // A cancelled race says no at once, even before its connections are closed.
                if (isOver || !scope.isActive || chosen != null || !admits(id, address)) return Verdict.Stop
                chosen = address
                sightings.wentOnWith(id, address)
            }
            events.trySend(Event.Chose)
            // Outside the lock: trying the key takes time, and meanwhile the others are already refused.
            return Verdict.GoOn(chooseKey(id, address))
        }

        /** Whether the key may go to [id], which answered at [address]; when it may not, notes who it is. */
        private fun admits(id: ComputerId, address: String): Boolean = when (goal) {
            is Goal.Known -> {
                if (id != goal.id && address in goal.warnsAt && !isKnown(id)) note(RaceResult.Stranger(address, id))
                id == goal.id
            }
            is Goal.Bound -> id == goal.id
            is Goal.Chosen -> admitsChosen(goal, id, address)
        }

        /** The table of SPEC-012, "Endereço digitado ou lido por QR Code". */
        private fun admitsChosen(goal: Goal.Chosen, id: ComputerId, address: String): Boolean {
            if (isKnown(id)) {
                val goes = goal.hasPin || isAuthorized(id)
                if (!goes && needsPin == null) needsPin = RaceResult.NeedsPin(id, address)
                return goes
            }
            if (hasSavedAddress) note(RaceResult.Stranger(address, id))
            return goal.hasPin && !hasSavedAddress
        }

        private fun note(other: RaceResult.Stranger) {
            if (stranger == null) stranger = other
            sightings.saw(other)
        }

        private fun chosenAddress(): String? = synchronized(lock) { chosen }

        private fun result(): RaceResult = ready?.let(RaceResult::Won) ?: synchronized(lock) {
            // With a computer to go on with, there is nothing to warn about and no PIN to ask for.
            if (chosen != null) RaceResult.NoAnswer else needsPin ?: stranger ?: RaceResult.NoAnswer
        }
    }
}
