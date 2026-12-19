package io.github.namanwtf.engram.core.extract

/**
 * The words that make a code secret (D317): a one-time password, a login, security or authentication code, and the warning that comes
 * with one ("do not share it", "शेयर न करें", "share mat karo"). One list, used by the deadline rules (no to-do, title or line from such
 * a code), the digest (no line holding the code) and the sensitivity rules (the capture is marked sensitive).
 *
 * Three kinds of word:
 *  - strong: only ever come with a secret ("OTP", "verification code", "security code", "password", "login code", "2FA", a PIN that is
 *    someone's or a card's: "your PIN", "ATM / card / debit / credit / UPI / SIM / phone / bank / locker / door PIN"), a PIN or a
 *    password given ("PIN is 4821", "PIN: 4821", "Password: Hunter22", "PIN is 1947": a year right after the word counts), and the
 *    phrasings "use / enter / type <code> to sign in / log in / verify", "<code> is your code / OTP / PIN" and "<code> is the code /
 *    OTP / PIN to / for ...". "Your code is <code>" alone is not strong: a shop says it of a coupon;
 *  - the warning: "don't share / give / tell / send / forward it / this / the code / your OTP" and the Hindi and Hinglish forms. It
 *    does not count in a coupon's text ("use code", "coupon", "promo", "voucher", "% off", "cashback") with no strong word, since shops
 *    say it of their codes;
 *  - weak: "verify", "login", "sign in", "security", "auth", "PIN" alone. They never make a text secret or titled as a code, and
 *    never stop a deadline: they only keep a line where one is followed at once by a code ("login: AB12CD", "verify with 482913") from being a
 *    title or a summary line. "Security will keep the parcel for flat 1204" and "Login to the portal and submit form 1099" are not
 *    secrets.
 *
 * A code is 4 to 10 capitals and digits with at least one digit ("482913", "AB12CD"), or digits or capitals in groups ("482-913",
 * "123 456", "AB12-CD34"). A year (19xx, 20xx) is not one, nor an amount after a currency ("Rs 15000"). Not a code: letters only
 * ("QWERTY").
 */
object SecretWords {
    private val IC = RegexOption.IGNORE_CASE

    /** Words that only come with a secret code. */
    private const val STRONG =
        """otp|one[\s-]?time\s+(?:password|passcode|code|pin)|verification\s+code|security\s+(?:code|pin)|passcode|password|""" +
            """(?:login|log[\s-]?in|sign[\s-]?in|auth|authentication|access|2fa|two[\s-]?factor)\s+code|2fa|two[\s-]?factor|ओटीपी|पासवर्ड|""" +
            // a PIN said to be someone's or a card's: "your PIN", "ATM PIN", "UPI PIN", "Mom's phone PIN", "debit card PIN"
            """(?:your|atm|card|debit|credit|upi|sim|phone|bank|locker|door)\s+pin"""

    /** "Don't share it": in English only when what is not to be shared or given is the code ("the party photos" is not). */
    private const val WARN =
        """(?:do\s+not|don['’]?t|never)\s+(?:share|give|tell|send|forward)\s+(?:[\p{L}\p{N}]+\s+){0,2}?(?:it|this|that|code|otp|pin|password)|""" +
            """(?:शेयर|साझा)\s+न\s+(?:करें|करे|करो)|""" +
            """share\s+(?:mat|na|nahi|nahin)\s+kar[\p{L}\p{M}\p{N}_]*|kisi\s+ko\s+(?:mat|na)\s+(?:batao|bataye[\p{L}\p{M}\p{N}_]*|bataiye|bataen|share\s+kar[\p{L}\p{M}\p{N}_]*)"""

    /** Only beside a code, and only to keep that line out of a title or a summary. */
    private const val WEAK = """verification|verify|login|log[\s-]?in|sign[\s-]?in|security|auth|authentication|pin"""

    /** A shop's code: the warning alone does not make it secret. */
    private const val COUPON = """use\s+(?:the\s+)?code|coupon|promo(?:\s*code)?|voucher|discount|cashback|cash\s+back|कूपन"""

