package dev.lazyremote.client

import org.junit.jupiter.api.Test
import java.util.Base64
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val FIRST = "192.168.0.10:47321"
private const val SECOND = "192.168.0.11:47321"

/** The Android Keystore in memory, with the faults a real one can have. */
private class FakeVault : KeyVault {
    val keys = mutableSetOf<String>()
    val broken = mutableSetOf<String>()
    var creations = 0
    var creationFails = false
    var newKeysBroken = false

    /** How many of the next signatures fail, whatever the key. */
    var failures = 0

    override fun create(alias: String) {
        check(!creationFails) { "no key storage" }
        creations++
        keys += alias
        if (newKeysBroken) broken += alias else broken -= alias
    }

    override fun testSignature(alias: String) {
        check(alias in keys && alias !in broken) { "cannot sign" }
        if (failures > 0) {
            failures--
            error("cannot sign now")
        }
    }

    override fun delete(alias: String) {
        keys -= alias
        broken -= alias
    }
}

/** SPEC-011 AC-14. */
class PhoneKeysTest {

    private val storage = FakeStorage()
    private val computers = KnownComputers(storage)
    private val vault = FakeVault()
    private var made = 0
    private val keys = PhoneKeys(computers, vault) { "key-${++made}" }

    private fun pair(address: String) = computers.saveFingerprint(address, byteArrayOf(1, 2, 3))

    /** SPEC-011 AC-14. */
    @Test
    fun `each computer has its own key, made before the first connection`() {
        val first = keys.prepare(FIRST, reconnecting = false)
        val second = keys.prepare(SECOND, reconnecting = false)

        assertNotNull(first)
        assertNotNull(second)
        assertNotEquals(first, second)
        assertEquals(setOf(first, second), vault.keys)
    }

    @Test
    fun `the same key is shown every time`() {
        val first = keys.prepare(FIRST, reconnecting = false)

        assertEquals(first, keys.prepare(FIRST, reconnecting = false))
        assertEquals(1, vault.creations)
    }

    /** SPEC-011 AC-14: the computers paired by an older version get a key on the next connection. */
    @Test
    fun `a computer paired before the key existed gets one and keeps its certificate`() {
        pair(FIRST)

        assertNotNull(keys.prepare(FIRST, reconnecting = false))
        assertContentEquals(byteArrayOf(1, 2, 3), computers.fingerprint(FIRST))
    }

    @Test
    fun `a signature that fails only once keeps the key`() {
        val first = keys.prepare(FIRST, reconnecting = false)
        vault.failures = 1

        assertEquals(first, keys.prepare(FIRST, reconnecting = false))
        assertEquals(1, vault.creations)
    }

    /** SPEC-011 AC-14. */
    @Test
    fun `a key that fails twice is replaced before connecting`() {
        val first = keys.prepare(FIRST, reconnecting = false)!!
        vault.broken += first

        val replacement = keys.prepare(FIRST, reconnecting = false)

        assertNotNull(replacement)
        assertEquals(2, vault.creations)
        assertTrue(replacement in vault.keys)
        assertFalse(replacement in vault.broken)
    }

    /** A key removed by Android: the record still names it, so it is made again. */
    @Test
    fun `a key that no longer exists is made again`() {
        val first = keys.prepare(FIRST, reconnecting = false)!!
        vault.delete(first)

        val replacement = keys.prepare(FIRST, reconnecting = false)

        assertNotNull(replacement)
        assertTrue(replacement in vault.keys)
    }

    /** SPEC-011 AC-14: without a key that works, the phone enters with the PIN. */
    @Test
    fun `when no new key works the phone connects without one`() {
        vault.newKeysBroken = true

        assertNull(keys.prepare(FIRST, reconnecting = false))
        assertTrue(vault.keys.isEmpty())
    }

    @Test
    fun `when the phone cannot make a key it connects without one`() {
        vault.creationFails = true

        assertNull(keys.prepare(FIRST, reconnecting = false))
    }

    /** SPEC-011 AC-14: coming back after a drop, the token is enough. */
    @Test
    fun `while reconnecting a bad key is left out instead of replaced`() {
        val first = keys.prepare(FIRST, reconnecting = false)!!
        vault.broken += first

        assertNull(keys.prepare(FIRST, reconnecting = true))
        assertEquals(1, vault.creations)
        assertEquals(setOf(first), vault.keys)
    }

    @Test
    fun `while reconnecting no key is made`() {
        assertNull(keys.prepare(FIRST, reconnecting = true))
        assertEquals(0, vault.creations)
    }

    @Test
    fun `while reconnecting a good key is shown`() {
        val first = keys.prepare(FIRST, reconnecting = false)

        assertEquals(first, keys.prepare(FIRST, reconnecting = true))
    }

    /** SPEC-011 AC-14. */
    @Test
    fun `giving up the first pairing deletes the key`() {
        keys.prepare(FIRST, reconnecting = false)

        keys.abandon(FIRST)

        assertTrue(vault.keys.isEmpty())
        assertNull(computers.keyAlias(FIRST))
    }

