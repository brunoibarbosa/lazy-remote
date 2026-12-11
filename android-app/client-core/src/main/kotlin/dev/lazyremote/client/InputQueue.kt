package dev.lazyremote.client

import dev.lazyremote.protocol.InputMessage
import java.util.TreeMap

/**
 * Fila de eventos de entrada com numeração `seq` começando em 1 e confirmação cumulativa.
 * Mantém os eventos não confirmados para descarte em queda (ADR-0003).
 *
 * Os métodos são sincronizados porque o envio parte da interface e as confirmações
 * chegam na thread de leitura da rede.
 */
class InputQueue {
    private var nextSeq: Long = 1
    private val pending = TreeMap<Long, InputMessage>()

    /** Cria o próximo evento já numerado e registra-o como pendente. */
    @Synchronized
    fun enqueue(factory: (Long) -> InputMessage): InputMessage {
        val seq = nextSeq
        nextSeq += 1
        val message = factory(seq)
        pending[seq] = message
        return message
    }

    /** Confirma cumulativamente todos os eventos até lastSeq. */
    @Synchronized
    fun onAck(lastSeq: Long) {
        pending.headMap(lastSeq, true).clear()
    }

    /** Devolve e limpa os eventos não confirmados (usado ao cair a conexão). */
    @Synchronized
    fun discardUnconfirmed(): List<InputMessage> {
        val all = pending.values.toList()
        pending.clear()
        return all
    }

    /** Reinicia a numeração em 1 para uma nova conexão autenticada. */
    @Synchronized
    fun resetForNewConnection() {
        pending.clear()
        nextSeq = 1
    }

    @Synchronized
    fun pendingCount(): Int = pending.size

    @Synchronized
    fun lastEnqueuedSeq(): Long = nextSeq - 1
}
