package dev.lazyremote.client

import kotlin.math.roundToInt
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private const val FRAME_W = 1920
private const val FRAME_H = 1080
private val viewport = videoViewport(1080f, 2000f, FRAME_W, FRAME_H)

/**
 * Superfície do vídeo projetada no contêiner (SPEC-004, "Conversão de coordenadas"):
 * com zoom o quadro inteiro é maior que a área visível e é a área visível que recorta.
 * Nenhum teste aqui depende do Compose.
 */
class SurfaceLayoutTest {

    @Test
    fun `sem zoom a superficie e exatamente o viewport`() {
        val layout = surfaceLayout(viewport, Camera(), FRAME_W, FRAME_H)
        assertEquals(viewport.x.roundToInt(), layout.left)
        assertEquals(viewport.y.roundToInt(), layout.top)
        assertEquals(viewport.w.roundToInt(), layout.width)
        assertEquals(viewport.h.roundToInt(), layout.height)
    }

    @Test
    fun `zoom amplia a superficie alem do contêiner em vez de recorta la ao tamanho do pai`() {
        // Regressão do defeito "tremendo e arrastado para a esquerda": `Modifier.size`
        // coagia a superfície ao tamanho do contêiner, então o zoom não ampliava.
        val camera = zoomCamera(Camera(), 2f, 960f, 540f, FRAME_W, FRAME_H)
        val layout = surfaceLayout(viewport, camera, FRAME_W, FRAME_H)
        assertEquals((viewport.w * 2f).roundToInt(), layout.width)
        assertEquals((viewport.h * 2f).roundToInt(), layout.height)
        assertTrue(layout.width > viewport.w, "a superfície precisa poder crescer com o zoom")
        assertTrue(layout.height > viewport.h, "a superfície precisa poder crescer com o zoom")
    }

    @Test
    fun `o ponto focal fica parado na tela durante a pinca`() {
        val focus = ScreenPoint(700f, 1200f)
        var camera = Camera()
        val anchor = assertNotNull(touchToFrame(focus.x, focus.y, viewport, camera, FRAME_W, FRAME_H))
        for (factor in listOf(1.2f, 1.3f, 0.9f, 1.1f, 1.4f)) {
            camera = zoomCamera(camera, factor, anchor.x, anchor.y, FRAME_W, FRAME_H)
            val layout = surfaceLayout(viewport, camera, FRAME_W, FRAME_H)
            val scale = layout.width.toFloat() / FRAME_W
            assertEquals(focus.x, layout.left + anchor.x * scale, 1.5f, "x do foco saiu do lugar")
            assertEquals(focus.y, layout.top + anchor.y * scale, 1.5f, "y do foco saiu do lugar")
        }
    }

    @Test
    fun `deslocamento limitado encosta a borda do quadro na borda do viewport`() {
        val camera = clampCamera(Camera(2f, 1e9f, 1e9f), FRAME_W, FRAME_H)
        val layout = surfaceLayout(viewport, camera, FRAME_W, FRAME_H)
        // No limite o quadro começa fora da área visível e a borda oposta encosta no viewport.
        assertTrue(layout.left < viewport.x)
        assertTrue(layout.top < viewport.y)
        assertEquals(
            (viewport.x + viewport.w).roundToInt(),
            layout.left + layout.width,
            "a borda direita do quadro precisa coincidir com a do viewport",
        )
        assertEquals(
            (viewport.y + viewport.h).roundToInt(),
            layout.top + layout.height,
            "a borda inferior do quadro precisa coincidir com a do viewport",
        )
    }

    @Test
    fun `pan nao passa dos limites do quadro`() {
        assertEquals(0f, panCamera(Camera(2f, 10f, 10f), -500f, -500f, FRAME_W, FRAME_H).panX)
        val far = panCamera(Camera(2f, 0f, 0f), 1e9f, 1e9f, FRAME_W, FRAME_H)
        assertEquals(FRAME_W / 2f, far.panX)
        assertEquals(FRAME_H / 2f, far.panY)
    }

    @Test
    fun `passos sucessivos da pinca nao fazem o tamanho oscilar`() {
        val anchor = FramePoint(960f, 540f)
        var camera = Camera()
        var previousWidth = surfaceLayout(viewport, camera, FRAME_W, FRAME_H).width
        repeat(10) {
            camera = zoomCamera(camera, 1.1f, anchor.x, anchor.y, FRAME_W, FRAME_H)
            val width = surfaceLayout(viewport, camera, FRAME_W, FRAME_H).width
            assertTrue(width >= previousWidth, "a largura recuou ao ampliar, passo $it")
            previousWidth = width
        }
        repeat(20) {
            camera = zoomCamera(camera, 0.9f, anchor.x, anchor.y, FRAME_W, FRAME_H)
            val width = surfaceLayout(viewport, camera, FRAME_W, FRAME_H).width
            assertTrue(width <= previousWidth, "a largura cresceu ao reduzir, passo $it")
            previousWidth = width
        }
        assertEquals(1f, camera.zoom, 0.001f)
        assertEquals(0f, camera.panX, 1f)
        assertEquals(0f, camera.panY, 1f)
        assertEquals(viewport.w.roundToInt(), previousWidth)
    }

    @Test
    fun `superficie acompanha o deslocamento do dedo`() {
        // O dedo desloca 100 px para a direita com 2x: a superfície anda 100 px junto.
        val camera = zoomCamera(Camera(), 2f, 960f, 540f, FRAME_W, FRAME_H)
        val scale = FRAME_W / (viewport.w * camera.zoom)
        val moved = panCamera(camera, -100f * scale, 0f, FRAME_W, FRAME_H)
        val before = surfaceLayout(viewport, camera, FRAME_W, FRAME_H)
        val after = surfaceLayout(viewport, moved, FRAME_W, FRAME_H)
        assertEquals(before.left + 100, after.left)
        assertEquals(before.width, after.width)
    }
}
