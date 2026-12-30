package dev.lazyremote.client

import org.junit.jupiter.api.Test
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The check the app did before this one, kept here to compare with. */
private fun acceptedBefore(address: String): Pair<String, Int>? {
    val trimmed = address.trim()
    val separator = trimmed.lastIndexOf(':')
    if (separator <= 0) return null
    val host = trimmed.substring(0, separator).trim('[', ']')
    val octets = host.split('.')
    val isIpv4 = octets.size == 4 && octets.all { part ->
        part.isNotEmpty() && part.length <= 3 && part.all { it in '0'..'9' } && part.toInt() in 0..255
    }
    val isIpv6 = host.contains(':') &&
        host.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' || it == ':' || it == '.' }
    val port = trimmed.substring(separator + 1).toIntOrNull() ?: return null
    if (host.isEmpty() || (!isIpv4 && !isIpv6) || port !in 1..65_535) return null
    return (if (isIpv4) octets.joinToString(".") { it.toInt().toString() } else host.lowercase()) to port
}

class AddressesTest {

    /** SPEC-002, FR-001: an address is an IP and a port, never a name. */
    @Test
    fun `an IP and a port are accepted, and written in one way`() {
        val accepted = mapOf(
            "192.168.0.10:47321" to "192.168.0.10:47321",
            "  10.0.0.1:1\n" to "10.0.0.1:1",
            "192.168.000.010:65535" to "192.168.0.10:65535",
            "[192.168.0.10]:80" to "192.168.0.10:80",
            "[fe80::1]:47321" to "[fe80::1]:47321",
            "FE80::ABCD:47321" to "[fe80::abcd]:47321",
            "::1:80" to "[::1]:80",
        )

        accepted.forEach { (text, written) -> assertEquals(written, parseAddress(text)?.toString(), text) }
    }

    /** SPEC-002, "Erros": an address in an invalid format. */
    @Test
    fun `what is not an IP and a port is not an address`() {
        val refused = listOf(
            "", " ", "192.168.0.10", "192.168.0.10:", ":47321", "192.168.0.10:0", "192.168.0.10:65536",
            "192.168.0.10:porta", "192.168.0.10 :47321", "desktop:47321", "desktop.lan:47321", "192.168.0:47321",
            "192.168.0.256:47321", "192.168.0.1000:47321", "1.2.3.4.5:47321", "[]:47321", "fe80::g:47321",
            "http://192.168.0.10:47321",
        )

        refused.forEach { assertNull(parseAddress(it), it) }
    }

    /** SPEC-002, FR-001: what the app accepted goes on being accepted, and nothing else. */
    @Test
    fun `it accepts what the app accepted before`() {
        val pieces = listOf(
            "1", "0", "00", "9", "255", "256", "192", ".", ".", ".", ":", ":", "::", "[", "]", "a", "F", "g", " ",
            "-", "+", "/", "%", "47321", "65535", "65536",
        )
        val random = Random(1)
        var accepted = 0
        repeat(100_000) {
            val text = if (random.nextBoolean()) {
                List(random.nextInt(10)) { pieces.random(random) }.joinToString("")
            } else {
                List(4) { pieces.take(7).random(random) }.joinToString(".") + ":" + pieces.random(random)
            }
            val address = parseAddress(text)
            assertEquals(acceptedBefore(text), address?.let { it.host to it.port }, "'$text'")
            if (address != null) {
                accepted++
                assertEquals(address, parseAddress(address.toString()), "'$text'")
            }
        }
        assertTrue(accepted > 1_000, "only $accepted accepted")
    }

    /** SPEC-002 AC-23: both formats of the QR Code. */
    @Test
    fun `a QR Code has one address, or up to three IPv4 addresses with the port once`() {
        assertEquals(listOf("192.168.0.10:47321"), parseQrCode("192.168.0.10:47321"))
        assertEquals(listOf("[fe80::1]:47321"), parseQrCode(" [fe80::1]:47321\n"))
        assertEquals(listOf("192.168.0.10:5000", "10.0.0.5:5000"), parseQrCode("192.168.0.10/10.0.0.5:5000"))
        assertEquals(
            listOf("192.168.0.10:1", "10.0.0.5:1", "172.16.0.2:1"),
            parseQrCode("192.168.0.10/10.0.0.5/172.016.0.002:1"),
        )
    }

    /** SPEC-002 AC-23: an invalid address, more than three or other content refuse the whole code. */
    @Test
    fun `anything else refuses the whole code`() {
        val refused = listOf(
            "", "hello", "http://192.168.0.10:47321", "WIFI:T:WPA;S:home;;", "192.168.0.10",
            "192.168.0.10/10.0.0.5", "192.168.0.10/10.0.0.5:", "192.168.0.10/10.0.0.5:0",
            "192.168.0.10/10.0.0.5:65536", "192.168.0.10/10.0.0.5:+80", "192.168.0.10/desktop:47321",
            "192.168.0.10/10.0.0.256:47321", "192.168.0.10//10.0.0.5:47321", "/10.0.0.5:47321",
            "192.168.0.10/:47321", "192.168.0.10:47321/", "192.168.0.10/ 10.0.0.5:47321",
            "192.168.0.10/10.0.0.5:47321:1", "192.168.0.10/[fe80::1]:47321", "fe80::1/192.168.0.10:47321",
            "10.0.0.1/10.0.0.2/10.0.0.3/10.0.0.4:47321",
            // Repeated outside the format: the port in each address, or an address twice.
            "192.168.0.10:47321/10.0.0.5:47321", "192.168.0.10/192.168.0.10:47321",
            "192.168.0.10/192.168.000.010:47321",
        )

        refused.forEach { assertNull(parseQrCode(it), it) }
    }

    /** SPEC-002, FR-001. */
    @Test
    fun `a name is never looked up`() {
        assertEquals(4, ipBytes("10.0.0.1")?.size)
        assertEquals(16, ipBytes("fe80::1")?.size)
        listOf("localhost", "desktop.lan", "a:b", "zz::1", "").forEach { assertNull(ipBytes(it), it) }
    }
}
