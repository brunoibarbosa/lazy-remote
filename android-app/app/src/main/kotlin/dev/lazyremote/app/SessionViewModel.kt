package dev.lazyremote.app

import android.app.Application
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import dev.lazyremote.app.data.AndroidKeyVault
import dev.lazyremote.app.data.PreferencesStorage
import dev.lazyremote.app.net.PhoneNetworks
import dev.lazyremote.app.net.SearchSocket
import dev.lazyremote.app.net.TlsDialer
import dev.lazyremote.app.net.upInterfaces
import dev.lazyremote.app.session.LiveSession
import dev.lazyremote.client.AppSettings
import dev.lazyremote.client.Clock
import dev.lazyremote.client.ComputerList
import dev.lazyremote.client.ComputerSearch
import dev.lazyremote.client.ConnectFlow
import dev.lazyremote.client.ConnectView
import dev.lazyremote.client.Connector
import dev.lazyremote.client.Dialer
import dev.lazyremote.client.KeyVault
import dev.lazyremote.client.KnownComputers
import dev.lazyremote.client.PhoneInterface
import dev.lazyremote.client.PhoneKeys
import dev.lazyremote.client.SearchSender
import dev.lazyremote.client.SessionWindow
import dev.lazyremote.client.SettingsRepository
import dev.lazyremote.client.phoneName
import dev.lazyremote.protocol.Codec
import dev.lazyremote.protocol.SEARCH_NONCE_BYTES
import java.io.Closeable
import java.security.SecureRandom
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val CLIENT_CODECS = setOf(Codec.JPEG, Codec.H264)

/** How often the interfaces are read while their changes matter: Android tells nothing of some of them. */
private const val INTERFACES_MS = 1_000L

/** The parts that reach the network and the keys of the phone, which a test swaps for ones that reach neither. */
class PhoneAdapters(
    val keyVault: KeyVault,
    val dialer: Dialer,
    /** Makes what sends the questions of the search and gives what comes back to `received`, on the main thread. */
    val searchSender: (received: (datagram: ByteArray, from: String) -> Unit) -> SearchSender,
    val interfaces: () -> List<PhoneInterface>,
)

private fun androidAdapters(): PhoneAdapters {
    val keyVault = AndroidKeyVault()
    return PhoneAdapters(keyVault, TlsDialer(keyVault::clientKey), { SearchSocket(it) }, ::upInterfaces)
}

/**
 * Makes the parts of the app around [ConnectFlow], once, and tells them what happens to the app and the phone. What is
 * on screen is the flow's to decide, and the session on the connection is [SessionWire]'s. Runs on the main thread;
 * what blocks, on `Dispatchers.IO`.
 */
