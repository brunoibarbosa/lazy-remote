package dev.lazyremote.client

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

/** Ponto em coordenadas da tela do celular, em pixels. */
data class ScreenPoint(val x: Float, val y: Float)

/**
 * Retângulo efetivo do vídeo dentro do contêiner, preservando a proporção do quadro
 * (docs/specs/SPEC-003 e SPEC-004). As sobras viram barras neutras.
 */
fun videoViewport(containerW: Float, containerH: Float, frameW: Int, frameH: Int): Rect {
    if (containerW <= 0f || containerH <= 0f || frameW <= 0 || frameH <= 0) {
        return Rect(0f, 0f, max(containerW, 0f), max(containerH, 0f))
    }
    val scale = minOf(containerW / frameW, containerH / frameH)
    val width = frameW * scale
    val height = frameH * scale
    return Rect((containerW - width) / 2f, (containerH - height) / 2f, width, height)
}

/**
 * Tamanho e posição, em pixels da tela, da superfície nativa do vídeo. A superfície é uma
 * camada separada e **não** é recortada pelos pais, então fica sempre exatamente na área
 * útil ([viewport]); o zoom e o deslocamento são aplicados ao conteúdo desenhado nela
 * ([ContentTransform]), nunca ao tamanho da superfície. Sem isso, a superfície ampliada
 * invadia a barra superior da tela de sessão.
 */
data class SurfaceLayout(val left: Int, val top: Int, val width: Int, val height: Int)

/** Retângulo da superfície nativa: sempre a área útil do vídeo, abaixo da barra. */
fun surfaceLayout(viewport: Rect): SurfaceLayout = SurfaceLayout(
    left = viewport.x.roundToInt(),
    top = viewport.y.roundToInt(),
    width = viewport.w.roundToInt(),
    height = viewport.h.roundToInt(),
)

/**
 * Escala uniforme e origem que levam um pixel do quadro à tela do celular, já com o zoom
 * e o deslocamento da câmera (SPEC-004). É a **mesma** transformação usada para desenhar
 * o quadro no canvas da superfície, para desenhar o cursor ([frameToScreen]) e para
 * converter o toque ([touchToFrame]); assim os três nunca divergem.
 *
 * Para JPEG, a decodificação desenha o recorte visível do bitmap nesta transformação. O
 * H.264 é decodificado direto na superfície pelo `MediaCodec` e fica em 1× (ver SPEC-003).
 */
data class ContentTransform(val scale: Float, val originX: Float, val originY: Float) {
    fun screenX(frameX: Float): Float = originX + frameX * scale
    fun screenY(frameY: Float): Float = originY + frameY * scale
    fun frameX(screenX: Float): Float = (screenX - originX) / scale
    fun frameY(screenY: Float): Float = (screenY - originY) / scale
}

/**
 * Projeta o quadro inteiro (com zoom e deslocamento) sobre a área útil do vídeo. A área
 * útil recorta o resultado no canvas; a superfície não cresce. O pan é limitado pela
 * câmera, então a transformação nunca expõe área vazia além do quadro.
 */
fun contentTransform(viewport: Rect, camera: Camera, frameW: Int, frameH: Int): ContentTransform {
    if (frameW <= 0 || frameH <= 0 || viewport.w <= 0f || viewport.h <= 0f) {
        return ContentTransform(scale = 1f, originX = viewport.x, originY = viewport.y)
    }
    val current = clampCamera(camera, frameW, frameH)
    val scale = viewport.w / frameW * current.zoom
    return ContentTransform(
        scale = scale,
        originX = viewport.x - current.panX * scale,
        originY = viewport.y - current.panY * scale,
    )
}

/** Recorte do quadro, em pixels, que fica visível na área útil com o zoom e o pan atuais. */
data class FrameWindow(val left: Float, val top: Float, val width: Float, val height: Float) {
    val right: Float get() = left + width
    val bottom: Float get() = top + height
}

/** Área do quadro mostrada pelo recorte, coerente com [contentTransform]. */
fun visibleFrame(camera: Camera, frameW: Int, frameH: Int): FrameWindow {
    if (frameW <= 0 || frameH <= 0) return FrameWindow(0f, 0f, 0f, 0f)
    val current = clampCamera(camera, frameW, frameH)
    return FrameWindow(
        left = current.panX,
        top = current.panY,
        width = frameW / current.zoom,
        height = frameH / current.zoom,
    )
}

/** Limita o zoom e o deslocamento da câmera aos limites do quadro (SPEC-004). */
fun clampCamera(camera: Camera, frameW: Int, frameH: Int): Camera {
    if (frameW <= 0 || frameH <= 0) return Camera()
    val zoom = camera.zoom.coerceIn(1f, Camera.MAX_ZOOM)
    val maxPanX = frameW - frameW / zoom
    val maxPanY = frameH - frameH / zoom
    return Camera(
        zoom = zoom,
        panX = camera.panX.coerceIn(0f, maxPanX),
        panY = camera.panY.coerceIn(0f, maxPanY),
    )
}

