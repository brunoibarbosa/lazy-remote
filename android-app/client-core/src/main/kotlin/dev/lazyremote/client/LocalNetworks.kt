package dev.lazyremote.client

/** The TCP and UDP port of a computer that wasn't told another one. */
const val DEFAULT_PORT: Int = 47_321

private const val LIMITED_BROADCAST = "255.255.255.255"

/** What Android tells about the networks of the phone, before any rule. */
data class PhoneNetwork(
    val handle: Long,
    val kind: NetworkKind,
    val interfaceName: String?,
    val addresses: List<LocalAddress>,
)

/** What a network of Android is made of. */
enum class NetworkKind { WIFI, CABLE, MOBILE, VPN, OTHER }

/** An interface of the phone that is up and not a loopback. */
data class PhoneInterface(val name: String, val addresses: List<LocalAddress>)

/** An address of the phone, the length of its network and the broadcast address, when the interface has one. */
data class LocalAddress(val address: String, val prefix: Int, val broadcast: String?)

/** The way a connection or a question leaves the phone. */
sealed interface Route {
    /** Whatever Android does on its own. */
    data object Default : Route

    /** By the network of Android with this [handle]. */
    data class Through(val handle: Long) : Route
}

/** Where a question goes, by [route] and, when [from] is there, out of the interface that has that address. */
data class Destination(val route: Route, val from: String?, val host: String, val port: Int)

/** The rules of SPEC-012, "Rede do celular". */
class LocalNetworks(networks: List<PhoneNetwork>, interfaces: List<PhoneInterface>) {
    /** The Wi-Fi and cable networks that Android tells about. */
    private val reported = networks.filter { it.kind == NetworkKind.WIFI || it.kind == NetworkKind.CABLE }

    /**
     * The addresses of other interfaces that make a local network, as the hotspot of the phone and the USB cable that
     * shares its internet: private IPv4 with broadcast, and of neither mobile data nor a VPN.
     */
    private val shared: List<LocalAddress> = run {
        // Besides mobile data and VPN, the Wi-Fi and cable ones are left out: they are already in `reported`.
        val taken = networks.filter { it.kind != NetworkKind.OTHER }
        val names = taken.mapNotNull { it.interfaceName }
        val addresses = taken.flatMap { network -> network.addresses.map { it.address } }
        interfaces.filterNot { it.name in names }
            .flatMap { it.addresses }
            .filter { it.address !in addresses && it.broadcast != null }
            .filter { local -> ipBytes(local.address)?.let(::isPrivateIpv4) == true }
    }

    /** Those of a VPN: not a local network, but its computers are only reached by the way that Android chooses. */
    private val tunnel: List<LocalAddress> =
        networks.filter { it.kind == NetworkKind.VPN }.flatMap { it.addresses }

    /** Whether the phone has a local network. Without one there is nobody to ask. */
    val isAvailable: Boolean get() = reported.isNotEmpty() || shared.isNotEmpty()

    /** The way to the computer at [host], by the table of SPEC-012. */
    fun routeTo(host: String): Route {
        val target = ipBytes(host)
        if (target != null) {
            // The most specific range wins, and among equals the first network that Android told about.
            reported.mapNotNull { network -> network.addresses.longestRangeOf(target)?.let { network to it } }
                .maxByOrNull { (_, prefix) -> prefix }
                ?.let { (network, _) -> return Route.Through(network.handle) }
            if (isLoopback(target) || (shared + tunnel).longestRangeOf(target) != null) return Route.Default
        }
        return reported.firstOrNull()?.let { Route.Through(it.handle) } ?: Route.Default
    }

    /**
     * Where a question goes (SPEC-012, "Para onde"): by broadcast out of each local network, to [DEFAULT_PORT] and to
     * [ports], and straight to each IPv4 address of [addresses]. Nowhere without a local network.
     */
    fun destinations(ports: Set<Int>, addresses: List<String>): List<Destination> {
        if (!isAvailable) return emptyList()
        val everyPort = setOf(DEFAULT_PORT) + ports
        fun broadcast(route: Route, from: String?, hosts: List<String>) =
            hosts.flatMap { host -> everyPort.map { Destination(route, from, host, it) } }

        val onEachNetwork = reported.flatMap { network ->
            val hosts = listOf(LIMITED_BROADCAST) + network.addresses.mapNotNull { it.broadcast }
            broadcast(Route.Through(network.handle), null, hosts)
        }
        val onEachInterface = shared.flatMap {
            broadcast(Route.Default, it.address, listOfNotNull(LIMITED_BROADCAST, it.broadcast))
        }
        val straight = addresses.mapNotNull(::parseAddress)
            .filter { ':' !in it.host }
            .map { Destination(routeTo(it.host), null, it.host, it.port) }
        return (onEachNetwork + onEachInterface + straight).distinct()
    }

    /** The longest network of these addresses that [target] is in, or null when it is in none. */
    private fun List<LocalAddress>.longestRangeOf(target: ByteArray): Int? =
        filter { local -> ipBytes(local.address)?.let { isInRange(target, it, local.prefix) } == true }
            .maxOfOrNull { it.prefix }
}
