package dev.lazyremote.client

import java.util.UUID

/** Keys that never leave the secure store of the phone, one under each name. */
interface KeyVault {
    /** Makes a new key under [alias]; throws when the phone cannot. */
    fun create(alias: String)

    /** Signs a test text with the key under [alias]; throws when it is not there or does not work. */
    fun testSignature(alias: String)

    fun delete(alias: String)
}

/**
 * The key the phone shows to each computer (SPEC-011, "Chave do celular"). It goes by the identity that the computer
 * proved, so the key of a computer is never shown to another. A key that does not work would break the TLS handshake,
 * so it is tried first, and replaced or left out when it fails.
 *
 * Every attempt starts with [prepare] or [prepareProvisional]. Safe to use from any thread.
 */
class PhoneKeys(
    private val computers: KnownComputers,
    private val vault: KeyVault,
    private val newAlias: () -> String = { "computer-${UUID.randomUUID()}" },
) {
    /** What each computer of the attempt under way is shown, or null for none. */
    private val shown = mutableMapOf<ComputerId, String?>()

    /** Computers whose key failed in the middle of TLS, to be swapped before a later attempt. */
    private val failed = mutableSetOf<ComputerId>()

    /**
     * Blocking. The tested key of the known computer [id], replaced when broken, or null to connect without one, with
     * the PIN. While [reconnecting], a broken key is left out instead of replaced, since the token is enough.
     */
    @Synchronized
    fun prepare(id: ComputerId, reconnecting: Boolean): String? {
        if (computers.find(id) == null) return null
        val own = KeySlot.Own(id)
        val unanswered = KeySlot.Unanswered(id)
        // A key kept for a PIN without answer is the computer's own now that it is known.
        if (computers.key(own) == null && computers.key(unanswered) != null) computers.moveKey(unanswered, own)
        val current = computers.key(own)
        val alias = when {
            current != null && works(current) -> current
            reconnecting -> null
            else -> make(own, current ?: newAlias())
        }
        shown[id] = alias
        // Left out on the way back, a broken key is still to be swapped.
        if (alias != null || !reconnecting) failed -= id
        return alias
    }

    /**
     * Blocking. Before a typed or scanned address, or on the PIN screen bound to a computer that isn't known: a
     * provisional key, for whoever answers.
     */
    @Synchronized
    fun prepareProvisional() {
        failed.toList().forEach(::swap)
        shown.clear()
        discard(KeySlot.Provisional)
        make(KeySlot.Provisional, newAlias())
    }

    /**
     * Blocking, in the middle of TLS: the key to show to [id], which proved who it is at [address], or null to go on
     * without one, with the PIN.
     */
    @Synchronized
    fun choose(id: ComputerId, address: String): String? {
        if (id in shown) return shown[id]
        val slot = slotOfCertificate(id, address)
        val alias = if (slot == null) {
            provisional()
        } else {
            // The computer has a key already, so the one made for the attempt is of no use.
            discardProvisional()
            computers.key(slot)?.takeIf(::works).also { if (it == null) failed += id }
        }
        shown[id] = alias
        return alias
    }

    /**
     * A PIN is about to leave for [id]. Without an answer, the computer may have accepted it and authorized the key,
     * which is then kept for that computer alone. Call the result when the answer arrives.
     */
    @Synchronized
    fun pinSent(id: ComputerId): () -> Unit {
        val alias = shown[id]
        // Only a key made for this attempt has to be held on to: the others are kept anyway.
        if (alias == null || computers.key(KeySlot.Provisional) != alias) return {}
        val kept = KeySlot.Unanswered(id)
        move(KeySlot.Provisional, kept)
        return { pinAnswered(kept, alias) }
    }

    /** The session with [id] was accepted: the key it saw is its own now, and a provisional one left over goes. */
    @Synchronized
    fun accepted(id: ComputerId) {
        val alias = shown[id]
        if (alias != null) {
            listOf(KeySlot.Unanswered(id), KeySlot.Provisional)
                .firstOrNull { computers.key(it) == alias }
                ?.let { move(it, KeySlot.Own(id)) }
        }
        discard(KeySlot.Unanswered(id))
        discard(KeySlot.Provisional)
        shown.clear()
    }

    /** Back to the first screen without the first pairing: the provisional key is not needed any more. */
    @Synchronized
    fun abandon() {
        discard(KeySlot.Provisional)
        shown.clear()
    }

    /** "Forget computer": the key and everything else about it. */
    @Synchronized
    fun forget(id: ComputerId) {
        if (shown[id] != null && shown[id] == computers.key(KeySlot.Provisional)) discardProvisional()
        discard(KeySlot.Own(id))
        discard(KeySlot.Unanswered(id))
        shown -= id
        failed -= id
        computers.forget(id)
    }

    /** Blocking. Deletes the keys that the update of the app left over, and those that could not be deleted before. */
    @Synchronized
    fun clean() {
        for (alias in computers.leftoverKeys()) {
            // It stays listed until it is really gone, so that a later run tries again.
            if (runCatching { vault.delete(alias) }.isSuccess) computers.leftoverDeleted(alias)
        }
    }

    /** Where the key that goes with this certificate is written, or null if the computer has none. */
    private fun slotOfCertificate(id: ComputerId, address: String): KeySlot? {
        val isKnown = computers.find(id) != null
        val own = KeySlot.Own(id)
        if (isKnown && computers.key(own) != null) return own
        val unanswered = KeySlot.Unanswered(id)
        if (computers.key(unanswered) != null) return unanswered
        val left = KeySlot.AtAddress(address)
        if (isKnown || computers.key(left) == null) return null
        // The first unknown computer that follows there gets it, and from then on only that one.
        computers.moveKey(left, unanswered)
        return unanswered
    }

    /** A key for a computer that has none. One that another computer of the attempt saw is not used again. */
    private fun provisional(): String? {
        val current = computers.key(KeySlot.Provisional)
        if (current != null && current !in shown.values && works(current)) return current
        discardProvisional()
        return make(KeySlot.Provisional, newAlias())
    }

    /** The key goes, also from the memory of the attempt: whoever saw it gets another if it is tried again. */
    private fun discardProvisional() {
        val current = computers.key(KeySlot.Provisional) ?: return
        shown.values.removeAll { it == current }
        discard(KeySlot.Provisional)
    }

    /** The swap left for the attempt after the one in which the key failed, if it still fails. */
    private fun swap(id: ComputerId) {
        if (computers.find(id) != null) {
            prepare(id, reconnecting = false)
            return
        }
        // A computer that isn't known gets the provisional key of the attempt instead.
        val kept = KeySlot.Unanswered(id)
        if (computers.key(kept)?.let(::works) == false) discard(kept)
        failed -= id
    }

    @Synchronized
    private fun pinAnswered(kept: KeySlot, alias: String) {
        if (computers.key(kept) == alias && computers.key(KeySlot.Provisional) == null) {
            computers.moveKey(kept, KeySlot.Provisional)
        }
    }

    /** Recorded before the key exists, so that no key is ever left without a record of it. */
    private fun make(slot: KeySlot, alias: String): String? {
        computers.setKey(slot, alias)
        runCatching { vault.delete(alias) }
        if (runCatching { vault.create(alias) }.isSuccess && works(alias)) return alias
        discard(slot)
        return null
    }

    /** The key goes before its record, so that a crash in between leaves no key without one. */
    private fun discard(slot: KeySlot) {
        val alias = computers.key(slot) ?: return
        if (runCatching { vault.delete(alias) }.isSuccess) {
            computers.setKey(slot, null)
        } else {
            computers.leaveForCleaning(slot)
        }
    }

    /** [to] takes the key of [from]; a key it had before goes. */
    private fun move(from: KeySlot, to: KeySlot) {
        discard(to)
        computers.moveKey(from, to)
    }

    /** Twice in a row, because a single failure can pass. */
    private fun works(alias: String): Boolean = (1..2).any { runCatching { vault.testSignature(alias) }.isSuccess }
}
