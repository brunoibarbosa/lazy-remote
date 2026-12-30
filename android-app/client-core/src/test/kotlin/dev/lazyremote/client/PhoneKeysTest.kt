package dev.lazyremote.client

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val HOME = "192.168.0.10:47321"
private const val OFFICE = "10.0.0.5:47321"

private val DESKTOP = ComputerId.of(ByteArray(32) { 1 })
private val NOTEBOOK = ComputerId.of(ByteArray(32) { 2 })
private val STRANGER = ComputerId.of(ByteArray(32) { 3 })

/** SPEC-011 AC-14 and AC-19, SPEC-012 AC-5 and AC-6: which key the phone shows to each computer. */
class PhoneKeysTest {

    private val storage = FakeStorage()
    private var computers = KnownComputers(storage) { 1_000 }
    private val vault = FakeVault()
    private var made = 0
    private var keys = PhoneKeys(computers, vault) { "key-${++made}" }

    /** The app is closed and opened again: only what was written down is left. */
    private fun restart() {
        computers = KnownComputers(storage) { 1_000 }
        keys = PhoneKeys(computers, vault) { "key-${++made}" }
    }

    private fun save(id: ComputerId, address: String = HOME) = computers.sessionAccepted(id, address, "PC", false)

    /** A computer chosen on the list answers at [address] with its own certificate. */
    private fun connect(id: ComputerId, address: String = HOME, reconnecting: Boolean = false): String? {
        keys.prepare(id, reconnecting)
        return keys.choose(id, address)
    }

    /** An address typed or scanned, at which [id] answers. */
    private fun type(id: ComputerId, address: String = HOME): String? {
        keys.prepareProvisional()
        return keys.choose(id, address)
    }

    private fun accept(id: ComputerId, address: String = HOME) {
        save(id, address)
        keys.accepted(id)
    }

    /** A known computer that already has its key, as after a first pairing. */
    private fun paired(id: ComputerId, address: String = HOME): String {
        val key = type(id, address)!!
        accept(id, address)
        return key
    }

    // ---------------------------------------------------------------- known computers

    /** SPEC-011 AC-14. */
    @Test
    fun `each computer has its own key, made before the first connection`() {
        save(DESKTOP, HOME)
        save(NOTEBOOK, OFFICE)

        val first = keys.prepare(DESKTOP, reconnecting = false)
        val second = keys.prepare(NOTEBOOK, reconnecting = false)

        assertNotNull(first)
        assertNotNull(second)
        assertNotEquals(first, second)
        assertEquals(setOf(first, second), vault.keys)
    }

    /** SPEC-011 AC-14 and AC-18: the same key at every address of the computer. */
    @Test
    fun `a known computer is shown the same key at any address`() {
        val first = paired(DESKTOP, HOME)

        assertEquals(first, connect(DESKTOP, HOME))
        assertEquals(first, connect(DESKTOP, OFFICE))
        restart()
        assertEquals(first, connect(DESKTOP, "172.16.0.2:47321"))
        assertEquals(1, vault.creations)
    }

    /** SPEC-011 AC-14. */
    @Test
    fun `a signature that fails only once keeps the key`() {
        val first = paired(DESKTOP)
        vault.failures = 1

        assertEquals(first, connect(DESKTOP))
        assertEquals(1, vault.creations)
    }

    /** SPEC-011 AC-14. */
    @Test
    fun `a key that fails twice is replaced before connecting`() {
        val first = paired(DESKTOP)
        vault.broken += first

        val replacement = connect(DESKTOP)

        assertNotNull(replacement)
        assertEquals(2, vault.creations)
        assertEquals(setOf(replacement), vault.keys)
        assertFalse(replacement in vault.broken)
    }

    /** SPEC-011 AC-14: a key removed by Android is made again. */
    @Test
    fun `a key that no longer exists is made again`() {
        val first = paired(DESKTOP)
        vault.delete(first)

        val replacement = connect(DESKTOP)

        assertNotNull(replacement)
        assertTrue(replacement in vault.keys)
    }

