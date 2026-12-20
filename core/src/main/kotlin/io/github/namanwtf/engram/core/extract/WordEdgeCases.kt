package io.github.namanwtf.engram.core.extract

import io.github.namanwtf.engram.core.calls.CallRules
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.store.CardWords
import io.github.namanwtf.engram.core.store.SensitivityRules
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Texts whose reading turns on where a word or a number ends, each with the reading expected (D410). The JVM tests (`WordEdgeTest`)
 * and the phone's regex engine, ICU (`WordEdgeIcuInstrumentedTest`), run the same list, so the two are seen to agree. Only tests use
 * it; R8 leaves it out of a release build.
 */
object WordEdgeCases {
    class Case(val name: String, val text: String, val expected: String, internal val read: (String) -> String)

    private val ZONE: ZoneId = ZoneId.of("Asia/Kolkata")
    private val NOW = ZonedDateTime.of(2026, 12, 12, 10, 0, 0, 0, ZONE).toInstant().toEpochMilli()

    private fun sensitivity(name: String, text: String, expected: String) =
        Case(name, text, expected) { SensitivityRules.classify(it).wire }

    private fun callName(name: String, text: String, expected: String) =
        Case(name, text, expected) { CallRules.sensitivity("+91 98123 45678", it).wire }

    private fun edge(name: String, pattern: String, text: String, expected: Boolean) =
        Case(name, text, expected.toString()) { Regex(pattern).containsMatchIn(it).toString() }

    private fun promise(name: String, text: String, expected: Boolean) = Case(name, text, expected.toString()) { t ->
        RuleExtractor.extract(t, ExtractionContext(NOW, ZONE, Direction.OUTGOING, null)).any { it.kind == ExtractionKind.PROMISE }.toString()
    }

    private fun digestSummary(name: String, text: String, expected: String) = Case(name, text, expected) { t ->
        RuleExtractor.digest(t, ExtractionContext(NOW, ZONE, Direction.SELF, null)).summary.joinToString(" | ")
    }

    private fun secret(name: String, text: String, expected: Boolean) =
        Case(name, text, expected.toString()) { SecretWords.hasSecretCode(it).toString() }

    private fun callNumber(name: String, number: String, expected: String) =
        Case(name, number, expected) { CallRules.sensitivity(it, null).wire }

    /** What masking leaves, with each blanked character shown as "_". */
    private fun masked(name: String, text: String, expected: String) =
        Case(name, text, expected) { t -> Masking.mask(t).mapIndexed { i, c -> if (c == ' ' && t[i] != ' ') '_' else c }.joinToString("") }

    private fun hides(name: String, text: String, expected: Boolean, secretText: Boolean = true) =
        Case(name, text, expected.toString()) { SecretWords.hides(it, secretText).toString() }

    /**
     * Every line the rules build from a capture from Riya ([Direction.INCOMING]) or one the person wrote: its title, its summary's
     * lines and its to-dos, "|" between the three.
     */
    private fun everyLine(name: String, text: String, expected: String, direction: Direction = Direction.INCOMING) = Case(name, text, expected) { t ->
        val d = RuleExtractor.digest(t, ExtractionContext(NOW, ZONE, direction, "Riya"))
        listOf(d.title, d.summary.joinToString(" / "), d.todos.joinToString(" / ") { it.text }).joinToString(" | ")
    }

    /**
     * Every text shown away from the capture's own page that is made from it: the title, the summary's lines and the to-dos; each
     * promise's words as stored (Graph: Home's tasks) and its follow-up card's title, words and draft; each question's reply-owed card
     * words and draft and its words as [SecretWords.shown] gives them (as the open loops showed them, before D421).
     */
    private fun shownTexts(t: String, direction: Direction): List<String> {
        val ctx = ExtractionContext(NOW, ZONE, direction, "Riya")
        val d = RuleExtractor.digest(t, ctx)
        val facts = RuleExtractor.extract(t, ctx)
        val sensitive = SensitivityRules.classify(t) == Sensitivity.SENSITIVE
        val secretText = SecretWords.speaksOfSecret(t)
        val out = ArrayList<String>()
        out += d.title; out += d.summary; out += d.todos.map { it.text }
        for (p in facts.filter { it.kind == ExtractionKind.PROMISE }) {
            val stored = SecretWords.shown(p.attrs[PromiseAttrs.WHAT] ?: p.value, secretText) // as Graph stores it
            val what = CardWords.promised(stored, sensitive)
            out += stored; out += CardWords.followUpTitle(true, null, what); out += CardWords.followUpReason(true, null, what, null, false)
            out += CardWords.followUpReason(false, "Riya", what, null, false); out += CardWords.followUpDraft("Hi Riya, ", true, what)
        }
        for (q in facts.filter { it.kind == ExtractionKind.QUESTION }) {
            out += CardWords.replyReason("Riya", q.value, sensitive, "2 days ago"); out += CardWords.replyDraft("Hi Riya, ", q.value, sensitive)
            out += SecretWords.shown(q.value, sensitive) // the question's words, shown
        }
        return out
    }

