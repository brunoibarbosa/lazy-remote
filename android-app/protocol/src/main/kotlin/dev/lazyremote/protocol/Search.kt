package dev.lazyremote.protocol

import java.nio.ByteBuffer

// The search on the local network of docs/specs/SPEC-012-known-computers.md: the phone asks by UDP and the computer
// answers with who it is and where it listens. Each message is one datagram, and the search has a version of its own,
// which does not follow PROTOCOL_VERSION.

/** A question is larger than an answer, so that nobody can use a computer to flood someone else. */
const val SEARCH_QUESTION_BYTES: Int = 64
const val SEARCH_ANSWER_BYTES: Int = 55
const val SEARCH_NONCE_BYTES: Int = 16

private const val SEARCH_VERSION: Byte = 1
private const val FINGERPRINT_BYTES = 32
private val QUESTION_MAGIC = "LZRQ".toByteArray(Charsets.US_ASCII)
private val ANSWER_MAGIC = "LZRA".toByteArray(Charsets.US_ASCII)

/** What the phone asks. [nonce] is random and new in each question. */
class SearchQuestion(val nonce: ByteArray) {
    init {
        require(nonce.size == SEARCH_NONCE_BYTES) { "the nonce has $SEARCH_NONCE_BYTES bytes" }
    }

    /** The datagram, padded with zeros. */
    fun encode(): ByteArray = searchDatagram(SEARCH_QUESTION_BYTES, QUESTION_MAGIC).put(nonce).array()

    override fun equals(other: Any?): Boolean = other is SearchQuestion && nonce.contentEquals(other.nonce)
    override fun hashCode(): Int = nonce.contentHashCode()
}

/**
 * What a computer says of itself, which proves nothing: the certificate is checked in TLS. [port] is its TCP port and
 * [fingerprint] the SHA-256 of its certificate.
 */
class SearchAnswer(val nonce: ByteArray, val port: Int, val fingerprint: ByteArray) {
    init {
        require(nonce.size == SEARCH_NONCE_BYTES) { "the nonce has $SEARCH_NONCE_BYTES bytes" }
        require(port in 1..0xffff) { "the port is from 1 to 65535" }
        require(fingerprint.size == FINGERPRINT_BYTES) { "the fingerprint has $FINGERPRINT_BYTES bytes" }
    }

    fun encode(): ByteArray =
        searchDatagram(SEARCH_ANSWER_BYTES, ANSWER_MAGIC).put(nonce).putShort(port.toShort()).put(fingerprint).array()

    override fun equals(other: Any?): Boolean =
        other is SearchAnswer &&
            nonce.contentEquals(other.nonce) &&
            port == other.port &&
            fingerprint.contentEquals(other.fingerprint)

    override fun hashCode(): Int = 31 * (31 * nonce.contentHashCode() + port) + fingerprint.contentHashCode()
}

/** The question in [datagram], the whole of what arrived, or null when it is not one. The padding is not checked. */
fun decodeSearchQuestion(datagram: ByteArray): SearchQuestion? {
    val body = searchBody(datagram, SEARCH_QUESTION_BYTES, QUESTION_MAGIC) ?: return null
    return SearchQuestion(body.read(SEARCH_NONCE_BYTES))
}

/** The answer in [datagram], the whole of what arrived, or null when it is not one. */
fun decodeSearchAnswer(datagram: ByteArray): SearchAnswer? {
    val body = searchBody(datagram, SEARCH_ANSWER_BYTES, ANSWER_MAGIC) ?: return null
    val nonce = body.read(SEARCH_NONCE_BYTES)
    val port = body.short.toInt() and 0xffff
    if (port == 0) return null
    return SearchAnswer(nonce, port, body.read(FINGERPRINT_BYTES))
}

/** A datagram of [size] bytes of zeros, with the magic and the version written. */
private fun searchDatagram(size: Int, magic: ByteArray): ByteBuffer =
    ByteBuffer.allocate(size).put(magic).put(SEARCH_VERSION)

/** What follows the magic and the version, or null for another size, magic or version. */
private fun searchBody(datagram: ByteArray, size: Int, magic: ByteArray): ByteBuffer? {
    if (datagram.size != size) return null
    val body = ByteBuffer.wrap(datagram)
    if (!magic.contentEquals(body.read(magic.size)) || body.get() != SEARCH_VERSION) return null
    return body
}

private fun ByteBuffer.read(size: Int): ByteArray = ByteArray(size).also { get(it) }
