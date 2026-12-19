package io.github.namanwtf.engram.core.extract

import java.util.Locale

/**
 * Promises: someone commits to doing something ("I'll send it Friday", "let me get back to you by EOD", "main kal bhej
 * dunga", "कल भेज दूँगा").
 *
 * English is cue based: a first-person future cue ("I'll", "I will", "I'm going to", "we'll", "let me" + a working verb,
 * or a bare lowercase "will" + a working verb) opens a clause that runs to the next cue or the end of the sentence.
 * Hindi/Hinglish is segment based: the sentence is cut at commas / "aur" / "lekin", and a segment is a promise when it
 * holds a first-person future verb ("dunga", "karungi", "भेजूँगा") or "main ... karta hu" with a calling/sending verb or a
 * date. Questions, refusals ("nahi karunga") and "I'll be damned" are not promises.
 *
 * Confidence: 0.85, +0.05 when the sentence names a time; 0.7 for "probably", the Hinglish present-tense form; 0.5 for
 * "I'll try" / "koshish karunga"; 0.45 for "maybe"; 0.4 for conditionals ("if I can, I'll ...").
 */
internal object PromiseRules {
    private val IC = RegexOption.IGNORE_CASE
    private fun re(p: String) = Regex(p, IC)

    private val CUE = re(
        """(?<![\p{L}\p{N}'’])(i['’]?ll|ill|we['’]ll|we\s{1,3}will|i\s{1,3}will|i\s{1,3}shall|i['’]?m\s{1,3}(?:going|gonna)(?:\s{1,3}to)?|i\s{1,3}am\s{1,3}(?:going|gonna)(?:\s{1,3}to)?|i\s{1,3}promise(?:\s{1,3}to)?|let\s{1,3}me|lemme|will)(?![\p{L}\p{N}'’])\s{1,3}(\p{L}[\p{L}'’-]*)""",
    )
    private val STRONG_CUES = setOf("i'll", "i’ll", "ill", "i will", "i shall", "i promise", "i promise to")

    /** Verbs that make a bare "will" / "ill" / "we'll" / "let me" a promise rather than a name or a request. */
    private val ACTION_VERBS = setOf(
        "send", "share", "call", "email", "mail", "text", "message", "ping", "get", "give", "bring", "book", "pay", "transfer",
        "check", "confirm", "review", "update", "schedule", "finish", "complete", "submit", "deliver", "drop", "pick", "reply",
        "respond", "revert", "follow", "set", "arrange", "do", "make", "prepare", "draft", "write", "fix", "look", "handle",
        "take", "forward", "return", "meet", "come", "be", "join", "visit", "talk", "discuss", "sort", "upload", "post", "remind",
        "ask", "tell", "order", "buy", "collect", "clean", "settle", "refund", "circle", "work", "figure", "find", "connect",
        "reach", "run", "verify", "go", "try", "circulate", "organize", "organise", "ship", "mark", "add", "attach", "cancel",
        "reschedule", "approve", "sign", "print", "pack", "see", "think", "dig", "chase", "loop", "sync", "walk", "ring",
    )
    private val LET_ME_VERBS = ACTION_VERBS - setOf("be", "come", "go", "mark", "add", "walk", "pack")

    private val BE_IDIOM = re("""be\s{1,3}(?:damned|darned|honest|frank|blunt|candid|dead)""")
    private val NEGATED = setOf("not", "never", "no", "n't", "nothing")
    private val HEDGE_VERBS = setOf("try", "see", "think")
    private val CONDITIONAL = re("""(?<![\p{L}\p{M}])(?:if|unless|in\s+case|as\s+long\s+as|provided|agar|agr|yadi|jaise\s+hi|jab|अगर|यदि|जब)(?![\p{L}\p{M}])""")
    private val MAYBE = re("""(?<![\p{L}])(?:maybe|perhaps|shayad|शायद)(?![\p{L}\p{M}])""")
    private val PROBABLY = re("""(?<![\p{L}])(?:probably|hopefully)(?![\p{L}])""")
    private val CLAUSE_START_BEFORE_WILL = re("""(?:^|[,;:(-]|${WordEdge.LATIN_BEFORE}(?:and|then|also|ok|okay|yes|yep|sure|so|but)\s)\s{0,3}${'$'}""")

