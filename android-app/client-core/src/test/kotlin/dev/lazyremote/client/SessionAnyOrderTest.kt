package dev.lazyremote.client

import dev.lazyremote.protocol.MouseButton
import dev.lazyremote.protocol.VideoState
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

/**
 * SPEC-007 AC-10, AC-11, AC-14 and AC-15, and SPEC-009 AC-2, AC-9, AC-18 and AC-23: whatever the user does and in
 * whatever order, nothing stays down on the computer. With a dialog or the list of screens open, or without a
 * connection, the most that goes to it is that something went up.
 */
class SessionAnyOrderTest {
    @Test
    fun `nothing stays down on the computer, whatever happens`() {
        for (seed in 1..400) User(seed).run { repeat(250) { step() }.also { leave() } }
    }

    /** What the computer has down, by what it receives. */
    private class Computer(private val seed: Int) {
        val down = mutableSetOf<Any>()

        fun receive(inputs: List<ClientInput>) = inputs.forEach { input ->
            when (input) {
                is ClientInput.Button -> change(input.button, input.pressed)
                is ClientInput.Key -> change(KeyCodes to input.code, input.pressed)
                is ClientInput.Position -> {
                    val repeats = input.pressed && !KeyPositions.isModifier(input.position)
                    change(input.position, input.pressed, repeats)
                }
                ClientInput.ReleaseAll -> down.clear()
                is ClientInput.MoveTo -> assertTrue(input.x in 0..1919 && input.y in 0..1079, "seed $seed: $input")
                else -> Unit
            }
        }

        private fun change(what: Any, pressed: Boolean, canRepeat: Boolean = false) {
            val changed = if (pressed) down.add(what) else down.remove(what)
            assertTrue(changed || canRepeat, "seed $seed: $what was already ${if (pressed) "down" else "up"}")
        }
    }

    /** Somebody that does things at random, as far as the screen lets them. */
    private class User(private val seed: Int) {
        private val random = Random(seed)
        private val bench = SessionBench(AppSettings(autoImmersive = random.nextBoolean())).start(monitors = 2)
        private val session = bench.session
        private val computer = Computer(seed)

        private val fingers = mutableMapOf<TouchZone, Finger>()
        private val clicks = mutableSetOf<MouseButton>()
        private val keys = mutableSetOf<Pair<Int, Int>>()
        private val mouse = mutableSetOf<MouseButton>()

        /** The keys that the user let go of without the app knowing. The next press of each one puts it right. */
        private val lost = mutableSetOf<Pair<Int, Int>>()
        private var isOnStrip = false
        private var isFocused = true
        private var inBackground = false

        fun step() {
            var before = bench.view
            bench.pass(random.nextLong(120))
            check(before)
            before = bench.view
            when (random.nextInt(30)) {
                0 -> window()
                1 -> connection()
                2, 3 -> panel()
                4 -> mode()
                5 -> video()
                6 -> app()
                in 7..11 -> finger(TouchZone.entries.random(random))
                12, 13 -> click()
                in 14..17 -> key()
                in 18..20 -> mouse()
                21, 22 -> strip()
                else -> typing()
            }
            check(before)
            if (bench.view.mode != before.mode) nothingIsDown("after another mode")
        }

        /** The user lets go of everything, and closes the keyboard. */
        fun leave() {
            if (!bench.view.isActive) bench.comeBack(monitors = 2)
            if (!isFocused) session.focusChanged(true, bench.now)
            for (zone in fingers.keys.toList()) lift(zone)
            clicks.toList().forEach { session.act(bench.now) { touch.clickUp(it) } }
            keys.toList().forEach { (device, code) -> send(device, code, pressed = false) }
            lost.toList().forEach { (device, code) ->
                send(device, code, pressed = true)
                send(device, code, pressed = false)
            }
            if (mouse.isNotEmpty()) {
                mouse.clear()
                pointer(MouseEvent.Kind.UP)
                pointer(MouseEvent.Kind.HOVER)
            }
            MouseButton.entries.forEach { session.act(bench.now) { onSideKey(MOUSE, it, false, bench.now) } }
            session.close(bench.now)
            bench.toggle(Panel.KEYBOARD)
            session.close(bench.now)
            nothingIsDown("after letting go of everything")
        }

        /** The computer gets the input, or nobody does. */
        private val SessionView.isForComputer: Boolean
            get() = isActive && open != Panel.SCREENS && open != Panel.END

