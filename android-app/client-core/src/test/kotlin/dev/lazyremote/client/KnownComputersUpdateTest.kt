package dev.lazyremote.client

import org.junit.jupiter.api.Test
import java.util.Base64
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val TEN = "10.0.0.5:47321"
private const val HOME = "192.168.0.10:47321"
private const val ELEVEN = "192.168.0.11:47321"
private const val TWELVE = "192.168.0.12:47321"

private val DESKTOP = ComputerId.of(ByteArray(32) { 1 })
private val NOTEBOOK = ComputerId.of(ByteArray(32) { 2 })
private val STRANGER = ComputerId.of(ByteArray(32) { 3 })

private fun certificate(number: Int, size: Int = 32) =
    Base64.getEncoder().encodeToString(ByteArray(size) { number.toByte() })

/** The preferences of the previous version of the app, by address (SPEC-012, "Atualização de uma versão anterior"). */
class KnownComputersUpdateTest {

    private val storage = FakeStorage()
    private val vault = FakeVault()
    private var writes = 0
    private val counted = object : KeyValueStorage by storage {
        override fun write(changes: Map<String, String?>) {
            writes++
            storage.write(changes)
        }
    }

    /** What one address had, with its key in the vault. */
    private fun old(
        address: String,
        computer: Int? = 1,
        authorized: Boolean = false,
        unanswered: Boolean = false,
        key: String? = "key-of-$address",
    ) {
        computer?.let { storage.values["fingerprint:$address"] = certificate(it) }
        if (authorized) storage.values["authorized:$address"] = "true"
        if (unanswered) storage.values["pin-unanswered:$address"] = "true"
        key?.let {
            storage.values["key:$address"] = it
            vault.create(it)
        }
    }

    private fun update() = KnownComputers(counted) { 1_000 }

    private fun keys(computers: KnownComputers): PhoneKeys {
        var made = 0
        return PhoneKeys(computers, vault) { "new-${++made}" }
    }

    /** The key shown to a computer that the list connects to, after the leftovers are deleted. */
    private fun keyOf(computers: KnownComputers, id: ComputerId = DESKTOP): String? {
        val phone = keys(computers)
        phone.clean()
        return phone.prepare(id, reconnecting = false)
    }

    /** SPEC-012 AC-7 and Scenario 7. */
    @Test
    fun `entries of one certificate become one computer, authorized, with the authorized key`() {
        old(HOME, authorized = true)
        old(TEN)

        val computers = update()

        val computer = computers.all().single()
        assertEquals(KnownComputer(DESKTOP, null, listOf(TEN, HOME), null, null, null, true), computer)
        assertEquals(TEN, computers.shownName(DESKTOP))
        assertEquals("key-of-$HOME", keyOf(computers))
        assertEquals(setOf("key-of-$HOME"), vault.keys)
    }

    /** SPEC-012 AC-7. */
    @Test
    fun `different certificates stay different computers, each with its key`() {
        old(HOME, computer = 1)
        old(TEN, computer = 2, authorized = true)

        val computers = update()

        assertEquals(listOf(NOTEBOOK, DESKTOP), computers.all().map { it.id }, "never used: by address")
        assertEquals("key-of-$HOME", keyOf(computers, DESKTOP))
        assertEquals("key-of-$TEN", keyOf(computers, NOTEBOOK))
        assertEquals(2, vault.keys.size)
    }

    /** SPEC-012 AC-7: the first authorized, in the order of the addresses, before any PIN without answer. */
    @Test
    fun `the key of the first authorized entry stays`() {
        old(TEN, unanswered = true)
        old(HOME, authorized = true)
        old(ELEVEN, authorized = true)

        assertEquals("key-of-$HOME", keyOf(update()))
        assertEquals(setOf("key-of-$HOME"), vault.keys)
    }

