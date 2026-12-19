package io.github.namanwtf.engram.core.ai

import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.store.SensitivityRules
import java.text.Normalizer

/** Atom's digest of one capture, as [DigestParser] read it from the answer: a title, a summary, and up to five to-dos. */
data class ParsedDigest(val title: String, val summary: String, val todos: List<String>)

/**
 * Reads the answer to an [AiTask.DIGEST] request (D390). Strict: the answer is the provider's text, made from captured text that may
 * hold anything, so only the exact shape the template asks for is accepted, and anything else gives null, which keeps the rules'
 * title, summary and to-dos as they are. Nothing in the answer is ever followed: it is only words to show.
 *
 * Accepted: one "Title:" line, then one "Summary:" line, then at most [MAX_TODOS] "To-do:" lines, blank lines aside, and nothing else
 * (no line before, between or after, no second title or summary). Each part has a length limit and must say something. The answer
 * is refused whole when it is longer than [MAX_CHARS], when a part holds a label word again ("Summary: ... Title: ..."), a link of any
 * kind ([LINK]), the words of a secret, or looks like one ([SensitivityRules]): a capture that held one is never sent, so a digest that
 * holds one was made up or planted. A false refusal costs nothing but Atom's digest: the rules' one stays.
 *
 * Those checks run on a folded copy ([folded]): NFKC (full-width letters and dots become plain ones), every invisible format character
 * and blank letter dropped (a zero-width space or a Hangul filler inside "pass\u200Bword" or "evil\u3164.com" hides nothing), the
 * ideographic full stops made dots, and the letters that look Latin made Latin (a Cyrillic "Т" cannot hide a "Title:", nor small
 * capitals a "password"). A word that mixes Latin with Cyrillic, Greek, Armenian or Cherokee letters is refused outright: no honest
 * digest in English, Hindi or Hinglish has one. The text kept is the answer as written, less the invisible characters and blank
 * letters that carry nothing ([stripInvisible]): only the zero-width joiner and non-joiner stay, which Devanagari needs. D396, D397.
 */
object DigestParser {
    /** The longest answer read; the request asks for [AiTask.DIGEST]'s 900 characters, a little over is a model counting loosely. */
    const val MAX_CHARS = 1_200
    const val MAX_TITLE_CHARS = 120
    const val MAX_SUMMARY_CHARS = 600
    const val MAX_TODO_CHARS = 200
    const val MAX_TODOS = 5

    private enum class Label { TITLE, SUMMARY, TODO }

    /** The label words a line may start with, any case, with the colon (ASCII or full-width). */
    private val LABEL = Regex("""^(title|summary|to-?\s?do)\s*[:：]\s*(.*)$""", RegexOption.IGNORE_CASE)
    /** A label word with its colon inside a part: a line of the data copied into the answer, or one planted to look like a part. */
    private val LABEL_INSIDE = Regex("""(?i)\b(title|summary|to-?\s?do)\s*[:：]""")
    /** The words of a secret anywhere, even glued to other letters: a digest has no business naming one. */
    private val SECRET = Regex("""(?i)otp(?![a-z])|one[- ]?time (?:password|code)|passcode|password|passwd|cvv|ओटीपी|पासवर्ड""")
    /**
     * A link of any kind, read on the [folded] copy: a scheme with "//" (https://, upi://, ftp://), a scheme a phone opens without one
     * (upi:, intent:, tel:, mailto:, ...), "www.", an IPv4 address, or a mail or UPI address (refund@ybl). A name with a dot and a
     * 2–24 letter ending is [DOMAIN]'s.
     */
    private val LINK = Regex(
        """(?i)\b[a-z][a-z0-9+.\-]*:\s*//""" +
            """|\b(?:upi|intent|tel|mailto|sms|smsto|mms|geo|market|whatsapp|javascript|data|file|content|tg|fb|skype|viber|sip)\s*:""" +
            """|\bwww\.""" +
            """|\b\d{1,3}(?:\.\d{1,3}){3}\b""" +
            """|[a-z0-9._\-]+@[a-z][a-z0-9.\-]*""",
    )
    /** A name with a dot and a 2–24 letter ending (pay.dev, bit.co/x, Amazon.in), read on the [folded] copy; see [hasDomain]. */
    private val DOMAIN = Regex("""(?i)\b([a-z0-9](?:[a-z0-9\-]*[a-z0-9])?)\.[a-z]{2,24}\b""")
    /**
     * Short words written with a dot and often no space after it ("S.No", "Dr.Sharma", "St.Mary", "Pvt.Ltd", "Smt.Devi"): before a
     * dot, one of these starts no web address unless a path, a port or another dotted part follows (D397).
     */
    private val ABBREVIATIONS = setOf(
        "s", "no", "nos", "dr", "mr", "mrs", "ms", "st", "sr", "jr", "pvt", "ltd", "co", "rs", "sh", "shri", "smt", "kum", "prof",
        "vs", "etc", "govt", "dept", "ref", "rd", "mt", "ft", "approx",
    )
    /** In [SECRET]'s copy only: a zero beside a letter read as the letter o ("0TP", "passw0rd"). */
    private val ZERO_AS_O = Regex("""(?i)(?<=[a-z])0|0(?=[a-z])""")
    /** "To-do: none": the model saying there is nothing to do. */
    private val NOTHING = setOf("none", "nothing", "-", "—", "n/a", "na", "no", "कुछ नहीं", "kuch nahi", "kuch nahin")