    /** A code inside a phrase: as [TOKEN], with no year. Its digits are of any script ("४८२९१३"), its year ASCII (D411). */
    private const val CODE =
        """(?<![\p{L}\p{N}])(?!(?:19|20)[0-9]{2}(?![\p{L}\p{N}]))(?:\p{Nd}{3,4}[-\s]\p{Nd}{3,4}|(?=[A-Z\p{Nd}-]*\p{Nd})[A-Z\p{Nd}]{2,5}(?:-[A-Z\p{Nd}]{2,5})+|(?=[A-Z\p{Nd}]*\p{Nd})[A-Z\p{Nd}]{4,10})(?![\p{L}\p{N}])"""

    /** One character of a password written out. */
    private const val PW = """[\p{L}\p{N}@#$%&*!._\-]"""

    /** "Use 482910 to log in", "enter code K9F2XQ to sign in", "482910 is your Instagram code". */
    private val PHRASE = Regex(
        """(?<![\p{L}])(?:use|enter|type)\s+(?:the\s+|this\s+)?(?:code|otp|pin)?\s*[:\-]?\s*$CODE\s+(?:to|for)\s+(?:sign[\s-]?in|log[\s-]?in|login|verify|verification)(?![\p{L}])|""" +
            """$CODE\s+is\s+your\s+(?:[\p{L}\p{N}]+\s+){0,2}?(?:code|otp|pin)(?![\p{L}])|""" +
            """$CODE\s+is\s+the\s+(?:[\p{L}\p{N}]+\s+){0,2}?(?:code|otp|pin)\s+(?:to|for)(?![\p{L}])""",
        IC,
    )

    /**
     * A PIN or password given: "PIN is 4821", "PIN: 4821", "PIN 482913", "Set the PIN to 482913", "PIN changed to 7731", "password =
     * AB12CD", "Password: Hunter22", "password for the wifi is AB12CD", "PIN is 1947" (a year right after the word is the PIN). A PIN
     * of six digits on an address's line is its postal code ([postal]).
     */
    private val GIVEN = Regex(
        """(?<![\p{L}\p{M}])(?:pin|password|passcode|पासवर्ड)(?![\p{L}\p{M}])""" +
            """\s{0,2}(?:(?:for\s+(?:[\p{L}\p{N}'’]+\s+){1,3}?)?is\s+|[:\-=]\s{0,2}|(?:(?:set|changed)\s+)?to\s+)?(?:$CODE|(?:19|20)\p{Nd}{2}(?![\p{L}\p{N}]))""",
        IC,
    )

    /**
     * A password of up to 20 letters, digits and symbols after "password:" or "password is", with a digit (or after the colon, a
     * symbol) in it: "Wifi password: HOME2026guest", not "Password: reset link sent to your email".
     */
    private val PASSWORD = Regex(
        """(?<![\p{L}\p{M}])(?:password|passcode|पासवर्ड)(?![\p{L}\p{M}])\s{0,2}(?:[:=]\s{0,2}(?=$PW*[\p{Nd}@#$%&*!_\-])$PW{4,20}|""" +
            """(?:for\s+(?:[\p{L}\p{N}'’]+\s+){1,3}?)?is\s+(?=$PW*\p{Nd})$PW{4,20})(?![\p{L}\p{N}])""",
        IC,
    )

