package dev.lazyremote.client

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private fun local(address: String, prefix: Int = 24, broadcast: String? = address.substringBeforeLast('.') + ".255") =
    LocalAddress(address, prefix, broadcast)

private fun network(handle: Long, kind: NetworkKind, name: String, address: LocalAddress) =
    PhoneNetwork(handle, kind, name, listOf(address))

private fun link(name: String, address: LocalAddress) = PhoneInterface(name, listOf(address))

private val WIFI = network(1, NetworkKind.WIFI, "wlan0", local("192.168.0.5"))
private val CABLE = network(2, NetworkKind.CABLE, "eth0", local("10.0.0.7"))
private val MOBILE = network(3, NetworkKind.MOBILE, "rmnet_data0", local("10.200.3.4", 30))
private val VPN = network(4, NetworkKind.VPN, "tun0", local("10.8.0.2"))
private val HOTSPOT = link("ap0", local("192.168.43.1"))
private val USB = link("rndis0", local("192.168.42.129"))

/** A phone as Android tells it: the interfaces of its networks are among all of them. */
private fun phone(vararg networks: PhoneNetwork, others: List<PhoneInterface> = emptyList()) = LocalNetworks(
    networks.toList(),
    networks.map { PhoneInterface(checkNotNull(it.interfaceName), it.addresses) } + others,
)

private fun LocalNetworks.everything() = destinations(emptySet(), emptyList())

class LocalNetworksTest {

    /** SPEC-012 AC-35: each line of the table of paths. */
    @Test
    fun `each computer is reached by the path of the table`() {
        val phone = phone(WIFI, MOBILE, others = listOf(HOTSPOT))

        assertEquals(Route.Through(1), phone.routeTo("192.168.0.10"))
        assertEquals(Route.Default, phone.routeTo("192.168.43.20"))
        assertEquals(Route.Default, phone.routeTo("127.0.0.1"))
        assertEquals(Route.Through(1), phone.routeTo("192.168.1.10"))
        assertEquals(Route.Through(1), phone.routeTo("8.8.8.8"))
        assertEquals(Route.Through(1), phone.routeTo("10.200.3.5"), "the range of mobile data is not a path")
    }

    /** SPEC-012 AC-35. */
    @Test
    fun `with Wi-Fi and cable each computer goes by its network, and the others by the first`() {
        val phone = phone(WIFI, CABLE)

        assertTrue(phone.isAvailable)
        assertEquals(Route.Through(1), phone.routeTo("192.168.0.10"))
        assertEquals(Route.Through(2), phone.routeTo("10.0.0.9"))
        assertEquals(Route.Through(1), phone.routeTo("172.16.0.1"))
        assertEquals(Route.Through(2), phone(CABLE, WIFI).routeTo("172.16.0.1"))
    }

    /** SPEC-012 AC-35. */
    @Test
    fun `between two networks with the range of the computer, the most specific and then the first`() {
        val cable = network(2, NetworkKind.CABLE, "eth0", local("192.168.0.6"))
        val wide = network(1, NetworkKind.WIFI, "wlan0", local("192.168.0.5", prefix = 16))

        assertEquals(Route.Through(1), phone(WIFI, cable).routeTo("192.168.0.10"))
        assertEquals(Route.Through(2), phone(cable, WIFI).routeTo("192.168.0.10"))
        assertEquals(Route.Through(2), phone(wide, cable).routeTo("192.168.0.10"))
    }

    /** SPEC-012 AC-31, AC-32, AC-36. */
    @Test
    fun `the hotspot of the phone is a local network, asked and reached by the default path`() {
        for (phone in listOf(phone(others = listOf(HOTSPOT)), phone(MOBILE, others = listOf(HOTSPOT)))) {
            assertTrue(phone.isAvailable)
            assertEquals(Route.Default, phone.routeTo("192.168.43.20"))
            assertEquals(Route.Default, phone.routeTo("192.168.0.10"))
            assertEquals(
                listOf(
                    Destination(Route.Default, "192.168.43.1", "255.255.255.255", 47_321),
                    Destination(Route.Default, "192.168.43.1", "192.168.43.255", 47_321),
                ),
                phone.everything(),
            )
        }
    }

