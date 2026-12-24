package dev.lazyremote.client

import org.junit.jupiter.api.Test
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class KeyCodesTest {

    @Test
    fun `tabela cobre especiais, letras, digitos e funcoes`() {
        assertEquals(0x0001, KeyCodes.CTRL)
        assertEquals(0x0002, KeyCodes.ALT)
        assertEquals(0x0003, KeyCodes.SHIFT)
        assertEquals(0x0004, KeyCodes.WIN)
        assertEquals(0x0010, KeyCodes.ESC)
        assertEquals(0x0011, KeyCodes.TAB)
        assertEquals(0x0012, KeyCodes.BACKSPACE)
        assertEquals(0x0013, KeyCodes.ENTER)
        assertEquals(0x0014, KeyCodes.DELETE)
        assertEquals(0x0015, KeyCodes.UP)
        assertEquals(0x0018, KeyCodes.RIGHT)
        assertEquals(0x0020, KeyCodes.SPACE)
        assertEquals(0x0070, KeyCodes.functionKey(1))
        assertEquals(0x0074, KeyCodes.functionKey(5))
        assertEquals(0x007B, KeyCodes.functionKey(12))
        assertNull(KeyCodes.functionKey(0))
        assertNull(KeyCodes.functionKey(13))
    }

    /** SPEC-005 AC-6. */
    @Test
    fun `atalho usa maiuscula, digitos e espaco`() {
        assertEquals(0x0043, KeyCodes.forAscii('c'))
        assertEquals(0x0043, KeyCodes.forAscii('C'))
        assertEquals(0x0031, KeyCodes.forAscii('1'))
        assertEquals(0x0020, KeyCodes.forAscii(' '))
        assertNull(KeyCodes.forAscii('á'))
        assertNull(KeyCodes.forAscii('@'))
    }
}

/** SPEC-005 AC-5. */
class ModifierBarTest {

    @Test
    fun `um toque ativa para a proxima tecla e o comando solta`() {
        val bar = ModifierBar()
        val pressed = bar.tap(KeyModifier.CTRL, 0L)
        assertEquals(listOf(ClientInput.Key(KeyCodes.CTRL, true)), pressed)
        assertEquals(ModifierMode.ONE_SHOT, bar.mode(KeyModifier.CTRL))
        assertTrue(bar.isPressed(KeyModifier.CTRL))

        val released = bar.completeCommand()
        assertEquals(listOf(ClientInput.Key(KeyCodes.CTRL, false)), released)
        assertEquals(ModifierMode.INACTIVE, bar.mode(KeyModifier.CTRL))
    }

    @Test
    fun `dois toques rapidos travam sem repetir o pressionamento`() {
        val bar = ModifierBar()
        bar.tap(KeyModifier.ALT, 0L)
        val second = bar.tap(KeyModifier.ALT, 200L)
        assertTrue(second.isEmpty())
        assertEquals(ModifierMode.LOCKED, bar.mode(KeyModifier.ALT))
        assertTrue(bar.completeCommand().isEmpty(), "comando não solta modificador travado")

        val release = bar.tap(KeyModifier.ALT, 5_000L)
        assertEquals(listOf(ClientInput.Key(KeyCodes.ALT, false)), release)
        assertEquals(ModifierMode.INACTIVE, bar.mode(KeyModifier.ALT))
    }

    @Test
    fun `toque fora da janela de duplo toque so solta`() {
        val bar = ModifierBar()
        bar.tap(KeyModifier.SHIFT, 0L)
        val release = bar.tap(KeyModifier.SHIFT, 400L)
        assertEquals(listOf(ClientInput.Key(KeyCodes.SHIFT, false)), release)
        assertEquals(ModifierMode.INACTIVE, bar.mode(KeyModifier.SHIFT))
    }

    /** SPEC-005 AC-11. */
    @Test
    fun `win sozinho solta no segundo toque e abre o menu Iniciar`() {
        val bar = ModifierBar()
        assertEquals(listOf(ClientInput.Key(KeyCodes.WIN, true)), bar.tap(KeyModifier.WIN, 0L))
        assertEquals(ModifierMode.ONE_SHOT, bar.mode(KeyModifier.WIN))

        // O segundo toque rápido solta `Win`; se travasse, a soltura que abre o Menu
        // Iniciar nunca chegaria ao host (SPEC-005, "Win sozinho").
        assertEquals(listOf(ClientInput.Key(KeyCodes.WIN, false)), bar.tap(KeyModifier.WIN, 120L))
        assertEquals(ModifierMode.INACTIVE, bar.mode(KeyModifier.WIN))
    }

