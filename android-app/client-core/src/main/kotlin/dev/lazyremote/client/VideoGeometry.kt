package dev.lazyremote.client

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** A point on the phone's screen, in pixels. */
data class ScreenPoint(val x: Float, val y: Float)

/** A point of the frame, in its own pixels. */
data class FramePoint(val x: Float, val y: Float)

/** A rectangle in pixels. The right and bottom edges are outside it. */
data class Rect(val x: Float, val y: Float, val w: Float, val h: Float) {
    val right: Float get() = x + w
    val bottom: Float get() = y + h
    val middleX: Float get() = x + w / 2f
    val middleY: Float get() = y + h / 2f

    fun contains(px: Float, py: Float): Boolean = px >= x && px < right && py >= y && py < bottom

    /** The part that both have. */
    fun common(other: Rect): Rect {
        val left = max(x, other.x)
        val top = max(y, other.y)
        return Rect(left, top, max(0f, min(right, other.right) - left), max(0f, min(bottom, other.bottom) - top))
    }
}

/** The room that the session's screen has for the video. */
data class VideoPlace(
    val area: Rect,
    /** The image at 100% is the largest that fits here. It may not fit in the area: the phone's keyboard hides a part. */
    val fitW: Float = area.w,
    val fitH: Float = area.h,
    /** Where the middle of the image goes on an axis where it is smaller than the area. */
    val middleX: Float = area.middleX,
    val middleY: Float = area.middleY,
) {
    /** The largest part of the area with the middle of the image in its own: the place of what goes over the image. */
    val centred: Rect
        get() {
            val halfW = max(0f, min(middleX - area.x, area.right - middleX))
            val halfH = max(0f, min(middleY - area.y, area.bottom - middleY))
            return Rect(middleX - halfW, middleY - halfH, 2 * halfW, 2 * halfH)
        }
}

/** What to draw: whole pixels of the frame, and where they go on a surface that covers the area of the video. */
data class Drawing(val left: Int, val top: Int, val right: Int, val bottom: Int, val target: Rect)

/**
 * Where the image of the computer is on the phone's screen. Whoever draws it, the arrow and the touches all ask here, so
 * they never disagree.
 *
 * On an axis where the image is larger than the area, the area is always full, and the view is what shows
 * ([viewX], [viewY]). On the other one the image stays in the middle.
 */
