package dev.lazyremote.client

import dev.lazyremote.protocol.SEARCH_NONCE_BYTES
import dev.lazyremote.protocol.SearchQuestion
import dev.lazyremote.protocol.decodeSearchAnswer
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.onStart

/** How long after a question its answers count. */
private const val ANSWER_WINDOW_MS = 10_000L

/** How many datagrams of one question are looked at, whatever they say. */
private const val DATAGRAMS_PER_QUESTION = 64

/** Where the nonce is in an answer: after the magic and the version. */
private const val NONCE_AT = 5

/** How often the home screen asks. */
private const val HOME_SCREEN_INTERVAL_MS = 5_000L

/** Sends datagrams, never fails, and hands what comes back to [ComputerSearch.received] on the main thread. */
fun interface SearchSender {
    /** Sends [datagram] to each destination of [to]. */
    fun send(datagram: ByteArray, to: List<Destination>)
}

/** A known computer answered the search: where it says it is, which proves nothing. */
data class Found(val id: ComputerId, val address: String)

/**
 * The search on the local network of docs/specs/SPEC-012-known-computers.md: it makes the questions and keeps, of what
 * comes back, only the answers that count. Everything runs on the main thread.
 */
class ComputerSearch(
    private val sender: SearchSender,
    private val clock: Clock,
    private val newNonce: () -> ByteArray,
    private val isKnown: (ComputerId) -> Boolean,
) {
    private class Question(val nonce: ByteArray, val askedAtMs: Long) {
        var datagrams = 0
    }

    /** The ones whose answers still count, the oldest first. */
    private val questions = ArrayDeque<Question>()

    private val answers = MutableSharedFlow<Found>(extraBufferCapacity = DATAGRAMS_PER_QUESTION)

    /** Each answer that counts, as it comes. */
    val found: Flow<Found> = answers.asSharedFlow()

    /** Sends one question, with a nonce of its own, to every destination of [to]. */
    fun ask(to: List<Destination>) {
        if (to.isEmpty()) return
        forgetOldQuestions()
        val question = Question(newNonce(), clock.monotonicMs())
        questions.addLast(question)
        sender.send(SearchQuestion(question.nonce).encode(), to)
    }

    /**
     * A datagram that came back from the IP address [from], written as `InetAddress.hostAddress` does. What doesn't
     * count is ignored (SPEC-012, AC-33).
     */
    fun received(datagram: ByteArray, from: String) {
        forgetOldQuestions()
        if (datagram.size < NONCE_AT + SEARCH_NONCE_BYTES) return
        val nonce = datagram.copyOfRange(NONCE_AT, NONCE_AT + SEARCH_NONCE_BYTES)
        val question = questions.find { it.nonce.contentEquals(nonce) } ?: return
        // Counted before it is looked at: the limit is also for what is not valid.
        if (question.datagrams == DATAGRAMS_PER_QUESTION) return
        question.datagrams++
        val answer = decodeSearchAnswer(datagram) ?: return
        val address = parseAddress("[$from]:${answer.port}") ?: return
        if (ipBytes(address.host)?.let(::isPrivateOrLocal) != true) return
        val id = ComputerId.of(answer.fingerprint)
        if (isKnown(id)) answers.tryEmit(Found(id, address.toString()))
    }

    /**
     * The questions of the home screen (SPEC-012, "Quando pergunta"): at once, again when a Wi-Fi or cable network
     * comes back, and every 5 s. It runs while the screen is in sight and the app in the foreground: cancel it when
     * they aren't. [destinations] says where to ask at each moment, and nowhere when there is nothing to ask.
     */
    suspend fun askWhileInSight(networkReturned: Flow<Unit>, destinations: () -> List<Destination>) {
        networkReturned.onStart { emit(Unit) }.collectLatest {
            while (true) {
                ask(destinations())
                delay(HOME_SCREEN_INTERVAL_MS)
            }
        }
    }

    private fun forgetOldQuestions() {
        val oldest = clock.monotonicMs() - ANSWER_WINDOW_MS
        while (questions.firstOrNull()?.let { it.askedAtMs < oldest } == true) questions.removeFirst()
    }
}

/**
 * Where a question about the known computers goes: nowhere without any. [saved] are their addresses and [former] the
 * last one of each computer left without any, which adds its port and nothing else.
 */
fun LocalNetworks.questionDestinations(saved: List<String>, former: List<String>): List<Destination> {
    if (saved.isEmpty() && former.isEmpty()) return emptyList()
    return destinations((saved + former).mapNotNull { parseAddress(it)?.port }.toSet(), saved)
}
