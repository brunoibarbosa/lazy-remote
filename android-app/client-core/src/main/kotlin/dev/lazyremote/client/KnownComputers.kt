package dev.lazyremote.client

import java.util.Base64

/**
 * A computer that accepted a session of this phone (SPEC-012, "O que o aplicativo guarda"). The times are of the wall
 * clock of the phone.
 */
data class KnownComputer(
    val id: ComputerId,
    /** What the computer said its name is, already cleaned, or null if it said none. */
    val name: String?,
    /** Up to four `IP:port`, the one of the last session first. */
    val addresses: List<String>,
    /** Only without any address: the last one it had. It does not count as saved and is not tried. */
    val formerAddress: String?,
    /** The last session or answer to the search. */
    val lastSeenAt: Long?,
    /** The last session, which orders the list. */
    val lastUsedAt: Long?,
    /** Only forgetting erases it: the computer may ask for PINs again and later stop. */
    val isAuthorized: Boolean,
)

/**
 * Where the name of a key of the phone is written down. Each key has exactly one such entry, written before the key is
 * made and removed after it is deleted, so that no key is ever left without a record.
 */
internal sealed class KeySlot(val entry: String) {
    /** The key of a known computer. */
    class Own(id: ComputerId) : KeySlot("computer-key:${id.hex}")

    /** Shown to a computer that then got a PIN and did not answer: it may have authorized it. */
    class Unanswered(id: ComputerId) : KeySlot("pin-key:${id.hex}")

    /** Left by the previous version of the app, for the first unknown computer that follows at an address. */
    class AtAddress(address: String) : KeySlot("address-key:$address")

    /** Of the attempt under way, before it is known whose it is. */
    data object Provisional : KeySlot("provisional-key")
}

private const val MAX_ADDRESSES = 4
private const val COMPUTER = "computer:"
private const val LEFTOVER_KEY = "leftover-key:"
private const val YES = "true"

// What the previous version of the app kept, each by address.
private const val OLD_FINGERPRINT = "fingerprint:"
private const val OLD_AUTHORIZED = "authorized:"
private const val OLD_KEY = "key:"
private const val OLD_UNANSWERED_PIN = "pin-unanswered:"
private val OLD_PREFIXES = listOf(OLD_FINGERPRINT, OLD_AUTHORIZED, OLD_KEY, OLD_UNANSWERED_PIN)

private class OldEntry(
    val address: String,
    val id: ComputerId?,
    /** It had a certificate that cannot be read, so whose key it is can no longer be told. */
    val isDamaged: Boolean,
    val isAuthorized: Boolean,
    val key: String?,
    val hasUnansweredPin: Boolean,
)

/**
 * What the phone keeps about each computer, by its identity (SPEC-012), in the preferences file in which the previous
 * version of the app kept it by address. Each computer has one entry, `computer:<id>`, with a line per value; the
 * names of the keys of the phone are in entries of their own, see [KeySlot].
 *
 * Safe to use from any thread: the key is chosen in the middle of TLS, off the main thread.
 */
class KnownComputers(private val storage: KeyValueStorage, private val wallClock: () -> Long) {
    init {
        upgrade()
    }

    /** Most recently used first; the ones never used come after, by address. */
    @Synchronized
    fun all(): List<KnownComputer> = storage.keys()
        .filter { it.startsWith(COMPUTER) }
        .mapNotNull { find(ComputerId(it.removePrefix(COMPUTER))) }
        .sortedWith(
            compareByDescending<KnownComputer> { it.lastUsedAt ?: Long.MIN_VALUE }
                .thenBy { it.shownAddress }
                .thenBy { it.id.hex },
        )

    @Synchronized
    fun find(id: ComputerId): KnownComputer? = storage.read(COMPUTER + id.hex)?.let { decode(id, it) }

    /** The computer of which [address] is a saved address. */
    @Synchronized
    fun ownerOf(address: String): KnownComputer? = all().firstOrNull { address in it.addresses }

