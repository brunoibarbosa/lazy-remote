package dev.lazyremote.client

import kotlin.math.max
import kotlin.math.min

/** Distances from each side of the window. */
data class Edges(val left: Float = 0f, val top: Float = 0f, val right: Float = 0f, val bottom: Float = 0f) {
    fun atLeast(other: Edges) = Edges(
        max(left, other.left),
        max(top, other.top),
        max(right, other.right),
        max(bottom, other.bottom),
    )
}

/** The window of the app, in pixels, and what Android puts over it. */
data class SessionWindow(
    val width: Float = 0f,
    val height: Float = 0f,
    /** The bars of Android, while they show. */
    val bars: Edges = Edges(),
    /** The holes that the camera makes in the screen, and how far from each side they reach. */
    val cutouts: List<Rect> = emptyList(),
    val cutoutEdges: Edges = Edges(),
    /** How much the phone's keyboard hides from the bottom, or zero. */
    val keyboard: Float = 0f,
    /** Another app shares the screen, so this one can neither turn it nor hide the bars. */
    val isShared: Boolean = false,
    /** The height of a line of text under an icon, which depends on the size of letter that the user picked. */
    val labelLine: Float = 0f,
    /** How many pixels a dp has, which the user can change in Android's settings. */
    val density: Float = 1f,
) {
    val orientation: Orientation get() = if (width >= height) Orientation.LANDSCAPE else Orientation.PORTRAIT

    /**
     * Whether the phone's keyboard has keys on the screen. With another one connected to the phone, it can leave there
     * only a strip with buttons of its own, over the bar of Android.
     */
    val hasKeyboardKeys: Boolean get() = keyboard - bars.bottom > KEYBOARD_STRIP_DP * density

    fun without(edges: Edges): Rect = Rect(
        edges.left,
        edges.top,
        max(0f, width - edges.left - edges.right),
        max(0f, height - edges.top - edges.bottom),
    )

    private companion object {
        /** Between the heights seen on a phone that lies down: 48 dp for the strip and 248 dp for the keys. */
        const val KEYBOARD_STRIP_DP = 120
    }
}

/** Where the special keys are. */
enum class KeysBar {
    HIDDEN,

    /** By themselves: the phone's keyboard doesn't show its keys while there is another one connected to the phone. */
    ALONE,

    /** Right above the keys of the phone's keyboard. */
    ON_KEYBOARD,
}

/** The place of everything on the session's screen, in pixels of the window. What isn't there is null or empty. */
data class SessionLayout(
    val video: VideoPlace,
    val topBar: Rect? = null,
    val pad: Rect? = null,
    val strip: Rect? = null,
    val leftClick: Rect? = null,
    val rightClick: Rect? = null,
    /** The row of buttons at the bottom, from left to right. */
    val tools: List<Rect> = emptyList(),
    /** The buttons beside the video, from top to bottom: on the side of the camera and on the other one. */
    val cameraSide: List<Rect> = emptyList(),
    val otherSide: List<Rect> = emptyList(),
    /** Whether the buttons beside the video have room for their names. */
    val hasLabels: Boolean = true,
    val keys: Rect? = null,
    /** The most that the panel of shortcuts can take. Over the video, it stays at the bottom. */
    val shortcuts: Rect? = null,
) {
    /** Whether something that fingers slide on goes from one side of the screen to the other. */
    private val reachesSides: Boolean get() = topBar != null || (keys != null && cameraSide.isEmpty())

    /**
     * Where a slide that begins at the side of the screen should be the session's, and not the Back of Android. Android
     * gives a [limit] of height, so the trackpad comes first and [video], the part of it that answers to fingers, gets
     * what is left.
     */
    fun reserved(limit: Float, video: Rect): List<Rect> {
        if (!reachesSides) return emptyList()
        val onPad = pad?.let { topBar?.copy(y = it.y, h = it.h) }?.bottomPart(limit)
        return listOfNotNull(onPad, video.bottomPart(limit - (onPad?.h ?: 0f))).filter { it.h > 0f }
    }

    private fun Rect.bottomPart(height: Float): Rect {
        val part = min(h, height)
        return copy(y = bottom - part, h = part)
    }
}

/** Finds the place of everything for each shape of the window. The measures are the ones of the approved design. */
class SessionLayouts(private val density: Float) {
    private val Int.dp: Float get() = this * density

    /** What the phone's keyboard takes, if the user wants it: it can still be there for a moment after that. */
    private fun SessionWindow.keyboardEdges(keysBar: KeysBar): Edges =
        Edges(bottom = if (keysBar == KeysBar.HIDDEN) 0f else keyboard)

    // ---------------------------------------------------------------- portrait

