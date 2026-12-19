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
 * dropped (a zero-width space inside "pass\u200Bword" or "evil\u200B.com" hides nothing), and the Cyrillic and Greek letters that look Latin made
 * Latin (a Cyrillic "Т" cannot hide a "Title:"). A word that mixes Latin with Cyrillic or Greek letters is refused outright: no honest
 * digest in English, Hindi or Hinglish has one. The text kept is the answer as written, less the invisible characters that carry nothing
 * ([stripInvisible]): only the zero-width joiner and non-joiner stay, which Devanagari needs.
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
     * (upi:, intent:, tel:, mailto:, ...), "www.", any name with a dot and a 2–24 letter ending (pay.dev, bit.co/x, claim-now.app), an
     * IPv4 address, or a mail or UPI address (refund@ybl).
     */
    private val LINK = Regex(
        """(?i)\b[a-z][a-z0-9+.\-]*:\s*//""" +
            """|\b(?:upi|intent|tel|mailto|sms|smsto|mms|geo|market|whatsapp|javascript|data|file|content|tg|fb|skype|viber|sip)\s*:""" +
            """|\bwww\.""" +
            """|\b[a-z0-9](?:[a-z0-9\-]*[a-z0-9])?\.[a-z]{2,24}\b""" +
            """|\b\d{1,3}(?:\.\d{1,3}){3}\b""" +
            """|[a-z0-9._\-]+@[a-z][a-z0-9.\-]*""",
    )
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
        if (LINK.containsMatchIn(check) || SECRET.containsMatchIn(check) || LABEL_INSIDE.containsMatchIn(check)) return null
        if (SensitivityRules.classify(all, Sensitivity.GENERAL) == Sensitivity.SENSITIVE) return null
        if (SensitivityRules.classify(check, Sensitivity.GENERAL) == Sensitivity.SENSITIVE) return null
        return ParsedDigest(t, s, todos.distinctBy { it.lowercase() })
    }

    /** [s] without the invisible format characters that carry nothing (zero-width space, word joiner, soft hyphen, BOM, ...); the
     *  zero-width joiner and non-joiner stay, since Devanagari conjuncts need them. */
    internal fun stripInvisible(s: String): String = buildString(s.length) {
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            if (cp == ZWNJ || cp == ZWJ || Character.getType(cp) != Character.FORMAT.toInt()) appendCodePoint(cp)
            i += Character.charCount(cp)
        }
    }

    /** The copy every check reads: NFKC, no format character at all (ZWJ and ZWNJ included), look-alike letters made Latin. */
    internal fun folded(s: String): String {
        val n = Normalizer.normalize(s, Normalizer.Form.NFKC)
        return buildString(n.length) {
            var i = 0
            while (i < n.length) {
                val cp = n.codePointAt(i)
                if (Character.getType(cp) != Character.FORMAT.toInt()) {
                    val c = LOOK_ALIKE[cp]
                    if (c != null) append(c) else appendCodePoint(cp)
                }
                i += Character.charCount(cp)
            }
        }
    }

    /** True when one word (letters and marks, format characters ignored) has both Latin letters and Cyrillic or Greek ones. */
    internal fun mixesScripts(s: String): Boolean {
        val n = Normalizer.normalize(s, Normalizer.Form.NFKC)
        var latin = false
        var other = false
        var i = 0
        while (i <= n.length) {
            val cp = if (i < n.length) n.codePointAt(i) else ' '.code
            val type = Character.getType(cp)
            when {
                type == Character.FORMAT.toInt() -> {}
                Character.isLetter(cp) || type == Character.NON_SPACING_MARK.toInt() || type == Character.COMBINING_SPACING_MARK.toInt() -> {
                    when (Character.UnicodeScript.of(cp)) {
                        Character.UnicodeScript.LATIN -> latin = true
                        Character.UnicodeScript.CYRILLIC, Character.UnicodeScript.GREEK -> other = true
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

    /** Cyrillic and Greek letters drawn like Latin ones, to the Latin letter (lower case: every check ignores case). */
    private val LOOK_ALIKE: Map<Int, Char> = buildMap {
        fun put(from: String, to: String) = from.forEachIndexed { k, c -> put(c.code, to[k]) }
        // Cyrillic
        put("АВЕЅІЈКМНОРСТХУԁһіјӏѕаеорсухԛԝѵ", "abesijkmhopctxydhijlsaeopcyxqwv")
        // Greek
        put("ΑΒΕΖΗΙΚΜΝΟΡΤΥΧαικνορτυχ", "abezhikmnoptyxaiknoptux")
    }
}
