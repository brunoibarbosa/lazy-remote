package dev.lazyremote.client

import dev.lazyremote.protocol.AuthRejectReason
import dev.lazyremote.protocol.AuthRejected
import dev.lazyremote.protocol.AuthorizedRequest
import dev.lazyremote.protocol.Close
import dev.lazyremote.protocol.CloseReason
import dev.lazyremote.protocol.Message
import dev.lazyremote.protocol.PairRequest
import dev.lazyremote.protocol.ResumeRequest
import dev.lazyremote.protocol.SessionAccepted
import java.util.Base64
import kotlin.random.Random
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import kotlin.test.assertTrue

private val ADDRESSES = (10..13).map { "192.168.0.$it:47321" }
private const val SEEDS = 800
private const val STEPS = 60

/** What the user chose, as the rules of the specifications see it, until the screen it leads to is left. */
private class Choice(
    /** Typed or read, or where the computer answered; empty for a computer picked on the list. */
    val addresses: Set<String>,
    /** The computer that the choice is held to, or null until a certificate tells. */
    var identity: ComputerId?,
    /** Entering without a PIN. */
    var isStraight: Boolean,
)

private class Ongoing(val computer: ComputerId, val token: ByteArray, var isDropped: Boolean)

private class Delivery(val computer: ComputerId, val address: String, val authorized: Boolean)

