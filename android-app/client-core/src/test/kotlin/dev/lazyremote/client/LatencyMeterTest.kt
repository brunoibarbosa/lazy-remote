package dev.lazyremote.client

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** SPEC-003 AC-12. */
class LatencyMeterTest {

    private fun meterWithOffset(): LatencyMeter {
        val meter = LatencyMeter()
        // rtt = 1000, resposta em 5000: deslocamento = 5000 - (1000 + 500) = 3500.
        meter.onPong(sentUs = 1000, responderUs = 5000, receivedUs = 2000)
        return meter
    }

    @Test
    fun `latency subtracts the clock offset and the capture time`() {
        val meter = meterWithOffset()
        meter.onFrameReceived(captureUs = 100, receivedUs = 2100)
        meter.onFrameDisplayed(captureUs = 100, decodedUs = 4000, displayedUs = 4600)

        val metrics = meter.snapshot(nowUs = 5000)

        // host(4600) = 4600 + 3500 = 8100; 8100 - 100 = 8000.
        assertEquals(8000, metrics.p95LatencyUs)
        assertEquals(3500, metrics.clockOffsetUs)
    }

    @Test
    fun `a pong with a higher rtt does not replace the offset`() {
        val meter = meterWithOffset()
        meter.onPong(sentUs = 3000, responderUs = 9000, receivedUs = 6000)

        meter.onFrameReceived(captureUs = 0, receivedUs = 3000)
        meter.onFrameDisplayed(captureUs = 0, decodedUs = 4000, displayedUs = 4000)

        // Continua valendo o deslocamento do menor RTT: 4000 + 3500 = 7500.
        assertEquals(7500, meter.snapshot(nowUs = 5000).p95LatencyUs)
    }

    @Test
    fun `frames without a pong or without receipt are not counted`() {
        val meter = LatencyMeter()
        meter.onFrameReceived(captureUs = 1, receivedUs = 10)
        meter.onFrameDisplayed(captureUs = 1, decodedUs = 20, displayedUs = 30)
        assertNull(meter.snapshot(nowUs = 40).clockOffsetUs)
        assertEquals(0, meter.snapshot(nowUs = 40).frames)

        val offsetMeter = meterWithOffset()
        offsetMeter.onFrameDisplayed(captureUs = 99, decodedUs = 20, displayedUs = 30)
        assertEquals(0, offsetMeter.snapshot(nowUs = 40).frames)
    }

    @Test
    fun `fps is the average rate of displayed frames`() {
        val meter = meterWithOffset()
        // 10 quadros a cada 100 ms: 9 intervalos em 900 ms = 10 fps.
        for (i in 0 until 10) {
            val displayed = i * 100_000L
            meter.onFrameReceived(captureUs = displayed, receivedUs = displayed)
            meter.onFrameDisplayed(captureUs = displayed, decodedUs = displayed, displayedUs = displayed)
        }
        assertEquals(10.0, meter.snapshot(nowUs = 900_000).fps, absoluteTolerance = 0.01)
    }

    @Test
    fun `samples older than the window are dropped`() {
        val meter = meterWithOffset()
        for (i in 0 until 10) {
            val displayed = i * 100_000L
            meter.onFrameReceived(captureUs = displayed, receivedUs = displayed)
            meter.onFrameDisplayed(captureUs = displayed, decodedUs = displayed, displayedUs = displayed)
        }
        val metrics = meter.snapshot(nowUs = 61_000_000)
        assertEquals(0, metrics.frames)
        assertEquals(0.0, metrics.fps)
    }

    @Test
    fun `p95 picks the 95th percentile latency`() {
        val meter = meterWithOffset()
        // Latências de 1000 a 20000 us, uma por quadro.
        for (i in 1..20) {
            val latency = i * 1000L
            val capture = 0L
            val displayed = latency - 3500
            meter.onFrameReceived(captureUs = capture, receivedUs = displayed)
            meter.onFrameDisplayed(captureUs = capture, decodedUs = displayed, displayedUs = displayed)
        }
        // ceil(20 * 0.95) = 19 -> 19ª menor latência = 19000.
        assertEquals(19_000, meter.snapshot(nowUs = 100_000).p95LatencyUs)
    }

    @Test
    fun `reset forgets the offset and the samples`() {
        val meter = meterWithOffset()
        meter.onFrameReceived(captureUs = 0, receivedUs = 0)
        meter.onFrameDisplayed(captureUs = 0, decodedUs = 0, displayedUs = 0)
        meter.reset()
        meter.onFrameReceived(captureUs = 1, receivedUs = 1)
        meter.onFrameDisplayed(captureUs = 1, decodedUs = 1, displayedUs = 1)
        val metrics = meter.snapshot(nowUs = 2)
        assertNull(metrics.clockOffsetUs)
        assertEquals(0, metrics.frames)
    }

    @Test
    fun `pending frames are capped so the map cannot grow forever`() {
        val meter = meterWithOffset()
        for (i in 0 until 200) {
            meter.onFrameReceived(captureUs = i.toLong(), receivedUs = i.toLong())
        }
        // Os mais antigos foram descartados; só os recentes podem completar amostra.
        meter.onFrameDisplayed(captureUs = 0, decodedUs = 0, displayedUs = 0)
        assertEquals(0, meter.snapshot(nowUs = 1).frames)
        meter.onFrameDisplayed(captureUs = 199, decodedUs = 199, displayedUs = 199)
        assertEquals(1, meter.snapshot(nowUs = 200).frames)
    }
}
