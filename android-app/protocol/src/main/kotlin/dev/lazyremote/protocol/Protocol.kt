package dev.lazyremote.protocol

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

// Contrato binário de docs/specs/SPEC-001-session-protocol.md.

const val PROTOCOL_VERSION: Int = 4
const val PIN_LENGTH: Int = 6
const val TOKEN_LENGTH: Int = 32
const val HEADER_SIZE: Int = 6
const val MAX_PAYLOAD_SIZE: Int = 4 * 1024 * 1024
const val MAX_TEXT_BYTES: Int = 1024
const val MAX_PHONE_NAME_BYTES: Int = 64
const val MAX_COMPUTER_NAME_BYTES: Int = 64
const val MONITOR_LIST_HEADER_SIZE: Int = 14
const val MONITOR_ENTRY_SIZE: Int = 16

/** Valor de `source` em `MonitorList`/`MonitorSelect` para o modo composto (todas as telas). */
const val SOURCE_COMPOSITE: Int = 0

/** Erro de protocolo: quadro malformado, campo inválido ou mensagem inesperada. */
open class ProtocolException(message: String) : Exception(message)

/** O stream acabou no meio de um cabeçalho: pode ser queda do enlace. */
class TruncatedFrameException(message: String) : ProtocolException(message)

enum class Role(val code: Int) {
    HOST(1),
    CLIENT(2);

    companion object {
        fun fromCode(code: Int): Role = entries.firstOrNull { it.code == code }
            ?: throw ProtocolException("papel inválido: $code")
    }
}

enum class Codec(val code: Int) {
    H264(1),
    JPEG(2);

    companion object {
        /** The codec with this code, or null when this version does not know it. */
        fun find(code: Int): Codec? = entries.firstOrNull { it.code == code }

        fun fromCode(code: Int): Codec = find(code) ?: throw ProtocolException("codec inválido: $code")
    }
}

enum class AuthRejectReason(val code: Int) {
    PIN_INVALID(1),
    PIN_EXPIRED(2),
    LOCKED_OUT(3),
    SESSION_BUSY(4),
    TOKEN_INVALID(5),
    PIN_REQUIRED(6);

    companion object {
        fun fromCode(code: Int): AuthRejectReason = entries.firstOrNull { it.code == code }
            ?: throw ProtocolException("motivo de autenticação inválido: $code")
    }
}

enum class CloseReason(val code: Int) {
    ENDED_BY_CLIENT(1),
    ENDED_BY_HOST(2),
    HOST_SHUTDOWN(3),
    PROTOCOL_ERROR(4),
    VERSION_INCOMPATIBLE(5),
    NO_COMMON_CODEC(6),
    REPLACED(7);

    companion object {
        fun fromCode(code: Int): CloseReason = entries.firstOrNull { it.code == code }
            ?: throw ProtocolException("motivo de encerramento inválido: $code")
    }
}

enum class MouseButton(val code: Int) {
    LEFT(1),
    RIGHT(2),
    MIDDLE(3),
    BACK(4),
    FORWARD(5);

    companion object {
        fun fromCode(code: Int): MouseButton = entries.firstOrNull { it.code == code }
            ?: throw ProtocolException("botão inválido: $code")
    }
}

enum class WheelAxis(val code: Int) {
    VERTICAL(0),
    HORIZONTAL(1);

    companion object {
        fun fromCode(code: Int): WheelAxis = entries.firstOrNull { it.code == code }
            ?: throw ProtocolException("eixo inválido: $code")
    }
}

enum class InputRejectReason(val code: Int) {
    OUT_OF_RANGE(1),
    UNKNOWN_KEY(2),
    STALE_CONFIG(3),
    INVALID_TEXT(4);

    companion object {
        fun fromCode(code: Int): InputRejectReason = entries.firstOrNull { it.code == code }
            ?: throw ProtocolException("motivo de rejeição inválido: $code")
    }
}

/** Tipos de mensagem da SPEC-001. */
object MsgType {
    const val HELLO = 0x01
    const val PAIR_REQUEST = 0x02
    const val RESUME_REQUEST = 0x03
    const val SESSION_ACCEPTED = 0x04
    const val AUTH_REJECTED = 0x05
    const val CLOSE = 0x06
    const val AUTHORIZED_REQUEST = 0x07

