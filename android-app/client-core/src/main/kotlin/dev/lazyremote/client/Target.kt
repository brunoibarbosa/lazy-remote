package dev.lazyremote.client

/**
 * What the user is connecting to, from the choice until a session or the first screen. [computer] is who the PIN screen
 * is held to (SPEC-012, "Tela de PIN presa ao computador identificado"): the one picked, or the one that the
 * certificate told.
 */
internal data class Target(
    /** Picked on the list, or by "Conectar de novo": its failures show under its row. */
    val listed: ComputerId?,
    /** Typed or read from a QR code, or where the computer answered after the other one was forgotten. */
    val addresses: List<String>,
    /** The page of the choice, where Back goes from the PIN screen. */
    val from: HomePage,
    val computer: Identified?,
) {
    /** What a race looks for (SPEC-012, "Conectar a um computador conhecido" and "Endereço digitado…"). */
    fun goal(computers: KnownComputers, hasPin: Boolean): Goal {
        val id = computer?.id ?: return Goal.Chosen(addresses, hasPin)
        val known = computers.find(id) ?: return Goal.Bound(id, addresses)
        return Goal.Known(id, (known.addresses + addresses).distinct(), known.addresses.toSet())
    }

    /** The first line of the PIN screen, unless the computer asked for a new PIN. */
    fun firstConnectionLine(computers: KnownComputers): PinLine? {
        val id = computer?.id
            ?: return PinLine.FIRST_CONNECTION_TO_ADDRESS.takeIf { addresses.all { computers.ownerOf(it) == null } }
        return PinLine.FIRST_CONNECTION_TO_COMPUTER.takeIf { computers.find(id) == null }
    }

    /** The first chosen address until the certificate tells who it is; then the name, or where it answered. */
    fun name(computers: KnownComputers): String {
        val computer = computer ?: return addresses.first()
        return computers.shownName(computer.id).ifEmpty { computer.address }
    }
}
