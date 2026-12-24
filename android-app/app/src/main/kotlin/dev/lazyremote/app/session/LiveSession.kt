package dev.lazyremote.app.session

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import dev.lazyremote.client.AppSettings
import dev.lazyremote.client.ClientInput
import dev.lazyremote.client.ConnectedDevice
import dev.lazyremote.client.InputPort
import dev.lazyremote.client.NoticeTime
import dev.lazyremote.client.Orientation
import dev.lazyremote.client.Panel
import dev.lazyremote.client.Rect
import dev.lazyremote.client.SessionController
import dev.lazyremote.client.SessionInput
import dev.lazyremote.client.SessionPort
import dev.lazyremote.client.SessionWindow
import dev.lazyremote.client.VideoOutput
import dev.lazyremote.protocol.CursorPosition
import dev.lazyremote.protocol.KeyframeRequest
import dev.lazyremote.protocol.Message
import dev.lazyremote.protocol.MonitorList
import dev.lazyremote.protocol.StreamConfig
import dev.lazyremote.protocol.VideoFrame
import dev.lazyremote.protocol.VideoState

/** The computer of a session: where the input and the messages go. */
interface Computer : InputPort {
    fun send(message: Message)
}

/**
 * A session from the moment the computer accepts it until it ends. It gives the [SessionController] the time and a
 * timer, and shows the interface what there is on the screen as Compose state. It goes on while Android makes the
 * activity again.
 *
 * Everything runs on the main thread, except the functions that say otherwise.
 */
class LiveSession(settings: AppSettings, time: NoticeTime, computer: Computer) {
    private var isOver = false

    /** A finger that held still began to drag, and it covers the mark of that: the phone should vibrate. */
    var onDragStart: () -> Unit = {}

    private val port = object : SessionPort {
        override fun send(input: ClientInput): Long? = if (isOver) null else computer.send(input)

        override fun isConfirmed(seq: Long): Boolean = computer.isConfirmed(seq)

        override fun send(message: Message) {
            if (!isOver) computer.send(message)
        }

        override fun onDragStart() = this@LiveSession.onDragStart()
    }

    private val controller = SessionController(port, settings, time)

    /** What the screen shows, apart from what moves over the video. */
    var view by mutableStateOf(controller.view())
        private set

    /** What moves over the video. It changes with every movement, so it should be read only while drawing. */
    var scene by mutableStateOf(controller.scene())
        private set

    /** Carries out something and shows what came of it. */
    private inline fun <T> tell(action: SessionController.(nowMs: Long) -> T): T =
        controller.action(SystemClock.uptimeMillis()).also { refresh() }

    private fun refresh() {
        view = controller.view()
        scene = controller.scene()
        output?.geometry(scene.geometry)
        awaitsFrame = controller.awaitsFrame
        refreshImeField()
        schedule()
    }

    /** The session ended. What is still on the screen for a moment has nobody to talk to. */
    fun end() {
        isOver = true
        output = null
        handler.removeCallbacks(onTime)
    }

    // ---------------------------------------------------------------- time

    private val handler = Handler(Looper.getMainLooper())
    private var dueAtMs: Long? = null
    private val onTime = Runnable {
        dueAtMs = null
        tell { advance(it) }
    }

    private fun schedule() {
        val next = if (isOver) null else controller.nextAtMs()
        if (next == dueAtMs) return
        handler.removeCallbacks(onTime)
        dueAtMs = next
        if (next != null) handler.postAtTime(onTime, next)
    }

    // ---------------------------------------------------------------- the connection

    fun connected(resumed: Boolean) = tell { connected(resumed, it) }

    fun disconnected() = tell { disconnected(it) }

    fun pinged(id: Long) = tell { pinged(id, it) }

    fun ponged(id: Long) = tell { ponged(id, it) }

    /** News of the screens, of the cursor or of the video, but not of its frames, which go to [frame]. */
    fun received(message: Message) {
        when (message) {
            is StreamConfig -> {
                tell { streamChanged(message, it) }
                stream = message
                frame = null
                output?.stream(message)
            }
            is VideoState -> tell { videoStateChanged(message, it) }
            is CursorPosition -> tell { cursorMoved(message, it) }
            is MonitorList -> tell { monitorsChanged(message, it) }
            else -> Unit
        }
    }

    /** Returns whether the frame goes to the screen. */
    fun frame(value: VideoFrame): Boolean {
        if (!tell { frameReceived(value, it) }) return false
        frame = value
        output?.frame(value)
        return true
    }

    // ---------------------------------------------------------------- the surface of the video

    private var output: VideoOutput? = null

