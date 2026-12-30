package dev.lazyremote.client

import kotlin.math.min

/**
 * The image of the computer on the phone's screen and the arrow over it: which part of the image shows, who moves it
 * and where the arrow is.
 *
 * While fingers move the cursor, the image goes after it. A mouse connected to the phone points at the image itself,
 * which would run under a pointer that stands still if it did the same: from the first movement of the mouse until a
 * finger moves the cursor again, what moves the image is the pointer next to a side of it.
 *
 * Every time comes from the same clock as the events of fingers and mice.
 */
class VideoStage {
    /** How many pixels a dp has. */
    var density = 1f

    var geometry = VideoGeometry(VideoPlace(Rect(0f, 0f, 0f, 0f)), 0, 0)
        private set

    /** Where the computer says that its cursor is, and whether it draws it. */
    private var cursor: FramePoint? = null
    private var cursorHidden = false

    private var fingerOnImage = false
    private var followLater = false

    /** Where the mouse left the cursor, or null if anything else moved it since. */
    private var mouse: FramePoint? = null
    private var mouseAtMs = 0L
    private var mouseLeads = false

    /** The pointer, while it stands where it can move the image. */
    private var pointer: ScreenPoint? = null
    private var edgeAtMs: Long? = null

    /** The video has another place on the screen. If the cursor was in sight, it stays so. */
    fun place(value: VideoPlace) {
        val inSight = cursor?.takeIf { !cursorHidden && geometry.toScreen(it) != null }
        geometry = geometry.movedTo(value)
        if (inSight != null) geometry = geometry.following(inSight)
    }

    /** The computer announced images of another size, or of another screen: they show whole. */
    fun stream(frameW: Int, frameH: Int, resizable: Boolean) {
        geometry = VideoGeometry(geometry.place, frameW, frameH, resizable)
        cursor = null
        cursorHidden = false
        followLater = false
        mouse = null
    }

    // ---------------------------------------------------------------- the view

    fun zoom(factor: Float, focus: FramePoint) = choose(geometry.zoomed(factor, focus))

    fun pan(dx: Float, dy: Float) = choose(geometry.panned(dx, dy))

    fun showWhole() = choose(geometry.atFullSize())

    /** What the user chose to see wins over the cursor. */
    private fun choose(next: VideoGeometry) {
        geometry = next
        followLater = false
    }

    /** Where a pinch away from the image enlarges it: around the cursor, or around the middle without it in sight. */
    fun pinchFocus(): FramePoint {
        val visible = geometry.visible
        return cursor?.takeIf { !cursorHidden && geometry.toScreen(it) != null }
            ?: geometry.nearest(visible.middleX, visible.middleY)
    }

    // ---------------------------------------------------------------- the cursor

    /** The computer said where its cursor is, in pixels of the frame. */
    fun cursorMoved(x: Int, y: Int, visible: Boolean, nowMs: Long) {
        // The tip of the arrow goes to the middle of the pixel.
        val at = FramePoint(x + 0.5f, y + 0.5f)
        cursor = at
        cursorHidden = !visible
        if (!isMouseArrow(nowMs) && mouse?.isNear(at) == false) mouse = null
        if (fingerOnImage) followLater = true else follow()
    }

    /** In Direct mode a finger points at the image, which must not move under it. When it leaves, the view goes on. */
    fun fingerOnImage(value: Boolean) {
        fingerOnImage = value
        if (value || !followLater) return
        followLater = false
        follow()
    }

    /** A finger moved the cursor, which is the one the image goes after from now on. */
    fun touchMovedCursor() {
        mouseLeads = false
        mouse = null
        pointer = null
    }

    private fun follow() {
        val at = cursor ?: return
        if (!cursorHidden && !mouseLeads) geometry = geometry.following(at)
    }

    // ---------------------------------------------------------------- the mouse

