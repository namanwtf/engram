package io.github.namanwtf.engram.core.extract

import io.github.namanwtf.engram.core.extract.Rx.LB
import io.github.namanwtf.engram.core.extract.Rx.RB

/**
 * Questions: a sentence that asks something and waits for an answer.
 *
 * A sentence is a question when it ends with '?' (ignoring trailing emoji and quotes), or, without a '?', when it opens
 * with an English wh-word + auxiliary / auxiliary + pronoun ("can you ...", "did you ..."), or contains a Hindi/Hinglish
 * question word (kya, kab, kaise, kyun, kahan, kaun, kitna ...). Confidence: 0.8 with '?', 0.65 without; +0.05 for a
 * clear request ("can you", "kya tum", "please"); 0.3 for greetings ("how are you?"); 0.4 for rhetorical questions and
 * for anything written to oneself (Direction.SELF); noise like "?!?!" is dropped.
 */
internal object QuestionRules {
    private val IC = RegexOption.IGNORE_CASE
    private fun re(p: String) = Regex(p, IC)

    private val LEAD = re(
        """^(?:(?:(?:hey|hi|hello|hii+|ok|okay|so|and|also|btw|please|pls|plz|bro|bhai|yaar|sir|madam|mam|dude|guys|team|everyone|arre|oye|haan|han|accha|acha)(?![\p{L}])|(?-i:\p{Lu})[\p{L}'’-]*,)[\s,.:-]*)+""",
    )
    private val WH_START = re(
        """^(?:(?:what|when|where|who|whom|whose|why|which|how)\s+(?:is|are|was|were|do|does|did|can|could|will|would|should|shall|have|has|about|many|much|long|far|soon|time|come|else|to)(?![\p{L}])|(?:what|how|where|who|when|why)['’]?s(?![\p{L}]))""",
    )
    private val AUX_START = re(
        """^(?:can|could|would|will|did|do|does|are|is|have|has|should|shall|may|was|were|am)\s+(?:you|u|we|i|they|he|she|it|there|anyone|anybody|someone|this|that|the|your|my|our|his|her|a)(?![\p{L}])""",
    )
    private val HINGLISH_Q = re(
        """$LB(?:${Lexicon.alt(
            "kya", "kab", "kaise", "kaisa", "kaisi", "kyun", "kyu", "kyon", "kahan", "kahaan", "kidhar", "kaun", "kon",
            "kitna", "kitne", "kitni", "kisne", "kisko", "kiska", "kiski", "konsa", "konsi", "kaunsa", "kaunsi",
            "क्या", "कब", "कैसे", "कैसा", "कैसी", "क्यों", "क्यूँ", "कहाँ", "कहां", "किधर", "कौन", "कितना", "कितने", "कितनी",
            "किसने", "किसको", "किसका", "किसकी", "कौनसा", "कौन सा", "कौनसी", "कौन सी",
        )})$RB""",
    )
    private val INDIRECT = re(
        """(?:pata|pta|पता|malum|maloom|मालूम)\s*(?:nahi|nhi|nahin|नहीं)|(?:nahi|nhi|nahin|नहीं)\s*(?:pata|pta|पता|malum|maloom|मालूम)""",
    )
    private val GREETING = re(
        """(?:how\s+(?:are|r)\s+(?:you|u|ya)|how['’]?s\s+it\s+going|how\s+have\s+you\s+been|how\s+are\s+things|how['’]?s\s+everything|how['’]?s\s+life|""" +
            """what['’]?s\s+up|whats\s+up|wassup|wazzup|sup|how\s+was\s+your|how\s+do\s+you\s+do|kaise\s+ho|kaisa\s+hai|kaisi\s+ho|kaise\s+hain|kaise\s+hai|""" +
            """kya\s+haal|kya\s+hal|kya\s+chal\s+raha|kya\s+kar\s+raha|kya\s+kr\s+rha|aap\s+kaise|tum\s+kaise|कैसे\s+हो|कैसे\s+हैं|कैसी\s+हो|""" +
            """क्या\s+हाल|आप\s+कैसे|आप\s+कैसी|कैसा\s+है|क्या\s+चल\s+रहा)""",
    )
    private val RHETORICAL = re(
        """(?:who\s+cares|what\s+the\s+(?:hell|heck|fuck|f)|why\s+me|are\s+you\s+kidding|are\s+you\s+serious|isn['’]?t\s+it\s+obvious|how\s+dare|kaun\s+puchta|kya\s+farak|क्या\s+फर्क|क्या\s+फ़र्क)""",
    )
    private val REQUEST = re(
        """^(?:(?:can|could|would|will)\s+(?:you|u)|are\s+you\s+(?:free|available|coming|around)|kya\s+(?:tum|aap|tu))|(?<![\p{L}])(?:please|pls|plz)(?![\p{L}])|(?:doge|dogi|karoge|karogi|sakte|sakti|aaoge|aaogi|bhej\s+do|सकते|सकती|दोगे|दोगी|करोगे|करोगी|आओगे|आओगी)""",
    )
    private val TAG = re(""",\s*(?:ok|okay|k|right|yeah|na|hai\s+na|theek\s+hai|thik\s+hai|alright|deal|sure|no|yes)\s*[?]+\s*$""")

