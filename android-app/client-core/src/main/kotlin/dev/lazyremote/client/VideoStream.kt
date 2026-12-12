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

    /** Configuração atual anunciada pelo host, ou null antes do primeiro `StreamConfig`. */
    val currentConfigId: Long? get() = configId

    /** Se algum quadro da configuração atual já foi exibido na superfície. */
    val hasFrame: Boolean get() = shown

    /** Começa a aceitar quadros de uma nova configuração de fluxo. */
    fun onStreamConfig(newConfigId: Long) {
        configId = newConfigId
        awaitingKeyframe = true
        shown = false
    }

    /** Classifica um quadro recebido do host. */
    fun onFrame(frameConfigId: Long, keyframe: Boolean): VideoFrameDecision {
        val current = configId ?: return VideoFrameDecision.IGNORE
        if (frameConfigId != current) return VideoFrameDecision.IGNORE
        if (awaitingKeyframe) {
            if (!keyframe) return VideoFrameDecision.WAIT_KEYFRAME
            awaitingKeyframe = false
        }
        return VideoFrameDecision.DELIVER
    }

    /**
     * O decodificador desenhou um quadro. Devolve true somente na primeira vez depois de
     * uma configuração ou de uma recuperação, para a interface atualizar o estado uma vez.
     */
    fun onRendered(): Boolean {
        if (configId == null || shown) return false
        shown = true
        return true
    }

    /** Erro de decodificação: mantém o quadro atual e volta a exigir quadro-chave. */
    fun onDecodeError() {
        if (configId != null) awaitingKeyframe = true
    }

    /** Sessão encerrada, substituída ou reconectada: esquece configuração e quadro. */
    fun reset() {
        configId = null
        awaitingKeyframe = true
        shown = false
    }
}
