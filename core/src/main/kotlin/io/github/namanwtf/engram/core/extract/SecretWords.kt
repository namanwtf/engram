package io.github.namanwtf.engram.core.extract

/**
 * The words that make a code secret (D317): a one-time password, a login, security or authentication code, and the warning that comes
 * with one ("do not share it", "शेयर न करें", "share mat karo"). One list, used by the deadline rules (no to-do, title or line from such
 * a code), the digest (no line holding the code) and the sensitivity rules (the capture is marked sensitive).
 *
 * Three kinds of word:
 *  - strong: only ever come with a secret ("OTP", "verification code", "security code", "password", "login code", "2FA");
 *  - the warning: "don't share it / this / the code / your OTP" and the Hindi and Hinglish forms. It does not count in a coupon's
 *    text ("use code", "coupon", "promo", "voucher", "% off", "cashback") with no strong word, since shops say it of their codes;
 *  - weak: "verify", "login", "sign in", "security", "auth", "PIN": secret only in the same sentence as a code.
 *
 * A code is 4 to 10 capitals and digits with at least one digit ("482913", "AB12CD"), or digits or capitals in groups ("482-913",
 * "123 456", "AB12-CD34"). A year (19xx, 20xx) is not one, nor an amount ("Rs 15000"), nor, beside a weak word only, the six digits of
 * a postal PIN ("PIN 560001", "Pincode: 560001").
 */
object SecretWords {
    private val IC = RegexOption.IGNORE_CASE

    /** Words that only come with a secret code. */
    private const val STRONG =
        """otp|one[\s-]?time\s+(?:password|passcode|code|pin)|verification\s+code|security\s+(?:code|pin)|passcode|password|""" +
            """(?:login|log[\s-]?in|sign[\s-]?in|auth|authentication|access|2fa|two[\s-]?factor)\s+code|2fa|two[\s-]?factor|ओटीपी|पासवर्ड"""

    /** "Don't share it": in English only when what is not to be shared is the code ("the party photos" is not). */
    private const val WARN =
        """(?:do\s+not|don['’]?t|never)\s+share\s+(?:[\p{L}\p{N}]+\s+){0,2}?(?:it|this|that|code|otp|pin|password)|""" +
            """(?:शेयर|साझा)\s+न\s+(?:करें|करे|करो)|""" +
            """share\s+(?:mat|na|nahi|nahin)\s+kar\w*|kisi\s+ko\s+(?:mat|na)\s+(?:batao|bataye\w*|bataiye|bataen|share\s+kar\w*)"""

    /** Secret only beside a code in the same sentence. */
    private const val WEAK = """verification|verify|login|log[\s-]?in|sign[\s-]?in|security|auth|authentication|pin"""

    /** A shop's code: the warning alone does not make it secret. */
    private const val COUPON = """use\s+(?:the\s+)?code|coupon|promo(?:\s*code)?|voucher|discount|cashback|cash\s+back|कूपन"""

    private fun words(alts: String) = Regex("""(?<![\p{L}\p{M}])(?:$alts)(?![\p{L}\p{M}])""", IC)
    private val STRONG_RE = words(STRONG)
    private val WARN_RE = words(WARN)
    private val WEAK_RE = words(WEAK)
    private val COUPON_RE = Regex("""(?<![\p{L}\p{M}])(?:$COUPON)(?![\p{L}\p{M}])|\d\s?%\s?off(?![\p{L}])""", IC)

    /** A code: capitals and digits with a digit, alone or in groups. Years, amounts and postal PINs are taken out by [tokens]. */
    private val TOKEN = Regex(
        """(?<![\p{L}\p{N}])(?:\d{3,4}[-\s]\d{3,4}|(?=[A-Z0-9-]*[0-9])[A-Z0-9]{2,5}(?:-[A-Z0-9]{2,5})+|(?=[A-Z]*[0-9])[A-Z0-9]{4,10})(?![\p{L}\p{N}])""",
    )
    private val YEAR = Regex("""(?:19|20)\d\d""")
    private val MONEY_BEFORE = Regex("""(?:rs\.?|inr|₹|\$|usd|eur|€|£|रु\.?|रुपये)\s{0,2}$""", IC)
    /** "PIN 560001", "Pin code: 560001", "Pincode 560001": an address. */
    private val POSTAL_BEFORE = Regex("""(?<![\p{L}])(?:pin\s*code|pincode|pin)\s{0,2}(?:no\.?|number)?\s{0,2}[:.\-]?\s{0,2}$""", IC)

