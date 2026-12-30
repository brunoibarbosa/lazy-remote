package dev.lazyremote.client

import dev.lazyremote.client.ClientInput.Key
import dev.lazyremote.client.ClientInput.Position
import dev.lazyremote.client.ClientInput.TypedText
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The numbers that Android gives to the keys used here. */
private object Scan {
    const val ESC = 1
    const val TAB = 15
    const val ENTER = 28
    const val LEFT_CTRL = 29
    const val A = 30
    const val S = 31
    const val LEFT_SHIFT = 42
    const val RIGHT_SHIFT = 54
    const val LEFT_ALT = 56
    const val KEYPAD_ENTER = 96
    const val RIGHT_CTRL = 97
    const val ALT_GR = 100
    const val RIGHT = 106
    const val DELETE = 111
    const val VOLUME_UP = 115
    const val LEFT_WIN = 125
    const val PLAY = 164
}

class PhysicalKeyboardTest {
    private val port = FakePort()
    private val modifiers = ModifierBar()
    private val ime = ImeCapture()
    private val held = Held<Int>()
    private val keyboard = KeyboardController(modifiers, ime) { modifier ->
        KeyPositions.of(modifier).any { it in held }
    }
    private var target = InputTarget.COMPUTER
    private var shortcuts = 0
    private var refused = 0
    private val physical: PhysicalKeyboard = PhysicalKeyboard(
        port,
        keyboard,
        modifiers,
        held,
        target = { target },
        onImmersiveShortcut = {
            shortcuts += 1
            forget()
        },
        onCtrlAltDel = { refused += 1 },
    )

    private fun forget() = physical.forget()

    private fun press(scan: Int, device: Int = 1): Boolean = physical.onKey(HardwareKey(device, scan, pressed = true))

    private fun repeat(scan: Int, device: Int = 1): Boolean =
        physical.onKey(HardwareKey(device, scan, pressed = true, repeated = true))

    private fun release(scan: Int, device: Int = 1, cancelled: Boolean = false): Boolean =
        physical.onKey(HardwareKey(device, scan, pressed = false, cancelled = cancelled))

    private fun type(scan: Int) {
        press(scan)
        release(scan)
    }

    private fun down(scan: Int) = Position(KeyPositions.of(scan)!!, true)

    private fun up(scan: Int) = Position(KeyPositions.of(scan)!!, false)

    @Test
    fun `each press and each release is one event - SPEC-007 AC-3`() {
        type(Scan.A)

        assertEquals(listOf(down(Scan.A), up(Scan.A)), port.take())
    }

    @Test
    fun `a held key repeats only after the computer confirms the previous press - SPEC-007 AC-3`() {
        press(Scan.RIGHT)
        repeat(Scan.RIGHT)
        repeat(Scan.RIGHT)
        assertEquals(listOf(down(Scan.RIGHT)), port.take())

        port.confirmAll()
        repeat(Scan.RIGHT)
        repeat(Scan.RIGHT)
        assertEquals(listOf(down(Scan.RIGHT)), port.take())

        port.confirmAll()
        release(Scan.RIGHT)
        assertEquals(listOf(up(Scan.RIGHT)), port.take())
    }

    @Test
    fun `modifiers don't repeat - SPEC-007 AC-3`() {
        for (scan in listOf(Scan.LEFT_CTRL, Scan.RIGHT_SHIFT, Scan.LEFT_ALT, Scan.ALT_GR, Scan.LEFT_WIN)) {
            press(scan)
            port.confirmAll()
            repeat(scan)
            release(scan)
            assertEquals(listOf(down(scan), up(scan)), port.take())
        }
    }

    @Test
    fun `a press whose release was lost counts as a repetition`() {
        press(Scan.A)
        press(Scan.A)
        assertEquals(listOf(down(Scan.A)), port.take())

        release(Scan.A)
        assertEquals(listOf(up(Scan.A)), port.take())
    }

    @Test
    fun `Android never acts on a key of the table, and keeps the others - SPEC-007 AC-4`() {
        assertTrue(press(Scan.ESC))
        assertTrue(repeat(Scan.ESC))
        assertTrue(release(Scan.ESC))
        port.take()

        for (scan in listOf(Scan.VOLUME_UP, Scan.PLAY, 0)) {
            assertFalse(press(scan))
            assertFalse(release(scan))
        }
        assertEquals(emptyList<ClientInput>(), port.take())
    }

