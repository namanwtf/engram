package io.github.namanwtf.engram.core.extract

/**
 * Deadlines in English, Hindi (Devanagari) and Hinglish (D311): a date the text says something must be done by. "Pay ₹1,240 by
 * 18 Dec", "renew before 20 Dec", "last date: 20 Dec", "valid till 31 Dec", "20 Dec tak bill bharna hai", "20 दिसंबर तक भुगतान करें",
 * "अंतिम तिथि 20 दिसंबर". Also a code or coupon that runs out ("code SAVE20, valid till Sun"), so it is used in time.
 *
 * Works on the dates the extractor already found ([GistFact] of kind `date`), so it runs the same on a fresh capture and on the facts
 * kept for an old one. A date is a deadline when a word just before it says so ("by", "due", "last date", "valid till") or a word just
 * after it does ("tak", "se pehle", "तक", "से पहले"), and the sentence names something to do (pay, renew, submit ...); a strong word
 * ("due", "last date", "deadline", "expires", "अंतिम तिथि") is enough on its own. One-time passwords are never codes. Pure: the result
 * depends only on the arguments.
 */
internal object DeadlineRules {
    enum class Kind { PAY, RENEW, RECHARGE, SUBMIT, DEADLINE, CODE }

    /** A deadline: [start]..[end] is the sentence it is in (what "Why" shows), [dueAt] the date, [what] the object named, if any. */
    data class Hit(
        val kind: Kind,
        val start: Int,
        val end: Int,
        val dueAt: Long,
        val dayOnly: Boolean,
        val confidence: Float,
        /** The thing to renew or submit ("insurance", "form"), the code for [Kind.CODE], the subject of a bare deadline. */
        val what: String? = null,
        /** The amount to pay, as stored ("INR 1240"). */
        val amount: String? = null,
        /** The date fact that is the deadline: what a stored to-do is tied to. */
        val date: GistFact? = null,
    )

    private val IC = RegexOption.IGNORE_CASE

    /** Just before the date: what makes it a deadline. Group 1 is set for a strong word, which needs no action word. */
    private val BEFORE = Regex(
        """(?:(due(?:\s{1,3}(?:date|on|by))?|last\s{1,3}date(?:\s{1,3}(?:is|for\s{1,3}[\p{L}\p{N} ]{1,30}?))?|deadline(?:\s{1,3}is)?|expir(?:es|y|ing)(?:\s{1,3}(?:on|date))?|अंतिम\s{1,3}(?:तिथि|तारीख)|आखिरी\s{1,3}(?:तिथि|तारीख)|आख़िरी\s{1,3}(?:तिथि|तारीख)|भुगतान\s{1,3}की\s{1,3}(?:तिथि|तारीख))|valid\s{1,3}(?:till|until|upto|up\s{1,3}to|thru|through)|by|before|on\s{1,3}or\s{1,3}before|till|until|upto|up\s{1,3}to)\s{0,3}[:\-–]?\s{0,3}(?:the\s{1,3})?$""",
        IC,
    )

    /** Just after the date (Hindi and Hinglish put the word after it): "tak", "se pehle", "तक", "से पहले". */
    private val AFTER = Regex("""^\s{0,3}(?:tak|tk|se\s{1,3}pehle|se\s{1,3}pahle|से\s{1,3}पहले|तक)(?![\p{L}\p{M}])""", IC)

    private val PAY = Regex(
        """(?<![\p{L}])(?:pay(?:ment|able)?|bill|amount\s{1,3}due|dues|emi|premium|fine|challan|fees?|bharna|bhar\s{0,2}do|bhar\s{0,2}dena|bhugtan|भुगतान|बिल|शुल्क|फीस|किस्त|भरना|भर\s{1,3}दें)(?![\p{L}\p{M}])""",
        IC,
    )
    private val RENEW = Regex("""(?<![\p{L}])(?:renew(?:al|ed)?|expir(?:es|e|y|ing)|नवीनीकरण|रिन्यू|समाप्त)(?![\p{L}\p{M}])""", IC)
    private val RECHARGE = Regex("""(?<![\p{L}])(?:recharge|रिचार्ज)(?![\p{L}\p{M}])""", IC)
    private val SUBMIT = Regex(
        """(?<![\p{L}])(?:submit|submission|apply|application|register|registration|file|filing|jama\s{0,2}(?:karna|karo|kar\s{0,2}do)|जमा)(?![\p{L}\p{M}])""",
        IC,
    )

