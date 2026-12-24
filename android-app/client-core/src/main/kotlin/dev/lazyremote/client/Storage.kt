package dev.lazyremote.client

/** A few named texts that outlive the app, such as a preferences file of the phone. */
interface KeyValueStorage {
    fun read(key: String): String?

    fun keys(): Set<String>

    /** Writes all changes at once, without waiting for the disk; a null value removes the key. */
    fun write(changes: Map<String, String?>)
}
