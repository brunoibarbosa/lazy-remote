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
class KeyboardController(private val modifiers: ModifierBar, private val ime: ImeCapture = ImeCapture()) {

    /**
     * Turns a change of the IME field, composition included, into what has to be sent. Null when the change was made
     * before the field last started over ([ImeCapture.generation]): the caller must drop it. With `Ctrl`, `Alt` or
     * `Win` down, what is still being composed is used at once: a shortcut can't wait for the word to be confirmed.
     */
    fun imeChanged(
        value: String,
        compositionStart: Int,
        compositionEnd: Int,
        generation: Int = ime.generation,
    ): List<ClientInput>? {
        if (generation != ime.generation) return null
        if (modifiers.commandPressed()) return commandChanged(ime.update(value, -1, -1))
        val update = ime.update(value, compositionStart, compositionEnd)
        val events = mutableListOf<ClientInput>()
        if (update.removed > 0) {
            events += backspaces(update.removed)
            events += modifiers.completeCommand()
        }
        events += commitText(update.committed).events
        // An Enter or a Tab may move the cursor: the field no longer precedes it.
        if (events.any { it is ClientInput.Key && it.pressed && it.code != KeyCodes.BACKSPACE }) ime.reset()
        return events
    }

    /**
     * A change of the field with `Ctrl`, `Alt` or `Win` down. The field started over when the modifier went down and
     * does so again after each change: all it can hold is the key that the user has just touched.
     */
    private fun commandChanged(update: ImeUpdate): List<ClientInput> {
        // The phone's keyboard may put a space by itself before a letter: it isn't part of the shortcut.
        val typed = update.committed.trimStart(' ').ifEmpty { update.committed }
        val key = typed.singleOrNull()?.let(::shortcutKey)
        val events = when {
            key != null -> press(key) + modifiers.completeCommand()
            // Not a shortcut: it is typed as text.
            typed.isNotEmpty() -> modifiers.releaseOneShot() + commitText(update.committed).events
            update.removed > 0 -> press(KeyCodes.BACKSPACE) + modifiers.completeCommand()
            else -> emptyList()
        }
        ime.reset()
        return events
    }

    private fun shortcutKey(char: Char): Int? = when (char) {
        '\n' -> KeyCodes.ENTER
        '\t' -> KeyCodes.TAB
        else -> KeyCodes.forAscii(char)
    }

    /** Before a mouse button or a shortcut, which may move the cursor: types what is composed and empties the field. */
    fun finishTyping(): List<ClientInput> = typePending().also { ime.reset() }

    /** Hiding the keyboard: what is composed is typed, then every modifier is released. */
    fun hideKeyboard(): List<ClientInput> = finishTyping() + modifiers.releaseAll()

    /** Tecla especial (Esc, Tab, Backspace, Enter, Del, setas, espaço, F1–F12). */
    fun specialKey(code: Int): KeyOutcome {
        val events = typePending().toMutableList()
        if (code == KeyCodes.DELETE &&
            modifiers.isPressed(KeyModifier.CTRL) &&
            modifiers.isPressed(KeyModifier.ALT)
        ) {
            events += modifiers.releaseOneShot()
            return KeyOutcome(events, KeyOutcome.Warning.CTRL_ALT_DEL)
        }
        events += press(code)
        events += modifiers.completeCommand()
        ime.reset()
        return KeyOutcome(events)
    }

    /** A tap on a modifier of the bar, at a monotonic time. */
    fun tapModifier(modifier: KeyModifier, nowMs: Long): List<ClientInput> =
        beforeModifier(modifier) + modifiers.tap(modifier, nowMs)

    /** A long press on a modifier of the bar. */
    fun longPressModifier(modifier: KeyModifier): List<ClientInput> =
        beforeModifier(modifier) + modifiers.longPress(modifier)

    /**
     * What is composed goes first: the modifier isn't for it. For a shortcut the field starts over too, so that the
     * phone's keyboard has no earlier text to correct, complete or erase in place of the key that the user touches.
     */
    private fun beforeModifier(modifier: KeyModifier): List<ClientInput> =
        if (modifier in COMMAND_MODIFIERS) finishTyping() else typePending()

    /** Clique de mouse consome os modificadores one-shot (SPEC-005). */
    fun commandClick(): List<ClientInput> = modifiers.completeCommand()