    /**
     * The pointer of the mouse is at this place of the screen, and the point of the image closest to it is where the
     * cursor belongs. Returns that point, or null if the mouse left the cursor on the same pixel already.
     */
    fun mouseMoved(x: Float, y: Float, nowMs: Long): FramePoint? {
        val before = mouse
        return mouseAt(x, y, nowMs).takeIf { before == null || !it.isSamePixel(before) }
    }

    /** The same for something that has to happen there, wherever the cursor is. */
    fun mouseAt(x: Float, y: Float, nowMs: Long): FramePoint {
        pointer = ScreenPoint(x, y)
        mouseLeads = true
        return geometry.nearest(x, y).also {
            mouse = it
            mouseAtMs = nowMs
        }
    }

    /** The pointer is over something else, or a finger took the place of the mouse until it moves again. */
    fun mouseLeft() {
        pointer = null
    }

    /** Whether the pointer stands next to a side of the video with more image beyond it. */
    val movesAtEdge: Boolean get() = edgeX() != 0 || edgeY() != 0

    /** Moves the image while [movesAtEdge]. Returns where the cursor has to go now, or null if it stays. */
    fun moveAtEdge(nowMs: Long): FramePoint? {
        val at = pointer
        if (at == null || !movesAtEdge) {
            edgeAtMs = null
            return null
        }
        val elapsedMs = nowMs - (edgeAtMs ?: nowMs)
        edgeAtMs = nowMs
        // After a moment without drawing anything, the image goes on from where the user last saw it.
        val step = EDGE_DP_PER_SECOND * density / 1_000f * min(elapsedMs, MAX_STEP_MS) / geometry.scale
        geometry = geometry.panned(edgeX() * step, edgeY() * step)
        return mouseMoved(at.x, at.y, nowMs)
    }

    private fun edgeX(): Int {
        val x = pointer?.x ?: return 0
        return side(x, geometry.area.x, geometry.area.right, geometry.moreLeft, geometry.moreRight)
    }

    private fun edgeY(): Int {
        val y = pointer?.y ?: return 0
        return side(y, geometry.area.y, geometry.area.bottom, geometry.moreAbove, geometry.moreBelow)
    }

    private fun side(at: Float, from: Float, to: Float, moreBefore: Boolean, moreAfter: Boolean): Int = when {
        moreBefore && at < from + EDGE_DP * density -> -1
        moreAfter && at >= to - EDGE_DP * density -> 1
        else -> 0
    }

    // ---------------------------------------------------------------- the arrow

    /**
     * Where the arrow is, or null when there is none. It goes with the mouse without waiting for the computer; once the
     * mouse stops, what the computer says counts, because something else can have moved the cursor.
     */
    fun arrow(nowMs: Long): ScreenPoint? {
        if (cursorHidden) return null
        return (mouse?.takeIf { isMouseArrow(nowMs) } ?: cursor)?.let(geometry::toScreen)
    }

    /** When [arrow] changes with no news from anyone, or null. */
    fun arrowChangesAtMs(nowMs: Long): Long? = (mouseAtMs + MOUSE_ARROW_MS).takeIf { isMouseArrow(nowMs) }

    private fun isMouseArrow(nowMs: Long): Boolean = mouse != null && nowMs - mouseAtMs < MOUSE_ARROW_MS

    private fun FramePoint.isSamePixel(other: FramePoint): Boolean =
        x.toInt() == other.x.toInt() && y.toInt() == other.y.toInt()

    /** The frame can have fewer pixels than the computer's screen, and the cursor comes back a pixel away. */
    private fun FramePoint.isNear(other: FramePoint): Boolean =
        x.toInt() - other.x.toInt() in -1..1 && y.toInt() - other.y.toInt() in -1..1

    private companion object {
        /** How close to a side of the video the pointer moves the image, and how fast. */
        const val EDGE_DP = 16f
        const val EDGE_DP_PER_SECOND = 300f
        const val MAX_STEP_MS = 100L

        /** How long after its last movement the mouse still tells where the arrow is. */
        const val MOUSE_ARROW_MS = 250L
    }
}