    /** No text shown away from the capture's own page ([shownTexts]) holds [secret]: "no code", or the first that does. */
    private fun noCode(name: String, text: String, secret: String, direction: Direction = Direction.INCOMING) = Case(name, text, "no code") { t ->
        shownTexts(t, direction).firstOrNull { secret in it }?.let { "shown in \"$it\"" } ?: "no code"
    }

    /** An address's line: how it is marked, whether it is hidden, the digest's title, and the list's title and line, " | " between. */
    private fun address(name: String, text: String) = Case(name, text, "personal | false | $text | $text | $text") { t ->
        val title = RuleExtractor.digest(t, ExtractionContext(NOW, ZONE, Direction.SELF, null)).title
        listOf(SensitivityRules.classify(t).wire, SecretWords.hides(t, false).toString(), title, SecretWords.titleFrom(t, t), SecretWords.lineFrom(t, t))
            .joinToString(" | ")
    }

    /** A line with no secret: marked personal, not hidden, and its own title. */
    private fun plain(name: String, text: String) = Case(name, text, "personal | false | $text") { t ->
        listOf(SensitivityRules.classify(t).wire, SecretWords.hides(t, false).toString(), SecretWords.titleFrom(t, t)).joinToString(" | ")
    }

    private fun fallback(name: String, text: String, expected: String) = Case(name, text, expected) { t ->
        val first = t.lineSequence().first()
        SecretWords.titleFrom(first, t) + " | " + SecretWords.lineFrom(t.substringAfter('\n').replace('\n', ' '), t)
    }

