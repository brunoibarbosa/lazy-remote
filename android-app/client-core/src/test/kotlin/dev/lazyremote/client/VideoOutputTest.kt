package dev.lazyremote.client

import dev.lazyremote.protocol.Codec
import dev.lazyremote.protocol.StreamConfig
import dev.lazyremote.protocol.VideoFrame
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test

/** SPEC-003 AC-30: the video comes back by itself when the app does, and nothing is drawn without a surface. */
class VideoOutputTest {
    private val events = CopyOnWriteArrayList<String>()
    private var now = 0L
    private var answer = Shown.YES
    private var hold: CountDownLatch? = null
    private val began = CountDownLatch(1)

    private val sink = object : VideoSink {
        override fun open(config: StreamConfig) {
            events += "open ${config.configId}"
        }

        override fun show(frame: VideoFrame, drawing: Drawing?): Shown {
            events += "show ${frame.name}"
            began.countDown()
            hold?.await(5, TimeUnit.SECONDS)
            events += "end ${frame.name} $answer"
            return answer
        }

        override fun showAgain(frame: VideoFrame, drawing: Drawing?): Shown {
            events += "again ${frame.name} at ${drawing?.left}"
            return answer
        }

        override fun close() {
            events += "close"
        }
    }

    private val listener = object : VideoOutput.Listener {
        override fun onKeyframeNeeded() {
            events += "keyframe?"
        }

        override fun onShown(frame: VideoFrame) = Unit

        override fun onFailed() {
            events += "failed"
        }

        override fun onRefused() {
            events += "refused"
        }
    }

    private val videoThread: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor()
    private val output = VideoOutput(sink, listener, { now }, videoThread)

    @AfterEach
    fun stop() {
        hold?.countDown()
        output.release()
    }

    private val VideoFrame.name get() = "$configId/$captureUs"
    private fun config(id: Long, codec: Codec = Codec.JPEG) = StreamConfig(id, codec, 100, 50, 100, 50, 30)
    private fun image(id: Long, at: Long, keyframe: Boolean = true) = VideoFrame(id, at, keyframe, byteArrayOf(1))
    private fun done() = videoThread.submit {}.get(5, TimeUnit.SECONDS)

    /** The image at 200%, from the given column of the frame. */
    private fun enlarged(from: Int) = VideoGeometry(
        VideoPlace(Rect(0f, 0f, 100f, 50f)),
        100,
        50,
        zoom = 2f,
        centreX = from + 25f,
        centreY = 12.5f,
    )

    private fun shown() = events.filter { it.startsWith("end") || it.startsWith("again") }

    @Test
    fun `the surface is only given back after the drawing in progress ends`() {
        hold = CountDownLatch(1)
        output.surfaceCreated()
        output.stream(config(1))
        output.frame(image(1, 10))
        assertTrue(began.await(5, TimeUnit.SECONDS))

        val givenBack = CountDownLatch(1)
        thread {
            output.surfaceDestroyed()
            events += "given back"
            givenBack.countDown()
        }
        assertFalse(givenBack.await(100, TimeUnit.MILLISECONDS))
        hold?.countDown()

        assertTrue(givenBack.await(5, TimeUnit.SECONDS))
        assertEquals(listOf("open 1", "show 1/10", "end 1/10 YES", "close", "given back"), events)
    }

    @Test
    fun `leaving the screen for good also waits for the drawing in progress`() {
        hold = CountDownLatch(1)
        output.surfaceCreated()
        output.stream(config(1))
        output.frame(image(1, 10))
        assertTrue(began.await(5, TimeUnit.SECONDS))

        val left = CountDownLatch(1)
        thread {
            output.release()
            events += "left"
            left.countDown()
        }
        assertFalse(left.await(100, TimeUnit.MILLISECONDS))
        hold?.countDown()

        assertTrue(left.await(5, TimeUnit.SECONDS))
        assertEquals(listOf("open 1", "show 1/10", "end 1/10 YES", "close", "left"), events)
    }

