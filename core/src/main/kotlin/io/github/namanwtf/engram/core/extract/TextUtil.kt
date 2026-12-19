package io.github.namanwtf.engram.core.extract

/** A half-open character range into the analysed text. */
internal data class Span(val start: Int, val end: Int) {
    val length: Int get() = end - start
    fun overlaps(o: Span): Boolean = start < o.end && o.start < end
}

/** Regex building blocks shared by the rule files. */
internal object Rx {
    /** Not preceded / followed by a letter, combining mark or digit (works for Devanagari, unlike `\b`). */
    const val LB = """(?<![\p{L}\p{M}\p{N}])"""
    const val RB = """(?![\p{L}\p{M}\p{N}])"""
    /** An ASCII or Devanagari digit. */
    const val D = "[0-9०-९]"

    fun intOf(s: String): Int {
        var n = 0
        for (c in s) {
            val d = Character.digit(c, 10)
            if (d < 0) return -1
            n = n * 10 + d
            if (n > 1_000_000_000) return -1
        }
        return n
    }
}

/**
 * Text that is not the writer's own prose is blanked out (same length, so offsets stay valid) before any rule looks at it:
 *  - URLs and e-mail / UPI addresses carry '?', '.', digits and dates that are not prose;
 *  - quoted replies: lines starting with '>', everything after "On ... wrote:", after "-----Original Message-----" and
 *    after an Outlook style "From: ... / Sent: ..." header block (a Gmail "Forwarded message" block is kept: that is
 *    content someone chose to pass on);
 *  - Unicode space separators (no-break space, narrow no-break space, thin space, ideographic space ...) become plain
 *    spaces, because `\s` does not match them ("10:30\u202FPM").
 */
internal object Masking {
    private val URL = Regex("""(?i)(?<![\p{L}\p{N}])(?:https?://|www\.)[^\s<>"]+""")
    private val ADDRESS = Regex("""(?<![A-Za-z0-9_.+-])[A-Za-z0-9_.+-]+@[A-Za-z0-9_-]+(?:\.[A-Za-z0-9_-]+)*""")
    private const val TRAILING = ".,;:!?)]}'\"”’"

    private val QUOTED_LINE = Regex("""(?m)^[ \t]*>.*$""")
    private val WROTE = Regex("""(?m)^[ \t]*On[ \t][^\n]{3,200}(?:\n[^\n]{0,120})?[ \t\r\n]{0,6}wrote:""")
    private val ORIGINAL = Regex("""(?mi)^[ \t]*-{2,}[ \t]*original[ \t]+message[ \t]*-{2,}[ \t]*$""")
    private val FROM_BLOCK = Regex("""(?m)^[ \t]*From:[^\n]{0,200}\n(?:[ \t]*(?:Sent|Date|To|Cc|Subject)[ \t]*:[^\n]{0,300}\n){0,3}?[ \t]*Sent[ \t]*:""")

    fun mask(text: String): String {
        if (text.isEmpty()) return text
        val sb = StringBuilder(text)
        for (i in sb.indices) {
            val c = sb[i]
            if (c != ' ' && Character.getType(c) == Character.SPACE_SEPARATOR.toInt()) sb[i] = ' '
        }
        val spaced = sb.toString()
        blankFrom(sb, spaced, ORIGINAL)
        blankFrom(sb, spaced, WROTE)
        blankFrom(sb, spaced, FROM_BLOCK)
        for (m in QUOTED_LINE.findAll(g(spaced))) blank(sb, m.range.first, m.range.last + 1)
        val prose = sb.toString()
        for (m in URL.findAll(g(prose))) {
            var e = m.range.last + 1
            while (e > m.range.first && prose[e - 1] in TRAILING) e--
            blank(sb, m.range.first, e)
        }
        for (m in ADDRESS.findAll(g(prose))) blank(sb, m.range.first, m.range.last + 1)
        return sb.toString()
    }

    /**
     * Where the quoted tail of [text] starts ("On ... wrote:", "-----Original Message-----", an Outlook header block), or the text's
     * length when there is none. Lines starting with '>' are quoted wherever they are ([isQuotedLine]).
     */
    fun quoteStart(text: String): Int =
        listOf(ORIGINAL, WROTE, FROM_BLOCK).mapNotNull { it.find(g(text))?.range?.first }.minOrNull() ?: text.length

