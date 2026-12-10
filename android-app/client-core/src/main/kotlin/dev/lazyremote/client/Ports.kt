package dev.lazyremote.client

import dev.lazyremote.protocol.Message

/** Relógio monotônico injetável para políticas e gestos determinísticos. */
fun interface Clock {
    fun monotonicMs(): Long
}

/** Conexão autenticada usada pela máquina de estados. */
interface Connection {
    fun send(message: Message)
    fun close()
}

/** Guarda o token de sessão entre conexões. */
interface TokenStore {
    fun load(): ByteArray?
    fun save(token: ByteArray)
    fun forget()
}

/** Armazenamento em memória, usado em testes e até a persistência no aparelho existir. */
class InMemoryTokenStore(private var token: ByteArray? = null) : TokenStore {
    override fun load(): ByteArray? = token?.copyOf()
    override fun save(token: ByteArray) {
        this.token = token.copyOf()
    }
    override fun forget() {
        token = null
    }
}
