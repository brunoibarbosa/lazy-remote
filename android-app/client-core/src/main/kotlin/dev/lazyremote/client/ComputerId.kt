package dev.lazyremote.client

/** Who a computer is, whatever its address: the SHA-256 of its certificate (SPEC-012). */
@JvmInline
value class ComputerId(val hex: String) {
    companion object {
        fun of(fingerprint: ByteArray): ComputerId = ComputerId(fingerprint.joinToString("") { "%02x".format(it) })
    }
}
