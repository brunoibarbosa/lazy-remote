package dev.lazyremote.client

import dev.lazyremote.protocol.MAX_PHONE_NAME_BYTES

/** How the computer shows this phone: the name the user gave it on Android, or else its model. */
fun phoneName(deviceName: String?, model: String?): String =
    (deviceName?.takeIf { it.isNotBlank() } ?: model.orEmpty()).cutToUtf8Bytes(MAX_PHONE_NAME_BYTES)

/** Cut between characters: half of one would reach the computer as garbage. */
private fun String.cutToUtf8Bytes(limit: Int): String {
    var bytes = 0
    var end = 0
    while (end < length) {
        val point = codePointAt(end)
        bytes += when {
            point < 0x80 -> 1
            point < 0x800 -> 2
            point < 0x10000 -> 3
            else -> 4
        }
        if (bytes > limit) break
        end += Character.charCount(point)
    }
    return substring(0, end)
}