        private fun check(before: SessionView) {
            val view = bench.view
            val inputs = bench.take()
            computer.receive(inputs)
            // What opens or closes something can still have something to say.
            if (!before.isForComputer && !view.isForComputer) {
                assertTrue(inputs.all { it.letsGo() }, "seed $seed, with ${view.open}: $inputs")
            }
            if (!before.canPoint && !view.canPoint) {
                assertTrue(inputs.none { it is ClientInput.MoveTo }, "seed $seed, without an image: $inputs")
            }
            if (!view.isForComputer) nothingIsDown("with ${view.open}")
            if (view.mode == ScreenMode.IMMERSIVE) assertTrue(view.open == null || view.open == Panel.END, "seed $seed")
            assertTrue(view.layout.video.area.w >= 0f && view.layout.video.area.h >= 0f)
        }

        private fun ClientInput.letsGo(): Boolean = when (this) {
            is ClientInput.Button -> !pressed
            is ClientInput.Key -> !pressed
            is ClientInput.Position -> !pressed
            ClientInput.ReleaseAll -> true
            else -> false
        }

        private fun nothingIsDown(whenever: String) {
            computer.receive(bench.take())
            assertEquals(emptySet(), computer.down, "seed $seed, $whenever")
        }

        // ------------------------------------------------------------ what happens

        private fun window() {
            val shape = listOf(SessionBench.UPRIGHT, SessionBench.SIDEWAYS).random(random)
            val keyboard = if (bench.view.open == Panel.KEYBOARD && random.nextBoolean()) SessionBench.KEYBOARD else 0f
            bench.window(shape.copy(keyboard = keyboard, isShared = random.nextInt(8) == 0))
        }

        private fun connection() {
            if (bench.view.isActive) {
                bench.drop()
                // The host lets go of everything by itself.
                computer.receive(bench.take())
                computer.down.clear()
            } else {
                bench.comeBack(monitors = random.nextInt(1, 4))
            }
        }

        private fun panel() {
            if (random.nextInt(4) == 0) return bench.back()
            val there = if (bench.view.mode == ScreenMode.IMMERSIVE) listOf(Panel.END) else Panel.entries
            bench.toggle(there.random(random))
        }

        private fun mode() = when (random.nextInt(5)) {
            0 -> session.enterImmersive(bench.now)
            1 -> session.turnTo(Orientation.entries.random(random), bench.now)
            2 -> session.toggleControlMode(bench.now)
            3 -> session.phoneHeld(Orientation.entries.random(random), bench.now)
            else -> {
                val all = listOf(SessionBench.KEYS, SessionBench.MOUSE)
                bench.devices(*all.filter { random.nextBoolean() }.toTypedArray())
            }
        }

        private fun video() = when (random.nextInt(8)) {
            0 -> session.pauseVideo(bench.now)
            1 -> session.resumeVideo(bench.now)
            2 -> if (bench.view.isActive) bench.state(random.nextInt(VideoState.STREAMING, VideoState.CAPTURE_FAILED + 1)) else Unit
            3 -> if (bench.view.isActive) bench.stream() else Unit
            4 -> session.select(random.nextInt(3), bench.now)
            5 -> session.resetZoom(bench.now)
            else -> if (bench.view.isActive) bench.image() else Unit
        }

        private fun app() {
            when (random.nextInt(3)) {
                0 -> {
                    isFocused = !isFocused
                    session.focusChanged(isFocused, bench.now)
                    if (!isFocused) nothingIsDown("without the focus")
                }
                1 -> {
                    inBackground = !inBackground
                    if (inBackground) session.toBackground(bench.now) else session.toForeground(bench.now)
                    if (inBackground) nothingIsDown("in the background")
                }
                else -> session.act(bench.now) { deviceRemoved(random.nextInt(1, 4)) }
            }
        }

        // ------------------------------------------------------------ what the user does

        private fun finger(zone: TouchZone) {
            val area = (if (zone == TouchZone.PAD) bench.view.layout.pad else bench.view.layout.video.area) ?: return
            val at = Finger(1, area.x + random.nextFloat() * area.w, area.y + random.nextFloat() * area.h)
            val last = fingers[zone]
            when {
                last == null -> if (session.act(bench.now) { touch.begin(zone, bench.now, at) }) fingers[zone] = at
                random.nextInt(3) == 0 -> lift(zone)
                random.nextInt(3) == 0 -> session.act(bench.now) {
                    val second = Finger(2, last.x + 60f, last.y)
                    touch.move(zone, listOf(TouchSample(bench.now, listOf(last, second))))
                }
                random.nextInt(3) == 0 -> {
                    val waits = session.act(bench.now) { touch.holdRemainingMs(zone, bench.now) }
                    if (waits != null) {
                        bench.pass(waits)
                        session.act(bench.now) { touch.hold(zone, bench.now) }
                    }
                }
                else -> session.act(bench.now) { touch.move(zone, listOf(TouchSample(bench.now, listOf(at)))) }
            }
        }