    // --- Hindi / Hinglish ---
    private val SEGMENT_SPLIT = re("""[,;](?=\s|$)|(?<![\p{L}\p{M}])(?:aur|lekin|magar|but|और|लेकिन|मगर)(?![\p{L}\p{M}])""")
    private val FIRST_PERSON_FUTURE = re("""(?<![\p{L}])[\p{L}]{1,14}(?:unga|ungaa|ungi|ungii|oonga|oongi)(?![\p{L}])""")
    private val FIRST_PERSON_FUTURE_DEV = Regex("""(?<![\p{L}\p{M}])[\p{L}\p{M}]*[ूुऊ][ँं]ग[ाी](?![\p{L}\p{M}])""")
    private val PRESENT_LATIN = re(
        """(?<![\p{L}])(?:main|mai|mei)(?![\p{L}]).{0,80}?(?<![\p{L}])(?:kar|de|le|bhej|bata|bol|dekh|aa|mil|ja|rakh|puch)(?:ta|ti)\s{1,3}(?:hu|hun|hoon)(?![\p{L}])""",
    )
    private val PRESENT_DEV = Regex(
        """(?<![\p{L}\p{M}])(?:मैं|मै)(?![\p{L}\p{M}]).{0,80}?(?:करता|करती|देता|देती|लेता|लेती|भेजता|भेजती|बताता|बताती|बोलता|बोलती|देखता|देखती|आता|आती|मिलता|मिलती)\s{1,3}(?:हूँ|हूं|हु)(?![\p{L}\p{M}])""",
    )
    private val COMMIT_WORDS = re("""(?<![\p{L}])(?:call|phone|msg|message|text|whatsapp|ping|mail|email|bhej|send|confirm|check|bata|pay|transfer)""")
    private val COMMIT_WORDS_DEV = Regex("""कॉल|फोन|मैसेज|भेज|बता|चेक|कन्फर्म|पे|मेल""")
    private val REFUSAL = re("""(?<![\p{L}\p{M}])(?:nahi|nahin|nhi|nai|mat|नहीं|नही|मत)(?![\p{L}\p{M}])""")
    private val EFFORT = re("""(?<![\p{L}\p{M}])(?:koshish|try|कोशिश)""")
    private val SUBJECT_AND_FILLER = re(
        """(?<![\p{L}\p{M}])(?:main|mai|mei|hum|ok|okay|haan|han|ji|bhai|yaar|bro|bilkul|pakka|zaroor|zarur|yaad\s{1,3}se|yad\s{1,3}se|toh|bas|fir|phir|theek\s{1,3}hai|thik\s{1,3}hai|accha|achha|मैं|मै|हाँ|हां|जी|भाई|यार|ज़रूर|जरूर|पक्का|याद\s+से|ठीक\s+है|अच्छा|बस|फिर)(?![\p{L}\p{M}])""",
    )
    private val DATE_CONNECTOR_AFTER = re("""^\s{0,3}(?:ko|tak|se|को|तक|से)(?![\p{L}\p{M}])""")
    private val PREPOSITION_BEFORE = re("""(?<![\p{L}])(?:on|by|at|before|until|till|around|in|within|for|from|after|this|latest\s+by|no\s+later\s+than)\s+$""")
    /** Matched with matchAt at the current position (no anchor needed). */
    private val LEADING_FILLERS = re("""(?:to|just|definitely|surely|really|also|then|try\s{1,3}to|try|go\s{1,3}ahead\s{1,3}and|make\s{1,3}sure\s{1,3}to|be\s{1,3}sure\s{1,3}to|probably|maybe)(?![\p{L}])[\s,]{0,6}""")
    private val TRAILING_WORDS = setOf("and", "then", "also", "but", "by", "on", "at", "before", "until", "in", "for", "so", "ok", "okay")
    private const val TRAILING_SEPARATORS = " \t\r\n,;:.!-"
    private val TAG = re(""",\s{0,3}(?:ok|okay|k|right|yeah|na|hai\s{1,3}na|theek\s{1,3}hai|thik\s{1,3}hai|alright|deal)\s{0,3}[?]+\s{0,3}$""")
    private val AND_THEN = re("""(?<![\p{L}])(?:and|then|but|aur)$""")
    private val WHITESPACE = Regex("""\s+""")

