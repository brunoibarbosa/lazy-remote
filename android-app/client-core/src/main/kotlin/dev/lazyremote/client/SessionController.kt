package dev.lazyremote.client

import dev.lazyremote.protocol.Codec
import dev.lazyremote.protocol.CursorPosition
import dev.lazyremote.protocol.Message
import dev.lazyremote.protocol.MonitorList
import dev.lazyremote.protocol.StreamConfig
import dev.lazyremote.protocol.VideoFrame
import dev.lazyremote.protocol.VideoState
import kotlin.math.min
import kotlin.math.roundToInt

/** What the session needs from the rest of the app. */
interface SessionPort : InputPort {
    fun send(message: Message)

    /** A finger that held still began to drag, and it covers what would show that. */
    fun onDragStart()
}

/** The three shapes of the session's screen. */
enum class ScreenMode { PORTRAIT, LANDSCAPE, IMMERSIVE }

/** What the user can open over the session, one at a time. */
enum class Panel { KEYBOARD, SHORTCUTS, SCREENS, END }

/** A quick answer at the top of the video. */
sealed interface Confirmation {
    data class Mode(val mode: ControlMode) : Confirmation

    data class Zoom(val percent: Int) : Confirmation
}

/** What the session's screen shows, apart from what moves over the video. */
data class SessionView(
    val mode: ScreenMode,
    val layout: SessionLayout,
    /** Which way up the screen has to be, or null when Android decides it. */
    val orientation: Orientation?,
    /** Without a connection, only the button that ends the session works. */
    val isActive: Boolean,
    val canTurn: Boolean,
    val open: Panel?,
    val controlMode: ControlMode,
    val screens: ScreenSelection,
    val isPaused: Boolean,
    /** What covers the video, or null when nothing does. */
    val covered: StateNotice?,
    /** Whether the computer still answers to fingers and mice on the image, even if the image is paused. */
    val canPoint: Boolean,
    val isRecovering: Boolean,
    val notice: Notice?,
    val exitHint: Boolean,
    /** There is a keyboard to leave the immersive mode with. */
    val hasKeyboard: Boolean,
    val confirmation: Confirmation?,
    val quality: ConnectionQuality?,
    val modifiers: Map<KeyModifier, ModifierMode>,
    val hasZoomButton: Boolean,
    /** Where a slide from the side of the screen shouldn't be the Back of Android. */
    val reserved: List<Rect>,
)

/** What moves over the video: the part of the image that shows, and the arrow. */
data class SessionScene(
    val geometry: VideoGeometry,
    /** The tip of the arrow, or null when there is none. */
    val arrow: ScreenPoint?,
    val isDragging: Boolean,
)

/**
 * The session from the moment the computer accepts it until it ends: what its screen shows, and what fingers, keys and
 * mice do.
 *
 * The network and the screen tell it what happened and then read [view] and [scene]. Everything runs on the thread of
 * the interface, and every time comes from the clock of Android's events. While nothing happens, somebody has to call
 * [advance] at [nextAtMs].
 */
