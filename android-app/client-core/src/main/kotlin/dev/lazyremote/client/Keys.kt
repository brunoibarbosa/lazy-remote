package dev.lazyremote.client

/**
 * Tabela fechada de códigos `key u16` de docs/specs/SPEC-005-virtual-keyboard.md.
 *
 * Qualquer código fora desta tabela é rejeitado pelo host com
 * `InputRejected(unknown_key)`; o cliente nunca inventa códigos.
 */
object KeyCodes {
    const val CTRL: Int = 0x0001
    const val ALT: Int = 0x0002
    const val SHIFT: Int = 0x0003
    const val WIN: Int = 0x0004

    const val ESC: Int = 0x0010
    const val TAB: Int = 0x0011
    const val BACKSPACE: Int = 0x0012
    const val ENTER: Int = 0x0013
    const val DELETE: Int = 0x0014
    const val UP: Int = 0x0015
    const val DOWN: Int = 0x0016
    const val LEFT: Int = 0x0017
    const val RIGHT: Int = 0x0018
    const val SPACE: Int = 0x0020

    const val F1: Int = 0x0070
    const val F12: Int = 0x007B

    /** Código de `F1`–`F12` para um índice de 1 a 12, ou null fora da faixa. */
    fun functionKey(index: Int): Int? =
        if (index in 1..12) F1 + index - 1 else null

    /**
     * Código de tecla para um caractere ASCII usado em atalhos: letra (`a`–`z`/`A`–`Z`),
     * dígito (`0`–`9`) ou espaço. Qualquer outro caractere devolve null (SPEC-005).
     */
    fun forAscii(char: Char): Int? = when (char) {
        ' ' -> SPACE
        in '0'..'9' -> char.code
        in 'a'..'z' -> char.uppercaseChar().code
        in 'A'..'Z' -> char.code
        else -> null
    }
}
