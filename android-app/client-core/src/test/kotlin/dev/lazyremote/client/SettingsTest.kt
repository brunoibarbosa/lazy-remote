package dev.lazyremote.client

import org.junit.jupiter.api.Test
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** SPEC-010 AC-1 and AC-2. */
class SettingsRepositoryTest {

    private val chosen = AppSettings(autoImmersive = true, cursorSpeed = CursorSpeed.FAST, theme = ThemeChoice.LIGHT)

    /** SPEC-010 AC-2. */
    @Test
    fun `nothing stored means the defaults`() {
        assertEquals(AppSettings(), SettingsRepository(FakeStorage()).settings.value)
    }

    /** SPEC-010 AC-2: a value this version does not know, for example one written by a newer app. */
    @Test
    fun `unknown stored values count as the default`() {
        val storage = FakeStorage()
        SettingsRepository(storage).update { chosen }
        storage.values.keys.toList().forEach { storage.values[it] = "SEPIA" }

        assertEquals(AppSettings(), SettingsRepository(storage).settings.value)
    }

    /** SPEC-010 AC-1. */
    @Test
    fun `every choice comes back after the app starts again`() {
        val storage = FakeStorage()
        for (speed in CursorSpeed.entries) {
            for (theme in ThemeChoice.entries) {
                for (immersive in listOf(false, true)) {
                    val settings = AppSettings(immersive, speed, theme)
                    SettingsRepository(storage).update { settings }
                    assertEquals(settings, SettingsRepository(storage).settings.value)
                }
            }
        }
    }

    /** SPEC-010 AC-1: a change applies at once and is written without waiting for the app to close. */
    @Test
    fun `a change shows at once and is already written`() {
        val storage = FakeStorage()
        val repository = SettingsRepository(storage)

        repository.update { it.copy(theme = ThemeChoice.DARK) }

        assertEquals(ThemeChoice.DARK, repository.settings.value.theme)
        assertEquals(ThemeChoice.DARK, SettingsRepository(storage).settings.value.theme)
    }

    @Test
    fun `a change keeps the other choices`() {
        val repository = SettingsRepository(FakeStorage())
        repository.update { chosen }

        repository.update { it.copy(cursorSpeed = CursorSpeed.SLOWEST) }

        assertEquals(chosen.copy(cursorSpeed = CursorSpeed.SLOWEST), repository.settings.value)
    }
}

/** SPEC-010 AC-5. */
class ThemeDecisionTest {

    /** SPEC-010 AC-5. */
    @Test
    fun `outside the session the theme follows the choice`() {
        for (systemDark in listOf(false, true)) {
            assertEquals(systemDark, ThemeChoice.SYSTEM.isDark(systemDark))
            assertEquals(false, ThemeChoice.LIGHT.isDark(systemDark))
            assertEquals(true, ThemeChoice.DARK.isDark(systemDark))
        }
    }

    /** SPEC-010 AC-5. */
    @Test
    fun `the session and the QR reader are always dark`() {
        for (choice in ThemeChoice.entries) {
            for (systemDark in listOf(false, true)) {
                assertTrue(choice.isDark(systemDark, alwaysDark = true))
            }
        }
    }
}

/** SPEC-010 AC-3 and AC-4. */
class CursorSpeedTest {

    private val geometry = VideoGeometry(VideoPlace(Rect(0f, 0f, 1080f, 2000f)), 1920, 1080)
    private val density = 2.75f
    private val factors = mapOf(
        CursorSpeed.SLOWEST to 0.5f,
        CursorSpeed.SLOW to 0.75f,
        CursorSpeed.NORMAL to 1f,
        CursorSpeed.FAST to 1.5f,
        CursorSpeed.FASTEST to 2f,
    )

    private fun gestures(mode: ControlMode, speed: CursorSpeed) =
        SessionGestures(mode, density) { GestureContext(geometry, speed.factor) }

    private fun List<GestureAction>.moves() = filterIsInstance<GestureAction.MoveBy>()

    private fun SessionGestures.one(atMs: Long, x: Float, y: Float) =
        move(listOf(TouchSample(atMs, listOf(Finger(1, x, y)))))

