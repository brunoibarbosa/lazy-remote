package dev.lazyremote.client

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The networks of the phone as Android tells them, for the connections and the search. For the main thread only. */
internal class NetworkWatch {
    private var local = LocalNetworks(emptyList(), emptyList())
    private var reported = emptySet<Long>()
    private val available = MutableStateFlow(false)

    /** Whether the phone has a local network (SPEC-012, "Rede do celular"). */
    val isAvailable: StateFlow<Boolean> = available.asStateFlow()

    /** Takes what Android says now. True when a network came back: a Wi-Fi or cable one, or any after none. */
    fun update(networks: List<PhoneNetwork>, interfaces: List<PhoneInterface>): Boolean {
        val handles = networks.filter { it.kind == NetworkKind.WIFI || it.kind == NetworkKind.CABLE }.map { it.handle }
        val hadNone = !available.value
        val isNew = handles.any { it !in reported }
        local = LocalNetworks(networks, interfaces)
        reported = handles.toSet()
        available.value = local.isAvailable
        return local.isAvailable && (hadNone || isNew)
    }

    fun routeTo(host: String): Route = local.routeTo(host)

    /** Where a question of the search about the known [computers] goes. */
    fun destinations(computers: KnownComputers): List<Destination> {
        val all = computers.all()
        return local.questionDestinations(all.flatMap { it.addresses }, all.mapNotNull { it.formerAddress })
    }
}
