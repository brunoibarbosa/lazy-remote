package dev.lazyremote.client

import dev.lazyremote.protocol.MouseButton
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

/** SPEC-007, "Nada fica apertado", for everything that can hold something down on the computer. */
class SessionInputTest {
    private val bench = InputBench()
    private val input = bench.input

    private fun key(scanCode: Int, pressed: Boolean) = input.onKey(HardwareKey(device = 1, scanCode, pressed))

    private class Hold(val press: () -> Unit, val letGo: () -> Unit)

    /** What the bar of special keys holds by itself, without a finger on it. */
    private val onBar = listOf(
        Hold({ input.tapModifier(KeyModifier.CTRL, 0) }, {}),
        Hold({ input.longPressModifier(KeyModifier.WIN) }, {}),
    )

    private val byHand = listOf(
        Hold({ key(LEFT_SHIFT, true) }, { key(LEFT_SHIFT, false) }),
        Hold({ key(LETTER_A, true) }, { key(LETTER_A, false) }),
        Hold({ bench.press(MouseButton.RIGHT, 200f, 200f) }, { bench.release(MouseButton.RIGHT, 200f, 200f) }),
        Hold({ input.touch.clickDown(MouseButton.LEFT) }, { input.touch.clickUp(MouseButton.LEFT) }),
    )

    /** SPEC-007 AC-10. */
    @Test
    fun `whatever is down goes up at once, and letting go of it later does nothing`() {
        for (hold in onBar + byHand) {
            hold.press()
            bench.take()
            input.releaseAll()
            assertEquals(listOf<ClientInput>(ClientInput.ReleaseAll), bench.take())
            assertTrue(input.modifierModes.values.all { it == ModifierMode.INACTIVE })
            hold.letGo()
            assertEquals(emptyList(), bench.take().filter { it !is ClientInput.MoveTo })
        }
    }

    /** SPEC-007 AC-10. */
    @Test
    fun `with nothing down there is nothing to say`() {
        input.releaseAll()
        for (hold in byHand) {
            hold.press()
            hold.letGo()
        }
        bench.take()
        input.releaseAll()
        assertEquals(emptyList(), bench.take())
    }

    /** SPEC-004 AC-9. */
    @Test
    fun `a finger that drags lets go of its button`() {
        input.touch.begin(TouchZone.PAD, 0, Finger(1, 50f, 50f))
        input.touch.hold(TouchZone.PAD, 350)
        assertTrue(input.isDragging)
        assertEquals(listOf<ClientInput>(down(MouseButton.LEFT)), bench.take())
        input.releaseAll()
        assertFalse(input.isDragging)
        assertEquals(listOf<ClientInput>(up(MouseButton.LEFT)), bench.take())
    }

    /** SPEC-007 AC-11: the host lets go by itself, and what is still held isn't pressed again by itself. */
    @Test
    fun `a drop forgets everything without a word`() {
        for (hold in onBar + byHand) {
            hold.press()
            bench.take()
            bench.target = InputTarget.NOBODY
            input.disconnected()
            assertTrue(input.modifierModes.values.all { it == ModifierMode.INACTIVE })
            bench.target = InputTarget.COMPUTER
            hold.letGo()
            assertEquals(emptyList(), bench.take().filter { it !is ClientInput.MoveTo })
        }
    }

    /** SPEC-005 AC-12. */
    @Test
    fun `a shortcut goes after the word still being composed`() {
        input.newImeField()
        val field = input.imeText
        assertTrue(input.imeChanged(field + "oi", field.length, field.length + 2, input.imeGeneration))
        assertEquals(emptyList(), bench.take())
        input.shortcut(Shortcut.COPY)
        assertEquals(listOf(ClientInput.TypedText("oi")) + Shortcut.COPY.inputs, bench.take())
    }

    /** SPEC-009 AC-18, and SPEC-007 AC-15. */
    @Test
    fun `the phone's keyboard and the special keys only work for the computer`() {
        for (target in listOf(InputTarget.APP, InputTarget.NOBODY)) {
            bench.target = target
            val field = input.imeText
            assertFalse(input.imeChanged(field + "a", -1, -1, input.imeGeneration))
            input.specialKey(KeyCodes.TAB)
            input.tapModifier(KeyModifier.CTRL, 0)
            input.longPressModifier(KeyModifier.ALT)
            input.shortcut(Shortcut.PASTE)
        }
        assertEquals(emptyList(), bench.take())
        assertTrue(input.modifierModes.values.all { it == ModifierMode.INACTIVE })
    }

    private companion object {
        const val LEFT_SHIFT = 42
        const val LETTER_A = 30
    }
}