    /** SPEC-005 AC-11. */
    @Test
    fun `win ainda trava por toque longo`() {
        val bar = ModifierBar()
        assertEquals(listOf(ClientInput.Key(KeyCodes.WIN, true)), bar.longPress(KeyModifier.WIN))
        assertEquals(ModifierMode.LOCKED, bar.mode(KeyModifier.WIN))

        assertEquals(listOf(ClientInput.Key(KeyCodes.WIN, false)), bar.tap(KeyModifier.WIN, 5_000L))
        assertEquals(ModifierMode.INACTIVE, bar.mode(KeyModifier.WIN))
    }

    @Test
    fun `toque longo trava e uma vez travado nao pressiona de novo`() {
        val bar = ModifierBar()
        assertEquals(listOf(ClientInput.Key(KeyCodes.WIN, true)), bar.longPress(KeyModifier.WIN))
        assertEquals(ModifierMode.LOCKED, bar.mode(KeyModifier.WIN))
        assertTrue(bar.longPress(KeyModifier.WIN).isEmpty())
    }

    /** SPEC-005 AC-7. */
    @Test
    fun `releaseAll solta inclusive modificador travado`() {
        val bar = ModifierBar()
        bar.tap(KeyModifier.CTRL, 0L)
        bar.longPress(KeyModifier.SHIFT)
        val released = bar.releaseAll().map { (it as ClientInput.Key).code }
        assertEquals(setOf(KeyCodes.SHIFT, KeyCodes.CTRL), released.toSet())
        assertEquals(ModifierMode.INACTIVE, bar.mode(KeyModifier.CTRL))
        assertEquals(ModifierMode.INACTIVE, bar.mode(KeyModifier.SHIFT))
    }

    @Test
    fun `shift sozinho nao transforma texto em atalho`() {
        val bar = ModifierBar()
        bar.longPress(KeyModifier.SHIFT)
        assertEquals(
            listOf(ClientInput.TypedText("a")),
            KeyboardController(bar).imeChanged(ImeCapture.SENTINEL + "a", -1, -1),
        )
    }
}

class KeyboardControllerTest {

    @Test
    fun `tecla especial envia pressionar e soltar`() {
        val controller = KeyboardController(ModifierBar())
        val outcome = controller.specialKey(KeyCodes.ENTER)
        assertEquals(
            listOf(ClientInput.Key(KeyCodes.ENTER, true), ClientInput.Key(KeyCodes.ENTER, false)),
            outcome.events,
        )
        assertNull(outcome.warning)
    }

    @Test
    fun `tecla especial solta one-shot depois da tecla`() {
        val bar = ModifierBar()
        val controller = KeyboardController(bar)
        bar.tap(KeyModifier.SHIFT, 0L)
        val outcome = controller.specialKey(KeyCodes.TAB)
        assertEquals(
            listOf(
                ClientInput.Key(KeyCodes.TAB, true),
                ClientInput.Key(KeyCodes.TAB, false),
                ClientInput.Key(KeyCodes.SHIFT, false),
            ),
            outcome.events,
        )
    }

    /** SPEC-005 AC-11. */
    @Test
    fun `ctrl alt del avisa e solta os one-shot`() {
        val bar = ModifierBar()
        val controller = KeyboardController(bar)
        bar.tap(KeyModifier.CTRL, 0L)
        bar.tap(KeyModifier.ALT, 0L)
        val outcome = controller.specialKey(KeyCodes.DELETE)
        assertEquals(KeyOutcome.Warning.CTRL_ALT_DEL, outcome.warning)
        val codes = outcome.events.map { (it as ClientInput.Key).code }
        assertEquals(listOf(KeyCodes.ALT, KeyCodes.CTRL), codes)
        assertTrue(KeyModifier.entries.none(bar::isPressed))
    }

    /** SPEC-005 AC-3. */
    @Test
    fun `enter e tab do texto viram teclas e controle e descartado`() {
        val controller = KeyboardController(ModifierBar())
        val outcome = controller.commitText("Olá\n\t\u0000fim")
        assertEquals(
            listOf(
                ClientInput.TypedText("Olá"),
                ClientInput.Key(KeyCodes.ENTER, true),
                ClientInput.Key(KeyCodes.ENTER, false),
                ClientInput.Key(KeyCodes.TAB, true),
                ClientInput.Key(KeyCodes.TAB, false),
                ClientInput.TypedText("fim"),
            ),
            outcome.events,
        )
    }

