package dev.lazyremote.client

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val HOME = "192.168.0.10:47321"
private const val OFFICE = "10.0.0.5:47321"

private val FIRST = ComputerId.of(ByteArray(32) { 1 })
private val SECOND = ComputerId.of(ByteArray(32) { 2 })

/** SPEC-012 AC-10 and AC-11. */
class ComputerNamesTest {

    /** The same cases as the host's `CleanName`, with what an empty result means here. */
    @Test
    fun `a name keeps nothing invisible and no control character`() {
        val cases = mapOf(
            "DESKTOP-SALA" to "DESKTOP-SALA",
            "Ação 📱 №1" to "Ação 📱 №1",
            "Tab\tlet\r\n" to "Tablet",
            "\u001b[2J\u001b]0;x\u0007Fone\u007f" to "[2J]0;xFone",
            "\u009b31mVermelho" to "31mVermelho",
            "\u202egnp.exe\u202c\u2066a\u2069" to "gnp.exea",
            "Zero\u200bWidth\u200d\u200e\ufeff" to "ZeroWidth",
            "duas\u2028linhas\u2029" to "duaslinhas",
            "\u3164\u115f\u034f\ufe0f\u180b" to null,
            "\u2800 \u2800" to null,
            "\u2801 braille \u28ff" to "\u2801 braille \u28ff",
            "tag\udb40\udc41\udb40\udc7f" to "tag",
            "soft\u00adhyphen\ufffe" to "softhyphen",
            "\u0000 \u00a0\u3000 " to null,
            "  nas bordas  " to "nas bordas",
            "half\ud800pair" to "halfpair",
            "" to null,
        )

        for ((raw, cleaned) in cases) {
            assertEquals(cleaned, cleanComputerName(raw), raw.map { "U+%04X".format(it.code) }.toString())
        }
    }

    /** No code point of those classes survives, whatever surrounds it. */
    @Test
    fun `no code point that acts or hides survives`() {
        val types = listOf(
            Character.CONTROL, Character.FORMAT, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR,
            Character.SURROGATE,
        ).map { it.toInt() }
        // Other_Default_Ignorable_Code_Point and Variation_Selector, the ones that are assigned.
        val drawNothing = listOf(0x034F, 0x115F, 0x1160, 0x17B4, 0x17B5, 0x3164, 0xFFA0, 0x2800) +
            (0x180B..0x180D) + 0x180F + (0xFE00..0xFE0F) + (0xE0100..0xE01EF)

        for (point in 0..Character.MAX_CODE_POINT) {
            val name = cleanComputerName("a" + String(Character.toChars(point)) + "b")!!
            val left = name.codePoints().toArray()
            assertTrue(left.none { Character.getType(it) in types || it in drawNothing }, "U+%04X".format(point))
        }
        val long = "é".repeat(32)
        assertEquals(long, cleanComputerName(long))
    }

    // ---------------------------------------------------------------- what the screens call a computer

    private val computers = KnownComputers(FakeStorage()) { 1_000 }

    @Test
    fun `a computer is called by its name`() {
        computers.sessionAccepted(FIRST, HOME, "DESKTOP-SALA", false)
        computers.sessionAccepted(SECOND, OFFICE, "NOTEBOOK", false)

        assertEquals("DESKTOP-SALA", computers.shownName(FIRST))
        assertEquals("NOTEBOOK", computers.shownName(SECOND))
    }

    /** SPEC-012 AC-10. */
    @Test
    fun `without a name it is called by its first address, or the last one it had`() {
        computers.sessionAccepted(FIRST, OFFICE, "", false)
        computers.sessionAccepted(FIRST, HOME, "\u200b", false)
        assertEquals(HOME, computers.shownName(FIRST))

        computers.sessionAccepted(SECOND, OFFICE, "NOTEBOOK", false)
        computers.sessionAccepted(SECOND, HOME, "NOTEBOOK", false)

        assertEquals(HOME, computers.shownName(FIRST), "the last address it had, though it is another's now")
    }

    /** SPEC-012 AC-10 and Scenario 6. */
    @Test
    fun `two computers with the same name carry their addresses`() {
        computers.sessionAccepted(FIRST, HOME, "NOTEBOOK", false)
        computers.sessionAccepted(SECOND, OFFICE, "NOTEBOOK", false)

        assertEquals("NOTEBOOK ($HOME)", computers.shownName(FIRST))
        assertEquals("NOTEBOOK ($OFFICE)", computers.shownName(SECOND))

        computers.forget(SECOND)
        assertEquals("NOTEBOOK", computers.shownName(FIRST))
    }

    /** SPEC-012 AC-10: without any address, the last one it had tells them apart. */
    @Test
    fun `a computer without an address is told apart by the last one it had`() {
        computers.sessionAccepted(FIRST, HOME, "NOTEBOOK", false)
        computers.sessionAccepted(ComputerId("aa"), HOME, "OUTRO", false)
        computers.sessionAccepted(SECOND, OFFICE, "NOTEBOOK", false)

        assertNull(computers.find(FIRST)!!.addresses.firstOrNull())
        assertEquals("NOTEBOOK ($HOME)", computers.shownName(FIRST))
        assertEquals("NOTEBOOK ($OFFICE)", computers.shownName(SECOND))
    }

    @Test
    fun `a computer that isn't known has no name`() {
        assertEquals("", computers.shownName(FIRST))
    }
}