    /** SPEC-012 AC-31. */
    @Test
    fun `the USB cable that shares the internet of the phone is a local network`() {
        val phone = phone(MOBILE, others = listOf(USB))

        assertTrue(phone.isAvailable)
        assertEquals(Route.Default, phone.routeTo("192.168.42.50"))
        assertEquals(setOf("192.168.42.129"), phone.everything().map { it.from }.toSet())
    }

    /** SPEC-012 AC-31. */
    @Test
    fun `mobile data alone is not a local network, even with a broadcast address`() {
        val renamed = link("v4-rmnet_data0", MOBILE.addresses.single())
        val phone = phone(MOBILE, others = listOf(renamed))

        assertFalse(phone.isAvailable)
        assertEquals(Route.Default, phone.routeTo("192.168.0.10"))
        assertEquals(emptyList(), phone.destinations(setOf(5_000), listOf("192.168.0.10:47321")))
    }

    /** SPEC-012 AC-31, AC-35. */
    @Test
    fun `a VPN is not a local network and gets no question`() {
        assertFalse(phone(VPN).isAvailable)
        assertFalse(phone(MOBILE, VPN).isAvailable)

        val phone = phone(WIFI, VPN)
        assertEquals(Route.Through(1), phone.routeTo("192.168.0.10"))
        assertEquals(setOf(Route.Through(1)), phone.everything().map { it.route }.toSet())
    }

    /** SPEC-012 AC-35: out of the Wi-Fi, a computer that is only in the VPN would not be there. */
    @Test
    fun `a computer in the range of a VPN goes by the default path`() {
        val phone = phone(WIFI, VPN)

        assertEquals(Route.Default, phone.routeTo("10.8.0.9"))
        assertEquals(Route.Through(1), phone.routeTo("10.9.0.9"))
        assertEquals(
            listOf(Destination(Route.Default, null, "10.8.0.9", 47_321)),
            phone.destinations(emptySet(), listOf("10.8.0.9:47321")).filter { it.host == "10.8.0.9" },
        )
    }

    /** SPEC-012 AC-31. */
    @Test
    fun `another interface only counts with a private IPv4 address and broadcast`() {
        val others = listOf(
            link("public0", local("8.8.8.8")),
            link("no-broadcast0", local("192.168.9.1", broadcast = null)),
            link("ipv6", LocalAddress("fe80::1", 64, null)),
            link("loop", local("127.0.0.2")),
        )

        assertFalse(phone(others = others).isAvailable)
    }

    /** SPEC-012 AC-32. */
    @Test
    fun `a question goes out of each local network to every port, and straight to each IPv4 address`() {
        val phone = phone(WIFI, others = listOf(HOTSPOT))

        val destinations = phone.destinations(
            setOf(5_000),
            listOf("192.168.0.10:47321", "172.16.9.9:5000", "[fe80::1]:47321", "192.168.0.10:47321"),
        )

        val wifi = listOf("255.255.255.255", "192.168.0.255").flatMap { host ->
            listOf(47_321, 5_000).map { Destination(Route.Through(1), null, host, it) }
        }
        val hotspot = listOf("255.255.255.255", "192.168.43.255").flatMap { host ->
            listOf(47_321, 5_000).map { Destination(Route.Default, "192.168.43.1", host, it) }
        }
        val straight = listOf(
            Destination(Route.Through(1), null, "192.168.0.10", 47_321),
            Destination(Route.Through(1), null, "172.16.9.9", 5_000),
        )
        assertEquals((wifi + hotspot + straight).toSet(), destinations.toSet())
        assertEquals(wifi.size + hotspot.size + straight.size, destinations.size)
    }

    /** SPEC-012 AC-32. */
    @Test
    fun `a network without a broadcast address gets the limited one, on the port of the product`() {
        val phone = phone(network(1, NetworkKind.WIFI, "wlan0", local("192.168.0.5", broadcast = null)))

        assertEquals(listOf(Destination(Route.Through(1), null, "255.255.255.255", 47_321)), phone.everything())
    }

    /** SPEC-012 AC-35. */
    @Test
    fun `IPv6 ranges are matched too`() {
        val cable = network(2, NetworkKind.CABLE, "eth0", LocalAddress("fd00::1", 64, null))

        assertEquals(Route.Through(2), phone(WIFI, cable).routeTo("fd00::5"))
        assertEquals(Route.Through(1), phone(WIFI, cable).routeTo("fd11::5"))
        assertEquals(Route.Default, phone(WIFI, cable).routeTo("::1"))
    }
}
