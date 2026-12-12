package io.github.namanwtf.engram.core.extract

import java.util.Locale

/**
 * People, organisations and places. Everything here is deliberately conservative: a capitalised word alone is weak
 * evidence (0.6), a cue next to it ("from Asha", "Hi Asha,", "with Dr. Rao", "Asha said", "@priya", a chat line
 * "Asha: ...") is strong (0.8-0.9). Months, weekdays, brands, labels, common words and cities are never people.
 *
 * Devanagari names are only recognised next to a title (श्री, डॉ), an honorific (जी) or when the word is one of a short
 * list of common first names; Hinglish names must be capitalised.
 *
 * Places: a gazetteer of cities (0.75, 0.85 after in/at/to/from) and "<Name> Airport/Station/Mall/..." (0.8).
 * Organisations: "<Name> Pvt Ltd / Inc / LLP / Bank / Technologies ..." (0.8).
 */
internal object EntityRules {
    private val IC = RegexOption.IGNORE_CASE

    /** One capitalised word: Asha, O'Brien, Mary-Jane. */
    private const val CAP = """\p{Lu}[\p{Ll}\p{M}]+(?:['’-]\p{Lu}?[\p{Ll}]+)*(?![\p{L}\p{M}])"""
    private const val NAME = """(?-i:$CAP(?:[ ]$CAP)?)"""

    private val TITLE = Regex("""(?=[\p{L}\p{N}])(?<![\p{L}\p{M}])(Dr|Mr|Mrs|Ms|Prof|Shri|Smt|Sri|Mx)(\.?)\s{0,3}(?-i:($CAP(?:[ ]$CAP)?))""")
    private val AFTER_CUE = Regex(
        """(?=[\p{L}\p{N}])(?<![\p{L}\p{M}])(?i:from|with|ask|tell|told|call|called|email|emailed|meet|met|ping|pinged|text|texted|message|messaged|thanks|thank\s{1,3}you|thx|cc|bcc|hi|hello|hey|hii+|dear|regards|invite|invited|remind|contact|namaste|namaskar)(?![\p{L}\p{M}])[\s,:]{1,4}($NAME)""",
    )
    private val BEFORE_VERB = Regex(
        """(?=[\p{L}\p{N}])($NAME)\s{1,3}(?i:said|says|told|tells|asked|asks|replied|replies|wrote|writes|called|calls|mentioned|messaged|texted|emailed|confirmed|agreed|suggested|promised|wants|wanted|thinks|thought|sent|shared|ne|ko|se|ka|ki|ke|bhai|bhaiya|didi|ji|sir|madam|sahab|saab)(?![\p{L}\p{M}])""",
    )
    private val MENTION = Regex("""(?=@)(?<![\p{L}\p{N}@.])@(\p{L}[\p{L}\p{N}_]{1,30})""")
    private val SENDER_LINE = Regex(
        """(?m)^[ \t]*(?:\[[^\]\n]{4,30}\]\s{0,3}|[0-9]{1,2}[/.-][0-9]{1,2}[/.-][0-9]{2,4},?\s{1,3}[0-9]{1,2}:[0-9]{2}(?::[0-9]{2})?(?:\s?[APap][Mm])?\s{1,3}-\s{1,3})?(?-i:($CAP(?:[ ]$CAP){0,2})):[ \t]+\S""",
    )
    private val DEV_WORD = """[ऀ-ॣ०-ॿ]"""
    private val DEV_TITLE = Regex("""(?=[\p{L}\p{N}])(?<![\p{L}\p{M}])(?:श्री|श्रीमती|श्रीमान|सुश्री|डॉक्टर|डॉ|प्रोफेसर|प्रो)(?![\p{L}\p{M}])\.?\s{0,3}($DEV_WORD{3,})""")
    private val DEV_JI = Regex("""(?=[\p{L}\p{N}])(?<![\p{L}\p{M}])($DEV_WORD{3,})\s{1,3}जी(?![\p{L}\p{M}])""")
    private val DEV_GAZ = Regex(
        """(?=[\p{L}\p{N}])(?<![\p{L}\p{M}])(${Gazetteer.NAMES_DEV.sortedByDescending { it.length }.joinToString("|")})(?![\p{L}\p{M}])(?:\s{1,3}(?:ने|को|से|का|की|के|भाई|दीदी|जी)(?![\p{L}\p{M}]))?""",
    )
    private val WHITESPACE = Regex("""\s+""")
    private val WORD = Regex("""[\p{L}]{2,}""")
    private val BARE = Regex("""(?=[\p{L}\p{N}])(?<![\p{L}\p{M}\p{N}'’#-])($CAP)""")

