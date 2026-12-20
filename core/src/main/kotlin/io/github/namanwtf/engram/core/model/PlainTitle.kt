package io.github.namanwtf.engram.core.model

import io.github.namanwtf.engram.core.extract.SecretWords

/**
 * The plain title of a capture until Atom writes one (D418): its first line, cut, with no rule deciding what matters in it. The
 * capture's own text, else the text read from its pictures (a screenshot is named by what it says). A line that would show a one-time
 * or login code is the secret title instead (D411). Empty when the person wrote a title of their own (theirs is shown) or the capture
 * has no words.
 */
object PlainTitle {
    /** The longest plain title, in characters (the rules' titles were as long). */
    const val MAX = 60

    private val SPACES = Regex("""\s+""")

    fun of(item: Item): String {
        if (item.title.isNotBlank()) return ""
        val body = item.text.trim().ifEmpty { item.recognized.filter { it.text.isNotBlank() }.joinToString("\n") { it.text }.trim() }
        val line = body.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }?.replace(SPACES, " ") ?: return ""
        val shown = SecretWords.titleFrom(line, body)
        return if (shown == line) cut(line) else shown
    }

    /** [line] cut to [MAX] characters, at a space when there is one in the second half, with an ellipsis; never inside a code point. */
    internal fun cut(line: String): String {
        if (line.codePointCount(0, line.length) <= MAX) return line
        val end = line.offsetByCodePoints(0, MAX - 1)
        val space = line.lastIndexOf(' ', end)
        val at = if (space >= end / 2) space else end
        return line.substring(0, at).trimEnd() + "…"
    }
}