    @Test
    fun `without a connection the keys do nothing at all - SPEC-007 AC-10 AC-15`() {
        target = InputTarget.NOBODY
        assertTrue(press(Scan.ENTER))
        target = InputTarget.COMPUTER
        assertTrue(repeat(Scan.ENTER))
        assertTrue(release(Scan.ENTER))
        assertEquals(emptyList<ClientInput>(), port.take())

        type(Scan.ENTER)
        assertEquals(listOf(down(Scan.ENTER), up(Scan.ENTER)), port.take())
    }

    @Test
    fun `with a dialog open the keys are for it, from the press to the release - SPEC-007 AC-10 AC-15`() {
        target = InputTarget.APP
        assertFalse(press(Scan.ENTER))
        target = InputTarget.COMPUTER
        assertFalse(repeat(Scan.ENTER))
        assertFalse(release(Scan.ENTER))
        assertEquals(emptyList<ClientInput>(), port.take())
    }

    @Test
    fun `a key held when a dialog opens isn't for the dialog - SPEC-007 AC-10`() {
        press(Scan.ENTER)
        forget()
        target = InputTarget.APP
        port.take()

        assertTrue(repeat(Scan.ENTER))
        assertTrue(release(Scan.ENTER))
        assertEquals(emptyList<ClientInput>(), port.take())
    }

    @Test
    fun `what was held before a drop is ignored until pressed again - SPEC-007 AC-10 AC-11`() {
        press(Scan.LEFT_CTRL)
        press(Scan.A)
        forget()
        port.take()
        port.confirmAll()

        repeat(Scan.A)
        release(Scan.A)
        release(Scan.LEFT_CTRL)
        assertEquals(emptyList<ClientInput>(), port.take())

        type(Scan.A)
        assertEquals(listOf(down(Scan.A), up(Scan.A)), port.take())
    }

    @Test
    fun `a device that leaves lets go only of its own keys - SPEC-007 AC-10`() {
        press(Scan.RIGHT, device = 1)
        press(Scan.A, device = 1)
        press(Scan.A, device = 2)
        port.take()

        physical.removed(1)
        assertEquals(listOf(up(Scan.RIGHT)), port.take())

        release(Scan.A, device = 2)
        assertEquals(listOf(up(Scan.A)), port.take())
    }

    @Test
    fun `the same key on two keyboards goes up with the last one - SPEC-007 AC-14`() {
        press(Scan.LEFT_SHIFT, device = 1)
        press(Scan.LEFT_SHIFT, device = 2)
        release(Scan.LEFT_SHIFT, device = 1)
        assertEquals(listOf(down(Scan.LEFT_SHIFT)), port.take())

        release(Scan.LEFT_SHIFT, device = 2)
        assertEquals(listOf(up(Scan.LEFT_SHIFT)), port.take())
    }

    @Test
    fun `the shortcut changes the mode once and none of its keys goes on - SPEC-007 AC-12`() {
        for (enter in listOf(Scan.ENTER, Scan.KEYPAD_ENTER)) {
            shortcuts = 0
            press(Scan.RIGHT_CTRL)
            press(Scan.LEFT_ALT)
            press(Scan.RIGHT_SHIFT)
            port.take()

            assertTrue(press(enter))
            assertTrue(repeat(enter))
            assertEquals(1, shortcuts)

            press(enter)
            assertEquals(1, shortcuts)
            assertEquals(listOf(down(enter)), port.take())

            listOf(enter, Scan.RIGHT_CTRL, Scan.LEFT_ALT, Scan.RIGHT_SHIFT).forEach(::release)
            assertEquals(listOf(up(enter)), port.take())
        }
    }

