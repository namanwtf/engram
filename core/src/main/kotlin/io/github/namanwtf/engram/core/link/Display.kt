package io.github.namanwtf.engram.core.link

/** Text another app controls (its label) made safe to show on the approval screen. */
object LinkDisplay {
    /**
     * [raw] with everything that can hide or reorder what the person reads removed: control characters (line breaks and tabs become a space), line and paragraph separators,
     * and format characters (zero-width characters and the bidirectional overrides and isolates), plus unassigned, private-use and lone
     * surrogate code points. Runs of spaces become one space. Cut to [maxChars] characters (on a code point boundary) with an ellipsis.
     * Returns [fallback] when nothing is left.
     */
    fun safeLabel(raw: String?, fallback: String, maxChars: Int = 40): String {
        if (raw.isNullOrEmpty()) return fallback
        val out = StringBuilder()
        var i = 0
        while (i < raw.length) {
            val cp = raw.codePointAt(i)
            i += Character.charCount(cp)
            if (cp == 0x09 || cp == 0x0A || cp == 0x0B || cp == 0x0C || cp == 0x0D || cp == 0x85) { // line breaks and tabs read as a space
                if (out.isNotEmpty() && out.last() != ' ') out.append(' ')
                continue
            }
            when (Character.getType(cp)) {
                Character.CONTROL.toInt(), Character.FORMAT.toInt(), Character.LINE_SEPARATOR.toInt(), Character.PARAGRAPH_SEPARATOR.toInt(),
                Character.UNASSIGNED.toInt(), Character.PRIVATE_USE.toInt(), Character.SURROGATE.toInt() -> Unit
                Character.SPACE_SEPARATOR.toInt() -> if (out.isNotEmpty() && out.last() != ' ') out.append(' ')
                else -> out.appendCodePoint(cp)
            }
        }
        val s = out.toString().trim()
        if (s.isEmpty()) return fallback
        if (s.codePointCount(0, s.length) <= maxChars) return s
        return s.substring(0, s.offsetByCodePoints(0, maxChars - 1)).trimEnd() + "…"
    }
}
