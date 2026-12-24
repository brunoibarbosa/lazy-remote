package dev.lazyremote.client

import dev.lazyremote.protocol.AuthRejectReason
import dev.lazyremote.protocol.CloseReason
import dev.lazyremote.protocol.MouseButton
import dev.lazyremote.protocol.MouseButtonEvent
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** SPEC-002 AC-16. */
class SessionMachineTest {

    private fun connecting(): SessionMachine {
        val m = SessionMachine()
        m.on(SessionEvent.AddressConfirmed("192.168.0.10:47321"))
        m.on(SessionEvent.PinConfirmed("123456"))
        return m
    }

    private fun active(): SessionMachine {
        val m = connecting()
        m.on(SessionEvent.Accepted(ByteArray(32) { 1 }))
        return m
    }

    @Test
    fun `fluxo feliz vai de Idle a Active`() {
        val m = active()
        assertEquals(SessionState.ACTIVE, m.state)
        assertEquals("192.168.0.10:47321", m.address)
        assertNotNull(m.token)
    }

    @Test
    fun `refused PIN goes back to Pairing with the reason`() {
        val reasons = listOf(AuthRejectReason.PIN_INVALID, AuthRejectReason.PIN_EXPIRED, AuthRejectReason.LOCKED_OUT)
        for (reason in reasons) {
            val m = connecting()
            m.on(SessionEvent.Rejected(reason))
            assertEquals(SessionState.PAIRING, m.state)
            assertEquals(reason, m.lastReject)
        }
    }

    @Test
    fun `network failure while connecting goes back to Idle`() {
        assertEquals(SessionState.IDLE, connecting().on(SessionEvent.ConnectionLost))
    }

    @Test
    fun `computer that cannot be used ends the attempt`() {
        for (reason in listOf(CloseReason.VERSION_INCOMPATIBLE, CloseReason.NO_COMMON_CODEC)) {
            assertEquals(SessionState.ENDED, connecting().on(SessionEvent.Ended(reason)))
        }
    }

    @Test
    fun `sessao ocupada volta para Idle`() {
        val m = SessionMachine()
        m.on(SessionEvent.AddressConfirmed("10.0.0.2:1"))
        m.on(SessionEvent.PinConfirmed("000000"))
        m.on(SessionEvent.Rejected(AuthRejectReason.SESSION_BUSY))
        assertEquals(SessionState.IDLE, m.state)
    }

    @Test
    fun `cancelar em Pairing volta para Idle e em Connecting para Pairing`() {
        val m = SessionMachine()
        m.on(SessionEvent.AddressConfirmed("10.0.0.2:1"))
        m.on(SessionEvent.Cancelled)
        assertEquals(SessionState.IDLE, m.state)
        m.on(SessionEvent.AddressConfirmed("10.0.0.2:1"))
        m.on(SessionEvent.PinConfirmed("123456"))
        m.on(SessionEvent.Cancelled)
        assertEquals(SessionState.PAIRING, m.state)
    }

    @Test
    fun `queda leva a Reconnecting e token invalido a Ended`() {
        val m = active()
        m.on(SessionEvent.ConnectionLost)
        assertEquals(SessionState.RECONNECTING, m.state)
        m.on(SessionEvent.Rejected(AuthRejectReason.TOKEN_INVALID))
        assertEquals(SessionState.ENDED, m.state)
    }

    @Test
    fun `reconexao bem-sucedida volta para Active`() {
        val m = active()
        m.on(SessionEvent.ConnectionLost)
        m.on(SessionEvent.Resumed)
        assertEquals(SessionState.ACTIVE, m.state)
    }

    /** SPEC-006 AC-6: the connection that closes after the farewell does not start a reconnection. */
    @Test
    fun `session ended by the computer forgets the token and stays ended`() {
        for (reason in listOf(CloseReason.ENDED_BY_HOST, CloseReason.HOST_SHUTDOWN)) {
            val m = active()
            m.on(SessionEvent.Ended(reason))
            m.on(SessionEvent.ConnectionLost)
            assertEquals(SessionState.ENDED, m.state)
            assertNull(m.token)
        }
    }

    @Test
    fun `computador diferente volta para Idle sem token`() {
        val connecting = SessionMachine()
        connecting.on(SessionEvent.AddressConfirmed("10.0.0.2:1"))
        connecting.on(SessionEvent.PinConfirmed("123456"))
        connecting.on(SessionEvent.FingerprintMismatch)
        assertEquals(SessionState.IDLE, connecting.state)

        val reconnecting = active()
        reconnecting.on(SessionEvent.ConnectionLost)
        reconnecting.on(SessionEvent.FingerprintMismatch)
        assertEquals(SessionState.IDLE, reconnecting.state)
        assertNull(reconnecting.token)

        val active = active()
        active.on(SessionEvent.FingerprintMismatch)
        assertEquals(SessionState.ACTIVE, active.state)
    }

