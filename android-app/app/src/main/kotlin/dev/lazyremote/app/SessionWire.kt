package dev.lazyremote.app

import android.app.Application
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityManager
import dev.lazyremote.app.session.Computer
import dev.lazyremote.app.session.LiveSession
import dev.lazyremote.app.session.PhoneWatcher
import dev.lazyremote.client.AppSettings
import dev.lazyremote.client.ClientInput
import dev.lazyremote.client.ConnectFlow
import dev.lazyremote.client.InputOutbox
import dev.lazyremote.client.LatencyMeter
import dev.lazyremote.client.Link
import dev.lazyremote.client.NoticeTime
import dev.lazyremote.client.OutboxWriter
import dev.lazyremote.client.SessionHost
import dev.lazyremote.client.SessionWindow
import dev.lazyremote.client.sendFarewell
import dev.lazyremote.protocol.Close
import dev.lazyremote.protocol.InputAck
import dev.lazyremote.protocol.InputRejected
import dev.lazyremote.protocol.Message
import dev.lazyremote.protocol.Ping
import dev.lazyremote.protocol.Pong
import dev.lazyremote.protocol.ProtocolException
import dev.lazyremote.protocol.SessionAccepted
import dev.lazyremote.protocol.StreamConfig
import dev.lazyremote.protocol.TruncatedFrameException
import dev.lazyremote.protocol.VideoFrame
import java.util.Locale
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The session tells whether the connection is good from an answer each second. */
private const val PING_MS = 1_000L

/** How long the thread that writes waits for more to write before it ends. */
private const val IDLE_WRITER_MS = 10_000L

private const val TAG_METRICS = "LazyRemoteMetrics"

/** The time of a `Pong` and of the measures, in microseconds. */
internal fun nowUs(): Long = System.nanoTime() / 1_000

/**
 * The app's side of the session that [ConnectFlow] holds: reads what the computer sends, writes what the [LiveSession]
 * asks for and pings. The [LiveSession] is the same through a drop; the queue, the writer and the coroutines are of one
 * connection, so nothing that comes late from an old one reaches the new.
 *
 * Runs on the main thread, except what says otherwise.
 */