    @Test
    fun `backspaces gera um par por caractere`() {
        val controller = KeyboardController(ModifierBar())
        val events = controller.backspaces(2)
        assertEquals(4, events.size)
        assertEquals(KeyCodes.BACKSPACE, (events[0] as ClientInput.Key).code)
        assertTrue((events[0] as ClientInput.Key).pressed)
        assertTrue(!(events[1] as ClientInput.Key).pressed)
        assertTrue(controller.backspaces(0).isEmpty())
    }
}

/** SPEC-005 AC-3. */
class TextChunkingTest {

    @Test
    fun `texto longo e dividido em blocos de no maximo 1024 bytes`() {
        val text = "á".repeat(1_000) // 2 000 bytes UTF-8
        val chunks = chunkUtf8(text)
        assertEquals(text, chunks.joinToString(""))
        assertTrue(chunks.all { it.toByteArray(Charsets.UTF_8).size <= 1024 })
        assertTrue(chunks.size >= 2)
    }

    @Test
    fun `nao parte caractere multibyte nem par substituto`() {
        val emoji = "😀".repeat(300) // 1 200 bytes UTF-8
        val chunks = chunkUtf8(emoji)
        assertEquals(emoji, chunks.joinToString(""))
        assertTrue(chunks.all { it.toByteArray(Charsets.UTF_8).size <= 1024 })
        assertTrue(chunks.none { it.first().isLowSurrogate() || it.last().isHighSurrogate() })
    }

    @Test
    fun `texto vazio nao gera bloco`() {
        assertTrue(chunkUtf8("").isEmpty())
    }
}

class ImeCaptureTest {

    @Test
    fun `texto simples e enviado uma vez`() {
        val capture = ImeCapture()
        val update = capture.update(capture.displayedValue() + "olá", -1, -1)
        assertEquals(0, update.removed)
        assertEquals("olá", update.committed)
        assertTrue(!update.restoreSentinel)
    }

    @Test
    fun `texto em composicao fica no buffer e so e enviado ao confirmar`() {
        val capture = ImeCapture()
        capture.update(capture.displayedValue() + "o", -1, -1)
        // "á" em composição depois do "o": faixa de composição aponta só para o "á".
        val value = capture.displayedValue() + "á"
        val composing = capture.update(value, value.length - 1, value.length)
        assertEquals(0, composing.removed)
        assertEquals("", composing.committed)

        val committed = capture.update(value, -1, -1)
        assertEquals("á", committed.committed)
        assertEquals(0, committed.removed)
    }

    @Test
    fun `apagar envia um backspace por caractere`() {
        val capture = ImeCapture()
        capture.update(capture.displayedValue() + "abc", -1, -1)
        val update = capture.update(capture.displayedValue().dropLast(1), -1, -1)
        assertEquals(1, update.removed)
        assertEquals("", update.committed)
    }

    @Test
    fun `substituicao de palavra apaga e digita o novo texto`() {
        val capture = ImeCapture()
        capture.update(capture.displayedValue() + "olá", -1, -1)
        val update = capture.update(capture.displayedValue().dropLast(1) + "a", -1, -1)
        assertEquals(1, update.removed)
        assertEquals("a", update.committed)
    }

    @Test
    fun `campo sem sentinela pede a restauracao`() {
        val capture = ImeCapture()
        capture.update(capture.displayedValue() + "abc", -1, -1)
        val update = capture.update("x", -1, -1)
        assertTrue(update.restoreSentinel)
        assertEquals(3, update.removed)
        assertEquals("x", update.committed)
        assertEquals(ImeCapture.SENTINEL.toString() + "x", capture.displayedValue())
    }

    @Test
    fun `backspace com campo vazio apaga o sentinela e gera um backspace`() {
        val capture = ImeCapture()
        // O IME remove o sentinela, sem texto confirmado pendente.
        val update = capture.update("", -1, -1)
        assertEquals(1, update.removed)
        assertEquals("", update.committed)
        assertTrue(update.restoreSentinel)
    }

    @Test
    fun `reset volta ao sentinela`() {
        val capture = ImeCapture()
        capture.update(capture.displayedValue() + "abc", -1, -1)
        capture.reset()
        assertEquals(ImeCapture.SENTINEL.toString(), capture.displayedValue())
    }
}

/** A phone's keyboard as the app meets it: it edits, at a cursor of its own, the field that was last shown to it. */
private class PhoneKeyboard(private val keyboard: KeyboardController, private val ime: ImeCapture) {
    private var generation = 0
    private var field = ""
    private var cursor = 0

    init {
        look()
    }

    /** With `composing`, the text stays underlined, waiting for its confirmation. */
    fun type(text: String, composing: Boolean = false): List<ClientInput> = edit(erased = 0, text, composing)

    fun backspace(): List<ClientInput> = edit(erased = 1, "")

