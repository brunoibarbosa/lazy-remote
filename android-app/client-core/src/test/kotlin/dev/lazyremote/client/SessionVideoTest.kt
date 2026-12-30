package dev.lazyremote.client

import dev.lazyremote.protocol.Codec
import dev.lazyremote.protocol.KeyframeRequest
import dev.lazyremote.protocol.Message
import dev.lazyremote.protocol.MonitorInfo
import dev.lazyremote.protocol.MonitorList
import dev.lazyremote.protocol.MonitorSelect
import dev.lazyremote.protocol.StreamConfig
import dev.lazyremote.protocol.VideoFrame
import dev.lazyremote.protocol.VideoPause
import dev.lazyremote.protocol.VideoResume
import dev.lazyremote.protocol.VideoState
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

/** SPEC-003, and SPEC-009 "Falha de captura". */
class SessionVideoTest {
    private val sent = mutableListOf<Message>()
    private val video = SessionVideo { sent += it }

    private fun take(): List<Message> = sent.toList().also { sent.clear() }

    private fun config(id: Long, frameW: Int = 1920, frameH: Int = 1080, desktopW: Int = frameW, desktopH: Int = frameH) =
        StreamConfig(id, Codec.JPEG, frameW, frameH, desktopW, desktopH, 30)

    private fun frame(config: Long, us: Long, key: Boolean = true) = VideoFrame(config, us, key, ByteArray(0))

    /** A frame gets to the phone and to its screen. Returns whether the image became the current one with it. */
    private fun show(config: Long, us: Long): Boolean {
        val frame = frame(config, us)
        return video.frameReceived(frame) && video.frameShown(frame)
    }

    private fun state(state: Int) = video.stateChanged(VideoState(state))

    private fun monitor(index: Int, x: Int, w: Int = 1920, h: Int = 1080) =
        MonitorInfo(index, x, 0, w, h, 100, primary = index == 1)

    private fun monitors(source: Int, vararg monitors: MonitorInfo) =
        MonitorList(0, 0, monitors.maxOf { it.x + it.w }, monitors.maxOf { it.h }, source, monitors.toList())

    /** A session with an image on the screen. */
    private fun start() {
        video.connected(resumed = false)
        video.streamChanged(config(1))
        assertTrue(show(config = 1, us = 10))
        assertEquals(emptyList(), take())
    }

    /** SPEC-004 AC-26. */
    @Test
    fun `there is something to point at only with an image of the current stream`() {
        video.connected(resumed = false)
        video.streamChanged(config(1))
        assertFalse(video.isImageCurrent)
        assertNull(video.shown)
        assertTrue(show(config = 1, us = 10))
        assertTrue(video.isImageCurrent)

        val late = frame(config = 1, us = 20)
        video.frameReceived(late)
        video.streamChanged(config(2, 1280, 720))
        // The old image stays on the screen, and one more of the old stream changes nothing.
        assertFalse(video.frameShown(late))
        assertFalse(video.isImageCurrent)
        assertEquals(1, video.shown?.configId)
        assertTrue(show(config = 2, us = 30))
        assertEquals(2, video.shown?.configId)
    }

    /** SPEC-009 AC-23. */
    @Test
    fun `a frame from before the failure doesn't say that the capture is back`() {
        start()
        val late = frame(config = 1, us = 20)
        video.frameReceived(late)
        state(VideoState.CAPTURE_FAILED)
        assertFalse(video.isImageCurrent)
        assertFalse(video.frameShown(late))
        assertTrue(video.captureFailed)

        // The word of the host comes before the frame that proves it.
        state(VideoState.STREAMING)
        assertTrue(video.captureFailed)
        assertTrue(show(config = 1, us = 30))
        assertTrue(video.isImageCurrent)
        assertFalse(video.captureFailed)
    }

    /** SPEC-009, "Falha de captura": "mesmo que o vídeo seja pausado nesse tempo". */
    @Test
    fun `a pause during the failure doesn't bring the image back`() {
        start()
        state(VideoState.CAPTURE_FAILED)
        video.togglePause()
        state(VideoState.PAUSED)
        assertFalse(video.isImageCurrent)
        video.togglePause()
        assertEquals(listOf(VideoPause, VideoResume), take())
        assertFalse(video.isImageCurrent)
        assertTrue(video.captureFailed)
    }

    /** SPEC-009 AC-14: the host says it again when the video goes on. */
    @Test
    fun `a protected screen counts until the host says otherwise or the video stops`() {
        start()
        state(VideoState.PROTECTED_SCREEN)
        assertTrue(video.protectedScreen)
        state(VideoState.STREAMING)
        assertFalse(video.protectedScreen)

        state(VideoState.PROTECTED_SCREEN)
        video.togglePause()
        video.togglePause()
        assertFalse(video.protectedScreen)
        state(VideoState.PROTECTED_SCREEN)
        assertTrue(video.protectedScreen)
        // There is still an image to point at, which Windows ignores by itself.
        assertTrue(video.isImageCurrent)
    }

