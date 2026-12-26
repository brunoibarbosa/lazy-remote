package dev.lazyremote.client

import dev.lazyremote.protocol.AuthRejectReason
import dev.lazyremote.protocol.AuthRejected
import dev.lazyremote.protocol.Close
import dev.lazyremote.protocol.CloseReason
import dev.lazyremote.protocol.Codec
import dev.lazyremote.protocol.Message
import dev.lazyremote.protocol.PairRequest
import dev.lazyremote.protocol.ProtocolException
import dev.lazyremote.protocol.ResumeRequest
import dev.lazyremote.protocol.SessionAccepted
import dev.lazyremote.protocol.TruncatedFrameException
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** How long an attempt has for everything up to the authentication (SPEC-012, AC-14). */
private const val AUTHENTICATION_DEADLINE_MS = 10_000L

/**
 * How an attempt ended. Only an accepted session brings a link, which is open and the receiver's: the other ends have
 * already closed theirs, because an attempt that is given up, or out of time, drops its result on the way.
 */
internal sealed interface Opened {
    class Session(val link: Link, val accepted: SessionAccepted) : Opened

    class Refused(val reason: AuthRejectReason, val retryAfterMs: Long) : Opened

    /** A `Close` other than `replaced`. */
    class Closed(val reason: CloseReason) : Opened

    class Incompatible(val reason: CloseReason) : Opened

    /** What the computer sent cannot be read. */
    data object Malformed : Opened

    /** A message that has no place before the session. */
    data object OutOfTurn : Opened

    class NeedsPin(val computer: Identified) : Opened

    class Stranger(val computer: Identified) : Opened

    /** Nothing came of it: no answer, a connection lost or `replaced`. */
    data object NoAnswer : Opened

    /** Whether it settles a return to a session: `replaced` and answers out of turn call for another attempt. */
    val isDefinitive: Boolean
        get() = this is Session || this is Refused || this is Closed || this is Incompatible || this is Malformed
}

/**
 * What every attempt to reach a computer uses: the computers and keys of the phone, the sockets, the search and the
 * networks. The attempts run on the main thread; what blocks, on [io].
 */
