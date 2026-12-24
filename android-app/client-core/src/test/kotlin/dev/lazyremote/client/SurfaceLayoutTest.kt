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
 * Superfície nativa e transformação de desenho (SPEC-004, "Conversão de coordenadas"):
 * a `SurfaceView` é uma camada separada, não é recortada pelos pais e fica sempre na área
 * útil; o zoom e o pan são aplicados ao conteúdo. A mesma transformação vale para o
 * desenho, o cursor e o toque. Nenhum teste aqui depende do Compose.
 */
class SurfaceLayoutTest {

    @Test
    fun `a superficie ocupa exatamente a area util`() {
        val layout = surfaceLayout(viewport)
        assertEquals(viewport.x.roundToInt(), layout.left)
        assertEquals(viewport.y.roundToInt(), layout.top)
        assertEquals(viewport.w.roundToInt(), layout.width)
        assertEquals(viewport.h.roundToInt(), layout.height)
    }

    @Test
    fun `a superficie nao cresce com o zoom nem com o deslocamento`() {
        // Regressão do defeito "vídeo sobre a barra": superfície ampliada extrapolava o
        // contêiner porque a camada nativa ignora o recorte dos pais.
        val zoomed = zoomCamera(Camera(), 4f, 960f, 540f, FRAME_W, FRAME_H)
        val panned = clampCamera(Camera(2f, 1e9f, 1e9f), FRAME_W, FRAME_H)
        val base = surfaceLayout(viewport)
        for (camera in listOf(zoomed, panned)) {
            assertEquals(base, surfaceLayout(viewport), "a superfície seguiu $camera")
            assertTrue(surfaceLayout(viewport).width <= viewport.w.roundToInt())
            assertTrue(surfaceLayout(viewport).height <= viewport.h.roundToInt())
        }
    }

    @Test
    fun `sem zoom o quadro inteiro ocupa a area util`() {
        val transform = contentTransform(viewport, Camera(), FRAME_W, FRAME_H)
        assertEquals(viewport.w / FRAME_W, transform.scale, 0.0001f)
        assertEquals(viewport.x, transform.screenX(0f), 0.01f)
        assertEquals(viewport.y, transform.screenY(0f), 0.01f)
        assertEquals(viewport.x + viewport.w, transform.screenX(FRAME_W.toFloat()), 0.01f)
        assertEquals(viewport.y + viewport.h, transform.screenY(FRAME_H.toFloat()), 0.01f)
    }

    @Test
    fun `o ponto focal fica parado na tela durante a pinca`() {
        val focus = ScreenPoint(700f, 1200f)
        var camera = Camera()
        val anchor = assertNotNull(touchToFrame(focus.x, focus.y, viewport, camera, FRAME_W, FRAME_H))
        for (factor in listOf(1.2f, 1.3f, 0.9f, 1.1f, 1.4f)) {
            camera = zoomCamera(camera, factor, anchor.x, anchor.y, FRAME_W, FRAME_H)
            val transform = contentTransform(viewport, camera, FRAME_W, FRAME_H)
            assertEquals(focus.x, transform.screenX(anchor.x), 1.5f, "x do foco saiu do lugar")
            assertEquals(focus.y, transform.screenY(anchor.y), 1.5f, "y do foco saiu do lugar")
        }
    }

    @Test
    fun `desenho e toque sao transformacoes inversas`() {
        val cameras = listOf(
            Camera(),
            Camera(1.5f, 120f, 80f),
            zoomCamera(Camera(), 2f, 960f, 540f, FRAME_W, FRAME_H),
            clampCamera(Camera(4f, 1e9f, 1e9f), FRAME_W, FRAME_H),
        )
        val points = listOf(
            viewport.x + viewport.w / 2f to viewport.y + viewport.h / 2f,
            viewport.x + viewport.w * 0.2f to viewport.y + viewport.h * 0.3f,
            viewport.x + viewport.w * 0.8f to viewport.y + viewport.h * 0.7f,
        )
        for (camera in cameras) {
            for ((x, y) in points) {
                val frame = assertNotNull(touchToFrame(x, y, viewport, camera, FRAME_W, FRAME_H))
                val screen = assertNotNull(frameToScreen(camera, viewport, FRAME_W, FRAME_H, frame.x, frame.y))
                assertEquals(x, screen.x, 1.5f, "x divergiu em $camera")
                assertEquals(y, screen.y, 1.5f, "y divergiu em $camera")
            }
        }
    }

    @Test
    fun `o recorte desenhado corresponde a janela visivel`() {
        val camera = zoomCamera(Camera(), 2f, 960f, 540f, FRAME_W, FRAME_H)
        val transform = contentTransform(viewport, camera, FRAME_W, FRAME_H)
        val window = visibleFrame(camera, FRAME_W, FRAME_H)
        assertEquals(viewport.x, transform.screenX(window.left), 0.01f)
        assertEquals(viewport.y, transform.screenY(window.top), 0.01f)
        assertEquals(viewport.w, window.width * transform.scale, 0.5f)
        assertEquals(viewport.h, window.height * transform.scale, 0.5f)
        assertEquals(FRAME_W / 2f, window.width, 0.01f)
        assertEquals(FRAME_H / 2f, window.height, 0.01f)
    }