    /** Only after `SessionAccepted`: [address] goes first, and leaves whoever had it (SPEC-012). */
    @Synchronized
    fun sessionAccepted(id: ComputerId, address: String, name: String, authorized: Boolean) {
        val now = wallClock()
        val before = find(id)
        val changes = mutableMapOf<String, String?>()
        // More than one, when the previous version kept the same address written in different ways.
        for (owner in all().filter { it.id != id && address in it.addresses }) {
            val rest = owner.addresses - address
            val without = owner.copy(addresses = rest, formerAddress = address.takeIf { rest.isEmpty() })
            changes[COMPUTER + owner.id.hex] = encode(without)
        }
        val computer = KnownComputer(
            id = id,
            name = cleanComputerName(name),
            addresses = (listOf(address) + before?.addresses.orEmpty()).distinct().take(MAX_ADDRESSES),
            formerAddress = null,
            lastSeenAt = now,
            lastUsedAt = now,
            isAuthorized = authorized || before?.isAuthorized == true,
        )
        changes[COMPUTER + id.hex] = encode(computer)
        storage.write(changes)
    }

    /** An answer to the search. A computer that isn't known stays unknown. */
    @Synchronized
    fun seen(id: ComputerId) {
        val computer = find(id) ?: return
        storage.write(mapOf(COMPUTER + id.hex to encode(computer.copy(lastSeenAt = wallClock()))))
    }

    /** Erases what is known of the computer. Its keys go with [PhoneKeys.forget], which calls this. */
    @Synchronized
    fun forget(id: ComputerId) = storage.write(mapOf(COMPUTER + id.hex to null))

    /**
     * What a screen calls the computer: its name, or else its address, with the address in parentheses when another
     * has the same name. Empty for a computer that isn't known.
     */
    fun shownName(id: ComputerId): String {
        val all = all()
        return all.firstOrNull { it.id == id }?.let { shownName(it, all) }.orEmpty()
    }

    @Synchronized
    internal fun key(slot: KeySlot): String? = storage.read(slot.entry)?.ifEmpty { null }

    @Synchronized
    internal fun setKey(slot: KeySlot, alias: String?) = storage.write(mapOf(slot.entry to alias))

    /** Both entries change in one write, so that the key is never left without one. */
    @Synchronized
    internal fun moveKey(from: KeySlot, to: KeySlot) = storage.write(mapOf(to.entry to key(from), from.entry to null))

    /** The key could not be deleted: its name stays listed for [PhoneKeys.clean] to try again. */
    @Synchronized
    internal fun leaveForCleaning(slot: KeySlot) {
        val alias = key(slot) ?: return
        storage.write(mapOf(LEFTOVER_KEY + alias to YES, slot.entry to null))
    }

    /** The keys still to be deleted: left over by the update of the app, or that could not be deleted before. */
    @Synchronized
    internal fun leftoverKeys(): List<String> =
        storage.keys().filter { it.startsWith(LEFTOVER_KEY) }.map { it.removePrefix(LEFTOVER_KEY) }

    @Synchronized
    internal fun leftoverDeleted(alias: String) = storage.write(mapOf(LEFTOVER_KEY + alias to null))