    const val PING = 0x20
    const val PONG = 0x21

    const val STREAM_CONFIG = 0x30
    const val VIDEO_FRAME = 0x31
    const val KEYFRAME_REQUEST = 0x32
    const val CURSOR_POSITION = 0x33
    const val VIDEO_STATE = 0x34
    const val VIDEO_PAUSE = 0x35
    const val VIDEO_RESUME = 0x36
    const val MONITOR_LIST = 0x37
    const val MONITOR_SELECT = 0x38

    const val MOUSE_MOVE_RELATIVE = 0x40
    const val MOUSE_MOVE_ABSOLUTE = 0x41
    const val MOUSE_BUTTON = 0x42
    const val MOUSE_WHEEL = 0x43
    const val KEY = 0x44
    const val TEXT = 0x45
    const val RELEASE_ALL = 0x46
    const val INPUT_ACK = 0x47
    const val INPUT_REJECTED = 0x48
    const val KEY_POSITION = 0x49
}

sealed interface Message {
    val type: Int
}

data class Hello(val version: Int, val role: Role, val codecs: List<Codec>) : Message {
    override val type: Int get() = MsgType.HELLO
}

/** [phoneName] is how the computer shows this phone; it may be empty. */
data class PairRequest(val pin: String, val phoneName: String) : Message {
    override val type: Int get() = MsgType.PAIR_REQUEST

    init {
        require(pin.length == PIN_LENGTH && pin.all { it in '0'..'9' }) { "PIN deve ter 6 dígitos" }
        require(phoneName.toByteArray(StandardCharsets.UTF_8).size <= MAX_PHONE_NAME_BYTES) { "nome do celular longo demais" }
    }
}

class ResumeRequest(val token: ByteArray) : Message {
    override val type: Int get() = MsgType.RESUME_REQUEST

    init {
        require(token.size == TOKEN_LENGTH) { "token deve ter $TOKEN_LENGTH bytes" }
    }

    override fun equals(other: Any?): Boolean = other is ResumeRequest && token.contentEquals(other.token)
    override fun hashCode(): Int = token.contentHashCode()
}

/** Asks to enter with the key shown in the TLS connection, without a PIN. */
data object AuthorizedRequest : Message {
    override val type: Int get() = MsgType.AUTHORIZED_REQUEST
}

/**
 * [authorized] tells whether this phone may enter without a PIN next time. [computerName] is what the computer is
 * called, of at most [MAX_COMPUTER_NAME_BYTES] and maybe empty; it is only for showing (SPEC-012).
 */
class SessionAccepted(
    val token: ByteArray,
    val heartbeatMs: Int,
    val timeoutMs: Int,
    val reconnectWindowMs: Long,
    val authorized: Boolean,
    val computerName: String,
) : Message {
    override val type: Int get() = MsgType.SESSION_ACCEPTED

    override fun equals(other: Any?): Boolean =
        other is SessionAccepted &&
            token.contentEquals(other.token) &&
            heartbeatMs == other.heartbeatMs &&
            timeoutMs == other.timeoutMs &&
            reconnectWindowMs == other.reconnectWindowMs &&
            authorized == other.authorized &&
            computerName == other.computerName

    override fun hashCode(): Int {
        var result = token.contentHashCode()
        result = 31 * result + heartbeatMs
        result = 31 * result + timeoutMs
        result = 31 * result + reconnectWindowMs.toInt()
        result = 31 * result + authorized.hashCode()
        result = 31 * result + computerName.hashCode()
        return result
    }
}

data class AuthRejected(val reason: AuthRejectReason, val retryAfterMs: Long) : Message {
    override val type: Int get() = MsgType.AUTH_REJECTED
}

data class Close(val reason: CloseReason) : Message {
    override val type: Int get() = MsgType.CLOSE
}

data class Ping(val sentUs: Long) : Message {
    override val type: Int get() = MsgType.PING
}

