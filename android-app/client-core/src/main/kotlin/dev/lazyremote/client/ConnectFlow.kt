package dev.lazyremote.client

import dev.lazyremote.protocol.AuthRejectReason
import dev.lazyremote.protocol.AuthorizedRequest
import dev.lazyremote.protocol.Close
import dev.lazyremote.protocol.CloseReason
import dev.lazyremote.protocol.Message
import dev.lazyremote.protocol.PairRequest
import dev.lazyremote.protocol.SessionAccepted
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

/** What the app does with the session itself. Called on the main thread. */
interface SessionHost {
    /** The computer accepted a session on [link], which is now the app's to read and write; [resumed] after a drop. */
    fun connected(link: Link, accepted: SessionAccepted, resumed: Boolean)

    /** The connection dropped, and the flow is coming back: stop reading and writing. */
    fun dropped()

    /** The session is over: stop reading and writing and let go of what it had. */
    fun ended()

    /** Writes the last message of a connection after all that waits, with a time limit, and closes it (SPEC-006). */
    fun farewell(link: Link, message: Close)
}

/** How long the computer has to accept a connection (SPEC-012, AC-14); on the way back, the policy says. */
private const val CONNECT_TIMEOUT_MS = 5_000

private class Live(val link: Link, val isAuthorized: Boolean)

private class Ending(val reason: EndReason, val computer: Identified, val returnText: ReturnText?)

/**
 * The way from the first screen to the session and back: what the user chose, where each choice leads, what each answer
 * means and what each screen shows (SPEC-002, SPEC-006, SPEC-011 and SPEC-012). The app wires it to the screens, the
 * session, the sockets and the clock.
 *
 * Everything runs on the thread of [scope], the main one; what blocks, on the dispatcher of the [connector]. A call
 * that does not belong to the screen or state it comes in changes nothing (SPEC-002, AC-16).
 */
