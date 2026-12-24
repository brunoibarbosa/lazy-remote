package dev.lazyremote.client

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VideoStreamReducerTest {

    @Test
    fun `sem StreamConfig nenhum quadro e entregue`() {
        val reducer = VideoStreamReducer()
        assertNull(reducer.currentConfigId)
        assertEquals(VideoFrameDecision.IGNORE, reducer.onFrame(1, keyframe = true))
        assertFalse(reducer.hasFrame)
    }

    @Test
    fun `primeiro quadro da configuracao precisa ser quadro-chave`() {
        val reducer = VideoStreamReducer()
        reducer.onStreamConfig(7)

        assertEquals(VideoFrameDecision.WAIT_KEYFRAME, reducer.onFrame(7, keyframe = false))
        assertEquals(VideoFrameDecision.DELIVER, reducer.onFrame(7, keyframe = true))
        assertEquals(VideoFrameDecision.DELIVER, reducer.onFrame(7, keyframe = false))
        assertEquals(VideoFrameDecision.DELIVER, reducer.onFrame(7, keyframe = true))
    }

    @Test
    fun `todo quadro JPEG e quadro-chave e pode ser entregue`() {
        val reducer = VideoStreamReducer()
        reducer.onStreamConfig(1)
        repeat(3) {
            assertEquals(VideoFrameDecision.DELIVER, reducer.onFrame(1, keyframe = true))
        }
    }

    @Test
    fun `quadro de configuracao antiga e ignorado`() {
        val reducer = VideoStreamReducer()
        reducer.onStreamConfig(2)
        assertEquals(VideoFrameDecision.DELIVER, reducer.onFrame(2, keyframe = true))
        assertEquals(VideoFrameDecision.IGNORE, reducer.onFrame(1, keyframe = true))
        assertEquals(VideoFrameDecision.IGNORE, reducer.onFrame(3, keyframe = true))
    }

    @Test
    fun `nova configuracao exige novo quadro-chave e esconde o quadro anterior`() {
        val reducer = VideoStreamReducer()
        reducer.onStreamConfig(1)
        reducer.onFrame(1, keyframe = true)
        assertTrue(reducer.onRendered(1))
        assertTrue(reducer.hasFrame)

        reducer.onStreamConfig(2)
        assertFalse(reducer.hasFrame)
        assertEquals(VideoFrameDecision.WAIT_KEYFRAME, reducer.onFrame(2, keyframe = false))
        assertEquals(VideoFrameDecision.DELIVER, reducer.onFrame(2, keyframe = true))
    }

    @Test
    fun `onRendered so avisa na primeira exibicao`() {
        val reducer = VideoStreamReducer()
        reducer.onStreamConfig(1)
        reducer.onFrame(1, keyframe = true)

        assertFalse(reducer.hasFrame)
        assertTrue(reducer.onRendered(1))
        assertTrue(reducer.hasFrame)
        assertFalse(reducer.onRendered(1))
    }

    /** SPEC-004 AC-26: the decoder can still be drawing the old image when the new configuration arrives. */
    @Test
    fun `late frame of the old configuration does not count as the new image`() {
        val reducer = VideoStreamReducer()
        reducer.onStreamConfig(1)
        reducer.onFrame(1, keyframe = true)
        reducer.onStreamConfig(2)
        assertFalse(reducer.onRendered(1))
        assertFalse(reducer.hasFrame)
        assertTrue(reducer.onRendered(2))
    }

    /** SPEC-003 AC-9. */
    @Test
    fun `erro de decodificacao mantem o quadro e volta a exigir quadro-chave`() {
        val reducer = VideoStreamReducer()
        reducer.onStreamConfig(1)
        reducer.onFrame(1, keyframe = true)
        reducer.onRendered(1)

        reducer.onDecodeError()
        assertTrue(reducer.hasFrame, "o último quadro exibido continua na tela")
        assertEquals(VideoFrameDecision.WAIT_KEYFRAME, reducer.onFrame(1, keyframe = false))
        assertEquals(VideoFrameDecision.DELIVER, reducer.onFrame(1, keyframe = true))
        assertFalse(reducer.onRendered(1), "a tela já mostrava um quadro")
    }

    /** SPEC-003, "Erros": the notice is only for a keyframe that takes long. */
    @Test
    fun `recovery notice shows while the keyframe is late and leaves when it arrives`() {
        val reducer = VideoStreamReducer()
        reducer.onStreamConfig(1)
        reducer.onFrame(1, keyframe = true)
        reducer.onRendered(1)
        reducer.onKeyframeLate()
        assertFalse(reducer.recovering, "nothing failed")

        reducer.onDecodeError()
        assertFalse(reducer.recovering, "the keyframe still has time to arrive")
        reducer.onKeyframeLate()
        assertTrue(reducer.recovering)
        reducer.onFrame(1, keyframe = false)
        reducer.onFrame(2, keyframe = true)
        assertTrue(reducer.recovering, "neither of these frames is the one awaited")
        reducer.onFrame(1, keyframe = true)
        assertFalse(reducer.recovering)

        reducer.onKeyframeLate()
        assertFalse(reducer.recovering, "the keyframe arrived in time")
    }

    /** SPEC-003, "Erros". */
    @Test
    fun `new stream or a lost connection ends the recovery`() {
        for (end in listOf<VideoStreamReducer.() -> Unit>({ onStreamConfig(2) }, { reset() })) {
            val reducer = VideoStreamReducer()
            reducer.onStreamConfig(1)
            reducer.onFrame(1, keyframe = true)
            reducer.onDecodeError()
            reducer.onKeyframeLate()
            assertTrue(reducer.recovering)
            reducer.end()
            assertFalse(reducer.recovering)
            reducer.onKeyframeLate()
            assertFalse(reducer.recovering)
        }
    }

    @Test
    fun `reset esquece configuracao e quadro`() {
        val reducer = VideoStreamReducer()
        reducer.onStreamConfig(5)
        reducer.onFrame(5, keyframe = true)
        reducer.onRendered(5)

        reducer.reset()
        assertNull(reducer.currentConfigId)
        assertFalse(reducer.hasFrame)
        assertEquals(VideoFrameDecision.IGNORE, reducer.onFrame(5, keyframe = true))
        assertFalse(reducer.onRendered(5), "sem configuração não há quadro a exibir")
    }
}
