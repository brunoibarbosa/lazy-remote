package dev.lazyremote.client

import dev.lazyremote.protocol.InputMessage
import dev.lazyremote.protocol.KeyPosition
import dev.lazyremote.protocol.Message
import dev.lazyremote.protocol.MouseButton
import dev.lazyremote.protocol.MouseButtonEvent
import dev.lazyremote.protocol.MouseMoveAbsolute
import dev.lazyremote.protocol.MouseMoveRelative
import dev.lazyremote.protocol.MouseWheel
import dev.lazyremote.protocol.Ping
import dev.lazyremote.protocol.ReleaseAll
import dev.lazyremote.protocol.Text
import dev.lazyremote.protocol.WheelAxis
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test

class InputOutboxTest {
    private var now = 0L
    private val outbox = InputOutbox({ now })
    private val press = ClientInput.Button(MouseButton.LEFT, true)
    private val release = ClientInput.Button(MouseButton.LEFT, false)

    private fun takeAll(): List<Message> = generateSequence(outbox::take).toList()

    @Test
    fun `events leave in order, numbered from one`() {
        assertEquals(1L, outbox.add(press))
        assertEquals(2L, outbox.add(ClientInput.Wheel(WheelAxis.HORIZONTAL, -240)))
        assertEquals(3L, outbox.add(ClientInput.TypedText("olá")))
        assertEquals(4L, outbox.add(ClientInput.Position(0x1E, true)))
        assertEquals(5L, outbox.add(ClientInput.ReleaseAll))

        assertEquals(
            listOf(
                MouseButtonEvent(1, MouseButton.LEFT, true),
                MouseWheel(2, WheelAxis.HORIZONTAL, -240),
                Text(3, "olá"),
                KeyPosition(4, 0x1E, true),
                ReleaseAll(5),
            ),
            takeAll(),
        )
        assertNull(outbox.waitMs())
    }

    /** SPEC-004 AC-8. */
    @Test
    fun `movements that wait become one, and one leaves every 8 ms`() {
        outbox.add(ClientInput.MoveBy(3, -1))
        assertEquals(listOf<Message>(MouseMoveRelative(1, 3, -1)), takeAll())

        now = 2
        outbox.add(ClientInput.MoveBy(1, 1))
        outbox.add(ClientInput.MoveBy(10, 0))
        assertNull(outbox.take())
        assertEquals(6L, outbox.waitMs())
        now = 7
        outbox.add(ClientInput.MoveBy(0, 5))
        assertNull(outbox.take())
        now = 8
        assertEquals(listOf<Message>(MouseMoveRelative(2, 11, 6)), takeAll())
        assertNull(outbox.waitMs())
    }

    /** SPEC-004 AC-8. */
    @Test
    fun `only the newest place on the image counts`() {
        outbox.add(ClientInput.MoveTo(7, 1, 1))
        takeAll()
        outbox.add(ClientInput.MoveTo(7, 2, 2))
        outbox.add(ClientInput.MoveTo(7, 9, 3))
        now = 8
        assertEquals(listOf<Message>(MouseMoveAbsolute(2, 7, 9, 3)), takeAll())
    }

    /** SPEC-004 AC-8. */
    @Test
    fun `a button takes the waiting movement with it at once, and is never lost`() {
        outbox.add(ClientInput.MoveBy(1, 0))
        takeAll()
        outbox.add(ClientInput.MoveBy(5, 0))
        outbox.add(press)
        outbox.add(ClientInput.MoveBy(6, 0))
        outbox.add(ClientInput.MoveBy(1, 0))
        outbox.add(release)
        outbox.add(press)
        outbox.add(release)

        assertEquals(
            listOf(
                MouseMoveRelative(2, 5, 0),
                MouseButtonEvent(3, MouseButton.LEFT, true),
                MouseMoveRelative(4, 7, 0),
                MouseButtonEvent(5, MouseButton.LEFT, false),
                MouseButtonEvent(6, MouseButton.LEFT, true),
                MouseButtonEvent(7, MouseButton.LEFT, false),
            ),
            takeAll(),
        )
    }