    private val PLACE_CUE = Regex(
        """(?=[\p{L}\p{N}])(?<![\p{L}\p{M}])(?i:in|at|to|from|near|reach|reached|reaching|visit|visiting|leaving|landed|arrive|arriving)\s{1,3}(${cityAlternation(false)})(?![\p{L}\p{M}])""",
        RegexOption.IGNORE_CASE,
    )
    private val PLACE_CAPITALISED = Regex("""(?=[\p{L}\p{N}])(?<![\p{L}\p{M}])(${cityAlternation(true)})(?![\p{L}\p{M}])""")
    private val PLACE_DEV = Regex("""(?=[\p{L}\p{N}])(?<![\p{L}\p{M}])(${Gazetteer.CITIES_DEV.sortedByDescending { it.length }.joinToString("|")})(?![\p{L}\p{M}])""")
    private val PLACE_SUFFIX = Regex(
        """(?=[\p{L}\p{N}])(?<![\p{L}\p{M}])((?-i:(?:\p{Lu}[\p{L}'’.-]{0,30}[ ]){1,3})(?:Airport|Station|Junction|Mall|Park|Road|Nagar|Colony|Market|Temple|Beach|Fort|Palace|Lake|Circle|Chowk|Bazaar|Bazar|Terminal|Avenue))(?![\p{L}\p{M}])""",
    )
    private val ORG_SUFFIX = Regex(
        """(?=[\p{L}\p{N}])(?<![\p{L}\p{M}])(Pvt\.?\s{0,3}Ltd\.?|Private\s{1,3}Limited|Limited|Ltd\.?|LLP|Inc\.?|LLC|Corp\.?|Corporation|Bank|Technologies|Solutions|Industries|Airlines|Airways|Enterprises|Systems|Labs|Pharma|Motors|Hospitals?|University|Foundation)(?![\p{L}\p{M}])""",
    )

    private fun cityAlternation(capitalised: Boolean): String {
        val all = (Gazetteer.CITIES + Gazetteer.CITY_PHRASES).sortedByDescending { it.length }
        return all.joinToString("|") { c ->
            val shown = if (capitalised) c.split(' ').joinToString("[ ]") { w -> w.replaceFirstChar { it.uppercase() }.let { Regex.escape(it) } } else c.replace(" ", "\\s{1,3}")
            shown
        }
    }

    private val PLACE_LEAD = setOf("at", "in", "near", "on", "via", "hotel", "resort", "restaurant", "cafe", "airport", "station", "mall", "hospital", "clinic", "bank")

    private class Found(val start: Int, val end: Int, val value: String, val conf: Float)

    fun extract(masked: String, sentences: List<Span>): List<Extraction> {
        val out = ArrayList<Extraction>()
        for (f in people(masked, sentences)) out.add(Extraction(ExtractionKind.PERSON, f.value, f.start, f.end, f.conf, RuleExtractor.ID))
        for (f in places(masked)) out.add(Extraction(ExtractionKind.PLACE, f.value, f.start, f.end, f.conf, RuleExtractor.ID))
        for (f in orgs(masked)) out.add(Extraction(ExtractionKind.ORG, f.value, f.start, f.end, f.conf, RuleExtractor.ID))
        return out
    }

    // ---------- people ----------

    /** Keeps the leading run of name-like tokens in [start, end); null when even the first token is not a name. */
    private fun nameRange(m: String, start: Int, end: Int, notName: (String) -> Boolean = Gazetteer::isNotName): IntRange? {
        var cur = start
        var lastEnd = -1
        while (cur < end) {
            var e = cur
            while (e < end && m[e] != ' ') e++
            val token = m.substring(cur, e)
            if (token.length < 2 || notName(token)) break
            lastEnd = e
            cur = e + 1
        }
        return if (lastEnd < 0) null else start until lastEnd
    }

