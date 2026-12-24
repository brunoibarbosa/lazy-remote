package dev.lazyremote.client

/**
 * The place of each key on a physical keyboard: from the number that Android gives it to the one that Windows uses. The
 * language of the keyboard plays no part. The table is closed, and a key that isn't in it stays with Android.
 */
object KeyPositions {
    const val ENTER: Int = 0x001C
    const val KEYPAD_ENTER: Int = 0xE01C
    const val DELETE: Int = 0xE053
    const val LEFT_CTRL: Int = 0x001D
    const val RIGHT_CTRL: Int = 0xE01D
    const val LEFT_SHIFT: Int = 0x002A
    const val RIGHT_SHIFT: Int = 0x0036
    const val LEFT_ALT: Int = 0x0038
    const val ALT_GR: Int = 0xE038
    const val LEFT_WIN: Int = 0xE05B
    const val RIGHT_WIN: Int = 0xE05C

    /** Up to here both sides use the same number. */
    private const val LAST_SAME = 83

    private val others = mapOf(
        86 to 0x0056, // next to the Z
        87 to 0x0057, // F11
        88 to 0x0058, // F12
        89 to 0x0073, // "/ ?" of ABNT2
        96 to KEYPAD_ENTER,
        97 to RIGHT_CTRL,
        98 to 0xE035, // "/" of the keypad
        99 to 0xE037, // Print Screen
        100 to ALT_GR,
        102 to 0xE047, // Home
        103 to 0xE048, // up
        104 to 0xE049, // Page Up
        105 to 0xE04B, // left
        106 to 0xE04D, // right
        107 to 0xE04F, // End
        108 to 0xE050, // down
        109 to 0xE051, // Page Down
        110 to 0xE052, // Insert
        111 to DELETE,
        119 to 0xE11D, // Pause
        121 to 0x007E, // "." of the ABNT2 keypad
        125 to LEFT_WIN,
        126 to RIGHT_WIN,
        127 to 0xE05D, // Menu
    )

    /** The position of the key that Android calls [scanCode], or null when it isn't in the table. */
    fun of(scanCode: Int): Int? = if (scanCode in 1..LAST_SAME) scanCode else others[scanCode]

    /** The positions that act as this modifier. */
    fun of(modifier: KeyModifier): Set<Int> = when (modifier) {
        KeyModifier.CTRL -> CTRL
        KeyModifier.ALT -> ALT
        KeyModifier.SHIFT -> SHIFT
        KeyModifier.WIN -> WIN
    }

    private val CTRL = setOf(LEFT_CTRL, RIGHT_CTRL)
    private val ALT = setOf(LEFT_ALT, ALT_GR)
    private val SHIFT = setOf(LEFT_SHIFT, RIGHT_SHIFT)
    private val WIN = setOf(LEFT_WIN, RIGHT_WIN)

    fun isModifier(position: Int): Boolean =
        position in CTRL || position in ALT || position in SHIFT || position in WIN
}
