package dev.lazyremote.client

import dev.lazyremote.protocol.Close
import dev.lazyremote.protocol.CloseReason
import dev.lazyremote.protocol.Message
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** SPEC-002 AC-11. */
@OptIn(ExperimentalCoroutinesApi::class)
class ReconnectorTest {

    private fun TestScope.reconnector(policy: ReconnectPolicy = ReconnectPolicy()) =
        Reconnector(policy, Clock { currentTime })

    @Test
    fun `cinco tentativas com as esperas e o prazo de 3 s`() = runTest {
        val starts = mutableListOf<Long>()
        val result = reconnector().run<Unit>(0, onAttempt = {}) {
            starts += currentTime
            awaitCancellation()
        }
        assertNull(result)
        assertEquals(listOf(500L, 4_500L, 9_500L, 16_500L, 26_500L), starts)
        assertEquals(29_500, currentTime)
    }

    @Test
    fun `teto global conta da deteccao e interrompe a tentativa`() = runTest {
        delay(10_000)
        var attempts = 0
        // A queda foi detectada 28 s atrás: restam 2 s.
        val result = reconnector().run<Unit>(currentTime - 28_000, onAttempt = { attempts = it }) {
            awaitCancellation()
        }
        assertNull(result)
        assertEquals(1, attempts)
        assertEquals(12_000, currentTime)
    }

    @Test
    fun `para na primeira tentativa com resultado`() = runTest {
        val numbers = mutableListOf<Int>()
        val result = reconnector().run(0, onAttempt = { numbers += it }) {
            if (numbers.size < 3) null else "retomada"
        }
        assertEquals("retomada", result)
        assertEquals(listOf(1, 2, 3), numbers)
    }

    @Test
    fun `janela ja esgotada nao tenta`() = runTest {
        delay(40_000)
        var attempts = 0
        assertNull(reconnector().run<Unit>(0, onAttempt = { attempts = it }) { null })
        assertEquals(0, attempts)
    }

    /** SPEC-002 AC-11: an answer that comes as the deadline of its attempt passes ends the return, without a wait. */
    @Test
    fun `what an attempt had got when its deadline passed ends the return at once`() = runTest {
        var got: String? = null
        val result = reconnector().run(0, onAttempt = {}, late = { got }) {
            try {
                awaitCancellation()
            } finally {
                got = "retomada"
            }
        }
        assertEquals("retomada", result)
        assertEquals(3_500, currentTime)
    }

    // ------------------------------------------------------------ waiting for the local network

    /** What a reconnection did, counted from the drop. */
    private data class Story(val startsMs: List<Long>, val endedMs: Long, val waiting: List<Pair<Long, Boolean>>)

    /**
     * A drop whose attempts take [attemptMs], or never answer when null. [changes] says when the local network goes and
     * comes back, and null that there is none to wait for.
     */
    private suspend fun TestScope.dropped(
        changes: List<Pair<Long, Boolean>>?,
        attemptMs: Long? = 2_000,
        hadNetwork: Boolean = true,
    ): Story {
        val droppedAt = currentTime
        fun sinceMs() = currentTime - droppedAt
        val network = changes?.let { MutableStateFlow(hadNetwork) }
        changes?.forEach { (atMs, isThere) ->
            launch {
                delay(atMs)
                network?.value = isThere
            }
        }
        val starts = mutableListOf<Long>()
        val waiting = mutableListOf<Pair<Long, Boolean>>()
        val result = reconnector().run<Unit>(droppedAt, {}, network, { waiting += sinceMs() to it }) {
            starts += sinceMs()
            if (attemptMs == null) awaitCancellation()
            delay(attemptMs)
            null
        }
        assertNull(result)
        return Story(starts, sinceMs(), waiting)
    }

    private val allFive = listOf(500L, 3_500L, 7_500L, 13_500L, 22_500L)

    /** SPEC-002 AC-11, AC-30. */
    @Test
    fun `with the network all along, or by the default path, five attempts end at 24,5 s`() = runTest {
        for (changes in listOf(emptyList<Pair<Long, Boolean>>(), null)) {
            assertEquals(Story(allFive, 24_500, emptyList()), dropped(changes))
        }
    }

