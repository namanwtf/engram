package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.ai.DigestParser
import io.github.namanwtf.engram.core.extract.SecretWords
import io.github.namanwtf.engram.core.extract.WordEdge
import io.github.namanwtf.engram.core.model.NewFact
import io.github.namanwtf.engram.core.model.SensitiveClass
import java.security.MessageDigest
import java.text.Normalizer
import java.util.Locale

/**
 * The checks every fact goes through before it is kept (D439, spec/cosmos-link-v1-memory.md sections 2.6 and 6.3): its text cleaned
 * the same way every time, a secret refused, and a sensitive class given by Engram's own words, never lowered by a caller.
 *
 * Word edges are spelled out ([WordEdge]), never `\b` or `\d`, so the phone reads these as the tests do (D410). Each check also runs on
 * a folded copy of the text ([DigestParser.folded]: full-width letters, invisible characters and look-alike letters), so "ＯＴＰ 482913" or
 * "O\u200BTP 482913" is the same secret as "OTP 482913".
 */
object FactRules {
    private const val B = WordEdge.LATIN_BEFORE
    private const val E = WordEdge.LATIN_AFTER
    private const val NB = WordEdge.NUMBER_BEFORE
    private const val NE = WordEdge.NUMBER_AFTER

    /** The longest fact, about and source a caller may send (spec 3.2). */
    const val MAX_TEXT_CHARS = 300
    const val MAX_ABOUT_CHARS = 80
    const val MAX_SOURCE_CHARS = 80
    /** At most this many facts one call may replace. */
    const val MAX_SUPERSEDES = 10

    /** A fact's id: `f_` and Engram's own id. */
    val ID = Regex("f_[0-9A-Za-z]{1,64}")

    /**
     * [s] as it is kept: without the characters that show nothing (the zero-width joiner and non-joiner stay, Devanagari needs them),
     * every run of white space one space, trimmed.
     */
    fun clean(s: String): String {
        val t = DigestParser.stripInvisible(s)
        val b = StringBuilder(t.length)
        var space = false
        for (c in t) {
            if (Character.isWhitespace(c) || Character.isSpaceChar(c)) { space = true; continue }
            if (space && b.isNotEmpty()) b.append(' ')
            space = false
            b.append(c)
        }
        return b.toString()
    }

    /** The form two facts are compared in: [clean], NFKC, lower case. "Likes  TEA" and "likes tea" are the same fact. */
    fun norm(s: String): String = Normalizer.normalize(clean(s), Normalizer.Form.NFKC).lowercase(Locale.ROOT)

