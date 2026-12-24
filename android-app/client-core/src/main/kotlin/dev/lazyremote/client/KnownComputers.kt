package dev.lazyremote.client

import java.util.Base64

/**
 * What the phone keeps about each computer, by address: the certificate it pinned, whether the computer
 * authorized this phone, the name of the key it shows to it and a PIN sent that got no answer.
 *
 * The certificate keeps the entry name it always had, so an update of the app keeps the known computers.
 */
class KnownComputers(private val storage: KeyValueStorage) {
    /** The paired computers: the ones whose certificate is pinned. */
    fun addresses(): List<String> = storage.keys()
        .filter { it.startsWith(FINGERPRINT) }
        .map { it.removePrefix(FINGERPRINT) }
        .sorted()

    fun fingerprint(address: String): ByteArray? =
        storage.read(FINGERPRINT + address)?.let { Base64.getDecoder().decode(it) }

    /** Only after an accepted pairing, which also settles any PIN sent before. */
    fun saveFingerprint(address: String, fingerprint: ByteArray) = storage.write(
        mapOf(
            FINGERPRINT + address to Base64.getEncoder().encodeToString(fingerprint),
            UNANSWERED_PIN + address to null,
        ),
    )

    /** Only forgetting the computer erases it: the computer may ask for PINs again and later stop. */
    fun isAuthorized(address: String): Boolean = storage.read(AUTHORIZED + address) == YES

    fun markAuthorized(address: String) = storage.write(mapOf(AUTHORIZED + address to YES))

    fun keyAlias(address: String): String? = storage.read(KEY_ALIAS + address)

    fun saveKeyAlias(address: String, alias: String?) = storage.write(mapOf(KEY_ALIAS + address to alias))

    fun hasUnansweredPin(address: String): Boolean = storage.read(UNANSWERED_PIN + address) == YES

    fun setUnansweredPin(address: String, unanswered: Boolean) =
        storage.write(mapOf(UNANSWERED_PIN + address to YES.takeIf { unanswered }))

    /** Removes every entry about the computer. The key itself is deleted by [PhoneKeys.forget]. */
    fun forget(address: String) = storage.write(
        listOf(FINGERPRINT, AUTHORIZED, KEY_ALIAS, UNANSWERED_PIN).associate { it + address to null },
    )

    private companion object {
        const val FINGERPRINT = "fingerprint:"
        const val AUTHORIZED = "authorized:"
        const val KEY_ALIAS = "key:"
        const val UNANSWERED_PIN = "pin-unanswered:"
        const val YES = "true"
    }
}