        private fun lift(zone: TouchZone) {
            fingers -= zone
            session.act(bench.now) { if (random.nextInt(5) == 0) touch.cancel(zone) else touch.end(zone, bench.now) }
        }

        private fun strip() {
            val y = random.nextFloat() * 200f
            when {
                !isOnStrip -> {
                    isOnStrip = bench.view.layout.strip != null
                    if (isOnStrip) session.act(bench.now) { touch.stripBegin(bench.now, y, 200f) }
                }
                random.nextBoolean() -> session.act(bench.now) { touch.stripMove(y) }
                else -> {
                    isOnStrip = false
                    session.act(bench.now) { if (random.nextInt(5) == 0) touch.stripCancel() else touch.stripEnd(bench.now) }
                }
            }
        }

        private fun click() {
            val button = listOf(MouseButton.LEFT, MouseButton.RIGHT).random(random)
            if (clicks.remove(button)) {
                session.act(bench.now) { touch.clickUp(button) }
            } else if (bench.view.layout.leftClick != null) {
                clicks += button
                session.act(bench.now) { touch.clickDown(button) }
            }
        }

        private fun key() {
            // Android gives the keys to the window in focus.
            if (!isFocused) return
            val key = random.nextInt(1, 4) to KEYS.random(random)
            val isDown = key in keys
            // Now and then a release is lost, or comes with the mark of a key that Android took for itself.
            if (isDown && random.nextInt(6) == 0) {
                keys -= key
                lost += key
                return
            }
            send(key.first, key.second, pressed = !isDown, cancelled = isDown && random.nextInt(4) == 0)
            if (!isDown && random.nextInt(3) == 0) send(key.first, key.second, pressed = true, repeated = true)
        }

        private fun send(
            device: Int,
            code: Int,
            pressed: Boolean,
            repeated: Boolean = false,
            cancelled: Boolean = false,
        ) {
            if (pressed) keys += device to code else keys -= device to code
            lost -= device to code
            session.act(bench.now) { onKey(HardwareKey(device, code, pressed, repeated, cancelled)) }
        }

        private fun mouse() {
            when (random.nextInt(5)) {
                0 -> pointer(MouseEvent.Kind.WHEEL)
                1 -> {
                    val side = listOf(MouseButton.BACK, MouseButton.FORWARD).random(random)
                    session.act(bench.now) { onSideKey(MOUSE, side, random.nextBoolean(), bench.now) }
                }
                2 -> pointer(if (mouse.isEmpty()) MouseEvent.Kind.HOVER else MouseEvent.Kind.MOVE)
                else -> {
                    val button = listOf(MouseButton.LEFT, MouseButton.RIGHT, MouseButton.MIDDLE).random(random)
                    if (mouse.add(button)) {
                        pointer(if (mouse.size == 1) MouseEvent.Kind.DOWN else MouseEvent.Kind.MOVE)
                        pointer(MouseEvent.Kind.PRESS, button)
                    } else {
                        mouse -= button
                        pointer(MouseEvent.Kind.RELEASE, button)
                        pointer(if (mouse.isEmpty()) MouseEvent.Kind.UP else MouseEvent.Kind.MOVE)
                    }
                }
            }
        }

        private fun pointer(kind: MouseEvent.Kind, button: MouseButton? = null) {
            val x = random.nextFloat() * 870f
            val y = random.nextFloat() * 400f
            session.act(bench.now) {
                onMouse(MouseEvent(kind, MOUSE, bench.now, x, y, mouse.toSet(), button, wheelY = 1f))
            }
        }

        private fun typing() {
            if (bench.view.open == Panel.SHORTCUTS) {
                session.act(bench.now) { shortcut(Shortcut.entries.random(random)) }
            }
            if (bench.view.open != Panel.KEYBOARD) return
            val modifier = KeyModifier.entries.random(random)
            session.act(bench.now) {
                when (random.nextInt(5)) {
                    0, 1 -> tapModifier(modifier, bench.now)
                    2 -> longPressModifier(modifier)
                    3 -> specialKey(listOf(KeyCodes.TAB, KeyCodes.DELETE, KeyCodes.ESC).random(random))
                    else -> {
                        val typed = imeText + ('a' + random.nextInt(26))
                        val composing = if (random.nextBoolean()) typed.length - 1 to typed.length else -1 to -1
                        imeChanged(typed, composing.first, composing.second, imeGeneration)
                    }
                }
            }
        }
    }

    private companion object {
        const val MOUSE = 9

        /** The modifiers on both sides, `Enter`, `Del` and a few letters. */
        val KEYS = listOf(29, 97, 42, 54, 56, 100, 125, 126, 28, 111, 30, 31, 32)
    }
}
