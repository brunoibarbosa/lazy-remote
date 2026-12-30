package dev.lazyremote.app.net

import android.net.LinkAddress
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import org.robolectric.shadows.ShadowNetworkCapabilities
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter

/** `NET_CAPABILITY_NOT_VCN_MANAGED`, which the public SDK doesn't name. */
private const val NOT_VCN_MANAGED = 28

/** Waits for [condition], which another thread makes true. */
internal fun eventually(condition: () -> Boolean) {
    val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
    while (!condition()) {
        check(System.nanoTime() < end) { "it did not happen" }
        Thread.sleep(10)
    }
}

/** The capabilities of a network of these [transports], as Android gives them to one that apps can use. */
internal fun capabilitiesOf(vararg transports: Int): NetworkCapabilities =
    ShadowNetworkCapabilities.newInstance().also { capabilities ->
        transports.forEach { shadowOf(capabilities).addTransportType(it) }
        // Since Android 12, every network that isn't of an operator's virtual network says so.
        shadowOf(capabilities).addCapability(NOT_VCN_MANAGED)
    }

/** The interface [name] of a network, with each address and the length of its network. */
internal fun linksOf(name: String, vararg addresses: Pair<String, Int>) = LinkProperties().apply {
    interfaceName = name
    setLinkAddresses(addresses.map { (address, prefix) -> linkAddress(address, prefix) })
}

/** Android has no public way to make one. */
private fun linkAddress(address: String, prefix: Int): LinkAddress = ReflectionHelpers.callConstructor(
    LinkAddress::class.java,
    ClassParameter.from(InetAddress::class.java, InetAddress.getByName(address)),
    ClassParameter.from(Int::class.javaPrimitiveType, prefix),
)

/** Android's Network, which says what was tied to it. */
@Implements(Network::class)
class RecordingNetwork {
    @RealObject
    private lateinit var network: Network

    @Implementation
    fun bindSocket(socket: Socket) {
        bound.add(network.networkHandle to socket)
    }

    @Implementation
    fun bindSocket(socket: DatagramSocket) {
        bound.add(network.networkHandle to socket)
    }

    companion object {
        /** The handle of each network that a socket was tied to, with the socket. */
        val bound = CopyOnWriteArrayList<Pair<Long, Any>>()
    }
}
