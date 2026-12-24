package dev.lazyremote.client

import dev.lazyremote.protocol.MouseButton
import dev.lazyremote.protocol.WheelAxis

/** Something for the computer to do, before [InputOutbox] gives it a number and sends it. */
sealed interface ClientInput {
    /** A key by what it means ([KeyCodes]): the bar of special keys and the shortcuts. */
    data class Key(val code: Int, val pressed: Boolean) : ClientInput

    data class TypedText(val text: String) : ClientInput

    /** A key by its place on the keyboard ([KeyPositions]): the keyboards connected to the phone. */
    data class Position(val position: Int, val pressed: Boolean) : ClientInput

    data class Button(val button: MouseButton, val pressed: Boolean) : ClientInput

    data class Wheel(val axis: WheelAxis, val delta: Int) : ClientInput

    /** Moves the cursor by pixels of the desktop. */
    data class MoveBy(val dx: Int, val dy: Int) : ClientInput

    /** Moves the cursor to a pixel of the frame of [configId]. */
    data class MoveTo(val configId: Long, val x: Int, val y: Int) : ClientInput

    /** Lets go of every key and button that the session holds down. */
    data object ReleaseAll : ClientInput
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

/** The order in which modifiers go up together. With `Ctrl` still down, no menu opens when the others go. */
private val RELEASE_ORDER = listOf(KeyModifier.ALT, KeyModifier.WIN, KeyModifier.SHIFT, KeyModifier.CTRL)

/**
 * Estado dos modificadores `Ctrl`, `Alt`, `Shift` e `Win` da barra especial.
 *
 * Um toque ativa para a próxima tecla (*one-shot*), dois toques rápidos ou um toque longo
 * travam o modificador (SPEC-005). O núcleo devolve os eventos a enviar; nada de rede aqui.
 */
class ModifierBar(private val doubleTapMs: Long = 350L) {
    private val modes = KeyModifier.entries.associateWith { ModifierMode.INACTIVE }.toMutableMap()
    private val lastTapMs = mutableMapOf<KeyModifier, Long>()

    /** The key or button, still down, that each modifier active for one key is serving. */
    private val servedBy = mutableMapOf<KeyModifier, Any>()

    /** What went down and has done nothing yet. */
    private val unused = mutableSetOf<KeyModifier>()

    /** Estado atual do modificador. */
    fun mode(modifier: KeyModifier): ModifierMode = modes.getValue(modifier)

    /** Se o modificador está pressionado no host neste momento. */
    fun isPressed(modifier: KeyModifier): Boolean = mode(modifier) != ModifierMode.INACTIVE

