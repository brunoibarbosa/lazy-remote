package dev.lazyremote.client

import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Test
import java.io.File

/** SPEC-007 AC-1: the table that both sides share. */
class KeyPositionsTest {
    private val shared = Json.parseToJsonElement(
        File(System.getProperty("protocol.vectors"), "key-positions.json").readText(),
    ).jsonObject.getValue("keys").jsonArray.associate { element ->
        val key = element.jsonObject
        val position = key.getValue("position").jsonPrimitive.content.removePrefix("0x").toInt(16)
        key.getValue("android").jsonPrimitive.int to position
    }

    @Test
    fun `every key of the shared table has the same position here`() {
        assertEquals(107, shared.size)
        for ((android, position) in shared) assertEquals(position, KeyPositions.of(android), "key $android")
    }

    @Test
    fun `any other key stays with Android`() {
        for (android in -1..1_000) if (android !in shared) assertNull(KeyPositions.of(android), "key $android")
    }

    @Test
    fun `the modifiers are the eight keys of both sides`() {
        val modifiers = shared.values.filter(KeyPositions::isModifier).toSet()
        assertEquals(KeyModifier.entries.flatMap { KeyPositions.of(it) }.toSet(), modifiers)
        assertEquals(8, modifiers.size)
    }
}
