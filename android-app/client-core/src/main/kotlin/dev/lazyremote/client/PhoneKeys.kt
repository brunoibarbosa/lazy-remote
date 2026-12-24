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
 * The key the phone shows to each computer in every connection. A key that does not work would break the
 * TLS handshake, so it is tried first, and replaced or left out when it fails.
 */
class PhoneKeys(
    private val computers: KnownComputers,
    private val vault: KeyVault,
    private val newAlias: () -> String = { "computer-${UUID.randomUUID()}" },
) {
    /**
     * The name of the key for [address], or null to connect without one, with the PIN. While
     * [reconnecting], a bad key is left out instead of replaced, since the token is enough.
     */
    fun prepare(address: String, reconnecting: Boolean): String? {
        val current = computers.keyAlias(address)
        if (current != null && works(current)) return current
        if (reconnecting) return null
        val alias = current ?: newAlias()
        // Recorded before the key exists, so that no key is ever left without a record of it.
        computers.saveKeyAlias(address, alias)
        runCatching { vault.delete(alias) }
        if (runCatching { vault.create(alias) }.isSuccess && works(alias)) return alias
        runCatching { vault.delete(alias) }
        return null
    }

    /**
     * A PIN is about to leave the phone. Without an answer, the computer may have accepted it and
     * authorized the key, which is then kept. Call the result when the answer arrives.
     */
    fun pinSent(address: String): () -> Unit {
        val earlier = computers.hasUnansweredPin(address)
        computers.setUnansweredPin(address, true)
        return { if (!earlier) computers.setUnansweredPin(address, false) }
    }

    /** The phone gave up pairing with [address] for the first time: the key is not needed any more. */
    fun abandon(address: String) {
        if (computers.fingerprint(address) != null || computers.hasUnansweredPin(address)) return
        deleteKey(address)
    }

    /** "Forget computer": the key and everything else about it. */
    fun forget(address: String) {
        deleteKey(address)
        computers.forget(address)
    }

    private fun deleteKey(address: String) {
        computers.keyAlias(address)?.let { runCatching { vault.delete(it) } }
        computers.saveKeyAlias(address, null)
    }

    /** Twice in a row, because a single failure can pass. */
    private fun works(alias: String): Boolean = (1..2).any { runCatching { vault.testSignature(alias) }.isSuccess }
}
