package dev.lazyremote.client

import dev.lazyremote.client.Orientation.LANDSCAPE
import dev.lazyremote.client.Orientation.PORTRAIT
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.NullAndEmptySource
import org.junit.jupiter.params.provider.ValueSource

/** SPEC-009, "Modos de tela". */
class ScreenTurnTest {
    private val turn = ScreenTurn()

    /** SPEC-009 AC-1. */
    @Test
    fun `with auto-rotate on the choice ends when the phone gets there`() {
        turn.autoRotate(true)
        turn.phoneHeld(PORTRAIT)
        turn.choose(LANDSCAPE)
        assertEquals(LANDSCAPE, turn.choice)
        turn.phoneHeld(null)
        turn.phoneHeld(PORTRAIT)
        assertEquals(LANDSCAPE, turn.choice)
        turn.phoneHeld(LANDSCAPE)
        assertNull(turn.choice)
        turn.phoneHeld(PORTRAIT)
        assertNull(turn.choice)
    }

    /** SPEC-009 AC-1 and Cenário 4. */
    @Test
    fun `with auto-rotate off the choice stays until the other button`() {
        turn.phoneHeld(PORTRAIT)
        turn.choose(LANDSCAPE)
        turn.phoneHeld(LANDSCAPE)
        turn.phoneHeld(PORTRAIT)
        assertEquals(LANDSCAPE, turn.choice)
        turn.choose(PORTRAIT)
        assertEquals(PORTRAIT, turn.choice)
    }

    /** SPEC-009 AC-1: Android's quick settings are one slide away. */
    @Test
    fun `turning auto-rotate on lets go of a choice that the phone already agrees with`() {
        turn.phoneHeld(LANDSCAPE)
        turn.choose(LANDSCAPE)
        turn.autoRotate(true)
        assertNull(turn.choice)
    }

    @Test
    fun `how the phone is held`() {
        val portrait = listOf(0, 20, 340, 359, 180, 160, 200)
        val landscape = listOf(90, 60, 120, 270, 240, 300)
        for (degrees in portrait) assertEquals(PORTRAIT, ScreenTurn.heldAt(degrees, uprightIsPortrait = true))
        for (degrees in landscape) assertEquals(LANDSCAPE, ScreenTurn.heldAt(degrees, uprightIsPortrait = true))
        for (degrees in listOf(-1, 45, 135, 225, 315)) {
            assertNull(ScreenTurn.heldAt(degrees, uprightIsPortrait = true))
        }
        assertEquals(LANDSCAPE, ScreenTurn.heldAt(0, uprightIsPortrait = false))
        assertEquals(PORTRAIT, ScreenTurn.heldAt(90, uprightIsPortrait = false))
    }
}

/** SPEC-008. */
class ImmersiveModeTest {
    private val keys = ConnectedDevice("keys", keyboard = true, mouse = false)
    private val mouse = ConnectedDevice("mouse", keyboard = false, mouse = true)
    private val other = ConnectedDevice("other", keyboard = false, mouse = true)

    /** SPEC-008 AC-7. */
    @Test
    fun `without devices the mode stays until the user leaves`() {
        val mode = ImmersiveMode(automatic = false)
        mode.enter()
        mode.devices(emptyList())
        assertTrue(mode.isOn)
        mode.leave()
        assertFalse(mode.isOn)
    }

    /** SPEC-008 AC-6 and Cenário 4. */
    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun `the mode ends with the last device and comes back with the next one`(automatic: Boolean) {
        for (next in listOf(mouse, other)) {
            val mode = ImmersiveMode(automatic)
            mode.devices(listOf(keys, mouse))
            mode.enter()
            mode.devices(listOf(mouse))
            assertTrue(mode.isOn)
            mode.devices(emptyList())
            assertFalse(mode.isOn)
            assertFalse(mode.enterIfWanted())
            assertEquals(emptySet(), mode.devices(listOf(next)))
            assertFalse(mode.isOn, "it waits for the caller")
            assertTrue(mode.enterIfWanted())
            assertTrue(mode.isOn)
        }
    }

    /** SPEC-008 AC-6. */
    @Test
    fun `the mode doesn't come back after the user left it`() {
        val mode = ImmersiveMode(automatic = false)
        mode.devices(listOf(mouse))
        mode.enter()
        mode.leave()
        mode.devices(emptyList())
        mode.devices(listOf(mouse))
        assertFalse(mode.enterIfWanted())
    }

    /** SPEC-008 AC-6 and AC-9: the device goes away again before the mode could come back. */
    @Test
    fun `without the device there is nothing to wait for`() {
        val mode = ImmersiveMode(automatic = false)
        mode.devices(listOf(mouse))
        mode.enter()
        mode.devices(emptyList())
        mode.devices(listOf(mouse))
        mode.devices(emptyList())
        assertFalse(mode.enterIfWanted())
        mode.devices(listOf(mouse))
        assertTrue(mode.enterIfWanted())
    }

