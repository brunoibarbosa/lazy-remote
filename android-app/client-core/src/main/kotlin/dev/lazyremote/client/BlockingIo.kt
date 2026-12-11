package dev.lazyremote.client

import dev.lazyremote.protocol.Message
import java.io.Closeable
import java.util.concurrent.Executor
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Prazo da escrita do `Close` de despedida (docs/specs/SPEC-006). */
const val FAREWELL_TIMEOUT_MS: Long = 200

/**
 * Executa uma chamada bloqueante em [dispatcher]. Sockets não respondem a cancelamento, então
 * [abort] precisa fechá-los para que a chamada retorne quando a corrotina for cancelada ou o
 * prazo estourar.
 */
suspend fun <T> abortable(
    dispatcher: CoroutineDispatcher,
    abort: () -> Unit,
    block: () -> T,
): T = coroutineScope {
    val work = async(dispatcher) { runCatching(block) }
    try {
        work.await()
    } catch (e: CancellationException) {
        abort()
        throw e
    }.getOrThrow()
}

/** Guarda o recurso de uma tentativa de conexão para fechá-lo de outra thread. */
class AbortHandle {
    private var resource: Closeable? = null
    private var aborted = false

    /** Registra o recurso; se a tentativa já foi abortada, fecha-o na hora. */
    @Synchronized
    fun attach(value: Closeable) {
        resource = value
        if (aborted) runCatching { value.close() }
    }

    @Synchronized
    fun abort() {
        aborted = true
        runCatching { resource?.close() }
    }
}

/**
 * Escreve a mensagem de despedida em [writer], a fila que preserva a ordem das escritas, e
 * fecha a conexão. Se a escrita não terminar em [timeoutMs], fecha à força, o que também a
 * desbloqueia. Retorna sem esperar.
 */
fun CoroutineScope.sendFarewell(
    connection: Connection,
    message: Message,
    writer: Executor,
    timeoutMs: Long = FAREWELL_TIMEOUT_MS,
) {
    val watchdog = launch {
        delay(timeoutMs)
        connection.close()
    }
    writer.execute {
        runCatching { connection.send(message) }
        connection.close()
        watchdog.cancel()
    }
}
