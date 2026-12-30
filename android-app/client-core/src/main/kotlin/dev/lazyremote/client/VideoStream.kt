package dev.lazyremote.client

/**
 * Decisão do redutor de vídeo para um quadro recebido do host
 * (docs/specs/SPEC-003-screen-streaming.md e ADR-0006).
 */
enum class VideoFrameDecision {
    /** Quadro de outra configuração ou sem configuração ativa: não entregar. */
    IGNORE,

    /** Configuração válida, mas ainda falta o primeiro quadro-chave: não entregar. */
    WAIT_KEYFRAME,

    /** Quadro pode ir ao decodificador. */
    DELIVER,
}

/**
 * Redutor do fluxo de vídeo do cliente, sem dependência de Android.
 *
 * Decide quais quadros chegam ao decodificador:
 *
 * - o primeiro quadro de cada `config_id` precisa ser quadro-chave, porque H.264 não
 *   decodifica sem SPS/PPS (no JPEG todo quadro é quadro-chave);
 * - quadros de uma configuração anterior são descartados;
 * - depois de um erro de decodificação o cliente mantém o último quadro exibido e volta a
 *   exigir quadro-chave.
 *
 * O adaptador Android só chama o decodificador para os quadros aceitos aqui e avisa
 * [onRendered] quando o quadro foi realmente desenhado; a interface só esconde o
 * carregamento depois disso.
 */
class VideoStreamReducer {
    private var configId: Long? = null
    private var awaitingKeyframe = true
    private var shown = false
    private var failed = false

    /** The keyframe asked for after an error is late, and the screen says so over the last image. */
    var recovering = false
        private set

    /** Configuração atual anunciada pelo host, ou null antes do primeiro `StreamConfig`. */
    val currentConfigId: Long? get() = configId

    /** Se algum quadro da configuração atual já foi exibido na superfície. */
    val hasFrame: Boolean get() = shown

    /** Começa a aceitar quadros de uma nova configuração de fluxo. */
    fun onStreamConfig(newConfigId: Long) {
        configId = newConfigId
        awaitingKeyframe = true
        shown = false
        recovered()
    }

    /** Classifica um quadro recebido do host. */
    fun onFrame(frameConfigId: Long, keyframe: Boolean): VideoFrameDecision {
        val current = configId ?: return VideoFrameDecision.IGNORE
        if (frameConfigId != current) return VideoFrameDecision.IGNORE
        if (awaitingKeyframe) {
            if (!keyframe) return VideoFrameDecision.WAIT_KEYFRAME
            awaitingKeyframe = false
            recovered()
        }
        return VideoFrameDecision.DELIVER
    }

    /**
     * O decodificador desenhou um quadro de [frameConfigId]. Devolve true somente na primeira
     * vez de cada configuração, para a interface atualizar o estado uma vez. Um quadro da
     * configuração anterior ainda pode terminar de ser desenhado depois da troca: não conta.
     */
    fun onRendered(frameConfigId: Long): Boolean {
        if (configId != frameConfigId || shown) return false
        shown = true
        return true
    }

    /** Erro de decodificação: mantém o quadro atual e volta a exigir quadro-chave. */
    fun onDecodeError() {
        if (configId == null) return
        awaitingKeyframe = true
        failed = true
    }

    /** The time to wait in silence for the keyframe asked for after an error ran out. */
    fun onKeyframeLate() {
        recovering = failed
    }

    /** Sessão encerrada, substituída ou reconectada: esquece configuração e quadro. */
    fun reset() {
        configId = null
        awaitingKeyframe = true
        shown = false
        recovered()
    }

    private fun recovered() {
        failed = false
        recovering = false
    }
}