    /** SPEC-008 AC-9 and Cenário 6. */
    @Test
    fun `the automatic mode begins with a device and, once left, only with one not seen before`() {
        val mode = ImmersiveMode(automatic = true)
        mode.devices(emptyList())
        assertFalse(mode.enterIfWanted())
        mode.devices(listOf(keys))
        assertTrue(mode.enterIfWanted())
        mode.leave()
        mode.devices(emptyList())
        mode.devices(listOf(keys))
        assertFalse(mode.enterIfWanted())
        mode.devices(listOf(keys, mouse))
        assertTrue(mode.enterIfWanted())
    }

    /** SPEC-008 AC-9. */
    @Test
    fun `the automatic mode doesn't begin if the last device goes away while it waits`() {
        val mode = ImmersiveMode(automatic = true)
        mode.devices(listOf(keys, mouse))
        mode.devices(listOf(mouse))
        mode.devices(emptyList())
        assertFalse(mode.enterIfWanted())
        mode.devices(listOf(keys))
        assertTrue(mode.enterIfWanted())
    }

    /** SPEC-008 AC-8 and AC-9. */
    @Test
    fun `without the automatic mode a device only makes a notice, once`() {
        val mode = ImmersiveMode(automatic = false)
        assertEquals(setOf(keys), mode.devices(listOf(keys)))
        mode.told(setOf(keys))
        assertEquals(setOf(mouse), mode.devices(listOf(keys, mouse)))
        mode.told(setOf(mouse))
        assertEquals(emptySet(), mode.devices(emptyList()))
        assertEquals(emptySet(), mode.devices(listOf(keys, mouse)))
        assertFalse(mode.enterIfWanted())
        mode.enter()
        assertEquals(emptySet(), mode.devices(listOf(keys, mouse, other)))
        mode.leave()
        assertEquals(emptySet(), mode.devices(listOf(keys, mouse)))
        assertEquals(emptySet(), ImmersiveMode(automatic = true).devices(listOf(keys)))
    }

    /** SPEC-008 AC-8. */
    @Test
    fun `a device that goes away before the user read about it makes its notice again`() {
        val mode = ImmersiveMode(automatic = false)
        repeat(2) {
            assertEquals(setOf(keys), mode.devices(listOf(keys)))
            assertEquals(emptySet(), mode.devices(listOf(keys)), "it was already there")
            mode.devices(emptyList())
        }
        mode.told(setOf(keys))
        assertEquals(emptySet(), mode.devices(listOf(keys)))
    }

    /** A receiver of a keyboard and a mouse shows up as two devices with the same key. */
    @Test
    fun `parts of the same device count as one`() {
        val mode = ImmersiveMode(automatic = false)
        val parts = listOf(keys.copy(key = "usb"), mouse.copy(key = "usb"))
        assertEquals(setOf(ConnectedDevice("usb", keyboard = true, mouse = true)), mode.devices(parts))
        assertTrue(mode.hasKeyboard)
        mode.devices(listOf(mouse))
        assertFalse(mode.hasKeyboard)
    }

    /** What a device counts as, keyboard and mouse, or null. The numbers are the ones of Android's `InputDevice`. */
    private fun kinds(sources: Int, keyboardType: Int = 0, external: Boolean = true, name: String? = "Basic") =
        ConnectedDevice.of("device", name, external, sources, keyboardType)?.let { it.keyboard to it.mouse }

    /** SPEC-008 AC-18. */
    @Test
    fun `only keyboards with letters and mice that were connected count`() {
        assertEquals(true to false, kinds(KEYBOARD, WITH_LETTERS))
        assertEquals(false to true, kinds(MOUSE))
        assertEquals(false to true, kinds(TOUCHPAD))
        assertEquals(true to true, kinds(KEYBOARD or MOUSE, WITH_LETTERS))

        val joystick = 0x0100_0010
        val gamepad = 0x0000_0401
        val dpad = 0x0000_0201
        val stylus = 0x0000_4002
        val touchscreen = 0x0000_1002
        assertNull(kinds(KEYBOARD, keyboardType = 1), "volume buttons and headphones")
        assertNull(kinds(KEYBOARD or gamepad or joystick or dpad, keyboardType = 1), "a game controller")
        assertNull(kinds(stylus), "a pen")
        assertNull(kinds(touchscreen), "a touchscreen")
        assertNull(kinds(KEYBOARD, WITH_LETTERS, external = false), "a keyboard of the phone itself")
    }

    /** SPEC-008 AC-20: Android also takes some mice for a keyboard, and may show only that part of one so far. */
    @ParameterizedTest
    @ValueSource(
        strings = [
            "Basic Mouse", "Basic Mouse Mouse", "Basic Mouse Keyboard",
            "BASIC MOUSE KEYBOARD", "basic mouse keyboard  ",
        ],
    )
    fun `what presents itself as a keyboard and is called a mouse counts only as a mouse`(name: String) {
        assertEquals(false to true, kinds(KEYBOARD, WITH_LETTERS, name = name))
        assertEquals(false to true, kinds(KEYBOARD or MOUSE, WITH_LETTERS, name = name))
        assertEquals(false to true, kinds(KEYBOARD or TOUCHPAD, WITH_LETTERS, name = name))
        // The name alone makes nothing count.
        assertNull(kinds(KEYBOARD, keyboardType = 1, name = name), "a part without letters")
        assertNull(kinds(KEYBOARD, WITH_LETTERS, external = false, name = name))
    }

