package dev.lazyremote.client

/** Something that the session tells the user for a moment. */
sealed interface Notice {
    /** With all the screens in one image, some of them got too small to read. */
    data object Overview : Notice

    /** The screen on show is small by itself. */
    data object SmallScreen : Notice

    /** The screen on show was unplugged, and all of them show in its place. */
    data object ScreenGone : Notice

    /** `Ctrl`+`Alt`+`Del` was refused. */
    data object CtrlAltDel : Notice

    /** A finger points at a paused image, and the computer may show something else by now. */
    data object PausedImage : Notice

    data object SlowConnection : Notice

    /** What was connected to the phone, with a button that opens the immersive mode. */
    data class Devices(val devices: Set<ConnectedDevice>) : Notice {
        val keyboard: Boolean get() = devices.any { it.keyboard }
        val mouse: Boolean get() = devices.any { it.mouse }

        /** The same devices as they are [now], without the ones that are gone, or null if none is left. */
        fun updated(now: (ConnectedDevice) -> ConnectedDevice?): Devices? =
            devices.mapNotNullTo(mutableSetOf(), now).takeIf { it.isNotEmpty() }?.let(::Devices)
    }
}

/** How long something stays on the screen. Android's accessibility settings can ask for more than the usual time. */
fun interface NoticeTime {
    fun of(usualMs: Long, hasButton: Boolean): Long
}

/**
 * The notices that come and go by themselves, one at a time and in the order in which they came. One that answers the
 * user goes ahead of the others, and the one it interrupts comes back after it with its whole time.
 */
class NoticeQueue(
    private val time: NoticeTime,
    /** The time of a notice went by, and it won't come back by itself. */
    private val onTold: (Notice) -> Unit = {},
    /** Whether a notice still tells the truth when its turn comes. */
    private val isTrue: (Notice) -> Boolean,
) {
    private val waiting = ArrayDeque<Notice>()

    /** The one on the screen. */
    var shown: Notice? = null
        private set
    private var endsAtMs = 0L

    /** Its turn comes after the others. */
    fun add(notice: Notice) {
        if (notice != shown && notice !in waiting) waiting += notice
    }

    /** It answers something that the user has just done. The same notice again starts its time over. */
    fun answer(notice: Notice) {
        waiting -= notice
        if (shown == notice) shown = null else interrupt()
        waiting.addFirst(notice)
    }

    /** What some of the notices say changed. Returning null takes a notice away, wherever it is. */
    fun change(by: (Notice) -> Notice?) {
        shown = shown?.let(by)
        val changed = waiting.mapNotNull(by)
        waiting.clear()
        waiting += changed
    }

    /** Takes [notice] off, or puts [next] in its place, whether it is on the screen or waits. */
    fun replace(notice: Notice, next: Notice) {
        val place = waiting.indexOf(notice)
        when {
            shown == notice -> {
                shown = null
                waiting.addFirst(next)
            }
            place >= 0 -> waiting[place] = next
            else -> add(next)
        }
    }

    /**
     * [free] is false while something else has the place of the notices, or the user can't attend to them. A notice in a
     * [crowded] place would hide something else, so only the answer to a key shows there.
     */
    fun advance(nowMs: Long, free: Boolean, crowded: Boolean = false) {
        if (nowMs >= endsAtMs) {
            shown?.let(onTold)
            shown = null
        }
        fun mayShow(notice: Notice) = free && (!crowded || notice == Notice.CtrlAltDel)
        if (shown?.let(::mayShow) == false) interrupt()
        while (shown == null) {
            val next = waiting.firstOrNull()?.takeIf(::mayShow) ?: return
            waiting.removeFirst()
            if (!isTrue(next)) continue
            shown = next
            val hasButton = next is Notice.Devices
            endsAtMs = nowMs + time.of(if (hasButton) BUTTON_MS else TEXT_MS, hasButton)
        }
    }

    /** When [advance] has something to do, or null. */
    fun nextAtMs(): Long? = endsAtMs.takeIf { shown != null }

    private fun interrupt() {
        shown?.let(waiting::addFirst)
        shown = null
    }

    private companion object {
        const val TEXT_MS = 5_000L
        const val BUTTON_MS = 10_000L
    }
}

/**
 * Tells how to leave the immersive mode. Android can put a notice of its own over it the first time, so its time only
 * passes while the app has the attention of the user. Nothing interrupts it.
 */
class ExitHint(time: NoticeTime) {
    private val wholeMs = time.of(USUAL_MS, hasButton = false)
    private var leftMs = 0L
    private var countingSinceMs: Long? = null

    val isVisible: Boolean get() = leftMs > 0

    fun show() {
        leftMs = wholeMs
        countingSinceMs = null
    }

    fun hide() {
        leftMs = 0
        countingSinceMs = null
    }

    fun advance(nowMs: Long, focused: Boolean) {
        countingSinceMs?.let { leftMs = (leftMs - (nowMs - it)).coerceAtLeast(0) }
        countingSinceMs = nowMs.takeIf { focused && isVisible }
    }

    fun nextAtMs(): Long? = countingSinceMs?.let { it + leftMs }

    private companion object {
        const val USUAL_MS = 4_000L
    }
}

/** What covers the video while something keeps it from being current. */
enum class StateNotice { RECONNECTING, PAUSED, CAPTURE_FAILED, PROTECTED, SWITCHING, FIRST_FRAME }

/** What is wrong with the video, or was asked of it. */
data class VideoSituation(
    val reconnecting: Boolean = false,
    val paused: Boolean = false,
    val captureFailed: Boolean = false,
    val protectedScreen: Boolean = false,
    val switching: Boolean = false,
    val firstFrame: Boolean = false,
) {
    /** Only one notice shows. The one about the pause comes before the failures, because only it can end the pause. */
    val notice: StateNotice?
        get() = when {
            reconnecting -> StateNotice.RECONNECTING
            paused -> StateNotice.PAUSED
            captureFailed -> StateNotice.CAPTURE_FAILED
            protectedScreen -> StateNotice.PROTECTED
            switching -> StateNotice.SWITCHING
            firstFrame -> StateNotice.FIRST_FRAME
            else -> null
        }
}
