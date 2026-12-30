package dev.lazyremote.client

/** What the shortcuts panel sends. The keys go down in this order and up in the opposite one. */
enum class Shortcut(private vararg val keys: Int) {
    COPY(KeyCodes.CTRL, letter('C')),
    PASTE(KeyCodes.CTRL, letter('V')),
    UNDO(KeyCodes.CTRL, letter('Z')),
    SELECT_ALL(KeyCodes.CTRL, letter('A')),
    SWITCH_WINDOW(KeyCodes.ALT, KeyCodes.TAB),
    TASK_VIEW(KeyCodes.WIN, KeyCodes.TAB),
    DESKTOP(KeyCodes.WIN, letter('D')),
    START_MENU(KeyCodes.WIN);

    val inputs: List<ClientInput>
        get() = keys.map { ClientInput.Key(it, true) } + keys.reversed().map { ClientInput.Key(it, false) }
}

private fun letter(char: Char): Int = requireNotNull(KeyCodes.forAscii(char))
