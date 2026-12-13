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
 * Tamanho e posição, em pixels da tela, da superfície que projeta o quadro inteiro.
 * No zoom ampliado ela é maior que o [viewport]; a área visível recorta a superfície.
 */
data class SurfaceLayout(val left: Int, val top: Int, val width: Int, val height: Int)

/**
 * Projeta o quadro inteiro no [viewport] aplicando o zoom e o deslocamento da câmera
 * (SPEC-004). O resultado **não** é limitado ao tamanho do contêiner: reduzir o tamanho
 * ao viewport faria o zoom virar apenas um deslocamento da imagem (defeito do zoom
 * tremendo e arrastado para a esquerda). O tamanho é projetado em pixels e arredondado
 * uma única vez, para que passos sucessivos da pinça não oscilem.
 */
fun surfaceLayout(viewport: Rect, camera: Camera, frameW: Int, frameH: Int): SurfaceLayout {
    if (frameW <= 0 || frameH <= 0 || viewport.w <= 0f || viewport.h <= 0f) {
        return SurfaceLayout(
            left = viewport.x.roundToInt(),
            top = viewport.y.roundToInt(),
            width = 0,
            height = 0,
        )
    }
    val current = clampCamera(camera, frameW, frameH)
    val scale = viewport.w / frameW * current.zoom
    return SurfaceLayout(
        left = (viewport.x - current.panX * scale).roundToInt(),
        top = (viewport.y - current.panY * scale).roundToInt(),
        width = (frameW * scale).roundToInt(),
        height = (frameH * scale).roundToInt(),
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
 * Devolve null quando o ponto está fora da área visível pela câmera.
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
    val current = clampCamera(camera, frameW, frameH)
    val visibleW = frameW / current.zoom
    val visibleH = frameH / current.zoom
    val u = (frameX - current.panX) / visibleW
    val v = (frameY - current.panY) / visibleH
    if (u < 0f || u > 1f || v < 0f || v > 1f) return null
    return ScreenPoint(viewport.x + u * viewport.w, viewport.y + v * viewport.h)
}

/**
 * Move a câmera para manter o cursor fora da margem de 10% da área visível, sem expor
 * área vazia além do quadro (SPEC-004, AC-6). Sem zoom, nada muda.
 */
fun followCursor(
    camera: Camera,
    frameX: Float,
    frameY: Float,
    frameW: Int,
    frameH: Int,
    margin: Float = 0.1f,
): Camera {
    val current = clampCamera(camera, frameW, frameH)
    if (current.zoom <= 1f) return current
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
 * Repetição de toque no modo Toque Direto (SPEC-004): dois toques a até 300 ms e 24 dp
 * reaproveitam o ponto do primeiro, para o Windows reconhecer o duplo clique sem
 * microdeslocamento do dedo. A tolerância é recebida em pixels da tela.
 */
class DoubleTapTracker(
    private val intervalMs: Long = 300L,
    private val tolerancePx: Float = 24f,
) {
    private var lastAtMs: Long? = null
    private var lastPoint: ScreenPoint? = null

    /** Devolve o ponto a usar no toque atual, repetindo o anterior dentro da tolerância. */
    fun reuse(nowMs: Long, point: ScreenPoint): ScreenPoint {
        val previousAt = lastAtMs
        val previous = lastPoint
        val repeated = previous != null && previousAt != null &&
            nowMs - previousAt in 0L..intervalMs &&
            hypot(point.x - previous.x, point.y - previous.y) <= tolerancePx
        val chosen = if (repeated) previous!! else point
        lastAtMs = nowMs
        lastPoint = chosen
        return chosen
    }

    /** Esquece o toque anterior, usado ao trocar de modo ou de conexão. */
    fun reset() {
        lastAtMs = null
        lastPoint = null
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
