package dev.lazyremote.app

import android.app.Application
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.lazyremote.app.data.AndroidKeyVault
import dev.lazyremote.app.data.PreferencesStorage
import dev.lazyremote.app.net.HostChangedException
import dev.lazyremote.app.net.HostConnection
import dev.lazyremote.app.session.Computer
import dev.lazyremote.app.session.LiveSession
import dev.lazyremote.app.session.PhoneWatcher
import dev.lazyremote.client.AbortHandle
import dev.lazyremote.client.AppSettings
import dev.lazyremote.client.ClientInput
import dev.lazyremote.client.Handshake
import dev.lazyremote.client.InputOutbox
import dev.lazyremote.client.KnownComputers
import dev.lazyremote.client.LatencyMeter
import dev.lazyremote.client.NoticeTime
import dev.lazyremote.client.OutboxWriter
import dev.lazyremote.client.PhoneKeys
import dev.lazyremote.client.ReconnectPolicy
import dev.lazyremote.client.Reconnector
import dev.lazyremote.client.SessionEvent
import dev.lazyremote.client.SessionMachine
import dev.lazyremote.client.SessionState
import dev.lazyremote.client.SessionWindow
import dev.lazyremote.client.SettingsRepository
import dev.lazyremote.client.abortable
import dev.lazyremote.client.countdown
import dev.lazyremote.client.handshake
import dev.lazyremote.client.phoneName
import dev.lazyremote.client.sendFarewell
import dev.lazyremote.protocol.AuthRejectReason
import dev.lazyremote.protocol.AuthRejected
import dev.lazyremote.protocol.AuthorizedRequest
import dev.lazyremote.protocol.Close
import dev.lazyremote.protocol.CloseReason
import dev.lazyremote.protocol.Codec
import dev.lazyremote.protocol.InputAck
import dev.lazyremote.protocol.InputRejected
import dev.lazyremote.protocol.Message
import dev.lazyremote.protocol.PairRequest
import dev.lazyremote.protocol.Ping
import dev.lazyremote.protocol.Pong
import dev.lazyremote.protocol.ProtocolException
import dev.lazyremote.protocol.ResumeRequest
import dev.lazyremote.protocol.SessionAccepted
import dev.lazyremote.protocol.StreamConfig
import dev.lazyremote.protocol.TruncatedFrameException
import dev.lazyremote.protocol.VideoFrame
import java.io.IOException
import java.util.Locale
import java.util.concurrent.Executors
import javax.net.ssl.KeyManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** The screens of the app, one for each state of the connection. */
enum class Screen { CONNECT, PIN, CONNECTING, SESSION, ENDED }

/** Why the session ended, for its last screen. */
enum class EndReason {
    ENDED_BY_CLIENT,
    ENDED_BY_HOST,
    HOST_SHUTDOWN,
    CONNECTION_LOST,
    PROTOCOL_ERROR,
    VERSION_INCOMPATIBLE,
    NO_COMMON_CODEC;

    /** The two programs cannot work together as they are, so trying the same address again is useless. */
    val incompatible: Boolean get() = this == VERSION_INCOMPATIBLE || this == NO_COMMON_CODEC
}

/** What the interface shows outside the session, and which screen is up. A session has its own state: [LiveSession]. */
data class UiState(
    val screen: Screen = Screen.CONNECT,
    val address: String = "",
    val pin: String = "",
    val message: String? = null,
    val state: SessionState = SessionState.IDLE,
    val lockoutSeconds: Int = 0,
    val firstConnection: Boolean = false,
    val knownHosts: List<String> = emptyList(),
    val hostChanged: Boolean = false,
    val connectingAddress: String = "",
    val reconnectAttempt: Int = 0,
    val reconnectTotal: Int = 0,
    val endedReason: EndReason? = null,
    /** The computer of this session lets the phone come back without a PIN. */
    val canReturnWithoutPin: Boolean = false,
    /** The computer asked a phone it had authorized for a new PIN. */
    val pinRequired: Boolean = false,
    /** The computer at [address] did not answer the last attempt. */
    val noAnswer: Boolean = false,
    /** The attempts to come back after a drop ran out, as opposed to the computer refusing the token. */
    val attemptsExhausted: Boolean = false,
)

private val CLIENT_CODECS = setOf(Codec.JPEG, Codec.H264)

/** How long the computer has to accept the first connection. */
private const val CONNECT_TIMEOUT_MS = 5_000