    /** Whether [line] is a quoted line of a reply ("> ..."). */
    fun isQuotedLine(line: String): Boolean = QUOTED_LINE.matches(line)

    /** Blanks everything from the first match of [re] to the end of the text. */
    private fun blankFrom(sb: StringBuilder, text: String, re: Regex) {
        val m = re.find(g(text)) ?: return
        blank(sb, m.range.first, sb.length)
    }

    private fun blank(sb: StringBuilder, from: Int, to: Int) {
        for (i in from until to) if (sb[i] != '\n') sb[i] = ' '
    }
}

/** Splits (masked) text into sentence spans: newline, '.', '!', '?', danda; common abbreviations do not end a sentence. */
internal object Sentences {
    private val ABBREVIATIONS = setOf(
        "dr", "mr", "mrs", "ms", "prof", "sr", "jr", "st", "no", "vs", "etc", "approx", "rs", "re", "inc", "ltd", "pvt",
        "co", "corp", "mt", "ft", "fig", "dept", "est", "govt", "sh", "smt", "ref", "tel", "ph", "apt", "rd",
    )
    private const val CLOSERS = ")]}\"'”’»"

    fun split(s: String): List<Span> {
        val out = ArrayList<Span>()
        val n = s.length
        var start = -1
        var i = 0
        fun close(end: Int) {
            if (start >= 0) {
                var e = end
                while (e > start && s[e - 1].isWhitespace()) e--
                if (e > start) out.add(Span(start, e))
            }
            start = -1
        }
        while (i < n) {
            val c = s[i]
            if (start < 0) {
                if (c.isWhitespace()) { i++; continue }
                start = i
            }
            if (c == '\n' || c == '\r') { close(i); i++; continue }
            if (c == '.' || c == '!' || c == '?' || c == '।' || c == '…' || c == '？' || c == '؟') {
                var j = i
                while (j < n && isTerminator(s[j])) j++
                var k = j
                while (k < n && s[k] in CLOSERS) k++
                val dotsOnly = (i until j).all { s[it] == '.' || s[it] == '…' }
                var boundary = when {
                    k >= n -> true
                    s[k].isWhitespace() -> true
                    dotsOnly -> false
                    else -> !Character.isLetterOrDigit(s[k])
                }
                if (boundary && dotsOnly && j - i == 1 && s[i] == '.' && isAbbreviation(s, i)) boundary = false
                if (boundary) { close(k); i = k } else i = j
                continue
            }
            i++
        }
        close(n)
        return out
    }

    private fun isTerminator(c: Char) =
        c == '.' || c == '!' || c == '?' || c == '।' || c == '…' || c == '？' || c == '؟'

    private fun isAbbreviation(s: String, dot: Int): Boolean {
        var b = dot
        while (b > 0 && (s[b - 1].isLetter() || s[b - 1] == '.')) b--
        val token = s.substring(b, dot)
        if (token.isEmpty()) return false
        if (token.contains('.')) return true
        if (token.length == 1) return true
        return token.lowercase(java.util.Locale.ROOT) in ABBREVIATIONS
    }

    /** Index of the sentence containing [pos], or -1. */
    fun indexAt(spans: List<Span>, pos: Int): Int {
        var lo = 0
        var hi = spans.size - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val sp = spans[mid]
            when {
                pos < sp.start -> hi = mid - 1
                pos >= sp.end -> lo = mid + 1
                else -> return mid
            }
        }
        return -1
    }

    /** End of the sentence content without trailing punctuation, quotes, brackets and emoji. */
    fun contentEnd(text: String, start: Int, end: Int): Int {
        var e = end
        while (e > start) {
            val c = text[e - 1]
            if (Character.isLowSurrogate(c) && e - 2 >= start) {
                if (Character.isLetterOrDigit(text.codePointAt(e - 2))) break
                e -= 2
            } else if (Character.isLetterOrDigit(c) || Character.getType(c) == Character.NON_SPACING_MARK.toInt() ||
                Character.getType(c) == Character.COMBINING_SPACING_MARK.toInt() || c == ')'
            ) {
                break
            } else e--
        }
        return e
    }
}
