package dev.lazyremote.client

import dev.lazyremote.protocol.MouseButton

/**
 * A session for the tests of the input, where a dp is a pixel. The video takes 960×540 pixels
 * after 80 pixels of controls, at half the size of the frame.
 */
internal class InputBench(
    place: VideoPlace = VideoPlace(Rect(80f, 0f, 960f, 540f)),
    frameW: Int = 1920,
    frameH: Int = 1080,
) : InputHost {
    val port = FakePort()
    val stage = VideoStage().apply {
        place(place)
        stream(frameW, frameH, resizable = true)
    }

    override var target = InputTarget.COMPUTER
    override var canPoint = true
    override var controlMode = ControlMode.TRACKPAD
    override var cursorSpeed = 1f

    /** What the app shows over the video to be clicked. */
    val controls = mutableListOf<Rect>()
    var immersiveShortcuts = 0
    var refusedDeletes = 0
    var dragStarts = 0
    var points = 0
    var pinches = 0

    val input = SessionInput(stage, port, this).apply { stream(CONFIG, frameW, frameH) }
    val touch = input.touch

    override fun isApp(x: Float, y: Float) = !stage.geometry.area.contains(x, y) || controls.any { it.contains(x, y) }

    override fun onImmersiveShortcut() {
        immersiveShortcuts++
    }

    override fun onCtrlAltDel() {
        refusedDeletes++
    }

    override fun onDragStart() {
        dragStarts++
    }

    override fun onPointed() {
        points++
    }

    override fun onPinched() {
        pinches++
    }

    /** What the computer received since the last time. Movements in a row become the last one, as in [InputOutbox]. */
    fun take(): List<ClientInput> = port.take().fold(emptyList()) { sent, next ->
        if (next is ClientInput.MoveTo && sent.lastOrNull() is ClientInput.MoveTo) sent.dropLast(1) + next else sent + next
    }

    // ---------------------------------------------------------------- a mouse

    var now = 0L

    fun hover(x: Float, y: Float) = mouse(MouseEvent.Kind.HOVER, x, y)

    fun mouse(
        kind: MouseEvent.Kind,
        x: Float,
        y: Float,
        buttons: Set<MouseButton> = emptySet(),
        button: MouseButton? = null,
        fingers: Int = 1,
        scrolls: Boolean = false,
        device: Int = MOUSE,
    ): Boolean = input.onMouse(
        MouseEvent(kind, device, now, x, y, buttons, button, fingers = fingers, scrolls = scrolls),
    )

    fun wheel(x: Float, y: Float, vertical: Float = 0f, horizontal: Float = 0f): Boolean = input.onMouse(
        MouseEvent(MouseEvent.Kind.WHEEL, MOUSE, now, x, y, wheelX = horizontal, wheelY = vertical),
    )

    /** The events of Android when a button goes down with no other down. Returns whether each one ended in the video. */
    fun press(button: MouseButton, x: Float, y: Float): List<Boolean> = listOf(
        mouse(MouseEvent.Kind.HOVER_EXIT, x, y),
        mouse(MouseEvent.Kind.DOWN, x, y, setOf(button)),
        mouse(MouseEvent.Kind.PRESS, x, y, setOf(button), button),
    )

    /** The same when that button goes up. */
    fun release(button: MouseButton, x: Float, y: Float): List<Boolean> = listOf(
        mouse(MouseEvent.Kind.RELEASE, x, y, emptySet(), button),
        mouse(MouseEvent.Kind.UP, x, y),
        mouse(MouseEvent.Kind.HOVER, x, y),
    )

    companion object {
        const val CONFIG = 7L
        const val MOUSE = 20
    }
}

internal fun down(button: MouseButton) = ClientInput.Button(button, true)
internal fun up(button: MouseButton) = ClientInput.Button(button, false)
internal fun moveTo(x: Int, y: Int) = ClientInput.MoveTo(InputBench.CONFIG, x, y)