/** The same for the connection and everything that comes before the session: TLS, `Hello` and authentication. */
private const val HANDSHAKE_TIMEOUT_MS = 10_000

/** The session tells whether the connection is good from an answer each second. */
private const val PING_MS = 1_000L

/** How an attempt to enter, or to come back to a session, ended for good. */
private sealed interface Attempt {
    class Answered(val link: HostConnection, val handshake: Handshake) : Attempt
    data object HostChanged : Attempt
    class Malformed(val link: HostConnection) : Attempt
}

/**
 * Runs the app around the session: opens the connection, says who the phone is, reads what the computer sends, writes
 * what the session asks for and tries again after a drop. What happens on the session's screen is up to [LiveSession].
 *
 * The state machine, [ui] and every field that changes belong to the main thread. What blocks on the network runs on
 * `Dispatchers.IO` and on the thread that writes. The token is only in the machine, in memory.
 */
class SessionViewModel(app: Application) : AndroidViewModel(app) {
    private val machine = SessionMachine()
    private val reconnectPolicy = ReconnectPolicy()
    private val reconnector = Reconnector(reconnectPolicy) { SystemClock.elapsedRealtime() }
    // The file and its certificate entries keep their old names, so an update keeps the known computers.
    private val computers = KnownComputers(PreferencesStorage(app, "lazy-remote"))
    private val settingsStore = SettingsRepository(PreferencesStorage(app, "settings"))
    private val keyVault = AndroidKeyVault()
    private val phoneKeys = PhoneKeys(computers, keyVault)

    /** The last piece of work asked on the keys, which runs off the main thread. */
    private var keyWork: Job? = null

    /** The choices of the settings screen, which the session reads too. */
    val settings: StateFlow<AppSettings> = settingsStore.settings