    /** Some keyboards, such as HeliBoard, turn a quick second space into a period. */
    fun space(): List<ClientInput> {
        lookIfRewritten()
        val before = field.substring(0, cursor)
        val again = before.endsWith(' ') && before.trimEnd(' ').lastOrNull()?.isLetter() == true
        return if (again) edit(erased = 1, ". ") else edit(erased = 0, " ")
    }

    /** Sliding on the space bar. */
    fun moveCursorBack(letters: Int) {
        lookIfRewritten()
        cursor = (cursor - letters).coerceAtLeast(0)
    }

    private fun edit(erased: Int, text: String, composing: Boolean = false): List<ClientInput> {
        lookIfRewritten()
        val start = (cursor - erased).coerceAtLeast(0)
        field = field.replaceRange(start, cursor, text)
        cursor = start + text.length
        val events = keyboard.imeChanged(field, if (composing) start else -1, if (composing) cursor else -1, generation)
        if (field != ime.displayedValue()) look()
        return events!!
    }

    private fun lookIfRewritten() {
        if (generation != ime.generation) look()
    }

    private fun look() {
        generation = ime.generation
        field = ime.displayedValue()
        cursor = field.length
    }
}

/** The phone's keyboard driven as the app drives it: the field after each change, sentinel included. */
class ImeTypingTest {
    private val modifiers = ModifierBar()
    private val ime = ImeCapture()
    private val keyboard = KeyboardController(modifiers, ime)
    private val sentinel = ImeCapture.SENTINEL.toString()

    /** The field holds `value` after the sentinel, composing from `composingFrom` to the end. */
    private fun field(value: String, composingFrom: Int? = null): List<ClientInput> = keyboard.imeChanged(
        sentinel + value,
        composingFrom?.let { sentinel.length + it } ?: -1,
        composingFrom?.let { sentinel.length + value.length } ?: -1,
    )!!

    private fun key(code: Int) = listOf(ClientInput.Key(code, true), ClientInput.Key(code, false))

    private fun text(value: String) = listOf(ClientInput.TypedText(value))

    private fun down(modifier: KeyModifier) = listOf(ClientInput.Key(modifier.code, true))

    private fun up(modifier: KeyModifier) = listOf(ClientInput.Key(modifier.code, false))

    /** SPEC-005 AC-12. */
    @Test
    fun `a special key goes after the word still being composed`() {
        assertEquals(emptyList(), field("senha", composingFrom = 0))
        assertEquals(text("senha") + key(KeyCodes.ENTER), keyboard.specialKey(KeyCodes.ENTER).events)
        assertEquals(sentinel, ime.displayedValue())
    }

    /** SPEC-005 AC-12. */
    @Test
    fun `a mouse button goes after the word still being composed`() {
        field("senha", composingFrom = 0)
        assertEquals(text("senha"), keyboard.finishTyping())
        assertEquals(sentinel, ime.displayedValue())
    }

    /** SPEC-005 AC-12. */
    @Test
    fun `hiding the keyboard types the word and then releases the modifiers`() {
        keyboard.longPressModifier(KeyModifier.SHIFT)
        field("senha", composingFrom = 0)
        assertEquals(text("senha") + up(KeyModifier.SHIFT), keyboard.hideKeyboard())
        assertEquals(sentinel, ime.displayedValue())
    }

    /** SPEC-005 AC-7: Windows opens a menu when an `Alt` or a `Win` that nothing used goes up by itself. */
    @Test
    fun `an unused Alt or Win goes up with Ctrl down when the user did not ask for it`() {
        for (modifier in listOf(KeyModifier.ALT, KeyModifier.WIN)) {
            val released = down(KeyModifier.CTRL) + up(modifier) + up(KeyModifier.CTRL)
            keyboard.tapModifier(modifier, 0L)
            assertEquals(released, keyboard.hideKeyboard(), modifier.name)
            keyboard.longPressModifier(modifier)
            assertEquals(released, keyboard.hideKeyboard(), modifier.name)
            keyboard.tapModifier(modifier, 0L)
            assertEquals(released + text("casa"), field("casa"), modifier.name)
        }

        // With Ctrl on too, it is the last one to go.
        for (modifier in KeyModifier.entries) keyboard.tapModifier(modifier, 0L)
        val inOrder = listOf(KeyModifier.ALT, KeyModifier.WIN, KeyModifier.SHIFT, KeyModifier.CTRL)
        assertEquals(inOrder.flatMap(::up), keyboard.hideKeyboard())
    }