    /** SPEC-008 AC-20. */
    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(
        strings = [
            "Basic", "Basic Keyboard", "Keyboard", "Teclado e Mouse", "MOUSE E TECLADO", "Keyboard and Mouse Keyboard",
            "Basic Mouse Keyboard Keyboard",
        ],
    )
    fun `with any other name the parts that Android presented count`(name: String?) {
        assertEquals(true to false, kinds(KEYBOARD, WITH_LETTERS, name = name))
        assertEquals(true to true, kinds(KEYBOARD or MOUSE, WITH_LETTERS, name = name))
        assertEquals(false to true, kinds(MOUSE, name = name))
    }

    private companion object {
        const val KEYBOARD = 0x0000_0101
        const val MOUSE = 0x0000_2002
        const val TOUCHPAD = 0x0010_0008
        const val WITH_LETTERS = 2
    }
}

/** SPEC-009 AC-15. */
class ConnectionMeterTest {
    private val meter = ConnectionMeter()
    private var id = 0L
    private var now = 0L

    /** One `Ping` per second, answered after so many milliseconds. */
    private fun ping(vararg answersMs: Long) {
        for (ms in answersMs) {
            meter.sent(++id, now)
            meter.answered(id, now + ms)
            now += 1_000
        }
    }

    @Test
    fun `there is nothing to say before the first answer`() {
        meter.sent(1, 0)
        assertNull(meter.quality)
        meter.sent(2, 1_000)
        assertNull(meter.quality)
        meter.sent(3, 2_000)
        assertNull(meter.quality)
        meter.answered(1, 2_020)
        assertNull(meter.quality, "the third one has just left")
        meter.answered(2, 2_151)
        assertEquals(ConnectionQuality.SLOW, meter.quality)
    }

    /** The phone itself is late with the first two, because it is still opening the session's screen. */
    @Test
    fun `the first two don't call a connection slow`() {
        ping(900)
        assertNull(meter.quality)
        ping(900)
        assertNull(meter.quality)
        for (i in 3..5) {
            ping(20)
            assertEquals(ConnectionQuality.GOOD, meter.quality)
        }

        meter.reset()
        ping(900, 20)
        assertEquals(ConnectionQuality.GOOD, meter.quality)
    }

    @Test
    fun `a connection slow from the start is slow at the third`() {
        ping(900, 900)
        assertNull(meter.quality)
        ping(900)
        assertEquals(ConnectionQuality.SLOW, meter.quality)

        meter.reset()
        ping(151, 151)
        assertNull(meter.quality)
        ping(151)
        assertEquals(ConnectionQuality.SLOW, meter.quality)
    }

    @Test
    fun `one bad moment isn't a slow connection`() {
        ping(20, 20, 900)
        assertEquals(ConnectionQuality.GOOD, meter.quality)
        meter.reset()
        ping(900, 900, 20, 900)
        assertEquals(ConnectionQuality.GOOD, meter.quality)
        ping(900)
        assertEquals(ConnectionQuality.SLOW, meter.quality)
    }

    @Test
    fun `slow above 150 and good again below 100`() {
        ping(150)
        assertEquals(ConnectionQuality.GOOD, meter.quality)
        ping(151, 151, 151)
        assertEquals(ConnectionQuality.SLOW, meter.quality)
        ping(100, 100, 100, 100, 100)
        assertEquals(ConnectionQuality.SLOW, meter.quality)
        ping(99, 99)
        assertEquals(ConnectionQuality.SLOW, meter.quality)
        ping(99)
        assertEquals(ConnectionQuality.GOOD, meter.quality)
        ping(150, 150, 150, 150, 150)
        assertEquals(ConnectionQuality.GOOD, meter.quality)
    }

    @Test
    fun `the median of the last five counts, not one bad moment`() {
        ping(20, 20, 20, 20, 20, 900, 900)
        assertEquals(ConnectionQuality.GOOD, meter.quality)
        ping(900)
        assertEquals(ConnectionQuality.SLOW, meter.quality)
    }

    @Test
    fun `one without an answer counts with what it has waited`() {
        ping(20, 20, 20, 20, 20)
        val seen = List(5) {
            meter.sent(++id, now)
            now += 1_000
            meter.quality
        }
        assertEquals(List(3) { ConnectionQuality.GOOD } + List(2) { ConnectionQuality.SLOW }, seen)
    }

    @Test
    fun `answers to another connection don't count`() {
        ping(900)
        meter.reset()
        assertNull(meter.quality)
        meter.answered(id, now)
        assertNull(meter.quality)
        ping(20)
        assertEquals(ConnectionQuality.GOOD, meter.quality)
    }
}