    fun portrait(window: SessionWindow, frameW: Int, frameH: Int, keysBar: KeysBar, panel: Boolean): SessionLayout {
        val room = window.without(window.bars.atLeast(window.cutoutEdges).atLeast(window.keyboardEdges(keysBar)))

        var bottom = room.bottom
        fun rowOf(height: Float) = Rect(room.x, bottom - height, room.w, height).also { bottom = it.y }
        val keys = if (keysBar == KeysBar.HIDDEN) null else rowOf(KEYS_BAR.dp)
        // Without a bar of Android under them, the names would touch the side of the window.
        if (keys == null) bottom = min(bottom, window.height - GAP.dp)
        val tools = if (keysBar == KeysBar.ON_KEYBOARD) null else rowOf(ICON.dp + 2 * window.labelLine)

        val topBar = Rect(room.x, room.y, room.w, TOP_BAR.dp)
        val imageH = if (frameW > 0) room.w * frameH / frameW else 0f
        val videoH = min(max(imageH, room.w * 9 / 16), window.height * MAX_VIDEO_PART)
        // Between the video and the row under it go the trackpad and the buttons that click, or the panel.
        val padY = topBar.bottom + videoH + MARGIN.dp
        val middle = Rect(room.x + MARGIN.dp, padY, room.w - 2 * MARGIN.dp, bottom - GAP.dp - padY)
        val fits = middle.h >= MIN_PAD.dp
        val video = topBar.copy(y = topBar.bottom, h = if (fits) videoH else max(0f, bottom - topBar.bottom))
        val layout = SessionLayout(
            VideoPlace(video),
            topBar = topBar,
            tools = tools?.let(::columns).orEmpty(),
            keys = keys,
        )
        if (panel) return layout.copy(shortcuts = if (fits) middle else overlay(video, onRight = false))
        if (!fits) return layout

        val hasClicks = keysBar != KeysBar.ON_KEYBOARD && middle.h >= (MIN_PAD + GAP + CLICK).dp
        val pad = middle.copy(
            w = middle.w - (GAP + STRIP).dp,
            h = if (hasClicks) middle.h - (GAP + CLICK).dp else middle.h,
        )
        val click = middle.copy(y = middle.bottom - CLICK.dp, w = (middle.w - GAP.dp) / 2f, h = CLICK.dp)
        return layout.copy(
            pad = pad,
            strip = pad.copy(x = middle.right - STRIP.dp, w = STRIP.dp),
            leftClick = click.takeIf { hasClicks },
            rightClick = click.copy(x = middle.right - click.w).takeIf { hasClicks },
        )
    }

    private fun columns(row: Rect): List<Rect> {
        val width = (row.w - 2 * GAP.dp) / 4f
        return List(4) { row.copy(x = row.x + GAP.dp + it * width, w = width) }
    }

    // ---------------------------------------------------------------- landscape

    fun landscape(window: SessionWindow, keysBar: KeysBar, panel: Boolean): SessionLayout {
        val typing = keysBar == KeysBar.ON_KEYBOARD
        // The bar that Android may bring back with its keyboard doesn't change the size of the image.
        val under = when {
            !typing -> window.bars.atLeast(window.keyboardEdges(keysBar))
            window.isShared -> window.bars
            else -> Edges()
        }
        val room = window.without(under.atLeast(window.cutoutEdges.copy(left = 0f, right = 0f)))
        val labelled = (ICON + LABEL_GAP).dp + 2 * window.labelLine
        val hasLabels = room.h >= 2 * GAP.dp + max(4 * labelled, 3 * labelled + (STRIP_H + 2 * GAP).dp)
        val buttonH = if (hasLabels) labelled else MIN_BUTTON.dp

        val cameraOnRight = window.cutoutEdges.right > window.cutoutEdges.left
        val near = side(window, room, onRight = cameraOnRight, count = 4, buttonH)
        val far = side(window, room, onRight = !cameraOnRight, count = 3, buttonH)
        val left = if (cameraOnRight) far else near
        val between = room.copy(x = room.x + left.width, w = max(0f, room.w - near.width - far.width))
        if (typing) return typing(window, between)

        val keys = between.copy(y = between.bottom - KEYS_BAR.dp, h = KEYS_BAR.dp).takeIf { keysBar == KeysBar.ALONE }
        val video = between.copy(h = max(0f, between.h - (keys?.h ?: 0f)))
        val (first, second) = far.buttons
        val strip = Rect(
            first.middleX - STRIP.dp / 2f,
            first.bottom + GAP.dp,
            STRIP.dp,
            second.y - first.bottom - 2 * GAP.dp,
        )
        return SessionLayout(
            VideoPlace(video),
            strip = strip.takeIf { it.h >= MIN_STRIP_H.dp },
            cameraSide = near.buttons,
            otherSide = far.buttons,
            hasLabels = hasLabels,
            keys = keys,
            shortcuts = overlay(video, cameraOnRight).takeIf { panel },
        )
    }

