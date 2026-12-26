package dev.lazyremote.client

import org.junit.jupiter.api.Test
import java.util.Base64
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private val COMPUTERS = (1..4).map { number -> ComputerId.of(ByteArray(32) { number.toByte() }) }
private val ADDRESSES = (10..13).map { "192.168.0.$it:47321" }

/** The entries whose value is the name of a key. */
private val KEY_ENTRIES = listOf("computer-key:", "pin-key:", "address-key:", "provisional-key")

/**
 * SPEC-012 AC-6 and SPEC-011 AC-14: whatever happens and in whatever order, also with the app killed in the middle of
 * it, a key is shown to one computer only, every key that exists is written down once, and what is chosen exists.
 */
class PhoneKeysAnyOrderTest {
    @Test
    fun `a key goes to one computer only and none is left without a record, whatever happens`() {
        for (seed in 1..400) Phone(seed).run { repeat(200) { step(it) } }
    }

    private class Killed : RuntimeException()

    private class Phone(private val seed: Int) {
        private val random = Random(seed)
        private val vault = FakeVault()
        private val storage = FakeStorage()
        private var made = 0
        private var now = 0L
        private val shownTo = mutableMapOf<String, MutableSet<ComputerId>>()

        /** How many more writes and changes to the keys happen before the app dies. */
        private var changesLeft = Int.MAX_VALUE

        private val dyingStorage = object : KeyValueStorage by storage {
            override fun write(changes: Map<String, String?>) {
                change()
                storage.write(changes)
            }
        }
        private val dyingVault = object : KeyVault by vault {
            override fun create(alias: String) {
                change()
                vault.create(alias)
            }

            override fun delete(alias: String) {
                change()
                vault.delete(alias)
            }
        }
        private lateinit var computers: KnownComputers
        private lateinit var keys: PhoneKeys

        init {
            previousVersion()
            start()
        }

        /** Some addresses as the version of the app before this one left them. */
        private fun previousVersion() {
            for (address in ADDRESSES) {
                if (random.nextBoolean()) continue
                vault.create("old-$address")
                storage.values["key:$address"] = "old-$address"
                if (random.nextInt(3) > 0) {
                    val number = random.nextInt(1, 5)
                    val certificate = ByteArray(32) { number.toByte() }
                    storage.values["fingerprint:$address"] = Base64.getEncoder().encodeToString(certificate)
                    if (random.nextBoolean()) storage.values["authorized:$address"] = "true"
                }
                if (random.nextBoolean()) storage.values["pin-unanswered:$address"] = "true"
            }
        }

        private fun start() {
            changesLeft = Int.MAX_VALUE
            computers = KnownComputers(dyingStorage) { now }
            keys = PhoneKeys(computers, dyingVault) { "key-${++made}" }
        }

        private fun change() {
            if (changesLeft <= 0) throw Killed()
            changesLeft--
        }

        fun step(number: Int) {
            now += random.nextLong(1_000)
            if (random.nextInt(15) == 0) changesLeft = random.nextInt(6)
            try {
                act()
            } catch (e: Killed) {
                start()
            }
            check("seed $seed, step $number")
        }

        private fun act() {
            when (random.nextInt(15)) {
                0, 1, 2, 3 -> typedAttempt()
                4, 5, 6, 7 -> listAttempt()
                8 -> keys.abandon()
                9 -> keys.forget(COMPUTERS.random(random))
                10 -> vault.keys.randomOrNull(random)?.let { if (!vault.broken.remove(it)) vault.broken += it }
                11 -> {
                    vault.creationFails = random.nextInt(4) == 0
                    vault.newKeysBroken = random.nextInt(4) == 0
                }
                12 -> keys.clean()
                13 -> vault.deletionFails = random.nextInt(3) == 0
                else -> start()
            }
        }

        /** The race may look at more than one computer; the last one is the one that goes on. */
        private fun typedAttempt() {
            keys.prepareProvisional()
            var last = COMPUTERS.first() to ADDRESSES.first()
            repeat(random.nextInt(1, 5)) {
                last = COMPUTERS.random(random) to ADDRESSES.random(random)
                see(last.first, keys.choose(last.first, last.second))
            }
            finish(last.first, last.second, hasPin = random.nextBoolean())
        }

        private fun listAttempt() {
            val computer = computers.all().randomOrNull(random) ?: return
            val reconnecting = random.nextInt(4) == 0
            see(computer.id, keys.prepare(computer.id, reconnecting))
            val address = ADDRESSES.random(random)
            see(computer.id, keys.choose(computer.id, address))
            finish(computer.id, address, hasPin = !reconnecting && random.nextBoolean())
        }

        private fun finish(id: ComputerId, address: String, hasPin: Boolean) {
            val answered = if (hasPin) keys.pinSent(id) else null
            when (random.nextInt(4)) {
                0 -> Unit // no answer
                1 -> answered?.invoke() // refused
                else -> {
                    answered?.invoke()
                    if (random.nextBoolean()) {
                        computers.sessionAccepted(id, address, "PC", random.nextBoolean())
                        keys.accepted(id)
                    } else {
                        keys.accepted(id)
                        computers.sessionAccepted(id, address, "PC", random.nextBoolean())
                    }
                }
            }
        }

        private fun see(id: ComputerId, alias: String?) {
            if (alias == null) return
            assertTrue(alias in vault.keys, "seed $seed: $alias was chosen and does not exist")
            shownTo.getOrPut(alias) { mutableSetOf() } += id
        }

        private fun check(where: String) {
            val named = storage.values.entries.mapNotNull { (entry, value) ->
                when {
                    KEY_ENTRIES.any(entry::startsWith) -> value
                    entry.startsWith("leftover-key:") -> entry.removePrefix("leftover-key:")
                    else -> null
                }
            }
            assertEquals(named.size, named.toSet().size, "$where: a key is written down twice: ${storage.values}")
            assertTrue(named.containsAll(vault.keys), "$where: a key without a record: ${vault.keys - named.toSet()}")
            for ((alias, seenBy) in shownTo) assertEquals(1, seenBy.size, "$where: $alias was shown to $seenBy")
            for ((entry, alias) in storage.values) {
                if (!entry.startsWith("computer-key:") && !entry.startsWith("pin-key:")) continue
                val owner = ComputerId(entry.substringAfter(':'))
                assertTrue(shownTo[alias].orEmpty().all { it == owner }, "$where: $entry holds another's key")
            }
            val addresses = computers.all().flatMap { it.addresses }
            assertEquals(addresses.size, addresses.toSet().size, "$where: an address of two computers")
        }
    }
}