    private class Clause(val start: Int, val end: Int, val whatStart: Int, val conf: Float, val hinglish: Boolean)

    fun extract(
        text: String,
        masked: String,
        sentences: List<Span>,
        dates: List<DateHit>,
        ctx: ExtractionContext,
    ): List<Extraction> {
        val out = ArrayList<Extraction>()
        val who = if (ctx.direction == Direction.INCOMING) "them" else "me"
        for (sp in sentences) {
            val s = masked.substring(sp.start, sp.end)
            if (isQuestionNotTag(masked, sp, s)) continue
            val contentEnd = Sentences.contentEnd(masked, sp.start, sp.end)
            val conditional = CONDITIONAL.containsMatchIn(g(s))
            val clauses = ArrayList<Clause>()
            clauses += englishClauses(masked, sp, contentEnd, s, conditional, dates)
            clauses += hinglishClauses(masked, sp, contentEnd, conditional, dates, clauses)
            clauses.sortBy { it.start }
            for (c in clauses) {
                val due = dueFor(c, sp, dates)
                val what = what(text, c, dates)
                var conf = c.conf
                if (due != null && conf >= 0.8f) conf += 0.05f
                val attrs = LinkedHashMap<String, String>()
                attrs[PromiseAttrs.WHO] = who
                attrs[PromiseAttrs.WHAT] = what
                if (due != null) {
                    attrs[PromiseAttrs.DUE] = due.epochMs.toString()
                    attrs[DateAttrs.DUE_PRECISION] = due.precision.attr
                }
                out.add(Extraction(ExtractionKind.PROMISE, what, c.start, c.end, conf, RuleExtractor.ID, attrs = attrs))
            }
        }
        return out
    }

    /** True when the sentence contains a first-person commitment cue (used to tell "I'll call, ok?" from a real question). */
    fun mentionsCommitment(sentence: String): Boolean =
        CUE.findAll(g(sentence)).any { acceptCue(it, sentence) } || FIRST_PERSON_FUTURE.containsMatchIn(g(sentence)) ||
            FIRST_PERSON_FUTURE_DEV.containsMatchIn(g(sentence))

    private fun isQuestionNotTag(masked: String, sp: Span, s: String): Boolean {
        if (!QuestionRules.isQuestion(masked, sp)) return false
        val tail = s.trimEnd()
        return !(TAG.containsMatchIn(g(tail)) && mentionsCommitment(s))
    }

    // ---------- English ----------

    private fun acceptCue(m: MatchResult, s: String): Boolean {
        val cue = m.groupValues[1].lowercase(Locale.ROOT).replace(WHITESPACE, " ")
        val next = m.groupValues[2].lowercase(Locale.ROOT)
        val nextStart = m.groups[2]!!.range.first
        if (next in NEGATED) return false
        if (cue in STRONG_CUES || cue.startsWith("i'm ") || cue.startsWith("i’m ") || cue.startsWith("im ") || cue.startsWith("i am ")) {
            if (cue == "ill" && next !in ACTION_VERBS) return false
            if (next == "be" && BE_IDIOM.matchAt(s, nextStart) != null) return false
            return true
        }
        if (next == "do" && cue != "i'll" && !firstNonSpace(s, nextStart + 2).let { it != null && it.isLetter() }) return false // "will do" alone is an acknowledgement
        if (cue == "will") {
            // a bare "will" must open a clause, be followed by a lower-case working verb ("Will Smith" is a name)
            val c0 = s[m.groups[1]!!.range.first]
            val n0 = s[nextStart]
            val before = s.substring(maxOf(0, m.range.first - 14), m.range.first)
            return next in ACTION_VERBS && n0.isLowerCase() && (c0.isUpperCase() && m.range.first == leadingOffset(s) || CLAUSE_START_BEFORE_WILL.containsMatchIn(before))
        }
        if (cue == "let me" || cue == "lemme") return next in LET_ME_VERBS
        return next in ACTION_VERBS // we'll / we will
    }

    private fun firstNonSpace(s: String, from: Int): Char? {
        var i = from
        while (i < s.length && s[i].isWhitespace()) i++
        return if (i < s.length) s[i] else null
    }

    private fun leadingOffset(s: String): Int = s.indexOfFirst { !it.isWhitespace() }.coerceAtLeast(0)

