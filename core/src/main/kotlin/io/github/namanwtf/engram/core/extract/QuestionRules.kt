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
        """^(?:(?:(?:hey|hi|hello|hii+|ok|okay|so|and|also|btw|please|pls|plz|bro|bhai|yaar|sir|madam|mam|dude|guys|team|everyone|arre|oye|haan|han|accha|acha)(?![\p{L}])|(?-i:\p{Lu})[\p{L}'’-]*,)[\s,.:-]{0,6})+""",
    )
    private val WH_START = re(
        """^(?:(?:what|when|where|who|whom|whose|why|which|how)\s{1,3}(?:is|are|was|were|do|does|did|can|could|will|would|should|shall|have|has|about|many|much|long|far|soon|time|come|else|to)(?![\p{L}])|(?:what|how|where|who|when|why)['’]?s(?![\p{L}]))""",
    )
    private val AUX_START = re(
        """^(?:can|could|would|will|did|do|does|are|is|have|has|should|shall|may|was|were|am)\s{1,3}(?:you|u|we|i|they|he|she|it|there|anyone|anybody|someone|this|that|the|your|my|our|his|her|a)(?![\p{L}])""",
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
        """(?:pata|pta|पता|malum|maloom|मालूम)\s{0,3}(?:nahi|nhi|nahin|नहीं)|(?:nahi|nhi|nahin|नहीं)\s{0,3}(?:pata|pta|पता|malum|maloom|मालूम)""",
    )
    private val GREETING = re(
        """(?:how\s{1,3}(?:are|r)\s{1,3}(?:you|u|ya)|how['’]?s\s{1,3}it\s{1,3}going|how\s{1,3}have\s{1,3}you\s{1,3}been|how\s{1,3}are\s{1,3}things|how['’]?s\s{1,3}everything|how['’]?s\s{1,3}life|""" +
            """what['’]?s\s{1,3}up|whats\s{1,3}up|wassup|wazzup|sup|how\s{1,3}was\s{1,3}your|how\s{1,3}do\s{1,3}you\s{1,3}do|kaise\s{1,3}ho|kaisa\s{1,3}hai|kaisi\s{1,3}ho|kaise\s{1,3}hain|kaise\s{1,3}hai|""" +
            """kya\s{1,3}haal|kya\s{1,3}hal|kya\s{1,3}chal\s{1,3}raha|kya\s{1,3}kar\s{1,3}raha|kya\s{1,3}kr\s{1,3}rha|aap\s{1,3}kaise|tum\s{1,3}kaise|कैसे\s{1,3}हो|कैसे\s{1,3}हैं|कैसी\s{1,3}हो|""" +
            """क्या\s{1,3}हाल|आप\s{1,3}कैसे|आप\s{1,3}कैसी|कैसा\s{1,3}है|क्या\s{1,3}चल\s{1,3}रहा)""",
    )
    private val RHETORICAL = re(
        """(?:who\s{1,3}cares|what\s{1,3}the\s{1,3}(?:hell|heck|fuck|f)|why\s{1,3}me|are\s{1,3}you\s{1,3}kidding|are\s{1,3}you\s{1,3}serious|isn['’]?t\s{1,3}it\s{1,3}obvious|how\s{1,3}dare|kaun\s{1,3}puchta|kya\s{1,3}farak|क्या\s{1,3}फर्क|क्या\s{1,3}फ़र्क)""",
    )
    private val REQUEST = re(
        """^(?:(?:can|could|would|will)\s{1,3}(?:you|u)|are\s{1,3}you\s{1,3}(?:free|available|coming|around)|kya\s{1,3}(?:tum|aap|tu))|(?<![\p{L}])(?:please|pls|plz)(?![\p{L}])|(?:doge|dogi|karoge|karogi|sakte|sakti|aaoge|aaogi|bhej\s{1,3}do|सकते|सकती|दोगे|दोगी|करोगे|करोगी|आओगे|आओगी)""",
    )
    /** Written to a group ("can anyone ...", "guys, who is coming?"): the question is not necessarily for me. */
    private val GROUP = re("""(?<![\p{L}])(?:anyone|anybody|everyone|everybody|guys|folks|y['’]?all|you\s{1,3}all|team|all\s{1,3}of\s{1,3}you)(?![\p{L}])""")
    /** One-time passwords and promotions: whatever they ask is not a question for the user. */
    private val PROMO = re(
        """(?<![\p{L}])(?:otp|one[\s-]{1,3}time\s{1,3}pass(?:word|code)|verification\s{1,3}code|promo(?:\s{1,3}code)?|coupon|cashback|use\s{1,3}code|apply\s{1,3}code|t&c|terms\s{1,3}(?:and|&)\s{1,3}conditions|unsubscribe|limited[\s-]{1,3}time\s{1,3}offer|exclusive\s{1,3}offer|click\s{1,3}here|${Rx.D}{1,3}%\s{0,3}off|flat\s{1,3}${Rx.D})(?![\p{L}])""",
    )
    private val TAG = re(""",\s{0,3}(?:ok|okay|k|right|yeah|na|hai\s{1,3}na|theek\s{1,3}hai|thik\s{1,3}hai|alright|deal|sure|no|yes)\s{0,3}[?]+\s{0,3}$""")

    /** Questions inside OTP / promotion text, and questions put to a group, stay below the usual 0.6 cut-off. */
    private const val PROMO_CONFIDENCE = 0.45f
    private const val GROUP_CONFIDENCE = 0.5f

    private const val TERMINATORS = "?!\uFF1F\u061F"

    fun extract(text: String, masked: String, sentences: List<Span>, ctx: ExtractionContext): List<Extraction> {
        val out = ArrayList<Extraction>()
        val promo = PROMO.containsMatchIn(g(masked))
        for (sp in sentences) {
            val q = (classify(masked, sp, ctx) ?: continue).let { if (promo) minOf(it, PROMO_CONFIDENCE) else it }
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
        val body = LEAD.replaceFirst(g(s), "").ifBlank { s }
        val strong = startsAsQuestion(body) || startsAsQuestion(s)
        if (!hasQ && !strong) return null
        if (hasQ && TAG.containsMatchIn(g(s)) && PromiseRules.mentionsCommitment(s)) return null
        var conf = if (hasQ) 0.8f else 0.65f
        if (REQUEST.containsMatchIn(g(body))) conf += 0.05f
        if (GREETING.containsMatchIn(g(body))) conf = 0.3f
        else if (RHETORICAL.containsMatchIn(g(body))) conf = 0.4f
        if (ctx.direction == Direction.SELF) conf = minOf(conf, 0.4f)
        if (GROUP.containsMatchIn(g(s))) conf = minOf(conf, GROUP_CONFIDENCE)
        return conf
    }

    private fun endsWithQuestion(s: String) = tailPunctuation(s).any { it == '?' || it == '\uFF1F' || it == '\u061F' }

    private fun startsAsQuestion(s: String): Boolean {
        val body = LEAD.replaceFirst(g(s), "").ifBlank { s }
        if (WH_START.containsMatchIn(g(body)) || AUX_START.containsMatchIn(g(body))) return true
        return HINGLISH_Q.containsMatchIn(g(s)) && !INDIRECT.containsMatchIn(g(s))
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