    /** The word PIN, and what shows that a PIN with six digits after it is an address's postal code. */
    private val PIN_WORD = Regex("""(?<![\p{L}\p{M}])pin(?![\p{L}\p{M}])""", IC)
    private val POSTAL_AFTER = Regex("""^\s{0,2}[:.#\-–]?\s{0,2}[1-8][0-9]{5}(?![\p{L}\p{N}])""")
    private val PIN_CODE_AFTER = Regex("""^\s*code(?![\p{L}])[^\n\p{Nd}]{0,30}[1-8][0-9]{5}(?!\p{Nd})""", IC)
    private val ADDRESS_WORD = Regex(
        """(?<![\p{L}\p{N}])(?:address|road|rd|street|nagar|colony|sector|lane|marg|city|district|deliver[A-Za-z0-9_]*|ship[A-Za-z0-9_]*)(?![\p{L}])""", IC,
    )
    /** A bank's line is never an address's, whatever else is on it: "State Bank PIN 482913", "HDFC Bank, PIN 482913". */
    private val BANK_WORD = Regex(
        """(?<![\p{L}\p{N}])(?:bank[\p{L}\p{M}\p{N}_]*|sbi|hdfc|icici|axis|kotak|upi|net[\s-]?banking|atm|card)(?![\p{L}])""", IC,
    )
    /** Nor is the line of a thing with a PIN: "Mom's phone, PIN 482913", "Gym locker - PIN 482913", "Home wifi, PIN 482913". */
    private val THING_WORD = Regex(
        """(?<![\p{L}\p{N}])(?:phone|mobile|locker|door|lock|safe|wi-?fi|sim|laptop|app)s?(?![\p{L}])""", IC,
    )
    /**
     * A house number said as one: "Flat 4", "House no. 12", "Plot 7", "H.No 12". A number opening the line is not one ("2 Factor PIN
     * 482913", "5 Dec: PIN 482913"); "12 MG Road" is an address by its road.
     */
    private val HOUSE = Regex("""(?<![\p{L}\p{N}])(?:flat|house|plot|h\.?\s?no\.?)\s*(?:no\.?)?\s*[:#\-]?\s*[0-9]+""", IC)

    /**
     * The PIN at [at] (the word, three letters) is an address's: "PIN code" with six digits within 30 characters, or six digits right
     * after it (the first 1 to 8) on a line that shows an address: an address word or a house number earlier on the line ("Delivery
     * to 12 MG Road, Bengaluru PIN 560001", "Ship to Flat 4, Andheri East, Mumbai - PIN 400069"), and no bank's word or word of a
     * thing with a PIN anywhere on it. A comma or a dash before the word is not enough: "PIN: 482913" alone, under "Netbanking", on a
     * bank's line ("HDFC Bank, PIN 482913") or a thing's ("Gym locker - PIN 482913"), and "Mumbai - PIN 400069" alone, are a PIN.
     */
    private fun postal(text: CharSequence, at: Int): Boolean {
        val after = text.subSequence(at + 3, minOf(text.length, at + 3 + 60))
        if (PIN_CODE_AFTER.containsMatchIn(after)) return true
        if (!POSTAL_AFTER.containsMatchIn(after)) return false
        val start = text.lastIndexOf('\n', at - 1) + 1
        val end = text.indexOf('\n', at).let { if (it < 0) text.length else it }
        val line = text.subSequence(start, end)
        if (BANK_WORD.containsMatchIn(line) || THING_WORD.containsMatchIn(line)) return false
        val before = text.subSequence(start, at)
        return ADDRESS_WORD.containsMatchIn(before) || HOUSE.containsMatchIn(before)
    }

    private fun given(s: CharSequence) = PASSWORD.containsMatchIn(s) ||
        GIVEN.findAll(s).any { m -> !(m.value.startsWith("pin", ignoreCase = true) && postal(s, m.range.first)) }

    /** The text names a PIN that is not an address's postal code: the sensitivity rules mark it sensitive, the safe side. */
    fun mentionsPin(text: CharSequence): Boolean = PIN_WORD.findAll(text).any { !postal(text, it.range.first) }

    private fun words(alts: String) = Regex("""(?<![\p{L}\p{M}])(?:$alts)(?![\p{L}\p{M}])""", IC)
    private val STRONG_RE = words(STRONG)
    private val WARN_RE = words(WARN)
    private val COUPON_RE = Regex("""(?<![\p{L}\p{M}])(?:$COUPON)(?![\p{L}\p{M}])|[0-9]\s?%\s?off(?![\p{L}])""", IC)
    /** A weak word followed at once by a code: "login: AB12CD", "verify with 482913". */
    private val WEAK_CODE = Regex("""(?<![\p{L}\p{M}])(?:$WEAK)(?![\p{L}\p{M}])\s{0,2}(?:code\s+|no\.?\s*|number\s+|with\s+)?(?:is\s+)?[:\-#]?\s{0,2}$CODE""", IC)

