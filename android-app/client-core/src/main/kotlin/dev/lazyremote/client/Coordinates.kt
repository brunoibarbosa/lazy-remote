package dev.lazyremote.client

import kotlin.math.roundToInt

/** Retângulo efetivo do vídeo na tela do celular, em pixels. */
data class Rect(val x: Float, val y: Float, val w: Float, val h: Float) {
    fun contains(px: Float, py: Float): Boolean = px >= x && px < x + w && py >= y && py < y + h
}

/** Zoom local e deslocamento da câmera no modo Toque Direto. */
data class Camera(val zoom: Float = 1f, val panX: Float = 0f, val panY: Float = 0f) {
    init {
        require(zoom >= 1f && zoom <= MAX_ZOOM) { "zoom fora de 1..$MAX_ZOOM" }
    }

    companion object {
        const val MAX_ZOOM: Float = 4f
    }
}

/** Ponto no espaço de pixels do quadro transmitido. */
data class FramePoint(val x: Float, val y: Float) {
    fun roundedX(): Int = x.roundToInt()
    fun roundedY(): Int = y.roundToInt()
}

/**
 * Converte um toque na tela em pixel do quadro, aplicando zoom e deslocamento.
 * Devolve null quando o toque cai fora do retângulo útil do vídeo (SPEC-004).
 */
fun touchToFrame(
    tx: Float,
    ty: Float,
    viewport: Rect,
    camera: Camera,
    frameW: Int,
    frameH: Int,
): FramePoint? {
    if (!viewport.contains(tx, ty) || frameW <= 0 || frameH <= 0) return null
    val visibleW = frameW / camera.zoom
    val visibleH = frameH / camera.zoom
    val maxPanX = frameW - visibleW
    val maxPanY = frameH - visibleH
    val panX = camera.panX.coerceIn(0f, maxPanX)
    val panY = camera.panY.coerceIn(0f, maxPanY)
    val u = (tx - viewport.x) / viewport.w
    val v = (ty - viewport.y) / viewport.h
    return FramePoint(
        x = (panX + u * visibleW).coerceIn(0f, (frameW - 1).toFloat()),
        y = (panY + v * visibleH).coerceIn(0f, (frameH - 1).toFloat()),
    )
}
