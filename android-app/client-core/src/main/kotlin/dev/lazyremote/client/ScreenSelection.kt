package dev.lazyremote.client

import dev.lazyremote.protocol.MonitorList
import dev.lazyremote.protocol.SOURCE_COMPOSITE

/** Menor resolução garantida por FR-002: o composto abaixo disso é só visão geral (SPEC-003). */
internal const val MIN_READABLE_W = 1280
internal const val MIN_READABLE_H = 720

/**
 * Estado da seleção de telas do cliente (docs/specs/SPEC-003, "Lista e seleção de monitores",
 * e ADR-0008). É imutável: cada transição devolve um novo estado, e quem envia a rede é o
 * chamador.
 *
 * - [list] é a `MonitorList` mais recente; os índices só valem para ela.
 * - [source] é a fonte efetiva informada pelo host (0 = composto, n = tela n).
 * - [pending] é a fonte pedida e ainda não confirmada: enquanto existir, a interface mostra
 *   "Trocando de tela…".
 * - [disconnected] marca que a tela exibida sumiu e o host voltou ao composto.
 */
data class ScreenSelection(
    val list: MonitorList? = null,
    val source: Int = SOURCE_COMPOSITE,
    val pending: Int? = null,
    val disconnected: Boolean = false,
) {
    /** O seletor só aparece com mais de uma tela (SPEC-003). */
    val selectorVisible: Boolean get() = (list?.monitors?.size ?: 0) > 1

    /** All of several screens are in one image. */
    val isComposite: Boolean get() = selectorVisible && source == SOURCE_COMPOSITE

    /** Trocando de tela: último quadro esmaecido até o primeiro quadro da nova configuração. */
    val switching: Boolean get() = pending != null

    /** Aplica uma `MonitorList` recebida. */
    fun onMonitorList(received: MonitorList): ScreenSelection {
        val requested = pending
        // Fonte efetiva diferente da pedida e diferente da atual: a seleção foi recusada
        // (índice obsoleto, pausa) e nenhum `StreamConfig` virá; para de esperar.
        val refused = requested != null && received.source != requested
        // A tela exibida sumiu: o host voltou ao composto sem que o usuário pedisse.
        // O host segue a tela pelo retângulo: se a tela exibida ainda existe na lista nova (por
        // exemplo, é a única que restou), ela não foi desconectada.
        val shownBounds = list?.monitors?.firstOrNull { it.index == source }
            ?.let { listOf(it.x, it.y, it.w, it.h) }
        val stillThere = shownBounds != null &&
            received.monitors.any { listOf(it.x, it.y, it.w, it.h) == shownBounds }
        val lostScreen = source != SOURCE_COMPOSITE &&
            received.source == SOURCE_COMPOSITE &&
            requested != SOURCE_COMPOSITE &&
            !stillThere
        return copy(
            list = received,
            source = received.source,
            pending = if (refused) null else requested,
            disconnected = lostScreen || (disconnected && received.source == SOURCE_COMPOSITE),
        )
    }

    /**
     * Pedido do usuário. Devolve o novo estado e a fonte a enviar em `MonitorSelect`, ou
     * `null` quando não há o que enviar: sem lista, índice fora da lista, fonte já ativa ou
     * já pedida. [enabled] é falso em `Reconnecting`, `Ended` e na pausa (SPEC-003).
     */
    fun request(target: Int, enabled: Boolean): Pair<ScreenSelection, Int?> {
        val count = list?.monitors?.size ?: 0
        if (!enabled || count < 2 || target !in 0..count) return this to null
        if (target == source && pending == null) return this to null
        if (target == pending) return this to null
        return copy(pending = target, disconnected = false) to target
    }

    /** Primeiro quadro da nova configuração foi exibido. */
    fun onFrameRendered(): ScreenSelection = if (pending == null) this else copy(pending = null)

    /** Aviso de tela desconectada já mostrado. */
    fun dismissDisconnected(): ScreenSelection = if (disconnected) copy(disconnected = false) else this

    /**
     * No composto com mais de uma tela, alguma tela fica abaixo de 1280×720 dentro do quadro
     * de [frameW]×[frameH]: o cliente avisa que é uma visão geral (SPEC-003).
     */
    fun compositeBelowMinimum(frameW: Int, frameH: Int): Boolean {
        val current = list ?: return false
        if (source != SOURCE_COMPOSITE || current.monitors.size < 2) return false
        if (frameW <= 0 || frameH <= 0 || current.virtualW <= 0 || current.virtualH <= 0) return false
        val scaleX = frameW.toDouble() / current.virtualW
        val scaleY = frameH.toDouble() / current.virtualH
        return current.monitors.any { m ->
            m.w * scaleX < MIN_READABLE_W || m.h * scaleY < MIN_READABLE_H
        }
    }

    companion object {
        /** Largura de referência da sensibilidade do trackpad (SPEC-004). */
        const val REFERENCE_WIDTH: Int = 1920

        /** Faixa da escala de sensibilidade; os limites saem da validação (SPEC-004). */
        const val MIN_TRACKPAD_SCALE: Float = 1f
        const val MAX_TRACKPAD_SCALE: Float = 3f
    }

    /**
     * Escala da curva do trackpad pelo tamanho do desktop virtual em relação a 1920 px de
     * largura, para que um mesmo deslize continue atravessando a tela toda (SPEC-004).
     */
    fun trackpadScale(): Float {
        val width = list?.virtualW ?: return MIN_TRACKPAD_SCALE
        return (width.toFloat() / REFERENCE_WIDTH).coerceIn(MIN_TRACKPAD_SCALE, MAX_TRACKPAD_SCALE)
    }
}