    /** SPEC-005 AC-7: with the windows of `Alt`+`Tab` on the screen, a `Ctrl` that the user didn't press is one too many. */
    @Test
    fun `an Alt or a Win that was used goes up alone`() {
        for (modifier in listOf(KeyModifier.ALT, KeyModifier.WIN)) {
            keyboard.longPressModifier(modifier)
            keyboard.specialKey(KeyCodes.TAB)
            assertEquals(up(modifier), keyboard.hideKeyboard(), modifier.name)
        }
    }

    /** SPEC-005 AC-12. */
    @Test
    fun `before Ctrl, Alt or Win the word being composed is typed and the field starts over`() {
        for (modifier in listOf(KeyModifier.CTRL, KeyModifier.ALT, KeyModifier.WIN)) {
            field("senha", composingFrom = 0)
            assertEquals(text("senha") + down(modifier), keyboard.tapModifier(modifier, 0L), modifier.name)
            assertEquals(sentinel, ime.displayedValue(), modifier.name)
            modifiers.clear()
            field("senha", composingFrom = 0)
            assertEquals(text("senha") + down(modifier), keyboard.longPressModifier(modifier), modifier.name)
            assertEquals(sentinel, ime.displayedValue(), modifier.name)
            modifiers.clear()
        }
    }

    /** SPEC-005 AC-12: `Shift` makes no shortcut of a text, and the phone's keyboard goes on with the same word. */
    @Test
    fun `before Shift the word being composed is typed and the field stays`() {
        field("senha", composingFrom = 0)
        assertEquals(text("senha") + down(KeyModifier.SHIFT), keyboard.tapModifier(KeyModifier.SHIFT, 0L))
        field("senhas", composingFrom = 0)
        assertEquals(text("s"), keyboard.longPressModifier(KeyModifier.SHIFT))
        assertEquals(sentinel + "senhas", ime.displayedValue())
    }

    /** SPEC-005 AC-12. */
    @Test
    fun `typing what is pending keeps a one-shot Shift for the key that follows`() {
        field("teh ")
        keyboard.tapModifier(KeyModifier.SHIFT, 0L)
        field("the ", composingFrom = 0) // replaced while composing: held
        val erase = key(KeyCodes.BACKSPACE) + key(KeyCodes.BACKSPACE) + key(KeyCodes.BACKSPACE)
        assertEquals(
            erase + text("he ") + key(KeyCodes.TAB) + up(KeyModifier.SHIFT),
            keyboard.specialKey(KeyCodes.TAB).events,
        )
    }

    /** SPEC-005 AC-6. */
    @Test
    fun `an accented letter is no shortcut and releases the modifier first`() {
        keyboard.tapModifier(KeyModifier.CTRL, 0L)
        assertEquals(up(KeyModifier.CTRL) + text("á"), field("á"))
        assertEquals(ModifierMode.INACTIVE, modifiers.mode(KeyModifier.CTRL))
    }

    /** SPEC-005 AC-6. */
    @Test
    fun `with Ctrl, Alt or Win the letter being composed is used at once and only once`() {
        for (modifier in listOf(KeyModifier.CTRL, KeyModifier.ALT, KeyModifier.WIN)) {
            modifiers.clear()
            ime.reset()
            keyboard.tapModifier(modifier, 0L)
            assertEquals(key(0x43) + up(modifier), field("c", composingFrom = 0), modifier.name)
            assertEquals(sentinel, ime.displayedValue(), modifier.name)
            assertEquals(text(" "), field(" "), modifier.name)
        }
    }

    /** SPEC-005 AC-6: the phone's keyboard may erase or type in the middle of what is already on the computer. */
    @Test
    fun `a shortcut is the key the user touched, wherever the cursor of the phone is`() {
        for (modifier in listOf(KeyModifier.CTRL, KeyModifier.ALT, KeyModifier.WIN)) {
            for (word in listOf("show", "casa", "ola mundo", "casa ")) for (back in 0..word.length) {
                for (composing in listOf(false, true)) {
                    fun shortcut(touch: PhoneKeyboard.() -> List<ClientInput>): List<ClientInput> {
                        modifiers.clear()
                        ime.reset()
                        val phone = PhoneKeyboard(keyboard, ime)
                        phone.type(word, composing)
                        phone.moveCursorBack(back)
                        keyboard.tapModifier(modifier, 0L)
                        return phone.touch()
                    }
                    val label = "$modifier, \"$word\", cursor $back before the end, composing $composing"
                    assertEquals(key(KeyCodes.BACKSPACE) + up(modifier), shortcut { backspace() }, label)
                    assertEquals(key(0x43) + up(modifier), shortcut { type("c") }, label)
                    assertEquals(key(0x43) + up(modifier), shortcut { type("c", composing = true) }, label)
                    assertEquals(key(KeyCodes.SPACE) + up(modifier), shortcut { space() }, label)
                }
            }
        }
    }