    /** SPEC-011 AC-14: without a key that works, the phone enters with the PIN. */
    @Test
    fun `when no new key works the phone connects without one`() {
        save(DESKTOP)
        vault.newKeysBroken = true

        assertNull(connect(DESKTOP))
        assertTrue(vault.keys.isEmpty())
        assertNull(type(STRANGER))
        assertTrue(vault.keys.isEmpty())
    }

    /** SPEC-011 AC-14. */
    @Test
    fun `when the phone cannot make a key it connects without one`() {
        save(DESKTOP)
        vault.creationFails = true

        assertNull(connect(DESKTOP))
        assertNull(type(STRANGER))
    }

    /** SPEC-011 AC-14: coming back after a drop, the token is enough. */
    @Test
    fun `while reconnecting a bad key is left out instead of replaced`() {
        val first = paired(DESKTOP)
        vault.broken += first

        assertNull(connect(DESKTOP, reconnecting = true))
        keys.accepted(DESKTOP)
        assertEquals(1, vault.creations)
        assertEquals(setOf(first), vault.keys)
    }

    /** SPEC-011 AC-14. */
    @Test
    fun `while reconnecting no key is made`() {
        save(DESKTOP)

        assertNull(connect(DESKTOP, reconnecting = true))
        assertEquals(0, vault.creations)
    }

    @Test
    fun `while reconnecting a good key is shown`() {
        val first = paired(DESKTOP)

        assertEquals(first, connect(DESKTOP, reconnecting = true))
    }

    @Test
    fun `a computer that isn't known has no key to prepare`() {
        assertNull(keys.prepare(STRANGER, reconnecting = false))
        assertEquals(0, vault.creations)
    }

    // ---------------------------------------------------------------- only the certificate says who it is

    /** SPEC-011 AC-19: the provisional key made for the attempt goes, and the computer's own is shown. */
    @Test
    fun `a typed address of a known computer shows its key and drops the provisional one`() {
        val own = paired(DESKTOP, HOME)

        assertEquals(own, type(DESKTOP, OFFICE))
        assertEquals(setOf(own), vault.keys)
        accept(DESKTOP, OFFICE)
        assertEquals(own, connect(DESKTOP, OFFICE))
        assertEquals(setOf(own), vault.keys)
    }

    /** SPEC-011 AC-14: the swap is left for the next connection. */
    @Test
    fun `a broken key found by the certificate is left out, and swapped at the next connection by the list`() {
        val own = paired(DESKTOP)
        vault.broken += own

        assertNull(type(DESKTOP))
        assertEquals(setOf(own), vault.keys, "nothing replaces it in the middle of TLS")
        accept(DESKTOP)
        val before = vault.creations
        val replacement = connect(DESKTOP)

        assertNotNull(replacement)
        assertEquals(before + 1, vault.creations)
        assertEquals(setOf(replacement), vault.keys)
        assertFalse(replacement in vault.broken)
    }

    /** SPEC-011 AC-14: the same, when the next connection is typed or scanned too. */
    @Test
    fun `a broken key found by the certificate is swapped before the next typed connection`() {
        val own = paired(DESKTOP)
        vault.broken += own
        type(DESKTOP)
        accept(DESKTOP)

        val replacement = type(DESKTOP)

        assertNotNull(replacement)
        assertFalse(replacement in vault.broken)
        assertEquals(replacement, connect(DESKTOP))
        assertEquals(setOf(replacement), vault.keys)
    }

    /** SPEC-011 AC-14: the return to the session leaves the key out too, and does not take the swap back. */
    @Test
    fun `a broken key left out in a return is still swapped before the next typed connection`() {
        val own = paired(DESKTOP)
        vault.broken += own
        type(DESKTOP)
        accept(DESKTOP)
        assertNull(connect(DESKTOP, reconnecting = true))
        accept(DESKTOP)

        val replacement = type(DESKTOP)

        assertNotNull(replacement)
        assertFalse(replacement in vault.broken)
    }

