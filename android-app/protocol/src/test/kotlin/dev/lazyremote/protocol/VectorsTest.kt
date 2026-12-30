package dev.lazyremote.protocol

import java.io.ByteArrayInputStream
import java.io.EOFException
import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.jupiter.api.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * SPEC-001 AC-1, AC-2, AC-18 e AC-20 com os mesmos vetores do host Go (`testdata/protocol/`). Os arquivos
 * são fixos e nunca regerados a partir deste código.
 */
class VectorsTest {

    private fun vectors(file: String): List<JsonObject> {
        val dir = System.getProperty("protocol.vectors") ?: fail("defina protocol.vectors")
        val root = Json.parseToJsonElement(File(dir, file).readText()).jsonObject
        assertEquals(PROTOCOL_VERSION, root.getValue("version").jsonPrimitive.int)
        return root.getValue("vectors").jsonArray.map { it.jsonObject }
    }

    private fun JsonObject.text(key: String): String = getValue(key).jsonPrimitive.content

    private fun hex(value: String): ByteArray =
        value.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private fun expected(type: String, f: JsonObject): Message {
        fun int(key: String) = f.getValue(key).jsonPrimitive.int
        fun long(key: String) = f.getValue(key).jsonPrimitive.long
        fun flag(key: String) = f.getValue(key).jsonPrimitive.boolean
        return when (type) {
            "Hello" -> Hello(
                int("version"),
                Role.fromCode(int("role")),
                f.getValue("codecs").jsonArray.map { Codec.fromCode(it.jsonPrimitive.int) },
            )
            "PairRequest" -> PairRequest(f.text("pin"), f.text("phone_name"))
            "ResumeRequest" -> ResumeRequest(hex(f.text("token")))
            "SessionAccepted" -> SessionAccepted(
                hex(f.text("token")),
                int("heartbeat_ms"),
                int("timeout_ms"),
                long("reconnect_window_ms"),
                flag("authorized"),
                f.text("computer_name"),
            )
            "AuthorizedRequest" -> AuthorizedRequest
            "AuthRejected" -> AuthRejected(AuthRejectReason.fromCode(int("reason")), long("retry_after_ms"))
            "Close" -> Close(CloseReason.fromCode(int("reason")))
            "Ping" -> Ping(long("sent_us"))
            "Pong" -> Pong(long("echo_us"), long("responder_us"))
            "StreamConfig" -> StreamConfig(
                long("config_id"),
                Codec.fromCode(int("codec")),
                int("frame_w"),
                int("frame_h"),
                int("desktop_w"),
                int("desktop_h"),
                int("target_fps"),
            )
            "VideoFrame" -> VideoFrame(long("config_id"), long("capture_us"), flag("keyframe"), hex(f.text("data")))
            "KeyframeRequest" -> KeyframeRequest
            "CursorPosition" -> CursorPosition(long("config_id"), int("x"), int("y"), flag("visible"))
            "VideoState" -> VideoState(int("state"))
            "VideoPause" -> VideoPause
            "VideoResume" -> VideoResume
            "MonitorList" -> MonitorList(
                int("virtual_x"),
                int("virtual_y"),
                int("virtual_w"),
                int("virtual_h"),
                int("source"),
                f.getValue("monitors").jsonArray.map {
                    val m = it.jsonObject
                    MonitorInfo(
                        index = m.getValue("index").jsonPrimitive.int,
                        x = m.getValue("x").jsonPrimitive.int,
                        y = m.getValue("y").jsonPrimitive.int,
                        w = m.getValue("w").jsonPrimitive.int,
                        h = m.getValue("h").jsonPrimitive.int,
                        scale = m.getValue("scale").jsonPrimitive.int,
                        primary = m.getValue("primary").jsonPrimitive.boolean,
                    )
                },
            )
            "MonitorSelect" -> MonitorSelect(int("source"))
            "MouseMoveRelative" -> MouseMoveRelative(long("seq"), int("dx").toShort(), int("dy").toShort())
            "MouseMoveAbsolute" -> MouseMoveAbsolute(long("seq"), long("config_id"), int("x"), int("y"))
            "MouseButton" -> MouseButtonEvent(long("seq"), MouseButton.fromCode(int("button")), int("pressed") == 1)
            "MouseWheel" -> MouseWheel(long("seq"), WheelAxis.fromCode(int("axis")), int("delta").toShort())
            "Key" -> KeyEvent(long("seq"), int("key"), int("pressed") == 1)
            "Text" -> Text(long("seq"), f.text("text"))
            "ReleaseAll" -> ReleaseAll(long("seq"))
            "KeyPosition" -> KeyPosition(long("seq"), int("position"), int("pressed") == 1)
            "InputAck" -> InputAck(long("last_seq"), long("applied_us"))
            "InputRejected" -> InputRejected(long("seq"), InputRejectReason.fromCode(int("reason")))
            else -> fail("tipo de vetor desconhecido: $type")
        }
    }

    @Test
    fun `quadros validos codificam e decodificam nos bytes de referencia`() {
        val types = mutableSetOf<Int>()
        for (vector in vectors("valid-frames.json")) {
            val name = vector.text("name")
            val bytes = hex(vector.text("hex"))
            val message = expected(vector.text("type"), vector.getValue("fields").jsonObject)
            types += message.type
            assertContentEquals(bytes, encode(message), name)
            assertEquals(message, FrameReader(ByteArrayInputStream(bytes)).read(), name)
        }
        assertEquals(28, types.size, "há um vetor para cada tipo de mensagem")
    }

    @Test
    fun `quadros invalidos sao recusados`() {
        for (vector in vectors("invalid-frames.json")) {
            val name = vector.text("name")
            val error = runCatching {
                FrameReader(ByteArrayInputStream(hex(vector.text("hex")))).read()
            }.exceptionOrNull()
            // Quadro cortado pelo fim do stream é queda da conexão, nunca violação do host.
            val lostLink = error is TruncatedFrameException || error is EOFException
            val expected = if (vector.text("error") == "truncated_stream") {
                lostLink
            } else {
                error is ProtocolException && !lostLink
            }
            assertTrue(expected, "$name deveria ser recusado como ${vector.text("error")}, obtido: $error")
        }
    }
}