    /** SPEC-005 AC-6. */
    @Test
    fun `shortcuts in a row with a locked modifier are the keys the user touched`() {
        val phone = PhoneKeyboard(keyboard, ime)
        phone.type("casa ")
        keyboard.longPressModifier(KeyModifier.CTRL)
        assertEquals(key(KeyCodes.SPACE), phone.space())
        assertEquals(key(KeyCodes.SPACE), phone.space())
        assertEquals(key(KeyCodes.BACKSPACE), phone.backspace())
        assertEquals(key(0x43), phone.type("c"))
    }

    /** SPEC-005 AC-6. */
    @Test
    fun `two modifiers are released together, after a shortcut or before a text`() {
        keyboard.tapModifier(KeyModifier.CTRL, 0L)
        keyboard.tapModifier(KeyModifier.SHIFT, 0L)
        val released = up(KeyModifier.SHIFT) + up(KeyModifier.CTRL)
        assertEquals(key(0x53) + released, field("s"))
        keyboard.tapModifier(KeyModifier.CTRL, 5_000L)
        keyboard.tapModifier(KeyModifier.SHIFT, 5_000L)
        assertEquals(released + text("á"), field("á"))
    }

    /** SPEC-005 AC-6: after a word typed by sliding, some keyboards put a space before the next letter. */
    @Test
    fun `the automatic space before the letter of a shortcut is not sent`() {
        for (modifier in listOf(KeyModifier.CTRL, KeyModifier.ALT, KeyModifier.WIN)) {
            modifiers.clear()
            keyboard.tapModifier(modifier, 0L)
            assertEquals(key(0x53) + up(modifier), field(" s", composingFrom = 1), modifier.name)
            assertEquals(sentinel, ime.displayedValue(), modifier.name)
        }
        keyboard.longPressModifier(KeyModifier.CTRL)
        assertEquals(key(0x53), field(" s"))
    }

    /** SPEC-005 AC-6. */
    @Test
    fun `an Enter or a Tab from the phone's keyboard is a shortcut too`() {
        for ((typed, code) in listOf("\n" to KeyCodes.ENTER, "\t" to KeyCodes.TAB)) {
            keyboard.tapModifier(KeyModifier.CTRL, 0L)
            assertEquals(key(code) + up(KeyModifier.CTRL), field(typed))
        }
    }

    /** SPEC-005 AC-6. */
    @Test
    fun `a character that is no shortcut is text, and a locked modifier stays down`() {
        keyboard.tapModifier(KeyModifier.CTRL, 0L)
        assertEquals(up(KeyModifier.CTRL) + text("."), field("."))
        keyboard.longPressModifier(KeyModifier.CTRL)
        assertEquals(text("."), field("."))
        assertEquals(ModifierMode.LOCKED, modifiers.mode(KeyModifier.CTRL))
        assertEquals(sentinel, ime.displayedValue())
    }

    /** SPEC-005 AC-6. */
    @Test
    fun `a whole word is text, not a chain of shortcuts`() {
        keyboard.tapModifier(KeyModifier.CTRL, 0L)
        assertEquals(up(KeyModifier.CTRL) + text("casa"), field("casa", composingFrom = 0))
        assertEquals(sentinel, ime.displayedValue())
        keyboard.longPressModifier(KeyModifier.CTRL)
        // The space that the phone's keyboard puts before the word belongs to the text.
        assertEquals(text(" mesa"), field(" mesa", composingFrom = 1))
    }

    /** SPEC-005 AC-6. */
    @Test
    fun `Shift alone leaves the letter composing`() {
        keyboard.tapModifier(KeyModifier.SHIFT, 0L)
        assertEquals(emptyList(), field("A", composingFrom = 0))
    }

    /** SPEC-005 AC-12. */
    @Test
    fun `after a special key a correction cannot reach the text typed before it`() {
        field("teh ")
        keyboard.specialKey(KeyCodes.LEFT)
        assertEquals(sentinel, ime.displayedValue())
        assertEquals(text("x"), field("x"))
    }

    /** SPEC-005 AC-12. */
    @Test
    fun `an Enter or a Tab from the phone's keyboard starts the field over`() {
        assertEquals(text("ls") + key(KeyCodes.ENTER), field("ls\n"))
        assertEquals(sentinel, ime.displayedValue())
        assertEquals(key(KeyCodes.TAB), field("\t"))
        assertEquals(sentinel, ime.displayedValue())
    }

