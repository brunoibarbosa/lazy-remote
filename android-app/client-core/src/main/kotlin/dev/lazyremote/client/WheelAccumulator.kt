package dev.lazyremote.client

import kotlin.math.abs

/**
 * Acumula o deslocamento de dois dedos e o converte em passos de rolagem do Windows.
 * Cada passo vale 120 unidades e nenhum evento passa de 1200 (SPEC-004).
 */
class WheelAccumulator(
    private val stepPx: Float = 40f,
    private val unitsPerStep: Int = 120,
    private val maxUnitsPerEvent: Int = 1200,
) {
    init {
        require(stepPx > 0f) { "stepPx precisa ser positivo" }
        require(unitsPerStep > 0) { "unitsPerStep precisa ser positivo" }
        require(maxUnitsPerEvent >= unitsPerStep) { "maxUnitsPerEvent precisa caber um passo" }
    }

    private var accumulated = 0f

    /** Adiciona pixels deslizados e devolve os deltas de roda prontos para envio. */
    fun add(pixels: Float): List<Short> {
        if (pixels.isNaN() || pixels == 0f) return emptyList()
        accumulated += pixels
        if (abs(accumulated) < stepPx) return emptyList()
        val steps = (accumulated / stepPx).toInt()
        accumulated -= steps * stepPx
        if (steps == 0) return emptyList()
        val deltas = mutableListOf<Short>()
        var units = steps * unitsPerStep
        while (units != 0) {
            val chunk = units.coerceIn(-maxUnitsPerEvent, maxUnitsPerEvent)
            deltas += chunk.toShort()
            units -= chunk
        }
        return deltas
    }

    /** Zera o acumulado, usado ao trocar de eixo ou de modo. */
    fun reset() {
        accumulated = 0f
    }
}