data class Pong(val echoUs: Long, val responderUs: Long) : Message {
    override val type: Int get() = MsgType.PONG
}

data class StreamConfig(
    val configId: Long,
    val codec: Codec,
    val frameW: Int,
    val frameH: Int,
    val desktopW: Int,
    val desktopH: Int,
    val targetFps: Int,
) : Message {
    override val type: Int get() = MsgType.STREAM_CONFIG
}

class VideoFrame(
    val configId: Long,
    val captureUs: Long,
    val keyframe: Boolean,
    val data: ByteArray,
) : Message {
    override val type: Int get() = MsgType.VIDEO_FRAME

    override fun equals(other: Any?): Boolean =
        other is VideoFrame &&
            configId == other.configId &&
            captureUs == other.captureUs &&
            keyframe == other.keyframe &&
            data.contentEquals(other.data)

    override fun hashCode(): Int {
        var result = configId.hashCode()
        result = 31 * result + captureUs.hashCode()
        result = 31 * result + keyframe.hashCode()
        result = 31 * result + data.contentHashCode()
        return result
    }
}

data object KeyframeRequest : Message {
    override val type: Int get() = MsgType.KEYFRAME_REQUEST
}

data class CursorPosition(val configId: Long, val x: Int, val y: Int, val visible: Boolean) : Message {
    override val type: Int get() = MsgType.CURSOR_POSITION
}

data class VideoState(val state: Int) : Message {
    override val type: Int get() = MsgType.VIDEO_STATE

    companion object {
        const val STREAMING = 1
        const val PAUSED = 2
        const val PROTECTED_SCREEN = 3
        const val CAPTURE_FAILED = 4
    }
}

data object VideoPause : Message {
    override val type: Int get() = MsgType.VIDEO_PAUSE
}

data object VideoResume : Message {
    override val type: Int get() = MsgType.VIDEO_RESUME
}

/** Uma tela de `MonitorList`, em pixels físicos do desktop virtual. */
data class MonitorInfo(
    val index: Int,
    val x: Int,
    val y: Int,
    val w: Int,
    val h: Int,
    val scale: Int,
    val primary: Boolean,
)

/**
 * Geometria do desktop virtual, telas e fonte efetiva. `source` é [SOURCE_COMPOSITE] ou o
 * `index` de uma das telas.
 */
data class MonitorList(
    val virtualX: Int,
    val virtualY: Int,
    val virtualW: Int,
    val virtualH: Int,
    val source: Int,
    val monitors: List<MonitorInfo>,
) : Message {
    override val type: Int get() = MsgType.MONITOR_LIST

    init {
        validateMonitorList(source, monitors)
    }
}

/** Escolha da fonte de captura. Não é evento de entrada: não tem `seq` nem `InputAck`. */
data class MonitorSelect(val source: Int) : Message {
    override val type: Int get() = MsgType.MONITOR_SELECT

    init {
        if (source !in 0..0xff) throw ProtocolException("source fora de u8: $source")
    }
}

private fun validateMonitorList(source: Int, monitors: List<MonitorInfo>) {
    val count = monitors.size
    if (count == 0) throw ProtocolException("MonitorList sem telas")
    if (count > 0xff) throw ProtocolException("MonitorList com mais de 255 telas: $count")
    val seen = HashSet<Int>()
    for (m in monitors) {
        if (m.index !in 1..count) throw ProtocolException("índice de tela fora de 1..$count: ${m.index}")
        if (!seen.add(m.index)) throw ProtocolException("índice de tela repetido: ${m.index}")
    }
    if (source !in 0..count) throw ProtocolException("source fora de 0..$count: $source")
}

sealed interface InputMessage : Message {
    val seq: Long
}

data class MouseMoveRelative(override val seq: Long, val dx: Short, val dy: Short) : InputMessage {
    override val type: Int get() = MsgType.MOUSE_MOVE_RELATIVE
}

data class MouseMoveAbsolute(override val seq: Long, val configId: Long, val x: Int, val y: Int) : InputMessage {
    override val type: Int get() = MsgType.MOUSE_MOVE_ABSOLUTE
}