    @Test
    fun `the two kinds of movement keep their order`() {
        outbox.add(ClientInput.MoveTo(7, 100, 100))
        outbox.add(ClientInput.MoveBy(1, 2))
        assertEquals(listOf<Message>(MouseMoveAbsolute(1, 7, 100, 100)), takeAll())
        now = 8
        assertEquals(listOf<Message>(MouseMoveRelative(2, 1, 2)), takeAll())
    }

    @Test
    fun `a long movement goes in steps that the protocol accepts`() {
        outbox.add(ClientInput.MoveBy(5_000, -2_500))
        val steps = takeAll().map { it as MouseMoveRelative }

        assertEquals(3, steps.size)
        assertTrue(steps.all { it.dx in -2_048..2_048 && it.dy in -2_048..2_048 })
        assertEquals(5_000 to -2_500, steps.sumOf { it.dx.toInt() } to steps.sumOf { it.dy.toInt() })
        // A straight line: every step has the same slope.
        assertTrue(steps.all { it.dx + 2 * it.dy in -2..2 }, "$steps")
    }

    @Test
    fun `a message without number keeps its place in the line`() {
        outbox.add(press)
        outbox.add(ClientInput.MoveBy(4, 4))
        outbox.add(release)
        outbox.add(Ping(99))
        assertEquals(4L, outbox.add(press))

        assertEquals(Ping(99), takeAll()[3])

        now += 1
        outbox.add(ClientInput.MoveBy(5, 5))
        outbox.add(Ping(100))
        assertEquals(listOf(MouseMoveRelative(5, 5, 5), Ping(100)), takeAll())
    }

    @Test
    fun `the confirmation covers every event up to its number`() {
        val first = outbox.add(press)!!
        val second = outbox.add(release)!!
        assertFalse(outbox.isConfirmed(first))

        outbox.confirm(first)
        assertTrue(outbox.isConfirmed(first))
        assertFalse(outbox.isConfirmed(second))
        outbox.confirm(second)
        outbox.confirm(first)
        assertTrue(outbox.isConfirmed(second))
    }

    @Test
    fun `no number is used twice`() {
        val full = InputOutbox({ now }, lastSeq = 0xFFFF_FFFEL)
        assertFalse(full.isExhausted)
        assertEquals(0xFFFF_FFFFL, full.add(press))
        assertTrue(full.isExhausted)
        assertNull(full.add(release))
        assertEquals(listOf(0xFFFF_FFFFL), generateSequence(full::take).map { (it as InputMessage).seq }.toList())
    }
}

class OutboxWriterTest {
    @Volatile
    private var now = 0L
    private val outbox = InputOutbox({ now })
    private val written = CopyOnWriteArrayList<Message>()
    private val failures = CopyOnWriteArrayList<Exception>()
    private val thread = Executors.newSingleThreadScheduledExecutor()

    @Volatile
    private var broken = false
    private val writer = OutboxWriter(outbox, thread, { if (broken) throw IOException("cut") else written += it }) {
        failures += it
    }

    @AfterEach
    fun close() {
        thread.shutdownNow()
    }

    private fun done() = thread.submit {}.get(5, TimeUnit.SECONDS)

    private fun waitFor(count: Int) {
        val end = System.nanoTime() + 5_000_000_000
        while (written.size < count && System.nanoTime() < end) Thread.sleep(2)
        assertEquals(count, written.size)
    }

    @Test
    fun `writes what was added, and a movement that had to wait leaves by itself`() {
        outbox.add(ClientInput.MoveBy(1, 0))
        writer.wake()
        waitFor(1)
        outbox.add(ClientInput.MoveBy(2, 0))
        writer.wake()
        done()
        assertEquals(1, written.size)

        now = 8
        waitFor(2)
        assertEquals(MouseMoveRelative(2, 2, 0), written.last())
    }

    @Test
    fun `a failure is reported once and nothing else is written`() {
        broken = true
        outbox.add(Ping(1))
        outbox.add(Ping(2))
        writer.wake()
        done()
        broken = false
        outbox.add(Ping(3))
        writer.wake()
        done()

        assertEquals(1, failures.size)
        assertTrue(written.isEmpty())
    }

    @Test
    fun `nothing leaves after stop`() {
        writer.stop()
        outbox.add(Ping(1))
        writer.wake()
        done()
        assertTrue(written.isEmpty() && failures.isEmpty())
    }
}
