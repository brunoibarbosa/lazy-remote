package dev.lazyremote.client

import kotlin.math.ceil

/**
 * Métricas do modo instrumentado de vídeo (SPEC-003, "Medição de NFR-001"):
 * quadros exibidos por segundo, latência de vídeo p95 e tempo de decodificação p95
 * em uma janela deslizante.
 *
 * A latência de um quadro é `exibição - capture_us - deslocamento`, em que o
 * deslocamento entre o relógio monotônico do host e o do cliente vem do `Pong` de
 * menor RTT: `responder - (envio + rtt / 2)`. Todos os instantes estão em
 * microssegundos, cada um no relógio de quem os produziu.
 *
 * É lógica pura, sem Android: o app alimenta os instantes e consulta [snapshot].
 */
class LatencyMeter(private val windowUs: Long = 60_000_000L) {

    /** Métricas da janela atual: fps exibidos, latências p95 e amostras contadas. */
    data class Metrics(
        val fps: Double,
        val p95LatencyUs: Long,
        val p95DecodeUs: Long,
        val frames: Int,
        val clockOffsetUs: Long?,
    )

    private data class Sample(val displayedUs: Long, val latencyUs: Long, val decodeUs: Long)

    private var offsetUs: Long? = null
    private var minRttUs = Long.MAX_VALUE
    // Recebidos ainda não exibidos, do mais antigo ao mais novo. O decodificador
    // descarta quadros de propósito, então o mapa precisa de teto: sem ele cresceria
    // durante a sessão inteira no modo instrumentado.
    private val received = LinkedHashMap<Long, Long>()
    private val samples = ArrayDeque<Sample>()

    /** Esquece tudo: usado quando a sessão é encerrada, substituída ou reconectada. */
    @Synchronized
    fun reset() {
        offsetUs = null
        minRttUs = Long.MAX_VALUE
        received.clear()
        samples.clear()
    }

    /** Pong recebido: `sentUs`/`receivedUs` no relógio do cliente, `responderUs` no do host. */
    @Synchronized
    fun onPong(sentUs: Long, responderUs: Long, receivedUs: Long) {
        val rttUs = receivedUs - sentUs
        if (rttUs < 0 || rttUs >= minRttUs) return
        minRttUs = rttUs
        offsetUs = responderUs - (sentUs + rttUs / 2)
    }

    /** Quadro aceito pelo redutor, guardando o instante de recebimento pelo `capture_us`. */
    @Synchronized
    fun onFrameReceived(captureUs: Long, receivedUs: Long) {
        received[captureUs] = receivedUs
        while (received.size > MAX_PENDING) {
            received.remove(received.keys.first())
        }
    }

    /**
     * Quadro efetivamente desenhado: completa uma amostra se o recebimento foi visto.
     * O deslocamento é `host - cliente`, então o instante de exibição é convertido
     * para o relógio do host somando-o. Sem `Pong` ainda, a latência é descartada.
     */
    @Synchronized
    fun onFrameDisplayed(captureUs: Long, decodedUs: Long, displayedUs: Long) {
        val receivedUs = received.remove(captureUs) ?: return
        val offset = offsetUs ?: return
        samples.addLast(
            Sample(
                displayedUs = displayedUs,
                latencyUs = displayedUs + offset - captureUs,
                decodeUs = (decodedUs - receivedUs).coerceAtLeast(0),
            ),
        )
        trim(displayedUs)
    }

    /** Métricas da janela que termina em `nowUs`. */
    @Synchronized
    fun snapshot(nowUs: Long): Metrics {
        trim(nowUs)
        return Metrics(
            fps = fps(),
            p95LatencyUs = p95(samples.map { it.latencyUs }),
            p95DecodeUs = p95(samples.map { it.decodeUs }),
            frames = samples.size,
            clockOffsetUs = offsetUs,
        )
    }

    /**
     * Quadros por segundo médios na parte preenchida da janela (a SPEC-003 pede a
     * média em 60 s; antes de a janela encher, a média é sobre o intervalo observado).
     */
    private fun fps(): Double {
        if (samples.size < 2) return 0.0
        val spanUs = samples.last().displayedUs - samples.first().displayedUs
        if (spanUs <= 0) return 0.0
        return (samples.size - 1) * 1_000_000.0 / spanUs
    }

    private fun p95(values: List<Long>): Long {
        if (values.isEmpty()) return 0
        val sorted = values.sorted()
        val index = (ceil(sorted.size * 0.95).toInt() - 1).coerceIn(0, sorted.lastIndex)
        return sorted[index]
    }

    private fun trim(nowUs: Long) {
        while (samples.isNotEmpty() && samples.first().displayedUs < nowUs - windowUs) {
            samples.removeFirst()
        }
    }

    private companion object {
        /** Teto de quadros recebidos aguardando exibição (≈ 2 s a 30 fps). */
        const val MAX_PENDING = 64
    }
}