    /** SPEC-002 AC-27. */
    @Test
    fun `without the network nothing starts, and it comes back at 12 s`() = runTest {
        val story = dropped(listOf(200L to false, 12_000L to true))

        assertEquals(listOf(12_000L, 15_000L, 19_000L, 25_000L), story.startsMs)
        assertEquals(30_000, story.endedMs)
        assertEquals(listOf(200L to true, 12_000L to false), story.waiting)
    }

    /** SPEC-002 AC-28, AC-32: any local network serves. */
    @Test
    fun `a network back in the middle of a wait starts the attempt at once`() = runTest {
        val story = dropped(listOf(2_800L to false, 3_200L to true))

        assertEquals(listOf(500L, 3_200L, 7_200L, 13_200L, 22_200L), story.startsMs)
        assertEquals(24_200, story.endedMs)
        assertEquals(listOf(2_800L to true, 3_200L to false), story.waiting)
    }

    /** SPEC-002 AC-28: the attempt under way counts. */
    @Test
    fun `a network lost during an attempt makes the next one wait`() = runTest {
        val story = dropped(listOf(1_000L to false, 10_000L to true))

        assertEquals(listOf(500L, 10_000L, 14_000L, 20_000L, 29_000L), story.startsMs)
        assertEquals(30_000, story.endedMs)
        assertEquals(listOf(2_500L to true, 10_000L to false), story.waiting)
    }

    /** SPEC-002 AC-28. */
    @Test
    fun `a network back during an attempt does not interrupt it`() = runTest {
        assertEquals(Story(allFive, 24_500, emptyList()), dropped(listOf(1_000L to false, 2_000L to true)))
    }

    /** SPEC-002 AC-29. */
    @Test
    fun `a network that never comes back ends the reconnection at 30 s`() = runTest {
        assertEquals(Story(emptyList(), 30_000, listOf(200L to true, 30_000L to false)), dropped(listOf(200L to false)))
        assertEquals(
            Story(listOf(500L), 30_000, listOf(3_000L to true, 30_000L to false)),
            dropped(listOf(3_000L to false)),
        )
    }

    /** SPEC-002 AC-11, AC-27: each attempt has 3 s. */
    @Test
    fun `with attempts that take their 3 s the fourth is cut at 30 s`() = runTest {
        val story = dropped(listOf(200L to false, 12_000L to true), attemptMs = null)

        assertEquals(listOf(12_000L, 16_000L, 21_000L, 28_000L), story.startsMs)
        assertEquals(30_000, story.endedMs)
    }

    /** SPEC-002 AC-27, AC-32. */
    @Test
    fun `without a network already at the drop, the first attempt waits for one`() = runTest {
        val story = dropped(listOf(5_000L to true), hadNetwork = false)

        assertEquals(5_000, story.startsMs.first())
        assertEquals(listOf(0L to true, 5_000L to false), story.waiting)
    }
}

class BlockingIoTest {

    /** Conexão cuja escrita trava até o fechamento, como um socket sem vazão. */
    private class StuckConnection : Connection {
        val closed = CountDownLatch(1)
        override fun send(message: Message) {
            closed.await()
            throw IOException("fechado")
        }
        override fun close() = closed.countDown()
    }

    /** SPEC-006 AC-1, AC-7. */
    @Test
    fun `despedida com escrita travada fecha a conexao no prazo`() {
        val writer = Executors.newSingleThreadExecutor()
        val connection = StuckConnection()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        scope.sendFarewell(connection, Close(CloseReason.ENDED_BY_CLIENT), writer, timeoutMs = 50)
        assertTrue(connection.closed.await(2, TimeUnit.SECONDS))
        writer.shutdown()
        assertTrue(writer.awaitTermination(2, TimeUnit.SECONDS))
    }

    @Test
    fun `prazo estourado aborta a chamada bloqueante`() = runBlocking {
        val connection = StuckConnection()
        val handle = AbortHandle()
        handle.attach { connection.close() }
        val result = withTimeoutOrNull(50) {
            abortable(Dispatchers.IO, handle::abort) { connection.closed.await(5, TimeUnit.SECONDS) }
        }
        assertNull(result)
        assertTrue(connection.closed.await(0, TimeUnit.SECONDS))
    }

    @Test
    fun `recurso registrado depois do aborto e fechado`() {
        val connection = StuckConnection()
        val handle = AbortHandle()
        handle.abort()
        handle.attach { connection.close() }
        assertTrue(connection.closed.await(0, TimeUnit.SECONDS))
    }
}
