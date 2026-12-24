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
