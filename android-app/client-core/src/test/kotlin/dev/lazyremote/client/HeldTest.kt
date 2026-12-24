package dev.lazyremote.client

import dev.lazyremote.protocol.MouseButton
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class HeldTest {
    private val held = Held<MouseButton>()
    private val mouse = Holder.Device(7)

    @Test
    fun `the button goes up only when the last one lets go - SPEC-007 AC-14`() {
        assertTrue(held.press(MouseButton.LEFT, Holder.Gesture))
        assertFalse(held.press(MouseButton.LEFT, mouse))
        assertFalse(held.press(MouseButton.LEFT, Holder.ClickButton))

        assertFalse(held.release(MouseButton.LEFT, mouse))
        assertFalse(held.release(MouseButton.LEFT, Holder.Gesture))
        assertTrue(held.release(MouseButton.LEFT, Holder.ClickButton))
        assertTrue(held.isEmpty)
    }

    @Test
    fun `who never pressed cannot let go`() {
        held.press(MouseButton.LEFT, mouse)

        assertFalse(held.release(MouseButton.LEFT, Holder.Gesture))
        assertFalse(held.release(MouseButton.RIGHT, mouse))
        assertTrue(MouseButton.LEFT in held)
    }

    @Test
    fun `a device that leaves lets go only of what was its own - SPEC-007 AC-10`() {
        held.press(MouseButton.RIGHT, mouse)
        held.press(MouseButton.LEFT, mouse)
        held.press(MouseButton.LEFT, Holder.Device(8))

        assertEquals(listOf(MouseButton.RIGHT), held.release(mouse))
        assertEquals(setOf(MouseButton.LEFT), held.items)
        assertFalse(held.isHeldBy(mouse))
    }
}