    @Test
    fun `the frames in line give up as soon as the surface goes`() {
        hold = CountDownLatch(1)
        output.surfaceCreated()
        output.stream(config(1))
        output.frame(image(1, 10))
        assertTrue(began.await(5, TimeUnit.SECONDS))
        output.frame(image(1, 20))

        val gone = thread { output.surfaceDestroyed() }
        // Only the drawing in progress still holds the surface, and the interface is waiting for it.
        while (gone.state != Thread.State.TIMED_WAITING) Thread.sleep(1)
        hold?.countDown()
        gone.join(5_000)

        assertEquals(listOf("end 1/10 YES"), shown())
    }

    @Test
    fun `a drawing that never ends does not hold the interface for ever`() {
        hold = CountDownLatch(1)
        output.surfaceCreated()
        output.stream(config(1))
        output.frame(image(1, 10))
        assertTrue(began.await(5, TimeUnit.SECONDS))

        val start = System.nanoTime()
        output.surfaceDestroyed()
        val waited = (System.nanoTime() - start) / 1_000_000

        assertTrue(waited in 400..3_000, "waited $waited ms")
    }

    @Test
    fun `nothing is drawn without a surface, and the last frame is drawn when it comes`() {
        output.stream(config(1))
        output.frame(image(1, 10))
        output.frame(image(1, 20))
        done()
        assertEquals(emptyList(), events.toList())

        output.surfaceCreated()
        done()
        assertEquals(listOf("open 1", "show 1/20", "end 1/20 YES"), events)
    }

    @Test
    fun `a surface that goes and comes back at once is drawn again, with the video paused too`() {
        output.surfaceCreated()
        output.stream(config(1))
        output.frame(image(1, 10))
        done()

        output.surfaceDestroyed()
        output.surfaceCreated()
        done()
        assertEquals(listOf("open 1", "show 1/10", "end 1/10 YES", "close", "open 1", "again 1/10 at null"), events)

        output.frame(image(1, 20))
        done()
        assertEquals("end 1/20 YES", events.last())
    }

    @Test
    fun `a frame that waits for the surface is preferred to the last image`() {
        output.surfaceCreated()
        output.stream(config(1))
        output.frame(image(1, 10))
        done()
        output.surfaceDestroyed()
        output.frame(image(1, 20))

        output.surfaceCreated()
        done()

        assertEquals(listOf("end 1/10 YES", "end 1/20 YES"), shown())
    }

    /** SPEC-003 AC-8. */
    @Test
    fun `only the newest of the frames that wait is drawn`() {
        hold = CountDownLatch(1)
        output.surfaceCreated()
        output.stream(config(1))
        output.frame(image(1, 10))
        assertTrue(began.await(5, TimeUnit.SECONDS))
        (2L..5L).forEach { output.frame(image(1, it * 10)) }
        hold?.countDown()
        done()

        assertEquals(listOf("end 1/10 YES", "end 1/50 YES"), shown())
    }

    @Test
    fun `a frame is only drawn with the stream it belongs to`() {
        output.surfaceCreated()
        output.stream(config(1))
        output.frame(image(2, 10))
        done()
        assertEquals(emptyList(), shown())

        output.stream(config(2))
        done()
        assertEquals(listOf("end 2/10 YES"), shown())
    }

    @Test
    fun `the image of another stream does not come back with the surface`() {
        output.surfaceCreated()
        output.stream(config(1))
        output.frame(image(1, 10))
        output.stream(config(2))
        done()
        output.surfaceDestroyed()
        output.surfaceCreated()
        done()

        assertEquals(listOf("end 1/10 YES"), shown())
    }

    @Test
    fun `a still image follows the zoom, and is drawn once for each view`() {
        output.surfaceCreated()
        output.stream(config(1))
        output.frame(image(1, 10))
        done()

        output.geometry(enlarged(from = 5))
        output.geometry(enlarged(from = 7))
        Thread.sleep(3 * VideoOutput.REDRAW_DELAY_MS)
        done()

        assertEquals(listOf("end 1/10 YES", "again 1/10 at 7"), shown())
    }