    /** A code: capitals and digits with a digit, alone or in groups. Years and amounts are taken out by [hasToken]. */
    private val TOKEN = Regex(CODE)
    private val MONEY_BEFORE = Regex("""(?:rs\.?|inr|₹|\$|usd|eur|€|£|रु\.?|रुपये)\s{0,2}$""", IC)

    /** Below this length the words and the code may be anywhere in the text: such a message is about the code alone. */
    private const val SHORT = 300
    /** In a longer text, how close (same line) a strong word or the warning must be to the code. */
    private const val REACH = 60

    /** Whether [s] holds a code. */
    private fun hasToken(s: CharSequence): Boolean = TOKEN.findAll(s).any { m ->
        !MONEY_BEFORE.containsMatchIn(s.subSequence(maxOf(0, m.range.first - 20), m.range.first))
    }

    private fun strong(s: CharSequence) = STRONG_RE.containsMatchIn(s) || PHRASE.containsMatchIn(s) || given(s)

    /** A coupon's text with no strong word: "Use code FLAT500 ... Don't share this code with others" is still a coupon. */
    private fun couponOnly(s: CharSequence) = COUPON_RE.containsMatchIn(s) && !strong(s)

    /**
     * The text speaks of a secret: a strong word or phrase, or the warning (not in a coupon's words with no strong word). A date or a
     * coupon never makes a deadline from such words around it, and in such a text no line holding a code is shown ([hides]).
     */
    fun speaksOfSecret(s: CharSequence): Boolean = strong(s) || (WARN_RE.containsMatchIn(s) && !couponOnly(s))

    /**
     * A line never shown as a title or a summary line: one holding a code in a text that [speaksOfSecret] ([secretText]), one that
     * holds a code beside a strong word or the warning, one where a weak word is followed at once by a code ("login: AB12CD"), or one
     * giving a PIN or a password ("Mom's phone PIN is 1947").
     */
    fun hides(line: CharSequence, secretText: Boolean): Boolean =
        (hasToken(line) && (secretText || speaksOfSecret(line))) || WEAK_CODE.containsMatchIn(line) || given(line)

    /**
     * The text holds a secret code: a strong phrase, or a strong word or the warning with a code near it (anywhere in a short text; in
     * a longer one within [REACH] characters on the same line). The warning does not count in a coupon's text with no strong word.
     * Weak words never count.
     */
    fun hasSecretCode(text: CharSequence): Boolean {
        val short = text.length < SHORT
        fun near(re: Regex) = re.findAll(text).any { m ->
            hasToken(if (short) text else sameLine(text, m.range.first, m.range.last + 1, REACH))
        }
        if (PHRASE.containsMatchIn(text) || given(text) || near(STRONG_RE)) return true
        if (couponOnly(text)) return false
        return near(WARN_RE)
    }

    /**
     * [line], cut from [text] to stand for it as a title where the rules made none (a list's first line, the brief, "Not important",
     * the screenshots to clear): the secret title instead when it would show a code ([hides], D411).
     */
    fun titleFrom(line: String, text: CharSequence): String =
        if (line.isNotBlank() && hides(line, speaksOfSecret(text))) GistRules.secretTitle(text) else line

    /** [line], cut from [text] to be shown under a title or as a search's snippet: nothing when it would show a code (D411). */
    fun lineFrom(line: String, text: CharSequence): String = if (line.isNotBlank() && hides(line, speaksOfSecret(text))) "" else line

    /** Up to [reach] characters either side of [from]..[to], not crossing a line break. */
    private fun sameLine(text: CharSequence, from: Int, to: Int, reach: Int): CharSequence {
        var s = from
        while (s > 0 && from - s < reach && text[s - 1] != '\n') s--
        var e = to
        while (e < text.length && e - to < reach && text[e] != '\n') e++
        return text.subSequence(s, e)
    }
}