    /** SPEC-012 AC-7: the computer may have accepted that PIN. */
    @Test
    fun `without an authorized one, the key of the first PIN without answer stays`() {
        old(TEN)
        old(HOME, unanswered = true)
        old(ELEVEN, unanswered = true)

        val computers = update()

        assertEquals(false, computers.find(DESKTOP)!!.isAuthorized)
        assertEquals("key-of-$HOME", keyOf(computers))
        assertEquals(setOf("key-of-$HOME"), vault.keys)
    }

    /** SPEC-012 AC-7. */
    @Test
    fun `without either, the key of the first entry stays`() {
        old(HOME)
        old(TEN)
        old(ELEVEN)

        assertEquals("key-of-$TEN", keyOf(update()))
        assertEquals(setOf("key-of-$TEN"), vault.keys)
    }

    /** SPEC-012 AC-7: an entry without a key has none to keep. */
    @Test
    fun `an authorized entry without a key leaves the choice to the others`() {
        old(TEN)
        old(HOME, authorized = true, key = null)

        val computers = update()

        assertTrue(computers.find(DESKTOP)!!.isAuthorized)
        assertEquals("key-of-$TEN", keyOf(computers))
    }

    /** SPEC-012 AC-7. */
    @Test
    fun `with more than four addresses the one of the kept key goes first, and four stay`() {
        val six = (1..6).map { "192.168.1.$it:47321" }
        six.forEachIndexed { index, address -> old(address, authorized = index == 4) }

        val computers = update()

        assertEquals(listOf(six[4], six[0], six[1], six[2]), computers.find(DESKTOP)!!.addresses)
        assertEquals("key-of-${six[4]}", keyOf(computers))
        assertEquals(setOf("key-of-${six[4]}"), vault.keys)
    }

    /** SPEC-012 AC-7. */
    @Test
    fun `with four addresses or less the order is that of the addresses`() {
        old(TEN)
        old(HOME)
        old(ELEVEN, authorized = true)
        old(TWELVE)

        assertEquals(listOf(TEN, HOME, ELEVEN, TWELVE), update().find(DESKTOP)!!.addresses)
    }

    /** SPEC-012 AC-7. */
    @Test
    fun `more than four addresses and no authorization or PIN keep the first four`() {
        val six = (1..6).map { "192.168.1.$it:47321" }
        six.forEach { old(it) }

        assertEquals(six.take(4), update().find(DESKTOP)!!.addresses)
    }

    /** SPEC-012 AC-7: a first pairing given up with a PIN without answer. */
    @Test
    fun `an entry without a certificate and with a PIN without answer keeps the key for the address`() {
        old(HOME, computer = null, unanswered = true)

        val computers = update()
        val phone = keys(computers)
        phone.clean()

        assertTrue(computers.all().isEmpty())
        assertNull(computers.ownerOf(HOME))
        phone.prepareProvisional()
        assertEquals("key-of-$HOME", phone.choose(STRANGER, HOME))
    }

    /** SPEC-012 AC-7: the previous version kept addresses as typed, which are compared written one way now. */
    @Test
    fun `addresses of the previous version are kept written as addresses are compared`() {
        old("192.168.000.010:47321", authorized = true)
        old(HOME)
        old("10.0.0.005:47321", computer = null, unanswered = true)

        val computers = update()

        assertEquals(listOf(HOME), computers.find(DESKTOP)!!.addresses)
        assertEquals(DESKTOP, computers.ownerOf(HOME)?.id)
        assertEquals("key-of-192.168.000.010:47321", keyOf(computers))
        val phone = keys(computers)
        phone.prepareProvisional()
        assertEquals("key-of-10.0.0.005:47321", phone.choose(STRANGER, TEN))
    }

    /** SPEC-012 AC-2: also when the previous version left the address with more than one computer. */
    @Test
    fun `one address of two computers leaves all the others at the next session there`() {
        old("192.168.000.010:47321", computer = 1)
        old(HOME, computer = 2)
        old("192.168.0.010:47321", computer = 3)
        old(ELEVEN, computer = 3)

        val computers = update()
        computers.sessionAccepted(DESKTOP, HOME, "PC", authorized = false)

        assertEquals(DESKTOP, computers.ownerOf(HOME)?.id)
        assertEquals(listOf(HOME), computers.find(DESKTOP)!!.addresses)
        val notebook = computers.find(NOTEBOOK)!!
        assertEquals(emptyList<String>() to HOME, notebook.addresses to notebook.formerAddress)
        val stranger = computers.find(STRANGER)!!
        assertEquals(listOf(ELEVEN) to null, stranger.addresses to stranger.formerAddress)
    }

