package dev.lazyremote.client

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val FRAME_W = 1920
private const val FRAME_H = 1080
private val phone = videoViewport(1080f, 2000f, FRAME_W, FRAME_H)

/** Pinça como transformação local do vídeo, nos dois modos de controle (SPEC-004 AC-4 a AC-6). */
class ViewTransformTest {

    private fun frameOf(camera: Camera, screen: ScreenPoint): FramePoint =
        assertNotNull(touchToFrame(screen.x, screen.y, phone, camera, FRAME_W, FRAME_H))

    /** SPEC-003 AC-21. */
    @Test
    fun `pinca mantem o pixel sob o ponto focal e nao passa de 4x`() {
        var camera = Camera()
        val focus = ScreenPoint(800f, 1100f)
        val anchor = frameOf(camera, focus)
        for (factor in listOf(1.5f, 1.5f, 1.5f, 1.5f, 1.5f)) {
            camera = zoomCamera(camera, factor, anchor.x, anchor.y, FRAME_W, FRAME_H)
        }
        assertEquals(Camera.MAX_ZOOM, camera.zoom, 0.001f)
        val still = frameOf(camera, focus)
        assertEquals(anchor.x, still.x, 1f)
        assertEquals(anchor.y, still.y, 1f)
    }

    @Test
    fun `pinca para fora de 1x volta a 100 por cento centralizado`() {
        val zoomed = zoomCamera(Camera(), 3f, 1500f, 900f, FRAME_W, FRAME_H)
        val back = zoomCamera(zoomed, 0.1f, 1500f, 900f, FRAME_W, FRAME_H)
        assertEquals(Camera(), back)
    }

    /** SPEC-003 AC-22. */
    @Test
    fun `toque depois da pinca converte com zoom e deslocamento correntes`() {
        // SPEC-004, "Conversão de coordenadas", com zoom 2,5x: o centro do vídeo na tela cai no centro
        // do recorte visível.
        val camera = zoomCamera(Camera(), 2.5f, 960f, 540f, FRAME_W, FRAME_H)
        val center = frameOf(camera, ScreenPoint(phone.x + phone.w / 2f, phone.y + phone.h / 2f))
        assertEquals(960f, center.x, 0.5f)
        assertEquals(540f, center.y, 0.5f)
        // O canto superior esquerdo do vídeo mostra o início do recorte visível.
        val corner = frameOf(camera, ScreenPoint(phone.x + 0.5f, phone.y + 0.5f))
        assertEquals(camera.panX, corner.x, 1f)
        assertEquals(camera.panY, corner.y, 1f)
        // Ida e volta: o pixel do quadro desenhado em um ponto da tela é o pixel convertido.
        val target = FramePoint(1200f, 700f)
        val onScreen = assertNotNull(frameToScreen(camera, phone, FRAME_W, FRAME_H, target.x, target.y))
        val back = frameOf(camera, onScreen)
        assertEquals(target.x, back.x, 0.5f)
        assertEquals(target.y, back.y, 0.5f)
    }

    @Test
    fun `no trackpad com zoom a visualizacao acompanha o cursor sem expor area vazia`() {
        // SPEC-004 AC-6, SPEC-003 AC-21: cursor se movendo para a direita com 2x.
        var camera = zoomCamera(Camera(), 2f, 480f, 270f, FRAME_W, FRAME_H)
        for (x in 400..1900 step 50) {
            camera = followCursor(camera, x.toFloat(), 270f, true, FRAME_W, FRAME_H)
            val screen = frameToScreen(camera, phone, FRAME_W, FRAME_H, x.toFloat(), 270f)
            assertNotNull(screen, "cursor em $x ficou fora da área visível")
            assertTrue(camera.panX in 0f..(FRAME_W - FRAME_W / camera.zoom))
        }
        assertEquals(FRAME_W - FRAME_W / 2f, camera.panX, 0.5f)
    }

    /** SPEC-004 AC-6: the margin is 10% of the visible part, at each of its edges. */
    @Test
    fun `view moves only when the cursor enters the margin`() {
        // It shows 960 x 540 pixels of the frame, from (480, 270) on: the margins are 96 and 54 pixels wide.
        val camera = Camera(2f, 480f, 270f)
        fun after(x: Float, y: Float) = followCursor(camera, x, y, true, FRAME_W, FRAME_H)
        for ((x, y) in listOf(577f to 540f, 1343f to 540f, 960f to 325f, 960f to 755f)) {
            assertEquals(camera, after(x, y), "$x, $y")
        }
        assertEquals(479f, after(575f, 540f).panX, 0.01f)
        assertEquals(481f, after(1345f, 540f).panX, 0.01f)
        assertEquals(269f, after(960f, 323f).panY, 0.01f)
        assertEquals(271f, after(960f, 757f).panY, 0.01f)
    }

    /** SPEC-003 AC-23. */
    @Test
    fun `girar o celular preserva o zoom e nunca expõe area vazia`() {
        // SPEC-004, "Casos-limite" (rotação): a câmera vive em pixels do quadro; outro contêiner só
        // muda o retângulo do vídeo.
        val camera = zoomCamera(Camera(), 2f, 1800f, 1000f, FRAME_W, FRAME_H)
        val landscape = videoViewport(2000f, 1080f, FRAME_W, FRAME_H)
        assertEquals(camera, clampCamera(camera, FRAME_W, FRAME_H))
        assertEquals(2f, camera.zoom, 0.001f)
        val corner = assertNotNull(
            touchToFrame(landscape.x + landscape.w - 0.5f, landscape.y + landscape.h - 0.5f, landscape, camera, FRAME_W, FRAME_H),
        )
        // O canto inferior direito do vídeo mostra o fim do recorte visível, dentro do quadro.
        assertEquals(camera.panX + FRAME_W / camera.zoom, corner.x, 1.5f)
        assertEquals(camera.panY + FRAME_H / camera.zoom, corner.y, 1.5f)
        assertTrue(corner.x <= FRAME_W - 1f && corner.y <= FRAME_H - 1f)
    }

    @Test
    fun `toque nas barras do contorno e ignorado com zoom`() {
        val camera = zoomCamera(Camera(), 2f, 960f, 540f, FRAME_W, FRAME_H)
        assertNull(touchToFrame(5f, 5f, phone, camera, FRAME_W, FRAME_H))
    }

    /** SPEC-004 AC-17. */
    @Test
    fun `quadro de monitor com origem negativa usa so pixels do quadro`() {
        // A câmera não conhece o desktop virtual: o quadro 1920x540 do composto converte igual.
        val composite = videoViewport(1080f, 2000f, 1920, 540)
        val camera = zoomCamera(Camera(), 2f, 960f, 270f, 1920, 540)
        val point = assertNotNull(
            touchToFrame(composite.x + composite.w / 2f, composite.y + composite.h / 2f, composite, camera, 1920, 540),
        )
        assertEquals(960f, point.x, 0.5f)
        assertEquals(270f, point.y, 0.5f)
    }
}