    /** SPEC-003 AC-9. */
    @Test
    fun `an error asks for a keyframe once, and only a late one shows`() {
        start()
        video.decodingFailed(1_000)
        video.decodingFailed(1_200)
        assertEquals(listOf(KeyframeRequest), take())
        assertFalse(video.frameReceived(frame(config = 1, us = 20, key = false)))

        assertEquals(2_000, video.nextAtMs())
        video.advance(1_999)
        assertFalse(video.isRecovering)
        video.advance(2_000)
        assertTrue(video.isRecovering)
        assertNull(video.nextAtMs())
        // The last image is still a good one.
        assertTrue(video.isImageCurrent)

        assertTrue(video.frameReceived(frame(config = 1, us = 30)))
        assertFalse(video.isRecovering)
        assertEquals(emptyList(), take())
    }

    /** SPEC-003 AC-9. */
    @Test
    fun `a keyframe in time shows nothing, and the next error asks again`() {
        start()
        video.decodingFailed(1_000)
        assertTrue(video.frameReceived(frame(config = 1, us = 20)))
        assertNull(video.nextAtMs())
        video.advance(5_000)
        assertFalse(video.isRecovering)
        video.decodingFailed(6_000)
        assertEquals(listOf(KeyframeRequest, KeyframeRequest), take())
    }

    @Test
    fun `nobody waits for the keyframe of a stream that is gone`() {
        start()
        video.decodingFailed(1_000)
        video.streamChanged(config(2))
        assertNull(video.nextAtMs())
        assertTrue(show(config = 2, us = 20))
        video.decodingFailed(2_000)
        video.disconnected()
        assertNull(video.nextAtMs())
    }

    /** SPEC-002 AC-11 and SPEC-003 AC-28. */
    @Test
    fun `the connection that comes back shows an image before the pause of the user`() {
        start()
        video.togglePause()
        video.disconnected()
        assertFalse(video.isImageCurrent)
        assertEquals(listOf<Message>(VideoPause), take())

        video.connected(resumed = true)
        assertEquals(listOf<Message>(KeyframeRequest), take())
        video.streamChanged(config(1))
        assertTrue(show(config = 1, us = 5))
        assertEquals(listOf<Message>(VideoPause), take())
        assertTrue(video.isPaused)
    }

    /** The clock of the computer starts over with it, so an old failure has nothing to say to a new connection. */
    @Test
    fun `a failure ends with the connection`() {
        start()
        state(VideoState.CAPTURE_FAILED)
        video.disconnected()
        assertFalse(video.captureFailed)
        video.connected(resumed = true)
        video.streamChanged(config(1))
        assertTrue(show(config = 1, us = 1))
    }

    /** SPEC-003, "Resolução e proporção". */
    @Test
    fun `whether the screens are too small to read`() {
        start()
        video.monitorsChanged(monitors(0, monitor(1, 0)))
        assertFalse(video.isOverview)
        assertFalse(video.isSmall)

        // Two screens side by side, reduced to one image.
        video.monitorsChanged(monitors(0, monitor(1, 0), monitor(2, 1920)))
        video.streamChanged(config(2, 1920, 540, 3840, 1080))
        show(config = 2, us = 20)
        assertTrue(video.isOverview)
        assertFalse(video.isSmall)

        // One of them, which is small, and one that is only standing.
        video.monitorsChanged(monitors(2, monitor(1, 0), monitor(2, 1920, 1024, 768)))
        video.streamChanged(config(3, 1024, 768))
        show(config = 3, us = 30)
        assertFalse(video.isOverview)
        assertTrue(video.isSmall)
        video.streamChanged(config(4, 606, 1080, 1080, 1920))
        show(config = 4, us = 40)
        assertFalse(video.isSmall)
    }

    /** SPEC-003 AC-24. */
    @Test
    fun `a screen that is unplugged is told once`() {
        start()
        video.monitorsChanged(monitors(0, monitor(1, 0), monitor(2, 1920)))
        video.select(2)
        assertEquals(listOf<Message>(MonitorSelect(2)), take())
        assertTrue(video.screens.switching)
        assertFalse(video.monitorsChanged(monitors(2, monitor(1, 0), monitor(2, 1920))))
        video.streamChanged(config(2))
        show(config = 2, us = 20)
        assertFalse(video.screens.switching)

        assertTrue(video.monitorsChanged(monitors(0, monitor(1, 0))))
        assertFalse(video.monitorsChanged(monitors(0, monitor(1, 0))))
    }

    /** SPEC-003, "Lista e seleção de monitores": the button of the screens doesn't come and go with the connection. */
    @Test
    fun `the connection that comes back shows all the screens, and the last list counts until the next`() {
        start()
        val both = monitors(2, monitor(1, 0), monitor(2, 1920))
        video.monitorsChanged(both)
        video.disconnected()
        video.connected(resumed = true)
        assertEquals(0, video.screens.source)
        assertTrue(video.screens.selectorVisible)
        // The host starts with all of them, so nothing was unplugged.
        assertFalse(video.monitorsChanged(both.copy(source = 0)))
    }

    /** SPEC-003, "Lista e seleção de monitores". */
    @Test
    fun `another screen waits for the video to go on`() {
        start()
        video.monitorsChanged(monitors(0, monitor(1, 0), monitor(2, 1920)))
        video.togglePause()
        take()
        video.select(2)
        assertEquals(emptyList(), take())
    }
}
