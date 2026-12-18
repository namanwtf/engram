package io.github.namanwtf.engram.core.extract

/**
 * The words that make a code secret (D317): a one-time password, a login, security or authentication code, and the warning that comes
 * with one ("do not share", "शेयर न करें", "share mat karo"). One list, used by the deadline rules (no to-do, title or line from such
 * a code), the digest (no line holding the code) and the sensitivity rules (the capture is marked sensitive).
 */
object SecretWords {
    private val IC = RegexOption.IGNORE_CASE

    /** Words that only come with a secret code. */
    private const val STRONG =
        """otp|one[\s-]?time\s+(?:password|passcode|code|pin)|verification\s+code|security\s+code|passcode|password|""" +
            """(?:login|log[\s-]?in|sign[\s-]?in|auth|authentication|access|2fa|two[\s-]?factor)\s+code|2fa|two[\s-]?factor|""" +
            """(?:do\s+not|don['’]?t|never)\s+share|ओटीपी|पासवर्ड|(?:शेयर|साझा)\s+न\s+(?:करें|करे|करो)|""" +
            """share\s+(?:mat|na|nahi|nahin)\s+kar\w*|kisi\s+ko\s+(?:mat|na)\s+(?:batao|bataye\w*|bataiye|bataen|share\s+kar\w*)"""

    /** For a line beside a code: a line about a login or security that holds a code is not shown. */
    private const val LINE = """$STRONG|verification|verify|login|log[\s-]?in|sign[\s-]?in|security|auth|authentication|access\s+code"""

    /** Wider, for a code's own sentence: also "pin", so a sentence with a PIN holds no coupon. */
    private const val WIDE = """$LINE|pin"""

    private val STRONG_RE = Regex("""(?<![\p{L}\p{M}])(?:$STRONG)(?![\p{L}\p{M}])""", IC)
    private val LINE_RE = Regex("""(?<![\p{L}\p{M}])(?:$LINE)(?![\p{L}\p{M}])""", IC)
    private val WIDE_RE = Regex("""(?<![\p{L}\p{M}])(?:$WIDE)(?![\p{L}\p{M}])""", IC)

    /** A code as such messages write it: 4 to 10 capitals and digits with at least one digit ("482913", "AB12CD", "X7K2P9"). */
    private val TOKEN = Regex("""(?<![\p{L}\p{N}])(?=[A-Z]*[0-9])[A-Z0-9]{4,10}(?![\p{L}\p{N}])""")

    /** A secret word, the wide list: what keeps a code's sentence from being a deadline or a coupon. */
    fun inSentence(s: CharSequence): Boolean = WIDE_RE.containsMatchIn(s)

    /** A line that holds a code and a secret word: never a title or a line of the summary. */
    fun isSecretLine(line: CharSequence): Boolean = TOKEN.containsMatchIn(line) && LINE_RE.containsMatchIn(line)

    /**
     * The text holds a secret code: one of the strong words with a code within 60 characters of it on the same line, either side
     * ("Your login code is X7K2P9", "AB12CD ... Don't share it").
     */
    fun hasSecretCode(text: CharSequence): Boolean =
        STRONG_RE.findAll(text).any { m -> TOKEN.containsMatchIn(sameLine(text, m.range.first, m.range.last + 1, 60)) }

    /** Up to [reach] characters either side of [from]..[to], not crossing a line break. */
    private fun sameLine(text: CharSequence, from: Int, to: Int, reach: Int): CharSequence {
        var s = from
        while (s > 0 && from - s < reach && text[s - 1] != '\n') s--
        var e = to
        while (e < text.length && e - to < reach && text[e] != '\n') e++
        return text.subSequence(s, e)
    }
}
