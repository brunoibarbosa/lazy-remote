package dev.lazyremote.app.net

import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.Looper
import dev.lazyremote.client.LocalAddress
import dev.lazyremote.client.NetworkKind
import dev.lazyremote.client.PhoneInterface
import dev.lazyremote.client.PhoneNetwork
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowConnectivityManager
import org.robolectric.shadows.ShadowNetwork
import org.robolectric.util.ReflectionHelpers

/** The networks of the phone (SPEC-012, "Rede do celular") as Android's notices tell them. */
@RunWith(RobolectricTestRunner::class)
class PhoneNetworksTest {
    private val app = RuntimeEnvironment.getApplication()
    private val android = shadowOf(app.getSystemService(ConnectivityManager::class.java))
    private val followed = mutableListOf<PhoneNetworks>()

    /** The interfaces of the phone, which each reading takes. */
    @Volatile
    private var interfaces = emptyList<PhoneInterface>()
    private val readers = CopyOnWriteArrayList<Thread>()

    @Before
    fun noNetworks() = android.clearAllNetworks()

    @After
    fun closeAll() = followed.forEach(PhoneNetworks::close)

    @Test
    fun `SPEC-012 AC-35 - each network has its kind, its interface and its IPv4 addresses`() {
        val phone = follow()
        up(1, NetworkCapabilities.TRANSPORT_WIFI, "wlan0", "192.168.0.10")
        up(2, NetworkCapabilities.TRANSPORT_ETHERNET, "eth0", "10.0.0.2", prefix = 16)
        up(3, NetworkCapabilities.TRANSPORT_CELLULAR, "rmnet0", "10.64.0.3", prefix = 32)
        // A VPN also says that it has the transports of the network under it.
        callback.onCapabilitiesChanged(
            network(4),
            capabilitiesOf(NetworkCapabilities.TRANSPORT_WIFI, NetworkCapabilities.TRANSPORT_VPN),
        )
        callback.onLinkPropertiesChanged(network(4), linksOf("tun0", "10.8.0.2" to 24))
        up(5, NetworkCapabilities.TRANSPORT_BLUETOOTH, "bt-pan", "192.168.44.2")

        assertEquals(
            setOf(
                informed(1, NetworkKind.WIFI, "wlan0", LocalAddress("192.168.0.10", 24, "192.168.0.255")),
                informed(2, NetworkKind.CABLE, "eth0", LocalAddress("10.0.0.2", 16, "10.0.255.255")),
                informed(3, NetworkKind.MOBILE, "rmnet0", LocalAddress("10.64.0.3", 32, null)),
                informed(4, NetworkKind.VPN, "tun0", LocalAddress("10.8.0.2", 24, "10.8.0.255")),
                informed(5, NetworkKind.OTHER, "bt-pan", LocalAddress("192.168.44.2", 24, "192.168.44.255")),
            ),
            phone.state.value.networks.toSet(),
        )
    }

    @Test
    fun `SPEC-012 AC-31 - a network counts while it has an IPv4 address`() {
        val phone = follow()
        callback.onCapabilitiesChanged(network(1), capabilitiesOf(NetworkCapabilities.TRANSPORT_WIFI))
        callback.onLinkPropertiesChanged(network(1), linksOf("wlan0", "fe80::1" to 64))
        assertTrue(phone.state.value.networks.isEmpty())

        callback.onLinkPropertiesChanged(network(1), linksOf("wlan0", "fe80::1" to 64, "192.168.0.10" to 24))
        val addresses = phone.state.value.networks.single().addresses
        assertEquals(listOf(LocalAddress("192.168.0.10", 24, "192.168.0.255")), addresses)

        callback.onLost(network(1))
        assertTrue(phone.state.value.networks.isEmpty())
    }

