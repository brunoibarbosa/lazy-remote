package dev.lazyremote.client

import dev.lazyremote.protocol.AuthRejectReason
import dev.lazyremote.protocol.AuthRejected
import dev.lazyremote.protocol.AuthorizedRequest
import dev.lazyremote.protocol.Close
import dev.lazyremote.protocol.CloseReason
import dev.lazyremote.protocol.Codec
import dev.lazyremote.protocol.Hello
import dev.lazyremote.protocol.Message
import dev.lazyremote.protocol.PROTOCOL_VERSION
import dev.lazyremote.protocol.PairRequest
import dev.lazyremote.protocol.Ping
import dev.lazyremote.protocol.Pong
import dev.lazyremote.protocol.ProtocolException
import dev.lazyremote.protocol.Role
import dev.lazyremote.protocol.SessionAccepted
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.IOException
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** The order of the messages that open a session (SPEC-001 and SPEC-002). */
class HandshakeTest {

    private val codecs = setOf(Codec.JPEG)
    private val log = mutableListOf<Any>()

    private fun run(vararg replies: Message?, request: Message = AuthorizedRequest): Handshake {
        val queue = replies.toMutableList()
        return handshake(
            send = { log += it },
            receive = { queue.removeFirstOrNull() },
            codecs = codecs,
            request = request,
            nowUs = { 7 },
            beforeRequest = { log += "request about to leave" },
        )
    }

    private fun hello(version: Int = PROTOCOL_VERSION, codec: Codec = Codec.JPEG) =
        Hello(version, Role.HOST, listOf(codec))

    @Test
    fun `the request follows the Hello of the computer`() {
        val accepted = SessionAccepted(ByteArray(32), 1000, 3000, 30_000, authorized = true, computerName = "DESKTOP")

        val result = run(hello(), accepted, request = PairRequest("123456", "phone"))

        assertEquals(accepted, assertIs<Handshake.Reply>(result).message)
        assertEquals(
            listOf<Any>(
                Hello(PROTOCOL_VERSION, Role.CLIENT, codecs.toList()),
                "request about to leave",
                PairRequest("123456", "phone"),
            ),
            log,
        )
    }

    @Test
    fun `a different version or no common video format sends no request`() {
        val newer = run(hello(version = PROTOCOL_VERSION + 1))
        val codecless = run(hello(codec = Codec.H264))

        assertEquals(CloseReason.VERSION_INCOMPATIBLE, assertIs<Handshake.Incompatible>(newer).reason)
        assertEquals(CloseReason.NO_COMMON_CODEC, assertIs<Handshake.Incompatible>(codecless).reason)
        assertFalse("request about to leave" in log)
        assertFalse(AuthorizedRequest in log)
    }

    /** SPEC-001 Cenário 2: this app says version 4, and asks nothing of a computer of version 3. */
    @Test
    fun `a computer of version 3 gets no request`() {
        val result = run(hello(version = 3))

        assertEquals(CloseReason.VERSION_INCOMPATIBLE, assertIs<Handshake.Incompatible>(result).reason)
        assertEquals(listOf<Any>(Hello(4, Role.CLIENT, codecs.toList())), log)
    }

    @Test
    fun `a Close instead of the Hello is the answer`() {
        val result = run(Close(CloseReason.HOST_SHUTDOWN))

        assertEquals(Close(CloseReason.HOST_SHUTDOWN), assertIs<Handshake.Reply>(result).message)
        assertFalse("request about to leave" in log)
    }

    @Test
    fun `a broken opening is an error`() {
        assertThrows<IOException> { run(null) }
        assertThrows<IOException> { run(hello(), null) }
        assertThrows<ProtocolException> { run(Ping(1)) }
    }

    /** SPEC-001, "Handshake de versão": a `Ping` or a `Pong` may come before the answer to the request. */
    @Test
    fun `a Ping during the authentication is answered and is not the reply`() {
        val refused = AuthRejected(AuthRejectReason.PIN_REQUIRED, 0)

        val result = run(hello(), Ping(5), Pong(1, 2), refused)

        assertEquals(refused, assertIs<Handshake.Reply>(result).message)
        assertEquals(listOf<Any>(AuthorizedRequest, Pong(5, 7)), log.takeLast(2))
    }

    /** SPEC-011 AC-14: only an answer to the request tells that the computer decided on the PIN. */
    @Test
    fun `only acceptance or refusal answers a PIN`() {
        val accepted = SessionAccepted(ByteArray(32), 1000, 3000, 30_000, authorized = false, computerName = "")

        assertTrue(Handshake.Reply(accepted).answersPin())
        assertTrue(Handshake.Reply(AuthRejected(AuthRejectReason.PIN_INVALID, 0)).answersPin())
        assertFalse(Handshake.Reply(Close(CloseReason.HOST_SHUTDOWN)).answersPin())
        assertFalse(Handshake.Incompatible(CloseReason.VERSION_INCOMPATIBLE).answersPin())
    }

    @Test
    fun `replaced and answers out of turn call for another attempt`() {
        val accepted = SessionAccepted(ByteArray(32), 1000, 3000, 30_000, authorized = false, computerName = "")

        assertTrue(Handshake.Reply(accepted).isDefinitive())
        assertTrue(Handshake.Reply(AuthRejected(AuthRejectReason.TOKEN_INVALID, 0)).isDefinitive())
        assertTrue(Handshake.Reply(Close(CloseReason.ENDED_BY_HOST)).isDefinitive())
        assertTrue(Handshake.Incompatible(CloseReason.NO_COMMON_CODEC).isDefinitive())
        assertFalse(Handshake.Reply(Close(CloseReason.REPLACED)).isDefinitive())
        assertFalse(Handshake.Reply(AuthorizedRequest).isDefinitive())
    }
}