    @Test
    fun `other combinations with Enter are sent as they are - SPEC-007 AC-12`() {
        val combinations = listOf(
            listOf(Scan.LEFT_CTRL, Scan.LEFT_ALT),
            listOf(Scan.LEFT_CTRL, Scan.ALT_GR, Scan.LEFT_SHIFT),
            listOf(Scan.LEFT_CTRL, Scan.LEFT_SHIFT),
        )
        for (combination in combinations) {
            combination.forEach(::press)
            type(Scan.ENTER)
            combination.forEach(::release)

            assertEquals(
                combination.map(::down) + down(Scan.ENTER) + up(Scan.ENTER) + combination.map(::up),
                port.take(),
            )
        }
        assertEquals(0, shortcuts)
    }

    @Test
    fun `outside an active session the shortcut does nothing - SPEC-007 AC-12`() {
        target = InputTarget.NOBODY
        listOf(Scan.LEFT_CTRL, Scan.LEFT_ALT, Scan.LEFT_SHIFT, Scan.ENTER).forEach(::press)

        assertEquals(0, shortcuts)
        assertEquals(emptyList<ClientInput>(), port.take())
    }

    @Test
    fun `Ctrl Alt Del never leaves, whoever holds each key - SPEC-007 AC-13`() {
        press(Scan.LEFT_CTRL)
        press(Scan.ALT_GR)
        port.take()
        type(Scan.DELETE)
        assertEquals(emptyList<ClientInput>(), port.take())
        assertEquals(1, refused)

        // Del on the bar with both on the physical keyboard.
        assertEquals(KeyOutcome.Warning.CTRL_ALT_DEL, keyboard.specialKey(KeyCodes.DELETE).warning)

        // One on each side.
        release(Scan.ALT_GR)
        keyboard.tapModifier(KeyModifier.ALT, 0L)
        port.take()
        type(Scan.DELETE)
        assertEquals(listOf(Key(KeyCodes.ALT, false)), port.take())
        assertEquals(2, refused)

        // Without Alt it is a key like any other.
        type(Scan.DELETE)
        assertEquals(listOf(down(Scan.DELETE), up(Scan.DELETE)), port.take())
        assertEquals(2, refused)
    }

    @Test
    fun `a Del already held stops repeating when Ctrl and Alt go down - SPEC-007 AC-13`() {
        press(Scan.DELETE)
        press(Scan.LEFT_CTRL)
        press(Scan.LEFT_ALT)
        port.confirmAll()
        port.take()

        repeat(Scan.DELETE)
        assertEquals(emptyList<ClientInput>(), port.take())
    }

    @Test
    fun `a Del whose release was lost goes up when the next one is refused - SPEC-007 AC-13`() {
        press(Scan.DELETE)
        press(Scan.LEFT_CTRL)
        press(Scan.LEFT_ALT)
        port.take()

        press(Scan.DELETE)
        assertEquals(listOf(up(Scan.DELETE)), port.take())
        assertEquals(1, refused)
        release(Scan.DELETE)
        assertEquals(emptyList<ClientInput>(), port.take())
    }

    @Test
    fun `with a physical Ctrl the bar lets go of Alt and Win as they are - SPEC-005 AC-7`() {
        press(Scan.RIGHT_CTRL)
        keyboard.tapModifier(KeyModifier.WIN, 0L)
        assertEquals(listOf(Key(KeyCodes.WIN, false)), keyboard.hideKeyboard())
    }

    @Test
    fun `an Alt that a physical key used goes up alone - SPEC-005 AC-7`() {
        keyboard.longPressModifier(KeyModifier.ALT)
        type(Scan.TAB)
        assertEquals(listOf(down(Scan.TAB), up(Scan.TAB)), port.take())
        assertEquals(listOf(Key(KeyCodes.ALT, false)), keyboard.hideKeyboard())
    }

    @Test
    fun `with a physical Ctrl or Alt the phone's keyboard makes shortcuts - SPEC-007 AC-13`() {
        press(Scan.LEFT_CTRL)
        assertEquals(
            listOf(Key('C'.code, true), Key('C'.code, false)),
            keyboard.imeChanged(ImeCapture.SENTINEL + "c", 1, 2),
        )
        release(Scan.LEFT_CTRL)

        assertEquals(listOf(TypedText("c")), keyboard.imeChanged(ImeCapture.SENTINEL + "c", -1, -1))
    }

