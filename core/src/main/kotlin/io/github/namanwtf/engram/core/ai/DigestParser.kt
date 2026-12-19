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

    /**
     * The label words a line may start with, any case, with the colon (ASCII or full-width). Spaces and tabs only, not `\s`: this
     * pattern accepts, and ICU's wider `\s` would accept more on the phone than the tests check.
     */
    private val LABEL = Regex("""^(title|summary|to-?[ \t]?do)[ \t]*[:：][ \t]*(.*)$""", RegexOption.IGNORE_CASE)
    /**
     * A label word with its colon inside a part: a line of the data copied into the answer, or one planted to look like a part. No
     * word boundary before it, so "subtitle:" is refused too (D397: `\b` is ASCII on the JVM and Unicode on Android).
     */
    private val LABEL_INSIDE = Regex("""(?i)(title|summary|to-?\s?do)\s*[:：]""")
    /** The words of a secret anywhere, even glued to other letters: a digest has no business naming one. */
    private val SECRET = Regex("""(?i)otp(?![a-z])|one[- ]?time (?:password|code)|passcode|password|passwd|cvv|ओटीपी|पासवर्ड""")
    /**
     * A link of any kind, read on the [folded] copy: a scheme with "//" (https://, upi://, content://), a scheme a phone opens without
     * one (upi:, intent:, tel:, mailto:, ...), `data:` with nothing or a MIME type before its "," or ";", and `file:/` (the shapes
     * only: "The data: sales rose" and "File: report.pdf" are prose, D397), "www.", an IPv4 address, or a mail or UPI address
     * (refund@ybl). A name with a dot and an ending is [DOMAIN]'s.
     *
     * No pattern here uses `\b`, `\d` or `\w`: on the JVM they are ASCII only, on Android (ICU) they are Unicode, so `refünd.com`
     * would be read differently on the phone than in the tests. Word edges are written out ([EDGE_BEFORE], [EDGE_AFTER]) (D397).
     * `\s` is still used, but only in patterns that refuse, where ICU's wider match (every Unicode space) can only refuse more,
     * never less: around a scheme's colon, around a MIME type, and in [LABEL_INSIDE]. [LABEL], which accepts, uses
     * spaces and tabs only.
     *
     * The edge before a scheme word, `www.`, `data:` or `file:` is only "no letter or digit just before", so "hotel:" is not "tel:";
     * a "-", "_" or a mark before one does not protect it (`-tel:+91...`, `x_upi:pay`, U+0301 `www.evil` are refused). An IPv4
     * address needs only no digit or dot before it.
     */
    private val LINK = Regex(
        """(?i)\p{L}[\p{L}\p{N}+.\-]*:\s*//""" +
            """|$EDGE_BEFORE(?:upi|intent|tel|mailto|sms|smsto|mms|geo|market|whatsapp|javascript|tg|fb|skype|viber|sip)\s*:""" +
            """|${EDGE_BEFORE}data:(?:\s*,|\s*[a-z0-9.+\-]+/[a-z0-9.+\-]+\s*[,;])""" +
            """|${EDGE_BEFORE}file:/""" +
            """|${EDGE_BEFORE}www\.""" +
            """|(?<![\p{N}.])[0-9]{1,3}(?:\.[0-9]{1,3}){3}(?![0-9])""" +
            """|[\p{L}\p{N}\p{M}._\-]+@\p{L}[\p{L}\p{N}\p{M}.\-]*""",
    )
    /**
     * A name with a dot and an ending of 2 to 24 letters, in any script (pay.dev, bit.co/x, Amazon.in, café.com, भुगतान.com, evil.भारत,
     * pay.рф), read on the [folded] copy; see [hasDomain] for the file names it lets through.
     */
    private val DOMAIN = Regex(
        """[\p{L}\p{N}](?:[\p{L}\p{N}\p{M}\-]*[\p{L}\p{N}\p{M}])?\.(\p{L}[\p{L}\p{M}]{1,23})$EDGE_AFTER""",
    )
    /**
     * Everyday file extensions, none of them a top-level domain (checked against the ICANN section of the Public Suffix List; zip,
     * mov and md are endings there and are not here): "report.pdf" is a file name, not an address (D397).
     */
    private val FILE_EXTENSIONS = setOf(
        "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "jpg", "jpeg", "png", "gif", "heic", "webp", "txt", "csv", "odt", "ods",
        "odp", "rtf",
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
            val label = when (m.groupValues[1].lowercase().replace(Regex("""[ \t-]"""), "")) {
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
     * True when [s] (the [folded] copy) holds a [DOMAIN]. A file name with an ending of [FILE_EXTENSIONS] is not one when nothing
     * that continues an address follows it: the end, a space not followed by "/", a closing mark (, ; ! ) ' " ’ ” ।), or a dot that
     * ends the sentence. A "/", ":", "?", "#" or another dotted part keeps it an address ("report.pdf/claim", "report.pdf.com").
     */
    private fun hasDomain(s: String): Boolean = DOMAIN.findAll(s).any { m ->
        if (m.groupValues[1].lowercase() !in FILE_EXTENSIONS) return@any true
        val at = m.range.last + 1
        val c = s.getOrNull(at) ?: return@any false
        when {
            c in ",;!)'\"’”।" -> false
            c == ' ' || c == '\n' || c == '\t' -> s.substring(at).trimStart().firstOrNull() == '/'
            c == '.' -> s.getOrNull(at + 1).let { it != null && it != ' ' && it != '\n' }
            else -> true
        }
    }

    /**
     * [s] without the characters that show nothing ([invisible]: format characters, Unicode's default-ignorable code points, the
     * blank Braille pattern, unassigned code points). The zero-width joiner and non-joiner stay, since Devanagari conjuncts need them,
     * and so do the variation selectors, which pick how an emoji is drawn.
     */
    internal fun stripInvisible(s: String): String = buildString(s.length) {
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            val keep = cp == ZWNJ || cp == ZWJ || cp in 0xFE00..0xFE0F || cp in 0xE0100..0xE01EF || !invisible(cp)
            if (keep) appendCodePoint(cp)
            i += Character.charCount(cp)
        }
    }

    /**
     * A character that draws nothing, or nothing a reader can know: a format character (`\p{Cf}`), an unassigned code point (`\p{Cn}`),
     * a private-use one (`\p{Co}`, drawn only by a font that defines it), the Khitan filler U+16FE4, the blank Braille
     * pattern, or one of Unicode's Default_Ignorable_Code_Point set (soft hyphen, the combining grapheme joiner, the Hangul fillers,
     * Khmer's inherent vowels, the Mongolian variation selectors, the zero-width and direction marks, the invisible operators, the
     * variation selectors, the BOM, the Duployan and musical format controls, the tags and the rest of plane 14's ignorables).
     */
    private fun invisible(cp: Int): Boolean {
        val type = Character.getType(cp)
        if (type == Character.FORMAT.toInt() || type == Character.UNASSIGNED.toInt() || type == Character.PRIVATE_USE.toInt()) return true
        return cp == 0x00AD || cp == 0x034F || cp == 0x061C || cp in 0x115F..0x1160 || cp in 0x17B4..0x17B5 || cp in 0x180B..0x180F ||
            cp in 0x200B..0x200F || cp in 0x202A..0x202E || cp in 0x2060..0x206F || cp == 0x2800 || cp == 0x3164 ||
            cp in 0xFE00..0xFE0F || cp == 0xFEFF || cp == 0xFFA0 || cp in 0xFFF0..0xFFF8 || cp in 0x1BCA0..0x1BCA3 ||
            cp in 0x1D173..0x1D17A || cp in 0xE0000..0xE0FFF || cp == 0x16FE4
    }

    /**
     * The copy every check reads: NFKC, nothing that draws nothing ([invisible], ZWJ, ZWNJ and the variation selectors included), the
     * ideographic and small full stops made a dot (a browser takes them for one), look-alike letters made Latin ([LOOK_ALIKE]).
     */
    internal fun folded(s: String): String {
        val n = Normalizer.normalize(micro(s), Normalizer.Form.NFKC)
        return buildString(n.length) {
            var i = 0
            while (i < n.length) {
                val cp = n.codePointAt(i)
                when {
                    invisible(cp) -> {}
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
     * True when one word (letters and marks, [invisible] characters ignored) has both Latin letters and Cyrillic, Greek,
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
                invisible(cp) -> {}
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

    /** A word edge before: no letter or digit just before, the same on the JVM and on Android. A "-", "_" or mark is no edge. */
    private const val EDGE_BEFORE = """(?<![\p{L}\p{N}])"""
    /** A word edge after: no letter, digit or mark just after. */
    private const val EDGE_AFTER = """(?![\p{L}\p{N}\p{M}])"""

    private const val ZWNJ = 0x200C
    private const val ZWJ = 0x200D
    /** The micro sign, and the Greek mu NFKC makes of it ("500µg" written either way), read as a Latin u, in the checks' copy only:
     *  a u it stands for can only make a word of the checks match, never hide one. */
    private fun micro(s: String) = s.replace('\u00B5', 'u').replace('\u03BC', 'u')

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