class SessionController(
    private val port: SessionPort,
    settings: AppSettings,
    time: NoticeTime,
) : InputHost {
    /** What a finger on the video does. The trackpad doesn't change with it. */
    override var controlMode = ControlMode.TRACKPAD
        private set

    private val stage = VideoStage()
    private val input = SessionInput(stage, port, this)
    private val video = SessionVideo(port::send)
    private val meter = ConnectionMeter()

    private var nowMs = 0L

    /** Runs [action] and then everything that follows from it. */
    private inline fun <T> at(atMs: Long, action: () -> T): T {
        nowMs = atMs
        return action().also { settle() }
    }

    // ---------------------------------------------------------------- the connection

    private var isActive = false

    /** A new session begins, or the connection of this one came back. */
    fun connected(resumed: Boolean, atMs: Long) = at(atMs) {
        isActive = true
        meter.reset()
        video.connected(resumed)
    }

    /** The connection dropped, and the app tries again. */
    fun disconnected(atMs: Long) = at(atMs) {
        isActive = false
        input.disconnected()
        if (open != Panel.END) show(null)
        video.disconnected()
    }

    /** The app sends a `Ping` every second. */
    fun pinged(id: Long, atMs: Long) = at(atMs) { measured { meter.sent(id, atMs) } }

    fun ponged(id: Long, atMs: Long) = at(atMs) { measured { meter.answered(id, atMs) } }

    private var toldSlowAtMs: Long? = null

    private fun measured(by: () -> Unit) {
        val before = meter.quality
        by()
        val becameSlow = meter.quality == ConnectionQuality.SLOW && before != ConnectionQuality.SLOW
        // In portrait the bar says it.
        if (!becameSlow || mode == ScreenMode.PORTRAIT) return
        if (toldSlowAtMs?.let { nowMs - it < SLOW_AGAIN_MS } == true) return
        toldSlowAtMs = nowMs
        notices.add(Notice.SlowConnection)
    }

    // ---------------------------------------------------------------- the video

    /** The notices about the size of the screen that the user already had. */
    private val toldSizes = mutableSetOf<Notice>()

    /** Whether the user already knows, in this pause, that the image can be old. */
    private var toldPaused = false

    /** Whether [frameShown] has to know of the next frame on the screen. The others change nothing. */
    val awaitsFrame: Boolean get() = !video.isImageCurrent

    fun streamChanged(config: StreamConfig, atMs: Long) = at(atMs) {
        // The gesture points at an image that is going away.
        input.touch.cancel()
        video.streamChanged(config)
        input.stream(config.configId, config.frameW, config.frameH)
        stage.stream(config.frameW, config.frameH, resizable = config.codec == Codec.JPEG)
    }

    /** Returns whether the frame has to go to the decoder. */
    fun frameReceived(frame: VideoFrame, atMs: Long): Boolean {
        val wasRecovering = video.isRecovering
        val goes = video.frameReceived(frame)
        // It comes many times a second and seldom changes anything on the screen.
        if (wasRecovering != video.isRecovering) at(atMs) {}
        return goes
    }

    fun frameShown(frame: VideoFrame, atMs: Long) {
        if (video.frameShown(frame)) at(atMs) {
            val notice = if (video.isOverview) Notice.Overview else Notice.SmallScreen
            if (isTrue(notice) && toldSizes.add(notice)) notices.add(notice)
        }
    }

    fun decodingFailed(atMs: Long) = at(atMs) { video.decodingFailed(atMs) }

    fun videoStateChanged(message: VideoState, atMs: Long) = at(atMs) {
        video.stateChanged(message)
        // There is nothing left to point at. The other gestures go on.
        if (!video.isImageCurrent && controlMode == ControlMode.DIRECT) input.touch.cancel(TouchZone.VIDEO)
    }

    fun cursorMoved(message: CursorPosition, atMs: Long) = at(atMs) {
        if (message.configId == video.stream?.configId) {
            stage.cursorMoved(message.x, message.y, message.visible, atMs)
        }
    }

    fun monitorsChanged(list: MonitorList, atMs: Long) = at(atMs) {
        if (video.monitorsChanged(list)) notices.add(Notice.ScreenGone)
        if (open == Panel.SCREENS && !video.screens.selectorVisible) show(null)
    }

    /** Shows one of the screens of the list, or all of them. */
    fun select(source: Int, atMs: Long) = at(atMs) {
        if (isActive) video.select(source)
        show(null)
    }

    fun pauseVideo(atMs: Long) = at(atMs) {
        if (!isActive || video.isPaused) return@at
        toldPaused = false
        video.togglePause()
        if (open == Panel.SCREENS) show(null)
    }

    fun resumeVideo(atMs: Long) = at(atMs) { if (isActive && video.isPaused) video.togglePause() }

    /** Shows the whole image again. */
    fun resetZoom(atMs: Long) = at(atMs) { if (isActive) stage.showWhole() }

    // ---------------------------------------------------------------- the window

    private var window = SessionWindow()
    private var layouts = SessionLayouts(window.density)
    private var isFocused = true

    /** What the layout was made from. */
    private var arranged: List<Any?>? = null
    private var layout = SessionLayout(VideoPlace(Rect(0f, 0f, 0f, 0f)))

    fun windowChanged(value: SessionWindow, atMs: Long) = at(atMs) {
        if (value.density != window.density) densityChanged(value.density)
        window = value
        if (open == Panel.KEYBOARD) keyboardMoved()
    }

    /** Every distance is another one, also the ones that fingers and mice are going through. */
    private fun densityChanged(density: Float) {
        input.releaseAll()
        input.density = density
        stage.density = density
        layouts = SessionLayouts(density)
    }

    fun focusChanged(value: Boolean, atMs: Long) = at(atMs) {
        isFocused = value
        if (!value) input.releaseAll()
        // Android brings the keyboard back a little after the window.
        if (hiddenAtMs != null) hiddenAtMs = atMs
    }

    fun toBackground(atMs: Long) = at(atMs) {
        if (video.isInBackground) return@at
        if (open == Panel.KEYBOARD) show(null)
        input.releaseAll()
        video.toBackground()
    }

    fun toForeground(atMs: Long) = at(atMs) { video.toForeground() }

    // ---------------------------------------------------------------- what the user opens

    private var open: Panel? = null

    /** The phone's keyboard was on the screen since the user asked for it. */
    private var hadKeyboard = false

    /** Until when to wait for the phone's keyboard before showing the special keys without it. */
    private var keyboardDueMs = 0L

    /** Since when the phone's keyboard is hidden, although the user didn't ask for that here. */
    private var hiddenAtMs: Long? = null

    /** Opens [panel], or closes it if it is what is open. */
    fun toggle(panel: Panel, atMs: Long) = at(atMs) {
        val allowed = when (panel) {
            Panel.END -> true
            Panel.SCREENS -> isActive && !video.isPaused && video.screens.selectorVisible
            else -> isActive
        }
        if (open == panel) show(null) else if (allowed) show(panel)
    }

    fun close(atMs: Long) = at(atMs) { show(null) }

    /** Android's Back. */
    fun back(atMs: Long) = at(atMs) {
        when {
            open != null -> show(null)
            immersive.isOn -> immersive.leave()
            else -> show(Panel.END)
        }
    }

    private fun show(panel: Panel?) {
        if (open == panel) return
        // What is being typed goes, and nothing on the bar of special keys stays down.
        if (open == Panel.KEYBOARD) input.closeKeyboard()
        // The keys and the mouse belong to what opens now.
        if (panel == Panel.SCREENS || panel == Panel.END) input.releaseAll()
        input.touch.cancel()
        open = panel
        hadKeyboard = false
        hiddenAtMs = null
        if (panel == Panel.KEYBOARD) {
            keyboardDueMs = if (immersive.presentsKeyboard) nowMs else nowMs + KEYBOARD_WAIT_MS
            keyboardMoved()
        }
    }

    private fun keyboardMoved() {
        if (window.keyboard > 0f) {
            hadKeyboard = true
            hiddenAtMs = null
        } else if (hadKeyboard && hiddenAtMs == null) {
            hiddenAtMs = nowMs
        }
    }

    private val keysBar: KeysBar
        get() = when {
            open != Panel.KEYBOARD -> KeysBar.HIDDEN
            window.hasKeyboardKeys -> KeysBar.ON_KEYBOARD
            window.keyboard > 0f -> KeysBar.ALONE
            hadKeyboard || nowMs < keyboardDueMs -> KeysBar.HIDDEN
            else -> KeysBar.ALONE
        }

    // ---------------------------------------------------------------- the modes

    private val turn = ScreenTurn()
    private val immersive = ImmersiveMode(settings.autoImmersive)
    private var mode = ScreenMode.PORTRAIT

    fun turnTo(orientation: Orientation, atMs: Long) = at(atMs) {
        if (isActive && !window.isShared) turn.choose(orientation)
    }

    /** How the user holds the phone, or null while that isn't clear. */
    fun phoneHeld(value: Orientation?, atMs: Long) = at(atMs) { turn.phoneHeld(value) }

    fun autoRotateChanged(value: Boolean, atMs: Long) = at(atMs) { turn.autoRotate(value) }

    fun enterImmersive(atMs: Long) = at(atMs) { if (isActive) beginImmersive() }

    /** The keyboards and mice connected to the phone now. */
    fun devicesChanged(devices: Collection<ConnectedDevice>, atMs: Long) = at(atMs) {
        val new = immersive.devices(devices)
        // A device can leave, or show another of its parts. Either way, its notice keeps the time that it has left.
        changeDeviceNotices { it.updated(immersive::current) }
        if (new.isEmpty()) return@at
        val joined = lastDevices?.takeIf { atMs - lastDevicesAtMs < JOIN_MS }
        val notice = Notice.Devices(joined?.devices.orEmpty() + new)
        if (joined == null) notices.add(notice) else notices.replace(joined, notice)
        lastDevices = notice
        lastDevicesAtMs = atMs
    }

    fun deviceRemoved(id: Int, atMs: Long) = at(atMs) { input.deviceRemoved(id) }

    /** The last notice about devices, as it is in the queue, for the next ones to join it. */
    private var lastDevices: Notice.Devices? = null
    private var lastDevicesAtMs = 0L

    private fun changeDeviceNotices(by: (Notice.Devices) -> Notice.Devices?) {
        notices.change { if (it is Notice.Devices) by(it) else it }
        lastDevices = lastDevices?.let(by)
    }

    private fun beginImmersive() {
        if (immersive.isOn) return
        immersive.enter()
        exitHint.show()
    }

    /** The image moves under the pointer, and the controls change places under the fingers. */
    private fun modeChanged() {
        if (open != Panel.END) show(null)
        input.releaseAll()
        if (mode == ScreenMode.IMMERSIVE) {
            changeDeviceNotices { null }
        } else {
            exitHint.hide()
        }
    }

    // ---------------------------------------------------------------- the notices

    private val notices = NoticeQueue(time, ::told, ::isTrue)
    private val exitHint = ExitHint(time)
    private var confirmation: Confirmation? = null
    private var confirmationEndsAtMs = 0L

    private fun isTrue(notice: Notice): Boolean = when (notice) {
        Notice.Overview -> video.isOverview
        Notice.SmallScreen -> video.isSmall
        Notice.ScreenGone -> video.showsAll
        Notice.PausedImage -> video.isPaused
        Notice.SlowConnection -> meter.quality == ConnectionQuality.SLOW && mode != ScreenMode.PORTRAIT
        Notice.CtrlAltDel, is Notice.Devices -> true
    }

    private fun told(notice: Notice) {
        if (notice is Notice.Devices) immersive.told(notice.devices)
    }

    private fun confirm(value: Confirmation, forMs: Long) {
        confirmation = value
        confirmationEndsAtMs = nowMs + forMs
    }

    // ---------------------------------------------------------------- fingers, keys and mice

    /** What the app shows over the video to be clicked. */
    private val controls = mutableMapOf<Any, Rect>()

    /** Something that the app shows over the video to be clicked got to a [place], or left the screen. */
    fun controlPlaced(control: Any, place: Rect?) {
        if (place == null) controls -= control else controls[control] = place
    }

    /** Everything that the user does to the computer goes through here. */
    fun <T> act(atMs: Long, action: SessionInput.() -> T): T = at(atMs) { input.action() }

    /** What the invisible text field has to show, and how many times it started over. */
    val imeText: String get() = input.imeText
    val imeGeneration: Int get() = input.imeGeneration

    fun toggleControlMode(atMs: Long) = at(atMs) {
        if (!isActive) return@at
        controlMode = if (controlMode == ControlMode.TRACKPAD) ControlMode.DIRECT else ControlMode.TRACKPAD
        input.touch.modeChanged()
        confirm(Confirmation.Mode(controlMode), MODE_MS)
    }

    private val speed = settings.cursorSpeed.factor
    override val cursorSpeed: Float get() = speed * video.screens.trackpadScale()

    override val target: InputTarget
        get() = when {
            // The question about the end stays without a connection too.
            open == Panel.SCREENS || open == Panel.END -> InputTarget.APP
            !isActive -> InputTarget.NOBODY
            else -> InputTarget.COMPUTER
        }

    override val canPoint: Boolean get() = isActive && video.isImageCurrent

    override fun isApp(x: Float, y: Float): Boolean =
        !layout.video.area.contains(x, y) || controls.values.any { it.contains(x, y) }

    override fun onImmersiveShortcut() {
        if (immersive.isOn) immersive.leave() else beginImmersive()
    }

    override fun onCtrlAltDel() = notices.answer(Notice.CtrlAltDel)

    override fun onDragStart() = port.onDragStart()

    override fun onPointed() {
        // Without room for both, what covers the image already tells that it is paused.
        if (!video.isPaused || toldPaused || isCrowded) return
        toldPaused = true
        notices.answer(Notice.PausedImage)
    }

    override fun onPinched() {
        val geometry = stage.geometry
        if (geometry.resizable) confirm(Confirmation.Zoom((geometry.zoom * 100).roundToInt()), ZOOM_MS)
    }

    // ---------------------------------------------------------------- time

    fun advance(atMs: Long) = at(atMs) { video.advance(atMs) }

    /** When [advance] has something to do, or null. */
    fun nextAtMs(): Long? = listOfNotNull(
        video.nextAtMs(),
        notices.nextAtMs(),
        exitHint.nextAtMs(),
        confirmationEndsAtMs.takeIf { confirmation != null },
        keyboardDueMs.takeIf { open == Panel.KEYBOARD && !hadKeyboard && nowMs < it },
        hiddenAtMs?.takeIf { isFocused }?.let { it + HIDDEN_MS },
        stage.arrowChangesAtMs(nowMs),
        (nowMs + EDGE_STEP_MS).takeIf { stage.movesAtEdge && target == InputTarget.COMPUTER && canPoint },
    ).minOrNull()

    private fun settle() {
        if (isFocused && hiddenAtMs?.let { nowMs - it >= HIDDEN_MS } == true) show(null)
        if (isActive && open == null && immersive.enterIfWanted()) exitHint.show()
        val next = when {
            immersive.isOn -> ScreenMode.IMMERSIVE
            window.orientation == Orientation.LANDSCAPE -> ScreenMode.LANDSCAPE
            else -> ScreenMode.PORTRAIT
        }
        if (next != mode) {
            mode = next
            modeChanged()
        }
        arrange()
        // News come more often than the time to move, so each of them moves the image by the time that went by.
        input.moveAtEdge(nowMs)
        exitHint.advance(nowMs, isFocused)
        val isSeen = isFocused && !video.isInBackground
        val isFree = isActive && isSeen && open != Panel.END && !exitHint.isVisible && !isRecovering
        notices.advance(nowMs, isFree, isCrowded)
        if (nowMs >= confirmationEndsAtMs) confirmation = null
    }

    private fun arrange() {
        val shown = video.shown
        val panel = open == Panel.SHORTCUTS
        val from = listOf(window, mode, keysBar, panel, shown?.frameW, shown?.frameH)
        if (from == arranged) return
        arranged = from
        val next = when (mode) {
            ScreenMode.PORTRAIT -> layouts.portrait(window, shown?.frameW ?: 0, shown?.frameH ?: 0, keysBar, panel)
            ScreenMode.LANDSCAPE -> layouts.landscape(window, keysBar, panel)
            ScreenMode.IMMERSIVE -> layouts.immersive(window)
        }
        if (next == layout) return
        layout = next
        // The places change under the fingers.
        input.touch.cancel()
        if (next.leftClick == null) input.touch.clickButtonsLeft()
        stage.place(next.video)
    }

    // ---------------------------------------------------------------- what the screen shows

    private val covered: StateNotice?
        get() = VideoSituation(
            reconnecting = !isActive,
            paused = video.isPaused,
            captureFailed = video.captureFailed,
            protectedScreen = video.protectedScreen,
            switching = video.screens.switching,
            firstFrame = video.shown == null,
        ).notice

    private val hasZoomButton: Boolean
        get() {
            val panelOverVideo = layout.shortcuts?.let { it.y < layout.video.area.bottom } == true
            return stage.geometry.zoom > 1f && !immersive.isOn && !panelOverVideo
        }

    /** Whether a notice at the bottom of the video would hide what covers the image, which is in the middle. */
    private val isCrowded: Boolean
        get() {
            // With a trackpad on the screen, the notices go to the top of it.
            if (covered == null || layout.pad != null) return false
            val area = layout.video.area
            val free = min(area.bottom, layout.shortcuts?.y ?: area.bottom) - area.y
            // What pushes the notice up counts twice, because the middle stays where it is.
            val fixed = BOTH_DP + if (hasZoomButton) 2 * ZOOM_BUTTON_DP else 0f
            return free < fixed * window.density + BOTH_LINES * window.labelLine
        }

    /** Whether the screen says that the video recovers. What covers the image comes first. */
    private val isRecovering: Boolean get() = video.isRecovering && covered == null && !exitHint.isVisible

    fun view(): SessionView {
        val onVideo = if (controlMode == ControlMode.DIRECT) stage.geometry.visible else layout.video.area
        return SessionView(
            mode = mode,
            layout = layout,
            orientation = if (immersive.isOn) Orientation.LANDSCAPE else turn.choice,
            isActive = isActive,
            canTurn = !window.isShared,
            open = open,
            controlMode = controlMode,
            screens = video.screens,
            isPaused = video.isPaused,
            covered = covered,
            canPoint = canPoint,
            isRecovering = isRecovering,
            notice = notices.shown,
            exitHint = exitHint.isVisible,
            hasKeyboard = immersive.hasKeyboard,
            confirmation = confirmation,
            quality = meter.quality,
            modifiers = input.modifierModes,
            hasZoomButton = hasZoomButton,
            reserved = layout.reserved(RESERVED_DP * window.density, onVideo),
        )
    }

    fun scene(): SessionScene {
        // The arrow of an image that isn't there yet would point at the wrong place of the old one. Of what covers the
        // image, only the pause leaves something to point at.
        val hasArrow = canPoint && (covered == null || covered == StateNotice.PAUSED)
        return SessionScene(stage.geometry, stage.arrow(nowMs)?.takeIf { hasArrow }, input.isDragging)
    }

    /** Whether Android's pointer hides at this place of the screen, where the arrow of the computer takes over. */
    fun hidesPointer(x: Float, y: Float): Boolean = input.hidesPointer(x, y)

    private companion object {
        /** How long a connection that goes back and forth waits to be called slow again. */
        const val SLOW_AGAIN_MS = 60_000L

        /** Devices connected within this time go in the same notice. */
        const val JOIN_MS = 2_000L

        const val MODE_MS = 1_500L
        const val ZOOM_MS = 1_000L

        /** More than Android takes to open its keyboard. */
        const val KEYBOARD_WAIT_MS = 500L

        /** Changing from one keyboard to another hides the first before it shows the second. */
        const val HIDDEN_MS = 300L

        /** The rhythm of a screen of 60 Hz. */
        const val EDGE_STEP_MS = 16L

        /** The height that Android gives to the app on each side. */
        const val RESERVED_DP = 200f

        /**
         * A video with this height has room for the message about a pause, in the middle, and for a notice in two lines
         * under it. The icons, the button and the spaces are always the same, and the lines grow with the letters.
         */
        const val BOTH_DP = 200f
        const val BOTH_LINES = 9

        /** With the space under it. */
        const val ZOOM_BUTTON_DP = 60f
    }
}
