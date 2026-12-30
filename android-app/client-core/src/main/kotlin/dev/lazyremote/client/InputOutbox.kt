package dev.lazyremote.client

import dev.lazyremote.protocol.KeyEvent
import dev.lazyremote.protocol.KeyPosition
import dev.lazyremote.protocol.Message
import dev.lazyremote.protocol.MouseButtonEvent
import dev.lazyremote.protocol.MouseMoveAbsolute
import dev.lazyremote.protocol.MouseMoveRelative
import dev.lazyremote.protocol.MouseWheel
import dev.lazyremote.protocol.ReleaseAll
import dev.lazyremote.protocol.Text
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.max

/** The computer, as the classes that turn fingers, keys and mice into events see it. */
interface InputPort {
    /** Returns the number of the event, or null when it has none: a movement, or an event that can't be sent now. */
    fun send(input: ClientInput): Long?

    /** Whether the computer already did what the event of this number asked. */
    fun isConfirmed(seq: Long): Boolean
}

/**
 * Everything that waits to leave for the computer through one connection, in the order in which it was made. Numbers the
 * input events from 1 on.
 *
 * Movements still waiting become one, so that the cursor doesn't walk an old path again after a slow moment of the
 * network, and at most one leaves every 8 ms. Any other message sends the waiting movement first, at once: a click never
 * gets ahead of the movement that took the cursor to its place. Nothing else is joined, dropped or delayed.
 *
 * The interface adds and the thread that writes to the network takes, so every method is synchronized.
 */
class InputOutbox(private val clock: Clock, private var lastSeq: Long = 0L) {
    private val ready = ArrayDeque<Message>()
    private var movement: ClientInput? = null
    private var movedAtMs: Long? = null
    private var confirmedSeq = 0L

    /** There is no number left for another event, and none may be used twice: the connection has to end. */
    @get:Synchronized
    val isExhausted: Boolean get() = lastSeq >= MAX_SEQ

    /** Adds an event. Returns its number; a movement only gets one when it leaves. */
    @Synchronized
    fun add(input: ClientInput): Long? {
        if (input is ClientInput.MoveBy || input is ClientInput.MoveTo) {
            movement = movement.joinedWith(input) ?: input.also { releaseMovement() }
            return null
        }
        releaseMovement()
        return number(input)
    }

    /** Adds a message that has no number, such as a `Ping`. */
    @Synchronized
    fun add(message: Message) {
        releaseMovement()
        ready += message
    }

    /** Takes the next message that may leave now, or null when there is none. */
    @Synchronized
    fun take(): Message? {
        if (ready.isEmpty() && gapLeftMs() == 0L) releaseMovement()
        val message = ready.removeFirstOrNull()
        if (message is MouseMoveRelative || message is MouseMoveAbsolute) movedAtMs = clock.monotonicMs()
        return message
    }

    /** How long until [take] has a message, or null when nothing waits. */
    @Synchronized
    fun waitMs(): Long? = when {
        ready.isNotEmpty() -> 0L
        movement != null -> gapLeftMs()
        else -> null
    }

    /** The computer did everything up to this number. */
    @Synchronized
    fun confirm(lastSeq: Long) {
        confirmedSeq = max(confirmedSeq, lastSeq)
    }

    @Synchronized
    fun isConfirmed(seq: Long): Boolean = seq <= confirmedSeq

    private fun gapLeftMs(): Long =
        movedAtMs?.let { (it + MOVE_GAP_MS - clock.monotonicMs()).coerceIn(0L, MOVE_GAP_MS) } ?: 0L

    private fun ClientInput?.joinedWith(next: ClientInput): ClientInput? = when {
        this == null -> next
        this is ClientInput.MoveTo && next is ClientInput.MoveTo -> next
        this is ClientInput.MoveBy && next is ClientInput.MoveBy -> ClientInput.MoveBy(dx + next.dx, dy + next.dy)
        else -> null
    }

    private fun releaseMovement() {
        when (val waiting = movement) {
            null -> return
            is ClientInput.MoveBy -> waiting.inSteps().forEach(::number)
            else -> number(waiting)
        }
        movement = null
    }

    /** One event carries a limited distance: a longer one goes in equal steps, in a straight line. */
    private fun ClientInput.MoveBy.inSteps(): List<ClientInput> {
        val count = max(1, (max(abs(dx), abs(dy)) + MAX_MOVE - 1) / MAX_MOVE)
        fun part(total: Int, step: Int) = (total.toLong() * step / count).toInt()
        return (1..count).map {
            ClientInput.MoveBy(part(dx, it) - part(dx, it - 1), part(dy, it) - part(dy, it - 1))
        }
    }

    private fun number(input: ClientInput): Long? {
        if (isExhausted) return null
        lastSeq += 1
        ready += input.numbered(lastSeq)
        return lastSeq
    }

    private fun ClientInput.numbered(seq: Long): Message = when (this) {
        is ClientInput.Key -> KeyEvent(seq, code, pressed)
        is ClientInput.TypedText -> Text(seq, text)
        is ClientInput.Position -> KeyPosition(seq, position, pressed)
        is ClientInput.Button -> MouseButtonEvent(seq, button, pressed)
        is ClientInput.Wheel -> MouseWheel(seq, axis, delta.toShort())
        is ClientInput.MoveBy -> MouseMoveRelative(seq, dx.toShort(), dy.toShort())
        is ClientInput.MoveTo -> MouseMoveAbsolute(seq, configId, x, y)
        ClientInput.ReleaseAll -> ReleaseAll(seq)
    }

    private companion object {
        const val MOVE_GAP_MS = 8L

        /** Limit of `dx` and `dy` in `MouseMoveRelative`. */
        const val MAX_MOVE = 2_048

        /** The last number that fits in the protocol. */
        const val MAX_SEQ = 0xFFFF_FFFFL
    }
}

/**
 * Writes what an [InputOutbox] holds to the connection, always from [thread], which must have a single thread. Stops for
 * good at the first failure or at [stop]: the connection it writes to doesn't come back.
 */
class OutboxWriter(
    private val outbox: InputOutbox,
    private val thread: ScheduledExecutorService,
    private val write: (Message) -> Unit,
    private val onFailure: (Exception) -> Unit,
) {
    @Volatile
    private var stopped = false
    private var timer: ScheduledFuture<*>? = null

    /** Something was added. */
    fun wake() {
        if (!stopped && !thread.isShutdown) thread.execute(::drain)
    }

    fun stop() {
        stopped = true
    }

    private fun drain() {
        try {
            while (!stopped) write(outbox.take() ?: break)
        } catch (e: Exception) {
            stopped = true
            onFailure(e)
        }
        if (stopped || timer?.isDone == false) return
        timer = outbox.waitMs()?.let { thread.schedule(::onTime, it, TimeUnit.MILLISECONDS) }
    }

    private fun onTime() {
        timer = null
        drain()
    }
}
