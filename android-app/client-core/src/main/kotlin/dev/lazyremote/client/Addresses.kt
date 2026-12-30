package dev.lazyremote.client

import java.net.InetAddress
import java.net.URI

private const val MAX_PORT = 65_535
private const val MAX_QR_ADDRESSES = 3

/**
 * The address of a computer, typed or read from a QR Code (SPEC-002). [host] is an IP, never a name, and is always
 * written the same way.
 */
data class HostAddress(val host: String, val port: Int) {
    /** `IP:port`, or `[IPv6]:port`: how an address is compared, kept and shown. */
    override fun toString(): String = if (':' in host) "[$host]:$port" else "$host:$port"
}

/** [text] as `IP:port` or `[IPv6]:port`, or null when it isn't one. */
fun parseAddress(text: String): HostAddress? {
    val trimmed = text.trim()
    val separator = trimmed.lastIndexOf(':')
    if (separator <= 0) return null
    val host = trimmed.substring(0, separator).trim('[', ']')
    val port = trimmed.substring(separator + 1).toIntOrNull()?.takeIf { it in 1..MAX_PORT } ?: return null
    // An IPv6 address is only checked for what it is written with, as it always was.
    val written = ipv4(host) ?: host.takeIf { ':' in it && it.all(::isIpv6Character) }?.lowercase() ?: return null
    return HostAddress(written, port)
}

/**
 * The addresses of a QR Code, one to three, each as `IP:port`, or null for any other content (SPEC-002, AC-23). One
 * address is written as it is typed; more than one are IPv4 addresses separated by `/`, with the port once at the end.
 */
fun parseQrCode(content: String): List<String>? {
    val parts = content.trim().split('/')
    if (parts.size == 1) return parseAddress(parts.single())?.let { listOf(it.toString()) }
    if (parts.size > MAX_QR_ADDRESSES) return null
    val (lastHost, lastPort) = parts.last().split(':').takeIf { it.size == 2 } ?: return null
    val port = lastPort.takeIf { text -> text.all { it in '0'..'9' } }?.toIntOrNull()
    if (port == null || port !in 1..MAX_PORT) return null
    val hosts = (parts.dropLast(1) + lastHost).map { ipv4(it) ?: return null }
    if (hosts.distinct().size != hosts.size) return null
    return hosts.map { HostAddress(it, port).toString() }
}

/** The bytes of the IP address [host], four or sixteen, or null when it isn't one. A name is never looked up. */
internal fun ipBytes(host: String): ByteArray? {
    ipv4(host)?.let { written -> return written.split('.').map { it.toInt().toByte() }.toByteArray() }
    if (':' !in host) return null
    // Only what URI accepts as an IPv6 literal goes on: InetAddress would look anything else up as a name.
    return runCatching {
        URI("ip://[$host]")
        InetAddress.getByName(host).address
    }.getOrNull()
}

/** Whether the first [prefix] bits of [address] are those of [network]. */
internal fun isInRange(address: ByteArray, network: ByteArray, prefix: Int): Boolean =
    address.size == network.size &&
        (0 until minOf(prefix, address.size * 8)).all { bit ->
            (address[bit / 8].toInt() xor network[bit / 8].toInt()) and (0x80 shr (bit % 8)) == 0
        }

internal fun isPrivateIpv4(address: ByteArray): Boolean = PRIVATE_IPV4.any { it.holds(address) }

internal fun isLoopback(address: ByteArray): Boolean = LOOPBACK.any { it.holds(address) }

/** The private and local ranges of SPEC-001, "Transporte": the same as the filter of the host. */
internal fun isPrivateOrLocal(address: ByteArray): Boolean =
    isPrivateIpv4(address) || isLoopback(address) || LINK_AND_UNIQUE_LOCAL.any { it.holds(address) }

private class Range(host: String, private val prefix: Int) {
    private val network = requireNotNull(ipBytes(host))

    fun holds(address: ByteArray) = isInRange(address, network, prefix)
}

private val PRIVATE_IPV4 = listOf(Range("10.0.0.0", 8), Range("172.16.0.0", 12), Range("192.168.0.0", 16))
private val LOOPBACK = listOf(Range("127.0.0.0", 8), Range("::1", 128))
private val LINK_AND_UNIQUE_LOCAL = listOf(Range("169.254.0.0", 16), Range("fe80::", 10), Range("fc00::", 7))

/** [text] as four numbers from 0 to 255, written without leading zeros, or null when it isn't an IPv4 address. */
private fun ipv4(text: String): String? {
    val parts = text.split('.')
    val isValid = parts.size == 4 &&
        parts.all { part -> part.length in 1..3 && part.all { it in '0'..'9' } && part.toInt() <= 255 }
    return if (isValid) parts.joinToString(".") { it.toInt().toString() } else null
}

private fun isIpv6Character(char: Char): Boolean =
    char in '0'..'9' || char in 'a'..'f' || char in 'A'..'F' || char == ':' || char == '.'