class ConnectFlow(
    private val scope: CoroutineScope,
    private val connector: Connector,
    list: ComputerList,
    private val host: SessionHost,
    /** What the computer is told this phone is called. */
    private val phoneName: () -> String,
    private val policy: ReconnectPolicy = ReconnectPolicy(),
) {
    private val computers = connector.computers
    private val machine = SessionMachine()
    private val reconnector = Reconnector(policy, connector.clock)
    private val keys = KeyQueue(scope, connector.io)
    private val home = HomeComputers(scope, computers, list, connector.search, connector.networks)
    private val homeScreen = HomeScreen(computers)
    private val pinScreen = PinScreen(scope, connector.clock, ::publish)
    private val shown = MutableStateFlow<ConnectView>(ConnectView.Home(HomePage.HOME, "", null, null))

    val view: StateFlow<ConnectView> = shown.asStateFlow()

    /** The lines of the home screen. */
    val rows: StateFlow<List<ComputerRow>> = home.rows

    private var isForeground = false
    private val forgetting = mutableSetOf<ComputerId>()

    // The choice under way, from the first screen to the session.
    private var target: Target? = null

    // The attempt or the return under way; the next one waits for it.
    private var job: Job? = null
    private var attempt: Connector.Attempt? = null
    private var sightings: Sightings? = null
    private var comingBack: SessionReturn? = null

    private var session: Live? = null
    private var reconnecting: Reconnecting? = null
    private var ending: Ending? = null

    init {
        // What the update of the app left over, and what could not be deleted before.
        keys.add { connector.phoneKeys.clean() }
        publish()
    }

    // ---------------------------------------------------------------- the first screen

    /** A page of the first screen, such as "Digitar endereço" or the QR code reader. */
    fun open(page: HomePage) = inState(SessionState.IDLE) { homeScreen.page = page }

    fun typeAddress(value: String) = inState(SessionState.IDLE) {
        homeScreen.address = value
        homeScreen.failure = null
    }

    /** "Continuar" on "Digitar endereço". */
    fun confirmAddress() = inState(SessionState.IDLE) {
        if (homeScreen.page != HomePage.ADDRESS) return@inState
        val parsed = parseAddress(homeScreen.address)
        if (parsed == null) {
            homeScreen.failure = Failure(FailureCause.BAD_ADDRESS, null)
        } else {
            chooseAddresses(listOf(parsed.toString()))
        }
    }

    /** What the QR code reader found. False when it is not the code of a computer, and then the reader goes on. */
    fun qrScanned(content: String): Boolean {
        val addresses = parseQrCode(content) ?: return false
        // A later frame can bring the code again once its screen is gone.
        if (homeScreen.page == HomePage.SCANNER) inState(SessionState.IDLE) { chooseAddresses(addresses) }
        return true
    }

    /** A computer of the list, tapped. */
    fun connectTo(id: ComputerId) = inState(SessionState.IDLE) { chooseComputer(id) }

    /** "Esquecer computador", after its confirmation. */
    fun forget(id: ComputerId) = inState(SessionState.IDLE) {
        homeScreen.forgot(id)
        startForgetting(id)
    }

    /** "Cancelar" on the warning of a different computer. */
    fun dismissWarning() = inState(SessionState.IDLE) { homeScreen.doubt = null }

    /** "Parear mesmo assim": nothing is deleted (SPEC-012, AC-40). */
    fun pairAnyway() = inState(SessionState.IDLE) {
        val asked = homeScreen.doubt?.takeIf { it.action == WarningAction.PAIR_ANYWAY } ?: return@inState
        // Held to who answered, so the warning does not come back for it on this screen.
        choose(asked.target.copy(computer = asked.stranger), isStraight = false)
    }

    /** "Esquecer e parear de novo", after its confirmation. */
    fun forgetAndPair() = inState(SessionState.IDLE) {
        val asked = homeScreen.doubt?.takeIf { it.action == WarningAction.FORGET_AND_PAIR } ?: return@inState
        startForgetting(asked.expected)
        // Only where the other certificate answered (SPEC-012, "Tela de PIN presa").
        val where = listOf(asked.stranger.address)
        choose(Target(null, where, asked.target.from, asked.stranger), isStraight = false)
    }

    // ---------------------------------------------------------------- the PIN screen and the attempt

    fun typePin(digits: String) = inState(SessionState.PAIRING) { pinScreen.type(digits) }

    /** "Conectar" on the PIN screen: only with the six digits, and while the computer takes a PIN. */
    fun confirmPin() = inState(SessionState.PAIRING) {
        val chosen = target ?: return@inState
        val pin = pinScreen.toSend(chosen) ?: return@inState
        machine.on(SessionEvent.PinConfirmed(pin))
        pinScreen.sent()
        connect(chosen, PairRequest(pin, phoneName()), hasPin = true)
    }

    /** "Cancelar" on "Conectando". */
    fun cancel() {
        // Too late once the computer accepted: the session starts, and the user ends it (SPEC-002, "Casos-limite").
        if (machine.state != SessionState.CONNECTING || attempt?.accepted != null) return
        // Accepted between the two lines, on the thread of the talk: it is told all the same.
        stopTrying()?.let(::sayGoodbye)
        attempt = null
        // The PIN screen is held to whoever the certificate told, also when the user gives up (AC-38).
        sightings?.identified?.value?.let(::identified)
        machine.on(SessionEvent.Cancelled)
        if (machine.state == SessionState.IDLE) {
            // Without a PIN screen to go back to: the first screen (SPEC-002, AC-18).
            leave(HomePage.HOME)
        } else {
            pinScreen.erase()
            pinScreen.countDown(checkNotNull(target))
        }
        publish()
    }

    // ---------------------------------------------------------------- the session and its end

    /** The app saw the connection of the session drop (SPEC-001, "Heartbeat e queda"). */
    fun connectionLost(link: Link) {
        val live = session?.takeIf { isLive(link) } ?: return
        val token = machine.token ?: return
        val detectedAtMs = connector.clock.monotonicMs()
        machine.on(SessionEvent.ConnectionLost)
        host.dropped()
        link.close()
        reconnecting = Reconnecting(attempt = 0, total = policy.delaysMs.size, isWaitingForNetwork = false)
        val way = SessionReturn(connector, live.link, token, policy.attemptTimeoutMs.toInt(), host::farewell)
        comingBack = way
        job = keys.attempt {
            val result = way.run(
                reconnector,
                detectedAtMs,
                onAttempt = { number -> update(way) { it.copy(attempt = number) } },
                onWaiting = { waiting -> update(way) { it.copy(isWaitingForNetwork = waiting) } },
            )
            ensureActive()
            returned(result)
        }
        publish()
    }

    /** A `Close` of the computer in the session; `replaced` is a drop, as always (SPEC-006). */
    fun closedByComputer(link: Link, reason: CloseReason) {
        if (reason == CloseReason.REPLACED) return connectionLost(link)
        if (!isLive(link)) return
        end(EndReason.of(reason))
        link.close()
        publish()
    }

    /** What the computer sent cannot be read, or the app cannot number another event (SPEC-001). */
    fun protocolError(link: Link) {
        if (!isLive(link)) return
        end(EndReason.PROTOCOL_ERROR)
        host.farewell(link, Close(CloseReason.PROTOCOL_ERROR))
        publish()
    }

    /** "Encerrar sessão", also while coming back. */
    fun endSession() {
        if (machine.state != SessionState.ACTIVE && machine.state != SessionState.RECONNECTING) return
        val link = stopAndTakeLink()
        end(EndReason.ENDED_BY_CLIENT)
        link?.let(::sayGoodbye)
        publish()
    }

    /** "Conectar de novo" on the end screen (SPEC-006, AC-14). */
    fun connectAgain() = inState(SessionState.ENDED) {
        val over = ending ?: return@inState
        // Trying again is useless: the screen offers only the way to the first one.
        if (over.reason.isIncompatible) return@inState leaveEnded()
        machine.reset()
        ending = null
        leave(HomePage.HOME)
        if (computers.find(over.computer.id) != null) {
            chooseComputer(over.computer.id)
        } else {
            // It was never paired: the address is there to be tried again.
            homeScreen.address = over.computer.address
            homeScreen.page = HomePage.ADDRESS
        }
    }

    /** "Voltar ao início" and Back on the end screen: never connects again. */
    fun leaveEnded() = inState(SessionState.ENDED) {
        if (ending?.reason?.isIncompatible == true) homeScreen.address = ""
        ending = null
        machine.reset()
        leave(HomePage.HOME)
    }

    /**
     * Back. False when it is not the flow's: the system then leaves the app, and the session screen asks before ending
     * the session (SPEC-006).
     */
    fun back(): Boolean {
        when (machine.state) {
            SessionState.IDLE -> if (homeScreen.doubt != null) {
                homeScreen.doubt = null
            } else {
                homeScreen.page = pageBehind(homeScreen.page) ?: return false
            }
            SessionState.PAIRING -> {
                val from = target?.from ?: HomePage.HOME
                machine.on(SessionEvent.Cancelled)
                leave(from)
            }
            SessionState.CONNECTING -> cancel()
            SessionState.ENDED -> leaveEnded()
            SessionState.ACTIVE, SessionState.RECONNECTING -> return false
        }
        publish()
        return true
    }

    // ---------------------------------------------------------------- the phone

    /** The app came to the foreground, or left it. */
    fun foreground(isForeground: Boolean) {
        this.isForeground = isForeground
        publish()
    }

    /** What Android says of the networks of the phone, at the start and each time it changes. */
    fun networksChanged(networks: List<PhoneNetwork>, interfaces: List<PhoneInterface>) {
        home.networksChanged(connector.networks.update(networks, interfaces))
    }

    /** The app is going away for good: nobody comes back to the session (SPEC-006). */
    fun close() {
        val link = stopAndTakeLink()
        pinScreen.clear()
        if (session != null) host.ended()
        link?.let(::sayGoodbye)
        session = null
        comingBack = null
        attempt = null
        target = null
        reconnecting = null
        ending = null
        machine.reset()
        isForeground = false
        publish()
    }

    // ---------------------------------------------------------------- choosing

    private fun chooseComputer(id: ComputerId) {
        val computer = computers.find(id)?.takeIf { id !in forgetting } ?: return
        val held = Identified(id, computer.shownAddress)
        choose(Target(id, emptyList(), HomePage.HOME, held), isStraight = computer.isAuthorized)
    }

    private fun chooseAddresses(addresses: List<String>) {
        homeScreen.address = addresses.first()
        // What the search found does not count (SPEC-012, AC-16).
        val isStraight = addresses.any { saved ->
            computers.ownerOf(saved)?.let { it.isAuthorized && it.id !in forgetting } == true
        }
        choose(Target(null, addresses, HomePage.ADDRESS, null), isStraight)
    }

    /** A new choice: the PIN screen, before any network, or straight to connecting (SPEC-011, "Entrar sem PIN"). */
    private fun choose(chosen: Target, isStraight: Boolean) {
        homeScreen.failure = null
        homeScreen.doubt = null
        pinScreen.clear()
        target = chosen
        val where = chosen.computer?.address ?: chosen.addresses.first()
        if (isStraight) {
            machine.on(SessionEvent.AuthorizedConnect(where))
            connect(chosen, AuthorizedRequest, hasPin = false)
        } else {
            machine.on(SessionEvent.AddressConfirmed(where))
            pinScreen.countDown(chosen)
        }
    }

    private fun startForgetting(id: ComputerId) {
        forgetting += id
        home.hide(id)
        val forgotten = {
            forgetting -= id
            home.computersChanged()
            publish()
        }
        keys.add(forgotten) { connector.phoneKeys.forget(id) }
    }

    private fun leave(to: HomePage) {
        target = null
        pinScreen.clear()
        homeScreen.page = to
    }

    // ---------------------------------------------------------------- connecting

    private fun connect(chosen: Target, request: Message, hasPin: Boolean) {
        val seen = Sightings()
        sightings = seen
        val goal = chosen.goal(computers, hasPin)
        val next = connector.Attempt(goal, request, seen, CONNECT_TIMEOUT_MS, host::farewell)
        attempt = next
        home.attemptStarted()
        job = keys.attempt {
            val watching = launch(start = CoroutineStart.UNDISPATCHED) {
                seen.identified.filterNotNull().collect { identified(it) }
            }
            val result = next.run()
            watching.cancel()
            // A cancelled attempt changes nothing.
            ensureActive()
            opened(result, hasPin)
        }
    }

    /** The certificate told who it is: the PIN screen is held to that computer from then on (AC-38). */
    private fun identified(computer: Identified) {
        val chosen = target ?: return
        if (chosen.computer != null) return
        target = chosen.copy(computer = computer)
        publish()
    }

    private fun opened(result: Opened, hasPin: Boolean) {
        sightings?.identified?.value?.let(::identified)
        attempt = null
        when (result) {
            is Opened.Session -> connected(result, resumed = false)
            is Opened.Refused -> refused(result)
            is Opened.NeedsPin -> needsPin(result.computer)
            is Opened.Stranger -> doubt(result.computer)
            Opened.NoAnswer -> {
                machine.on(SessionEvent.ConnectionLost)
                fail(FailureCause.NO_ANSWER, hasPin)
            }
            is Opened.Closed -> end(EndReason.of(result.reason))
            is Opened.Incompatible -> end(EndReason.of(result.reason))
            Opened.Malformed, Opened.OutOfTurn -> end(EndReason.PROTOCOL_ERROR)
        }
        publish()
    }

    private fun connected(result: Opened.Session, resumed: Boolean) {
        machine.on(SessionEvent.Accepted(result.accepted.token))
        session = Live(result.link, result.accepted.authorized)
        reconnecting = null
        homeScreen.failure = null
        target = null
        pinScreen.clear()
        home.computersChanged()
        host.connected(result.link, result.accepted, resumed)
    }

    private fun refused(result: Opened.Refused) {
        machine.on(SessionEvent.Rejected(result.reason))
        when (result.reason) {
            AuthRejectReason.SESSION_BUSY -> fail(FailureCause.SESSION_BUSY, hasPin = true)
            // Nothing that was asked with a token: the computer is not making sense (SPEC-002, "Erros").
            AuthRejectReason.TOKEN_INVALID -> end(EndReason.CONNECTION_LOST)
            // The rest goes back to the PIN screen.
            else -> pinScreen.refused(result.reason, result.retryAfterMs, target?.computer)
        }
        if (machine.state == SessionState.PAIRING) pinScreen.countDown(checkNotNull(target))
    }

    /** Only a computer that did not authorize this phone answered: the PIN screen, with its name. */
    private fun needsPin(computer: Identified) {
        machine.on(SessionEvent.PinNeeded)
        target = target?.copy(computer = computer)
        pinScreen.countDown(checkNotNull(target))
    }

    /** An unknown computer answered where a known one was expected (SPEC-012, "Aviso de computador diferente"). */
    private fun doubt(stranger: Identified) {
        val chosen = target ?: return
        machine.on(SessionEvent.FingerprintMismatch)
        leave(chosen.from)
        // Held to a computer, it is that one; else the owner of the cited address, or of the first chosen that has one.
        val expected = chosen.computer?.id
            ?: (listOf(stranger.address) + chosen.addresses).firstNotNullOfOrNull { computers.ownerOf(it)?.id }
            ?: return
        val action =
            if (chosen.computer != null) WarningAction.FORGET_AND_PAIR else WarningAction.PAIR_ANYWAY
        homeScreen.doubt = Doubt(stranger, expected, action, chosen)
    }

    /** The attempt came to nothing: back to the first screen, with why under the row or at the field. */
    private fun fail(cause: FailureCause, hasPin: Boolean) {
        val chosen = target ?: return
        homeScreen.failure = Failure(cause, chosen.listed)
        if (chosen.listed == null) homeScreen.address = chosen.addresses.first()
        // "Não respondeu" is of a computer picked on the list or held by the PIN screen (AC-21).
        if (cause == FailureCause.NO_ANSWER && (chosen.listed != null || hasPin)) {
            chosen.computer?.let { home.noAnswer(it.id) }
        }
        leave(if (chosen.listed == null) HomePage.ADDRESS else HomePage.HOME)
    }

    // ---------------------------------------------------------------- coming back and ending

    private fun update(way: SessionReturn, change: (Reconnecting) -> Reconnecting) {
        if (comingBack !== way) return
        reconnecting = reconnecting?.let(change)
        publish()
    }

    private fun returned(result: Opened?) {
        comingBack = null
        when (result) {
            null -> end(EndReason.CONNECTION_LOST, isExhausted = true)
            is Opened.Session -> connected(result, resumed = true)
            is Opened.Stranger -> doubtAfterReturn(result.computer)
            is Opened.Refused -> end(EndReason.CONNECTION_LOST)
            is Opened.Closed -> end(EndReason.of(result.reason))
            is Opened.Incompatible -> end(EndReason.of(result.reason))
            Opened.Malformed -> end(EndReason.PROTOCOL_ERROR)
            // Not definitive, so never what a return ends with.
            Opened.OutOfTurn, is Opened.NeedsPin, Opened.NoAnswer -> Unit
        }
        publish()
    }

    /** The computer never proved who it is, and an unknown answered at its address (SPEC-002, AC-33). */
    private fun doubtAfterReturn(stranger: Identified) {
        val live = session ?: return
        // The token goes with it.
        machine.on(SessionEvent.FingerprintMismatch)
        session = null
        reconnecting = null
        val id = live.link.computer
        val chosen = Target(id, emptyList(), HomePage.HOME, Identified(id, live.link.address))
        homeScreen.doubt = Doubt(stranger, id, WarningAction.FORGET_AND_PAIR, chosen)
        leave(HomePage.HOME)
        host.ended()
    }

    /** The session, or the attempt to start one, is over for good. */
    private fun end(reason: EndReason, isExhausted: Boolean = false) {
        val event = SessionEvent.Ended(reason.closeReason)
        if (!machine.takes(event)) return
        val live = session
        val computer = live?.let { Identified(it.link.computer, it.link.address) } ?: target?.computer ?: return
        machine.on(event)
        val text = connectionLostText(live?.isAuthorized == true, isExhausted)
        ending = Ending(reason, computer, text.takeIf { reason == EndReason.CONNECTION_LOST })
        session = null
        comingBack = null
        reconnecting = null
        leave(HomePage.HOME)
        if (live != null) host.ended()
    }

    /**
     * Gives up the attempt or the return under way, and returns the link of a session that the computer had just
     * accepted, without the flow having heard of it. One accepted later is dealt with by the attempt.
     */
    private fun stopTrying(): Link? {
        val accepted = attempt?.giveUp() ?: comingBack?.giveUp()
        job?.cancel()
        return accepted?.link
    }

    /** As [stopTrying], and returns the link of the session that the computer has with this phone, if it has one. */
    private fun stopAndTakeLink(): Link? {
        val accepted = stopTrying()
        return if (machine.state == SessionState.ACTIVE) session?.link else accepted
    }

    private fun sayGoodbye(link: Link) = host.farewell(link, Close(CloseReason.ENDED_BY_CLIENT))

    private fun isLive(link: Link) = machine.state == SessionState.ACTIVE && session?.link === link

    // ---------------------------------------------------------------- what is on screen

    /** A tap only counts in the state that offers it (SPEC-002, AC-16). */
    private inline fun inState(state: SessionState, action: () -> Unit) {
        if (machine.state != state) return
        action()
        publish()
    }

    private fun publish() {
        // The list is in sight with no session nor attempt, on its own page (SPEC-012, AC-30 and AC-31).
        val inSight = isForeground && machine.state == SessionState.IDLE && homeScreen.page == HomePage.HOME
        homeScreen.noteInSight(inSight)
        shown.value = screen()
        home.show(inSight)
    }

    private fun screen(): ConnectView = when (machine.state) {
        SessionState.IDLE -> homeScreen.view()
        SessionState.PAIRING -> pinScreen.view(checkNotNull(target), computers)
        SessionState.CONNECTING -> ConnectView.Connecting(checkNotNull(target).name(computers))
        SessionState.ACTIVE, SessionState.RECONNECTING -> checkNotNull(session).let {
            val name = nameOf(Identified(it.link.computer, it.link.address))
            ConnectView.InSession(name, endDialogText(it.isAuthorized), reconnecting)
        }
        SessionState.ENDED -> checkNotNull(ending).let {
            ConnectView.Ended(nameOf(it.computer), it.reason, it.returnText)
        }
    }

    private fun nameOf(computer: Identified) = computers.shownName(computer.id).ifEmpty { computer.address }
}