    /** SPEC-005 AC-5. */
    @Test
    fun `a deletion releases a one-shot Shift and keeps the field`() {
        field("abc")
        keyboard.tapModifier(KeyModifier.SHIFT, 0L)
        assertEquals(key(KeyCodes.BACKSPACE) + up(KeyModifier.SHIFT), field("ab"))
        assertEquals(sentinel + "ab", ime.displayedValue())
    }

    /** SPEC-005 AC-12. */
    @Test
    fun `a field with nothing typed is left alone`() {
        val generation = ime.generation
        assertEquals(emptyList(), keyboard.finishTyping())
        keyboard.specialKey(KeyCodes.ENTER)
        assertEquals(generation, ime.generation)
    }

    /** SPEC-005 AC-12. */
    @Test
    fun `a change made to the field from before it started over is ignored`() {
        val before = ime.generation
        field("senha", composingFrom = 0)
        keyboard.specialKey(KeyCodes.ENTER)
        assertNull(keyboard.imeChanged(sentinel + "senha", -1, -1, before))
        assertEquals(sentinel, ime.displayedValue())
        assertEquals(text("a"), keyboard.imeChanged(sentinel + "a", -1, -1, ime.generation))
        keyboard.tapModifier(KeyModifier.CTRL, 0L)
        assertNull(keyboard.imeChanged(sentinel + "as", -1, -1, before))
        assertEquals(ModifierMode.ONE_SHOT, modifiers.mode(KeyModifier.CTRL))
    }

    /** SPEC-005 AC-13. */
    @Test
    fun `two Backspaces on the empty field count even before it is redrawn`() {
        val shown = ime.generation
        val events = keyboard.imeChanged("", -1, -1, shown)!! + keyboard.imeChanged("", -1, -1, shown).orEmpty()
        assertEquals(key(KeyCodes.BACKSPACE) + key(KeyCodes.BACKSPACE), events)
        assertEquals(sentinel, ime.displayedValue())
    }

    /** SPEC-005 AC-13. */
    @Test
    fun `a composition that takes in the sentinel is still a composition`() {
        field("arquivo")
        assertEquals(emptyList(), keyboard.imeChanged(sentinel + "arquivo", 0, sentinel.length + 7))
        assertEquals(sentinel + "arquivo", ime.displayedValue())
    }

    /** SPEC-005 AC-13. */
    @Test
    fun `one Backspace stays one when the keyboard underlines the word again`() {
        field("arquivo ")
        val events = field("arquivo") + field("arquivo", composingFrom = 0)
        assertEquals(key(KeyCodes.BACKSPACE), events)
    }

    /** SPEC-005 AC-13. */
    @Test
    fun `deleting inside a composition reaches the computer at once`() {
        field("arquivo")
        assertEquals(key(KeyCodes.BACKSPACE), field("arquiv", composingFrom = 0))
    }

    /** SPEC-005 AC-13. */
    @Test
    fun `letters added to a sent word wait for the confirmation`() {
        field("arquivo")
        assertEquals(emptyList(), field("arquivos", composingFrom = 0))
        assertEquals(text("s"), field("arquivos"))
    }

    /** SPEC-005 AC-13. */
    @Test
    fun `a sent word replaced while composing waits for the confirmation`() {
        field("teh")
        assertEquals(emptyList(), field("the", composingFrom = 0))
        assertEquals(key(KeyCodes.BACKSPACE) + key(KeyCodes.BACKSPACE) + text("he"), field("the"))
    }

    /** SPEC-005 AC-13. */
    @Test
    fun `confirmed text before the composition is typed without the composing part`() {
        assertEquals(text("ola "), field("ola mundo", composingFrom = 4))
        // The keyboard corrects the first word while the second one is still composing.
        val erase = key(KeyCodes.BACKSPACE) + key(KeyCodes.BACKSPACE)
        assertEquals(erase + text("á "), field("olá mundo", composingFrom = 4))
        assertEquals(text("mundo"), field("olá mundo"))
    }

    /** SPEC-005 AC-13. */
    @Test
    fun `a field that lost its sentinel is typed whole, composition included`() {
        assertEquals(text("x"), keyboard.imeChanged("x", 0, 1))
        assertEquals(sentinel + "x", ime.displayedValue())
    }

    /** SPEC-005 AC-13: sliding on the space bar of the phone's keyboard takes the cursor to the very start. */
    @Test
    fun `text typed before the sentinel goes without it`() {
        assertEquals(text("l"), keyboard.imeChanged("l$sentinel", -1, -1))
        assertEquals(sentinel + "l", ime.displayedValue())
        assertEquals(text("s"), field("ls"))
    }