    @Test
    fun `reset volta ao inicio e esquece endereco e token`() {
        val m = active()
        m.reset()
        assertEquals(SessionState.IDLE, m.state)
        assertNull(m.address)
        assertNull(m.token)
        assertNull(m.lastReject)
    }
}

/** SPEC-002 AC-11. */
class ReconnectPolicyTest {

    @Test
    fun `politica padrao cabe na janela de 30 s`() {
        val p = ReconnectPolicy()
        assertEquals(29_500, p.totalMs())
        assertTrue(p.totalMs() <= p.windowMs)
    }

    @Test
    fun `politica que excede a janela e recusada`() {
        assertThrows<IllegalArgumentException> {
            ReconnectPolicy(delaysMs = listOf(10_000, 10_000, 10_000), attemptTimeoutMs = 5_000, windowMs = 30_000)
        }
    }
}

class CoordinatesTest {

    private val viewport = Rect(0f, 0f, 1080f, 607.5f) // 16:9 numa tela de 1080 de largura
    private val frameW = 1920
    private val frameH = 1080

    @Test
    fun `toque fora do video e descartado`() {
        assertNull(touchToFrame(-1f, 10f, viewport, Camera(), frameW, frameH))
        assertNull(touchToFrame(10f, 700f, viewport, Camera(), frameW, frameH))
    }

    @Test
    fun `centro e cantos mapeiam para o quadro`() {
        val center = touchToFrame(540f, 303.75f, viewport, Camera(), frameW, frameH)
        assertNotNull(center)
        assertEquals(960f, center.x, 1f)
        assertEquals(540f, center.y, 1f)

        val topLeft = touchToFrame(0f, 0f, viewport, Camera(), frameW, frameH)!!
        assertEquals(0f, topLeft.x, 0.01f)
        assertEquals(0f, topLeft.y, 0.01f)
    }

    @Test
    fun `erro de mapeamento fica abaixo de 5 px por toque de 1 px`() {
        val a = touchToFrame(500f, 300f, viewport, Camera(), frameW, frameH)!!
        val b = touchToFrame(501f, 300f, viewport, Camera(), frameW, frameH)!!
        val delta = abs(a.x - b.x)
        assertTrue(delta < 5f, "delta de $delta px excede a precisão de FR-003")
    }

    @Test
    fun `zoom dobra a resolucao visivel e respeita o deslocamento`() {
        val zoomed = touchToFrame(540f, 303.75f, viewport, Camera(zoom = 2f), frameW, frameH)!!
        assertEquals(480f, zoomed.x, 1f)

        val panned = touchToFrame(0f, 0f, viewport, Camera(zoom = 2f, panX = 200f, panY = 100f), frameW, frameH)!!
        assertEquals(200f, panned.x, 1f)
        assertEquals(100f, panned.y, 1f)
    }

    @Test
    fun `zoom fora do intervalo e recusado`() {
        assertThrows<IllegalArgumentException> { Camera(zoom = 5f) }
        assertThrows<IllegalArgumentException> { Camera(zoom = 0.5f) }
    }
}

class InputQueueTest {

    @Test
    fun `seq comeca em 1 e cresce de 1 em 1`() {
        val q = InputQueue()
        val a = q.enqueue { MouseButtonEvent(it, MouseButton.LEFT, true) }
        val b = q.enqueue { MouseButtonEvent(it, MouseButton.LEFT, false) }
        assertEquals(1, a.seq)
        assertEquals(2, b.seq)
        assertEquals(2, q.pendingCount())
    }

    @Test
    fun `ack cumulativo remove pendentes conhecidos`() {
        val q = InputQueue()
        repeat(4) { q.enqueue { seq -> MouseButtonEvent(seq, MouseButton.LEFT, true) } }
        q.onAck(2)
        assertEquals(2, q.pendingCount())
        assertEquals(4, q.lastEnqueuedSeq())
    }

    /** SPEC-002 AC-11. */
    @Test
    fun `descarte devolve todos os nao confirmados e limpa`() {
        val q = InputQueue()
        repeat(3) { q.enqueue { seq -> MouseButtonEvent(seq, MouseButton.LEFT, true) } }
        q.onAck(1)
        val discarded = q.discardUnconfirmed()
        assertEquals(listOf(2L, 3L), discarded.map { it.seq })
        assertEquals(0, q.pendingCount())
    }

    @Test
    fun `nova conexao reinicia seq em 1`() {
        val q = InputQueue()
        q.enqueue { seq -> MouseButtonEvent(seq, MouseButton.LEFT, true) }
        q.resetForNewConnection()
        val first = q.enqueue { seq -> MouseButtonEvent(seq, MouseButton.LEFT, true) }
        assertEquals(1, first.seq)
    }
}