    private class Mark(val start: Int, val whatStart: Int, val next: String, val before: String)

    private val AND_VERB = re("""(?<![\p{L}])(?:and\s{1,3}then|and|then)\s{1,3}(\p{L}[\p{L}'’-]*)""")
    private val NOT_A_SECOND_VERB = setOf("be", "do", "come", "go", "mark", "add", "walk", "pack", "see", "think", "try")

    private fun englishClauses(masked: String, sp: Span, contentEnd: Int, s: String, conditional: Boolean, dates: List<DateHit>): List<Clause> {
        val cues = CUE.findAll(g(s)).filter { acceptCue(it, s) }.toList()
        if (cues.isEmpty()) return emptyList()
        val marks = ArrayList<Mark>()
        for (m in cues) {
            marks.add(Mark(sp.start + m.range.first, sp.start + m.groups[2]!!.range.first, m.groupValues[2].lowercase(Locale.ROOT), s.substring(maxOf(0, m.range.first - 24), m.range.first)))
        }
        // "I'll send it Friday and call you Monday": a second working verb after "and" is a second promise when it brings its own date
        for (m in AND_VERB.findAll(g(s))) {
            if (m.range.first <= cues.first().range.last) continue
            val verb = m.groupValues[1]
            if (verb.lowercase(Locale.ROOT) !in ACTION_VERBS - NOT_A_SECOND_VERB || !verb[0].isLowerCase()) continue
            if (marks.any { it.start > sp.start + m.range.first - 1 && it.start <= sp.start + m.groups[1]!!.range.first }) continue
            val verbStart = sp.start + m.groups[1]!!.range.first
            if (dates.none { it.start >= verbStart && it.end <= contentEnd }) continue
            marks.add(Mark(sp.start + m.groups[1]!!.range.first, sp.start + m.groups[1]!!.range.first, verb.lowercase(Locale.ROOT), marks.first().before))
        }
        marks.sortBy { it.start }
        val out = ArrayList<Clause>()
        for ((i, mk) in marks.withIndex()) {
            val start = mk.start
            var end = if (i + 1 < marks.size) marks[i + 1].start else contentEnd
            for (i in start until end) if (masked[i] == ';') { end = i; break }
            end = trimEnd(masked, start, end)
            if (end <= start) continue
            var conf = 0.85f
            if (mk.next in HEDGE_VERBS) conf = 0.5f
            if (MAYBE.containsMatchIn(mk.before)) conf = minOf(conf, 0.45f)
            else if (PROBABLY.containsMatchIn(mk.before) || PROBABLY.containsMatchIn(s.substring(minOf(s.length, mk.whatStart - sp.start)).take(14))) conf = minOf(conf, 0.7f)
            if (conditional) conf = minOf(conf, 0.4f)
            out.add(Clause(start, end, mk.whatStart, conf, hinglish = false))
        }
        return out
    }

    /** Cut a clause back over separators and dangling conjunctions. */
    private fun trimEnd(masked: String, start: Int, end: Int): Int {
        var e = end
        while (true) {
            val before = e
            while (e > start && (masked[e - 1].isWhitespace() || masked[e - 1] in ",;:-")) e--
            val m = AND_THEN.find(g(masked.substring(start, e)))
            if (m != null && start + m.range.first > start) e = start + m.range.first
            if (e == before) break
        }
        return e
    }

    // ---------- Hindi / Hinglish ----------

    private fun hinglishClauses(
        masked: String,
        sp: Span,
        contentEnd: Int,
        conditional: Boolean,
        dates: List<DateHit>,
        existing: List<Clause>,
    ): List<Clause> {
        val s = masked.substring(sp.start, contentEnd.coerceAtLeast(sp.start))
        val cuts = ArrayList<IntRange>()
        for (m in SEGMENT_SPLIT.findAll(g(s))) cuts.add(m.range)
        val out = ArrayList<Clause>()
        var from = 0
        fun segment(a: Int, b: Int) {
            var segStart = a
            var segEnd = b
            while (segStart < segEnd && s[segStart].isWhitespace()) segStart++
            while (segEnd > segStart && s[segEnd - 1].isWhitespace()) segEnd--
            if (segEnd - segStart < 4) return
            val absStart = sp.start + segStart
            val absEnd = sp.start + segEnd
            if (existing.any { absStart < it.end && it.start < absEnd }) return
            val seg = s.substring(segStart, segEnd)
            val conf = hinglishConfidence(seg, absStart, absEnd, dates) ?: return
            out.add(Clause(absStart, absEnd, absStart, if (conditional) minOf(conf, 0.4f) else conf, hinglish = true))
        }
        for (c in cuts) { segment(from, c.first); from = c.last + 1 }
        segment(from, s.length)
        return out
    }