    /** The sides leave the screen, and the image keeps the size and the middle that it has [between] them. */
    private fun typing(window: SessionWindow, between: Rect): SessionLayout {
        val room = window.without(window.bars.copy(bottom = max(window.keyboard, window.bars.bottom)))
        val keys = room.copy(y = room.bottom - KEYS_BAR.dp, h = KEYS_BAR.dp)
        val rows = room.copy(y = between.y, h = max(0f, keys.y - between.y))
        // The camera only takes its part of the screen from the image if it is in the same rows.
        val holes = window.cutouts.filter { it.bottom > rows.y && it.y < rows.bottom }
        val (onLeft, onRight) = holes.partition { it.middleX < window.width / 2f }
        val left = if (onLeft.isEmpty()) rows.x else max(rows.x, window.cutoutEdges.left)
        val right = if (onRight.isEmpty()) rows.right else min(rows.right, window.width - window.cutoutEdges.right)
        val area = rows.copy(x = left, w = max(0f, right - left))
        return SessionLayout(
            VideoPlace(area, fitW = between.w, fitH = between.h, middleX = between.middleX),
            keys = keys,
        )
    }

    private class Side(val width: Float, val buttons: List<Rect>)

    /**
     * The buttons on one side of the video, half of them at the top and half at the bottom. None goes under the camera:
     * if they don't fit above and below it, the side gets wider and they go beside it.
     */
    private fun side(window: SessionWindow, room: Rect, onRight: Boolean, count: Int, buttonH: Float): Side {
        val column = Rect(
            if (onRight) room.right - SIDE.dp else room.x,
            room.y + GAP.dp,
            SIDE.dp,
            room.h - 2 * GAP.dp,
        )
        val holes = window.cutouts.filter { it.x < column.right && it.right > column.x }
        val half = count / 2
        if (holes.isEmpty()) return Side(SIDE.dp, column.buttons(half, count - half, buttonH))

        val above = column.copy(h = max(0f, holes.minOf { it.y } - GAP.dp - column.y))
        val belowY = holes.maxOf { it.bottom } + GAP.dp
        val below = column.copy(y = belowY, h = max(0f, column.bottom - belowY))
        val fitAbove = (above.h / buttonH).toInt().coerceAtMost(count)
        val fitBelow = (below.h / buttonH).toInt().coerceAtMost(count)
        if (count == 4 && fitAbove + fitBelow >= count) {
            val buttons = when (val top = half.coerceIn(count - fitBelow, fitAbove)) {
                0 -> below.buttons(half, half, buttonH)
                count -> above.buttons(half, half, buttonH)
                else -> above.buttons(top, 0, buttonH) + below.buttons(0, count - top, buttonH)
            }
            return Side(SIDE.dp, buttons)
        }
        val depth = if (onRight) {
            max(0f, window.cutoutEdges.right - (window.width - room.right))
        } else {
            max(0f, window.cutoutEdges.left - room.x)
        }
        val beside = column.copy(x = if (onRight) column.x - depth else column.x + depth)
        return Side(SIDE.dp + depth, beside.buttons(half, count - half, buttonH))
    }

    /** So many buttons from the top down, and so many from the bottom up. */
    private fun Rect.buttons(top: Int, bottom: Int, height: Float): List<Rect> =
        List(top) { copy(y = y + it * height, h = height) } +
            List(bottom) { copy(y = this.bottom - (bottom - it) * height, h = height) }

    /** The panel over the video, next to the button that opens it. */
    private fun overlay(video: Rect, onRight: Boolean): Rect {
        val w = min(PANEL.dp, video.w - 2 * GAP.dp)
        val x = if (onRight) video.right - GAP.dp - w else video.x + GAP.dp
        return Rect(x, video.y + GAP.dp, w, max(0f, video.h - 2 * GAP.dp))
    }

    // ---------------------------------------------------------------- immersive

    /** Only the video, in the middle of the screen unless the camera would hide a part of it there. */
    fun immersive(window: SessionWindow): SessionLayout {
        val area = window.without(window.bars.atLeast(window.cutoutEdges))
        return SessionLayout(VideoPlace(area, middleX = window.width / 2f, middleY = window.height / 2f))
    }

    private companion object {
        const val GAP = 8
        const val MARGIN = 12

        const val TOP_BAR = 52
        const val MAX_VIDEO_PART = 0.45f
        const val MIN_PAD = 120
        const val CLICK = 52
        const val STRIP = 48
        const val KEYS_BAR = 56

        /** The icon of a button, with the highlight around it. The name goes under it. */
        const val ICON = 32
        const val LABEL_GAP = 4

        const val SIDE = 80
        const val MIN_BUTTON = 48
        const val STRIP_H = 136
        const val MIN_STRIP_H = 96
        const val PANEL = 608
    }
}
