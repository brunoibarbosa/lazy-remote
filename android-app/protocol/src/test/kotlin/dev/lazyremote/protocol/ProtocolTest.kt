package dev.lazyremote.protocol

import java.io.ByteArrayInputStream
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ProtocolTest {

    @Test
    fun `Hello do cliente tem vetor dourado`() {
        val bytes = encode(Hello(PROTOCOL_VERSION, Role.CLIENT, listOf(Codec.JPEG)))
        assertContentEquals(
            byteArrayOf(0x01, 0, 0, 0, 0, 5, 0, 4, 2, 1, 2),
            bytes,
        )
    }

    /** SPEC-001 AC-19: a host that offers something new still offers what this version knows. */
    @Test
    fun `an unknown codec in the hello is ignored`() {
        val payload = byteArrayOf(0, PROTOCOL_VERSION.toByte(), 1, 3, 9, 2, 1)
        assertEquals(
            Hello(PROTOCOL_VERSION, Role.HOST, listOf(Codec.JPEG, Codec.H264)),
            decodePayload(MsgType.HELLO, payload),
        )
    }

    @Test
    fun `mensagens de ida e volta preservam conteudo`() {
        val token = ByteArray(TOKEN_LENGTH) { (it * 7).toByte() }
        val messages = listOf(
            Hello(PROTOCOL_VERSION, Role.HOST, listOf(Codec.H264, Codec.JPEG)),
            PairRequest("123456", "Celular pessoal"),
            ResumeRequest(token),
            AuthorizedRequest,
            SessionAccepted(token, 1000, 3000, 30000, authorized = true, computerName = "NOTEBOOK-SALÃO"),
            AuthRejected(AuthRejectReason.LOCKED_OUT, 4500),
            Close(CloseReason.ENDED_BY_HOST),
            Ping(123456789L),
            Pong(1L, 2L),
            StreamConfig(7L, Codec.JPEG, 1920, 1080, 1920, 1080, 30),
            VideoFrame(7L, 99L, true, byteArrayOf(1, 2, 3)),
            KeyframeRequest,
            CursorPosition(7L, 10, 20, true),
            VideoState(VideoState.STREAMING),
            VideoPause,
            VideoResume,
            MonitorList(
                -2560, -300, 4480, 1440, 2,
                listOf(
                    MonitorInfo(1, 0, 0, 1920, 1080, 100, true),
                    MonitorInfo(2, -2560, -300, 2560, 1440, 150, false),
                ),
            ),
            MonitorSelect(255),
            MouseMoveRelative(1, -10, 20),
            MouseMoveAbsolute(2, 7L, 100, 200),
            MouseButtonEvent(3, MouseButton.FORWARD, true),
            MouseWheel(4, WheelAxis.VERTICAL, -120),
            KeyEvent(5, 0x10, true),
            Text(6, "olá, mundo"),
            ReleaseAll(7),
            KeyPosition(8, 0xE01D, true),
            InputAck(8, 123456L),
            InputRejected(9, InputRejectReason.STALE_CONFIG),
        )
        for (msg in messages) {
            val decoded = FrameReader(ByteArrayInputStream(encode(msg))).read()
            assertEquals(msg, decoded, "round trip de ${msg::class.simpleName}")
        }
    }

    @Test
    fun `MonitorList fora do dominio e recusada na construcao`() {
        val one = MonitorInfo(1, 0, 0, 1920, 1080, 100, true)
        assertThrows<ProtocolException> { MonitorList(0, 0, 1920, 1080, 0, emptyList()) }
        assertThrows<ProtocolException> { MonitorList(0, 0, 1920, 1080, 2, listOf(one)) }
        assertThrows<ProtocolException> { MonitorList(0, 0, 1920, 1080, 0, listOf(one, one)) }
        assertThrows<ProtocolException> { MonitorSelect(256) }
    }

    @Test
    fun `MonitorSelect nao e evento de entrada`() {
        val msg: Message = MonitorSelect(1)
        assertTrue(msg !is InputMessage)
    }

    @Test
    fun `leitor retorna null no fim limpo`() {
        assertNull(FrameReader(ByteArrayInputStream(ByteArray(0))).read())
    }

    @Test
    fun `flags reservadas nao zero sao erro`() {
        val frame = encode(Close(CloseReason.ENDED_BY_CLIENT))
        frame[1] = 1
        assertThrows<ProtocolException> { FrameReader(ByteArrayInputStream(frame)).read() }
    }

    @Test
    fun `payload acima do limite e erro`() {
        val header = byteArrayOf(0x06, 0, 0x00, 0x40, 0x00, 0x01) // 4 MiB + 1
        assertThrows<ProtocolException> { FrameReader(ByteArrayInputStream(header)).read() }
    }

    @Test
    fun `cabecalho truncado e erro e payload truncado tambem`() {
        assertThrows<ProtocolException> { FrameReader(ByteArrayInputStream(byteArrayOf(0x06))).read() }
        assertThrows<java.io.EOFException> {
            FrameReader(ByteArrayInputStream(byteArrayOf(0x06, 0, 0, 0, 0, 2, 1))).read()
        }
    }

    @Test
    fun `texto UTF-8 invalido e erro`() {
        // Text(seq=1) com str16 de 1 byte 0xff.
        val payload = byteArrayOf(0, 0, 0, 1, 0, 1, 0xff.toByte())
        assertThrows<ProtocolException> { decodePayload(MsgType.TEXT, payload) }
    }

    @Test
    fun `tipo desconhecido e erro`() {
        assertThrows<ProtocolException> { decodePayload(0x7f, ByteArray(0)) }
    }

    @Test
    fun `bytes extras no payload sao erro`() {
        // Close tem exatamente 1 byte.
        assertThrows<ProtocolException> { decodePayload(MsgType.CLOSE, byteArrayOf(1, 2)) }
    }

    @Test
    fun `PIN invalido e recusado na construcao`() {
        assertThrows<IllegalArgumentException> { PairRequest("12ab56", "") }
        assertTrue(PairRequest("000000", "").pin == "000000")
    }

    /** SPEC-011 AC-11: the limit is in bytes, and the vectors cover the refusal by the reader. */
    @Test
    fun `a phone name longer than 64 bytes is refused`() {
        val name = "ã".repeat(32)
        assertEquals(name, PairRequest("123456", name).phoneName)
        assertThrows<IllegalArgumentException> { PairRequest("123456", name + "a") }
    }
}