class SessionViewModel @JvmOverloads constructor(
    app: Application,
    private val adapters: PhoneAdapters = androidAdapters(),
) : AndroidViewModel(app) {
    // Not `viewModelScope`, which is cancelled before `onCleared`: the flow first gives up what it is doing.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    // Read here, on the main thread: the file is tiny and the first screen already needs its theme.
    private val settingsStore = SettingsRepository(PreferencesStorage(app, "settings"))

    /** The choices of the settings screen, which the session reads too. */
    val settings: StateFlow<AppSettings> = settingsStore.settings

    internal val wire = SessionWire(app, scope, settings)

    /** The session that the computer accepted, until it ends. */
    val session: StateFlow<LiveSession?> = wire.session

    private val networks = PhoneNetworks(app, adapters.interfaces)
    private lateinit var search: ComputerSearch
    private val searchSender = adapters.searchSender { datagram, from -> search.received(datagram, from) }
    private val random = SecureRandom()
    private val isInSight = MutableStateFlow(false)

    /** Null for the moment it takes to read what the phone keeps: only then can the user choose anything. */
    var flow: ConnectFlow? by mutableStateOf(null)
        private set

    init {
        scope.launch { start() }
    }

    private suspend fun start() {
        val app = getApplication<Application>()
        val computers = withContext(Dispatchers.IO) {
            // The first read waits for the file, and one of an old version takes its new form here (SPEC-012, AC-7),
            // off the main thread. The file keeps its name: the computers and keys of the phone are in it.
            KnownComputers(PreferencesStorage(app, "lazy-remote"), System::currentTimeMillis)
        }
        // Android tells nothing of an access point that is already up.
        val atStart = networks.read()
        val ready = newFlow(computers)
        ready.networksChanged(atStart.networks, atStart.interfaces)
        ready.foreground(isInSight.value)
        flow = ready
        scope.launch { followInterfaces(ready) }
        networks.state.collect { ready.networksChanged(it.networks, it.interfaces) }
    }

    private fun newFlow(computers: KnownComputers): ConnectFlow {
        // A clock that goes on while the phone sleeps, so the wait of a locked PIN keeps counting.
        val clock = Clock(SystemClock::elapsedRealtime)
        search = ComputerSearch(searchSender, clock, ::newNonce) { computers.find(it) != null }
        val connector = Connector(
            computers,
            PhoneKeys(computers, adapters.keyVault),
            adapters.dialer,
            search,
            Dispatchers.IO,
            CLIENT_CODECS,
            clock,
            ::nowUs,
        )
        val list = ComputerList(computers, clock, System::currentTimeMillis, ZoneId::systemDefault)
        return ConnectFlow(scope, connector, list, wire, ::ownName).also { wire.flow = it }
    }

    /**
     * Reads the interfaces when the app comes to the foreground, then each second while it is there without a session
     * connected, and through a whole return from a drop, also in the background (SPEC-012, "Rede do celular").
     */
    private suspend fun followInterfaces(flow: ConnectFlow) {
        combine(isInSight, flow.view) { isInSight, view ->
            val session = view as? ConnectView.InSession
            isInSight to (session?.reconnecting != null || (isInSight && session == null))
        }.distinctUntilChanged().collectLatest { (isInSight, isEachSecond) ->
            if (isInSight || isEachSecond) networks.read()
            while (isEachSecond) {
                delay(INTERFACES_MS)
                networks.read()
            }
        }
    }

    // ---------------------------------------------------------------- the activity

    /** The window of the app changed, or what Android puts over it. */
    fun onWindow(value: SessionWindow) = wire.windowChanged(value)

    /** The window of the app got the attention of the user, or lost it to something over it. */
    fun onFocus(value: Boolean) = wire.focusChanged(value)

    fun onAppForeground() = inSightChanged(true)

    /** The app went out of sight. The session goes on, without video and with nothing held down. */
    fun onAppBackground() = inSightChanged(false)

    /** The activity is going away for good, also from the list of recent apps: nobody comes back to the session. */
    fun onAppClosing() {
        flow?.close()
    }

    private fun inSightChanged(value: Boolean) {
        isInSight.value = value
        wire.inSightChanged(value)
        flow?.foreground(value)
    }

    override fun onCleared() {
        // Does nothing if the activity already said goodbye.
        onAppClosing()
        scope.cancel()
        networks.close()
        (searchSender as? Closeable)?.close()
    }

    // ---------------------------------------------------------------- measuring the video

    /** Turns the mode for measuring on or off. The option is an extra of the intent, with no visible control. */
    fun setInstrumented(enabled: Boolean) = wire.setInstrumented(enabled)

    /** From the video thread: when a frame was decoded, and when it got to the screen. */
    fun onFrameTiming(captureUs: Long, decodedUs: Long, displayedUs: Long) =
        wire.frameTiming(captureUs, decodedUs, displayedUs)

    // ---------------------------------------------------------------- choices and names

    /** A choice made on the settings screen: applied at once and kept. */
    fun changeSettings(change: (AppSettings) -> AppSettings) = settingsStore.update(change)

    private fun ownName(): String = phoneName(
        Settings.Global.getString(getApplication<Application>().contentResolver, Settings.Global.DEVICE_NAME),
        Build.MODEL,
    )

    private fun newNonce() = ByteArray(SEARCH_NONCE_BYTES).also(random::nextBytes)

    companion object {
        /** The extra of the intent that turns on the mode for measuring. */
        const val EXTRA_INSTRUMENTED = "instrumented"
    }
}
