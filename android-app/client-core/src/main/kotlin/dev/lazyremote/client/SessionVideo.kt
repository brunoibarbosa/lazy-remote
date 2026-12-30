package dev.lazyremote.client

import dev.lazyremote.protocol.KeyframeRequest
import dev.lazyremote.protocol.Message
import dev.lazyremote.protocol.MonitorList
import dev.lazyremote.protocol.MonitorSelect
import dev.lazyremote.protocol.SOURCE_COMPOSITE
import dev.lazyremote.protocol.StreamConfig
import dev.lazyremote.protocol.VideoFrame
import dev.lazyremote.protocol.VideoState

/**
 * The video as the session's screen knows it: which of the computer's screens it shows, whether the image is the current
 * one, and what keeps it from being so.
 */
class SessionVideo(private val send: (Message) -> Unit) {
    private val frames = VideoStreamReducer()
    private val pause = PauseControl()

    /** What the host announced last. */
    var stream: StreamConfig? = null
        private set

    /** The stream that the image on the screen came from, or null before the first one of the session. */
    var shown: StreamConfig? = null
        private set

    var screens = ScreenSelection()
        private set

    /** Whether the image is one of the current stream, so that there is something to point at. */
    var isImageCurrent = false
        private set

    /** The host can't get an image of the screen. It lasts until a new image is on the phone. */
    var captureFailed = false
        private set
    var protectedScreen = false
        private set

    /** The newest frame from before the failure, which may still be on its way to the screen. */
    private var lastFrameUs = 0L

    /** When the wait for a new keyframe stops being silent. */
    private var lateAtMs: Long? = null

    val isPaused: Boolean get() = pause.paused
    val isInBackground: Boolean get() = pause.inBackground
    val isRecovering: Boolean get() = frames.recovering

    /** The computer sends all the screens it has, be it one or more. */
    val showsAll: Boolean get() = screens.source == SOURCE_COMPOSITE && !screens.switching

    /** Several screens are in one image, and some of them got too small to read. */
    val isOverview: Boolean get() = shown?.let { screens.compositeBelowMinimum(it.frameW, it.frameH) } == true

    /** The screen on show has few pixels by itself. */
    val isSmall: Boolean
        get() = shown?.takeIf { !screens.isComposite }?.let {
            maxOf(it.desktopW, it.desktopH) < MIN_READABLE_W || minOf(it.desktopW, it.desktopH) < MIN_READABLE_H
        } == true

    /** The host starts every connection with all the screens, and sending video. The last list counts until the next. */
    fun connected(resumed: Boolean) {
        screens = ScreenSelection(screens.list)
        if (resumed) send(KeyframeRequest)
        tell(pause.onConnected(resumed))
    }

    /** The last image stays on the screen, without anything of what was going on. */
    fun disconnected() {
        frames.reset()
        pause.onDisconnected()
        stream = null
        lateAtMs = null
        isImageCurrent = false
        captureFailed = false
        protectedScreen = false
        screens = screens.copy(pending = null)
    }

    fun streamChanged(config: StreamConfig) {
        stream = config
        frames.onStreamConfig(config.configId)
        lateAtMs = null
        isImageCurrent = false
    }

    /** Returns whether the frame can go to the decoder. */
    fun frameReceived(frame: VideoFrame): Boolean {
        if (frames.onFrame(frame.configId, frame.keyframe) != VideoFrameDecision.DELIVER) return false
        if (frame.keyframe) lateAtMs = null
        if (!captureFailed) lastFrameUs = frame.captureUs
        return true
    }

    /** A frame is on the screen. Returns whether the image became the current one with it. */
    fun frameShown(frame: VideoFrame): Boolean {
        if (isImageCurrent || frame.configId != stream?.configId) return false
        if (captureFailed && frame.captureUs <= lastFrameUs) return false
        isImageCurrent = true
        captureFailed = false
        shown = stream
        screens = screens.onFrameRendered()
        tell(pause.onImage())
        return true
    }

    /** The last image stays until another keyframe comes. */
    fun decodingFailed(nowMs: Long) {
        frames.onDecodeError()
        if (lateAtMs != null) return
        send(KeyframeRequest)
        lateAtMs = nowMs + LATE_MS
    }

    fun stateChanged(message: VideoState) {
        when (message.state) {
            VideoState.STREAMING -> protectedScreen = false
            VideoState.PROTECTED_SCREEN -> protectedScreen = true
            VideoState.CAPTURE_FAILED -> {
                captureFailed = true
                isImageCurrent = false
            }
            // `PAUSED` only confirms what the app asked, and can come after a newer request.
            else -> Unit
        }
    }

    /** Returns whether the screen on show was unplugged, which makes the host show all of them. */
    fun monitorsChanged(list: MonitorList): Boolean {
        val next = screens.onMonitorList(list)
        screens = next.dismissDisconnected()
        return next.disconnected
    }

    fun select(source: Int) {
        val (next, wanted) = screens.request(source, enabled = !isPaused)
        screens = next
        wanted?.let { send(MonitorSelect(it)) }
    }

    fun togglePause() = tell(pause.toggle())

    fun toBackground() = tell(pause.onBackground())

    fun toForeground() = tell(pause.onForeground())

    fun advance(nowMs: Long) {
        if (lateAtMs?.let { nowMs >= it } != true) return
        lateAtMs = null
        frames.onKeyframeLate()
    }

    fun nextAtMs(): Long? = lateAtMs

    private fun tell(messages: List<Message>) {
        messages.forEach(send)
        // After a pause the host says again whether the screen is protected.
        if (messages.isNotEmpty()) protectedScreen = false
    }

    private companion object {
        const val LATE_MS = 1_000L
    }
}