    private fun hinglishConfidence(seg: String, absStart: Int, absEnd: Int, dates: List<DateHit>): Float? {
        if (REFUSAL.containsMatchIn(g(seg))) return null
        val hasDate = dates.any { it.start >= absStart && it.end <= absEnd }
        val gs = g(seg)
        val future = FIRST_PERSON_FUTURE.containsMatchIn(gs) || FIRST_PERSON_FUTURE_DEV.containsMatchIn(gs)
        val present = !future && (
            (PRESENT_LATIN.containsMatchIn(gs) && (hasDate || COMMIT_WORDS.containsMatchIn(gs))) ||
                (PRESENT_DEV.containsMatchIn(gs) && (hasDate || COMMIT_WORDS_DEV.containsMatchIn(gs)))
            )
        if (!future && !present) return null
        var conf = if (future) 0.85f else 0.7f
        if (EFFORT.containsMatchIn(gs)) conf = minOf(conf, 0.5f)
        if (MAYBE.containsMatchIn(gs)) conf = minOf(conf, 0.45f)
        return conf
    }

    // ---------- due date and action phrase ----------

    /** Drops trailing separators and at most one dangling conjunction / preposition ("send it by -", "call, and"). */
    private fun trimTrailingFillers(w: String): String {
        var e = w.length
        while (e > 0 && w[e - 1] in TRAILING_SEPARATORS) e--
        var b = e
        while (b > 0 && w[b - 1].isLetter()) b--
        if (b < e && w.substring(b, e).lowercase(Locale.ROOT) in TRAILING_WORDS && (b == 0 || !w[b - 1].isLetterOrDigit())) {
            e = b
            while (e > 0 && w[e - 1] in TRAILING_SEPARATORS) e--
        }
        return w.substring(0, e).trim()
    }

    private fun dueFor(c: Clause, sp: Span, dates: List<DateHit>): DateHit? {
        val inside = dates.firstOrNull { it.start >= c.start && it.end <= c.end }
        if (inside != null) return inside
        // a date right before the clause: "On Friday, I'll send it"
        return dates.lastOrNull { it.end <= c.start && c.start - it.end <= 3 && it.start >= sp.start }
    }

    private fun what(text: String, c: Clause, dates: List<DateHit>): String {
        val removed = ArrayList<IntRange>()
        for (d in dates) {
            if (d.start >= c.whatStart && d.end <= c.end) {
                var a = d.start
                var b = d.end
                val before = text.substring(maxOf(c.whatStart, a - 22), a)
                PREPOSITION_BEFORE.find(before)?.let { a -= it.value.length }
                if (c.hinglish) DATE_CONNECTOR_AFTER.find(text.substring(b, minOf(c.end, b + 8)))?.let { b += it.value.length }
                removed.add(a until b)
            }
        }
        val sb = StringBuilder()
        var i = c.whatStart
        for (r in removed.sortedBy { it.first }) {
            if (r.first > i) sb.append(text, i, r.first)
            i = maxOf(i, r.last + 1)
        }
        if (i < c.end) sb.append(text, i, c.end)
        var w = sb.toString()
        if (c.hinglish) w = SUBJECT_AND_FILLER.replace(g(w), " ")
        w = w.replace(WHITESPACE, " ").trim()
        if (!c.hinglish) {
            var pos = 0
            while (pos < w.length) {
                val f = LEADING_FILLERS.matchAt(g(w), pos) ?: break
                if (f.range.last + 1 <= pos) break
                pos = f.range.last + 1
                while (pos < w.length && w[pos].isWhitespace()) pos++
            }
            w = w.substring(pos)
        }
        w = trimTrailingFillers(w)
        w = w.trim(' ', ',', ';', ':', '.', '-', '!')
        return w.ifEmpty { text.substring(c.start, c.end).trim() }
    }
}