    /** Um toque no modificador, com o instante monotônico do toque. */
    fun tap(modifier: KeyModifier, nowMs: Long): List<ClientInput> {
        val previous = lastTapMs[modifier]
        lastTapMs[modifier] = nowMs
        val doubleTap = previous != null && nowMs >= previous && nowMs - previous <= doubleTapMs
        servedBy.remove(modifier)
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
    fun longPress(modifier: KeyModifier): List<ClientInput> {
        servedBy.remove(modifier)
        val pressed = isPressed(modifier)
        modes[modifier] = ModifierMode.LOCKED
        return if (pressed) emptyList() else listOf(press(modifier))
    }

    /** Fim de um comando: solta somente os modificadores one-shot (SPEC-005). */
    fun completeCommand(): List<ClientInput> {
        unused.clear()
        return releaseWhere { mode(it) == ModifierMode.ONE_SHOT }
    }

    /**
     * Solta os one-shot sem usar, antes de enviar texto que não é atalho. [hasCtrl] diz se outro teclado mantém o
     * `Ctrl` pressionado.
     */
    fun releaseOneShot(hasCtrl: Boolean = false): List<ClientInput> =
        releaseUnasked(hasCtrl) { mode(it) == ModifierMode.ONE_SHOT }

    /** Solta todos os modificadores pressionados, ao ocultar o teclado. */
    fun releaseAll(hasCtrl: Boolean = false): List<ClientInput> =
        releaseUnasked(hasCtrl) { mode(it) != ModifierMode.INACTIVE }

    /**
     * A key or a button that stays down until the user lets go of it, [user], went down. The modifiers active for one
     * key are for it, and stay until [served].
     */
    fun serve(user: Any) {
        unused.clear()
        for (modifier in KeyModifier.entries) {
            if (mode(modifier) == ModifierMode.ONE_SHOT) servedBy.putIfAbsent(modifier, user)
        }
    }

    /** [user] went up, and the modifiers that were for it go too. */
    fun served(user: Any): List<ClientInput> = releaseWhere { servedBy[it] == user }

    /** Limpa o estado local sem enviar eventos (reconexão ou sessão encerrada). */
    fun clear() {
        KeyModifier.entries.forEach { modes[it] = ModifierMode.INACTIVE }
        lastTapMs.clear()
        servedBy.clear()
        unused.clear()
    }

    /**
     * The user didn't ask for these to go up. Windows opens a menu when an `Alt` or a `Win` that nothing used goes up by
     * itself, but not with `Ctrl` down.
     */
    private fun releaseUnasked(hasCtrl: Boolean, predicate: (KeyModifier) -> Boolean): List<ClientInput> {
        val opensMenu = listOf(KeyModifier.ALT, KeyModifier.WIN).any { it in unused && predicate(it) }
        val needsCtrl = opensMenu && !hasCtrl && !isPressed(KeyModifier.CTRL)
        val released = releaseWhere(predicate)
        if (!needsCtrl) return released
        return listOf(ClientInput.Key(KeyCodes.CTRL, true)) + released + ClientInput.Key(KeyCodes.CTRL, false)
    }

    private fun releaseWhere(predicate: (KeyModifier) -> Boolean): List<ClientInput> {
        val released = RELEASE_ORDER.filter(predicate)
        for (modifier in released) {
            modes[modifier] = ModifierMode.INACTIVE
            lastTapMs.remove(modifier)
            servedBy.remove(modifier)
        }
        return released.map(::release)
    }

    private fun press(modifier: KeyModifier): ClientInput {
        unused += modifier
        return ClientInput.Key(modifier.code, true)
    }

    private fun release(modifier: KeyModifier): ClientInput = ClientInput.Key(modifier.code, false)
}

/** Resultado de uma ação de teclado: eventos a enviar e eventual aviso ao usuário. */
data class KeyOutcome(val events: List<ClientInput>, val warning: Warning? = null) {
    enum class Warning { CTRL_ALT_DEL }
}

/**
 * Traduz texto confirmado pelo IME e teclas especiais em eventos de entrada,
 * conforme docs/specs/SPEC-005-virtual-keyboard.md. [heldElsewhere] tells which modifiers a keyboard connected to the
 * phone holds down: they act together with the ones of the bar.
 */
class KeyboardController(
    private val modifiers: ModifierBar,
    private val ime: ImeCapture = ImeCapture(),
    private val heldElsewhere: (KeyModifier) -> Boolean = { false },
) {
    /** Whether the modifier is down on the computer, held by the bar or by a connected keyboard. */
    fun isDown(modifier: KeyModifier): Boolean = modifiers.isPressed(modifier) || heldElsewhere(modifier)

    /** With `Ctrl` and `Alt` down, a `Del` would ask Windows for what it only accepts from its own keyboard. */
    val refusesDelete: Boolean get() = isDown(KeyModifier.CTRL) && isDown(KeyModifier.ALT)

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
        if (COMMAND_MODIFIERS.any(::isDown)) return commandChanged(ime.update(value, -1, -1))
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
            typed.isNotEmpty() -> releaseOneShot() + commitText(update.committed).events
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
    fun hideKeyboard(): List<ClientInput> = finishTyping() + modifiers.releaseAll(heldElsewhere(KeyModifier.CTRL))

    /** Tecla especial (Esc, Tab, Backspace, Enter, Del, setas, espaço, F1–F12). */
    fun specialKey(code: Int): KeyOutcome {
        if (code == KeyCodes.DELETE && refusesDelete) {
            return KeyOutcome(refuseDelete(), KeyOutcome.Warning.CTRL_ALT_DEL)
        }
        val events = finishTyping() + press(code) + modifiers.completeCommand()
        return KeyOutcome(events)
    }

    /** What goes in place of a `Del` that can't be sent ([refusesDelete]). */
    fun refuseDelete(): List<ClientInput> = typePending() + releaseOneShot()

    private fun releaseOneShot(): List<ClientInput> = modifiers.releaseOneShot(heldElsewhere(KeyModifier.CTRL))

    /** Before a key of a connected keyboard goes down: what is composed on the phone came first. */
    fun beforePosition(position: Int): List<ClientInput> =
        // `Shift` alone doesn't take the cursor anywhere: the phone's keyboard keeps its text to correct.
        if (position in KeyPositions.of(KeyModifier.SHIFT)) typePending() else finishTyping()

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
