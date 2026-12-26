package dev.lazyremote.client

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val HOME = "192.168.0.10:47321"
private const val OFFICE = "10.0.0.5:47321"

private val DESKTOP = ComputerId.of(ByteArray(32) { 1 })
private val NOTEBOOK = ComputerId.of(ByteArray(32) { 2 })

class KnownComputersTest {

    private val storage = FakeStorage()
    private var now = 1_000L
    private val computers = KnownComputers(storage) { now }

    private fun accept(id: ComputerId, address: String, name: String = "PC", authorized: Boolean = false) {
        now++
        computers.sessionAccepted(id, address, name, authorized)
    }

    private fun addresses(id: ComputerId) = computers.find(id)!!.addresses

    /** SPEC-012 AC-1. */
    @Test
    fun `the identity is the whole fingerprint in hex`() {
        val fingerprint = ByteArray(32) { (it * 9).toByte() }

        assertEquals(64, ComputerId.of(fingerprint).hex.length)
        assertTrue(ComputerId.of(fingerprint).hex.startsWith("0009121b242d363f"))
        assertTrue(ComputerId.of(ByteArray(32) { -1 }).hex.all { it == 'f' })
        assertNotEquals(ComputerId.of(fingerprint), ComputerId.of(fingerprint.clone().also { it[31] = 0 }))
    }

    /** SPEC-012 AC-1. */
    @Test
    fun `the same certificate at different addresses is one computer`() {
        accept(DESKTOP, HOME)
        accept(DESKTOP, OFFICE)

        assertEquals(listOf(DESKTOP), computers.all().map { it.id })
        assertEquals(listOf(OFFICE, HOME), addresses(DESKTOP))
    }

    /** SPEC-012 AC-1 and AC-2. */
    @Test
    fun `another certificate at the same address is another computer, which takes the address`() {
        accept(DESKTOP, HOME, name = "DESKTOP-SALA")
        accept(NOTEBOOK, HOME, name = "NOTEBOOK")

        assertEquals(2, computers.all().size)
        assertEquals(NOTEBOOK, computers.ownerOf(HOME)?.id)
        val desktop = computers.find(DESKTOP)!!
        assertEquals(emptyList(), desktop.addresses)
        assertEquals(HOME, desktop.formerAddress)
        assertEquals("DESKTOP-SALA", desktop.name)
    }

    /** SPEC-012 AC-2: the former address is only for a computer left without any. */
    @Test
    fun `a computer that keeps another address has no former one`() {
        accept(DESKTOP, HOME)
        accept(DESKTOP, OFFICE)
        accept(NOTEBOOK, HOME)

        assertEquals(listOf(OFFICE), addresses(DESKTOP))
        assertNull(computers.find(DESKTOP)!!.formerAddress)
    }

    /** SPEC-012 AC-2. */
    @Test
    fun `a computer that gets an address again has no former one`() {
        accept(DESKTOP, HOME)
        accept(NOTEBOOK, HOME)

        accept(DESKTOP, OFFICE)

        assertEquals(listOf(OFFICE), addresses(DESKTOP))
        assertNull(computers.find(DESKTOP)!!.formerAddress)
        assertNull(computers.ownerOf("172.16.0.2:47321"))
    }

    /** SPEC-012 AC-2. */
    @Test
    fun `keeps four addresses, the one of the last session first`() {
        val five = (1..5).map { "192.168.0.$it:47321" }
        five.take(4).forEach { accept(DESKTOP, it) }
        accept(DESKTOP, five[0])
        assertEquals(listOf(five[0], five[3], five[2], five[1]), addresses(DESKTOP))

        accept(DESKTOP, five[4])

        assertEquals(listOf(five[4], five[0], five[3], five[2]), addresses(DESKTOP))
        assertNull(computers.ownerOf(five[1]))
    }

    /** SPEC-012 AC-3: an answer to the search proves nothing and saves no computer and no address. */
    @Test
    fun `only an accepted session saves a computer or an address`() {
        computers.seen(DESKTOP)
        assertTrue(computers.all().isEmpty())
        assertTrue(storage.values.isEmpty())

        accept(DESKTOP, HOME)
        now = 9_000
        computers.seen(DESKTOP)

        assertEquals(listOf(HOME), addresses(DESKTOP))
        assertEquals(9_000, computers.find(DESKTOP)!!.lastSeenAt)
        assertEquals(1_001, computers.find(DESKTOP)!!.lastUsedAt)
    }