    /** SPEC-011 AC-14: the computer may have accepted that PIN and authorized the key. */
    @Test
    fun `a PIN that got no answer keeps the key for the next attempt`() {
        val first = keys.prepare(FIRST, reconnecting = false)
        keys.pinSent(FIRST)

        keys.abandon(FIRST)

        assertEquals(setOf(first), vault.keys)
        assertEquals(first, keys.prepare(FIRST, reconnecting = false))
    }

    @Test
    fun `an answered PIN does not keep the key`() {
        keys.prepare(FIRST, reconnecting = false)
        val answered = keys.pinSent(FIRST)
        answered()

        keys.abandon(FIRST)

        assertTrue(vault.keys.isEmpty())
    }

    @Test
    fun `an answer to a later PIN does not erase an earlier unanswered one`() {
        val first = keys.prepare(FIRST, reconnecting = false)
        keys.pinSent(FIRST)
        keys.pinSent(FIRST)()

        keys.abandon(FIRST)

        assertEquals(setOf(first), vault.keys)
    }

    /** The mark is written when the PIN leaves, so it survives an app closed while waiting. */
    @Test
    fun `the unanswered PIN is remembered after the app closes`() {
        val first = keys.prepare(FIRST, reconnecting = false)
        keys.pinSent(FIRST)

        PhoneKeys(KnownComputers(storage), vault).abandon(FIRST)

        assertEquals(setOf(first), vault.keys)
    }

    @Test
    fun `leaving a connection with a paired computer keeps its key`() {
        pair(FIRST)
        val first = keys.prepare(FIRST, reconnecting = false)

        keys.abandon(FIRST)

        assertEquals(setOf(first), vault.keys)
    }

    /** SPEC-011 AC-14. */
    @Test
    fun `forgetting a computer erases its key, certificate and authorization only`() {
        pair(FIRST)
        computers.markAuthorized(FIRST)
        keys.prepare(FIRST, reconnecting = false)
        pair(SECOND)
        computers.markAuthorized(SECOND)
        val kept = keys.prepare(SECOND, reconnecting = false)

        keys.forget(FIRST)

        assertNull(computers.fingerprint(FIRST))
        assertNull(computers.keyAlias(FIRST))
        assertFalse(computers.isAuthorized(FIRST))
        assertEquals(listOf(SECOND), computers.addresses())
        assertTrue(computers.isAuthorized(SECOND))
        assertEquals(setOf(kept), vault.keys)
    }

    /** SPEC-010 AC-9. */
    @Test
    fun `forgetting a computer keeps the settings`() {
        SettingsRepository(storage).update { it.copy(theme = ThemeChoice.DARK, autoImmersive = true) }
        pair(FIRST)
        keys.prepare(FIRST, reconnecting = false)

        keys.forget(FIRST)

        val settings = SettingsRepository(storage).settings.value
        assertEquals(ThemeChoice.DARK, settings.theme)
        assertTrue(settings.autoImmersive)
    }
}

class KnownComputersTest {

    /** The preferences written by the previous version of the app. */
    @Test
    fun `computers saved before the update are still there`() {
        val fingerprint = ByteArray(32) { it.toByte() }
        val storage = FakeStorage(
            "fingerprint:192.168.0.20:47321" to Base64.getEncoder().encodeToString(fingerprint),
            "fingerprint:192.168.0.10:47321" to Base64.getEncoder().encodeToString(fingerprint),
        )
        val computers = KnownComputers(storage)

        assertEquals(listOf("192.168.0.10:47321", "192.168.0.20:47321"), computers.addresses())
        assertContentEquals(fingerprint, computers.fingerprint("192.168.0.20:47321"))
        assertFalse(computers.isAuthorized("192.168.0.20:47321"))
    }

    /** A computer is only listed after a pairing that was accepted (SPEC-002 AC-10). */
    @Test
    fun `an attempt that never paired is not a known computer`() {
        val computers = KnownComputers(FakeStorage())
        computers.saveKeyAlias(FIRST, "key")
        computers.setUnansweredPin(FIRST, true)

        assertTrue(computers.addresses().isEmpty())
        assertNull(computers.fingerprint(FIRST))
    }

    /** SPEC-011 AC-12: only forgetting erases the authorization. */
    @Test
    fun `the authorization is remembered until the computer is forgotten`() {
        val storage = FakeStorage()
        KnownComputers(storage).markAuthorized(FIRST)

        assertTrue(KnownComputers(storage).isAuthorized(FIRST))
        KnownComputers(storage).forget(FIRST)
        assertFalse(KnownComputers(storage).isAuthorized(FIRST))
    }

    @Test
    fun `a completed pairing clears the unanswered PIN`() {
        val computers = KnownComputers(FakeStorage())
        computers.setUnansweredPin(FIRST, true)

        computers.saveFingerprint(FIRST, byteArrayOf(9))

        assertFalse(computers.hasUnansweredPin(FIRST))
    }
}
