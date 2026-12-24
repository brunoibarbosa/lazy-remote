package dev.lazyremote.client

import dev.lazyremote.protocol.MonitorInfo
import dev.lazyremote.protocol.MonitorList
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private fun monitor(index: Int, x: Int, w: Int = 1920, h: Int = 1080, primary: Boolean = index == 1) =
    MonitorInfo(index, x, 0, w, h, 100, primary)

private fun list(source: Int, vararg monitors: MonitorInfo): MonitorList {
    val left = monitors.minOf { it.x }
    val right = monitors.maxOf { it.x + it.w }
    return MonitorList(left, 0, right - left, monitors.maxOf { it.h }, source, monitors.toList())
}

private val dual = list(0, monitor(1, 0), monitor(2, 1920))
private val single = list(0, monitor(1, 0))

/** SPEC-003, "Lista e seleção de monitores" e "Exibição no cliente". */
class ScreenSelectionTest {

    @Test
    fun `com uma tela o seletor nao aparece e nada e enviado`() {
        val state = ScreenSelection().onMonitorList(single)
        assertFalse(state.selectorVisible)
        val (next, send) = state.request(1, enabled = true)
        assertNull(send)
        assertEquals(state, next)
    }

    @Test
    fun `com duas telas o seletor aparece`() {
        assertTrue(ScreenSelection().onMonitorList(dual).selectorVisible)
    }

    @Test
    fun `selecionar tela valida envia MonitorSelect e fica trocando ate o primeiro quadro`() {
        val state = ScreenSelection().onMonitorList(dual)
        val (pending, send) = state.request(2, enabled = true)
        assertEquals(2, send)
        assertTrue(pending.switching)

        // O host confirma a fonte e envia a nova StreamConfig; segue trocando até o quadro.
        val confirmed = pending.onMonitorList(list(2, monitor(1, 0), monitor(2, 1920)))
        assertTrue(confirmed.switching)
        assertEquals(2, confirmed.source)
        val shown = confirmed.onFrameRendered()
        assertFalse(shown.switching)
        assertEquals(2, shown.source)
        assertFalse(shown.disconnected)
    }

    @Test
    fun `selecionar a fonte atual ou a ja pedida nao envia`() {
        val state = ScreenSelection().onMonitorList(dual)
        assertNull(state.request(0, enabled = true).second)
        val (pending, _) = state.request(2, enabled = true)
        assertNull(pending.request(2, enabled = true).second)
    }

    @Test
    fun `indice fora da lista nao e enviado`() {
        assertNull(ScreenSelection().onMonitorList(dual).request(3, enabled = true).second)
        assertNull(ScreenSelection().onMonitorList(dual).request(-1, enabled = true).second)
    }

    @Test
    fun `seletor desabilitado em Reconnecting Ended e na pausa nao envia`() {
        val state = ScreenSelection().onMonitorList(dual)
        val (next, send) = state.request(2, enabled = false)
        assertNull(send)
        assertEquals(state, next)
    }

    @Test
    fun `selecao recusada pelo host deixa de esperar`() {
        // Cenário 8 da SPEC-001: o host mantém a fonte e reenvia a lista.
        val (pending, _) = ScreenSelection().onMonitorList(dual).request(2, enabled = true)
        val refused = pending.onMonitorList(dual)
        assertFalse(refused.switching)
        assertEquals(0, refused.source)
        assertFalse(refused.disconnected)
    }

    @Test
    fun `tela exibida desconectada volta ao composto com aviso`() {
        // SPEC-003 AC-24 e Cenário 12.
        val viewing = ScreenSelection().onMonitorList(list(2, monitor(1, 0), monitor(2, 1920)))
        val after = viewing.onMonitorList(single)
        assertEquals(0, after.source)
        assertTrue(after.disconnected)
        assertFalse(after.selectorVisible)
        assertFalse(after.dismissDisconnected().disconnected)
    }

    @Test
    fun `tela exibida que ainda existe na lista nova nao conta como desconectada`() {
        // Duas telas, vendo a 2; a 1 sai e a 2 vira a única: o host mostra o composto, sem aviso.
        val viewing = ScreenSelection().onMonitorList(list(2, monitor(1, 0), monitor(2, 1920)))
        val after = viewing.onMonitorList(list(0, monitor(1, 1920, primary = true)))
        assertFalse(after.disconnected)
    }

    @Test
    fun `voltar ao composto por escolha do usuario nao mostra aviso`() {
        val viewing = ScreenSelection().onMonitorList(list(2, monitor(1, 0), monitor(2, 1920)))
        val (pending, send) = viewing.request(0, enabled = true)
        assertEquals(0, send)
        val back = pending.onMonitorList(dual)
        assertFalse(back.disconnected)
        assertTrue(back.switching)
    }

    @Test
    fun `lista nova invalida indices anteriores`() {
        // SPEC-003 AC-25: com a lista reduzida, o índice 2 deixa de ser aceito.
        val state = ScreenSelection().onMonitorList(dual).onMonitorList(single)
        assertNull(state.request(2, enabled = true).second)
    }

    @Test
    fun `composto de duas telas 1920x1080 mostra o aviso de visao geral`() {
        // SPEC-003, Cenário 7: desktop 3840x1080, quadro 1920x540.
        val state = ScreenSelection().onMonitorList(dual)
        assertTrue(state.compositeBelowMinimum(1920, 540))
    }

    @Test
    fun `sem aviso quando o quadro ainda tem 1280x720 por tela`() {
        val wide = list(0, monitor(1, 0, 1280, 720), monitor(2, 1280, 1280, 720))
        assertFalse(ScreenSelection().onMonitorList(wide).compositeBelowMinimum(2560, 720))
    }

    @Test
    fun `sem aviso em tela individual ou com uma tela`() {
        val individual = ScreenSelection().onMonitorList(list(2, monitor(1, 0), monitor(2, 1920)))
        assertFalse(individual.compositeBelowMinimum(1920, 1080))
        assertFalse(ScreenSelection().onMonitorList(single).compositeBelowMinimum(1920, 1080))
    }

    @Test
    fun `sensibilidade do trackpad acompanha o desktop virtual dentro da faixa`() {
        assertEquals(1f, ScreenSelection().trackpadScale(), 0.001f)
        assertEquals(1f, ScreenSelection().onMonitorList(single).trackpadScale(), 0.001f)
        assertEquals(2f, ScreenSelection().onMonitorList(dual).trackpadScale(), 0.001f)
        val wide = list(0, monitor(1, 0, 3840), monitor(2, 3840, 3840), monitor(3, 7680, 3840))
        assertEquals(ScreenSelection.MAX_TRACKPAD_SCALE, ScreenSelection().onMonitorList(wide).trackpadScale(), 0.001f)
    }
}
