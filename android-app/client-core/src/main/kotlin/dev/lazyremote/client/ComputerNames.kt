package dev.lazyremote.client

// Letters and marks that draw nothing (Other_Default_Ignorable_Code_Point and Variation_Selector of Unicode) and the
// braille without dots. The unassigned code points of those lists are already out by their type.
private val DRAWS_NOTHING = listOf(
    0x034F..0x034F, 0x115F..0x1160, 0x17B4..0x17B5, 0x180B..0x180D, 0x180F..0x180F, 0x2800..0x2800,
    0x3164..0x3164, 0xFE00..0xFE0F, 0xFFA0..0xFFA0, 0xE0100..0xE01EF,
)

private val HIDDEN_TYPES = listOf(
    Character.CONTROL, Character.FORMAT, Character.SURROGATE, Character.PRIVATE_USE, Character.UNASSIGNED,
    Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR,
).map { it.toInt() }

/**
 * The name a computer said, without control and invisible characters, or null if nothing that shows is left
 * (SPEC-012, "Nome do computador"). The host cleans the names of the phones the same way.
 */
fun cleanComputerName(raw: String): String? {
    val cleaned = StringBuilder()
    raw.codePoints()
        .filter { point -> Character.getType(point) !in HIDDEN_TYPES && DRAWS_NOTHING.none { point in it } }
        .forEach { cleaned.appendCodePoint(it) }
    return cleaned.toString().trim { it.category == CharCategory.SPACE_SEPARATOR }.ifEmpty { null }
}

/** The first saved address, or else the last one the computer had. */
internal val KnownComputer.shownAddress: String
    get() = addresses.firstOrNull() ?: formerAddress.orEmpty()

/** How the screens call [computer], one of [all]: by name, or else by address; a name that two have gets both. */
internal fun shownName(computer: KnownComputer, all: List<KnownComputer>): String {
    val name = computer.name ?: return computer.shownAddress
    val isShared = all.any { it.id != computer.id && it.name == name }
    return if (isShared && computer.shownAddress.isNotEmpty()) "$name (${computer.shownAddress})" else name
}