    /** A passing fault must not cost the computer's authorization of the key. */
    @Test
    fun `a key that works again by the next attempt is kept`() {
        val own = paired(DESKTOP)
        vault.broken += own
        type(DESKTOP)
        vault.broken -= own
        val before = vault.creations

        assertEquals(own, type(DESKTOP))
        assertEquals(before + 1, vault.creations, "only the provisional key of the attempt is made")
        assertEquals(setOf(own), vault.keys)
    }

    /** SPEC-011 AC-14: a computer paired before the key existed gets one. */
    @Test
    fun `a known computer without a key gets the provisional one, which becomes its own`() {
        save(DESKTOP)

        val key = type(DESKTOP)
        keys.accepted(DESKTOP)

        assertNotNull(key)
        assertEquals(key, connect(DESKTOP))
        assertEquals(setOf(key), vault.keys)
    }

    /** SPEC-012 AC-5. */
    @Test
    fun `an unknown computer is shown the provisional key, its own once accepted`() {
        val key = type(STRANGER)
        assertEquals(setOf(key), vault.keys)

        accept(STRANGER)

        assertEquals(key, connect(STRANGER))
        assertEquals(setOf(key), vault.keys)
    }

    /** SPEC-012 AC-5: accepted before the computer is written down, the key is its own all the same. */
    @Test
    fun `the order of accepting and saving does not matter`() {
        val key = type(STRANGER)

        keys.accepted(STRANGER)
        save(STRANGER)

        assertEquals(key, connect(STRANGER))
    }

    // ---------------------------------------------------------------- one key, one computer

    /** SPEC-012 AC-6: two unknown computers in the same attempt. */
    @Test
    fun `two unknown computers in an attempt are never shown the same key`() {
        keys.prepareProvisional()

        val first = keys.choose(STRANGER, HOME)
        val second = keys.choose(NOTEBOOK, OFFICE)

        assertNotEquals(first, second)
        assertEquals(setOf(second), vault.keys)
        accept(NOTEBOOK, OFFICE)
        assertEquals(second, connect(NOTEBOOK))
    }

    /** SPEC-012 AC-6: the key that one saw and let go is not made another's. */
    @Test
    fun `going back to the first of two unknown computers does not show it the key of the other`() {
        keys.prepareProvisional()
        val first = keys.choose(STRANGER, HOME)
        val second = keys.choose(NOTEBOOK, OFFICE)

        val again = keys.choose(STRANGER, HOME)

        assertNotEquals(first, again)
        assertNotEquals(second, again)
        assertEquals(setOf(again), vault.keys)
    }

    /** SPEC-012 AC-6: the key let go when a known computer answered is gone for whoever saw it too. */
    @Test
    fun `an unknown computer tried again after a known one is shown a key that exists`() {
        val own = paired(DESKTOP)
        keys.prepareProvisional()
        keys.choose(STRANGER, OFFICE)
        assertEquals(own, keys.choose(DESKTOP, HOME))

        val again = keys.choose(STRANGER, OFFICE)

        assertTrue(again in vault.keys)
        assertNotEquals(own, again)
    }

    /** SPEC-012 AC-6: a key answered "no" by one computer is not shown to the next one. */
    @Test
    fun `each attempt has a provisional key of its own`() {
        val first = type(STRANGER)!!
        keys.pinSent(STRANGER)()

        val second = type(NOTEBOOK)

        assertNotEquals(first, second)
        assertEquals(setOf(second), vault.keys)
    }

    // ---------------------------------------------------------------- the first pairing and the PIN

