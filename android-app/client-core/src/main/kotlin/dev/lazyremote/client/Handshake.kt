package dev.lazyremote.client

import dev.lazyremote.protocol.AuthRejected
import dev.lazyremote.protocol.Close
import dev.lazyremote.protocol.CloseReason
import dev.lazyremote.protocol.Codec
import dev.lazyremote.protocol.Hello
import dev.lazyremote.protocol.Message
import dev.lazyremote.protocol.PROTOCOL_VERSION
import dev.lazyremote.protocol.Ping
import dev.lazyremote.protocol.Pong
import dev.lazyremote.protocol.ProtocolException
import dev.lazyremote.protocol.Role
import dev.lazyremote.protocol.SessionAccepted
import java.io.IOException

/** How the opening of a connection ended. */
sealed interface Handshake {
    class Reply(val message: Message) : Handshake
    class Incompatible(val reason: CloseReason) : Handshake

    /** Whether the computer decided on the request, which settles a PIN sent with it. */
    fun answersPin(): Boolean = this is Reply && (message is SessionAccepted || message is AuthRejected)

    /** Whether this settles an attempt to come back; `replaced` and answers out of turn call for another one. */
    fun isDefinitive(): Boolean = when (this) {
        is Incompatible -> true
        is Reply -> answersPin() || (message is Close && message.reason != CloseReason.REPLACED)
    }
}

/**
 * Hello, protocol version and video formats, and then [request], which opens or resumes the session.
 * [beforeRequest] runs right before it leaves. Blocking: [receive] reads the next message, null at the end. The answer
 * to a `Ping` carries the time of [nowUs].
 */
fun handshake(
    send: (Message) -> Unit,
    receive: () -> Message?,
    codecs: Set<Codec>,
    request: Message,
    nowUs: () -> Long,
    beforeRequest: () -> Unit = {},
): Handshake {
    send(Hello(PROTOCOL_VERSION, Role.CLIENT, codecs.toList()))
    val first = receive() ?: throw IOException("connection closed before Hello")
    if (first is Close) return Handshake.Reply(first)
    val hello = first as? Hello ?: throw ProtocolException("the computer did not send Hello")
    if (hello.version != PROTOCOL_VERSION) return Handshake.Incompatible(CloseReason.VERSION_INCOMPATIBLE)
    if (hello.codecs.none { it in codecs }) return Handshake.Incompatible(CloseReason.NO_COMMON_CODEC)
    beforeRequest()
    send(request)
    while (true) {
        when (val message = receive() ?: throw IOException("connection closed during authentication")) {
            is Ping -> send(Pong(message.sentUs, nowUs()))
            is Pong -> Unit
            else -> return Handshake.Reply(message)
        }
    }
}