    /** SPEC-012 AC-4. */
    @Test
    fun `the name and the times of the last contact and use are kept after the app closes`() {
        now = 5_000
        computers.sessionAccepted(DESKTOP, HOME, "DESKTOP-SALA", authorized = true)
        now = 8_000
        computers.seen(DESKTOP)

        val kept = KnownComputers(storage) { now }.find(DESKTOP)

        assertEquals(KnownComputer(DESKTOP, "DESKTOP-SALA", listOf(HOME), null, 8_000, 5_000, true), kept)
    }

    /** SPEC-012 AC-10. */
    @Test
    fun `the name is cleaned and changes at every session`() {
        accept(DESKTOP, HOME, name = "DESKTOP\u200b-SALA\n")
        assertEquals("DESKTOP-SALA", computers.find(DESKTOP)!!.name)

        accept(DESKTOP, HOME, name = "SALA=2")
        assertEquals("SALA=2", computers.find(DESKTOP)!!.name)

        accept(DESKTOP, HOME, name = "\u0001\u200e")
        assertNull(computers.find(DESKTOP)!!.name)
    }

    /** SPEC-011 AC-12: only forgetting erases the authorization. */
    @Test
    fun `the authorization stays until the computer is forgotten`() {
        accept(DESKTOP, HOME, authorized = true)
        accept(DESKTOP, OFFICE, authorized = false)

        assertTrue(computers.find(DESKTOP)!!.isAuthorized)
        computers.forget(DESKTOP)
        accept(DESKTOP, HOME)
        assertFalse(computers.find(DESKTOP)!!.isAuthorized)
    }

    /** SPEC-012 AC-8. */
    @Test
    fun `forgetting erases everything of that computer and nothing of the others`() {
        accept(DESKTOP, HOME, authorized = true)
        accept(NOTEBOOK, OFFICE, authorized = true)
        val notebook = computers.find(NOTEBOOK)

        computers.forget(DESKTOP)

        assertNull(computers.find(DESKTOP))
        assertNull(computers.ownerOf(HOME))
        assertEquals(listOf(notebook), computers.all())
        assertFalse(storage.values.any { (key, value) -> DESKTOP.hex in key || HOME in value })
    }

    /** SPEC-012 AC-22. */
    @Test
    fun `the last used comes first, and the never used after, by address`() {
        storage.values["computer:aa"] = "address=192.168.0.30:47321"
        storage.values["computer:bb"] = "address=192.168.0.20:47321"
        storage.values["computer:cc"] = "former=192.168.0.25:47321"
        accept(DESKTOP, HOME)
        accept(NOTEBOOK, OFFICE)

        val order = computers.all().map { it.id }

        assertEquals(listOf(NOTEBOOK, DESKTOP, ComputerId("bb"), ComputerId("cc"), ComputerId("aa")), order)
    }

    /** SPEC-012 AC-22: an answer to the search is not a use. */
    @Test
    fun `an answer to the search does not change the order`() {
        accept(DESKTOP, HOME)
        accept(NOTEBOOK, OFFICE)
        now = 90_000

        computers.seen(DESKTOP)

        assertEquals(listOf(NOTEBOOK, DESKTOP), computers.all().map { it.id })
    }

    /** A value of the preferences file that cannot be read costs itself only. */
    @Test
    fun `a damaged entry loses what cannot be read and keeps the others`() {
        accept(DESKTOP, HOME, name = "DESKTOP-SALA")
        storage.values["computer:aa"] = "garbage\nseen=yesterday\nused=\naddress=\nauthorized=maybe"

        val damaged = computers.find(ComputerId("aa"))

        assertEquals(KnownComputer(ComputerId("aa"), null, emptyList(), null, null, null, false), damaged)
        assertEquals(listOf(DESKTOP, ComputerId("aa")), computers.all().map { it.id })
    }
}
