package dev.lazyremote.client

/**
 * Evento de entrada produzido pelo núcleo do cliente antes da numeração de `seq`.
 * O adaptador Android o converte em `KeyEvent` ou `Text` de docs/specs/SPEC-001.
 */
sealed interface ClientInput {
    data class Key(val code: Int, val pressed: Boolean) : ClientInput
    data class TypedText(val text: String) : ClientInput
}

/** Modificadores da barra de teclas especiais (SPEC-005). */
enum class KeyModifier(val code: Int) {
    CTRL(KeyCodes.CTRL),
    ALT(KeyCodes.ALT),
    SHIFT(KeyCodes.SHIFT),
    WIN(KeyCodes.WIN),
}

/** Estados visuais e de envio de um modificador (SPEC-005). */
enum class ModifierMode { INACTIVE, ONE_SHOT, LOCKED }

/** Modificadores que transformam texto em atalho (`Shift` sozinho não transforma). */
private val COMMAND_MODIFIERS = listOf(KeyModifier.CTRL, KeyModifier.ALT, KeyModifier.WIN)

/**
 * Estado dos modificadores `Ctrl`, `Alt`, `Shift` e `Win` da barra especial.
 *
 * Um toque ativa para a próxima tecla (*one-shot*), dois toques rápidos ou um toque longo
 * travam o modificador (SPEC-005). O núcleo devolve os eventos a enviar; nada de rede aqui.
 */
class ModifierBar(private val doubleTapMs: Long = 350L) {
    private val modes = KeyModifier.entries.associateWith { ModifierMode.INACTIVE }.toMutableMap()
    private val lastTapMs = mutableMapOf<KeyModifier, Long>()

    /** Estado atual do modificador. */
    fun mode(modifier: KeyModifier): ModifierMode = modes.getValue(modifier)

    /** Se o modificador está pressionado no host neste momento. */
    fun isPressed(modifier: KeyModifier): Boolean = mode(modifier) != ModifierMode.INACTIVE

    /** Se há `Ctrl`, `Alt` ou `Win` ativo (one-shot ou travado). */
    fun commandPressed(): Boolean = COMMAND_MODIFIERS.any { isPressed(it) }

    /** Um toque no modificador, com o instante monotônico do toque. */
    fun tap(modifier: KeyModifier, nowMs: Long): List<ClientInput> {
        val previous = lastTapMs[modifier]
        lastTapMs[modifier] = nowMs
        val doubleTap = previous != null && nowMs >= previous && nowMs - previous <= doubleTapMs
        return when (mode(modifier)) {
            ModifierMode.LOCKED -> {
                modes[modifier] = ModifierMode.INACTIVE
                lastTapMs.remove(modifier)
                listOf(release(modifier))
            }
            ModifierMode.ONE_SHOT -> {
                // O segundo toque solta o modificador. `Win` nunca trava por duplo
                // toque: é a soltura de `VK_LWIN` que abre o Menu Iniciar, então o
                // segundo toque precisa soltar de verdade (SPEC-005, "Win sozinho").
                // Travar `Win` continua possível pelo toque longo.
                if (doubleTap && modifier != KeyModifier.WIN) {
                    modes[modifier] = ModifierMode.LOCKED
                    emptyList()
                } else {
                    modes[modifier] = ModifierMode.INACTIVE
                    lastTapMs.remove(modifier)
                    listOf(release(modifier))
                }
            }
            ModifierMode.INACTIVE -> {
                modes[modifier] = if (doubleTap && modifier != KeyModifier.WIN) {
                    ModifierMode.LOCKED
                } else {
                    ModifierMode.ONE_SHOT
                }
                listOf(press(modifier))
            }
        }
    }

    /** Toque longo (≥ 350 ms) no modificador: trava sem repetir o pressionamento. */
    fun longPress(modifier: KeyModifier): List<ClientInput> = when (mode(modifier)) {
        ModifierMode.INACTIVE -> {
            modes[modifier] = ModifierMode.LOCKED
            listOf(press(modifier))
        }
        ModifierMode.ONE_SHOT -> {
            modes[modifier] = ModifierMode.LOCKED
            emptyList()
        }
        ModifierMode.LOCKED -> emptyList()
    }

    /** Fim de um comando: solta somente os modificadores one-shot (SPEC-005). */
    fun completeCommand(): List<ClientInput> = releaseWhere { it == ModifierMode.ONE_SHOT }