class Connector(
    internal val computers: KnownComputers,
    internal val phoneKeys: PhoneKeys,
    dialer: Dialer,
    internal val search: ComputerSearch,
    internal val io: CoroutineDispatcher,
    private val codecs: Set<Codec>,
    internal val clock: Clock,
    /** The time of a `Pong`, in microseconds. */
    private val nowUs: () -> Long,
    /** Runs the blocking talk that comes before the session on a link; [giveUp] unblocks it when it is given up. */
    private val converse: suspend (Link, giveUp: () -> Unit, talk: () -> Handshake) -> Handshake =
        { _, giveUp, talk -> abortable(io, giveUp, talk) },
) {
    internal val networks = NetworkWatch()

    private val race = ConnectionRace(
        dialer = dialer,
        found = search.found,
        ask = { search.ask(networks.destinations(computers)) },
        routeTo = networks::routeTo,
        isKnown = { computers.find(it) != null },
        isAuthorized = { computers.find(it)?.isAuthorized == true },
        ownerOf = { computers.ownerOf(it)?.id },
        chooseKey = phoneKeys::choose,
    )

    /** One attempt, from the key of the phone to what is kept of it. Run it once. */
    internal inner class Attempt(
        private val goal: Goal,
        private val request: Message,
        private val sightings: Sightings,
        private val connectTimeoutMs: Int,
        /** Says why on a connection that cannot go on, and closes it. */
        private val farewell: (Link, Close) -> Unit,
    ) {
        /**
         * Set as soon as the computer accepts: giving the attempt up from then on would leave the session open. Its
         * link may already be closed, when the attempt was given up while the answer was on its way.
         */
        @Volatile
        var accepted: Opened.Session? = null
            private set

        private var isGivenUp = false
        private var isHandedOver = false

        /**
         * The flow gives the attempt up, on the main thread. A session accepted by now is the caller's to say goodbye
         * to; one accepted from now on has nobody else, and the attempt says it.
         */
        fun giveUp(): Opened.Session? {
            isGivenUp = true
            return accepted.also { isHandedOver = it != null }
        }

        suspend fun run(): Opened {
            val startedAtMs = clock.monotonicMs()
            try {
                val result = try {
                    withTimeoutOrNull(AUTHENTICATION_DEADLINE_MS) { open() } ?: accepted ?: Opened.NoAnswer
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    accepted ?: Opened.NoAnswer
                }
                // Lost after the race: a known computer is still given the time the search needs (SPEC-012, AC-14).
                if (goal is Goal.Known && hasFailed(result)) {
                    delay(startedAtMs + KNOWN_MINIMUM_MS - clock.monotonicMs())
                }
                return result
            } finally {
                // The key made for a first pairing goes with the attempt, unless a PIN was left without answer.
                if (accepted == null) withContext(NonCancellable + io) { phoneKeys.abandon() }
                // Without the goodbye, the computer would take it for a drop and hold the session for this phone.
                accepted?.takeIf { isGivenUp && !isHandedOver }
                    ?.let { farewell(it.link, Close(CloseReason.ENDED_BY_CLIENT)) }
            }
        }

        private fun hasFailed(result: Opened) =
            result == Opened.NoAnswer || (request is ResumeRequest && !result.isDefinitive)

        private suspend fun open(): Opened {
            withContext(io) {
                if (goal is Goal.Known) {
                    phoneKeys.prepare(goal.id, reconnecting = request is ResumeRequest)
                } else {
                    phoneKeys.prepareProvisional()
                }
            }
            return when (val result = race.run(goal, connectTimeoutMs, sightings)) {
                is RaceResult.Won -> greet(result.link)
                is RaceResult.NeedsPin -> Opened.NeedsPin(Identified(result.id, result.address))
                is RaceResult.Stranger -> Opened.Stranger(Identified(result.id, result.address))
                RaceResult.NoAnswer -> Opened.NoAnswer
            }
        }

        private suspend fun greet(link: Link): Opened {
            var goodbye: CloseReason? = null
            try {
                val result = outcome(converse(link, { if (accepted == null) link.close() }) { talk(link) })
                if (result is Opened.Incompatible) goodbye = result.reason
                // On the way back, what comes out of turn only calls for another attempt.
                if (result == Opened.OutOfTurn && request !is ResumeRequest) goodbye = CloseReason.PROTOCOL_ERROR
                return result
            } catch (e: TruncatedFrameException) {
                // Cut in the middle of a message: a drop.
                return Opened.NoAnswer
            } catch (e: ProtocolException) {
                goodbye = CloseReason.PROTOCOL_ERROR
                return Opened.Malformed
            } finally {
                // An accepted session is not closed from here: it is taken, or closed by who gave the attempt up.
                if (accepted == null) {
                    val reason = goodbye
                    if (reason == null) link.close() else farewell(link, Close(reason))
                }
            }
        }

        /** Blocking: the conversation before the session, and what a `SessionAccepted` keeps. */
        private fun talk(link: Link): Handshake {
            var pinAnswered: () -> Unit = {}
            val reply = handshake(link::send, link::receive, codecs, request, nowUs) {
                if (request is PairRequest) pinAnswered = phoneKeys.pinSent(link.computer)
            }
            val message = (reply as? Handshake.Reply)?.message
            // Before the writes, which take time: from here on, giving up says goodbye instead of just closing.
            if (message is SessionAccepted) accepted = Opened.Session(link, message)
            if (reply.answersPin()) pinAnswered()
            if (message is SessionAccepted) keep(link, message)
            return reply
        }

        /** Only now does anything about the computer change (SPEC-012, AC-3). */
        private fun keep(link: Link, message: SessionAccepted) {
            computers.sessionAccepted(link.computer, link.address, message.computerName, message.authorized)
            phoneKeys.accepted(link.computer)
            link.setReadTimeout(message.timeoutMs)
        }

        private fun outcome(reply: Handshake): Opened = when (reply) {
            is Handshake.Incompatible -> Opened.Incompatible(reply.reason)
            is Handshake.Reply -> when (val message = reply.message) {
                is SessionAccepted -> checkNotNull(accepted)
                is AuthRejected -> Opened.Refused(message.reason, message.retryAfterMs)
                is Close ->
                    if (message.reason == CloseReason.REPLACED) Opened.NoAnswer else Opened.Closed(message.reason)
                else -> Opened.OutOfTurn
            }
        }
    }
}