data class VideoGeometry(
    val place: VideoPlace,
    val frameW: Int,
    val frameH: Int,
    /** An image that can't be resized is always whole, inside the area. */
    val resizable: Boolean = true,
    val zoom: Float = 1f,
    /** The point of the frame wanted in the middle of the area, as long as nothing beyond the frame shows. */
    val centreX: Float = frameW / 2f,
    val centreY: Float = frameH / 2f,
) {
    val area: Rect get() = place.area

    /** Without a frame or without room there is no image anywhere. */
    val isEmpty: Boolean = frameW <= 0 || frameH <= 0 || place.area.w <= 0f || place.area.h <= 0f

    /** Pixels of the screen for each pixel of the frame. */
    val scale: Float = when {
        isEmpty -> 1f
        resizable -> min(place.fitW / frameW, place.fitH / frameH) * zoom
        else -> min(place.area.w / frameW, place.area.h / frameH)
    }

    /** The whole frame on the screen, the hidden parts too. */
    val image: Rect = if (isEmpty) {
        Rect(area.x, area.y, 0f, 0f)
    } else {
        Rect(
            start(area.x, area.w, place.middleX, frameW * scale, centreX * scale),
            start(area.y, area.h, place.middleY, frameH * scale, centreY * scale),
            frameW * scale,
            frameH * scale,
        )
    }

    /** The part of the image that shows. */
    val visible: Rect = image.common(area)

    /** The point of the frame in the middle of the area. */
    val viewX: Float get() = (area.middleX - image.x) / scale
    val viewY: Float get() = (area.middleY - image.y) / scale

    /** Whether some part of the image is hidden. */
    val isCut: Boolean get() = image.w > area.w + TOLERANCE_PX || image.h > area.h + TOLERANCE_PX

    /** Whether there is more image beyond each side of the area. */
    val moreLeft: Boolean get() = image.x < area.x - TOLERANCE_PX
    val moreRight: Boolean get() = image.right > area.right + TOLERANCE_PX
    val moreAbove: Boolean get() = image.y < area.y - TOLERANCE_PX
    val moreBelow: Boolean get() = image.bottom > area.bottom + TOLERANCE_PX

    /** The point of the frame under a point of the screen, or null when no image shows there. */
    fun toFrame(x: Float, y: Float): FramePoint? = if (visible.contains(x, y)) nearest(x, y) else null

    /** The point of the visible image closest to a point of the screen. */
    fun nearest(x: Float, y: Float): FramePoint {
        if (isEmpty) return FramePoint(0f, 0f)
        return FramePoint(
            along(x.coerceIn(visible.x, visible.right - EDGE), image.x, frameW),
            along(y.coerceIn(visible.y, visible.bottom - EDGE), image.y, frameH),
        )
    }

    /** Where a point of the frame shows, or null while it is hidden. */
    fun toScreen(point: FramePoint): ScreenPoint? {
        val at = ScreenPoint(image.x + point.x * scale, image.y + point.y * scale)
        val shows = at.x >= visible.x && at.x <= visible.right && at.y >= visible.y && at.y <= visible.bottom
        return at.takeIf { shows && !isEmpty }
    }

    /** Enlarges or reduces the image. [focus] stays in its place on the screen, as far as the edges allow. */
    fun zoomed(factor: Float, focus: FramePoint): VideoGeometry {
        if (!resizable || isEmpty || !(factor > 0f)) return this
        val next = (zoom * factor).coerceIn(1f, MAX_ZOOM)
        val part = zoom / next
        return copy(
            zoom = next,
            centreX = focus.x + (viewX - focus.x) * part,
            centreY = focus.y + (viewY - focus.y) * part,
        ).settled()
    }

    fun atFullSize(): VideoGeometry = copy(zoom = 1f).settled()

    /** Moves the view by pixels of the frame. */
    fun panned(dx: Float, dy: Float): VideoGeometry = copy(centreX = viewX + dx, centreY = viewY + dy).settled()

    /** Moves the view just enough for [point] to leave the 10% next to each edge of it. */
    fun following(point: FramePoint): VideoGeometry {
        if (!isCut) return this
        val reachX = area.w / scale * (0.5f - FOLLOW_MARGIN)
        val reachY = area.h / scale * (0.5f - FOLLOW_MARGIN)
        val nextX = viewX.coerceIn(point.x - reachX, point.x + reachX)
        val nextY = viewY.coerceIn(point.y - reachY, point.y + reachY)
        return if (nextX == viewX && nextY == viewY) this else copy(centreX = nextX, centreY = nextY).settled()
    }

    /** The same view in another place: the phone turned, or the keyboard opened. */
    fun movedTo(next: VideoPlace): VideoGeometry = if (next == place) this else copy(place = next).settled()

    /** The same place for the frames of another stream, which show whole. */
    fun withFrame(w: Int, h: Int): VideoGeometry =
        if (w == frameW && h == frameH) this else VideoGeometry(place, w, h, resizable)

    /** What goes on the surface that covers the area, or null while there is nothing to show. */
    fun drawing(): Drawing? {
        if (isEmpty) return null
        val left = floor((visible.x - image.x) / scale).toInt().coerceIn(0, frameW - 1)
        val top = floor((visible.y - image.y) / scale).toInt().coerceIn(0, frameH - 1)
        val right = ceil((visible.right - image.x) / scale).toInt().coerceIn(left + 1, frameW)
        val bottom = ceil((visible.bottom - image.y) / scale).toInt().coerceIn(top + 1, frameH)
        return Drawing(
            left,
            top,
            right,
            bottom,
            Rect(
                image.x - area.x + left * scale,
                image.y - area.y + top * scale,
                (right - left) * scale,
                (bottom - top) * scale,
            ),
        )
    }

    /** Keeps the view that really shows, so that the next change starts from it. */
    private fun settled(): VideoGeometry = if (isEmpty) this else copy(centreX = viewX, centreY = viewY)

    private fun along(at: Float, from: Float, pixels: Int): Float = ((at - from) / scale).coerceIn(0f, pixels - EDGE)

    private fun start(from: Float, room: Float, middle: Float, size: Float, centre: Float): Float =
        if (size <= room) {
            (middle - size / 2f).coerceIn(from, from + room - size)
        } else {
            (from + room / 2f - centre).coerceIn(from + room - size, from)
        }

    companion object {
        const val MAX_ZOOM = 4f

        /** Part of the view next to each edge where the cursor pulls it along. */
        private const val FOLLOW_MARGIN = 0.1f

        /** Less than this is rounding, not image. */
        private const val TOLERANCE_PX = 0.5f

        /** The right and bottom edges are outside a rectangle: this is as close as a point gets to them. */
        private const val EDGE = 0.01f
    }
}
