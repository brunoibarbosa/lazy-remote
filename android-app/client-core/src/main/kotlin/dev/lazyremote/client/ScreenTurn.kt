package dev.lazyremote.client

import kotlin.math.abs

/** Which way up the phone, or its screen, is. */
enum class Orientation { PORTRAIT, LANDSCAPE }

/**
 * Which way up the session asks its screen to be. It goes with the phone, as the auto-rotate of Android says, until the
 * user picks a way with a button.
 *
 * With auto-rotate on, the choice ends when the phone gets to the chosen way, and the screen goes with the phone again.
 * With it off, the choice stays until the other button.
 */
class ScreenTurn {
    /** What the user picked and still counts. */
    var choice: Orientation? = null
        private set
    private var phone: Orientation? = null
    private var autoRotate = false

    fun choose(value: Orientation) {
        choice = value
        settle()
    }

    /** How the user holds the phone, or null while that isn't clear. */
    fun phoneHeld(value: Orientation?) {
        phone = value ?: phone
        settle()
    }

    fun autoRotate(value: Boolean) {
        autoRotate = value
        settle()
    }

    private fun settle() {
        if (autoRotate && phone == choice) choice = null
    }

    companion object {
        /**
         * How the phone is held when it is turned by [degrees] from the way that is up for its screen. Far from both ways,
         * as when it is flat on a table, there is no answer.
         */
        fun heldAt(degrees: Int, uprightIsPortrait: Boolean): Orientation? {
            if (degrees !in 0..359) return null
            val fromUpright = degrees % 180
            val upright = fromUpright <= REACH || fromUpright >= 180 - REACH
            val sideways = abs(fromUpright - 90) <= REACH
            return when {
                upright -> if (uprightIsPortrait) Orientation.PORTRAIT else Orientation.LANDSCAPE
                sideways -> if (uprightIsPortrait) Orientation.LANDSCAPE else Orientation.PORTRAIT
                else -> null
            }
        }

        private const val REACH = 30
    }
}
