package dev.lazyremote.client

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VideoGeometryTest {

    @Test
    fun `video preserva proporcao com barras laterais`() {
        val viewport = videoViewport(1080f, 2000f, 1920, 1080)
        assertEquals(1080f, viewport.w, 0.01f)
        assertEquals(607.5f, viewport.h, 0.01f)
        assertEquals(0f, viewport.x, 0.01f)
        assertEquals((2000f - 607.5f) / 2f, viewport.y, 0.01f)
    }

    @Test
    fun `video preserva proporcao com barras superior e inferior`() {
        val viewport = videoViewport(2000f, 1080f, 1920, 1080)
        assertEquals(1920f, viewport.w, 0.01f)
        assertEquals(1080f, viewport.h, 0.01f)
        assertEquals(40f, viewport.x, 0.01f)
        assertEquals(0f, viewport.y, 0.01f)
    }

    @Test
    fun `toque fora do retangulo util e descartado`() {
        val viewport = videoViewport(1080f, 2000f, 1920, 1080)
        assertNull(touchToFrame(10f, 10f, viewport, Camera(), 1920, 1080))
        assertNotNull(touchToFrame(540f, 1000f, viewport, Camera(), 1920, 1080))
    }
}

class CameraTest {

    private val frameW = 1920
    private val frameH = 1080

    @Test
    fun `pinça mantem o ponto focal estavel`() {
        val zoomed = zoomCamera(Camera(), 2f, 960f, 540f, frameW, frameH)
        assertEquals(2f, zoomed.zoom, 0.001f)
        assertEquals(480f, zoomed.panX, 0.01f)
        assertEquals(270f, zoomed.panY, 0.01f)

        val screen = frameToScreen(zoomed, Rect(0f, 0f, 1080f, 607.5f), frameW, frameH, 960f, 540f)
        assertNotNull(screen)
        assertEquals(540f, screen.x, 0.5f)
        assertEquals(303.75f, screen.y, 0.5f)
    }

    @Test
    fun `zoom respeita o intervalo de 1 a 4`() {
        assertEquals(4f, zoomCamera(Camera(), 10f, 0f, 0f, frameW, frameH).zoom, 0.001f)
        assertEquals(1f, zoomCamera(Camera(2f), 0.1f, 0f, 0f, frameW, frameH).zoom, 0.001f)
    }

    @Test
    fun `deslocamento nao expoe area fora do quadro`() {
        val panned = panCamera(Camera(2f), 5_000f, -5_000f, frameW, frameH)
        assertEquals(960f, panned.panX, 0.01f)
        assertEquals(0f, panned.panY, 0.01f)
    }

    @Test
    fun `camera sem zoom nao desloca`() {
        val moved = followCursor(Camera(), 1_900f, 1_000f, frameW, frameH)
        assertEquals(0f, moved.panX, 0.01f)
        assertEquals(0f, moved.panY, 0.01f)
    }

    @Test
    fun `cursor na borda desloca a camera mantendo-o visivel`() {
        val camera = followCursor(Camera(2f), 950f, 540f, frameW, frameH)
        assertTrue(camera.panX > 0f)
        val screen = frameToScreen(camera, Rect(0f, 0f, 1080f, 607.5f), frameW, frameH, 950f, 540f)
        assertNotNull(screen)
        assertTrue(screen.x in 0f..1080f)
    }

    @Test
    fun `cursor fora da area visivel nao e desenhado`() {
        val camera = Camera(2f, panX = 960f)
        assertNull(frameToScreen(camera, Rect(0f, 0f, 1080f, 607.5f), frameW, frameH, 100f, 540f))
    }
}

class DoubleTapTrackerTest {

    @Test
    fun `toque proximo dentro de 300 ms repete o ponto anterior`() {
        val tracker = DoubleTapTracker(tolerancePx = 24f)
        val first = ScreenPoint(100f, 100f)
        assertEquals(first, tracker.reuse(1000L, first))
        assertEquals(first, tracker.reuse(1180L, ScreenPoint(110f, 108f)))
    }

    @Test
    fun `toque fora do intervalo usa o ponto novo`() {
        val tracker = DoubleTapTracker(intervalMs = 300L)
        tracker.reuse(1000L, ScreenPoint(100f, 100f))
        val later = ScreenPoint(110f, 108f)
        assertEquals(later, tracker.reuse(1301L, later))
    }

    @Test
    fun `toque fora da tolerancia nao repete o ponto`() {
        val tracker = DoubleTapTracker(tolerancePx = 24f)
        tracker.reuse(1000L, ScreenPoint(100f, 100f))
        val far = ScreenPoint(140f, 100f)
        assertEquals(far, tracker.reuse(1100L, far))
    }

    @Test
    fun `terceiro toque usa o ponto repetido como referencia`() {
        val tracker = DoubleTapTracker()
        val first = ScreenPoint(100f, 100f)
        tracker.reuse(1000L, first)
        tracker.reuse(1200L, ScreenPoint(112f, 100f))
        assertEquals(first, tracker.reuse(1400L, ScreenPoint(118f, 100f)))
    }

    @Test
    fun `reset esquece o toque anterior`() {
        val tracker = DoubleTapTracker()
        tracker.reuse(1000L, ScreenPoint(100f, 100f))
        tracker.reset()
        val point = ScreenPoint(101f, 100f)
        assertEquals(point, tracker.reuse(1100L, point))
    }
}

class WheelAccumulatorTest {

    @Test
    fun `um passo de rolagem vale 120 unidades`() {
        val wheel = WheelAccumulator()
        assertEquals(listOf<Short>(120), wheel.add(40f))
    }

    @Test
    fun `movimentos pequenos acumulam ate um passo`() {
        val wheel = WheelAccumulator()
        assertTrue(wheel.add(20f).isEmpty())
        assertEquals(listOf<Short>(120), wheel.add(20f))
    }

    @Test
    fun `direcao negativa preserva o sinal`() {
        val wheel = WheelAccumulator()
        assertEquals(listOf<Short>(-120), wheel.add(-40f))
    }

    @Test
    fun `passos grandes sao divididos abaixo de 1200 por evento`() {
        val wheel = WheelAccumulator()
        assertEquals(listOf<Short>(1200, 1200), wheel.add(800f))
    }

    @Test
    fun `reset zera o acumulado`() {
        val wheel = WheelAccumulator()
        wheel.add(20f)
        wheel.reset()
        assertTrue(wheel.add(20f).isEmpty())
    }
}