/**
 * Whatever the user does and the computers answer, in any order: the PIN, the token and the key of the phone only go
 * where the specifications let them, only an accepted session changes what is kept, and no key is left over
 * (SPEC-012 AC-3, AC-5, AC-6 and AC-38; SPEC-011; SPEC-002, "Token e reconexão no cliente").
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ConnectFlowAnyOrderTest {

    @Test
    fun `in any order of choices and answers, what leaves the phone and what it keeps follow the rules`() {
        val reached = sortedMapOf<String, Int>()
        for (seed in 1..SEEDS) {
            runTest { Scenario(this, seed, reached).run() }
        }
        // The sequences have to get everywhere, or the rules were never put to the test.
        val places = listOf(
            "PIN sent", "entry without PIN", "token sent", "connected", "resumed", "warning", "pair anyway",
            "forget and pair", "PIN screen after entry without PIN", "PIN without answer", "attempt cancelled",
            "accepted after giving up", "ended", "connect again", "forgotten",
        )
        for (place in places) assertTrue((reached[place] ?: 0) >= 20, "$place: $reached")
    }

    private class Scenario(test: TestScope, private val seed: Int, private val reached: MutableMap<String, Int>) {
        private val random = Random(seed)
        private val computers = listOf("DESKTOP-SALA", "NOTEBOOK", "", "DESKTOP-SALA")
            .mapIndexed { index, name -> FakeComputer(index + 1, name) }
        private val broken = mutableListOf<String>()
        private val log = mutableListOf<String>()
        private var isChecking = false
        private val phone = Phone(test, preferences = { Checked(it) })
        private val flow get() = phone.flow
        private val world get() = phone.world

        private var choice: Choice? = null
        private var session: Ongoing? = null
        private var typed = ""
        private var previousAddresses = emptySet<String>()
        private var shown: ConnectView? = null

        /** The computer that the warning on screen is about, and the one of the end screen. */
        private var warned: ComputerId? = null
        private var ended: ComputerId? = null

        /** Where [World.judged] was when the attempt or return under way began. */
        private var since = 0
        private var delivery: Delivery? = null

        /** Asked to be forgotten and not erased yet, and erased since the last check. */
        private val askedToForget = mutableMapOf<ComputerId, Int>()
        private val erased = mutableSetOf<ComputerId>()
        private val pinWithoutAnswer = mutableSetOf<Socket>()
        private val searched = mutableMapOf<ComputerId, MutableSet<String>>()
        private val keyShownTo = mutableMapOf<String, ComputerId>()
        private val tokens = mutableListOf<ByteArray>()
        private val links = mutableListOf<World.WorldLink>()
        private var ownKeys = emptyMap<String, String>()
        private var checkedCalls = 0
        private var hostState = "out"

        fun run() {
            prepare()
            repeat(STEPS) {
                step()
                check()
            }
            goHome()
            check()
            verify(flow.view.value is ConnectView.Home) { "stuck in ${flow.view.value}" }
            assertTrue(broken.isEmpty(), failure())
        }

        private fun failure(): String {
            val open = world.sockets.filterNot { it.isClosed }.joinToString {
                "${it.address} of ${it.openedAtMs} letThrough=${it.wasLetThrough} sent=${it.sent.size}"
            }
            val keys = phone.vault.log.takeLast(12)
            return "seed $seed: ${broken.distinct()}\nnow ${phone.now} open [$open] $keys\n" +
                log.takeLast(40).joinToString("\n")
        }

        private fun verify(isAsExpected: Boolean, what: () -> String) {
            if (!isAsExpected) broken += what()
        }

        private fun count(place: String) {
            reached.merge(place, 1, Int::plus)
        }

        // ------------------------------------------------------------ the world

        private fun prepare() {
            computers.forEach { computer ->
                computer.authorizesOnPairing = random.nextInt(4) > 0
                if (random.nextBoolean()) {
                    val addresses = ADDRESSES.shuffled(random).take(1 + random.nextInt(2))
                    phone.knows(computer, *addresses.toTypedArray(), authorized = random.nextInt(3) > 0)
                }
            }
            ADDRESSES.forEach { world.spots[it] = randomSpot() }
            world.onLetThrough = ::letThrough
            world.onRequest = ::request
            world.onReply = ::reply
            isChecking = true
            if (random.nextInt(8) > 0) phone.start() else flow.foreground(true)
        }

        private fun delayMs() = if (random.nextInt(8) == 0) random.nextLong(500, 12_000) else random.nextLong(1, 60)

        private fun randomSpot(): Spot = when (random.nextInt(10)) {
            0 -> Spot.Refused(random.nextLong(0, 100))
            1 -> Spot.Silent
            else -> Spot.At(computers.random(random), proofMs = delayMs(), answerMs = delayMs())
        }

        private fun randomReply(): Reply = when (random.nextInt(12)) {
            0 -> Reply.Send(AuthRejected(AuthRejectReason.PIN_REQUIRED, 0))
            1 -> Reply.Send(AuthRejected(AuthRejectReason.SESSION_BUSY, 0))
            2 -> Reply.Send(AuthRejected(AuthRejectReason.LOCKED_OUT, random.nextLong(0, 4_000)))
            3 -> Reply.Send(AuthRejected(AuthRejectReason.PIN_EXPIRED, 0))
            4 -> Reply.Send(Close(CloseReason.entries.random(random)))
            5 -> Reply.Cut
            6 -> Reply.Garbled
            7 -> Reply.Never
            else -> Reply.Eof
        }

        private fun environment() {
            when (random.nextInt(10)) {
                0, 1 -> world.spots[ADDRESSES.random(random)] = randomSpot()
                2 -> computers.random(random).next += randomReply()
                3 -> computers.random(random).forgetsSession()
                4 -> {
                    val computer = computers.random(random)
                    if (random.nextInt(3) == 0) {
                        world.answering -= computer
                    } else {
                        val address = ADDRESSES.random(random)
                        world.answering[computer] = address
                        searched.getOrPut(computer.id) { mutableSetOf() } += address
                    }
                }
                5 -> if (random.nextInt(3) == 0) phone.noNetwork() else phone.wifi(random.nextLong(1, 4))
                6 -> flow.foreground(random.nextInt(3) > 0)
                7 -> if (random.nextBoolean()) phone.io.hold() else phone.io.release()
                8 -> world.actualRoute = if (random.nextBoolean()) { _ -> Route.Default } else { route -> route }
                else -> computers.random(random).next.clear()
            }
        }

        // ------------------------------------------------------------ the checks of what leaves the phone

        private fun letThrough(socket: Socket) {
            val computer = socket.computer!!.id
            socket.key?.let { key ->
                verify(keyShownTo.getOrPut(key) { computer } == computer) { "the key $key went to two computers" }
            }
            val back = session?.takeIf { it.isDropped }
            if (back != null) {
                verify(computer == back.computer) { "a return went on with another computer" }
                return
            }
            val chosen = choice
            if (chosen == null) {
                broken += "a connection went on with nothing chosen"
                return
            }
            val known = phone.computers.find(computer)
            val held = chosen.identity
            if (held == null) {
                verify(socket.address in chosen.addresses) { "${socket.address} was not chosen" }
                verify(known != null || chosen.addresses.none { phone.computers.ownerOf(it) != null }) {
                    "an unknown computer went on where a saved address was chosen"
                }
                chosen.identity = computer
            } else {
                verify(computer == held) { "another computer than the one the choice is held to" }
                val allowed = chosen.addresses +
                    phone.computers.find(held)?.let { it.addresses + searched[held].orEmpty() }.orEmpty()
                verify(socket.address in allowed) { "${socket.address} is not an address of the choice" }
            }
            verify(!chosen.isStraight || known?.isAuthorized == true) { "without PIN to one that did not authorize" }
        }

        private fun request(socket: Socket, message: Message) {
            val computer = socket.computer!!.id
            val chosen = choice
            when (message) {
                is PairRequest -> {
                    count("PIN sent")
                    verify(chosen != null && chosen.identity == computer && !chosen.isStraight) {
                        "the PIN went to a computer that the choice does not allow"
                    }
                    verify(message.pin == typed) { "a PIN that was not the one typed" }
                    pinWithoutAnswer += socket
                }
                AuthorizedRequest -> {
                    count("entry without PIN")
                    verify(chosen != null && chosen.identity == computer && chosen.isStraight) {
                        "an entry without PIN that the choice does not allow"
                    }
                    verify(phone.computers.find(computer)?.isAuthorized == true) { "not an authorized computer" }
                }
                is ResumeRequest -> {
                    count("token sent")
                    val back = session
                    verify(back != null && back.isDropped && back.computer == computer) {
                        "the token went to a computer that is not that of the dropped session"
                    }
                    verify(back?.token.contentEquals(message.token)) { "not the token of the session" }
                }
                else -> Unit
            }
            if (random.nextInt(25) == 0) giveUp()
        }

        private fun reply(socket: Socket, message: Message) {
            if (message is AuthRejected) pinWithoutAnswer -= socket
            if (message !is SessionAccepted) return
            pinWithoutAnswer -= socket
            val computer = socket.computer!!.id
            delivery = Delivery(computer, socket.address, message.authorized)
            session = Ongoing(computer, message.token, isDropped = session?.isDropped == true)
            tokens += message.token
            if (random.nextInt(15) == 0) giveUp()
        }

        /** A tap that comes while the talk is under way, as from another thread. */
        private fun giveUp() {
            val before = flow.view.value
            if (random.nextInt(5) == 0) flow.close() else flow.cancel()
            if (flow.view.value != before && delivery != null) count("accepted after giving up")
        }

        // ------------------------------------------------------------ the check of what is kept

        private inner class Checked(private val kept: FakeStorage) : KeyValueStorage {
            override fun read(key: String) = kept.read(key)

            override fun keys() = kept.keys()

            override fun write(changes: Map<String, String?>) {
                if (isChecking) checkComputers(changes.filterKeys { it.startsWith("computer:") })
                kept.write(changes)
            }
        }

        private fun checkComputers(changes: Map<String, String?>) {
            val accepted = delivery
            for ((key, value) in changes) {
                val id = ComputerId(key.removePrefix("computer:"))
                val before = phone.storage.values[key]
                if (id == accepted?.computer) delivery = null
                if (value == null) {
                    val asks = askedToForget[id] ?: 0
                    askedToForget[id] = maxOf(0, asks - 1)
                    if (before != null) {
                        verify(asks > 0) { "a computer was erased without being asked" }
                        erased += id
                    }
                    continue
                }
                fun lines(text: String) = text.split('\n')
                fun addresses(text: String) = lines(text).filter { it.startsWith("address=") }.map { it.drop(8) }
                fun authorized(text: String?) = text != null && "authorized=true" in lines(text)
                // The date of the last contact changes with the search.
                if (before != null && lines(before).filterNot { it.startsWith("seen=") } ==
                    lines(value).filterNot { it.startsWith("seen=") }
                ) {
                    continue
                }
                if (accepted == null) {
                    broken += "a computer changed without an accepted session: $before -> $value"
                } else if (id == accepted.computer) {
                    verify(addresses(value).firstOrNull() == accepted.address) { "not the address of the session" }
                    verify(authorized(value) == (accepted.authorized || authorized(before))) { "authorization" }
                } else {
                    verify(before != null && addresses(value) == addresses(before) - accepted.address) {
                        "another computer lost more than the address"
                    }
                    verify(authorized(value) == authorized(before)) { "authorization of another computer" }
                }
            }
        }

        // ------------------------------------------------------------ what the user does

        private fun step() {
            val roll = random.nextInt(100)
            when {
                roll < 14 -> environment().also { log += "environment" }
                roll < 20 -> anyCall()
                roll < 40 -> passTime()
                else -> act()
            }
            observe()
        }

        private fun passTime() {
            val ms = listOf(1L, 10, 50, 100, 500, 2_000, 3_000, 5_000, 12_000, 35_000).random(random)
            log += "pass $ms (${flow.view.value})"
            phone.pass(ms)
        }

        /** Calls something of the flow and follows what the screen says of it, before anything else happens. */
        private fun call(what: String, action: ConnectFlow.() -> Unit) {
            val before = flow.view.value
            flow.action()
            log += "$what: $before -> ${flow.view.value}"
            chose(what, before, flow.view.value)
            observe()
            if (random.nextInt(4) > 0) phone.settle()
        }

        private fun act() {
            when (val view = flow.view.value) {
                is ConnectView.Home -> if (view.warning != null) onWarning() else onHome()
                is ConnectView.Pin -> when (random.nextInt(10)) {
                    0 -> call("back") { back() }
                    1 -> passTime()
                    else -> {
                        typed = if (random.nextInt(5) == 0) "000000" else "123456"
                        call("typePin") { typePin(typed) }
                        call("confirmPin") { confirmPin() }
                    }
                }
                is ConnectView.Connecting -> when (random.nextInt(8)) {
                    0 -> call("cancel") { cancel() }
                    1 -> call("back") { back() }
                    else -> passTime()
                }
                is ConnectView.InSession -> onSession()
                is ConnectView.Ended -> when (random.nextInt(4)) {
                    0 -> call("leaveEnded") { leaveEnded() }
                    1 -> call("back") { back() }
                    else -> call("connectAgain") { connectAgain() }
                }
            }
        }

        private fun onHome() {
            val computer = computers.random(random)
            val address = ADDRESSES.random(random)
            when (random.nextInt(12)) {
                0, 1, 2, 3 -> call("connectTo ${computers.indexOf(computer)}") { connectTo(computer.id) }
                4, 5, 6 -> call("type $address") {
                    open(HomePage.ADDRESS)
                    typeAddress(address)
                    confirmAddress()
                }
                7, 8 -> {
                    val hosts = ADDRESSES.shuffled(random).take(2 + random.nextInt(2)).map { it.substringBefore(':') }
                    call("scan ${hosts.joinToString("/")}:47321") {
                        open(HomePage.SCANNER)
                        qrScanned(hosts.joinToString("/") + ":47321")
                    }
                }
                9 -> {
                    if (phone.computers.find(computer.id) != null) count("forgotten")
                    askToForget(computer.id)
                    call("forget ${computers.indexOf(computer)}") { forget(computer.id) }
                }
                10 -> call("back") { back() }
                else -> call("open") { open(HomePage.entries.random(random)) }
            }
        }

        private fun onWarning() {
            when (random.nextInt(6)) {
                0 -> call("dismiss") { dismissWarning() }
                1, 2, 3 -> call("pairAnyway") { pairAnyway() }
                else -> {
                    val warning = (flow.view.value as ConnectView.Home).warning!!
                    if (warning.action == WarningAction.FORGET_AND_PAIR) askToForget(warned!!)
                    call("forgetAndPair") { forgetAndPair() }
                }
            }
        }

        private fun askToForget(id: ComputerId) {
            askedToForget.merge(id, 1, Int::plus)
        }

        private fun onSession() {
            val link = phone.host.link!!
            if (link !in links) links += link
            when (random.nextInt(10)) {
                0, 1, 2 -> call("connectionLost") { connectionLost(link) }
                3 -> call("endSession") { endSession() }
                4 -> {
                    val reason = CloseReason.entries.random(random)
                    call("closedByComputer $reason") { closedByComputer(link, reason) }
                }
                5 -> call("protocolError") { protocolError(link) }
                else -> passTime()
            }
        }

        /** Anything, also what has no place on the screen, which then changes nothing (SPEC-002, AC-16). */
        private fun anyCall() {
            val view = flow.view.value
            val home = view is ConnectView.Home
            val warning = view is ConnectView.Home && view.warning != null
            val computer = computers.random(random)
            val stale = links.randomOrNull(random)
            val calls: List<Triple<String, Boolean, ConnectFlow.() -> Unit>> = listOfNotNull(
                Triple("connectTo", home) { connectTo(computer.id) },
                Triple("typeAddress", home) { typeAddress("1.2.3.4") },
                Triple("confirmAddress", home) { confirmAddress() },
                Triple("qrScanned", home) { qrScanned(ADDRESSES.first()) },
                Triple("typePin", view is ConnectView.Pin) { typePin("1") },
                Triple("confirmPin", view is ConnectView.Pin) { confirmPin() },
                Triple("cancel", view is ConnectView.Connecting) { cancel() },
                Triple("endSession", view is ConnectView.InSession) { endSession() },
                Triple("connectAgain", view is ConnectView.Ended) { connectAgain() },
                Triple("leaveEnded", view is ConnectView.Ended) { leaveEnded() },
                Triple("dismissWarning", warning) { dismissWarning() },
                Triple("pairAnyway", warning) { pairAnyway() },
                Triple("forgetAndPair", warning) { forgetAndPair() },
                stale?.takeIf { it !== phone.host.link || view !is ConnectView.InSession }?.let { old ->
                    Triple("stale link", false) {
                        connectionLost(old)
                        closedByComputer(old, CloseReason.ENDED_BY_HOST)
                        protocolError(old)
                    }
                },
            )
            val (what, belongs, action) = calls.random(random)
            if (belongs) return act()
            val calledBefore = phone.host.calls.size
            flow.action()
            verify(flow.view.value == view) { "$what changed $view to ${flow.view.value}" }
            verify(phone.host.calls.size == calledBefore) { "$what reached the session" }
            phone.settle()
        }

        // ------------------------------------------------------------ following the screen

        /** What a call that takes to the PIN screen or to an attempt chose. */
        private fun chose(what: String, before: ConnectView, after: ConnectView) {
            val isAhead = after is ConnectView.Pin || after is ConnectView.Connecting
            val isStraight = after is ConnectView.Connecting
            val name = what.substringBefore(' ')
            if (before is ConnectView.Connecting && after !is ConnectView.Connecting) count("attempt cancelled")
            if (name == "confirmPin" && before is ConnectView.Pin && isStraight) {
                choice?.isStraight = false
                since = world.judged.size
                return
            }
            if (name == "connectionLost" || name == "closedByComputer") since = world.judged.size
            if (!isAhead || before is ConnectView.Pin || before is ConnectView.Connecting) return
            choice = when (name) {
                "connectTo" -> Choice(emptySet(), computers[what.substringAfter(' ').toInt()].id, isStraight)
                "type" -> Choice(setOf(what.substringAfter(' ')), null, isStraight)
                "scan" -> {
                    val (hosts, port) = what.substringAfter(' ').split(':')
                    Choice(hosts.split('/').map { "$it:$port" }.toSet(), null, isStraight)
                }
                "pairAnyway" -> {
                    count("pair anyway")
                    val address = (before as ConnectView.Home).warning!!.address
                    Choice(choice?.addresses ?: previousAddresses, strangerAt(address), isStraight = false)
                }
                "forgetAndPair" -> {
                    count("forget and pair")
                    val address = (before as ConnectView.Home).warning!!.address
                    Choice(setOf(address), strangerAt(address), isStraight = false)
                }
                "connectAgain" -> {
                    count("connect again")
                    Choice(emptySet(), ended, isStraight)
                }
                else -> null
            }
            previousAddresses = choice?.addresses.orEmpty()
            since = world.judged.size
        }

        /** The first computer that answered at [address] since the attempt began and that isn't known. */
        private fun strangerAt(address: String): ComputerId? = world.judged.drop(since)
            .firstOrNull { it.address == address && phone.computers.find(it.computer!!.id) == null }
            ?.computer?.id

        /** Keeps the view of the rules in step with where the screen is now. */
        private fun observe() {
            val view = flow.view.value
            val before = shown
            shown = view
            when (view) {
                is ConnectView.InSession -> {
                    val back = session
                    verify(back != null) { "a session on screen that no computer accepted" }
                    val isDropped = view.reconnecting != null
                    if (before !is ConnectView.InSession) count("connected")
                    if (back?.isDropped == true && !isDropped) count("resumed")
                    back?.isDropped = isDropped
                    choice = null
                }
                is ConnectView.Ended -> {
                    if (before !is ConnectView.Ended) {
                        count("ended")
                        ended = session?.computer ?: choice?.identity
                    }
                    session = null
                    choice = null
                }
                is ConnectView.Home -> {
                    if (view.warning != null && (before as? ConnectView.Home)?.warning == null) {
                        count("warning")
                        warned = session?.computer ?: choice?.identity
                        previousAddresses = choice?.addresses.orEmpty()
                    }
                    session = null
                    choice = null
                }
                is ConnectView.Pin -> {
                    session = null
                    val chosen = choice
                    if (before is ConnectView.Connecting && chosen != null && chosen.isStraight) {
                        count("PIN screen after entry without PIN")
                    }
                    if (before is ConnectView.Connecting && chosen != null && chosen.identity == null) {
                        // Only a known computer that did not authorize the phone answered.
                        chosen.identity = world.judged.drop(since)
                            .firstOrNull { phone.computers.find(it.computer!!.id) != null }?.computer?.id
                    }
                }
                is ConnectView.Connecting -> session = null
            }
        }

        // ------------------------------------------------------------ after each step

        private fun check() {
            val view = flow.view.value
            checkHost()
            verify(phone.vault.onMain.isEmpty()) { "keys touched on the main thread: ${phone.vault.onMain}" }
            verify(delivery == null) { "an accepted session was not kept" }
            val values = phone.storage.values
            val text = values.entries.joinToString { "${it.key}=${it.value}" }
            verify(tokens.none { Base64.getEncoder().encodeToString(it) in text }) { "a token was written down" }
            checkKeys(values)
            if (!phone.io.isHolding) checkQuiet(view, values)
            assertTrue(broken.isEmpty(), failure())
        }

        private fun checkHost() {
            for (call in phone.host.calls.drop(checkedCalls)) {
                val (from, to) = when (call) {
                    "connected" -> listOf("out") to "in"
                    "resumed" -> listOf("dropped") to "in"
                    "dropped" -> listOf("in") to "dropped"
                    "ended" -> listOf("in", "dropped") to "out"
                    else -> {
                        verify(call != "farewell lost") { "a farewell on a closed connection" }
                        continue
                    }
                }
                verify(hostState in from) { "the app was told $call while $hostState" }
                hostState = to
            }
            checkedCalls = phone.host.calls.size
        }

        /** A computer known before and after keeps its own key, and a key is never without a record. */
        private fun checkKeys(values: Map<String, String>) {
            val now = values.filterKeys { it.startsWith("computer-key:") }
            ownKeys.forEach { (entry, key) ->
                val id = ComputerId(entry.removePrefix("computer-key:"))
                verify(id in erased || now[entry] == key) { "the key of a known computer changed" }
            }
            ownKeys = now
            erased.clear()
            val recorded = values.filterKeys { it.endsWith("-key") || "-key:" in it }.values.toSet() +
                values.keys.filter { it.startsWith("leftover-key:") }.map { it.removePrefix("leftover-key:") }
            verify(recorded.containsAll(phone.keyStore.keys)) { "a key without a record: ${phone.keyStore.keys}" }
        }

        /** With no work of the keys waiting: nothing is left open or provisional behind a screen without attempt. */
        private fun checkQuiet(view: ConnectView, values: Map<String, String>) {
            if (view is ConnectView.InSession && view.reconnecting == null) {
                verify(world.open == listOf(phone.host.link!!.address)) { "open in session: ${world.open}" }
            }
            if (view !is ConnectView.Home && view !is ConnectView.Pin && view !is ConnectView.Ended) return
            phone.settle()
            verify("provisional-key" !in values) { "a provisional key left over in $view" }
            verify(world.open.isEmpty()) { "connections left open in $view: ${world.open}" }
            val withoutAnswer = pinWithoutAnswer.map { "pin-key:${it.computer!!.id.hex}" }
            val left = values.keys.filter { it.startsWith("pin-key:") && it !in withoutAnswer }
            verify(left.isEmpty()) { "a key kept for a PIN that was answered: $left" }
            if (values.keys.any { it.startsWith("pin-key:") }) count("PIN without answer")
        }

        /** The user leaves whatever is on screen. */
        private fun goHome() {
            phone.io.release()
            world.onRequest = { _, _ -> }
            repeat(8) {
                when (flow.view.value) {
                    is ConnectView.Connecting -> call("cancel") { cancel() }
                    is ConnectView.InSession -> call("endSession") { endSession() }
                    else -> call("back") { back() }
                }
                phone.pass(60_000)
                observe()
            }
        }
    }
}