    /** SPEC-011 AC-14 and SPEC-012 AC-5. */
    @Test
    fun `giving up the first pairing deletes the provisional key`() {
        type(STRANGER)

        keys.abandon()

        assertTrue(vault.keys.isEmpty())
        assertTrue(storage.values.isEmpty())
    }

    /** SPEC-011 AC-14: the computer may have accepted that PIN and authorized the key. */
    @Test
    fun `a PIN without answer keeps the key, for the computer that got it`() {
        val first = type(STRANGER)
        keys.pinSent(STRANGER)
        keys.abandon()

        assertEquals(setOf(first), vault.keys)
        assertNotEquals(first, type(NOTEBOOK), "another computer gets a new one")
        keys.abandon()
        assertEquals(first, type(STRANGER, OFFICE), "the same computer gets it again, at any address")
        assertEquals(setOf(first), vault.keys, "and the provisional one of the attempt goes")
        assertNull(computers.find(STRANGER), "which does not make the computer known")
    }

    /** SPEC-011 AC-14. */
    @Test
    fun `an answered PIN does not keep the key`() {
        type(STRANGER)
        val answered = keys.pinSent(STRANGER)
        answered()

        keys.abandon()

        assertTrue(vault.keys.isEmpty())
        assertTrue(storage.values.isEmpty())
    }

    /** SPEC-011 AC-14. */
    @Test
    fun `an answer to a later PIN does not erase an earlier unanswered one`() {
        val first = type(STRANGER)
        keys.pinSent(STRANGER)
        assertEquals(first, type(STRANGER))
        keys.pinSent(STRANGER)()

        keys.abandon()

        assertEquals(setOf(first), vault.keys)
    }

    /** The mark is written when the PIN leaves, so it survives an app closed while waiting. */
    @Test
    fun `the unanswered PIN is remembered after the app closes`() {
        val first = type(STRANGER)
        keys.pinSent(STRANGER)

        restart()
        keys.abandon()

        assertEquals(first, type(STRANGER))
    }

    /** SPEC-012 AC-5: an accepted answer settles the PIN, whether the answer or the session is told first. */
    @Test
    fun `an accepted pairing leaves only the computer's own key`() {
        for (answerFirst in listOf(true, false)) {
            val computer = if (answerFirst) DESKTOP else NOTEBOOK
            val key = type(computer)
            val answered = keys.pinSent(computer)
            if (answerFirst) answered()
            accept(computer)
            if (!answerFirst) answered()

            assertEquals(key, connect(computer))
        }
        assertEquals(2, vault.keys.size)
        assertFalse(storage.values.keys.any { it.startsWith("pin-key:") || it == "provisional-key" })
    }

    /** SPEC-012 AC-5: a PIN kept for a computer is its key once it is paired, also by the list. */
    @Test
    fun `the key kept with a PIN without answer is the computer's own once it is known`() {
        val key = type(STRANGER)
        keys.pinSent(STRANGER)
        save(STRANGER)
        restart()

        assertEquals(key, connect(STRANGER))
        assertEquals(setOf(key), vault.keys)
    }

    /** SPEC-011 AC-14: a kept key that no longer works gives way to a new one, at the next connection. */
    @Test
    fun `a kept key that fails is left out, and a new one is made for the attempt after`() {
        val kept = type(STRANGER)!!
        keys.pinSent(STRANGER)
        vault.broken += kept

        assertNull(type(STRANGER))
        val replacement = type(STRANGER)

        assertNotNull(replacement)
        assertNotEquals(kept, replacement)
        assertEquals(setOf(replacement), vault.keys)
    }

    // ---------------------------------------------------------------- left by the previous version

    /** SPEC-012 AC-7: a pairing given up with a PIN without answer, by address. */
    private fun leftAt(address: String): String {
        vault.create("old")
        storage.write(mapOf("key:$address" to "old", "pin-unanswered:$address" to "true"))
        restart()
        return "old"
    }