    val all: List<Case> by lazy {
        listOf(
            // the edges themselves
            edge("a Latin edge before a keyword after a vowel sign", "(?i)${WordEdge.LATIN_BEFORE}otp", "हैOTP", true),
            edge("a Latin edge before a keyword after a consonant", "(?i)${WordEdge.LATIN_BEFORE}otp", "ठीकOTP", true),
            edge("a Latin edge after a keyword before Hindi", "(?i)otp${WordEdge.LATIN_AFTER}", "OTPहै", true),
            edge("no Latin edge inside a Latin word", "(?i)${WordEdge.LATIN_BEFORE}otp", "hotpot", false),
            edge("an accented letter is a Latin edge", "(?i)${WordEdge.LATIN_BEFORE}code", "écode", true),
            edge("an underscore is a Latin edge", "(?i)${WordEdge.LATIN_BEFORE}code", "_code", true),
            edge("no word edge after a vowel sign", "${WordEdge.BEFORE}and", "हैand", false),
            edge("a word edge after a space", "${WordEdge.BEFORE}and${WordEdge.AFTER}", "है and", true),
            edge("no word edge before an underscore", "and${WordEdge.AFTER}", "and_", false),
            edge("Devanagari digits are digits", "${WordEdge.DIGIT}{4}", "४८२९", true),
            edge("Bengali digits are digits", "${WordEdge.DIGIT}{4}", "৪৮২৯", true),
            edge("no number edge between two kinds of digit", "1234${WordEdge.NUMBER_AFTER}", "1234५", false),
            edge("a number edge before Hindi", "${WordEdge.NUMBER_BEFORE}1234${WordEdge.NUMBER_AFTER}", "नंबर1234है", true),
            // what is marked sensitive
            sensitivity("an OTP with Hindi glued after it", "OTPहै 482913", "sensitive"),
            sensitivity("an OTP with Hindi glued before it (vowel sign)", "हैOTP 482913", "sensitive"),
            sensitivity("an OTP with Hindi glued before it (consonant)", "ठीकOTP 482913", "sensitive"),
            sensitivity("an OTP after a dash", "-otp 4829", "sensitive"),
            sensitivity("an OTP after an underscore", "_otp 4829", "sensitive"),
            sensitivity("an OTP before a dash", "otp-code 4829", "sensitive"),
            sensitivity("an OTP glued to the Hindi before it", "आपकाotp 4829", "sensitive"),
            sensitivity("a debit glued to the Hindi after it", "debitedहुआ", "sensitive"),
            sensitivity("the word code after an accented letter", "écode 4829", "sensitive"),
            sensitivity("an accented spelling is not the word code", "códe 4829", "personal"),
            sensitivity("otp inside a Latin word is not an OTP", "hotpot 4829 at 8", "personal"),
            sensitivity("a PAN between Hindi words", "पैनABCDE1234Fहै", "sensitive"),
            sensitivity("a PAN glued to a Latin letter is not one", "XABCDE1234F", "personal"),
            sensitivity("a code in Devanagari digits", "कोड ४८२९", "sensitive"),
            sensitivity("the word code glued to Devanagari digits", "code४८२९", "sensitive"),
            sensitivity("a card ending in Devanagari digits", "Card ending १२३४", "sensitive"),
            sensitivity("a card number between Hindi words", "नंबर4111111111111111है", "sensitive"),
            sensitivity("a card number in Devanagari digits", "४१११ ११११ ११११ ११११", "sensitive"),
            sensitivity("Devanagari digits that fail the card check", "१२३४ ५६७८ ९०१२ ३४५६", "personal"),
            sensitivity("a code in Bengali digits", "code ৪৮২৯", "sensitive"),
            sensitivity("a spend with Hindi glued to its verb", "Rs 500 debitedहुए", "sensitive"),
            // a call's name
            callName("a code service written next to Hindi", "OTPसेवा", "sensitive"),
            callName("net banking written next to Hindi", "Netbankingहेल्प", "sensitive"),
            callName("bank inside a name is not a bank", "Bankim Chandra", "personal"),
            // a promise's clause start, and a deadline's words
            promise("and, glued to Hindi, opens the clause before will", "ठीक हैand will send the invoice", true),
            promise("and inside a Latin word does not", "a thousand will send the invoice", false),
            digestSummary("a filler word glued to Hindi leaves a deadline's subject", "Exam form theफॉर्म deadline 20 Dec", "Exam form फॉर्म by Sun 20 Dec."),
            // digits and word characters in the secret-code words (D411): a digit of any script counts where it makes a secret, only
            // ASCII where it would take one away (a postal PIN, a house number, "% off")
            secret("a code in grouped Devanagari digits, with the warning", "Don't share it: ४८२ ९१३", true),
            secret("a password with a Devanagari digit", "Wifi password: घर२०२६", true),
            secret("the Hinglish warning with Hindi glued on", "Code AB12CD, share mat karnaहै", true),
            secret("a discount in Devanagari digits is not a coupon's", "५% off today. Don't share this code: AB12CD", true),
            secret("a discount in ASCII digits is a coupon's", "5% off today. Don't share this code: AB12CD", false),
            sensitivity("a postal PIN written partly in Devanagari digits is a PIN", "Ship to Flat 4, Andheri, Mumbai - PIN 4०००६९", "sensitive"),
            sensitivity("a house number in Devanagari digits does not make an address", "Flat ४, Andheri, Mumbai PIN 400069", "sensitive"),
            sensitivity("a bank's word glued to Hindi keeps a PIN a PIN", "Deliver to Bankनगर, PIN 560001", "sensitive"),
            sensitivity("an address's postal PIN is not a PIN", "Ship to Flat 4, Andheri, Mumbai - PIN 400069", "personal"),
            callNumber("a short code in Devanagari digits", "५६७८९", "sensitive"),
            // a code in Devanagari digits is a code, so no line shows it (D411)
            hides("an OTP in Devanagari digits", "Your OTP is ४८२९१३", true),
            hides("a weak word right before a Devanagari code", "verify with ४८२९१३", true, secretText = false),
            hides("capitals and Devanagari digits in groups", "Code AB-४८२९ is yours", true),
            hides("an order number in a text with no secret", "Order AB12CD shipped", false, secretText = false),
            secret("an OTP in Devanagari digits is a secret code", "Your OTP is ४८२९१३", true),
            everyLine("an OTP in Devanagari digits: no line shows it", "Your OTP is ४८२९१३", "Sign-in or one-time code |  | "),
            everyLine("an OTP on the second line: no line shows it", "Hi Riya\nYour OTP is ४८२९१३\nValid for 10 minutes",
                "Sign-in or one-time code |  | "),
            everyLine("a question holding a code", "Riya: can you send me the OTP ४८२९१३?", "Sign-in or one-time code |  | "),
            // the titles, lines, to-dos and cards made from a question or a promise holding a code (D411)
            everyLine("a question with a PIN", "Is the PIN 4821?", "Sign-in or one-time code | Riya asked: Is the PIN? | Reply to Riya"),
            everyLine("a question with a login code", "Can you send me the login code AB12CD?",
                "Sign-in or one-time code | Riya asked: Can you send me the login code? | Reply to Riya"),
            everyLine("a question with a password", "Is the password Hunter22?", "Sign-in or one-time code | Riya asked: Is the password? | Reply to Riya"),
            everyLine("a question with the wifi password", "What is the wifi password, HOME2026guest?",
                "Sign-in or one-time code | Riya asked: What is the wifi password? | Reply to Riya"),
            everyLine("a promise to share an OTP", "Will share the OTP 482913 with you in 5 min", "Sign-in or one-time code |  | Share the OTP with you",
                Direction.OUTGOING),
            everyLine("a promise to give a PIN", "I will give you the PIN 4821 tomorrow", "Sign-in or one-time code |  | Give you the PIN", Direction.OUTGOING),
            everyLine("a promise to send a password", "I'll send you the password Hunter22 tonight", "Sign-in or one-time code |  | Send you the password",
                Direction.OUTGOING),
            everyLine("a Hinglish promise to send a password", "kal password Hunter22 bhej dunga", "Sign-in or one-time code |  | Password bhej dunga",
                Direction.OUTGOING),
            noCode("a question with a PIN: no text shows it", "Is the PIN 4821?", "4821"),
            noCode("a question with a login code: no text shows it", "Can you send me the login code AB12CD?", "AB12CD"),
            noCode("a question with a password: no text shows it", "Is the password Hunter22?", "Hunter22"),
            noCode("a question with the wifi password: no text shows it", "What is the wifi password, HOME2026guest?", "HOME2026guest"),
            noCode("a promise to share an OTP: no text shows it", "Will share the OTP 482913 with you in 5 min", "482913", Direction.OUTGOING),
            noCode("a promise to give a PIN: no text shows it", "I will give you the PIN 4821 tomorrow", "4821", Direction.OUTGOING),
            noCode("a promise to send a password: no text shows it", "I'll send you the password Hunter22 tonight", "Hunter22", Direction.OUTGOING),
            noCode("a Hinglish promise to send a password: no text shows it", "kal password Hunter22 bhej dunga", "Hunter22", Direction.OUTGOING),
            noCode("Riya's promise to share an OTP: no text shows it", "Will share the OTP 482913 with you in 5 min", "482913"),
            noCode("a question with a PIN in Devanagari digits: no text shows it", "Is the PIN ४८२१?", "४८२१"),
            // a keyword glued to Hindi, and OCR text whose spaces were lost (D411)
            fallback("an OTP glued to the Hindi before it", "आपकाotp 482913 है", "साइन-इन या एक बार का कोड | "),
            fallback("an OTP with Hindi glued after it", "OTPहै 482913", "Sign-in or one-time code | "),
            fallback("an OTP with Hindi glued before it", "हैOTP 482913", "Sign-in or one-time code | "),
            noCode("an OTP glued to the Hindi before it: no text shows it", "आपकाotp 482913 है", "482913"),
            noCode("an OTP with Hindi glued after it: no text shows it", "OTPहै 482913", "482913"),
            noCode("an OTP with Hindi glued before it: no text shows it", "हैOTP 482913", "482913"),
            sensitivity("an OTP in capitals glued to a word", "Hi\nYourOTP is 482913", "sensitive"),
            sensitivity("a Hindi password with its value glued on", "पासवर्डhunter22 है", "sensitive"),
            sensitivity("a PIN in capitals glued to a word", "YourPIN 4821", "sensitive"),
            sensitivity("OTP in capitals inside a word in capitals is not one", "HOTPOT 4829 at 8", "personal"),
            sensitivity("PIN at the start of a word is not one", "PINK 4829 at 8", "personal"),
            secret("an OTP in capitals glued to a word is a secret code", "Hi\nYourOTP is 482913", true),
            noCode("an OTP in capitals glued to a word: no text shows it", "Hi\nYourOTP is 482913", "482913"),
            noCode("a Hindi password with its value glued on: no text shows it", "पासवर्डhunter22 है", "hunter22"),
            everyLine("an OTP in capitals glued to a word: no line shows it", "Hi\nYourOTP is 482913", "Sign-in or one-time code |  | "),
            everyLine("a Hindi password with its value glued on: no line shows it", "पासवर्डhunter22 है", " |  | "),
            // an address's postal PIN, in Hindi or English, is no secret: marked personal, shown as it is (D411)
            address("a Hindi address with its PIN", "पता: 12 एमजी रोड, बेंगलुरु पिन 560001"),
            address("a Hindi address with a house and its PIN", "पता: मकान 12, गांधी नगर, जयपुर, पिन: 302001"),
            address("a Hindi address with its PIN code", "पता: 12 एमजी रोड, बेंगलुरु, पिन कोड 560001"),
            address("an address with its PIN", "Address: 12 MG Road, Bengaluru, PIN 560001"),
            address("a delivery address with its PIN", "Delivery to 12 MG Road, Bengaluru PIN 560001"),
            address("a flat's address with its PIN code", "Flat 4B, MG Road, Bengaluru PIN code 560001"),
            address("a three-digit flat number on an address", "Flat 482, MG Road, Bengaluru PIN 560001"),
            address("a three-digit house number on an address", "Ship to House 482, Sector 21, Noida PIN 201301"),
            sensitivity("a PIN code with no address is a PIN", "PIN code is 482913", "sensitive"),
            sensitivity("a Hindi bank's PIN is a PIN", "बैंक पिन 560001", "sensitive"),
            // a CVV, an MPIN or a PIN of three digits (D411)
            everyLine("a promise to send a CVV", "I'll send you the CVV 482 tonight", "Sign-in or one-time code |  | Send you the CVV", Direction.OUTGOING),
            everyLine("a question with a CVV", "Send me the card CVV 482?", "Sign-in or one-time code | Riya asked: Send me the card CVV? | Reply to Riya"),
            noCode("a promise to send a CVV: no text shows it", "I'll send you the CVV 482 tonight", "482", Direction.OUTGOING),
            noCode("a question with a CVV: no text shows it", "Send me the card CVV 482?", "482"),
            noCode("an MPIN: no text shows it", "Your MPIN is 482, keep it safe", "482"),
            secret("two digits after PIN are no secret", "PIN 48 at the gate", false),
            hides("two digits after PIN are not hidden", "PIN 48 at the gate", false, secretText = false),
            // a secret's value away from its word, in a text that speaks of one (D411)
            everyLine("a password asked for, then guessed", "What's the wifi password? Is it Hunter22?",
                "Riya asked: What's the wifi password? | Riya asked: Is it? | Reply to Riya"),
            everyLine("a question with two passwords", "Is the password Hunter22 or Hunter23?", "Sign-in or one-time code | Riya asked: Is the password? | Reply to Riya"),
            everyLine("a Hindi question, then the password", "पासवर्ड क्या है? hunter22?", "Riya ने पूछा: पासवर्ड क्या है? |  | Riya को जवाब दें"),
            noCode("a password guessed after the question: no text shows it", "What's the wifi password? Is it Hunter22?", "Hunter22"),
            noCode("the first of two passwords: no text shows it", "Is the password Hunter22 or Hunter23?", "Hunter22"),
            noCode("the second of two passwords: no text shows it", "Is the password Hunter22 or Hunter23?", "Hunter23"),
            noCode("a password after a Hindi question: no text shows it", "पासवर्ड क्या है? hunter22?", "hunter22"),
            hides("times, counts and dates in a secret text are shown", "Valid for 10min, till 5pm on 12Dec, your 2nd try", false),
            hides("an amount in a secret text is shown", "Pay Rs500 by Friday", false),
            // other words for a password, and a long one
            noCode("passwd: no text shows the value", "Can you share the passwd Hunter22 please?", "Hunter22"),
            noCode("pwd with a colon: no text shows the value", "wifi pwd: Hunter22", "Hunter22"),
            noCode("pwd is: no text shows the value", "the pwd is hunter22", "hunter22"),
            hides("pwd with a colon is hidden", "wifi pwd: Hunter22", true, secretText = false),
            // a keyboard's capital first letter: "Pwd" is still a password word; "PwD" and "PWD" are not (D411)
            noCode("Pwd at a line's start: no text shows the value", "Pwd: Hunter22", "Hunter22"),
            hides("Pwd at a line's start is hidden", "Pwd: Hunter22", true, secretText = false),
            noCode("Pwd on a later line: no text shows the value", "Wifi\nPwd: Hunter22", "Hunter22"),
            noCode("Pwd under a user name: no text shows the value", "Username: riya\nPwd: Hunter@22", "Hunter@22"),
            // PWD in capitals is the Public Works Department, PwD Persons with Disabilities: no password (D411)
            plain("an address near the PWD office", "Near PWD office, Sector 12, Noida PIN 201301"),
            plain("a PWD road repair", "PWD road repair on 12 Dec, contractor AB1234"),
            plain("PwD candidates", "PwD candidates: exam fee waived, roll no AB12345"),
            plain("the PWD guest house", "Meet at PWD guest house at 5pm"),
            plain("PWD in capitals with a colon", "PWD: 2 km stretch closed"),
            plain("PwD with a colon", "PwD: 40 seats reserved"),
            plain("PWD Colony", "PWD Colony, Sector 5"),
            plain("a PWD rest house", "Opp. PWD Rest House"),
            // a lower-case pin with three digits and no "is" or colon is no PIN
            hides("a bowling pin", "Bowling pin 300 points", false, secretText = false),
            hides("a map's pin", "Dropped a pin 500 m away", false, secretText = false),
            secret("a bowling pin is no secret", "Bowling pin 300 points", false),
            secret("a map's pin is no secret", "Dropped a pin 500 m away", false),
            hides("the PIN in capitals with three digits", "The PIN 400 is for the gate", true, secretText = false),
            hides("a small pin with a dash and three digits", "ATM pin-432", true, secretText = false),
            hides("a pin-up with a number after it is no PIN", "Bowling pin-up night, lane 12", false, secretText = false),
            noCode("a long password: no text shows it", "Wifi password: CorrectHorseBatteryStaple2026", "CorrectHorseBatteryStaple2026"),
            noCode("a long password in a promise: no text shows it", "I'll send you the wifi password CorrectHorseBattery2026xy tonight",
                "CorrectHorseBattery2026xy", Direction.OUTGOING),
            // the known limits (D411): a value with no digit, and a PIN split in short groups, are shown
            hides("a password with no digit is shown", "Wifi password: sunshine", false),
            secret("a PIN in groups of two digits is no code", "I'll send you the PIN 48 21 tomorrow", false),
            // the year a code is not stays ASCII: one in Devanagari digits in a secret text is hidden, as a code would be (D411)
            hides("a year in Devanagari digits in a secret text", "Valid till २०२६", true),
            hides("a year in ASCII digits in a secret text", "Valid till 2026", false),
            fallback("a list's first line and the line under it", "Hi Riya\nYour OTP is ४८२९१३\nValid for 10 minutes",
                "Hi Riya | "),
            fallback("a first line holding the code", "Your OTP is ४८२९१३\nValid for 10 minutes", "Sign-in or one-time code | Valid for 10 minutes"),
            fallback("a text with no secret keeps its lines", "Order AB12CD shipped\nArrives Friday", "Order AB12CD shipped | Arrives Friday"),
            masked("an address glued to Hindi: only the address is masked", "मेराname@okhdfc पर", "मेरा___________ पर"),
        )
    }

    /** Each case whose reading here is not the one expected, as "name: text: expected …, got …". Empty when every case agrees. */
    fun failures(): List<String> = all.mapNotNull { c ->
        val got = runCatching { c.read(c.text) }.getOrElse { "an error: $it" }
        if (got == c.expected) null else "${c.name}: \"${c.text}\": expected ${c.expected}, got $got"
    }
}