/**
 * Aplica a pinça mantendo o ponto focal estável na tela (SPEC-004, AC-5). O foco é
 * informado em pixels do quadro.
 */
fun zoomCamera(
    camera: Camera,
    factor: Float,
    focusX: Float,
    focusY: Float,
    frameW: Int,
    frameH: Int,
): Camera {
    if (frameW <= 0 || frameH <= 0 || factor <= 0f || factor.isNaN()) {
        return clampCamera(camera, frameW, frameH)
    }
    val current = clampCamera(camera, frameW, frameH)
    val newZoom = (current.zoom * factor).coerceIn(1f, Camera.MAX_ZOOM)
    val visibleW = frameW / current.zoom
    val visibleH = frameH / current.zoom
    val u = ((focusX - current.panX) / visibleW).coerceIn(0f, 1f)
    val v = ((focusY - current.panY) / visibleH).coerceIn(0f, 1f)
    val panX = focusX - u * (frameW / newZoom)
    val panY = focusY - v * (frameH / newZoom)
    return clampCamera(Camera(newZoom, panX, panY), frameW, frameH)
}

/** Desloca a câmera pelo delta informado em pixels do quadro (SPEC-004). */
fun panCamera(camera: Camera, dxFrame: Float, dyFrame: Float, frameW: Int, frameH: Int): Camera {
    val current = clampCamera(camera, frameW, frameH)
    return clampCamera(
        current.copy(panX = current.panX + dxFrame, panY = current.panY + dyFrame),
        frameW,
        frameH,
    )
}

/**
 * Converte um pixel do quadro em coordenada da tela, para desenhar o cursor sobre o vídeo.
 * Usa a mesma [contentTransform] do desenho e do toque; devolve null quando o ponto está
 * fora da área visível pela câmera.
 */
fun frameToScreen(
    camera: Camera,
    viewport: Rect,
    frameW: Int,
    frameH: Int,
    frameX: Float,
    frameY: Float,
): ScreenPoint? {
    if (frameW <= 0 || frameH <= 0 || viewport.w <= 0f || viewport.h <= 0f) return null
    val transform = contentTransform(viewport, camera, frameW, frameH)
    val x = transform.screenX(frameX)
    val y = transform.screenY(frameY)
    if (x < viewport.x || x > viewport.x + viewport.w) return null
    if (y < viewport.y || y > viewport.y + viewport.h) return null
    return ScreenPoint(x, y)
}

/**
 * Moves the camera to keep the cursor out of the 10% margin of the visible area, without
 * exposing anything beyond the frame. Nothing changes without zoom or with a cursor that is not
 * [visible]: it is on another screen, or Windows hid it while typing.
 */
fun followCursor(
    camera: Camera,
    frameX: Float,
    frameY: Float,
    visible: Boolean,
    frameW: Int,
    frameH: Int,
    margin: Float = 0.1f,
): Camera {
    val current = clampCamera(camera, frameW, frameH)
    if (!visible || current.zoom <= 1f) return current
    val visibleW = frameW / current.zoom
    val visibleH = frameH / current.zoom
    val boundedMargin = margin.coerceIn(0f, 0.5f)
    val marginX = visibleW * boundedMargin
    val marginY = visibleH * boundedMargin
    var panX = current.panX
    var panY = current.panY
    if (frameX < panX + marginX) panX = frameX - marginX
    if (frameX > panX + visibleW - marginX) panX = frameX - visibleW + marginX
    if (frameY < panY + marginY) panY = frameY - marginY
    if (frameY > panY + visibleH - marginY) panY = frameY - visibleH + marginY
    return clampCamera(Camera(current.zoom, panX, panY), frameW, frameH)
}

/**
 * Tells when [followCursor] applies. In Direct mode a finger points at the image, so moving the
 * image would change what is under the finger: the view waits for it to leave.
 */
class CursorFollower {
    private var pointing = false
    private var waiting = false

    /** The cursor moved. Returns whether the view goes after it now. */
    fun onCursor(): Boolean {
        waiting = pointing
        return !pointing
    }

    /** A finger started or stopped [pointing] at the image. Returns whether the view goes after the cursor now. */
    fun onFinger(pointing: Boolean): Boolean {
        this.pointing = pointing
        if (pointing || !waiting) return false
        waiting = false
        return true
    }

    /** The user moved or resized the image: what they chose to see wins over the cursor. */
    fun onViewChosen() {
        waiting = false
    }
}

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