    /**
     * Turns what the previous version of the app kept by address into one entry per computer, in a single write, so
     * that it happens whole or not at all (SPEC-012, "Atualização de uma versão anterior"). The keys left over are
     * only listed here, and deleted later by [PhoneKeys.clean].
     */
    private fun upgrade() {
        val entries = storage.keys()
        val addresses = entries
            .mapNotNull { entry -> OLD_PREFIXES.firstOrNull(entry::startsWith)?.let(entry::removePrefix) }
            .toSortedSet()
        if (addresses.isEmpty()) return
        val changes = mutableMapOf<String, String?>()
        for (address in addresses) {
            for (prefix in OLD_PREFIXES) changes[prefix + address] = null
        }
        val old = addresses.map { oldEntry(it, hasCertificate = OLD_FINGERPRINT + it in entries) }
        for ((id, same) in old.filter { it.id != null }.groupBy { it.id!! }) merge(id, same, changes)
        for (entry in old.filter { it.id == null }) {
            val key = entry.key ?: continue
            val slot = KeySlot.AtAddress(entry.address).entry
            // A first pairing given up with a PIN without answer: the computer there may have accepted it.
            if (!entry.isDamaged && entry.hasUnansweredPin && slot !in changes) {
                changes[slot] = key
            } else {
                changes[LEFTOVER_KEY + key] = YES
            }
        }
        storage.write(changes)
    }

    private fun oldEntry(address: String, hasCertificate: Boolean): OldEntry {
        val fingerprint = storage.read(OLD_FINGERPRINT + address)
            ?.let { runCatching { Base64.getDecoder().decode(it) }.getOrNull() }
            ?.takeIf { it.size == 32 }
        return OldEntry(
            // Kept as typed by the previous version, which is not always how addresses are compared now.
            address = parseAddress(address)?.toString() ?: address,
            id = fingerprint?.let(ComputerId::of),
            isDamaged = hasCertificate && fingerprint == null,
            isAuthorized = storage.read(OLD_AUTHORIZED + address) == YES,
            key = storage.read(OLD_KEY + address)?.ifEmpty { null },
            hasUnansweredPin = storage.read(OLD_UNANSWERED_PIN + address) == YES,
        )
    }

    /** The entries of one certificate, in the order of the addresses, as one computer. */
    private fun merge(id: ComputerId, same: List<OldEntry>, changes: MutableMap<String, String?>) {
        val withKey = same.filter { it.key != null }
        // The key of the first authorized, else of the first with a PIN without answer, else of the first.
        val kept = withKey.firstOrNull { it.isAuthorized }
            ?: withKey.firstOrNull { it.hasUnansweredPin }
            ?: withKey.firstOrNull()
        var addresses = same.map { it.address }.distinct()
        if (addresses.size > MAX_ADDRESSES) addresses = (listOfNotNull(kept?.address) + addresses).distinct()
        val computer = KnownComputer(
            id = id,
            name = null,
            addresses = addresses.take(MAX_ADDRESSES),
            formerAddress = null,
            lastSeenAt = null,
            lastUsedAt = null,
            isAuthorized = same.any { it.isAuthorized },
        )
        changes[COMPUTER + id.hex] = encode(computer)
        for (entry in withKey) {
            if (entry.key != kept?.key) changes[LEFTOVER_KEY + entry.key] = YES
        }
        kept?.let { changes[KeySlot.Own(id).entry] = it.key }
    }
}

private fun encode(computer: KnownComputer): String = buildList {
    computer.name?.let { add("name=$it") }
    computer.addresses.forEach { add("address=$it") }
    computer.formerAddress?.let { add("former=$it") }
    computer.lastSeenAt?.let { add("seen=$it") }
    computer.lastUsedAt?.let { add("used=$it") }
    if (computer.isAuthorized) add("authorized=$YES")
}.joinToString("\n")

/** A line that cannot be read counts as missing. */
private fun decode(id: ComputerId, text: String): KnownComputer {
    val values = text.lines().groupBy({ it.substringBefore('=') }, { it.substringAfter('=', "") })
    fun value(name: String) = values[name]?.firstOrNull()?.ifEmpty { null }
    return KnownComputer(
        id = id,
        name = value("name"),
        addresses = values["address"].orEmpty().filter { it.isNotEmpty() }.take(MAX_ADDRESSES),
        formerAddress = value("former"),
        lastSeenAt = value("seen")?.toLongOrNull(),
        lastUsedAt = value("used")?.toLongOrNull(),
        isAuthorized = value("authorized") == YES,
    )
}