    /** Solta os one-shot sem usar, antes de enviar texto que não é atalho. */
    fun releaseOneShot(): List<ClientInput> = releaseWhere { it == ModifierMode.ONE_SHOT }

    /** Solta todos os modificadores pressionados (ocultar teclado, queda, encerramento). */
    fun releaseAll(): List<ClientInput> = releaseWhere { it != ModifierMode.INACTIVE }

    /** Limpa o estado local sem enviar eventos (reconexão ou sessão encerrada). */
    fun clear() {
        KeyModifier.entries.forEach { modes[it] = ModifierMode.INACTIVE }
        lastTapMs.clear()
    }

    private fun releaseWhere(predicate: (ModifierMode) -> Boolean): List<ClientInput> {
        val events = mutableListOf<ClientInput>()
        for (modifier in KeyModifier.entries) {
            if (predicate(mode(modifier))) {
                modes[modifier] = ModifierMode.INACTIVE
                lastTapMs.remove(modifier)
                events += release(modifier)
            }
        }
        return events
    }

    private fun press(modifier: KeyModifier): ClientInput = ClientInput.Key(modifier.code, true)

    private fun release(modifier: KeyModifier): ClientInput = ClientInput.Key(modifier.code, false)
}

/** Resultado de uma ação de teclado: eventos a enviar e eventual aviso ao usuário. */
data class KeyOutcome(val events: List<ClientInput>, val warning: Warning? = null) {
    enum class Warning { CTRL_ALT_DEL }
}

/**
 * Traduz texto confirmado pelo IME e teclas especiais em eventos de entrada,
 * conforme docs/specs/SPEC-005-virtual-keyboard.md.
 */
class KeyboardController(private val modifiers: ModifierBar) {

    /** Tecla especial (Esc, Tab, Backspace, Enter, Del, setas, espaço, F1–F12). */
    fun specialKey(code: Int): KeyOutcome {
        if (code == KeyCodes.DELETE &&
            modifiers.isPressed(KeyModifier.CTRL) &&
            modifiers.isPressed(KeyModifier.ALT)
        ) {
            return KeyOutcome(modifiers.releaseOneShot(), KeyOutcome.Warning.CTRL_ALT_DEL)
        }
        val events = mutableListOf<ClientInput>()
        events += ClientInput.Key(code, true)
        events += ClientInput.Key(code, false)
        events += modifiers.completeCommand()
        return KeyOutcome(events)
    }

    /** Clique de mouse consome os modificadores one-shot (SPEC-005). */
    fun commandClick(): List<ClientInput> = modifiers.completeCommand()

    /** Um `Backspace` por caractere removido no campo do IME. */
    fun backspaces(count: Int): List<ClientInput> {
        if (count <= 0) return emptyList()
        val events = mutableListOf<ClientInput>()
        repeat(count) {
            events += ClientInput.Key(KeyCodes.BACKSPACE, true)
            events += ClientInput.Key(KeyCodes.BACKSPACE, false)
        }
        return events
    }

    /**
     * Texto confirmado: `\n` vira `Enter`, `\t` vira `Tab`, caracteres de controle são
     * descartados e o restante é dividido em blocos de até 1024 bytes UTF-8. Com
     * `Ctrl`/`Alt`/`Win` ativo, letra, dígito ou espaço viram atalho (`Key`) e consomem o
     * one-shot; caractere fora da tabela solta o one-shot antes de seguir como texto.
     */
    fun commitText(text: String): KeyOutcome {
        val events = mutableListOf<ClientInput>()
        val buffer = StringBuilder()

        fun flushBuffer() {
            if (buffer.isEmpty()) return
            chunkUtf8(buffer.toString()).forEach { events += ClientInput.TypedText(it) }
            buffer.clear()
        }

        for (char in text) {
            when {
                char == '\n' -> {
                    flushBuffer()
                    events += ClientInput.Key(KeyCodes.ENTER, true)
                    events += ClientInput.Key(KeyCodes.ENTER, false)
                    events += modifiers.completeCommand()
                }
                char == '\t' -> {
                    flushBuffer()
                    events += ClientInput.Key(KeyCodes.TAB, true)
                    events += ClientInput.Key(KeyCodes.TAB, false)
                    events += modifiers.completeCommand()
                }
                char.code < 0x20 || char.code == 0x7F -> Unit
                else -> {
                    val key = KeyCodes.forAscii(char)
                    if (key != null && modifiers.commandPressed()) {
                        flushBuffer()
                        events += ClientInput.Key(key, true)
                        events += ClientInput.Key(key, false)
                        events += modifiers.completeCommand()
                    } else {
                        if (modifiers.commandPressed()) events += modifiers.releaseOneShot()
                        buffer.append(char)
                    }
                }
            }
        }
        flushBuffer()
        return KeyOutcome(events)
    }
}

