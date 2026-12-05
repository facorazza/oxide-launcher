package dev.oxide.launcher

/**
 * Cleans an attacker-controlled app label before the core ever sees it
 * (plan.md section 4).
 *
 * Stripped:
 *
 * * ISO control characters (C0/C1) and other whitespace, which is folded to a
 *   single space.
 * * Unicode format characters (`Cf`): bidi overrides and isolates such as
 *   U+202E RIGHT-TO-LEFT OVERRIDE, zero-width spaces and the BOM. These make a
 *   label *render* as a string it does not match, which is the disguise attack
 *   the plan calls out.
 * * Unpaired surrogates (`Cs`), which are not valid text at all.
 *
 * Truncation is on code-point boundaries so an emoji at the limit is never cut
 * into a lone surrogate.
 */
internal object LabelSanitizer {

    /** Maximum label length, in Unicode code points. */
    const val MAX_CODE_POINTS = 100

    private val WHITESPACE = Regex("\\s+")

    fun sanitize(raw: String): String {
        val visible = buildString(raw.length) {
            var index = 0
            while (index < raw.length) {
                val codePoint = raw.codePointAt(index)
                when {
                    Character.isWhitespace(codePoint) -> append(' ')
                    isRenderable(codePoint) -> appendCodePoint(codePoint)
                }
                index += Character.charCount(codePoint)
            }
        }
        return truncate(visible.trim().replace(WHITESPACE, " "))
    }

    private fun isRenderable(codePoint: Int): Boolean {
        val type = Character.getType(codePoint)
        return !Character.isISOControl(codePoint) &&
            type != Character.FORMAT.toInt() &&
            type != Character.SURROGATE.toInt()
    }

    private fun truncate(value: String): String {
        if (value.codePointCount(0, value.length) <= MAX_CODE_POINTS) {
            return value
        }
        return value.substring(0, value.offsetByCodePoints(0, MAX_CODE_POINTS))
    }
}