    /** What a new surface starts from. With the video paused or cut, nothing else would come. */
    private var stream: StreamConfig? = null
    private var frame: VideoFrame? = null

    @Volatile
    private var awaitsFrame = true

    fun drawOn(value: VideoOutput) {
        if (isOver) return
        output = value
        stream?.let(value::stream)
        value.geometry(scene.geometry)
        frame?.let(value::frame)
    }

    /** The surface is gone, unless another one already took its place. */
    fun stopDrawing(value: VideoOutput) {
        if (output === value) output = null
    }

    /** From the video thread: a frame is on the screen. */
    fun frameShown(value: VideoFrame) {
        if (awaitsFrame) handler.post { tell { frameShown(value, it) } }
    }

    /** From the video thread: a frame couldn't be decoded. */
    fun decodingFailed() {
        handler.post { tell { decodingFailed(it) } }
    }

    /** From the video thread: the surface has no image to start from. */
    fun keyframeNeeded() {
        handler.post { port.send(KeyframeRequest) }
    }

    // ---------------------------------------------------------------- the phone

    fun windowChanged(value: SessionWindow) = tell { windowChanged(value, it) }

    fun focusChanged(value: Boolean) = tell { focusChanged(value, it) }

    fun toBackground() = tell { toBackground(it) }

    fun toForeground() = tell { toForeground(it) }

    fun phoneHeld(value: Orientation?) = tell { phoneHeld(value, it) }

    fun autoRotateChanged(value: Boolean) = tell { autoRotateChanged(value, it) }

    fun devicesChanged(value: Collection<ConnectedDevice>) = tell { devicesChanged(value, it) }

    fun deviceRemoved(id: Int) = tell { deviceRemoved(id, it) }

    // ---------------------------------------------------------------- what the user picks on the screen

    fun toggle(panel: Panel) = tell { toggle(panel, it) }

    fun close() = tell { close(it) }

    /** Android's Back. */
    fun back() = tell { back(it) }

    fun turnTo(orientation: Orientation) = tell { turnTo(orientation, it) }

    fun enterImmersive() = tell { enterImmersive(it) }

    fun toggleControlMode() = tell { toggleControlMode(it) }

    fun resetZoom() = tell { resetZoom(it) }

    fun select(source: Int) = tell { select(source, it) }

    fun pauseVideo() = tell { pauseVideo(it) }

    fun resumeVideo() = tell { resumeVideo(it) }

    // ---------------------------------------------------------------- fingers, keys and mice

    /** Everything that the user does to the computer goes through here. */
    fun <T> act(action: SessionInput.() -> T): T = tell { act(it, action) }

    /**
     * The gesture that Android delivers now comes from a mouse, although it can look like the one of a finger. The
     * controls take it as a click, and what only answers to fingers leaves it alone.
     */
    var isMouseGesture = false

    /** Whether Android's pointer hides at this place of the screen. */
    fun hidesPointer(x: Float, y: Float): Boolean = !isOver && controller.hidesPointer(x, y)

    /** Something over the video that a mouse can click got to a [place], or left the screen. */
    fun controlPlaced(control: Any, place: Rect?) = controller.controlPlaced(control, place)

    // ---------------------------------------------------------------- the phone's keyboard

    /** The invisible text field. It is Compose state of its own because a text field needs its new value at once. */
    var imeField by mutableStateOf(startedOver())
        private set

    /** How many times the field started over, given back with each change made to it. */
    var imeGeneration by mutableIntStateOf(controller.imeGeneration)
        private set

    fun imeChanged(value: TextFieldValue, generation: Int) = tell { nowMs ->
        val start = value.composition?.start ?: -1
        val end = value.composition?.end ?: -1
        val counts = act(nowMs) { imeChanged(value.text, start, end, generation) }
        // The field is controlled: it keeps what the phone's keyboard wrote unless it has to be written again.
        if (counts) imeField = value.withCursorAfterSentinel()
    }

    /** Writes the field again when something else changed it, which also makes the phone's keyboard start over. */
    private fun refreshImeField() {
        if (imeGeneration == controller.imeGeneration && imeField.text == controller.imeText) return
        imeField = startedOver()
        imeGeneration = controller.imeGeneration
    }

    private fun startedOver(): TextFieldValue = controller.imeText.let { TextFieldValue(it, TextRange(it.length)) }

    /** The phone's keyboard can take the cursor to the start of the field, where the sentinel has to stay. */
    private fun TextFieldValue.withCursorAfterSentinel(): TextFieldValue =
        if (text.isEmpty() || selection.min >= 1) {
            this
        } else {
            copy(selection = TextRange(maxOf(1, selection.start), maxOf(1, selection.end)))
        }
}