data class MouseButtonEvent(override val seq: Long, val button: MouseButton, val pressed: Boolean) : InputMessage {
    override val type: Int get() = MsgType.MOUSE_BUTTON
}

data class MouseWheel(override val seq: Long, val axis: WheelAxis, val delta: Short) : InputMessage {
    override val type: Int get() = MsgType.MOUSE_WHEEL
}

data class KeyEvent(override val seq: Long, val key: Int, val pressed: Boolean) : InputMessage {
    override val type: Int get() = MsgType.KEY
}

data class Text(override val seq: Long, val text: String) : InputMessage {
    override val type: Int get() = MsgType.TEXT
}

data class ReleaseAll(override val seq: Long) : InputMessage {
    override val type: Int get() = MsgType.RELEASE_ALL
}

/** A key of a physical keyboard, by its position in the format of Windows. */
data class KeyPosition(override val seq: Long, val position: Int, val pressed: Boolean) : InputMessage {
    override val type: Int get() = MsgType.KEY_POSITION
}

data class InputAck(val lastSeq: Long, val appliedUs: Long) : Message {
    override val type: Int get() = MsgType.INPUT_ACK
}

data class InputRejected(val seq: Long, val reason: InputRejectReason) : Message {
    override val type: Int get() = MsgType.INPUT_REJECTED
}

/** Codifica uma mensagem completa (cabeçalho + payload). */
fun encode(msg: Message): ByteArray {
    val payload = encodePayload(msg)
    if (payload.size > MAX_PAYLOAD_SIZE) throw ProtocolException("payload grande demais: ${payload.size}")
    val out = ByteArray(HEADER_SIZE + payload.size)
    out[0] = msg.type.toByte()
    out[1] = 0
    out[2] = (payload.size ushr 24).toByte()
    out[3] = (payload.size ushr 16).toByte()
    out[4] = (payload.size ushr 8).toByte()
    out[5] = payload.size.toByte()
    payload.copyInto(out, HEADER_SIZE)
    return out
}

fun encodePayload(msg: Message): ByteArray {
    val w = Writer()
    when (msg) {
        is Hello -> {
            w.u16(msg.version)
            w.u8(msg.role.code)
            w.u8(msg.codecs.size)
            msg.codecs.forEach { w.u8(it.code) }
        }
        is PairRequest -> {
            w.bytes(msg.pin.toByteArray(StandardCharsets.US_ASCII))
            w.str16(msg.phoneName)
        }
        is ResumeRequest -> w.bytes(msg.token)
        AuthorizedRequest -> Unit
        is SessionAccepted -> {
            w.bytes(msg.token)
            w.u16(msg.heartbeatMs)
            w.u16(msg.timeoutMs)
            w.u32(msg.reconnectWindowMs)
            w.u8(if (msg.authorized) 1 else 0)
            w.str16(msg.computerName)
        }
        is AuthRejected -> {
            w.u8(msg.reason.code)
            w.u32(msg.retryAfterMs)
        }
        is Close -> w.u8(msg.reason.code)
        is Ping -> w.u64(msg.sentUs)
        is Pong -> {
            w.u64(msg.echoUs)
            w.u64(msg.responderUs)
        }
        is StreamConfig -> {
            w.u32(msg.configId)
            w.u8(msg.codec.code)
            w.u16(msg.frameW)
            w.u16(msg.frameH)
            w.u16(msg.desktopW)
            w.u16(msg.desktopH)
            w.u8(msg.targetFps)
        }
        is VideoFrame -> {
            w.u32(msg.configId)
            w.u64(msg.captureUs)
            w.u8(if (msg.keyframe) 1 else 0)
            w.bytes(msg.data)
        }
        KeyframeRequest -> Unit
        is CursorPosition -> {
            w.u32(msg.configId)
            w.i32(msg.x)
            w.i32(msg.y)
            w.u8(if (msg.visible) 1 else 0)
        }
        is VideoState -> w.u8(msg.state)
        VideoPause, VideoResume -> Unit
        is MonitorList -> {
            w.i32(msg.virtualX)
            w.i32(msg.virtualY)
            w.u16(msg.virtualW)
            w.u16(msg.virtualH)
            w.u8(msg.monitors.size)
            w.u8(msg.source)
            for (m in msg.monitors) {
                w.u8(m.index)
                w.i32(m.x)
                w.i32(m.y)
                w.u16(m.w)
                w.u16(m.h)
                w.u16(m.scale)
                w.u8(if (m.primary) 1 else 0)
            }
        }
        is MonitorSelect -> w.u8(msg.source)
        is MouseMoveRelative -> {
            w.u32(msg.seq)
            w.i16(msg.dx)
            w.i16(msg.dy)
        }
        is MouseMoveAbsolute -> {
            w.u32(msg.seq)
            w.u32(msg.configId)
            w.u16(msg.x)
            w.u16(msg.y)
        }
        is MouseButtonEvent -> {
            w.u32(msg.seq)
            w.u8(msg.button.code)
            w.u8(if (msg.pressed) 1 else 0)
        }
        is MouseWheel -> {
            w.u32(msg.seq)
            w.u8(msg.axis.code)
            w.i16(msg.delta)
        }
        is KeyEvent -> {
            w.u32(msg.seq)
            w.u16(msg.key)
            w.u8(if (msg.pressed) 1 else 0)
        }
        is Text -> {
            w.u32(msg.seq)
            w.str16(msg.text)
        }
        is ReleaseAll -> w.u32(msg.seq)
        is KeyPosition -> {
            w.u32(msg.seq)
            w.u16(msg.position)
            w.u8(if (msg.pressed) 1 else 0)
        }
        is InputAck -> {
            w.u32(msg.lastSeq)
            w.u64(msg.appliedUs)
        }
        is InputRejected -> {
            w.u32(msg.seq)
            w.u8(msg.reason.code)
        }
    }
    return w.toByteArray()
}

