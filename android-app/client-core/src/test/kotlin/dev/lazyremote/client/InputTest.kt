package dev.lazyremote.client

import org.junit.jupiter.api.Test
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

class ModifierBarTest {

    @Test
    fun `um toque ativa para a proxima tecla e o comando solta`() {
        val bar = ModifierBar()
        val pressed = bar.tap(KeyModifier.CTRL, 0L)
        assertEquals(listOf(ClientInput.Key(KeyCodes.CTRL, true)), pressed)
        assertEquals(ModifierMode.ONE_SHOT, bar.mode(KeyModifier.CTRL))
        assertTrue(bar.commandPressed())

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

    @Test
    fun `win sozinho solta no segundo toque e abre o menu Iniciar`() {
        val bar = ModifierBar()
        assertEquals(listOf(ClientInput.Key(KeyCodes.WIN, true)), bar.tap(KeyModifier.WIN, 0L))
        assertEquals(ModifierMode.ONE_SHOT, bar.mode(KeyModifier.WIN))

        // O segundo toque rápido solta `Win`; se travasse, a soltura que abre o Menu
        // Iniciar nunca chegaria ao host (SPEC-005, "Win sozinho").
        assertEquals(listOf(ClientInput.Key(KeyCodes.WIN, false)), bar.tap(KeyModifier.WIN, 120L))
        assertEquals(ModifierMode.INACTIVE, bar.mode(KeyModifier.WIN))
        assertTrue(!bar.commandPressed())
    }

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
        assertTrue(!bar.commandPressed())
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

    @Test
    fun `ctrl alt del avisa e solta os one-shot`() {
        val bar = ModifierBar()
        val controller = KeyboardController(bar)
        bar.tap(KeyModifier.CTRL, 0L)
        bar.tap(KeyModifier.ALT, 0L)
        val outcome = controller.specialKey(KeyCodes.DELETE)
        assertEquals(KeyOutcome.Warning.CTRL_ALT_DEL, outcome.warning)
        val codes = outcome.events.map { (it as ClientInput.Key).code }
        assertEquals(listOf(KeyCodes.CTRL, KeyCodes.ALT), codes)
        assertTrue(!bar.commandPressed())
    }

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
    fun `ctrl mais letra vira atalho e consome o one-shot`() {
        val bar = ModifierBar()
        val controller = KeyboardController(bar)
        bar.tap(KeyModifier.CTRL, 0L)
        val outcome = controller.commitText("cv")
        // O `Key(Ctrl, 1)` saiu no toque; o texto consome o one-shot no primeiro atalho.
        assertEquals(
            listOf(
                ClientInput.Key(0x0043, true),
                ClientInput.Key(0x0043, false),
                ClientInput.Key(KeyCodes.CTRL, false),
                ClientInput.TypedText("v"),
            ),
            outcome.events,
        )
    }

    @Test
    fun `caractere fora da tabela solta o one-shot antes do texto`() {
        val bar = ModifierBar()
        val controller = KeyboardController(bar)
        bar.tap(KeyModifier.ALT, 0L)
        val outcome = controller.commitText("á")
        assertEquals(
            listOf(ClientInput.Key(KeyCodes.ALT, false), ClientInput.TypedText("á")),
            outcome.events,
        )
    }

    @Test
    fun `win mais D envia a tecla e solta win depois`() {
        val bar = ModifierBar()
        val controller = KeyboardController(bar)
        bar.tap(KeyModifier.WIN, 0L)

        val outcome = controller.commitText("d")
        // Ordem exigida pela SPEC-005: `Win` continua pressionado durante a tecla e só
        // é solto depois que ela é solta, formando `Win+D` no Windows.
        assertEquals(
            listOf(
                ClientInput.Key(0x0044, true),
                ClientInput.Key(0x0044, false),
                ClientInput.Key(KeyCodes.WIN, false),
            ),
            outcome.events,
        )
        assertEquals(ModifierMode.INACTIVE, bar.mode(KeyModifier.WIN))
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
