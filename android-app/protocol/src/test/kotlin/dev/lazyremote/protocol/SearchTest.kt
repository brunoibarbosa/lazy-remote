package dev.lazyremote.protocol

import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.fail

/**
 * SPEC-012 AC-25 and the format of AC-33: the datagrams of the search, with the same data as the host
 * (`testdata/protocol/search-messages.json`), which is never regenerated from this code.
 */
class SearchTest {

    private val data = Json.parseToJsonElement(
        File(System.getProperty("protocol.vectors") ?: fail("set protocol.vectors"), "search-messages.json").readText(),
    ).jsonObject

    private fun list(key: String): List<JsonObject> = data.getValue(key).jsonArray.map { it.jsonObject }

    private fun JsonObject.text(key: String): String = getValue(key).jsonPrimitive.content

    private fun hex(value: String): ByteArray =
        value.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test
    fun `the valid datagrams are read and written in the reference bytes`() {
        assertEquals(1, data.getValue("version").jsonPrimitive.int)
        val types = mutableSetOf<String>()
        for (vector in list("vectors")) {
            val name = vector.text("name")
            val bytes = hex(vector.text("hex"))
            val fields = vector.getValue("fields").jsonObject
            val nonce = hex(fields.text("nonce"))
            types += vector.text("type")
            val written = when (val type = vector.text("type")) {
                "SearchQuestion" -> {
                    val question = SearchQuestion(nonce)
                    assertEquals(question, decodeSearchQuestion(bytes), name)
                    question.encode()
                }
                "SearchAnswer" -> {
                    val port = fields.getValue("port").jsonPrimitive.int
                    val answer = SearchAnswer(nonce, port, hex(fields.text("fingerprint")))
                    assertEquals(answer, decodeSearchAnswer(bytes), name)
                    answer.encode()
                }
                else -> fail("unknown type: $type")
            }
            // A read only datagram is one that no side writes, such as a question with its padding filled.
            if (vector["read_only"]?.jsonPrimitive?.boolean != true) assertContentEquals(bytes, written, name)
        }
        assertEquals(setOf("SearchQuestion", "SearchAnswer"), types)
    }

    @Test
    fun `the invalid datagrams are refused`() {
        for (vector in list("invalid")) {
            val bytes = hex(vector.text("hex"))
            val read = when (val type = vector.text("type")) {
                "SearchQuestion" -> decodeSearchQuestion(bytes)
                "SearchAnswer" -> decodeSearchAnswer(bytes)
                else -> fail("unknown type: $type")
            }
            assertNull(read, vector.text("name"))
        }
    }

    /** SPEC-012 AC-25: nothing that the other side would refuse can be built. */
    @Test
    fun `a value outside the format cannot be built`() {
        val nonce = ByteArray(SEARCH_NONCE_BYTES)
        val fingerprint = ByteArray(32)
        assertThrows<IllegalArgumentException> { SearchQuestion(ByteArray(SEARCH_NONCE_BYTES - 1)) }
        assertThrows<IllegalArgumentException> { SearchAnswer(ByteArray(SEARCH_NONCE_BYTES + 1), 1, fingerprint) }
        assertThrows<IllegalArgumentException> { SearchAnswer(nonce, 0, fingerprint) }
        assertThrows<IllegalArgumentException> { SearchAnswer(nonce, 0x10000, fingerprint) }
        assertThrows<IllegalArgumentException> { SearchAnswer(nonce, 1, ByteArray(31)) }
    }
}