    @Test
    @Config(shadows = [AskingConnectivity::class])
    fun `SPEC-012 AC-35 - every network is followed, also a VPN and one without internet`() {
        follow()
        val request = checkNotNull(AskingConnectivity.asked)
        assertFalse(request.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN))
        assertFalse(request.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET))
        assertTrue(request.transportTypes.isEmpty())
    }

    @Test
    fun `SPEC-012 AC-35 - the networks stay in the order Android told of them, and one that comes back is last`() {
        val phone = follow()
        fun listed() = phone.state.value.networks.map { it.handle }
        fun handles(vararg ids: Int) = ids.map { network(it).networkHandle }
        up(1, NetworkCapabilities.TRANSPORT_WIFI, "wlan0", "192.168.0.10")
        up(2, NetworkCapabilities.TRANSPORT_ETHERNET, "eth0", "10.0.0.2")
        up(3, NetworkCapabilities.TRANSPORT_CELLULAR, "rmnet0", "10.64.0.3")
        assertEquals(handles(1, 2, 3), listed())

        // What is told again keeps its place. The Wi-Fi network that comes back is another one for Android.
        callback.onCapabilitiesChanged(network(2), capabilitiesOf(NetworkCapabilities.TRANSPORT_ETHERNET))
        callback.onLost(network(1))
        up(4, NetworkCapabilities.TRANSPORT_WIFI, "wlan0", "192.168.0.10")
        assertEquals(handles(2, 3, 4), listed())
    }

    /** The notices come only later, and the first question can't wait for them. */
    @Test
    fun `SPEC-012 AC-30 AC-35 - the networks there are at the start are known at once`() = onlyTheAskedAreKnownAtOnce()

    /** Android 10 can't ask the request whether it takes a network, so the code does it on its own. */
    @Test
    fun `SPEC-012 AC-35 - on Android 10 too, the start takes no network the notices wouldn't`() {
        val real = Build.VERSION.SDK_INT
        ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", Build.VERSION_CODES.Q)
        try {
            onlyTheAskedAreKnownAtOnce()
        } finally {
            ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", real)
        }
    }

    private fun onlyTheAskedAreKnownAtOnce() {
        there(1, NetworkCapabilities.TRANSPORT_WIFI, "wlan0", "192.168.0.10")
        // A restricted one, like the one of the calls of the operator, is not for apps.
        val calls = capabilitiesOf(NetworkCapabilities.TRANSPORT_CELLULAR)
        shadowOf(calls).removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED)
        there(2, calls, "rmnet1", "10.0.0.5")
        // Neither is one Android doesn't trust: the notices would never tell of it, nor that it was lost.
        val untrusted = capabilitiesOf(NetworkCapabilities.TRANSPORT_WIFI)
        shadowOf(untrusted).removeCapability(NetworkCapabilities.NET_CAPABILITY_TRUSTED)
        there(3, untrusted, "wlan1", "192.168.5.10")
        // A VPN may be one that leaves this app out, and nothing tells: it waits for its notice.
        val vpn = capabilitiesOf(NetworkCapabilities.TRANSPORT_WIFI, NetworkCapabilities.TRANSPORT_VPN)
        there(4, vpn, "tun0", "10.8.0.2")

        val phone = follow()
        val wifi = informed(1, NetworkKind.WIFI, "wlan0", LocalAddress("192.168.0.10", 24, "192.168.0.255"))
        assertEquals(listOf(wifi), phone.state.value.networks)

        callback.onCapabilitiesChanged(network(4), vpn)
        callback.onLinkPropertiesChanged(network(4), linksOf("tun0", "10.8.0.2" to 24))
        val tunnel = informed(4, NetworkKind.VPN, "tun0", LocalAddress("10.8.0.2", 24, "10.8.0.255"))
        assertEquals(listOf(wifi, tunnel), phone.state.value.networks)
    }

    @Test
    fun `SPEC-012 AC-31 AC-36 - the access point, which no notice tells of, is read at the start and when asked`() {
        interfaces = listOf(ACCESS_POINT)
        val phone = follow()
        eventually { phone.state.value.interfaces == listOf(ACCESS_POINT) }

        interfaces = listOf(ACCESS_POINT, USB_CABLE)
        val now = runBlocking { phone.read() }
        assertEquals(listOf(ACCESS_POINT, USB_CABLE), now.interfaces)
        assertEquals(now, phone.state.value)
        readers.forEach { assertNotEquals(Looper.getMainLooper().thread, it) }
    }

    @Test
    fun `SPEC-012 AC-31 - the interfaces are read once more a while after a loss, for the address to have left`() {
        interfaces = listOf(ACCESS_POINT)
        val phone = follow(settleMs = 500)
        eventually { readers.size == 1 }
        up(1, NetworkCapabilities.TRANSPORT_WIFI, "wlan0", "192.168.0.10")
        // Android tells of the loss with the address still on the interface.
        callback.onLost(network(1))
        assertEquals(listOf(ACCESS_POINT), phone.state.value.interfaces)
        interfaces = emptyList()
        eventually { phone.state.value.interfaces.isEmpty() }
    }

    @Test
    fun `SPEC-012 - close() stops following the networks`() {
        val phone = follow()
        assertEquals(1, android.networkCallbacks.size)
        phone.close()
        assertTrue(android.networkCallbacks.isEmpty())
    }

    @Test
    fun `SPEC-012 AC-36 - the app declares CHANGE_NETWORK_STATE, and nothing that asks the user`() {
        val info = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS)
        val declared = info.requestedPermissions.orEmpty().toList()
        assertTrue("android.permission.CHANGE_NETWORK_STATE" in declared)
        for (asked in listOf("ACCESS_FINE_LOCATION", "ACCESS_COARSE_LOCATION", "NEARBY_WIFI_DEVICES")) {
            assertFalse("android.permission.$asked" in declared)
        }
    }

    private fun follow(settleMs: Long = 60_000) = PhoneNetworks(
        app,
        interfaces = { readers.add(Thread.currentThread()); interfaces },
        settleMs = settleMs,
    ).also(followed::add)

    private val callback: ConnectivityManager.NetworkCallback get() = android.networkCallbacks.single()

    /** The notices that Android gives of a network that came up. */
    private fun up(id: Int, transport: Int, name: String, address: String, prefix: Int = 24) {
        callback.onCapabilitiesChanged(network(id), capabilitiesOf(transport))
        callback.onLinkPropertiesChanged(network(id), linksOf(name, address to prefix))
    }

    /** A network that Android already has when it is asked. */
    private fun there(id: Int, transport: Int, name: String, address: String) =
        there(id, capabilitiesOf(transport), name, address)

    private fun there(id: Int, capabilities: NetworkCapabilities, name: String, address: String) {
        android.addNetwork(network(id), null)
        android.setNetworkCapabilities(network(id), capabilities)
        android.setLinkProperties(network(id), linksOf(name, address to 24))
    }

    private fun informed(id: Int, kind: NetworkKind, name: String, address: LocalAddress) =
        PhoneNetwork(network(id).networkHandle, kind, name, listOf(address))

    private fun network(id: Int): Network = ShadowNetwork.newInstance(id)
}

/** Android's ConnectivityManager, which keeps what was asked of it. */
@Implements(ConnectivityManager::class)
class AskingConnectivity : ShadowConnectivityManager() {
    @Implementation
    override fun registerNetworkCallback(request: NetworkRequest, callback: ConnectivityManager.NetworkCallback) {
        asked = request
        super.registerNetworkCallback(request, callback)
    }

    companion object {
        var asked: NetworkRequest? = null
    }
}

private val ACCESS_POINT =
    PhoneInterface("ap0", listOf(LocalAddress("192.168.43.1", 24, "192.168.43.255")))

private val USB_CABLE =
    PhoneInterface("rndis0", listOf(LocalAddress("192.168.42.129", 24, "192.168.42.255")))
