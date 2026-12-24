package dev.lazyremote.client

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

/** SPEC-004 AC-23. */
class DoubleTapTrackerTest {
    private val first = FramePoint(10f, 20f)
    private val second = FramePoint(30f, 40f)

    /** A tap that lasts 80 ms and starts at [downAtMs]. */
    private fun DoubleTapTracker.tap(downAtMs: Long, point: ScreenPoint, target: FramePoint) =
        reuse(downAtMs, downAtMs + 80L, point, target)

    @Test
    fun `toque proximo dentro de 300 ms repete o pixel anterior`() {
        val tracker = DoubleTapTracker(tolerancePx = 24f)
        assertEquals(first, tracker.tap(1000L, ScreenPoint(100f, 100f), first))
        assertEquals(first, tracker.tap(1180L, ScreenPoint(110f, 108f), second))
    }

    @Test
    fun `the interval goes from the end of the first tap to the start of the second`() {
        val inTime = DoubleTapTracker(intervalMs = 300L)
        inTime.reuse(900L, 1000L, ScreenPoint(100f, 100f), first)
        assertEquals(first, inTime.reuse(1300L, 1500L, ScreenPoint(110f, 108f), second))

        val late = DoubleTapTracker(intervalMs = 300L)
        late.reuse(900L, 1000L, ScreenPoint(100f, 100f), first)
        assertEquals(second, late.reuse(1301L, 1350L, ScreenPoint(110f, 108f), second))
    }

    @Test
    fun `toque fora da tolerancia nao repete o pixel`() {
        val tracker = DoubleTapTracker(tolerancePx = 24f)
        tracker.tap(1000L, ScreenPoint(100f, 100f), first)
        assertEquals(second, tracker.tap(1100L, ScreenPoint(140f, 100f), second))
    }

    @Test
    fun `terceiro toque usa o ponto do primeiro como referencia`() {
        val tracker = DoubleTapTracker()
        tracker.tap(1000L, ScreenPoint(100f, 100f), first)
        tracker.tap(1200L, ScreenPoint(112f, 100f), second)
        assertEquals(first, tracker.tap(1400L, ScreenPoint(118f, 100f), second))
        assertEquals(second, tracker.tap(1600L, ScreenPoint(130f, 100f), second))
    }

    @Test
    fun `reset esquece o toque anterior`() {
        val tracker = DoubleTapTracker()
        tracker.tap(1000L, ScreenPoint(100f, 100f), first)
        tracker.reset()
        assertEquals(second, tracker.tap(1100L, ScreenPoint(101f, 100f), second))
    }
}