    /** SPEC-012 AC-7. */
    @Test
    fun `the key left at an address goes to the first unknown computer that follows there`() {
        val old = leftAt(HOME)

        assertNotEquals(old, type(NOTEBOOK, OFFICE), "not at another address")
        assertEquals(old, type(STRANGER, HOME))
        assertNotEquals(old, type(NOTEBOOK, HOME), "and then only to that computer")
        keys.abandon()
        restart()
        assertEquals(old, type(STRANGER, OFFICE))
        assertEquals(setOf(old), vault.keys)
    }

    /** SPEC-012 AC-7: the computer known there now is another one. */
    @Test
    fun `the key left at an address does not go to a known computer`() {
        val old = leftAt(HOME)
        save(DESKTOP)

        assertNotEquals(old, type(DESKTOP, HOME))
        keys.accepted(DESKTOP)
        assertNotEquals(old, connect(DESKTOP))
        assertEquals(old, type(STRANGER, HOME))
    }

    /** SPEC-012 AC-7: a PIN answered now does not undo the one without answer of before. */
    @Test
    fun `the key left at an address stays with the computer after another PIN is answered`() {
        val old = leftAt(HOME)
        type(STRANGER, HOME)
        keys.pinSent(STRANGER)()

        keys.abandon()

        assertEquals(setOf(old), vault.keys)
    }

    // ---------------------------------------------------------------- forgetting

    /** SPEC-011 AC-14 and SPEC-012 AC-8. */
    @Test
    fun `forgetting a computer erases its key and what is known of it, and nothing else`() {
        val gone = paired(DESKTOP, HOME)
        val kept = paired(NOTEBOOK, OFFICE)

        keys.forget(DESKTOP)

        assertNull(computers.find(DESKTOP))
        assertEquals(listOf(NOTEBOOK), computers.all().map { it.id })
        assertEquals(setOf(kept), vault.keys)
        assertFalse(storage.values.keys.any { DESKTOP.hex in it })
        assertNotEquals(gone, type(DESKTOP), "the next connection is a first pairing")
    }

    /** SPEC-012 AC-8: the PIN without answer goes too. */
    @Test
    fun `forgetting a computer erases the key kept with a PIN without answer`() {
        type(DESKTOP)
        keys.pinSent(DESKTOP)
        save(DESKTOP)
        keys.abandon()

        keys.forget(DESKTOP)

        assertTrue(vault.keys.isEmpty())
        assertTrue(storage.values.isEmpty())
    }

    @Test
    fun `forgetting a computer of the attempt under way erases the key it saw`() {
        save(DESKTOP)
        type(DESKTOP)

        keys.forget(DESKTOP)

        assertTrue(vault.keys.isEmpty())
        assertTrue(storage.values.isEmpty())
    }

    /** SPEC-012 AC-8: the computer is forgotten all the same, and no key is left without a record. */
    @Test
    fun `a key that cannot be deleted stays listed and goes at the next cleaning`() {
        val key = paired(DESKTOP)
        vault.deletionFails = true

        keys.forget(DESKTOP)

        assertNull(computers.find(DESKTOP))
        assertFalse(storage.values.keys.any { DESKTOP.hex in it })
        assertEquals(setOf(key), vault.keys)
        assertNotEquals(key, type(DESKTOP), "and it is never shown again")

        vault.deletionFails = false
        keys.clean()
        assertFalse(key in vault.keys)
        assertTrue(storage.values.keys.none { it.startsWith("leftover-key:") })
    }

    /** SPEC-010 AC-9. */
    @Test
    fun `forgetting a computer keeps the settings`() {
        SettingsRepository(storage).update { it.copy(theme = ThemeChoice.DARK, autoImmersive = true) }
        paired(DESKTOP)

        keys.forget(DESKTOP)

        val settings = SettingsRepository(storage).settings.value
        assertEquals(ThemeChoice.DARK, settings.theme)
        assertTrue(settings.autoImmersive)
    }
}