    @Test
    fun `a modifier of the bar serves the next key and goes after it - SPEC-007 AC-14`() {
        keyboard.tapModifier(KeyModifier.CTRL, 0L)
        press(Scan.A)
        assertEquals(ModifierMode.ONE_SHOT, modifiers.mode(KeyModifier.CTRL))
        release(Scan.A)
        assertEquals(listOf(down(Scan.A), up(Scan.A), Key(KeyCodes.CTRL, false)), port.take())

        type(Scan.A)
        assertEquals(listOf(down(Scan.A), up(Scan.A)), port.take())
    }

    @Test
    fun `a physical modifier isn't the next key - SPEC-007 AC-14`() {
        keyboard.tapModifier(KeyModifier.WIN, 0L)
        press(Scan.LEFT_SHIFT)
        press(Scan.S)
        release(Scan.S)
        release(Scan.LEFT_SHIFT)

        assertEquals(
            listOf(
                down(Scan.LEFT_SHIFT),
                down(Scan.S),
                up(Scan.S),
                Key(KeyCodes.WIN, false),
                up(Scan.LEFT_SHIFT),
            ),
            port.take(),
        )
    }

    @Test
    fun `a locked modifier stays, and one turned on later waits for the next key - SPEC-007 AC-14`() {
        keyboard.longPressModifier(KeyModifier.CTRL)
        press(Scan.A)
        keyboard.tapModifier(KeyModifier.SHIFT, 0L)
        release(Scan.A)

        assertEquals(ModifierMode.LOCKED, modifiers.mode(KeyModifier.CTRL))
        assertEquals(ModifierMode.ONE_SHOT, modifiers.mode(KeyModifier.SHIFT))
        type(Scan.S)
        assertEquals(ModifierMode.INACTIVE, modifiers.mode(KeyModifier.SHIFT))
    }

    @Test
    fun `a modifier turned off and on while a key is held is for the next one - SPEC-007 AC-14`() {
        keyboard.tapModifier(KeyModifier.CTRL, 0L)
        press(Scan.A)
        keyboard.tapModifier(KeyModifier.CTRL, 1_000L)
        keyboard.tapModifier(KeyModifier.CTRL, 2_000L)
        release(Scan.A)

        assertEquals(ModifierMode.ONE_SHOT, modifiers.mode(KeyModifier.CTRL))
    }

    @Test
    fun `what is being composed goes before the key - SPEC-007 AC-21`() {
        keyboard.imeChanged(ImeCapture.SENTINEL + "ola", 1, 4)
        type(Scan.TAB)
        assertEquals(listOf(TypedText("ola"), down(Scan.TAB), up(Scan.TAB)), port.take())

        // Shift isn't the end of the text: only what waited goes.
        keyboard.imeChanged(ImeCapture.SENTINEL + "oi", 1, 3)
        press(Scan.LEFT_SHIFT)
        assertEquals(listOf(TypedText("oi"), down(Scan.LEFT_SHIFT)), port.take())
        assertEquals(ImeCapture.SENTINEL + "oi", ime.displayedValue())
    }

    @Test
    fun `an Alt or a Win that Android takes goes up with Ctrl down - SPEC-007 AC-23`() {
        for (scan in listOf(Scan.LEFT_ALT, Scan.ALT_GR, Scan.LEFT_WIN)) {
            press(scan)
            release(scan, cancelled = true)
            assertEquals(listOf(down(scan), down(Scan.LEFT_CTRL), up(scan), up(Scan.LEFT_CTRL)), port.take())
        }

        press(Scan.RIGHT_CTRL)
        press(Scan.LEFT_ALT)
        port.take()
        release(Scan.LEFT_ALT, cancelled = true)
        assertEquals(listOf(up(Scan.LEFT_ALT)), port.take())
    }

    @Test
    fun `other keys that Android takes just go up - SPEC-007 AC-23`() {
        press(Scan.A)
        release(Scan.A, cancelled = true)

        assertEquals(listOf(down(Scan.A), up(Scan.A)), port.take())
    }

    @Test
    fun `the release of a key whose press never arrived isn't sent - SPEC-007 AC-23`() {
        assertTrue(release(Scan.TAB))
        assertTrue(repeat(Scan.A))
        assertTrue(release(Scan.A))

        assertEquals(emptyList<ClientInput>(), port.take())
    }
}