    private fun people(m: String, sentences: List<Span>): List<Found> {
        val out = ArrayList<Found>()
        fun add(r: IntRange?, conf: Float, prefix: String = "") {
            if (r == null) return
            out.add(Found(r.first, r.last + 1, prefix + m.substring(r.first, r.last + 1), conf))
        }
        for (mt in TITLE.findAll(g(m))) {
            val g = mt.groups[3]!!
            val r = nameRange(m, g.range.first, g.range.last + 1) ?: continue
            val title = mt.groupValues[1]
            val shown = if (title in setOf("Dr", "Mr", "Mrs", "Ms", "Prof")) "$title. " else "$title "
            out.add(Found(mt.range.first, r.last + 1, shown + m.substring(r.first, r.last + 1), 0.9f))
        }
        for (mt in AFTER_CUE.findAll(g(m))) {
            val g = mt.groups[1]!!
            add(nameRange(m, g.range.first, g.range.last + 1), 0.85f)
        }
        for (mt in BEFORE_VERB.findAll(g(m))) {
            val g = mt.groups[1]!!
            add(nameRange(m, g.range.first, g.range.last + 1), 0.85f)
        }
        for (mt in MENTION.findAll(g(m))) {
            val g = mt.groups[1]!!
            val name = g.value.trimEnd('.', '_')
            if (name.length >= 2) out.add(Found(g.range.first, g.range.first + name.length, name, 0.85f))
        }
        for (mt in SENDER_LINE.findAll(g(m))) {
            val g = mt.groups[1]!!
            val r = nameRange(m, g.range.first, g.range.last + 1) ?: continue
            if (r.last != g.range.last) continue // a label such as "Total Amount:" - some token is not a name
            if (!looksLikeChatLine(m, g.range.last + 2)) continue
            add(r, 0.8f)
        }
        for (mt in DEV_TITLE.findAll(g(m))) {
            val g = mt.groups[1]!!
            if (g.value in Gazetteer.DEV_NOT_NAMES) continue
            out.add(Found(mt.range.first, g.range.last + 1, m.substring(mt.range.first, g.range.last + 1), 0.85f))
        }
        for (mt in DEV_JI.findAll(g(m))) {
            val g = mt.groups[1]!!
            if (g.value in Gazetteer.DEV_NOT_NAMES) continue
            add(g.range, 0.8f)
        }
        for (mt in DEV_GAZ.findAll(g(m))) {
            val g = mt.groups[1]!!
            val withParticle = mt.range.last > g.range.last
            add(g.range, if (withParticle) 0.85f else 0.75f)
        }
        out += bareCapitalised(m, sentences)
        return out
    }

    /** "Fare: 500", "Seat: 12A": what follows a label is a value, a chat line has words. At least one word of two letters. */
    private fun looksLikeChatLine(m: String, from: Int): Boolean {
        var run = 0
        var i = from
        while (i < m.length && m[i] != '\n') {
            if (m[i].isLetter()) { run++; if (run >= 2) return true } else run = 0
            i++
        }
        return false
    }

    /** Capitalised words in the middle of a sentence, in text that is otherwise ordinary sentence case. */
    private fun bareCapitalised(m: String, sentences: List<Span>): List<Found> {
        val words = WORD.findAll(g(m)).toList()
        if (words.size < 2) return emptyList()
        val letters = m.count { it.isLetter() }
        val upper = m.count { it.isUpperCase() }
        if (letters > 0 && upper * 10 > letters * 6) return emptyList() // SHOUTING / all caps text
        val sentenceStarts = sentences.map { it.start }.toHashSet()
        var capitalised = 0
        for (w in words) {
            if (w.range.first in sentenceStarts) continue
            if (w.value[0].isUpperCase() && !w.value.all { it.isUpperCase() }) capitalised++
        }
        if (words.size >= 6 && capitalised * 100 > words.size * 35) return emptyList() // Title Case text
        val accepted = ArrayList<IntRange>()
        val firstAlnums = HashMap<Int, Int>()
        var blockedEnd = -10 // end of a phrase already ruled out (place / ALL CAPS name): its next capitalised word is part of it
        for (mt in BARE.findAll(g(m))) {
            val g = mt.groups[1]!!
            val idx = Sentences.indexAt(sentences, g.range.first)
            if (idx < 0) continue
            val sp = sentences[idx]
            // look back from the word instead of copying the sentence up to it: a long sentence full of names stays linear
            val firstAlnum = firstAlnums.getOrPut(idx) {
                var i = sp.start
                while (i < sp.end && !m[i].isLetterOrDigit()) i++
                i
            }
            if (firstAlnum >= g.range.first) continue // first word of the sentence
            var pe = g.range.first
            while (pe > sp.start && m[pe - 1].isWhitespace()) pe--
            val prevChar = m[pe - 1]
            if (prevChar in ".!?:") continue
            var pw = pe
            while (pw > sp.start && m[pw - 1].isLetter()) pw--
            val prevWord = m.substring(pw, pe)
            val inPhrase = g.range.first == blockedEnd + 2 && m[blockedEnd + 1] == ' '
            val afterPlaceCue = prevWord.lowercase(Locale.ROOT) in PLACE_LEAD // a place or an organisation
            val afterAllCaps = prevWord.length >= 2 && prevWord.all { it.isUpperCase() } // part of an ALL CAPS name ("ABC Store")
            if (inPhrase || afterPlaceCue || afterAllCaps) { blockedEnd = g.range.last; continue }
            // "Taj Palace", "Hyatt Regency": the first word is a brand, the rest of the name belongs to it
            if (g.value.lowercase(Locale.ROOT) in BRAND_WORDS) { blockedEnd = g.range.last; continue }
            if (g.value.length < 3 || Gazetteer.isNotName(g.value)) continue
            val after = m.substring(g.range.last + 1, minOf(m.length, g.range.last + 14)).trimStart()
            if (ORG_SUFFIX.matchAt(after, 0) != null) continue
            accepted.add(g.range)
        }
        val out = ArrayList<Found>()
        var i = 0
        while (i < accepted.size) {
            var r = accepted[i]
            while (i + 1 < accepted.size && accepted[i + 1].first == r.last + 2 && m[r.last + 1] == ' ') {
                r = r.first..accepted[i + 1].last
                i++
            }
            out.add(Found(r.first, r.last + 1, m.substring(r.first, r.last + 1), 0.6f))
            i++
        }
        return out
    }