    private const val TERMINATORS = "?!\uFF1F\u061F"

    fun extract(text: String, masked: String, sentences: List<Span>, ctx: ExtractionContext): List<Extraction> {
        val out = ArrayList<Extraction>()
        for (sp in sentences) {
            val q = classify(masked, sp, ctx) ?: continue
            val askedOf = if (ctx.direction == Direction.OUTGOING) "them" else "me"
            val attrs = LinkedHashMap<String, String>()
            attrs[QuestionAttrs.ASKED_OF] = askedOf
            ctx.sender?.takeIf { it.isNotBlank() }?.let { attrs[QuestionAttrs.ASKER] = it.trim() }
            out.add(Extraction(ExtractionKind.QUESTION, text.substring(sp.start, sp.end).trim(), sp.start, sp.end, q, RuleExtractor.ID, attrs = attrs))
        }
        return out
    }

    /** True when the sentence reads as a question (used by the promise rules to skip "will you ...?"). */
    fun isQuestion(masked: String, sp: Span): Boolean {
        val s = masked.substring(sp.start, sp.end)
        return endsWithQuestion(s) || startsAsQuestion(s)
    }

    /** Confidence of the question in [sp], or null when it is not one. */
    fun classify(masked: String, sp: Span, ctx: ExtractionContext): Float? {
        val s = masked.substring(sp.start, sp.end)
        if (s.count { it.isLetterOrDigit() } < 2) return null
        val tail = tailPunctuation(s)
        val hasQ = tail.any { it == '?' || it == '\uFF1F' || it == '\u061F' }
        val bang = tail.contains('!')
        if (hasQ && bang && tail.count { it in TERMINATORS } >= 3) return null // "?!?!" is noise, not an ask
        if (!hasQ && bang) return null // exclamations are not asks
        val body = LEAD.replaceFirst(s, "").ifBlank { s }
        val strong = startsAsQuestion(body) || startsAsQuestion(s)
        if (!hasQ && !strong) return null
        if (hasQ && TAG.containsMatchIn(s) && PromiseRules.mentionsCommitment(s)) return null
        var conf = if (hasQ) 0.8f else 0.65f
        if (REQUEST.containsMatchIn(body)) conf += 0.05f
        if (GREETING.containsMatchIn(body)) conf = 0.3f
        else if (RHETORICAL.containsMatchIn(body)) conf = 0.4f
        if (ctx.direction == Direction.SELF) conf = minOf(conf, 0.4f)
        return conf
    }

    private fun endsWithQuestion(s: String) = tailPunctuation(s).any { it == '?' || it == '\uFF1F' || it == '\u061F' }

    private fun startsAsQuestion(s: String): Boolean {
        val body = LEAD.replaceFirst(s, "").ifBlank { s }
        if (WH_START.containsMatchIn(body) || AUX_START.containsMatchIn(body)) return true
        return HINGLISH_Q.containsMatchIn(s) && !INDIRECT.containsMatchIn(s)
    }

    /** The run of non-alphanumeric characters at the end of the sentence (punctuation, quotes, emoji). */
    private fun tailPunctuation(s: String): String {
        var i = s.length
        while (i > 0) {
            val c = s[i - 1]
            if (Character.isLowSurrogate(c) && i >= 2) {
                if (Character.isLetterOrDigit(s.codePointAt(i - 2))) break
                i -= 2
            } else if (Character.isLetterOrDigit(c) || Character.getType(c) == Character.NON_SPACING_MARK.toInt() ||
                Character.getType(c) == Character.COMBINING_SPACING_MARK.toInt()
            ) {
                break
            } else i--
        }
        return s.substring(i)
    }
}