/** Decodifica o payload de um quadro já validado. */
fun decodePayload(type: Int, payload: ByteArray): Message {
    val r = Reader(payload)
    val msg: Message = when (type) {
        MsgType.HELLO -> {
            val version = r.u16()
            val role = Role.fromCode(r.u8())
            val count = r.u8()
            // The host may offer a codec newer than this version: only the ones both know matter.
            val codecs = List(count) { r.u8() }.mapNotNull(Codec::find)
            Hello(version, role, codecs)
        }
        MsgType.PAIR_REQUEST -> {
            val pin = String(r.bytes(PIN_LENGTH), StandardCharsets.US_ASCII)
            if (!pin.all { it in '0'..'9' }) throw ProtocolException("PIN contém byte não decimal")
            PairRequest(pin, r.str16(MAX_PHONE_NAME_BYTES))
        }
        MsgType.AUTHORIZED_REQUEST -> AuthorizedRequest
        MsgType.RESUME_REQUEST -> {
            val token = r.bytes(TOKEN_LENGTH)
            ResumeRequest(token)
        }
        MsgType.SESSION_ACCEPTED -> {
            val token = r.bytes(TOKEN_LENGTH)
            val heartbeat = r.u16()
            val timeout = r.u16()
            val window = r.u32()
            SessionAccepted(token, heartbeat, timeout, window, r.bool(), r.str16(MAX_COMPUTER_NAME_BYTES))
        }
        MsgType.AUTH_REJECTED -> {
            val reason = AuthRejectReason.fromCode(r.u8())
            val retry = r.u32()
            AuthRejected(reason, retry)
        }
        MsgType.CLOSE -> Close(CloseReason.fromCode(r.u8()))
        MsgType.PING -> Ping(r.u64())
        MsgType.PONG -> Pong(r.u64(), r.u64())
        MsgType.STREAM_CONFIG -> StreamConfig(
            configId = r.u32(),
            codec = Codec.fromCode(r.u8()),
            frameW = r.u16(),
            frameH = r.u16(),
            desktopW = r.u16(),
            desktopH = r.u16(),
            targetFps = r.u8(),
        )
        MsgType.VIDEO_FRAME -> {
            val configId = r.u32()
            val captureUs = r.u64()
            val keyframe = when (r.u8()) {
                0 -> false
                1 -> true
                else -> throw ProtocolException("keyframe inválido")
            }
            VideoFrame(configId, captureUs, keyframe, r.rest())
        }
        MsgType.KEYFRAME_REQUEST -> KeyframeRequest
        MsgType.CURSOR_POSITION -> {
            val configId = r.u32()
            val x = r.i32()
            val y = r.i32()
            val visible = r.bool()
            CursorPosition(configId, x, y, visible)
        }
        MsgType.VIDEO_STATE -> {
            val state = r.u8()
            if (state !in VideoState.STREAMING..VideoState.CAPTURE_FAILED) {
                throw ProtocolException("estado de vídeo inválido: $state")
            }
            VideoState(state)
        }
        MsgType.VIDEO_PAUSE -> VideoPause
        MsgType.VIDEO_RESUME -> VideoResume
        MsgType.MONITOR_LIST -> {
            if (payload.size < MONITOR_LIST_HEADER_SIZE) throw ProtocolException("MonitorList truncada")
            val virtualX = r.i32()
            val virtualY = r.i32()
            val virtualW = r.u16()
            val virtualH = r.u16()
            val count = r.u8()
            val source = r.u8()
            if (payload.size != MONITOR_LIST_HEADER_SIZE + MONITOR_ENTRY_SIZE * count) {
                throw ProtocolException("MonitorList com $count telas e payload de ${payload.size} bytes")
            }
            val monitors = List(count) {
                MonitorInfo(
                    index = r.u8(),
                    x = r.i32(),
                    y = r.i32(),
                    w = r.u16(),
                    h = r.u16(),
                    scale = r.u16(),
                    primary = r.bool(),
                )
            }
            MonitorList(virtualX, virtualY, virtualW, virtualH, source, monitors)
        }
        MsgType.MONITOR_SELECT -> MonitorSelect(r.u8())
        MsgType.MOUSE_MOVE_RELATIVE -> {
            val seq = r.u32()
            MouseMoveRelative(seq, r.i16(), r.i16())
        }
        MsgType.MOUSE_MOVE_ABSOLUTE -> {
            val seq = r.u32()
            MouseMoveAbsolute(seq, r.u32(), r.u16(), r.u16())
        }
        MsgType.MOUSE_BUTTON -> {
            val seq = r.u32()
            MouseButtonEvent(seq, MouseButton.fromCode(r.u8()), r.bool())
        }
        MsgType.MOUSE_WHEEL -> {
            val seq = r.u32()
            MouseWheel(seq, WheelAxis.fromCode(r.u8()), r.i16())
        }
        MsgType.KEY -> {
            val seq = r.u32()
            KeyEvent(seq, r.u16(), r.bool())
        }
        MsgType.TEXT -> {
            val seq = r.u32()
            Text(seq, r.str16())
        }
        MsgType.RELEASE_ALL -> ReleaseAll(r.u32())
        MsgType.KEY_POSITION -> {
            val seq = r.u32()
            KeyPosition(seq, r.u16(), r.bool())
        }
        MsgType.INPUT_ACK -> {
            val lastSeq = r.u32()
            val applied = r.u64()
            InputAck(lastSeq, applied)
        }
        MsgType.INPUT_REJECTED -> {
            val seq = r.u32()
            InputRejected(seq, InputRejectReason.fromCode(r.u8()))
        }
        else -> throw ProtocolException("tipo de mensagem desconhecido: 0x%02x".format(type))
    }
    r.expectEnd()
    return msg
}