    @Test
    fun `deslocamento limitado encosta a borda do quadro na borda da area util`() {
        val camera = clampCamera(Camera(2f, 1e9f, 1e9f), FRAME_W, FRAME_H)
        val transform = contentTransform(viewport, camera, FRAME_W, FRAME_H)
        // No limite o quadro começa fora da área útil e a borda oposta encosta nela.
        assertTrue(transform.originX < viewport.x)
        assertTrue(transform.originY < viewport.y)
        assertEquals(
            viewport.x + viewport.w,
            transform.screenX(FRAME_W.toFloat()),
            1f,
            "a borda direita do quadro precisa coincidir com a da área útil",
        )
        assertEquals(
            viewport.y + viewport.h,
            transform.screenY(FRAME_H.toFloat()),
            1f,
            "a borda inferior do quadro precisa coincidir com a da área útil",
        )
    }

    /** SPEC-003 AC-7. */
    @Test
    fun `em nenhum zoom ou pan a transformacao expoe area vazia`() {
        val cameras = listOf(
            Camera(),
            zoomCamera(Camera(), 2f, 0f, 0f, FRAME_W, FRAME_H),
            zoomCamera(Camera(), 3f, FRAME_W.toFloat(), FRAME_H.toFloat(), FRAME_W, FRAME_H),
            clampCamera(Camera(4f, 1e9f, 1e9f), FRAME_W, FRAME_H),
        )
        for (camera in cameras) {
            val transform = contentTransform(viewport, camera, FRAME_W, FRAME_H)
            assertTrue(transform.originX <= viewport.x + 0.01f, "faixa vazia à esquerda em $camera")
            assertTrue(transform.originY <= viewport.y + 0.01f, "faixa vazia no topo em $camera")
            assertTrue(
                transform.screenX(FRAME_W.toFloat()) >= viewport.x + viewport.w - 0.01f,
                "faixa vazia à direita em $camera",
            )
            assertTrue(
                transform.screenY(FRAME_H.toFloat()) >= viewport.y + viewport.h - 0.01f,
                "faixa vazia embaixo em $camera",
            )
        }
    }

    @Test
    fun `pan nao passa dos limites do quadro`() {
        assertEquals(0f, panCamera(Camera(2f, 10f, 10f), -500f, -500f, FRAME_W, FRAME_H).panX)
        val far = panCamera(Camera(2f, 0f, 0f), 1e9f, 1e9f, FRAME_W, FRAME_H)
        assertEquals(FRAME_W / 2f, far.panX)
        assertEquals(FRAME_H / 2f, far.panY)
    }

    @Test
    fun `passos sucessivos da pinca nao fazem a escala oscilar`() {
        val anchor = FramePoint(960f, 540f)
        var camera = Camera()
        var previousScale = contentTransform(viewport, camera, FRAME_W, FRAME_H).scale
        repeat(10) {
            camera = zoomCamera(camera, 1.1f, anchor.x, anchor.y, FRAME_W, FRAME_H)
            val scale = contentTransform(viewport, camera, FRAME_W, FRAME_H).scale
            assertTrue(scale >= previousScale, "a escala recuou ao ampliar, passo $it")
            previousScale = scale
        }
        repeat(20) {
            camera = zoomCamera(camera, 0.9f, anchor.x, anchor.y, FRAME_W, FRAME_H)
            val scale = contentTransform(viewport, camera, FRAME_W, FRAME_H).scale
            assertTrue(scale <= previousScale, "a escala cresceu ao reduzir, passo $it")
            previousScale = scale
        }
        assertEquals(1f, camera.zoom, 0.001f)
        assertEquals(0f, camera.panX, 1f)
        assertEquals(0f, camera.panY, 1f)
        assertEquals(viewport.w / FRAME_W, previousScale, 0.0001f)
    }

    @Test
    fun `o deslocamento do dedo move o conteudo junto com a tela`() {
        // O dedo desloca 100 px para a direita com 2x: o conteúdo anda 100 px junto.
        val camera = zoomCamera(Camera(), 2f, 960f, 540f, FRAME_W, FRAME_H)
        val scale = FRAME_W / (viewport.w * camera.zoom)
        val moved = panCamera(camera, -100f * scale, 0f, FRAME_W, FRAME_H)
        val before = contentTransform(viewport, camera, FRAME_W, FRAME_H)
        val after = contentTransform(viewport, moved, FRAME_W, FRAME_H)
        assertEquals(before.originX + 100, after.originX, 0.01f)
        assertEquals(before.scale, after.scale, 0.0001f)
    }
}