    /** The only thread that writes to the network. Input comes from the main thread, which can't, and keeps its order. */
    private val sendExecutor = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "lazy-remote-send")
    }

    /** What waits to be written to [connection], and who writes it. Each connection has its own. */
    private var outbox = InputOutbox(SystemClock::elapsedRealtime)
    private var writer: OutboxWriter? = null

    /** Outlives `viewModelScope`, which `onCleared` finds already cancelled. */
    private val farewellScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _ui = MutableStateFlow(UiState(knownHosts = loadKnownHosts()))
    val ui: StateFlow<UiState> = _ui.asStateFlow()

    private val _session = MutableStateFlow<LiveSession?>(null)

    /** The session that the computer accepted, until it ends. */
    val session: StateFlow<LiveSession?> = _session.asStateFlow()

    /** Tells [session] what happens to the phone. */
    private var watcher: PhoneWatcher? = null

    /** What the activity said last, for a session that begins later. */
    private var window = SessionWindow()
    private var isFocused = true
    private var isInSight = true

    /**
     * The mode for measuring, turned on by a developer option: logs the frames per second and the latency of the video,
     * and nothing else.
     */
    private val latencyMeter = LatencyMeter()
    @Volatile
    private var instrumented = false
    private var metricsJob: Job? = null

    /** The connection of the session. The ones still being tried are not here. */
    private var connection: HostConnection? = null
    private var readJob: Job? = null
    private var heartbeatJob: Job? = null
    private var connectJob: Job? = null
    private var reconnectJob: Job? = null
    private var lockoutJob: Job? = null

    // ---------------------------------------------------------------- address and PIN

    // The last tap on a screen can come when its place was already taken by another: what each screen asks for only
    // counts in the state that shows it.

    fun onAddressChange(value: String) {
        if (machine.state != SessionState.IDLE) return
        // The wait is asked by one computer: another address starts without it.
        stopLockout()
        _ui.update { it.copy(address = value, message = null, noAnswer = false) }
    }

    fun onPinChange(value: String) {
        if (machine.state != SessionState.PAIRING) return
        if (value.length <= 6 && value.all { it in '0'..'9' }) {
            _ui.update { it.copy(pin = value, message = null) }
        }
    }

    /** What a QR code says. Returns whether it is the address of a computer. */
    fun onQrResult(content: String): Boolean {
        val trimmed = content.trim()
        if (!HostConnection.isValidAddress(trimmed)) return false
        if (trimmed == _ui.value.address) {
            _ui.update { it.copy(message = null, noAnswer = false) }
        } else {
            onAddressChange(trimmed)
        }
        return true
    }

    /** A computer chosen from the list of known ones. */
    fun connectTo(address: String) {
        if (machine.state != SessionState.IDLE) return
        if (address != _ui.value.address) onAddressChange(address)
        connect()
    }

    /**
     * Goes to the computer at the address shown: straight away when it authorized this phone, otherwise to
     * the PIN screen, still without the network.
     */
    fun connect() {
        if (machine.state != SessionState.IDLE) return
        val address = _ui.value.address.trim()
        if (!HostConnection.isValidAddress(address)) {
            _ui.update { it.copy(message = getApplication<Application>().getString(R.string.connect_invalid_address)) }
            return
        }
        if (computers.isAuthorized(address)) {
            connectWithKey(address)
            return
        }
        machine.on(SessionEvent.AddressConfirmed(address))
        _ui.update {
            it.copy(
                screen = Screen.PIN,
                address = address,
                pin = "",
                message = null,
                firstConnection = computers.fingerprint(address) == null,
                pinRequired = false,
                noAnswer = false,
                state = machine.state,
            )
        }
    }

    /** Back from the PIN to the address. */
    fun backToConnectFromPin() {
        if (machine.state != SessionState.PAIRING) return
        machine.on(SessionEvent.Cancelled)
        abandonKey()
        _ui.update { it.copy(screen = Screen.CONNECT, state = machine.state, pin = "", message = null) }
    }

    /** Forgets a known computer, with the key the phone has for it. */
    fun forgetHost(address: String) {
        if (machine.state != SessionState.IDLE) return
        workOnKeys { phoneKeys.forget(address) }
        // The row goes at once, so that it cannot be tapped while the key is being deleted.
        _ui.update {
            val rest = it.copy(knownHosts = it.knownHosts - address)
            if (it.address == address) rest.copy(message = null, noAnswer = false) else rest
        }
    }

    /** The user trusts the computer that answered, although it isn't the one of before. */
    fun forgetAndPair() {
        if (!_ui.value.hostChanged) return
        val address = _ui.value.address
        workOnKeys { phoneKeys.forget(address) }
        stopLockout()
        machine.reset()
        if (address.isNotEmpty()) {
            machine.on(SessionEvent.AddressConfirmed(address))
            _ui.update {
                it.copy(
                    screen = Screen.PIN,
                    state = machine.state,
                    hostChanged = false,
                    pin = "",
                    message = null,
                    firstConnection = true,
                    pinRequired = false,
                )
            }
        } else {
            _ui.update { it.copy(screen = Screen.CONNECT, state = machine.state, hostChanged = false) }
        }
    }

    fun dismissHostChanged() {
        _ui.update { it.copy(hostChanged = false) }
    }

    /** Stops the attempt under way and returns to the screen it started from. */
    fun cancelConnecting() {
        if (machine.state != SessionState.CONNECTING) return
        // The job is kept, so that work on the key can wait for the attempt to end.
        connectJob?.cancel()
        closeTransport()
        machine.on(SessionEvent.Cancelled)
        // A connection that needed no PIN screen goes back to the first one.
        val screen = if (machine.state == SessionState.IDLE) Screen.CONNECT else Screen.PIN
        _ui.update {
            it.copy(screen = screen, state = machine.state, message = null, pin = "")
        }
    }

    // ---------------------------------------------------------------- the connection

    fun pair() {
        if (machine.state != SessionState.PAIRING) return
        val pin = _ui.value.pin
        // The button is off without the six digits and while the computer takes no PIN.
        if (pin.length != 6 || _ui.value.lockoutSeconds > 0) return
        machine.on(SessionEvent.PinConfirmed(pin))
        showConnecting()
        connectJob?.cancel()
        connectJob = viewModelScope.launch { runOpening(PairRequest(pin, ownName())) }
    }

    /** Enters a computer that authorized this phone, without a PIN screen. */
    private fun connectWithKey(address: String) {
        if (machine.state != SessionState.IDLE) return
        machine.on(SessionEvent.AuthorizedConnect(address))
        _ui.update { it.copy(address = address, pin = "", firstConnection = false, pinRequired = false) }
        showConnecting()
        connectJob?.cancel()
        connectJob = viewModelScope.launch { runOpening(AuthorizedRequest) }
    }

    /** "Connect again": straight in when the computer authorized this phone, else the first screen. */
    fun connectAgain() {
        if (machine.state != SessionState.ENDED) return
        val address = _ui.value.address
        val incompatible = _ui.value.endedReason?.incompatible == true
        leaveEnded()
        if (!incompatible && computers.isAuthorized(address)) connectWithKey(address)
    }

    private fun showConnecting() {
        _ui.update {
            it.copy(
                screen = Screen.CONNECTING,
                state = machine.state,
                connectingAddress = it.address,
                message = null,
                noAnswer = false,
            )
        }
    }

    private suspend fun runOpening(request: Message) {
        val address = machine.address ?: _ui.value.address
        val handle = AbortHandle()
        val attempt = try {
            withTimeoutOrNull(HANDSHAKE_TIMEOUT_MS.toLong()) {
                attempt(handle, address, request, CONNECT_TIMEOUT_MS, HANDSHAKE_TIMEOUT_MS)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        when (attempt) {
            null -> onConnectFailure()
            Attempt.HostChanged -> onHostChanged()
            is Attempt.Malformed -> {
                endWithProtocolError(attempt.link)
                abandonKey()
            }
            is Attempt.Answered -> when (val handshake = attempt.handshake) {
                is Handshake.Incompatible -> {
                    farewell(attempt.link, Close(handshake.reason))
                    finishEnded(endReasonOf(handshake.reason))
                    abandonKey()
                }
                is Handshake.Reply -> applyAuthResult(attempt.link, handshake.message)
            }
        }
    }

    /**
     * Opens a connection and does everything that comes before the session, off the main thread. Cancelling it, or
     * running out of time, closes the socket of [handle]. Failures of the network come as exceptions.
     */
    private suspend fun attempt(
        handle: AbortHandle,
        address: String,
        auth: Message,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
    ): Attempt {
        // A computer just forgotten is read only after its entries are gone.
        keyWork?.join()
        val fingerprint = computers.fingerprint(address)
        var pinAnswered: () -> Unit = {}
        return abortable(Dispatchers.IO, handle::abort) {
            var link: HostConnection? = null
            try {
                // Making and trying the key blocks. Coming back after a drop, the token can do without one.
                val key = clientKey(address, reconnecting = auth is ResumeRequest)
                val opened = HostConnection.connect(
                    address,
                    fingerprint,
                    connectTimeoutMs,
                    readTimeoutMs,
                    handle::attach,
                    key,
                )
                link = opened
                val result = handshake(opened::send, opened.reader::read, CLIENT_CODECS, auth, ::nowUs) {
                    if (auth is PairRequest) pinAnswered = phoneKeys.pinSent(address)
                }
                if (result.answersPin()) pinAnswered()
                Attempt.Answered(opened, result)
            } catch (e: HostChangedException) {
                Attempt.HostChanged
            } catch (e: TruncatedFrameException) {
                handle.abort()
                throw IOException(e)
            } catch (e: ProtocolException) {
                link?.let { Attempt.Malformed(it) } ?: throw IOException(e)
            } catch (e: Exception) {
                handle.abort()
                throw e
            }
        }
    }

    private fun applyAuthResult(link: HostConnection, message: Message) {
        when (message) {
            is SessionAccepted -> onAccepted(link, message, resumed = false)
            is AuthRejected -> {
                link.close()
                onRejected(message)
            }
            is Close -> {
                link.close()
                // There is nothing specific to say of `replaced`, so it counts as a failure to connect.
                if (message.reason == CloseReason.REPLACED) {
                    onConnectFailure()
                } else {
                    finishEnded(endReasonOf(message.reason))
                    abandonKey()
                }
            }
            else -> {
                endWithProtocolError(link)
                abandonKey()
            }
        }
    }

    private fun onAccepted(link: HostConnection, message: SessionAccepted, resumed: Boolean) {
        val address = machine.address ?: _ui.value.address
        stopLockout()
        connection = link
        openOutbox(link)
        computers.saveFingerprint(address, link.fingerprint)
        if (message.authorized) computers.markAuthorized(address)
        machine.on(SessionEvent.Accepted(message.token))
        link.setReadTimeout(message.timeoutMs)
        _ui.update {
            it.copy(
                screen = Screen.SESSION,
                state = machine.state,
                message = null,
                connectingAddress = "",
                reconnectAttempt = 0,
                reconnectTotal = 0,
                knownHosts = loadKnownHosts(),
                canReturnWithoutPin = message.authorized,
                pinRequired = false,
                noAnswer = false,
                attemptsExhausted = false,
            )
        }
        val session = _session.value.takeIf { resumed } ?: beginSession()
        session.connected(resumed)
        startReading(link)
        startPinging(session, message.heartbeatMs.toLong())
    }

    /** The session finds out everything that it can about the phone before the connection counts. */
    private fun beginSession(): LiveSession {
        closeSession()
        val next = LiveSession(settings.value, noticeTime(), computer)
        next.windowChanged(window)
        next.focusChanged(isFocused)
        if (!isInSight) next.toBackground()
        val phone = PhoneWatcher(getApplication(), next)
        phone.isInSight = isInSight
        phone.start()
        watcher = phone
        _session.value = next
        return next
    }

    private fun closeSession() {
        watcher?.stop()
        watcher = null
        _session.value?.end()
        _session.value = null
    }

    /** Android's accessibility settings can ask for more time to read a notice, or to reach its button. */
    private fun noticeTime(): NoticeTime {
        val accessibility = getApplication<Application>().getSystemService(AccessibilityManager::class.java)
        val reading = AccessibilityManager.FLAG_CONTENT_TEXT or AccessibilityManager.FLAG_CONTENT_ICONS
        return NoticeTime { usualMs, hasButton ->
            val content = if (hasButton) reading or AccessibilityManager.FLAG_CONTENT_CONTROLS else reading
            accessibility.getRecommendedTimeoutMillis(usualMs.toInt(), content).toLong()
        }
    }

    private fun onRejected(message: AuthRejected) {
        machine.on(SessionEvent.Rejected(message.reason))
        when (machine.state) {
            SessionState.PAIRING -> {
                val waitingLockout = message.reason == AuthRejectReason.LOCKED_OUT && message.retryAfterMs > 0
                // The computer no longer takes the key alone: the PIN screen says why it came up.
                val pinRequired = message.reason == AuthRejectReason.PIN_REQUIRED
                _ui.update {
                    it.copy(
                        screen = Screen.PIN,
                        state = machine.state,
                        pin = "",
                        message = if (waitingLockout) null else rejectText(message.reason),
                        pinRequired = it.pinRequired || pinRequired,
                    )
                }
                if (waitingLockout) startLockout(message.retryAfterMs)
            }
            SessionState.IDLE -> {
                abandonKey()
                _ui.update {
                    it.copy(
                        screen = Screen.CONNECT,
                        state = machine.state,
                        pin = "",
                        message = rejectText(message.reason),
                    )
                }
            }
            else -> finishEnded(EndReason.CONNECTION_LOST)
        }
    }

    /** The computer takes no PIN for some time. */
    private fun startLockout(retryAfterMs: Long) {
        lockoutJob?.cancel()
        lockoutJob = viewModelScope.launch {
            countdown(SystemClock::elapsedRealtime, retryAfterMs) { seconds ->
                _ui.update { it.copy(lockoutSeconds = seconds) }
            }
        }
    }

    private fun stopLockout() {
        lockoutJob?.cancel()
        lockoutJob = null
        _ui.update { it.copy(lockoutSeconds = 0) }
    }

    private fun onConnectFailure() {
        closeTransport()
        machine.on(SessionEvent.ConnectionLost)
        abandonKey()
        val address = _ui.value.address
        _ui.update {
            it.copy(
                screen = Screen.CONNECT,
                state = machine.state,
                pin = "",
                message = getApplication<Application>().getString(R.string.connect_failed),
                noAnswer = true,
            )
        }
    }

    private fun onHostChanged() {
        machine.on(SessionEvent.FingerprintMismatch)
        closeAll()
        _ui.update {
            it.copy(
                screen = Screen.CONNECT,
                state = machine.state,
                hostChanged = true,
                pin = "",
                message = null,
                reconnectAttempt = 0,
                reconnectTotal = 0,
                endedReason = null,
                connectingAddress = "",
            )
        }
    }

    // ---------------------------------------------------------------- reading and coming back

    private fun startReading(conn: HostConnection) {
        readJob?.cancel()
        readJob = viewModelScope.launch {
            try {
                while (true) {
                    val message = withContext(Dispatchers.IO) { conn.reader.read() } ?: break
                    if (connection !== conn) return@launch
                    // There is nothing specific to say of `replaced`, so it counts as a drop.
                    if (message is Close && message.reason == CloseReason.REPLACED) break
                    onIncoming(message)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: TruncatedFrameException) {
                // The connection was cut in the middle of a message: a drop.
            } catch (e: ProtocolException) {
                if (connection === conn) endWithProtocolError(conn)
                return@launch
            } catch (e: Exception) {
                // Any other failure to read is a drop too.
            }
            if (connection === conn) beginReconnect()
        }
    }

    /** Tells the computer about a failure of the protocol and ends the session with it. */
    private fun endWithProtocolError(link: HostConnection) {
        if (connection === link) connection = null
        finishEnded(EndReason.PROTOCOL_ERROR)
        farewell(link, Close(CloseReason.PROTOCOL_ERROR))
    }

    /** The last message of a connection, after everything else that waits and with a time limit. */
    private fun farewell(link: HostConnection, message: Close) {
        farewellScope.sendFarewell(link, message, sendExecutor)
    }

    private fun onIncoming(message: Message) {
        when (message) {
            is VideoFrame -> {
                if (instrumented) latencyMeter.onFrameReceived(message.captureUs, nowUs())
                _session.value?.frame(message)
            }
            is Ping -> computer.send(Pong(message.sentUs, nowUs()))
            is Pong -> {
                _session.value?.ponged(message.echoUs)
                if (instrumented) latencyMeter.onPong(message.echoUs, message.responderUs, nowUs())
            }
            is InputAck -> outbox.confirm(message.lastSeq)
            is InputRejected -> Unit // the computer already logged it, without what was typed
            is Close -> finishEnded(endReasonOf(message.reason))
            else -> {
                // The clock of another capture may start from another moment.
                if (message is StreamConfig) latencyMeter.reset()
                _session.value?.received(message)
            }
        }
    }

    /** The computer drops a silent connection, and the session measures how soon each `Ping` is answered. */
    private fun startPinging(session: LiveSession, heartbeatMs: Long) {
        heartbeatJob?.cancel()
        val intervalMs = if (heartbeatMs in 1..PING_MS) heartbeatMs else PING_MS
        heartbeatJob = viewModelScope.launch {
            while (true) {
                val id = nowUs()
                computer.send(Ping(id))
                session.pinged(id)
                delay(intervalMs)
            }
        }
    }

    private fun beginReconnect() {
        if (machine.state != SessionState.ACTIVE) return
        val detectedAt = SystemClock.elapsedRealtime()
        machine.on(SessionEvent.ConnectionLost)
        closeTransport()
        latencyMeter.reset()
        _ui.update {
            it.copy(
                state = machine.state,
                screen = Screen.SESSION,
                reconnectAttempt = 0,
                reconnectTotal = reconnectPolicy.delaysMs.size,
            )
        }
        _session.value?.disconnected()
        reconnectJob = viewModelScope.launch { runReconnect(detectedAt) }
    }

    private suspend fun runReconnect(detectedAtMs: Long) {
        val token = machine.token
        val address = machine.address
        if (token == null || address == null) {
            finishEnded(EndReason.CONNECTION_LOST)
            return
        }
        val timeoutMs = reconnectPolicy.attemptTimeoutMs.toInt()
        val result = reconnector.run(
            detectedAtMs,
            onAttempt = { number -> _ui.update { it.copy(reconnectAttempt = number) } },
        ) {
            val handle = AbortHandle()
            val attempt = try {
                attempt(handle, address, ResumeRequest(token), timeoutMs, timeoutMs)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            if (attempt is Attempt.Answered && !attempt.handshake.isDefinitive()) {
                attempt.link.close()
                null
            } else {
                attempt
            }
        }
        when (result) {
            null -> onAttemptsExhausted()
            Attempt.HostChanged -> onHostChanged()
            is Attempt.Malformed -> endWithProtocolError(result.link)
            is Attempt.Answered -> applyResume(result.link, result.handshake)
        }
    }

    private fun applyResume(link: HostConnection, handshake: Handshake) {
        val message = (handshake as? Handshake.Reply)?.message
        if (message is SessionAccepted) {
            onAccepted(link, message, resumed = true)
            return
        }
        if (handshake is Handshake.Incompatible) {
            farewell(link, Close(handshake.reason))
            finishEnded(endReasonOf(handshake.reason))
            return
        }
        link.close()
        finishEnded(if (message is Close) endReasonOf(message.reason) else EndReason.CONNECTION_LOST)
    }

    // ---------------------------------------------------------------- measuring the video

    /** Turns the mode for measuring on or off. The option is an extra of the intent, with no visible control. */
    fun setInstrumented(enabled: Boolean) {
        instrumented = enabled
        if (!enabled) {
            metricsJob?.cancel()
            metricsJob = null
            return
        }
        if (metricsJob?.isActive == true) return
        metricsJob = viewModelScope.launch {
            while (true) {
                delay(1_000)
                val metrics = latencyMeter.snapshot(nowUs())
                Log.i(
                    TAG_METRICS,
                    String.format(
                        Locale.US,
                        "fps=%.1f p95=%dms dec=%dms frames=%d offset=%s",
                        metrics.fps,
                        metrics.p95LatencyUs / 1_000,
                        metrics.p95DecodeUs / 1_000,
                        metrics.frames,
                        metrics.clockOffsetUs,
                    ),
                )
            }
        }
    }

    /** From the video thread: when a frame was decoded, and when it got to the screen. */
    fun onFrameTiming(captureUs: Long, decodedUs: Long, displayedUs: Long) {
        if (instrumented) latencyMeter.onFrameDisplayed(captureUs, decodedUs, displayedUs)
    }

    private fun nowUs(): Long = System.nanoTime() / 1_000

    // ---------------------------------------------------------------- the activity

    /** The window of the app changed, or what Android puts over it. */
    fun onWindow(value: SessionWindow) {
        window = value
        _session.value?.windowChanged(value)
    }

    /** The window of the app got the attention of the user, or lost it to something over it. */
    fun onFocus(value: Boolean) {
        isFocused = value
        _session.value?.focusChanged(value)
    }

    /** The app went out of sight. The session goes on, without video and with nothing held down. */
    fun onAppBackground() {
        isInSight = false
        watcher?.isInSight = false
        _session.value?.toBackground()
    }

    fun onAppForeground() {
        isInSight = true
        watcher?.isInSight = true
        _session.value?.toForeground()
    }

    /** The activity is going away for good, also from the list of recent apps: nobody comes back to this session. */
    fun onAppClosing() {
        val link = connection ?: return
        connection = null
        closeAll()
        farewell(link, Close(CloseReason.ENDED_BY_CLIENT))
    }

    // ---------------------------------------------------------------- the end

    /** The user ends the session, maybe while the app tries to come back to it. */
    fun endSession() {
        // Taken away before `finishEnded`, which would close it without the last message.
        val link = connection
        connection = null
        finishEnded(EndReason.ENDED_BY_CLIENT)
        if (link != null) farewell(link, Close(CloseReason.ENDED_BY_CLIENT))
    }

    private fun finishEnded(reason: EndReason) {
        val ended = SessionEvent.Ended(closeReasonOf(reason))
        // The first reason counts, and a late one can't show over the first screen.
        if (!machine.takes(ended)) return
        machine.on(ended)
        _ui.update {
            it.copy(
                screen = Screen.ENDED,
                state = machine.state,
                endedReason = reason,
                message = null,
                pin = "",
                reconnectAttempt = 0,
                reconnectTotal = 0,
            )
        }
        closeAll()
    }

    /** Leaves the ended session. The address stays when connecting again can work. */
    fun leaveEnded() {
        if (machine.state != SessionState.ENDED) return
        closeAll()
        machine.reset()
        val address = if (_ui.value.endedReason?.incompatible == true) "" else _ui.value.address
        _ui.value = UiState(address = address, knownHosts = loadKnownHosts())
    }

    // ---------------------------------------------------------------- writing

    /** Where the session leaves what it has for the computer. Without a connection, nothing is kept for later. */
    private val computer = object : Computer {
        override fun send(input: ClientInput): Long? {
            val writer = writer ?: return null
            val seq = outbox.add(input)
            writer.wake()
            // No number may be used twice. The session can't end in the middle of what it is doing now.
            if (outbox.isExhausted) {
                val link = connection
                viewModelScope.launch(Dispatchers.Main) {
                    if (link != null && connection === link) endWithProtocolError(link)
                }
            }
            return seq
        }

        override fun isConfirmed(seq: Long): Boolean = outbox.isConfirmed(seq)

        override fun send(message: Message) {
            val writer = writer ?: return
            outbox.add(message)
            writer.wake()
        }
    }

    private fun openOutbox(link: HostConnection) {
        writer?.stop()
        val box = InputOutbox(SystemClock::elapsedRealtime)
        outbox = box
        writer = OutboxWriter(box, sendExecutor, link::send) {
            viewModelScope.launch { if (connection === link) beginReconnect() }
        }
    }

    private fun closeTransport() {
        heartbeatJob?.cancel()
        heartbeatJob = null
        writer?.stop()
        writer = null
        connection?.close()
        connection = null
    }

    private fun closeAll() {
        readJob?.cancel()
        readJob = null
        connectJob?.cancel()
        connectJob = null
        reconnectJob?.cancel()
        reconnectJob = null
        stopLockout()
        closeTransport()
        closeSession()
        latencyMeter.reset()
    }

    override fun onCleared() {
        // Does nothing if the activity already said goodbye.
        onAppClosing()
        closeAll()
        // What is already in line, as the goodbye, still runs.
        sendExecutor.shutdown()
        super.onCleared()
    }

    companion object {
        /** The extra of the intent that turns on the mode for measuring. */
        const val EXTRA_INSTRUMENTED = "instrumented"
        private const val TAG_METRICS = "LazyRemoteMetrics"
    }

    // ---------------------------------------------------------------- choices, keys and texts

    /** A choice made on the settings screen: applied at once and kept. */
    fun changeSettings(change: (AppSettings) -> AppSettings) = settingsStore.update(change)

    private fun loadKnownHosts(): List<String> = computers.addresses()

    private fun ownName(): String = phoneName(
        Settings.Global.getString(getApplication<Application>().contentResolver, Settings.Global.DEVICE_NAME),
        Build.MODEL,
    )

    /** The key to show to the computer, or none: without one, it asks for the PIN. */
    private fun clientKey(address: String, reconnecting: Boolean): KeyManager? =
        phoneKeys.prepare(address, reconnecting)?.let { runCatching { keyVault.keyManager(it) }.getOrNull() }

    /**
     * Runs [work] on the keys off the main thread, after the work asked before and after [after], and then
     * lists the known computers again.
     */
    private fun workOnKeys(after: Job? = null, work: () -> Unit) {
        val previous = keyWork
        keyWork = viewModelScope.launch {
            previous?.join()
            after?.join()
            withContext(Dispatchers.IO) { work() }
            _ui.update { it.copy(knownHosts = loadKnownHosts()) }
        }
    }

    /** The first pairing was given up: the key made for it goes, once the attempt is over. */
    private fun abandonKey() {
        val address = _ui.value.address
        workOnKeys(after = connectJob) { phoneKeys.abandon(address) }
    }

    /** The attempts to come back ran out: the computer did not end the session on purpose. */
    private fun onAttemptsExhausted() {
        _ui.update { it.copy(attemptsExhausted = true) }
        finishEnded(EndReason.CONNECTION_LOST)
    }

    /** What goes on the screen as an error, or null for an answer that shows in another way. */
    private fun rejectText(reason: AuthRejectReason): String? {
        val text = when (reason) {
            AuthRejectReason.PIN_INVALID -> R.string.pin_invalid
            AuthRejectReason.PIN_EXPIRED -> R.string.pin_expired
            AuthRejectReason.LOCKED_OUT -> R.string.pin_locked_out_generic
            AuthRejectReason.SESSION_BUSY -> R.string.session_busy
            // The PIN screen has a line of its own for the first, and the other ends the session.
            AuthRejectReason.PIN_REQUIRED, AuthRejectReason.TOKEN_INVALID -> return null
        }
        return getApplication<Application>().getString(text)
    }

    private fun endReasonOf(reason: CloseReason): EndReason = when (reason) {
        CloseReason.ENDED_BY_HOST -> EndReason.ENDED_BY_HOST
        CloseReason.REPLACED -> EndReason.CONNECTION_LOST
        CloseReason.HOST_SHUTDOWN -> EndReason.HOST_SHUTDOWN
        CloseReason.VERSION_INCOMPATIBLE -> EndReason.VERSION_INCOMPATIBLE
        CloseReason.NO_COMMON_CODEC -> EndReason.NO_COMMON_CODEC
        CloseReason.PROTOCOL_ERROR -> EndReason.PROTOCOL_ERROR
        CloseReason.ENDED_BY_CLIENT -> EndReason.ENDED_BY_CLIENT
    }

    private fun closeReasonOf(reason: EndReason): CloseReason? = when (reason) {
        EndReason.ENDED_BY_CLIENT -> CloseReason.ENDED_BY_CLIENT
        EndReason.ENDED_BY_HOST -> CloseReason.ENDED_BY_HOST
        EndReason.HOST_SHUTDOWN -> CloseReason.HOST_SHUTDOWN
        EndReason.PROTOCOL_ERROR -> CloseReason.PROTOCOL_ERROR
        EndReason.VERSION_INCOMPATIBLE -> CloseReason.VERSION_INCOMPATIBLE
        EndReason.NO_COMMON_CODEC -> CloseReason.NO_COMMON_CODEC
        EndReason.CONNECTION_LOST -> null
    }
}