/**
 * Divide o texto em blocos de no máximo [maxBytes] bytes UTF-8, nunca partindo um caractere
 * multibyte (SPEC-005, AC-3).
 */
fun chunkUtf8(text: String, maxBytes: Int = 1024): List<String> {
    require(maxBytes > 0) { "maxBytes precisa ser positivo" }
    if (text.isEmpty()) return emptyList()
    val chunks = mutableListOf<String>()
    val current = StringBuilder()
    var currentBytes = 0
    var index = 0
    while (index < text.length) {
        val unit = text[index]
        val surrogatePair = unit.isHighSurrogate() &&
            index + 1 < text.length &&
            text[index + 1].isLowSurrogate()
        val charCount = if (surrogatePair) 2 else 1
        val codePoint = if (surrogatePair) {
            0x10000 + ((unit.code - 0xD800) shl 10) + (text[index + 1].code - 0xDC00)
        } else {
            unit.code
        }
        val charBytes = utf8Length(codePoint)
        if (currentBytes + charBytes > maxBytes && current.isNotEmpty()) {
            chunks += current.toString()
            current.clear()
            currentBytes = 0
        }
        current.append(text, index, index + charCount)
        currentBytes += charBytes
        index += charCount
    }
    if (current.isNotEmpty()) chunks += current.toString()
    return chunks
}

private fun utf8Length(codePoint: Int): Int = when {
    codePoint <= 0x7F -> 1
    codePoint <= 0x7FF -> 2
    codePoint <= 0xFFFF -> 3
    else -> 4
}

/** Delta do campo do IME: quantos caracteres remover e o que enviar como texto. */
data class ImeUpdate(val removed: Int, val committed: String, val restoreSentinel: Boolean)

/**
 * Captura de texto do IME sem perda (docs/specs/SPEC-005-virtual-keyboard.md).
 *
 * Mantém o histórico confirmado e compara com o novo valor do campo: texto em composição
 * fica só no buffer local até ser confirmado; substituições e apagamentos viram o número
 * exato de `Backspace` seguido do texto novo. Um caractere sentinela no início garante que
 * o Backspace do IME continue gerando eventos mesmo com o campo "vazio".
 */
class ImeCapture(private val sentinel: String = SENTINEL.toString()) {
    private var confirmed = sentinel

    /** Texto que o campo deve exibir (sentinela + texto já confirmado). */
    fun displayedValue(): String = confirmed

    /** Limpa o histórico, usado ao ocultar o teclado ou encerrar a sessão. */
    fun reset() {
        confirmed = sentinel
    }

    /**
     * Compara o valor atual do campo e a faixa de composição do IME com o último texto
     * confirmado e devolve o que precisa ser enviado ao host.
     */
    fun update(value: String, compositionStart: Int, compositionEnd: Int): ImeUpdate {
        val hasComposition = compositionStart >= 0 &&
            compositionEnd > compositionStart &&
            compositionEnd <= value.length
        val confirmedValue = if (hasComposition) {
            value.removeRange(compositionStart, compositionEnd)
        } else {
            value
        }
        val hadSentinel = confirmedValue.startsWith(sentinel)
        val text = if (hadSentinel) confirmedValue.substring(sentinel.length) else confirmedValue
        val previous = confirmed.removePrefix(sentinel)
        val common = commonPrefixLength(previous, text)
        // Backspace apaga um caractere, não uma unidade UTF-16: conte pontos de código.
        var removed = previous.codePointCount(common, previous.length)
        if (!hadSentinel && text == previous) {
            // O IME apagou o sentinela: foi o Backspace com o campo já vazio.
            removed += 1
        }
        val committed = text.substring(common)
        confirmed = sentinel + text
        return ImeUpdate(removed = removed, committed = committed, restoreSentinel = !hadSentinel)
    }

    companion object {
        /** Sentinela invisível no início do campo. */
        const val SENTINEL: Char = '\u200B'
    }
}

private fun commonPrefixLength(a: String, b: String): Int {
    val limit = minOf(a.length, b.length)
    var index = 0
    while (index < limit && a[index] == b[index]) index += 1
    return index
}