    // ---------- places ----------

    /** Hotel and restaurant brands: a capitalised word that follows one is part of its name, not a person. */
    private val BRAND_WORDS = setOf(
        "taj", "hyatt", "marriott", "hilton", "oberoi", "itc", "radisson", "novotel", "ibis", "treebo", "oyo", "sheraton", "westin",
        "ramada", "trident",
    )

    private fun places(m: String): List<Found> {
        val out = ArrayList<Found>()
        for (mt in PLACE_CUE.findAll(g(m))) {
            val g = mt.groups[1]!!
            out.add(Found(g.range.first, g.range.last + 1, m.substring(g.range.first, g.range.last + 1), 0.85f))
        }
        for (mt in PLACE_CAPITALISED.findAll(g(m))) {
            val g = mt.groups[1]!!
            out.add(Found(g.range.first, g.range.last + 1, m.substring(g.range.first, g.range.last + 1), 0.75f))
        }
        for (mt in PLACE_DEV.findAll(g(m))) {
            val g = mt.groups[1]!!
            out.add(Found(g.range.first, g.range.last + 1, g.value, 0.75f))
        }
        for (mt in PLACE_SUFFIX.findAll(g(m))) {
            val g = mt.groups[1]!!
            val r = trimLeadingCommon(m, g.range.first, g.range.last + 1) ?: continue
            out.add(Found(r.first, r.last + 1, m.substring(r.first, r.last + 1), 0.8f))
        }
        return out
    }

    /** Drops leading common words ("Thanks", "At") from a capitalised phrase; null if only common words are left. */
    private fun trimLeadingCommon(m: String, start: Int, end: Int): IntRange? {
        var s = start
        while (s < end) {
            var e = s
            while (e < end && m[e] != ' ') e++
            val token = m.substring(s, e)
            if (!Gazetteer.isCommonWord(token) && !Lexicon.WEEKDAYS.map.containsKey(Lexicon.norm(token)) &&
                !Lexicon.MONTHS.map.containsKey(Lexicon.norm(token))
            ) {
                return s until end
            }
            s = e + 1
        }
        return null
    }

    // ---------- organisations ----------

    private fun orgs(m: String): List<Found> {
        val out = ArrayList<Found>()
        for (mt in ORG_SUFFIX.findAll(g(m))) {
            val suffix = mt.groups[1]!!
            // walk back over capitalised / all-caps words (at most four) separated by single spaces
            var start = suffix.range.first
            var count = 0
            while (count < 4) {
                val prevEnd = start - 1
                if (prevEnd < 1 || m[prevEnd] != ' ') break
                var b = prevEnd
                while (b > 0 && (m[b - 1].isLetterOrDigit() || m[b - 1] in "&'’.-")) b--
                if (b == prevEnd || !m[b].isUpperCase()) break
                start = b
                count++
            }
            // trim leading common words ("Thanks HDFC Bank")
            var s = start
            while (s < suffix.range.first) {
                var e = s
                while (e < suffix.range.first && m[e] != ' ') e++
                val token = m.substring(s, e)
                if (Gazetteer.isCommonWord(token) && token.lowercase(Locale.ROOT) !in BRAND_ORGS) { s = e + 1 } else break
            }
            if (s >= suffix.range.first) continue
            val end = suffix.range.last + 1
            out.add(Found(s, end, m.substring(s, end).replace(WHITESPACE, " "), 0.8f))
        }
        return out
    }

    /** Brands that are on the common-word list but are fine as the head of an organisation name. */
    private val BRAND_ORGS = setOf("hdfc", "icici", "sbi", "axis", "kotak", "pnb", "indigo", "vistara", "spicejet", "akasa", "emirates", "apple", "google", "amazon", "microsoft")
}