    /** Um `Backspace` por caractere removido no campo do IME. */
    fun backspaces(count: Int): List<ClientInput> = List(count) { press(KeyCodes.BACKSPACE) }.flatten()

    /**
     * Texto confirmado: `\n` vira `Enter`, `\t` vira `Tab`, caracteres de controle são
     * descartados e o restante é dividido em blocos de até 1024 bytes UTF-8.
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
                char == '\n' || char == '\t' -> {
                    flushBuffer()
                    events += press(if (char == '\n') KeyCodes.ENTER else KeyCodes.TAB)
                    events += modifiers.completeCommand()
                }
                char.code < 0x20 || char.code == 0x7F -> Unit
                else -> buffer.append(char)
            }
        }
        flushBuffer()
        return KeyOutcome(events)
    }

    /** Types what the field holds and the computer doesn't have yet. */
    private fun typePending(): List<ClientInput> {
        val update = ime.commit()
        // No `completeCommand` after these Backspaces: a one-shot `Shift` belongs to the key that comes next.
        return backspaces(update.removed) + commitText(update.committed).events
    }

    private fun press(code: Int): List<ClientInput> = listOf(ClientInput.Key(code, true), ClientInput.Key(code, false))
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
    private var sent = ""
    private var field = sentinel

    /** Goes up each time the field starts over: a change made to the field from before that would type it again. */
    var generation = 0
        private set

    /** What the field must show: the sentinel and what was typed, already sent or still composing. */
    fun displayedValue(): String = field

    /** Starts over: what is typed from now on doesn't follow the previous text. */
    fun reset() {
        sent = ""
        if (field != sentinel) {
            field = sentinel
            generation += 1
        }
    }

    /**
     * Compara o valor atual do campo e a faixa de composição do IME com o último texto
     * confirmado e devolve o que precisa ser enviado ao host.
     */
    fun update(value: String, compositionStart: Int, compositionEnd: Int): ImeUpdate {
        val hasComposition = compositionStart >= 0 &&
            compositionEnd > compositionStart &&
            compositionEnd <= value.length
        // The phone's keyboard can take the cursor before the sentinel, and then it is no longer at the start.
        val at = value.indexOf(sentinel)
        val hadSentinel = at == 0
        val text = if (at < 0) value else value.removeRange(at, at + sentinel.length)
        // Only a Backspace on a field that showed nothing is meant for what is already on the computer.
        val deletedSentinel = at < 0 && text.isEmpty() && field == sentinel
        field = value
        // Without the sentinel the field is rewritten, which drops the composition: nothing can be left for later.
        val target = if (hasComposition && hadSentinel) {
            whileComposing(text, compositionStart - sentinel.length)
        } else {
            text
        }
        val delta = advanceTo(target)
        if (!hadSentinel) field = sentinel + text
        return delta.copy(
            removed = delta.removed + if (deletedSentinel) 1 else 0,
            restoreSentinel = !hadSentinel,
        )
    }

    /** Everything in the field, composition included, counted as sent from now on. */
    fun commit(): ImeUpdate = advanceTo(field.removePrefix(sentinel))

    /**
     * What the computer should hold while `text` is composing from `start` on. The phone's keyboard also underlines
     * words already sent, which is no change to them.
     */
    private fun whileComposing(text: String, start: Int): String {
        val before = text.substring(0, start.coerceAtLeast(0))
        return when {
            !sent.startsWith(before) -> before // changed before the composition
            sent.startsWith(text) -> text // only deleted
            else -> sent // added or replaced inside it: wait for the confirmation
        }
    }

    private fun advanceTo(target: String): ImeUpdate {
        val common = commonPrefixLength(sent, target)
        // Backspace apaga um caractere, não uma unidade UTF-16: conte pontos de código.
        val removed = sent.codePointCount(common, sent.length)
        sent = target
        return ImeUpdate(removed = removed, committed = target.substring(common), restoreSentinel = false)
    }

    companion object {
        /** Sentinela invisível no início do campo. */
        const val SENTINEL: Char = '\u200B'
    }
}

private fun commonPrefixLength(a: String, b: String): Int {
    val limit = minOf(a.length, b.length)
    var index = 0
    // By code point: a cut inside a surrogate pair would send half a character.
    while (index < limit && a.codePointAt(index) == b.codePointAt(index)) {
        index += Character.charCount(a.codePointAt(index))
    }
    return index
}
