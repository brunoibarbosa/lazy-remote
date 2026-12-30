package dev.lazyremote.client

import dev.lazyremote.protocol.Codec
import dev.lazyremote.protocol.CursorPosition
import dev.lazyremote.protocol.Message
import dev.lazyremote.protocol.MonitorInfo
import dev.lazyremote.protocol.MonitorList
import dev.lazyremote.protocol.MouseButton
import dev.lazyremote.protocol.StreamConfig
import dev.lazyremote.protocol.VideoFrame
import dev.lazyremote.protocol.VideoState

/**
 * A whole session for the tests, with a computer that only keeps what it receives and a clock that the test moves. A dp
 * is a pixel, unless the window says otherwise.
 */
internal class SessionBench(settings: AppSettings = AppSettings(), window: SessionWindow = UPRIGHT) {
    private val computer = FakePort()
    private val messages = mutableListOf<Message>()

    private val port = object : SessionPort, InputPort by computer {
        override fun send(message: Message) {
            messages += message
        }

        override fun onDragStart() = Unit
    }

    val session = SessionController(port, settings) { usualMs, _ -> usualMs }
    var now = 1_000L

    private var stream = 0L
    private var captured = 0L

    init {
        session.windowChanged(window, now)
    }

    val view: SessionView get() = session.view()

    /** What the computer was asked to do since the last time. */
    fun take(): List<ClientInput> = computer.take()

    /** The other messages that it received since the last time. */
    fun takeMessages(): List<Message> = messages.toList().also { messages.clear() }

    // ---------------------------------------------------------------- the computer

    /** The computer accepts the session, and the first image is on the phone. */
    fun start(monitors: Int = 1): SessionBench = apply {
        session.connected(resumed = false, now)
        monitors(monitors)
        stream()
        image()
        takeMessages()
    }

    /** So many screens side by side, with one of them on show, or all. */
    fun monitors(count: Int, source: Int = 0) {
        val all = List(count) { MonitorInfo(it + 1, it * 1920, 0, 1920, 1080, 100, primary = it == 0) }
        session.monitorsChanged(MonitorList(0, 0, count * 1920, 1080, source, all), now)
    }

    fun stream(desktopW: Int = 1920, desktopH: Int = 1080, codec: Codec = Codec.JPEG) {
        val scale = maxOf(1f, desktopW / 1920f, desktopH / 1080f)
        val frameW = (desktopW / scale).toInt()
        val frameH = (desktopH / scale).toInt()
        session.streamChanged(StreamConfig(++stream, codec, frameW, frameH, desktopW, desktopH, 30), now)
    }

    /** One more image of the current stream gets to the screen. */
    fun image() {
        val frame = VideoFrame(stream, ++captured, true, ByteArray(0))
        if (session.frameReceived(frame, now) && session.awaitsFrame) session.frameShown(frame, now)
    }

    /** The computer tells where its cursor is, in pixels of the image. */
    fun cursor(x: Int, y: Int) = session.cursorMoved(CursorPosition(stream, x, y, true), now)

    fun state(state: Int) = session.videoStateChanged(VideoState(state), now)

    /** The connection drops and comes back, as far as the first image of the new one. */
    fun drop() = session.disconnected(now)

    fun comeBack(monitors: Int = 1) {
        session.connected(resumed = true, now)
        monitors(monitors)
        stream()
        image()
    }

    /** The computer answers so late to the next pings that the connection counts as slow, or in no time. */
    fun answers(afterMs: Long) = repeat(5) {
        val id = ++pings
        session.pinged(id, now)
        pass(afterMs)
        session.ponged(id, now)
        pass(1_000 - afterMs)
    }

    private var pings = 0L

    // ---------------------------------------------------------------- the phone

    /** Time goes by, and the session does what it said that it had to do. */
    fun pass(ms: Long) {
        val end = now + ms
        var turns = 0
        while (true) {
            val next = session.nextAtMs()?.takeIf { it <= end } ?: break
            check(++turns < 10_000) { "the session never rests" }
            now = maxOf(now, next)
            session.advance(now)
        }
        now = end
    }

    fun window(value: SessionWindow) = session.windowChanged(value, now)

    fun toggle(panel: Panel) = session.toggle(panel, now)

    fun back() = session.back(now)

    /** The user asks for the keyboard, and Android opens it. */
    fun openKeyboard(window: SessionWindow = UPRIGHT) {
        toggle(Panel.KEYBOARD)
        window(window.copy(keyboard = KEYBOARD))
    }

    fun devices(vararg connected: ConnectedDevice) = session.devicesChanged(connected.toList(), now)

    fun tap(x: Float, y: Float, zone: TouchZone = TouchZone.VIDEO) {
        session.act(now) { touch.begin(zone, now, Finger(1, x, y)) }
        session.act(now) { touch.end(zone, now + 50) }
    }

    /** A tap in the middle of the video. */
    fun tapVideo() = view.layout.video.area.let { tap(it.middleX, it.middleY) }

    /** Two fingers enlarge the image to twice its size. */
    fun pinch() {
        val area = view.layout.video.area
        fun fingers(apart: Float) = listOf(
            Finger(1, area.middleX - apart / 2, area.middleY),
            Finger(2, area.middleX + apart / 2, area.middleY),
        )
        session.act(now) {
            touch.begin(TouchZone.VIDEO, now, fingers(100f).first())
            touch.move(TouchZone.VIDEO, listOf(TouchSample(now + 10, fingers(100f)), TouchSample(now + 200, fingers(200f))))
            touch.end(TouchZone.VIDEO, now + 220)
        }
    }

    fun key(scanCode: Int, pressed: Boolean = true): Boolean =
        session.act(now) { onKey(HardwareKey(KEYBOARD_ID, scanCode, pressed)) }

    /** `Ctrl`+`Alt`+`Shift`+`Enter`, from the first press to the last release. */
    fun immersiveShortcut() {
        val keys = listOf(CTRL, ALT, SHIFT, ENTER)
        keys.forEach { key(it) }
        keys.reversed().forEach { key(it, pressed = false) }
    }

    fun holdLeftClick() = session.act(now) { touch.clickDown(MouseButton.LEFT) }

    companion object {
        /** 400 dp wide, with an image of 16 by 9 that takes the whole width. */
        val UPRIGHT = SessionWindow(400f, 870f, bars = Edges(top = 24f, bottom = 16f), labelLine = 14f)

        /** 100 dp of controls and camera on the left, and 80 of controls on the right. */
        val SIDEWAYS = SessionWindow(
            870f,
            400f,
            cutouts = listOf(Rect(4f, 190f, 20f, 20f)),
            cutoutEdges = Edges(left = 24f),
            labelLine = 14f,
        )

        const val KEYBOARD = 280f

        val KEYS = ConnectedDevice("keys", keyboard = true, mouse = false)
        val MOUSE = ConnectedDevice("mouse", keyboard = false, mouse = true)

        const val KEYBOARD_ID = 30
        const val CTRL = 29
        const val SHIFT = 42
        const val ALT = 56
        const val ENTER = 28
        const val LETTER_A = 30
    }
}