    /** SPEC-005 AC-13. */
    @Test
    fun `text typed before the sentinel and what was already there ends up right`() {
        field("casa")
        val erase = List(4) { key(KeyCodes.BACKSPACE) }.flatten()
        assertEquals(erase + text("xcasa"), keyboard.imeChanged("x${sentinel}casa", -1, -1))
        assertEquals(sentinel + "xcasa", ime.displayedValue())
    }

    /** SPEC-005 AC-13: the computer's cursor is at the end of the word, so nothing there is to be erased. */
    @Test
    fun `erasing only the sentinel leaves the word alone`() {
        field("casa")
        assertEquals(emptyList(), keyboard.imeChanged("casa", -1, -1))
        assertEquals(sentinel + "casa", ime.displayedValue())
    }

    /** SPEC-005 AC-13. */
    @Test
    fun `a word erased before it was typed erases nothing else`() {
        field("casa", composingFrom = 0)
        assertEquals(emptyList(), keyboard.imeChanged("", -1, -1))
        assertEquals(sentinel, ime.displayedValue())
    }

    /** SPEC-005 AC-13. */
    @Test
    fun `an emoji replaced by one that shares its first half is erased whole`() {
        field("😀")
        assertEquals(key(KeyCodes.BACKSPACE) + text("😁"), field("😁"))
    }

    /** SPEC-005 AC-13. */
    @Test
    fun `whatever the phone's keyboard does, the computer ends with what was typed`() {
        val pieces = listOf("a", "b", " ", "á", "ab ", "😀", "😁")
        repeat(3_000) { seed ->
            val random = Random(seed)
            val capture = ImeCapture()
            val controller = KeyboardController(ModifierBar(), capture)
            val computer = StringBuilder()
            var before = "" // what the computer already held when the field last started over
            var typed = "" // the field, without the sentinel

            fun apply(events: List<ClientInput>) = events.forEach {
                if (it is ClientInput.TypedText) {
                    computer.append(it.text)
                } else if (it == ClientInput.Key(KeyCodes.BACKSPACE, true) && computer.isNotEmpty()) {
                    computer.setLength(computer.offsetByCodePoints(computer.length, -1))
                }
            }

            /** A random position that doesn't split a character. */
            fun position(value: String) =
                value.offsetByCodePoints(0, random.nextInt(value.codePointCount(0, value.length) + 1))

            repeat(25) { step ->
                val label = "seed $seed, step $step"
                if (random.nextInt(8) == 0) { // Shift on the bar: what is composed is typed before it
                    apply(controller.tapModifier(KeyModifier.SHIFT, step * 1_000L))
                } else if (random.nextInt(10) == 0) { // a special key, which types no text
                    apply(controller.specialKey(KeyCodes.LEFT).events)
                    assertEquals(before + typed, computer.toString(), label)
                    before += typed
                    typed = ""
                } else if (typed.isEmpty() && random.nextInt(8) == 0) { // Backspace on the empty field
                    apply(controller.imeChanged("", -1, -1)!!)
                    if (before.isNotEmpty()) before = before.substring(0, before.offsetByCodePoints(before.length, -1))
                    assertEquals(before, computer.toString(), label)
                } else {
                    val cut = position(typed)
                    val previous = typed
                    typed = when (random.nextInt(5)) {
                        0, 1 -> typed + pieces.random(random)
                        2 -> typed.substring(0, cut)
                        3 -> typed.substring(0, cut) + pieces.random(random) + typed.substring(cut)
                        else -> typed
                    }
                    val start = position(typed)
                    val end = if (random.nextBoolean()) typed.length else position(typed)
                    val composing = start < end && random.nextInt(3) > 0
                    // The phone's cursor can be anywhere, so the sentinel may be erased or have text before it.
                    val shown = when (random.nextInt(8)) {
                        0 -> if (previous.isEmpty() && typed.isEmpty()) sentinel else typed
                        1 -> position(typed).let { typed.substring(0, it) + sentinel + typed.substring(it) }
                        else -> sentinel + typed
                    }
                    apply(
                        controller.imeChanged(
                            shown,
                            if (composing) sentinel.length + start else -1,
                            if (composing) (sentinel.length + end).coerceAtMost(shown.length) else -1,
                        )!!,
                    )
                    val rewritten = !shown.startsWith(sentinel) // and then nothing can be left for later
                    if (!composing || rewritten) assertEquals(before + typed, computer.toString(), label)
                }
            }
            apply(controller.finishTyping())
            assertEquals(before + typed, computer.toString(), "seed $seed, end")
        }
    }
}
