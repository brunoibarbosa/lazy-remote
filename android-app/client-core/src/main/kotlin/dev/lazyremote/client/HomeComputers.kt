package dev.lazyremote.client

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch

/**
 * The computers of the home screen: what each row says, and when the phone asks the network about them (SPEC-012,
 * "Lista de computadores" and "Quando pergunta"). For the main thread only.
 */
internal class HomeComputers(
    private val scope: CoroutineScope,
    private val computers: KnownComputers,
    private val list: ComputerList,
    private val search: ComputerSearch,
    private val networks: NetworkWatch,
) {
    private val shown = MutableStateFlow(emptyList<ComputerRow>())
    val rows: StateFlow<List<ComputerRow>> = shown.asStateFlow()

    private var isInSight = false
    private var asking: Job? = null
    private var changing: Job? = null

    /** Each time a network comes back. */
    private val returned = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Being forgotten: gone from the screen at once, so that it cannot be tapped again. */
    private val gone = mutableSetOf<ComputerId>()

    init {
        search.found.onEach {
            list.answered(it.id)
            refresh()
        }.launchIn(scope)
    }

    /** Whether the home screen is up, with the app in the foreground. */
    fun show(inSight: Boolean) {
        if (inSight == isInSight) return
        isInSight = inSight
        if (inSight) list.appeared() else list.left()
        refresh()
    }

    /** The networks of the phone changed; [hasReturned] when one came back. */
    fun networksChanged(hasReturned: Boolean) {
        list.networkChanged(networks.isAvailable.value)
        if (hasReturned) {
            list.networkReturned()
            returned.tryEmit(Unit)
        }
        refresh()
    }

    fun attemptStarted() {
        list.attemptStarted()
        refresh()
    }

    fun noAnswer(id: ComputerId) {
        list.noAnswer(id)
        refresh()
    }

    fun hide(id: ComputerId) {
        gone += id
        refresh()
    }

    /** What is known of the computers changed: a session was accepted, or a computer forgotten. */
    fun computersChanged() {
        gone.removeAll { computers.find(it) == null }
        refresh()
    }

    /** Draws the rows, waits for the next one to change by itself and starts or stops asking. */
    private fun refresh() {
        draw()
        changing?.cancel()
        changing = if (!isInSight) {
            null
        } else {
            scope.launch {
                while (true) {
                    delay(list.nextChangeInMs() ?: break)
                    draw()
                }
            }
        }
        val asks = isInSight && networks.isAvailable.value && computers.all().any { it.id !in gone }
        if (!asks) {
            asking?.cancel()
            asking = null
        } else if (asking?.isActive != true) {
            asking = scope.launch { search.askWhileInSight(returned) { networks.destinations(computers) } }
        }
    }

    private fun draw() {
        shown.value = list.rows().filterNot { it.id in gone }
    }
}