    /** Below this length the words and the code may be anywhere in the text: such a message is about the code alone. */
    private const val SHORT = 300
    /** In a longer text, how close (same line) a strong word or the warning must be to the code. */
    private const val REACH = 60

    /** Whether [s] holds a code; a postal PIN counts only when [postal] is false. */
    private fun hasToken(s: CharSequence, postal: Boolean = true): Boolean = TOKEN.findAll(s).any { m ->
        val before = s.subSequence(maxOf(0, m.range.first - 20), m.range.first)
        when {
            YEAR.matches(m.value) -> false
            MONEY_BEFORE.containsMatchIn(before) -> false
            postal && m.value.length == 6 && m.value.all(Char::isDigit) && POSTAL_BEFORE.containsMatchIn(before) -> false
            else -> true
        }
    }

    /** A coupon's text with no strong word: "Use code FLAT500 ... Don't share this code with others" is still a coupon. */
    private fun couponOnly(s: CharSequence) = COUPON_RE.containsMatchIn(s) && !STRONG_RE.containsMatchIn(s)

    /** A weak word in the same sentence as a code ("Use code K9F2XQ to sign in."). */
    private fun weakWithCode(s: CharSequence): Boolean = sentencesOf(s).any { WEAK_RE.containsMatchIn(it) && hasToken(it) }

    private fun sentencesOf(s: CharSequence): List<CharSequence> {
        val out = ArrayList<CharSequence>()
        var from = 0
        for (i in s.indices) {
            val c = s[i]
            val end = c == '\n' || c == '।' || c == '!' || c == '?' || (c == '.' && (i + 1 == s.length || s[i + 1].isWhitespace()))
            if (end) { if (i > from) out.add(s.subSequence(from, i)); from = i + 1 }
        }
        if (from < s.length) out.add(s.subSequence(from, s.length))
        return out
    }

    /**
     * The text speaks of a secret: a strong word, the warning (not in a coupon's words with no strong word), or a weak word in the same
     * sentence as a code. A date or a coupon never makes a deadline from such words around it ("Security deposit of Rs 20,000 is due by
     * 20 Dec" and an address with "PIN 560001" are not such words), and in such a text no line holding a code is shown ([hides]).
     */
    fun speaksOfSecret(s: CharSequence): Boolean =
        STRONG_RE.containsMatchIn(s) || (WARN_RE.containsMatchIn(s) && !couponOnly(s)) || weakWithCode(s)

    /**
     * A line never shown as a title or a summary line: one holding a code in a text that [speaksOfSecret] ([secretText]), or one that
     * holds a code beside a secret word itself.
     */
    fun hides(line: CharSequence, secretText: Boolean): Boolean =
        hasToken(line) && (secretText || STRONG_RE.containsMatchIn(line) || (WARN_RE.containsMatchIn(line) && !couponOnly(line)) || WEAK_RE.containsMatchIn(line))

    /**
     * The text holds a secret code: a strong word or the warning with a code near it (anywhere in a short text; in a longer one within
     * [REACH] characters on the same line), or a weak word in the same sentence as a code. The warning does not count in a coupon's
     * text with no strong word.
     */
    fun hasSecretCode(text: CharSequence): Boolean {
        val short = text.length < SHORT
        fun near(re: Regex) = re.findAll(text).any { m ->
            hasToken(if (short) text else sameLine(text, m.range.first, m.range.last + 1, REACH), postal = false)
        }
        if (near(STRONG_RE) || weakWithCode(text)) return true
        if (couponOnly(text)) return false
        return near(WARN_RE)
    }

    /** Up to [reach] characters either side of [from]..[to], not crossing a line break. */
    private fun sameLine(text: CharSequence, from: Int, to: Int, reach: Int): CharSequence {
        var s = from
        while (s > 0 && from - s < reach && text[s - 1] != '\n') s--
        var e = to
        while (e < text.length && e - to < reach && text[e] != '\n') e++
        return text.subSequence(s, e)
    }
}
