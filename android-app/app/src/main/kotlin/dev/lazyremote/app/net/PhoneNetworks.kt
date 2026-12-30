package dev.lazyremote.app.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import dev.lazyremote.client.LocalAddress
import dev.lazyremote.client.NetworkKind
import dev.lazyremote.client.PhoneInterface
import dev.lazyremote.client.PhoneNetwork
import java.io.Closeable
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.nio.ByteBuffer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** How long after a loss the interfaces are read once more, for the address of the lost network to have left. */
private const val SETTLE_MS = 1_000L

/** What Android says of the networks of the phone, as the connection flow takes it. */
data class PhoneNetworkState(val networks: List<PhoneNetwork>, val interfaces: List<PhoneInterface>)

/**
 * The networks of the phone, for the rules of SPEC-012, "Rede do celular": those that Android informs, followed as they
 * change, and the interfaces that are up. No name of a network is read, and nothing goes to the log.
 *
 * [interfaces] reads the interfaces.
 */
class PhoneNetworks(
    context: Context,
    private val interfaces: () -> List<PhoneInterface> = ::upInterfaces,
    private val settleMs: Long = SETTLE_MS,
) : Closeable {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)

    // The notices and the first question take the same networks: of one outside it, the loss would never be told.
    private val request = everyNetwork()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // The notices come on a thread of Android and [read] runs on another: this guards what both change.
    private val lock = Any()
    // In the order Android told of them, which says which one is the first (SPEC-012 AC-35).
    private val told = LinkedHashMap<Network, Told>()
    private var others = emptyList<PhoneInterface>()
    private val current = MutableStateFlow(PhoneNetworkState(emptyList(), emptyList()))

    /** As of the last notice or [read]. */
    val state: StateFlow<PhoneNetworkState> = current.asStateFlow()

    /** What Android told of one network so far. */
    private class Told(var capabilities: NetworkCapabilities? = null, var links: LinkProperties? = null)

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
            synchronized(lock) {
                told.getOrPut(network, ::Told).capabilities = capabilities
                publish()
            }
        }

        override fun onLinkPropertiesChanged(network: Network, links: LinkProperties) {
            synchronized(lock) {
                told.getOrPut(network, ::Told).links = links
                others = interfaces()
                publish()
            }
        }

        override fun onLost(network: Network) {
            synchronized(lock) {
                told.remove(network)
                others = interfaces()
                publish()
            }
            // Android can tell of the loss before the address leaves the interface, and nothing tells when it does.
            scope.launch {
                delay(settleMs)
                read()
            }
        }
    }

    init {
        // The notices wait for this: what they tell is newer than what is asked here.
        synchronized(lock) {
            connectivity.registerNetworkCallback(request, callback)
            // Android tells of the networks that are there a moment later, and the first question can't miss them.
            told.putAll(atStart())
            publish()
        }
        // No notice may come for the interfaces of the start, like the access point's.
        scope.launch { read() }
    }

    /**
     * Reads the interfaces again, off the main thread. The access point and the USB cable of the phone come up without
     * any notice, so whoever is about to ask or to connect reads first.
     */
    suspend fun read(): PhoneNetworkState = withContext(Dispatchers.IO) {
        synchronized(lock) {
            others = interfaces()
            publish()
        }
    }

    /** Stops following the networks. */
    override fun close() {
        scope.cancel()
        runCatching { connectivity.unregisterNetworkCallback(callback) }
    }

    /** With [lock] held: tells what there is now. */
    private fun publish(): PhoneNetworkState {
        val informed = told.mapNotNull { (network, of) ->
            phoneNetwork(network.networkHandle, of.capabilities, of.links)
        }
        return PhoneNetworkState(informed, others).also { current.value = it }
    }

    /** The networks there are now that the notices are sure to take. */
    @Suppress("DEPRECATION") // getAllNetworks: the only way to know, before any notice, which networks are there.
    private fun atStart(): Map<Network, Told> = connectivity.allNetworks.mapNotNull { network ->
        val capabilities = connectivity.getNetworkCapabilities(network)?.takeIf(::isAsked) ?: return@mapNotNull null
        network to Told(capabilities, connectivity.getLinkProperties(network))
    }.toMap()

    /** Whether [request] takes a network with these capabilities. */
    private fun isAsked(capabilities: NetworkCapabilities): Boolean = when {
        // A VPN can leave this app out, and nothing here says so: when it takes the app, its notice brings it.
        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> false
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> request.canBeSatisfiedBy(capabilities)
        // Android 10 can't ask the request itself: these two are what it holds by default.
        else -> capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED) &&
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_TRUSTED)
    }
}

/** Every network, with or without internet, and a VPN too, which a request leaves out unless NOT_VPN is taken off. */
private fun everyNetwork(): NetworkRequest =
    NetworkRequest.Builder().removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build()

/** The interfaces that are up and aren't loopback, with their IPv4 addresses, also those Android doesn't inform. */
internal fun upInterfaces(): List<PhoneInterface> {
    val all = runCatching { NetworkInterface.getNetworkInterfaces()?.toList() }.getOrNull().orEmpty()
    return all.mapNotNull { nic ->
        // An interface can go away between the list and the questions about it.
        runCatching {
            val addresses = nic.interfaceAddresses.mapNotNull { own ->
                val address = own.address as? Inet4Address ?: return@mapNotNull null
                LocalAddress(address.hostAddress!!, own.networkPrefixLength.toInt(), own.broadcast?.hostAddress)
            }
            PhoneInterface(nic.name, addresses).takeIf { nic.isUp && !nic.isLoopback && addresses.isNotEmpty() }
        }.getOrNull()
    }
}

/** A network as Android told of it, or null while it has no IPv4 address. */
private fun phoneNetwork(handle: Long, capabilities: NetworkCapabilities?, links: LinkProperties?): PhoneNetwork? {
    if (capabilities == null || links == null) return null
    val addresses = ipv4(links)
    if (addresses.isEmpty()) return null
    return PhoneNetwork(handle, kindOf(capabilities), links.interfaceName, addresses)
}

private fun kindOf(capabilities: NetworkCapabilities): NetworkKind = when {
    // A VPN also says that it has the transports of the network under it.
    capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> NetworkKind.VPN
    capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> NetworkKind.WIFI
    capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> NetworkKind.CABLE
    capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> NetworkKind.MOBILE
    else -> NetworkKind.OTHER
}

private fun ipv4(links: LinkProperties): List<LocalAddress> = links.linkAddresses.mapNotNull { link ->
    val address = link.address as? Inet4Address ?: return@mapNotNull null
    LocalAddress(address.hostAddress!!, link.prefixLength, broadcastOf(address, link.prefixLength))
}

/** The broadcast address of a subnet; one of two addresses or less has none. */
private fun broadcastOf(address: Inet4Address, prefix: Int): String? {
    if (prefix > 30) return null
    val bits = ByteBuffer.wrap(address.address).int or (-1 ushr prefix)
    return InetAddress.getByAddress(ByteBuffer.allocate(4).putInt(bits).array()).hostAddress
}