    /** SPEC-012 AC-7. */
    @Test
    fun `an entry without a certificate and without a PIN is deleted with its key`() {
        old(HOME, computer = null)

        keys(update()).clean()

        assertTrue(storage.values.isEmpty())
        assertTrue(vault.keys.isEmpty())
    }

    @Test
    fun `a PIN without answer and no key leaves nothing`() {
        old(HOME, computer = null, unanswered = true, key = null)

        update()

        assertTrue(storage.values.isEmpty())
    }

    /** SPEC-012 AC-7: with everything in one write, an app killed in the middle updates again. */
    @Test
    fun `the update is one write, and running it again changes nothing`() {
        old(HOME, authorized = true)
        old(TEN)
        old(ELEVEN, computer = 2, unanswered = true)
        old(TWELVE, computer = null, unanswered = true)

        update()
        val updated = storage.values.toMap()
        update()

        assertEquals(1, writes)
        assertEquals(updated, storage.values.toMap())
        val gone = listOf("fingerprint:", "authorized:", "key:", "pin-unanswered:")
        assertTrue(storage.values.keys.none { key -> gone.any(key::startsWith) })
    }

    /** SPEC-012 AC-7: the keys left over are deleted later, and no crash leaves one without a record. */
    @Test
    fun `the keys left over are deleted by the cleaning, which can be run again`() {
        old(HOME, authorized = true)
        old(TEN)
        old(ELEVEN)
        val computers = update()
        assertEquals(3, vault.keys.size, "the update itself deletes nothing")

        vault.deletionFails = true
        keys(computers).clean()
        assertEquals(3, vault.keys.size)
        val listed = storage.values.keys.filter { it.startsWith("leftover-key:") }.toSet()
        assertEquals(setOf("leftover-key:key-of-$TEN", "leftover-key:key-of-$ELEVEN"), listed)

        vault.deletionFails = false
        keys(update()).clean()

        assertEquals(setOf("key-of-$HOME"), vault.keys)
        assertTrue(storage.values.keys.none { it.startsWith("leftover-key:") })
    }

    /** SPEC-012 AC-7: one damaged entry neither stops the app nor loses the others. */
    @Test
    fun `a certificate that cannot be read loses its entry only`() {
        old(HOME, authorized = true)
        old(TEN, computer = null, unanswered = true)
        storage.values["fingerprint:$TEN"] = "not base64!"
        old(ELEVEN, computer = null, authorized = true)
        storage.values["fingerprint:$ELEVEN"] = certificate(2, size = 20)
        old(TWELVE, computer = 2, key = null)
        storage.values["key:$TWELVE"] = ""

        val computers = update()
        keys(computers).clean()

        assertEquals(listOf(HOME), computers.find(DESKTOP)!!.addresses)
        assertEquals(listOf(TWELVE), computers.find(NOTEBOOK)!!.addresses)
        assertEquals(2, computers.all().size)
        // The key of an entry that cannot be told whose it is goes: it is not shown to whoever is at the address.
        assertEquals(setOf("key-of-$HOME"), vault.keys)
        assertTrue(storage.values.keys.none { it.startsWith("address-key:") })
    }

    @Test
    fun `the settings in the same file stay as they are`() {
        SettingsRepository(storage).update { it.copy(theme = ThemeChoice.DARK) }
        old(HOME)

        update()

        assertEquals(ThemeChoice.DARK, SettingsRepository(storage).settings.value.theme)
    }

    @Test
    fun `a new installation writes nothing`() {
        update()

        assertEquals(0, writes)
    }
}
