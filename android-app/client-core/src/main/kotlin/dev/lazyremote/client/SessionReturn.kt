package dev.lazyremote.client

import dev.lazyremote.protocol.Close
import dev.lazyremote.protocol.ResumeRequest

/** The way back to the computer of a session after a drop (SPEC-002, "Token e reconexão no cliente"). Run it once. */
internal class SessionReturn(
    private val connector: Connector,
    private val dropped: Link,
    private val token: ByteArray,
    private val connectTimeoutMs: Int,
    private val farewell: (Link, Close) -> Unit,
) {
    /** Of all the attempts, so that the warning at the end knows what each one saw. */
    private val sightings = Sightings()
    private var attempt: Connector.Attempt? = null

    /** The session that the computer accepted, even before [run] tells. */
    private val accepted: Opened.Session? get() = attempt?.accepted

    /** As [Connector.Attempt.giveUp], for the attempt under way. */
    fun giveUp(): Opened.Session? = attempt?.giveUp()

    /**
     * The definitive result of an attempt, or [Opened.Stranger] for the warning of the end, or null when the attempts
     * or the window run out.
     */
    suspend fun run(
        reconnector: Reconnector,
        detectedAtMs: Long,
        onAttempt: (Int) -> Unit,
        onWaiting: (Boolean) -> Unit,
    ): Opened? {
        // A network is only waited for when the session went out by one that Android tells of.
        val network = connector.networks.isAvailable.takeIf { dropped.route is Route.Through }
        // The deadline of an attempt, or of the whole return, can pass just as the computer accepts.
        val result = reconnector.run(detectedAtMs, onAttempt, network, onWaiting, late = { accepted }) { tryOnce() }
        (result ?: accepted)?.let { return it }
        // Only a computer that never proved who it is, while an unknown one answered at its address, is doubted.
        val stranger = sightings.stranger?.takeIf { sightings.identified.value == null } ?: return null
        return Opened.Stranger(Identified(stranger.id, stranger.address))
    }

    private suspend fun tryOnce(): Opened? {
        val saved = connector.computers.find(dropped.computer)?.addresses.orEmpty()
        val addresses = (saved + dropped.address).distinct()
        // Only an unknown at the address of the session counts for the warning.
        val goal = Goal.Known(dropped.computer, addresses, setOf(dropped.address))
        val next = connector.Attempt(goal, ResumeRequest(token), sightings, connectTimeoutMs, farewell)
        attempt = next
        return next.run().takeIf { it.isDefinitive }
    }
}