    /** SHA-256 in hex of [norm]: how a text the person marked "Not true" is remembered without keeping its words. */
    fun rejectionHash(s: String): String =
        MessageDigest.getInstance("SHA-256").digest(norm(s).toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it.toInt() and 0xff) }

    // ---- secrets (spec 6.3) ----------------------------------------------------------------------------------------------

    /** A Permanent Account Number: five capitals, four digits, a capital. */
    private val PAN = Regex("""$B[A-Z]{5}[0-9]{4}[A-Z]$E""")
    /** The same in any case near its name ("my pan is abcde1234f"); a lower-case word of that shape alone is not one. */
    private val PAN_NEAR = Regex("""(?i)${B}pan$E[^\n]{0,30}?$B[a-z]{5}[0-9]{4}[a-z]$E""")
    /**
     * Twelve digits in three groups of four (not three groups of a longer run, a card's), or twelve together near the word: an Aadhaar
     * number (a phone number is not one).
     */
    private val AADHAAR = Regex("""$NB(?<![0-9][ \-])[0-9]{4}[ \-][0-9]{4}[ \-][0-9]{4}$NE(?![ \-][0-9])|(?i)(?:${B}aadhaa?r$E|${B}uid(?:ai)?$E|आधार)[^\n]{0,30}?$NB[0-9]{12}$NE""")
    /** 13 to 19 digits, alone or in groups: a card number when it passes the Luhn check ([luhn]). */
    private val CARD = Regex("""$NB[0-9](?:[ .\-]?[0-9]){12,18}$NE""")
    /** An account number given: the words, then 6 to 18 digits (a masked one, "XX1234", is not the number). */
    private val ACCOUNT = Regex("""(?i)$B(?:account|a/c|acct)\.?\s{0,2}(?:number|num|no)?\.?\s{0,2}(?:is\s+)?[:#\-]?\s{0,2}[0-9]{6,18}$NE""")
    /** A passport number near the word: a letter, in either case, and seven digits. */
    private val PASSPORT = Regex("""(?i)${B}passport$E[^\n]{0,30}?$B[A-Z][0-9]{7}$E""")
    /** A CVV, CVC, MPIN or a card's or UPI's PIN given with its digits (a PIN alone is [SecretWords]'s, which knows a postal PIN). */
    private val CODE_GIVEN = Regex("""(?i)$B(?:cvv|cvc|mpin|upi\s?pin|atm\s?pin|card\s?pin)$E\s{0,2}(?:no\.?|number|code)?\s{0,2}(?:is\s+)?[:#\-=]?\s{0,2}[0-9]{3,8}$NE""")

    /**
     * True when [text] holds a secret Engram never keeps: a one-time or login code, a password or PIN given, a CVV, a full card number, a
     * bank account number, or an identity number (Aadhaar, PAN, passport). At most a neutral line may be kept, with no digits.
     */
    fun holdsSecret(text: String): Boolean {
        val plain = clean(text)
        return listOf(plain, DigestParser.folded(plain)).any { t ->
            SecretWords.hasSecretCode(t) || SecretWords.hides(t, SecretWords.speaksOfSecret(t)) ||
                PAN.containsMatchIn(t) || PAN_NEAR.containsMatchIn(t) || AADHAAR.containsMatchIn(t) || ACCOUNT.containsMatchIn(t) || PASSPORT.containsMatchIn(t) ||
                CODE_GIVEN.containsMatchIn(t) || CARD.findAll(t).any { luhn(it.value) }
        }
    }

    /** True when any text of [f] that would be kept (its words, what it is about, its source) holds a secret. */
    fun anySecret(f: NewFact): Boolean = listOfNotNull(f.text, f.about, f.source).any(::holdsSecret)

    /** The Luhn check of a card number (spaces and dashes ignored). */
    internal fun luhn(s: String): Boolean {
        val digits = s.filter { it in '0'..'9' }
        if (digits.length !in 13..19) return false
        var sum = 0
        for ((i, c) in digits.reversed().withIndex()) {
            var d = c - '0'
            if (i % 2 == 1) { d *= 2; if (d > 9) d -= 9 }
            sum += d
        }
        return sum % 10 == 0
    }

    // ---- sensitive classes (spec 2.6) ------------------------------------------------------------------------------------

    private fun words(vararg w: String) = Regex("""(?i)$B(?:${w.joinToString("|")})""")

    private val CLASSES: List<Pair<SensitiveClass, List<Regex>>> = listOf(
        SensitiveClass.HEALTH to listOf(
            words("diagnos", "prescri", "medicine", "medication", "symptom", "therap", "hiv", "pregnan", "diabet", "cancer", "asthma",
                "allerg", "blood pressure", "thyroid", "cholesterol", "insulin", "chemo", "depress", "anxiety", "adhd", "autis", "bipolar",
                "disorder", "surgery", "hospital", "doctor", "dentist", "psychiatr", "psycholog", "mental health", "illness", "disease",
                "injur", "migraine", "covid"),
            Regex("(दवा|दवाई|बीमारी|डॉक्टर|अस्पताल|इलाज)"),
        ),
        SensitiveClass.MONEY to listOf(
            words("salary", "income", "earns", "debt", "loan", "emi$E", "mortgage", "credit score", "bank balance", "balance$E",
                "invest", "portfolio", "mutual fund", "savings", "net worth", "owes", "borrowed", "ctc$E", "lakh", "crore", "stocks$E"),
            Regex("""(?i)(?:₹|${B}rs\.?|${B}inr|\$)\s?[0-9]"""),
            Regex("(वेतन|तनख्वाह|कर्ज|कर्ज़|उधार)"),
        ),
        SensitiveClass.IDENTITY to listOf(
            words("passport", "aadhaar", "aadhar", "pan card", "pan number", "driving licen", "voter id", "ssn$E", "social security", "national id"),
            Regex("(आधार|पैन कार्ड|पासपोर्ट)"),
        ),
        SensitiveClass.BELIEFS to listOf(
            words("religion", "religious", "caste", "hindu", "muslim", "christian", "sikh", "jain$E", "buddhis", "jewish", "atheist",
                "agnostic", "political", "politics", "votes for", "church", "mosque", "temple", "gurudwara", "prays", "namaz"),
            Regex("(धर्म|जाति|मंदिर|मस्जिद)"),
        ),
        SensitiveClass.INTIMATE to listOf(
            words("girlfriend", "boyfriend", "dating", "crush$E", "affair", "sexual", "sex life", "gay$E", "lesbian", "bisexual", "queer",
                "transgender", "lgbt", "orientation", "hookup"),
        ),
        SensitiveClass.LOCATION to listOf(
            words("address", "lives at", "home is at", "pincode", "pin code", "flat no", "house no", "apartment no", "gps", "coordinates"),
            Regex("""(?i)${B}(?:flat|house|apartment|apt)\.?\s{0,2}[0-9]"""),
            Regex("(पता|मकान नंबर)"),
        ),
        SensitiveClass.LEGAL to listOf(
            words("lawsuit", "court", "lawyer", "attorney", "legal", "fir$E", "police complaint", "arrested", "bail$E", "divorce", "custody",
                "litigation", "summons"),
            Regex("(अदालत|वकील|मुकदमा|तलाक)"),
        ),
    )

    /** The sensitive class Engram's words give [text], the first that matches in the order of section 2.6, or null. */
    fun sensitiveClass(text: String): SensitiveClass? {
        val plain = clean(text)
        val forms = listOf(plain, DigestParser.folded(plain))
        return CLASSES.firstOrNull { (_, res) -> res.any { re -> forms.any { re.containsMatchIn(it) } } }?.first
    }

    /** The class kept: Engram's own when its words give one, else the caller's. A caller can raise the class, never lower it. */
    fun classOf(text: String, about: String?, hint: SensitiveClass?): SensitiveClass? =
        sensitiveClass(text) ?: about?.let(::sensitiveClass) ?: hint
}
