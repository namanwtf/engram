package io.github.namanwtf.engram.core.extract

/**
 * The words that make a code secret (D317): a one-time password, a login, security or authentication code, and the warning that comes
 * with one ("do not share it", "शेयर न करें", "share mat karo"). One list, used by the deadline rules (no to-do, title or line from such
 * a code), the digest (no line holding the code) and the sensitivity rules (the capture is marked sensitive).
 *
 * Three kinds of word:
 *  - strong: only ever come with a secret ("OTP", "CVV", "MPIN", "verification code", "password", "login code", "2FA", a PIN that is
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

    /*
     * The edges of a word (D411). A Latin word's: no ASCII letter right before or after it, so one written right next to Hindi
     * ("आपकाotp 482913", "OTPहै") or to its code ("OTP482913") still counts, and "hotpot" holds no OTP. A Hindi word's: no Devanagari
     * letter or sign, so Latin or digits glued on ("पिनhunter22") leave it a word. The acronyms (OTP, CVV, CVC, MPIN, UPI PIN, PIN)
     * also count in capitals glued to a lower-case word or to Hindi ("YourOTP is 482913", read text that lost its spaces): read case
     * by case, never after a capital or a digit and never before a small letter ("HOTPOT" no, "OTPs" no); PIN, which starts words
     * ("PINK"), before no letter at all. "ओटीपी" and "पासवर्ड" have no edge: no Hindi word holds them.
     */
    private const val LB = """(?<![A-Za-z])"""
    private const val LA = """(?![A-Za-z])"""
    private const val DB = """(?<![\u0900-\u0963\u0971-\u097F])"""
    private const val DA = """(?![\u0900-\u0963\u0971-\u097F])"""
    private const val ACRONYM = """(?-i:(?<![A-Z0-9])(?:OTP|CVV|CVC|MPIN|UPI\s?PIN)(?![a-z]))"""
    /** The word PIN in any of its forms; all three are three characters long ([postal]). */
    private const val PIN = """${LB}pin$LA|${DB}पिन$DA|(?-i:(?<![A-Z0-9])PIN(?![A-Za-z]))"""

    /** The Latin words for a password. */
    private const val PASSWORD_WORD = """passcode|password|passwd"""
    /**
     * "pwd" in small letters or with only its first letter a capital, as a phone keyboard types it at a line's start ("Pwd: Hunter22"),
     * and only with a value after it ("wifi pwd: Hunter22", "the pwd is hunter22"): in capitals it is the Public Works Department ("PWD
     * office", "PWD Colony") and "PwD" is Persons with Disabilities ("PwD candidates"), so it is no strong word.
     */
    private const val PWD = """$LB(?-i:[Pp]wd)$LA"""

    /** Words that only come with a secret code. */
    private const val STRONG_LATIN =
        """otp|one[\s-]?time\s+(?:password|passcode|code|pin)|verification\s+code|security\s+(?:code|pin)|$PASSWORD_WORD|cvv|cvc|mpin|""" +
            """(?:login|log[\s-]?in|sign[\s-]?in|auth|authentication|access|2fa|two[\s-]?factor)\s+code|2fa|two[\s-]?factor|""" +
            // a PIN said to be someone's or a card's: "your PIN", "ATM PIN", "UPI PIN", "Mom's phone PIN", "debit card PIN"
            """(?:your|atm|card|debit|credit|upi|sim|phone|bank|locker|door)\s+pin"""
    private const val STRONG = """$LB(?:$STRONG_LATIN)$LA|ओटीपी|पासवर्ड|$ACRONYM"""

    /** "Don't share it": in English only when what is not to be shared or given is the code ("the party photos" is not). */
    private const val WARN_LATIN =
        """(?:do\s+not|don['’]?t|never)\s+(?:share|give|tell|send|forward)\s+(?:[\p{L}\p{N}]+\s+){0,2}?(?:it|this|that|code|otp|pin|password)|""" +
            """share\s+(?:mat|na|nahi|nahin)\s+kar[\p{L}\p{M}\p{N}_]*|kisi\s+ko\s+(?:mat|na)\s+(?:batao|bataye[\p{L}\p{M}\p{N}_]*|bataiye|bataen|share\s+kar[\p{L}\p{M}\p{N}_]*)"""
    private const val WARN = """$LB(?:$WARN_LATIN)$LA|$DB(?:शेयर|साझा)\s+न\s+(?:करें|करे|करो)$DA"""

    /** Only beside a code, and only to keep that line out of a title or a summary. */
    private const val WEAK = """$LB(?:verification|verify|login|log[\s-]?in|sign[\s-]?in|security|auth|authentication)$LA|$PIN"""

    /** A shop's code: the warning alone does not make it secret. */
    private const val COUPON = """use\s+(?:the\s+)?code|coupon|promo(?:\s*code)?|voucher|discount|cashback|cash\s+back|कूपन"""

    /** A code inside a phrase: as [TOKEN], with no year. Its digits are of any script ("४८२९१३"), its year ASCII (D411). */
    private const val CODE =
        """(?<![\p{L}\p{N}])(?!(?:19|20)[0-9]{2}(?![\p{L}\p{N}]))(?:\p{Nd}{3,4}[-\s]\p{Nd}{3,4}|(?=[A-Z\p{Nd}-]*\p{Nd})[A-Z\p{Nd}]{2,5}(?:-[A-Z\p{Nd}]{2,5})+|(?=[A-Z\p{Nd}]*\p{Nd})[A-Z\p{Nd}]{4,10})(?![\p{L}\p{N}])"""

    /** One character of a password written out. */
    private const val PW = """[\p{L}\p{N}@#$%&*!._\-]"""

    /** "Use 482910 to log in", "enter code K9F2XQ to sign in", "482910 is your Instagram code". */
    private val PHRASE = Regex(
        """$LB(?:use|enter|type)\s+(?:the\s+|this\s+)?(?:code|otp|pin)?\s*[:\-]?\s*$CODE\s+(?:to|for)\s+(?:sign[\s-]?in|log[\s-]?in|login|verify|verification)$LA|""" +
            """$CODE\s+is\s+your\s+(?:[\p{L}\p{N}]+\s+){0,2}?(?:code|otp|pin)$LA|""" +
            """$CODE\s+is\s+the\s+(?:[\p{L}\p{N}]+\s+){0,2}?(?:code|otp|pin)\s+(?:to|for)$LA""",
        IC,
    )

    /**
     * A PIN or password given: "PIN is 4821", "PIN: 4821", "PIN 482913", "Set the PIN to 482913", "PIN changed to 7731", "password =
     * AB12CD", "Password: Hunter22", "password for the wifi is AB12CD", "PIN is 1947" (a year right after the word is the PIN). A PIN
     * of six digits on an address's line is its postal code ([postal]).
     */
    private val GIVEN = Regex(
        """(?:$PIN|$LB(?:$PASSWORD_WORD)$LA|$PWD|पासवर्ड)""" +
            """\s{0,2}(?:(?:for\s+(?:[\p{L}\p{N}'’]+\s+){1,3}?)?is\s+|[:\-=]\s{0,2}|(?:(?:set|changed)\s+)?to\s+)?(?:$CODE|(?:19|20)\p{Nd}{2}(?![\p{L}\p{N}]))""",
        IC,
    )

    /**
     * A password of up to 20 letters, digits and symbols after "password:" or "password is", with a digit (or after the colon, a
     * symbol) in it: "Wifi password: HOME2026guest", not "Password: reset link sent to your email".
     */
    private val PASSWORD = Regex(
        """(?:$LB(?:$PASSWORD_WORD)$LA|$PWD|पासवर्ड)\s{0,2}(?:[:=]\s{0,2}(?=$PW*[\p{Nd}@#$%&*!_\-])$PW{4,64}|""" +
            """(?:for\s+(?:[\p{L}\p{N}'’]+\s+){1,3}?)?is\s+(?=$PW*\p{Nd})$PW{4,64})(?![\p{L}\p{N}])""",
        IC,
    )

    /**
     * What a secret's word gives in a text that speaks of one, when it is not a code ([CODE]): a value of up to 64 characters with a
     * digit in it right after the word, or after "is", a colon, a comma or a dash: "password Hunter22", "wifi password,
     * HOME2026guest", "पासवर्डhunter22", "PIN is 1947". The value is group 1.
     */
    private val VALUE = Regex(
        """(?:$PIN|$LB(?:$PASSWORD_WORD|otp|code)$LA|$PWD|पासवर्ड|ओटीपी|कोड|$ACRONYM)\s{0,2}(?:is\s+|[:=,\-]\s{0,2})?(?=$PW*\p{Nd})($PW{4,64})(?![\p{L}\p{N}])""",
        IC,
    )

    /**
     * A CVV, an MPIN, an OTP or a PIN of three or four digits given ("CVV 482", "card CVV: 482", "MPIN is 4821"): shorter than a code,
     * but a secret right after its word. Not the first group of digits in groups ("PIN 110 001": [CODE] reads those), nor two digits
     * ("PIN 48"). The PIN in capitals or in Hindi, or "pin" with "is" or a colon after it: a "bowling pin 300" or a map's "pin 500 m
     * away" is none. The value is group 1.
     */
    private val SHORT_SECRET = Regex(
        """(?:$LB(?:cvv|cvc|mpin)$LA|$ACRONYM|${DB}पिन$DA|(?-i:(?<![A-Z0-9])PIN(?![A-Za-z]))|${LB}pin$LA(?=\s{0,2}(?:is\s|[:=\-])))\s{0,2}(?:is\s+|[:=\-]\s{0,2})?(\p{Nd}{3,4})(?![\p{L}\p{N}])(?![-\s]\p{Nd})""", IC,
    )

    /** One character of a value written out in Latin letters, digits of any script and symbols: what [MIXED] is made of. */
    private const val MW = """[A-Za-z\p{Nd}@#$%&*!._\-]"""
    /**
     * In a text that speaks of a secret, a run of 4 to 64 Latin letters, digits and symbols with both a letter and a digit in it,
     * wherever it is ("What's the wifi password? Is it Hunter22?", "Hunter22 or Hunter23"): it is read as the secret's value.
     */
    private val MIXED = Regex("""(?<!$MW)(?=$MW*\p{Nd})(?=$MW*[A-Za-z])$MW{4,64}(?!$MW)""")
    /** Such a run that is an amount, a count, a time or a date, never a value: "Rs500", "10min", "5pm", "2nd", "12Dec", "Dec2026". */
    private val NOT_A_VALUE = Regex(
        """(?:(?:rs\.?|inr|usd)?[\p{Nd},.]+(?:st|nd|rd|th|am|pm|hrs?|hours?|mins?|minutes?|secs?|seconds?|days?|weeks?|months?|years?|yrs?|""" +
            """k|kg|km|gb|mb|g|ml|rs|inr|x)?|(?:\p{Nd}{1,2})?(?:jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[a-z]*\.?(?:\p{Nd}{1,4})?)[.,]?""",
        IC,
    )

    private fun mixed(s: CharSequence): Sequence<MatchResult> = MIXED.findAll(s).filter { !NOT_A_VALUE.matches(it.value) }

    /** The word PIN, and what shows that a PIN with six digits after it is an address's postal code. */
    private val PIN_WORD = Regex(PIN, IC)
    private val POSTAL_AFTER = Regex("""^\s{0,2}[:.#\-–]?\s{0,2}[1-8][0-9]{5}(?![\p{L}\p{N}])""")
    private val PIN_CODE_AFTER = Regex("""^\s*(?:code(?![\p{L}])|कोड$DA)[^\n\p{Nd}]{0,30}[1-8][0-9]{5}(?!\p{Nd})""", IC)
    /** An address's words, in English and in Hindi ("पता: मकान 12, गांधी नगर, जयपुर, पिन: 302001"). */
    private val ADDRESS_WORD = Regex(
        """(?<![\p{L}\p{N}])(?:address|road|rd|street|nagar|colony|sector|lane|marg|city|district|deliver[A-Za-z0-9_]*|ship[A-Za-z0-9_]*)(?![\p{L}])|""" +
            """$DB(?:पता|रोड|नगर|मार्ग|गली|कॉलोनी|कालोनी|सेक्टर|मकान|फ्लैट|प्लॉट|जिला|ज़िला|शहर|मोहल्ला|गांव|गाँव|ग्राम|तहसील|चौक|बाजार|बाज़ार)$DA""",
        IC,
    )
    /** A bank's line is never an address's, whatever else is on it: "State Bank PIN 482913", "HDFC Bank, PIN 482913". */
    private val BANK_WORD = Regex(
        """(?<![\p{L}\p{N}])(?:bank[\p{L}\p{M}\p{N}_]*|sbi|hdfc|icici|axis|kotak|upi|net[\s-]?banking|atm|card)(?![\p{L}])|$DB(?:बैंक|एटीएम|कार्ड)$DA""", IC,
    )
    /** Nor is the line of a thing with a PIN: "Mom's phone, PIN 482913", "Gym locker - PIN 482913", "Home wifi, PIN 482913". */
    private val THING_WORD = Regex(
        """(?<![\p{L}\p{N}])(?:phone|mobile|locker|door|lock|safe|wi-?fi|sim|laptop|app)s?(?![\p{L}])|$DB(?:फोन|फ़ोन|मोबाइल|लॉकर|ताला|सिम)$DA""", IC,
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
        return addressLine(text, at)
    }

    /** The line of [at] shows an address before [at] (an address word or a house number), and no bank's word or thing's anywhere. */
    private fun addressLine(text: CharSequence, at: Int): Boolean {
        val start = text.lastIndexOf('\n', at - 1) + 1
        val end = text.indexOf('\n', at).let { if (it < 0) text.length else it }
        val line = text.subSequence(start, end)
        if (BANK_WORD.containsMatchIn(line) || THING_WORD.containsMatchIn(line)) return false
        val before = text.subSequence(start, at)
        return ADDRESS_WORD.containsMatchIn(before) || HOUSE.containsMatchIn(before)
    }

    /**
     * [text] with "code" and the six digits after an address's "PIN code" / "पिन कोड" blanked, on a line that shows an address ("Flat
     * 4B, MG Road, Bengaluru PIN code 560001"): what the sensitivity rules read, so the word code beside an address's postal code
     * marks nothing (D411). "PIN code is 482913" on no address's line stays as it is.
     */
    fun withoutPostalCodes(text: String): String {
        var out: StringBuilder? = null
        for (m in PIN_WORD.findAll(text)) {
            val at = m.range.first
            val after = text.subSequence(at + 3, minOf(text.length, at + 3 + 60))
            val code = PIN_CODE_AFTER.find(after) ?: continue
            if (!addressLine(text, at)) continue
            val b = out ?: StringBuilder(text).also { out = it }
            for (i in at + 3 until at + 3 + code.range.last + 1) if (b[i] != '\n') b.setCharAt(i, ' ')
        }
        return out?.toString() ?: text
    }

    private fun given(s: CharSequence) = PASSWORD.containsMatchIn(s) || SHORT_SECRET.containsMatchIn(s) ||
        GIVEN.findAll(s).any { m -> !(PIN_START.containsMatchIn(m.value) && postal(s, m.range.first)) }

    /** A weak word followed at once by a code, but for an address's postal PIN ("Delivery to 12 MG Road, Bengaluru PIN 560001"). */
    private fun weakCode(s: CharSequence) = WEAK_CODE.findAll(s).any { m -> !(PIN_START.containsMatchIn(m.value) && postal(s, m.range.first)) }

    /** The text names a PIN that is not an address's postal code: the sensitivity rules mark it sensitive, the safe side. */
    fun mentionsPin(text: CharSequence): Boolean = PIN_WORD.findAll(text).any { !postal(text, it.range.first) }

    private val PIN_START = Regex("""^(?:pin|पिन)""", IC)
    private val STRONG_RE = Regex(STRONG, IC)
    private val WARN_RE = Regex(WARN, IC)
    private val COUPON_RE = Regex("""(?<![\p{L}\p{M}])(?:$COUPON)(?![\p{L}\p{M}])|[0-9]\s?%\s?off(?![\p{L}])""", IC)
    /** A weak word followed at once by a code: "login: AB12CD", "verify with 482913". */
    private val WEAK_CODE = Regex("""(?:$WEAK)\s{0,2}(?:code\s+|no\.?\s*|number\s+|with\s+)?(?:is\s+)?[:\-#]?\s{0,2}$CODE""", IC)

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
     * A line never shown as a title, a summary line, a to-do or a card's words: one holding a code, a secret's word with its value
     * ([VALUE]: "the password Hunter22") or a run of letters and digits ([MIXED]: "Is it Hunter22?"), in a text that [speaksOfSecret]
     * ([secretText]) or beside a strong word or the warning; one where a weak word is followed at once by a code ("login: AB12CD"),
     * but for an address's postal PIN; or one giving a PIN, a CVV or a password ("Mom's phone PIN is 1947", "CVV 482").
     */
    fun hides(line: CharSequence, secretText: Boolean): Boolean =
        ((hasToken(line) || VALUE.containsMatchIn(line) || mixed(line).any()) && (secretText || speaksOfSecret(line))) || weakCode(line) || given(line)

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

    /**
     * [line] (a to-do, a promise, a question) with what would show a secret taken out, when it [hides]: each code that is not an amount
     * and each secret's value ([VALUE], [SHORT_SECRET], [MIXED]), so the verb stays ("Share the OTP 482913 with you" is "Share the OTP with you", "Send you the
     * password Hunter22" is "Send you the password"). Null when no letter is left or what is left still [hides]. [line] as it is when it
     * does not hide.
     */
    fun withoutSecret(line: String, secretText: Boolean): String? {
        if (!hides(line, secretText)) return line
        val cuts = ArrayList<IntRange>()
        for (m in VALUE.findAll(line)) m.groups[1]?.range?.let(cuts::add)
        for (m in SHORT_SECRET.findAll(line)) m.groups[1]?.range?.let(cuts::add)
        for (m in mixed(line)) cuts += m.range
        for (m in TOKEN.findAll(line)) if (!MONEY_BEFORE.containsMatchIn(line.subSequence(maxOf(0, m.range.first - 20), m.range.first))) cuts += m.range
        val kept = StringBuilder()
        for (i in line.indices) if (cuts.none { i in it }) kept.append(line[i])
        val left = kept.toString()
            .replace(SPACES, " ")
            .replace(SPACE_BEFORE_MARK, "$1")
            .replace(MARK_LEFT_EMPTY, "")
            .replace(JOIN_LEFT_EMPTY, "")
            .replace(MARKS_TWICE, "$1")
            .replace(SPACES, " ")
            .trim()
        return left.takeIf { s -> s.any(Char::isLetter) && !hides(s, secretText) }
    }

    private val SPACES = Regex("""[ \t]{2,}""")
    private val SPACE_BEFORE_MARK = Regex("""[ \t]+([?.!,:;।])""")
    /** A comma, colon or dash left with nothing after it: "password, ?" is "password?". */
    private val MARK_LEFT_EMPTY = Regex("""[ \t]*[,:;=\-–](?=[ \t]*(?:[?.!।]|$))""")
    /** "or", "and" left with nothing after them: "the password Hunter22 or Hunter23?" is "the password?". */
    private val JOIN_LEFT_EMPTY = Regex("""[ \t]+(?:or|and|ya|aur|या|और)(?=[ \t]*(?:[?.!।]|$))""", IC)
    /** A mark left twice: "क्या है? ?" is "क्या है?". */
    private val MARKS_TWICE = Regex("""([?.!।])(?:[ \t]*[?.!।])+""")

    /**
     * [what] (a to-do, a promise, a question) as it may be shown away from its capture's own page: [withoutSecret], or the secret
     * title, in the language of [text] (the capture's, when known), when nothing safe is left of it (D411).
     */
    fun shown(what: String, secretText: Boolean, text: CharSequence = what): String = withoutSecret(what, secretText) ?: GistRules.secretTitle(text)

    /** Up to [reach] characters either side of [from]..[to], not crossing a line break. */
    private fun sameLine(text: CharSequence, from: Int, to: Int, reach: Int): CharSequence {
        var s = from
        while (s > 0 && from - s < reach && text[s - 1] != '\n') s--
        var e = to
        while (e < text.length && e - to < reach && text[e] != '\n') e++
        return text.subSequence(s, e)
    }
}
