package dev.lazyremote.client

import kotlin.math.hypot

/**
 * Repetição de toque no modo Toque Direto (SPEC-004): dois toques a até 300 ms e 24 dp
 * reaproveitam o pixel do quadro do primeiro, para o Windows reconhecer o duplo clique sem
 * microdeslocamento do dedo. Guardar o pixel, e não o ponto da tela, mantém o alvo mesmo
 * quando a imagem ampliada se move entre os toques. A tolerância é recebida em pixels da tela.
 */
class DoubleTapTracker(
    private val intervalMs: Long = 300L,
    private val tolerancePx: Float = 24f,
) {
    private class Tap(val upAtMs: Long, val point: ScreenPoint, val target: FramePoint)

    private var last: Tap? = null

    /**
     * Devolve o pixel a clicar: [target], ou o do toque anterior se [point] o repete. O intervalo vai do fim de
     * um toque ao começo do outro, como no Android: a duração do segundo toque não conta.
     */
    fun reuse(downAtMs: Long, upAtMs: Long, point: ScreenPoint, target: FramePoint): FramePoint {
        val previous = last?.takeIf {
            downAtMs - it.upAtMs in 0L..intervalMs &&
                hypot(point.x - it.point.x, point.y - it.point.y) <= tolerancePx
        }
        val tap = Tap(upAtMs, previous?.point ?: point, previous?.target ?: target)
        last = tap
        return tap.target
    }

    /** Esquece o toque anterior, usado ao trocar de modo ou de conexão. */
    fun reset() {
        last = null
    }
}