    /** What is renewed or submitted, when the sentence names one of these (written as in the text). */
    private val OBJECT = Regex(
        """(?<![\p{L}])(policy|insurance|subscription|plan|membership|licen[cs]e|passport|domain|pack|fastag|registration|form|application|assignment|documents?|report|return|itr|kyc|पॉलिसी|बीमा|सदस्यता|प्लान|लाइसेंस|पासपोर्ट|फ़ॉर्म|फॉर्म|आवेदन|दस्तावेज़|रिपोर्ट|रिटर्न)(?![\p{L}\p{M}])""",
        IC,
    )

    /** A code or coupon: the word, then letters and digits (at least one letter; written in capitals or digits in the text). */
    private val CODE = Regex(
        """(?<![\p{L}])(?:coupon|voucher|promo(?:\s{0,2}code)?|discount\s{1,3}code|code|कूपन|कोड)\s{0,3}(?:is\s{1,3}|:|-)?\s{0,3}([A-Z0-9][A-Z0-9-]{3,15})(?![\p{L}\p{N}])""",
        IC,
    )
    /** One-time passwords and the like: never a code to use. */

    fun find(text: String, masked: String, sentences: List<Span>, facts: List<GistFact>): List<Hit> {
        val dates = facts.filter { it.kind == "date" && it.epochMs != null && it.attrs[DateAttrs.AMBIGUOUS] != "true" && it.end <= masked.length }
        val amounts = facts.filter { it.kind == "amount" && it.end <= masked.length }
        val out = ArrayList<Hit>()
        for (d in dates) {
            Deadline.check()
            val i = Sentences.indexAt(sentences, d.start)
            if (i < 0) continue
            val sp = sentences[i]
            if (blanked(masked, d.start, d.end)) continue // inside a quoted reply
            // the sentence, and the next one when the deadline is said in two ("Last date 20 Dec. Submit the form."); a code is often
            // named in the sentence before ("Use code SAVE20. Valid till 20 Dec.")
            val next = sentences.getOrNull(i + 1)?.takeIf { !masked.substring(sp.end, it.start).contains("\n\n") }
            val prev = sentences.getOrNull(i - 1)?.takeIf { !masked.substring(it.end, sp.start).contains("\n\n") }
            val sentence = masked.substring(sp.start, sp.end)
            val around = masked.substring(sp.start, (next ?: sp).end)
            // a one-time password, a login or security code: never a to-do, a title or a line (SecretWords)
            if (SecretWords.speaksOfSecret(g(masked.substring((prev ?: sp).start, (next ?: sp).end)))) continue
            val before = masked.substring(maxOf(sp.start, d.start - 48), d.start)
            val after = masked.substring(d.end, minOf(sp.end, d.end + 20))
            val b = BEFORE.find(g(before))
            val strong = b != null && b.groupValues[1].isNotEmpty()
            val trigger = b != null || AFTER.containsMatchIn(g(after))
            if (!trigger) continue
            val code = codeIn(text, sp) ?: prev?.let { codeIn(text, it) }
            // the words that say what to do: this sentence, or the next one after a strong word alone ("Last date 20 Dec.")
            val action = if (strong && !anyAction(sentence)) around else sentence
            val kind = when {
                code != null -> Kind.CODE
                PAY.containsMatchIn(g(action)) -> Kind.PAY
                RECHARGE.containsMatchIn(g(action)) -> Kind.RECHARGE
                RENEW.containsMatchIn(g(action)) -> Kind.RENEW
                SUBMIT.containsMatchIn(g(action)) -> Kind.SUBMIT
                strong -> Kind.DEADLINE
                else -> continue
            }
            val dayOnly = d.attrs[DateAttrs.PRECISION] == Precision.DAY
            val what = when (kind) {
                Kind.CODE -> code
                Kind.RENEW, Kind.SUBMIT -> OBJECT.find(g(action))?.groupValues?.get(1)
                Kind.DEADLINE -> subject(masked, sp, d)
                else -> null
            }
            if (kind == Kind.DEADLINE && what == null) continue
            val amount = if (kind == Kind.PAY) nearestAmount(amounts, masked, sp, d) else null
            val conf = when {
                kind == Kind.CODE -> 0.8f
                kind == Kind.DEADLINE -> 0.7f
                strong -> 0.9f
                else -> 0.8f
            }
            out.add(Hit(kind, sp.start, sp.end, d.epochMs!!, dayOnly, minOf(conf, maxOf(d.confidence, 0.6f)), what, amount, d))
        }
        // one deadline per sentence: the first date that is one (a sentence with two dates names a range or a booking); and one per
        // thing and day ("expires on 20 Dec. Renew before 20 Dec." is one renewal), the one that names what it is about
        return out.groupBy { it.start }.values.map { it.first() }
            .groupBy { it.kind to it.dueAt }.values.map { same -> same.firstOrNull { it.what != null } ?: same.first() }
            .sortedBy { it.start }
    }