    fun parse(answer: String): ParsedDigest? {
        if (answer.length > MAX_CHARS) return null
        val text = stripInvisible(AiProtocol.clean(answer))
        var title: String? = null
        var summary: String? = null
        val todos = ArrayList<String>()
        for (raw in text.lines()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            val m = LABEL.matchEntire(line) ?: return null
            val label = when (m.groupValues[1].lowercase().replace(Regex("""[\s-]"""), "")) {
                "title" -> Label.TITLE
                "summary" -> Label.SUMMARY
                else -> Label.TODO
            }
            val value = m.groupValues[2].trim()
            when (label) {
                Label.TITLE -> {
                    if (title != null || summary != null || todos.isNotEmpty()) return null
                    title = value.takeIf { it.isNotEmpty() && it.length <= MAX_TITLE_CHARS } ?: return null
                }
                Label.SUMMARY -> {
                    if (title == null || summary != null || todos.isNotEmpty()) return null
                    summary = value.takeIf { it.isNotEmpty() && it.length <= MAX_SUMMARY_CHARS } ?: return null
                }
                Label.TODO -> {
                    if (summary == null) return null
                    if (value.lowercase().trimEnd('.') in NOTHING) continue
                    if (value.isEmpty() || value.length > MAX_TODO_CHARS) return null
                    todos += value
                    if (todos.size > MAX_TODOS) return null
                }
            }
        }
        val t = title ?: return null
        val s = summary ?: return null
        val all = (listOf(t, s) + todos).joinToString("\n")
        if (mixesScripts(all)) return null
        val check = folded(all)
        if (LINK.containsMatchIn(check) || hasDomain(check) || LABEL_INSIDE.containsMatchIn(check)) return null
        if (SECRET.containsMatchIn(check) || SECRET.containsMatchIn(ZERO_AS_O.replace(check, "o"))) return null
        if (SensitivityRules.classify(all, Sensitivity.GENERAL) == Sensitivity.SENSITIVE) return null
        if (SensitivityRules.classify(check, Sensitivity.GENERAL) == Sensitivity.SENSITIVE) return null
        return ParsedDigest(t, s, todos.distinctBy { it.lowercase() })
    }

    /**
     * True when [s] (the [folded] copy) holds a name with a dot and a 2–24 letter ending. A short word of [ABBREVIATIONS] before the
     * dot ("S.No", "Dr.Sharma") is not one, unless a path, port, query or another dotted part follows ("dr.com/x", "st.mary.com").
     */
    private fun hasDomain(s: String): Boolean = DOMAIN.findAll(s).any { m ->
        if (m.groupValues[1].lowercase() !in ABBREVIATIONS) return@any true
        val next = s.getOrNull(m.range.last + 1)
        next == '/' || next == ':' || next == '?' || next == '#' || (next == '.' && s.getOrNull(m.range.last + 2)?.isLetterOrDigit() == true)
    }

