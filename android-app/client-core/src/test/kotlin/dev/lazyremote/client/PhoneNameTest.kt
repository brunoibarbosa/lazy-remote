package dev.lazyremote.client

import dev.lazyremote.protocol.MAX_PHONE_NAME_BYTES
import dev.lazyremote.protocol.PairRequest
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

/** SPEC-011 AC-11, on the phone. */
class PhoneNameTest {

    private fun bytes(text: String) = text.toByteArray(Charsets.UTF_8).size

    @Test
    fun `the name the user gave the phone comes first`() {
        assertEquals("Celular da Ana", phoneName("Celular da Ana", "Redmi Note 11"))
    }

    @Test
    fun `an empty name falls back to the model`() {
        for (name in listOf(null, "", "   ")) {
            assertEquals("Redmi Note 11", phoneName(name, "Redmi Note 11"))
        }
        assertEquals("", phoneName(null, null))
    }

    /** SPEC-011 AC-11. */
    @Test
    fun `a long name is cut at 64 bytes without splitting a character`() {
        assertEquals("a".repeat(64), phoneName("a".repeat(70), "x"))
        assertEquals("a".repeat(64), phoneName("a".repeat(64), "x"))
        assertEquals("é".repeat(32), phoneName("é".repeat(40), "x"))
        assertEquals("a" + "é".repeat(31), phoneName("a" + "é".repeat(40), "x"))
        // A character outside the basic plane takes four bytes and two chars.
        assertEquals("a".repeat(62), phoneName("a".repeat(62) + "\uD83D\uDE00", "x"))
        assertEquals("a".repeat(60) + "\uD83D\uDE00", phoneName("a".repeat(60) + "\uD83D\uDE00z", "x"))
    }

    /** SPEC-011 AC-11: the protocol refuses a longer name. */
    @Test
    fun `the cut name fits the pairing request`() {
        val name = phoneName("\uD83D\uDE00".repeat(40), "x")

        assertEquals(MAX_PHONE_NAME_BYTES, bytes(name))
        PairRequest("123456", name)
    }

    @Test
    fun `the model is cut too`() {
        assertEquals("b".repeat(64), phoneName("", "b".repeat(80)))
    }
}
