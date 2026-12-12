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
        assertTrue(reducer.onRendered())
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
        assertTrue(reducer.onRendered())
        assertTrue(reducer.hasFrame)
        assertFalse(reducer.onRendered())
    }

    @Test
    fun `erro de decodificacao mantem o quadro e volta a exigir quadro-chave`() {
        val reducer = VideoStreamReducer()
        reducer.onStreamConfig(1)
        reducer.onFrame(1, keyframe = true)
        reducer.onRendered()

        reducer.onDecodeError()
        assertTrue(reducer.hasFrame, "o último quadro exibido continua na tela")
        assertEquals(VideoFrameDecision.WAIT_KEYFRAME, reducer.onFrame(1, keyframe = false))
        assertEquals(VideoFrameDecision.DELIVER, reducer.onFrame(1, keyframe = true))
        assertFalse(reducer.onRendered(), "a tela já mostrava um quadro")
    }

    @Test
    fun `reset esquece configuracao e quadro`() {
        val reducer = VideoStreamReducer()
        reducer.onStreamConfig(5)
        reducer.onFrame(5, keyframe = true)
        reducer.onRendered()

        reducer.reset()
        assertNull(reducer.currentConfigId)
        assertFalse(reducer.hasFrame)
        assertEquals(VideoFrameDecision.IGNORE, reducer.onFrame(5, keyframe = true))
        assertFalse(reducer.onRendered(), "sem configuração não há quadro a exibir")
    }
}