    /**
     * [s] without the characters that show nothing: the invisible format characters (zero-width space, word joiner, soft hyphen,
     * BOM, ...) and the blank letters ([BLANK]: Hangul fillers, the blank Braille pattern). The zero-width joiner and non-joiner stay,
     * since Devanagari conjuncts need them.
     */
    internal fun stripInvisible(s: String): String = buildString(s.length) {
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            if (cp == ZWNJ || cp == ZWJ || (Character.getType(cp) != Character.FORMAT.toInt() && cp !in BLANK)) appendCodePoint(cp)
            i += Character.charCount(cp)
        }
    }

    /**
     * The copy every check reads: NFKC, no format character at all (ZWJ and ZWNJ included), no blank letter ([BLANK]) or other mark
     * that shows nothing ([UNSEEN]), the ideographic and small full stops made a dot (a browser takes them for one), look-alike letters
     * made Latin ([LOOK_ALIKE]).
     */
    internal fun folded(s: String): String {
        val n = Normalizer.normalize(micro(s), Normalizer.Form.NFKC)
        return buildString(n.length) {
            var i = 0
            while (i < n.length) {
                val cp = n.codePointAt(i)
                when {
                    Character.getType(cp) == Character.FORMAT.toInt() || cp in BLANK || cp in UNSEEN -> {}
                    cp in DOTS -> append('.')
                    else -> {
                        val c = LOOK_ALIKE[cp]
                        if (c != null) append(c) else appendCodePoint(cp)
                    }
                }
                i += Character.charCount(cp)
            }
        }
    }

    /**
     * True when one word (letters and marks, format characters and blanks ignored) has both Latin letters and Cyrillic, Greek,
     * Armenian or Cherokee ones, the scripts with letters drawn like Latin ones. The micro sign and the Greek mu count as a Latin u ("500µg").
     */
    internal fun mixesScripts(s: String): Boolean {
        val n = Normalizer.normalize(micro(s), Normalizer.Form.NFKC)
        var latin = false
        var other = false
        var i = 0
        while (i <= n.length) {
            val cp = if (i < n.length) n.codePointAt(i) else ' '.code
            val type = Character.getType(cp)
            when {
                type == Character.FORMAT.toInt() || cp in BLANK || cp in UNSEEN -> {}
                Character.isLetter(cp) || type == Character.NON_SPACING_MARK.toInt() || type == Character.COMBINING_SPACING_MARK.toInt() -> {
                    when (Character.UnicodeScript.of(cp)) {
                        Character.UnicodeScript.LATIN -> latin = true
                        Character.UnicodeScript.CYRILLIC, Character.UnicodeScript.GREEK,
                        Character.UnicodeScript.ARMENIAN, Character.UnicodeScript.CHEROKEE -> other = true
                        else -> {}
                    }
                    if (latin && other) return true
                }
                else -> { latin = false; other = false }
            }
            i += if (i < n.length) Character.charCount(cp) else 1
        }
        return false
    }

    private const val ZWNJ = 0x200C
    private const val ZWJ = 0x200D
    /** The micro sign, and the Greek mu NFKC makes of it ("500µg" written either way), read as a Latin u, in the checks' copy only:
     *  a u it stands for can only make a word of the checks match, never hide one. */
    private fun micro(s: String) = s.replace('\u00B5', 'u').replace('\u03BC', 'u')

    /** Letters that draw nothing: the Hangul fillers (choseong, jungseong, compatibility, half-width) and the blank Braille pattern. */
    private val BLANK = setOf(0x115F, 0x1160, 0x3164, 0xFFA0, 0x2800)
    /** Marks that draw nothing, dropped from the checks' copy only: the combining grapheme joiner, Khmer's inherent vowels, and the
     *  variation selectors (an emoji keeps its own in the text kept). */
    private val UNSEEN: Set<Int> = buildSet {
        add(0x034F); add(0x17B4); add(0x17B5)
        addAll(0xFE00..0xFE0F); addAll(0xE0100..0xE01EF)
    }
    /** The ideographic, half-width ideographic and small full stops: a browser reads each as the dot of an address. */
    private val DOTS = setOf(0x3002, 0xFF61, 0xFE52)

    /**
     * Letters drawn like Latin ones, to that Latin letter (lower case: every check ignores case). Partial by design (D397): not the
     * full confusable skeleton of UTS #39, only the look-alikes a planted answer would reach for first, since a letter missed here can
     * still be caught by [mixesScripts], and one caught wrongly costs nothing but Atom's digest (the rules' one stays).
     */
    private val LOOK_ALIKE: Map<Int, Char> = buildMap {
        fun put(from: String, to: String) {
            require(from.codePointCount(0, from.length) == to.length)
            var i = 0
            var k = 0
            while (i < from.length) {
                val cp = from.codePointAt(i)
                put(cp, to[k++])
                i += Character.charCount(cp)
            }
        }
        // Cyrillic
        put("АВЕЅІЈКМНОРСТХУԁһіјӏѕаеорсухԛԝѵ", "abesijkmhopctxydhijlsaeopcyxqwv")
        // Greek
        put("ΑΒΕΖΗΙΚΜΝΟΡΤΥΧαικνορτυχ", "abezhikmnoptyxaiknoptux")
        // Armenian (a word mixing it with Latin is refused anyway; this catches a whole word of it, "օ" for o)
        put("\u0585\u0578\u057D\u0570\u0581\u0566", "ounhgq")
        // Latin IPA letters and the dotless i and j
        put("\u0251\u0261\u0269\u0131\u0237\u028B\u026F\u0250", "agiijvwa")
        // Latin small capitals
        put(
            "\u1D00\u0299\u1D04\u1D05\u1D07\uA730\u0262\u029C\u026A\u1D0A\u1D0B\u029F\u1D0D" +
                "\u0274\u1D0F\u1D18\uA7AF\u0280\uA731\u1D1B\u1D1C\u1D20\u1D21\u028F\u1D22",
            "abcdefghijklmnopqrstuvwyz",
        )
    }
}
