package dev.lazyremote.client

/** The computer of the tests: keeps what it was asked to do and confirms it when told to. */
class FakePort : InputPort {
    val sent = mutableListOf<ClientInput>()
    private var lastSeq = 0L
    private var confirmed = 0L

    override fun send(input: ClientInput): Long? {
        sent += input
        if (input is ClientInput.MoveBy || input is ClientInput.MoveTo) return null
        return ++lastSeq
    }

    override fun isConfirmed(seq: Long): Boolean = seq <= confirmed

    /** The computer did everything it received. */
    fun confirmAll() {
        confirmed = lastSeq
    }

    /** What arrived since the last time. */
    fun take(): List<ClientInput> = sent.toList().also { sent.clear() }
}
