package dev.lazyremote.client

/**
 * Política de reconexão limitada (ADR-0001/ADR-0007): espera crescente entre tentativas,
 * prazo por tentativa e teto global da janela de reconexão.
 */
class ReconnectPolicy(
    val delaysMs: List<Long> = listOf(500, 1000, 2000, 4000, 7000),
    val attemptTimeoutMs: Long = 3000,
    val windowMs: Long = 30000,
) {
    init {
        require(delaysMs.isNotEmpty()) { "a política precisa de ao menos uma tentativa" }
        require(delaysMs.all { it >= 0 }) { "esperas não podem ser negativas" }
        require(totalMs() <= windowMs) {
            "política de reconexão (${totalMs()} ms) excede a janela de $windowMs ms"
        }
    }

    /** Tempo máximo consumido pelas esperas mais o prazo de cada tentativa. */
    fun totalMs(): Long = delaysMs.sum() + attemptTimeoutMs * delaysMs.size
}