    /** The code in the sentence as the text writes it; null when it has no letter or is written in lower case (a word, not a code). */
    private fun codeIn(text: String, sp: Span): String? {
        val m = CODE.find(g(text.substring(sp.start, sp.end))) ?: return null
        val code = m.groupValues[1].trimEnd('-')
        if (code.none(Char::isLetter) || code.any(Char::isLowerCase)) return null
        return code
    }

    private fun nearestAmount(amounts: List<GistFact>, masked: String, sp: Span, d: GistFact): String? {
        amounts.filter { it.start >= sp.start && it.end <= sp.end }.minByOrNull { kotlin.math.abs(it.start - d.start) }?.let { return it.value }
        // a bill often puts the amount on the line above the date: the same paragraph, close by
        return amounts.filter { kotlin.math.abs(it.start - d.start) <= 160 && !masked.substring(minOf(it.start, d.start), maxOf(it.end, d.end)).contains("\n\n") }
            .minByOrNull { kotlin.math.abs(it.start - d.start) }?.value
    }

    /** Deadline words and fillers taken out of a subject, as whole Latin words: a Devanagari letter next to one is an edge (D410). */
    private val SUBJECT_WORDS =
        Regex("""(?i)${WordEdge.LATIN_BEFORE}(?:last\s+date|deadline|due\s+date|due|is|by|before|till|until|for|of|the|on|tak|se\s+pehle)${WordEdge.LATIN_AFTER}""")

    /** A bare deadline's subject: the sentence without its date and deadline words, a few words ("Exam form"). */
    private fun subject(masked: String, sp: Span, d: GistFact): String? {
        val line = (masked.substring(sp.start, d.start) + " " + masked.substring(d.end, sp.end))
            .replace(SUBJECT_WORDS, " ")
            .replace(Regex("""अंतिम\s+(?:तिथि|तारीख)|आखिरी\s+(?:तिथि|तारीख)|तक|से\s+पहले|की|है"""), " ")
            .replace(Regex("""[:\-–.,!]"""), " ")
        val words = GistRules.clean(line).split(' ').filter { it.isNotBlank() }.take(5)
        return words.joinToString(" ").takeIf { it.any(Char::isLetter) }
    }

    private fun anyAction(s: String): Boolean = listOf(PAY, RECHARGE, RENEW, SUBMIT).any { it.containsMatchIn(g(s)) }

    private fun blanked(masked: String, start: Int, end: Int): Boolean = (start until end).all { masked[it] == ' ' || masked[it] == '\n' }
}