/** Lê quadros de um stream, validando cabeçalho e limites. */
class FrameReader(private val input: InputStream) {
    /** Retorna null no fim limpo do stream. */
    fun read(): Message? {
        val header = ByteArray(HEADER_SIZE)
        var read = 0
        while (read < HEADER_SIZE) {
            val n = input.read(header, read, HEADER_SIZE - read)
            if (n < 0) {
                if (read == 0) return null
                throw TruncatedFrameException("cabeçalho truncado")
            }
            read += n
        }
        val type = header[0].toInt() and 0xff
        val flags = header[1].toInt() and 0xff
        if (flags != 0) throw ProtocolException("flags reservadas não zero: $flags")
        val length = ((header[2].toInt() and 0xff) shl 24) or
            ((header[3].toInt() and 0xff) shl 16) or
            ((header[4].toInt() and 0xff) shl 8) or
            (header[5].toInt() and 0xff)
        // A length of 2 GiB or more shows up as a negative number.
        if (length < 0 || length > MAX_PAYLOAD_SIZE) {
            throw ProtocolException("payload grande demais: ${length.toUInt()}")
        }
        val payload = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val n = input.read(payload, offset, length - offset)
            if (n < 0) throw EOFException("payload truncado")
            offset += n
        }
        return decodePayload(type, payload)
    }
}

