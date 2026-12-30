package dev.lazyremote.client

import kotlin.math.abs
import kotlin.math.hypot

/**
 * Desambigua o gesto de dois dedos (docs/specs/SPEC-004, "Pinça como zoom do vídeo"):
 * pinça, deslocamento paralelo (rolagem no Trackpad, pan com zoom no Toque Direto) ou toque
 * (clique direito). O núcleo não conhece a tela: recebe as posições dos dois dedos em pixels
 * e devolve o que aplicar.
 *
 * - **Pinça:** a variação da distância entre os dedos, desde o início do gesto, chega a
 *   [pinchThresholdPx] (12 dp) e predomina sobre a translação comum do ponto médio.
 * - **Deslocamento:** a translação do ponto médio chega a [moveSlopPx] (10 dp) sem que a pinça
 *   tenha predominado.
 * - A decisão é definitiva até os dedos saírem: um deslize paralelo nunca vira pinça no meio,
 *   e uma pinça nunca emite rolagem nem clique.
 */
class TwoFingerGesture(
    private val pinchThresholdPx: Float,
    private val moveSlopPx: Float,
) {
    /** Estado do reconhecimento. */
    enum class Kind { UNDECIDED, PINCH, PAN }

    /**
     * O que aplicar neste passo: [zoomFactor] em torno de ([focusX], [focusY]) (1 = sem zoom) e
     * o deslocamento do ponto médio ([panDx], [panDy]) em pixels, ambos já filtrados pela
     * decisão. Nada é emitido enquanto indecidido.
     */
    data class Step(
        val kind: Kind,
        val zoomFactor: Float = 1f,
        val focusX: Float = 0f,
        val focusY: Float = 0f,
        val panDx: Float = 0f,
        val panDy: Float = 0f,
    )

    init {
        require(pinchThresholdPx > 0f && moveSlopPx > 0f) { "limiares precisam ser positivos" }
    }

    /** Decisão atual. */
    var kind: Kind = Kind.UNDECIDED
        private set

    private var startDistance = 0f
    private var startCx = 0f
    private var startCy = 0f
    private var lastDistance = 0f
    private var lastCx = 0f
    private var lastCy = 0f
    private var begun = false

    /** Whether the fingers never went beyond the limits of a tap, whatever was decided about them. */
    private var withinTap = false

    /** Começa um gesto com os dois dedos na tela. */
    fun begin(x1: Float, y1: Float, x2: Float, y2: Float) {
        kind = Kind.UNDECIDED
        startDistance = hypot(x2 - x1, y2 - y1)
        startCx = (x1 + x2) / 2f
        startCy = (y1 + y2) / 2f
        lastDistance = startDistance
        lastCx = startCx
        lastCy = startCy
        begun = true
        withinTap = true
    }

    /**
     * Novas posições dos dois dedos. While it is not clear that both are in the same gesture ([together] false),
     * nothing is decided; what they moved counts later, if it turns out to be one.
     */
    fun move(x1: Float, y1: Float, x2: Float, y2: Float, together: Boolean = true): Step {
        if (!begun) begin(x1, y1, x2, y2)
        val distance = hypot(x2 - x1, y2 - y1)
        val cx = (x1 + x2) / 2f
        val cy = (y1 + y2) / 2f

        if (kind == Kind.UNDECIDED) {
            val spread = abs(distance - startDistance)
            val translation = hypot(cx - startCx, cy - startCy)
            val reached = when {
                spread >= pinchThresholdPx && spread > translation -> Kind.PINCH
                translation >= moveSlopPx -> Kind.PAN
                else -> Kind.UNDECIDED
            }
            if (reached != Kind.UNDECIDED) withinTap = false
            if (reached == Kind.UNDECIDED || !together) return Step(Kind.UNDECIDED)
            kind = reached
            // O que se acumulou antes da decisão é aplicado agora, sem perder movimento.
            lastDistance = startDistance
            lastCx = startCx
            lastCy = startCy
        }

        val step = when (kind) {
            Kind.PINCH -> Step(
                Kind.PINCH,
                zoomFactor = if (lastDistance > 0f && distance > 0f) distance / lastDistance else 1f,
                focusX = cx,
                focusY = cy,
            )
            Kind.PAN -> Step(Kind.PAN, panDx = cx - lastCx, panDy = cy - lastCy)
            Kind.UNDECIDED -> Step(Kind.UNDECIDED)
        }
        lastDistance = distance
        lastCx = cx
        lastCy = cy
        return step
    }

    /**
     * Os dedos saíram. Devolve `true` quando foi um toque (clique direito): nada foi decidido
     * e o tempo e o deslocamento ficaram dentro dos limites de [maxTapMs].
     */
    fun end(heldMs: Long, maxTapMs: Long = 300L): Boolean {
        val tap = begun && withinTap && heldMs <= maxTapMs
        begun = false
        kind = Kind.UNDECIDED
        return tap
    }
}
