package dev.lazyremote.client

import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Executa a [ReconnectPolicy] (docs/specs/SPEC-002, AC-11): espera antes de cada tentativa,
 * prazo por tentativa e teto global contado da detecção da queda. O teto interrompe a
 * tentativa em andamento.
 *
 * O [clock] é o monotônico do aparelho, que continua contando em suspensão.
 */
class Reconnector(private val policy: ReconnectPolicy, private val clock: Clock) {

    /**
     * [attempt] devolve o resultado definitivo ou `null` para tentar de novo, e precisa
     * responder ao cancelamento (ver [abortable]). Devolve `null` quando as tentativas ou a
     * janela se esgotam.
     */
    suspend fun <T : Any> run(
        detectedAtMs: Long,
        onAttempt: (Int) -> Unit,
        attempt: suspend () -> T?,
    ): T? {
        fun remainingMs() = policy.windowMs - (clock.monotonicMs() - detectedAtMs)
        return withTimeoutOrNull(remainingMs()) {
            var result: T? = null
            var number = 0
            for (waitMs in policy.delaysMs) {
                delay(waitMs)
                val left = remainingMs()
                if (left <= 0) break
                number += 1
                onAttempt(number)
                result = withTimeoutOrNull(minOf(policy.attemptTimeoutMs, left)) { attempt() }
                if (result != null) break
            }
            result
        }
    }
}
