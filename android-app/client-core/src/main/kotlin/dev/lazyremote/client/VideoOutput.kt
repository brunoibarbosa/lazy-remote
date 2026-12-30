package dev.lazyremote.client

import dev.lazyremote.protocol.Codec
import dev.lazyremote.protocol.StreamConfig
import dev.lazyremote.protocol.VideoFrame
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** What happened to an image given to a [VideoSink]. */
enum class Shown {
    /** It is on the screen. */
    YES,

    /** Nothing to show yet: the decoder needs more data. */
    NOT_YET,

    /** It could not be decoded. */
    FAILED,

    /** The surface did not accept the drawing. */
    REFUSED,
}

/** Decodes the video and draws it on the surface. Every call comes from the video thread. */
interface VideoSink {
    /** Gets ready for the frames of [config]. The surface exists until [close]. */
    fun open(config: StreamConfig)

    /** Decodes a new frame and shows it as [drawing] says, or on the whole surface while nothing says how. */
    fun show(frame: VideoFrame, drawing: Drawing?): Shown

    /** Shows once more an image that was already on the screen. */
    fun showAgain(frame: VideoFrame, drawing: Drawing?): Shown

    /** Lets go of the surface, which is not touched again before the next [open]. */
    fun close()
}

/**
 * Decides when and what the video thread draws.
 *
 * Android takes the surface away as soon as `surfaceDestroyed` returns. A drawing still in progress at that moment
 * never gives its canvas back, and from then on the same view refuses every other one: the video stays black. So
 * everything that touches the surface runs on a single thread, and [surfaceDestroyed] waits for it.
 *
 * Only the newest frame is drawn: one that arrives during a drawing replaces the one that was waiting.
 */
class VideoOutput(
    private val sink: VideoSink,
    private val listener: Listener,
    private val clock: Clock = Clock { System.nanoTime() / 1_000_000 },
    private val thread: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { task ->
        Thread(task, "lazy-remote-video")
    },
) {
    /** Every call comes from the video thread. */
    interface Listener {
        /** There is no image to start from, and the host may take long to send one by itself. */
        fun onKeyframeNeeded()

        /** A new frame is on the screen. */
        fun onShown(frame: VideoFrame)

        fun onFailed()

        /** The surface keeps refusing the drawings: only a new view brings the video back. */
        fun onRefused()
    }

    /** How the image is shown: its place on the screen and the size of the surface. */
    private data class View(val geometry: VideoGeometry?, val width: Int, val height: Int)

    private val waiting = AtomicReference<VideoFrame?>(null)

    @Volatile
    private var view = View(null, 0, 0)

    /** Known outside the video thread, so that the work already in line gives up at once. */
    @Volatile
    private var surface = false

    // Only on the video thread.
    private var config: StreamConfig? = null
    private var open = false
    private var last: VideoFrame? = null
    private var lastView: View? = null
    private var refusedSince: Long? = null
    private var reported = false

    fun surfaceCreated() {
        surface = true
        run {
            // A stream announced at the same moment may have opened it already.
            if (!open && !reopen()) return@run
            if (next()?.keyframe != true && last == null) listener.onKeyframeNeeded()
            drain()
        }
    }

    fun surfaceChanged(width: Int, height: Int) = show(view.copy(width = width, height = height))

    /** Returns when nothing touches the surface any more. */
    fun surfaceDestroyed() {
        surface = false
        settle(::closeSink)
    }

    /** The host announced a new stream. Frames of another one are not drawn. */
    fun stream(value: StreamConfig) = run {
        if (value == config) return@run
        config = value
        last = null
        if (!reopen()) return@run
        // The host starts every stream with a keyframe, but a newer frame may have taken its place here.
        if (next()?.keyframe == false) listener.onKeyframeNeeded()
        drain()
    }

    fun frame(value: VideoFrame) {
        waiting.set(value)
        run(::drain)
    }

    /** Where the image is from now on. */
    fun geometry(value: VideoGeometry) = show(view.copy(geometry = value))

    fun release() {
        surfaceDestroyed()
        thread.shutdown()
    }

    private fun show(value: View) {
        if (value == view) return
        view = value
        // The next frame brings the new view. With the video paused or cut there is no next frame, and the cursor and
        // the touches would point at an image that is somewhere else.
        later(REDRAW_DELAY_MS, ::redraw)
    }

    /** The geometry of a new stream may arrive after its first frame. */
    private fun View.drawing(): Drawing? {
        val stream = config ?: return null
        return geometry?.withFrame(stream.frameW, stream.frameH)?.drawing()
    }

    /** The newest frame of the current stream that was not drawn yet. */
    private fun next(): VideoFrame? = waiting.get()?.takeIf { it.configId == config?.configId }

    private fun reopen(): Boolean {
        val stream = config ?: return false
        if (!surface) return false
        closeSink()
        sink.open(stream)
        open = true
        // With the video paused no frame comes: the last image has to go back to the new surface.
        redraw()
        return true
    }

    private fun closeSink() {
        if (open) sink.close()
        open = false
        lastView = null
        refusedSince = null
        reported = false
    }

    private fun drain() {
        while (open && surface) {
            val frame = next() ?: return
            if (!waiting.compareAndSet(frame, null)) continue
            val view = view
            val shown = sink.show(frame, view.drawing())
            if (shown == Shown.REFUSED) return refused(frame)
            refusedSince = null
            if (shown == Shown.FAILED) listener.onFailed()
            if (shown == Shown.YES) {
                // A frame of H.264 alone does not make an image.
                last = frame.takeIf { config?.codec == Codec.JPEG }
                lastView = view
                listener.onShown(frame)
            }
        }
    }

    private fun redraw() {
        val image = last ?: return
        val view = view
        if (!open || !surface || view == lastView || next() != null) return
        when (sink.showAgain(image, view.drawing())) {
            Shown.YES -> lastView = view
            Shown.REFUSED -> refused(image)
            else -> Unit
        }
    }

    /** Keeps [frame] to try again, unless a newer one has arrived. */
    private fun refused(frame: VideoFrame) {
        waiting.compareAndSet(null, frame)
        val now = clock.monotonicMs()
        val since = refusedSince ?: now.also { refusedSince = it }
        if (now - since >= REFUSED_LIMIT_MS && !reported) {
            reported = true
            listener.onRefused()
        }
        later(RETRY_MS, ::drain)
    }

    // After `release` the thread takes no more work, and there is nothing left to do.

    private fun run(work: () -> Unit) {
        runCatching { thread.execute(work) }
    }

    private fun later(delayMs: Long, work: () -> Unit) {
        runCatching { thread.schedule(work, delayMs, TimeUnit.MILLISECONDS) }
    }

    private fun settle(work: () -> Unit) {
        runCatching { thread.submit(work).get(SURFACE_WAIT_MS, TimeUnit.MILLISECONDS) }
    }

    companion object {
        /** More than one frame at 30 fps, so that a running video never draws the same image twice. */
        const val REDRAW_DELAY_MS = 50L

        /** Longest time the interface waits for a drawing. A stuck decoder must not freeze the app. */
        const val SURFACE_WAIT_MS = 500L

        const val RETRY_MS = 50L
        const val REFUSED_LIMIT_MS = 1_000L
    }
}