/** Escreve quadros completos em um stream. Não é thread-safe. */
class FrameWriter(private val output: OutputStream) {
    fun write(msg: Message) {
        output.write(encode(msg))
        output.flush()
    }
}

private class Writer {
    private val out = ByteArrayOutputStream()

    fun u8(value: Int) {
        out.write(value and 0xff)
    }

    fun u16(value: Int) {
        u8(value ushr 8)
        u8(value)
    }

    fun u32(value: Long) {
        u8((value ushr 24).toInt())
        u8((value ushr 16).toInt())
        u8((value ushr 8).toInt())
        u8(value.toInt())
    }

    fun u64(value: Long) {
        u32(value ushr 32)
        u32(value and 0xffffffffL)
    }

    fun i16(value: Short) = u16(value.toInt())

    fun i32(value: Int) = u32(value.toLong() and 0xffffffffL)

    fun bytes(value: ByteArray) {
        out.write(value)
    }

    fun str16(value: String) {
        val encoded = value.toByteArray(StandardCharsets.UTF_8)
        u16(encoded.size)
        bytes(encoded)
    }

    fun toByteArray(): ByteArray = out.toByteArray()
}

private class Reader(private val payload: ByteArray) {
    private var pos = 0

    private fun need(n: Int) {
        if (pos + n > payload.size) throw ProtocolException("payload truncado")
    }

    fun u8(): Int {
        need(1)
        return payload[pos++].toInt() and 0xff
    }

    fun u16(): Int {
        need(2)
        val v = ((payload[pos].toInt() and 0xff) shl 8) or (payload[pos + 1].toInt() and 0xff)
        pos += 2
        return v
    }

    fun u32(): Long {
        need(4)
        val v = ((payload[pos].toLong() and 0xff) shl 24) or
            ((payload[pos + 1].toLong() and 0xff) shl 16) or
            ((payload[pos + 2].toLong() and 0xff) shl 8) or
            (payload[pos + 3].toLong() and 0xff)
        pos += 4
        return v
    }

    fun u64(): Long {
        val high = u32()
        val low = u32()
        return (high shl 32) or low
    }

    fun i16(): Short = u16().toShort()

    fun i32(): Int = u32().toInt()

    fun bool(): Boolean = when (u8()) {
        0 -> false
        1 -> true
        else -> throw ProtocolException("booleano inválido")
    }

    fun bytes(n: Int): ByteArray {
        need(n)
        val v = payload.copyOfRange(pos, pos + n)
        pos += n
        return v
    }

    fun str16(maxBytes: Int = 0xffff): String {
        val n = u16()
        val raw = bytes(n)
        if (n > maxBytes) throw ProtocolException("texto de $n bytes; o limite é $maxBytes")
        val decoder = StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return try {
            decoder.decode(ByteBuffer.wrap(raw)).toString()
        } catch (e: CharacterCodingException) {
            throw ProtocolException("texto UTF-8 inválido")
        }
    }

    fun rest(): ByteArray = payload.copyOfRange(pos, payload.size).also { pos = payload.size }

    fun expectEnd() {
        if (pos != payload.size) throw ProtocolException("bytes extras no payload")
    }
}

/** Utilidade para leitura big-endian, usada pelas máquinas de estado do cliente. */
fun ByteArray.asBigEndianBuffer(): ByteBuffer = ByteBuffer.wrap(this).order(ByteOrder.BIG_ENDIAN)