    /** SPEC-010 AC-3: the pixels beyond the distance that tells a slide from a tap are multiplied. */
    @Test
    fun `each position multiplies the movement of a slide`() {
        for ((speed, factor) in factors) {
            val gestures = gestures(ControlMode.TRACKPAD, speed)
            gestures.begin(0, Finger(1, 100f, 100f))
            val actions = mutableListOf<GestureAction>()
            // A straight line, in steps that are not whole pixels.
            for (step in 1..100) actions += gestures.one(10L + step, 100f + step * 3.1f, 100f + step * 4.2f)
            actions += gestures.end(500)

            val length = hypot(310f, 420f)
            val counted = 1f - 8f * density / length
            val expectedX = 310f * counted * 1.6f * factor
            val expectedY = 420f * counted * 1.6f * factor
            val moves = actions.moves()
            assertTrue(abs(moves.sumOf { it.dx } - expectedX) < 1f, "$speed x ${moves.sumOf { it.dx }} != $expectedX")
            assertTrue(abs(moves.sumOf { it.dy } - expectedY) < 1f, "$speed y ${moves.sumOf { it.dy }} != $expectedY")
        }
    }

    /** SPEC-010 AC-3. */
    @Test
    fun `each position multiplies the movement of a drag`() {
        for ((speed, factor) in factors) {
            val gestures = gestures(ControlMode.TRACKPAD, speed)
            gestures.begin(0, Finger(1, 100f, 100f))
            val actions = mutableListOf<GestureAction>()
            actions += gestures.hold(350)
            for (step in 1..100) actions += gestures.one(360L + step, 100f + step * 3.3f, 100f - step * 0.7f)
            actions += gestures.end(600)

            val moves = actions.moves()
            assertTrue(abs(moves.sumOf { it.dx } - 330f * 1.6f * factor) < 1f, "$speed x ${moves.sumOf { it.dx }}")
            assertTrue(abs(moves.sumOf { it.dy } + 70f * 1.6f * factor) < 1f, "$speed y ${moves.sumOf { it.dy }}")
            assertEquals(GestureAction.Press(), actions.first())
            assertEquals(GestureAction.Release, actions.last())
        }
    }

    /** SPEC-010 AC-3: a jump at the highest speed is split in events within the protocol limit. */
    @Test
    fun `no movement event goes beyond 2048`() {
        val gestures = gestures(ControlMode.TRACKPAD, CursorSpeed.FASTEST)
        gestures.begin(0, Finger(1, 0f, 0f))
        gestures.hold(350)

        val moves = gestures.one(360, 3000f, -2500f).moves()

        assertTrue(moves.all { abs(it.dx) <= 2048 && abs(it.dy) <= 2048 }, moves.toString())
        assertEquals((3000 * 3.2f).toInt(), moves.sumOf { it.dx })
        assertEquals((-2500 * 3.2f).toInt(), moves.sumOf { it.dy })
    }

    /** SPEC-010 AC-4. The mouse connected to the phone does not go through the gestures at all. */
    @Test
    fun `speed does not change direct touch, scrolling or the pinch`() {
        fun direct(speed: CursorSpeed): List<GestureAction> {
            val gestures = gestures(ControlMode.DIRECT, speed)
            val out = mutableListOf<GestureAction>()
            gestures.begin(0, Finger(1, 300f, 700f))
            out += gestures.one(20, 420f, 760f)
            out += gestures.one(40, 500f, 800f)
            out += gestures.end(100)
            gestures.begin(1_000, Finger(1, 300f, 700f))
            out += gestures.hold(1_350)
            out += gestures.one(1_360, 600f, 800f)
            out += gestures.end(1_400)
            return out
        }

        fun twoFingers(speed: CursorSpeed, spread: Float, slide: Float): List<GestureAction> {
            val gestures = gestures(ControlMode.TRACKPAD, speed)
            val out = mutableListOf<GestureAction>()
            gestures.begin(0, Finger(1, 400f, 700f))
            for (step in 0..40) {
                val s = step / 40f
                out += gestures.move(
                    listOf(
                        TouchSample(
                            20L + step,
                            listOf(
                                Finger(1, 400f - spread * s, 700f + slide * s),
                                Finger(2, 600f + spread * s, 700f + slide * s),
                            ),
                        ),
                    ),
                )
            }
            out += gestures.end(300)
            return out
        }

        val expectedDirect = direct(CursorSpeed.NORMAL)
        val expectedScroll = twoFingers(CursorSpeed.NORMAL, spread = 0f, slide = 300f)
        val expectedPinch = twoFingers(CursorSpeed.NORMAL, spread = 150f, slide = 0f)
        assertTrue(expectedDirect.any { it is GestureAction.MoveTo })
        assertTrue(expectedScroll.any { it is GestureAction.Scroll })
        assertTrue(expectedPinch.any { it is GestureAction.Zoom })
        for (speed in CursorSpeed.entries) {
            assertEquals(expectedDirect, direct(speed), "$speed")
            assertEquals(expectedScroll, twoFingers(speed, spread = 0f, slide = 300f), "$speed")
            assertEquals(expectedPinch, twoFingers(speed, spread = 150f, slide = 0f), "$speed")
        }
    }
}