    @Test
    fun `the first frame of another size shows whole until its own geometry comes`() {
        val drawings = CopyOnWriteArrayList<Drawing?>()
        val recorder = object : VideoSink by sink {
            override fun show(frame: VideoFrame, drawing: Drawing?): Shown {
                drawings += drawing
                return Shown.YES
            }
        }
        val other = VideoOutput(recorder, listener, { now }, videoThread)
        other.geometry(enlarged(from = 5))
        other.surfaceCreated()
        other.stream(config(1))
        other.frame(image(1, 10))
        done()
        other.stream(StreamConfig(2, Codec.JPEG, 50, 50, 50, 50, 30))
        other.frame(image(2, 20))
        done()

        val before = Drawing(5, 0, 55, 25, Rect(0f, 0f, 100f, 50f))
        val whole = Drawing(0, 0, 50, 50, Rect(25f, 0f, 50f, 50f))
        assertEquals(listOf<Drawing?>(before, whole), drawings.toList())
    }

    @Test
    fun `a still image is drawn again when the surface changes size`() {
        output.surfaceCreated()
        output.surfaceChanged(100, 50)
        output.stream(config(1))
        output.frame(image(1, 10))
        output.surfaceChanged(100, 50)
        done()
        Thread.sleep(3 * VideoOutput.REDRAW_DELAY_MS)
        done()
        assertEquals(listOf("end 1/10 YES"), shown())

        output.surfaceChanged(100, 30)
        Thread.sleep(3 * VideoOutput.REDRAW_DELAY_MS)
        done()
        assertEquals(listOf("end 1/10 YES", "again 1/10 at null"), shown())
    }

    @Test
    fun `an H264 frame is not drawn again by itself, so a keyframe is asked for`() {
        output.surfaceCreated()
        output.stream(config(1, Codec.H264))
        output.frame(image(1, 10))
        done()
        assertFalse("keyframe?" in events)

        output.surfaceDestroyed()
        output.surfaceCreated()
        done()

        assertEquals(listOf("end 1/10 YES"), shown())
        assertEquals(1, events.count { it == "keyframe?" })
    }

    @Test
    fun `a stream whose keyframe was lost asks for another`() {
        output.surfaceCreated()
        output.frame(image(1, 10))
        output.frame(image(1, 20, keyframe = false))
        output.stream(config(1, Codec.H264))
        done()

        assertEquals(listOf("open 1", "keyframe?"), events.take(2))
    }

    @Test
    fun `a surface that comes before the first frame asks for it, and an image at hand is enough`() {
        output.stream(config(1))
        output.surfaceCreated()
        done()
        assertEquals(listOf("open 1", "keyframe?"), events.toList())

        output.frame(image(1, 10))
        output.surfaceDestroyed()
        output.surfaceCreated()
        done()
        assertEquals(1, events.count { it == "keyframe?" })
    }

    @Test
    fun `a frame that cannot be decoded is reported, and the next one is drawn`() {
        answer = Shown.FAILED
        output.surfaceCreated()
        output.stream(config(1))
        output.frame(image(1, 10))
        done()
        answer = Shown.YES
        output.frame(image(1, 20))
        done()

        assertEquals(listOf("open 1", "show 1/10", "end 1/10 FAILED", "failed", "show 1/20", "end 1/20 YES"), events)
    }

    @Test
    fun `a refused drawing is tried again without being an error`() {
        answer = Shown.REFUSED
        output.surfaceCreated()
        output.stream(config(1))
        output.frame(image(1, 10))
        done()
        answer = Shown.YES
        Thread.sleep(3 * VideoOutput.RETRY_MS)
        done()

        assertEquals("end 1/10 YES", events.last())
        assertFalse("failed" in events)
        assertFalse("refused" in events)
    }

    @Test
    fun `a surface that refuses everything for one second asks for a new view, once`() {
        answer = Shown.REFUSED
        output.surfaceCreated()
        output.stream(config(1))
        repeat(12) {
            output.frame(image(1, it * 100L))
            done()
            now += 100
        }

        assertEquals(1, events.count { it == "refused" })
        assertFalse("failed" in events)
    }
}
