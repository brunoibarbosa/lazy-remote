package dev.lazyremote.client

/** A component shipped inside the app. Only the ones with their own terms have [termsUrl]. */
data class ThirdPartyComponent(val name: String, val version: String, val licenses: List<String>, val termsUrl: String?)

/** The official text of a license. */
data class LicenseText(val license: String, val title: String, val text: String)

data class Licenses(val components: List<ThirdPartyComponent>, val texts: List<LicenseText>)

/** Reads the file that the notice generator writes into the app: a line per component, then the texts. */
fun parseLicenses(content: String): Licenses {
    val components = mutableListOf<ThirdPartyComponent>()
    val texts = mutableListOf<LicenseText>()
    var current: Pair<String, String>? = null
    val lines = mutableListOf<String>()
    fun endText() {
        current?.let { (license, title) ->
            texts += LicenseText(license, title, lines.joinToString("\n").trim('\n').trimEnd())
        }
        lines.clear()
    }
    for (line in content.lineSequence()) {
        val fields = line.split('\t')
        when (fields.first()) {
            "@component" -> components += ThirdPartyComponent(
                name = fields[1],
                version = fields[2],
                licenses = fields[3].split(", "),
                termsUrl = fields.getOrNull(4)?.ifEmpty { null },
            )
            "@text" -> {
                endText()
                current = fields[1] to fields[2]
            }
            else -> if (current != null) lines += line
        }
    }
    endText()
    return Licenses(components, texts)
}

/** Lines indented this much are centered headings, never a wrapped line. */
private const val CENTERED_INDENT = 20

/** A line that with the next word would pass this width was wrapped there. */
private const val WRAP_COLUMN = 65

private val BLANK_LINES = Regex("\n[ \t]*\n")
private val LIST_ITEM = Regex("""^([*\-•]|\([a-z0-9]{1,3}\))\s""")

/** A line of dashes, or of anything else without words, that only separates. */
private fun isRule(line: String): Boolean = line.none(Char::isLetterOrDigit)

/**
 * The paragraphs of a license, whose lines are wrapped for a wide page: a wrapped line is joined with the
 * next one, so the text flows at the width of the phone. The words stay as they are.
 */
fun paragraphs(text: String): List<String> = text.split(BLANK_LINES).mapNotNull { block ->
    val lines = block.lines().filter { it.isNotBlank() }
    if (lines.isEmpty()) return@mapNotNull null
    buildString {
        for ((index, line) in lines.withIndex()) {
            if (index > 0) {
                val previous = lines[index - 1]
                val next = line.trim()
                val wrapped = previous.indexOfFirst { !it.isWhitespace() } < CENTERED_INDENT &&
                    !LIST_ITEM.containsMatchIn(next) &&
                    !isRule(previous) && !isRule(next) &&
                    previous.length + 1 + next.substringBefore(' ').length > WRAP_COLUMN
                append(if (wrapped) ' ' else '\n')
            }
            append(line.trim())
        }
    }
}