internal class SessionWire(
    private val app: Application,
    private val scope: CoroutineScope,
    private val settings: StateFlow<AppSettings>,
) : SessionHost {
    /** The flow that calls this, set as soon as it is made: it takes this host to be made. */
    lateinit var flow: ConnectFlow

    private val current = MutableStateFlow<LiveSession?>(null)

    /** The session that the computer accepted, until it ends. */
    val session: StateFlow<LiveSession?> = current.asStateFlow()

    /**
     * The only thread that writes to the network. Input comes from the main thread, which can't, and keeps its order.
     * It is never shut down, so that a goodbye asked after the view model is gone still leaves; idle, it ends.
     */
    private val sendThread = ScheduledThreadPoolExecutor(1) { Thread(it, "lazy-remote-send") }.apply {
        setKeepAliveTime(IDLE_WRITER_MS, TimeUnit.MILLISECONDS)
        allowCoreThreadTimeOut(true)
    }

    /** Only times the goodbye out. Never cancelled, for the same reason. */
    private val farewellScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // Of the connection of the session, null without one; the queue stays after it, for what it still tells.
    private var link: Link? = null
    private var outbox = InputOutbox(SystemClock::elapsedRealtime)
    private var writer: OutboxWriter? = null
    private var serving: Job? = null

    private var watcher: PhoneWatcher? = null

    // What the activity said last, for a session that begins later.
    private var window = SessionWindow()
    private var isFocused = true
    private var isInSight = true

    // The mode for measuring, turned on by a developer option: logs the frames per second and the latency of the video,
    // and nothing else.
    private val latencyMeter = LatencyMeter()

    @Volatile
    private var instrumented = false
    private var metricsJob: Job? = null

    /** Where the session leaves what it has for the computer. Without a connection, nothing is kept for later. */
    private val computer = object : Computer {
        override fun send(input: ClientInput): Long? {
            val writer = writer ?: return null
            val seq = outbox.add(input)
            writer.wake()
            // No number may be used twice. The session can't end in the middle of what it is doing now.
            if (outbox.isExhausted) {
                link?.let { exhausted -> scope.launch(Dispatchers.Main) { flow.protocolError(exhausted) } }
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

    // ---------------------------------------------------------------- what the flow asks

    override fun connected(link: Link, accepted: SessionAccepted, resumed: Boolean) {
        stopServing()
        this.link = link
        outbox = InputOutbox(SystemClock::elapsedRealtime)
        writer = OutboxWriter(outbox, sendThread, link::send) { scope.launch { flow.connectionLost(link) } }
        // The session finds out what it can about the phone before the connection counts.
        val live = current.value.takeIf { resumed } ?: begin()
        live.connected(resumed)
        serving = scope.launch {
            launch { ping(live, accepted.heartbeatMs.toLong()) }
            read(link, live)
        }
    }

    override fun dropped() {
        stopServing()
        latencyMeter.reset()
        current.value?.disconnected()
    }

    override fun ended() {
        stopServing()
        latencyMeter.reset()
        closeSession()
    }

    override fun farewell(link: Link, message: Close) {
        farewellScope.sendFarewell(link, message, sendThread)
    }

    /** Stops reading, writing and pinging. The connection stays open: the flow closes it, or says goodbye on it. */
    private fun stopServing() {
        serving?.cancel()
        serving = null
        writer?.stop()
        writer = null
        link = null
    }

    // ---------------------------------------------------------------- the connection

    private suspend fun read(link: Link, live: LiveSession) {
        try {
            while (true) {
                val message = withContext(Dispatchers.IO) { link.receive() } ?: break
                if (message is Close) {
                    // The flow ends the session with it, or takes `replaced` for a drop.
                    flow.closedByComputer(link, message.reason)
                    return
                }
                received(message, live)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: TruncatedFrameException) {
            // The connection was cut in the middle of a message: a drop.
        } catch (e: ProtocolException) {
            flow.protocolError(link)
            return
        } catch (e: Exception) {
            // Any other failure to read is a drop too.
        }
        flow.connectionLost(link)
    }

    private fun received(message: Message, live: LiveSession) {
        when (message) {
            is VideoFrame -> {
                if (instrumented) latencyMeter.onFrameReceived(message.captureUs, nowUs())
                live.frame(message)
            }
            is Ping -> computer.send(Pong(message.sentUs, nowUs()))
            is Pong -> {
                live.ponged(message.echoUs)
                if (instrumented) latencyMeter.onPong(message.echoUs, message.responderUs, nowUs())
            }
            is InputAck -> outbox.confirm(message.lastSeq)
            is InputRejected -> Unit // the computer already logged it, without what was typed
            else -> {
                // The clock of another capture may start from another moment.
                if (message is StreamConfig) latencyMeter.reset()
                live.received(message)
            }
        }
    }

    /** The computer drops a silent connection, and the session measures how soon each `Ping` is answered. */
    private suspend fun ping(live: LiveSession, heartbeatMs: Long) {
        val intervalMs = if (heartbeatMs in 1..PING_MS) heartbeatMs else PING_MS
        while (true) {
            val id = nowUs()
            computer.send(Ping(id))
            live.pinged(id)
            delay(intervalMs)
        }
    }

    // ---------------------------------------------------------------- the session

    private fun begin(): LiveSession {
        closeSession()
        val next = LiveSession(settings.value, noticeTime(), computer)
        next.windowChanged(window)
        next.focusChanged(isFocused)
        if (!isInSight) next.toBackground()
        val phone = PhoneWatcher(app, next)
        phone.isInSight = isInSight
        phone.start()
        watcher = phone
        current.value = next
        return next
    }

    private fun closeSession() {
        watcher?.stop()
        watcher = null
        current.value?.end()
        current.value = null
    }

    /** Android's accessibility settings can ask for more time to read a notice, or to reach its button. */
    private fun noticeTime(): NoticeTime {
        val accessibility = app.getSystemService(AccessibilityManager::class.java)
        val reading = AccessibilityManager.FLAG_CONTENT_TEXT or AccessibilityManager.FLAG_CONTENT_ICONS
        return NoticeTime { usualMs, hasButton ->
            val content = if (hasButton) reading or AccessibilityManager.FLAG_CONTENT_CONTROLS else reading
            accessibility.getRecommendedTimeoutMillis(usualMs.toInt(), content).toLong()
        }
    }

    // ---------------------------------------------------------------- the activity

    fun windowChanged(value: SessionWindow) {
        window = value
        current.value?.windowChanged(value)
    }

    fun focusChanged(value: Boolean) {
        isFocused = value
        current.value?.focusChanged(value)
    }

    fun inSightChanged(value: Boolean) {
        isInSight = value
        watcher?.isInSight = value
        if (value) current.value?.toForeground() else current.value?.toBackground()
    }

    // ---------------------------------------------------------------- measuring the video

    fun setInstrumented(enabled: Boolean) {
        instrumented = enabled
        if (!enabled) {
            metricsJob?.cancel()
            metricsJob = null
            return
        }
        if (metricsJob?.isActive == true) return
        metricsJob = scope.launch {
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

    /** From the video thread. */
    fun frameTiming(captureUs: Long, decodedUs: Long, displayedUs: Long) {
        if (instrumented) latencyMeter.onFrameDisplayed(captureUs, decodedUs, displayedUs)
    }
}
