package io.github.namanwtf.engram.core.extract

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** A short title and a one-line summary of a capture, so a card reads like a sentence instead of raw text. */
data class Gist(val title: String, val summary: String) {
    companion object { val EMPTY = Gist("", "") }
}

/** One finding as the gist rules need it: a fresh [Extraction] or one stored in the database (kinds are the lower-case wire names). */
data class GistFact(
    val kind: String,
    val value: String,
    val start: Int,
    val end: Int,
    val confidence: Float,
    val epochMs: Long?,
    val attrs: Map<String, String>,
) {
    companion object {
        fun of(e: Extraction) = GistFact(e.kind.name.lowercase(), e.value, e.start, e.end, e.confidence, e.epochMs, e.attrs)
    }
}

/**
 * Titles and summaries by rules, on the phone, from what the extractor already found. In order:
 *  - a booking: "Flight to Delhi · Mon 9:40" (an appointment: "Dentist · Thu 4 pm");
 *  - a promise: "You said you'd send the deck to Riya" (someone else's: "Riya said they'd ...");
 *  - a question put to the person: "Riya asked about Friday" (or "Riya asked: ..." when no plain date is in it);
 *  - a deadline ([DeadlineRules], VERSION 2): what to do and by when, "Pay ₹1,240 · Fri 18 Dec";
 *  - a date: "Dentist · Thu 4 pm" (the sentence it is in, without the date words);
 *  - otherwise the first meaningful line, cleaned (greetings, bullets and bare links dropped, cut at a word).
 * The summary is the digest's ([CaptureDigestRules]): up to three fact lines, else the first two meaningful lines the title does not
 * already say (VERSION 1 had one line). Text in Devanagari gets Hindi words; Latin text
 * (English and Hinglish) gets English ones. Deterministic: the result depends only on the arguments (never on the clock or locale).
 * The person's own title and summary are kept apart (items.title, items.summary) and are never replaced by these.
 */
object GistRules {
    /**
     * Bumped when the rules change, so stored gists are made again at the next opening. 2: the summary is the digest's (D310). 3: no
     * title, line or stored to-do shows a code (D411); the remake also takes the codes out of the item's stored to-dos.
     */
    const val VERSION = 3
    const val MAX_TITLE = 60
    const val MAX_SUMMARY = 140

    /** The title and the summary of [CaptureDigestRules]; the summary's lines (up to three) are joined with a line break. */
    fun of(text: String, facts: List<GistFact>, ctx: ExtractionContext, ownTitle: String = ""): Gist {
        val d = CaptureDigestRules.of(text, facts, ctx, ownTitle)
        return Gist(d.title, d.summary.joinToString("\n"))
    }

    /** The title alone, from facts already filtered to the sure ones. */
    internal fun titleOf(
        text: String, sure: List<GistFact>, ctx: ExtractionContext, ownTitle: String, hindi: Boolean, deadline: String? = null, secret: Boolean = false,
        secretText: Boolean = secret,
    ): String =
        ((fromBooking(text, sure, ctx, hindi)
            ?: fromPromise(sure, ctx, hindi, secretText)
            ?: fromQuestion(text, sure, ctx, hindi, secretText)
            ?: deadline)
            // a title the rules made that would show a code ("Riya asked: Is the PIN 4821?") is the secret title instead (D411)
            ?.let { if (SecretWords.hides(it, secretText)) (if (hindi) SECRET_TITLE_HI else SECRET_TITLE) else it }
            // a secret code's date names nothing ("Valid till · Sat 10:20"), and a line holding the code is never the title (D317)
            ?: (if (secret) null else fromDate(text, sure, ctx, hindi)?.takeUnless { SecretWords.hides(it, secretText) })
            ?: (if (secret) (if (hindi) SECRET_TITLE_HI else SECRET_TITLE)
                else firstLines(text, ownTitle).firstOrNull { !SecretWords.hides(it, secretText) }?.let { cut(if (' ' in it) upperFirst(it) else it, MAX_TITLE) }))
            .orEmpty()

    /** The title of a text whose only content is a one-time, login or security code: the code itself is never shown (D317). */
    const val SECRET_TITLE = "Sign-in or one-time code"
    const val SECRET_TITLE_HI = "साइन-इन या एक बार का कोड"

    /** [SECRET_TITLE] in the language of [text]. */
    fun secretTitle(text: CharSequence): String = if (isMostlyDevanagari(text.toString())) SECRET_TITLE_HI else SECRET_TITLE


    // ---- the rules -----------------------------------------------------------------------------------------------------------

    private fun fromBooking(text: String, facts: List<GistFact>, ctx: ExtractionContext, hindi: Boolean): String? {
        val b = facts.firstOrNull { it.kind == "booking" && it.attrs["status"].let { s -> s == null || s == "confirmed" } } ?: return null
        val type = b.attrs[BookingAttrs.TYPE].orEmpty()
        val start = b.attrs[BookingAttrs.START]?.toLongOrNull() ?: b.epochMs
        val dayOnly = b.attrs["startPrecision"] == Precision.DAY
        val whenText = start?.let { formatWhen(it, dayOnly, ctx, hindi) }
        val to = b.attrs[BookingAttrs.TO]?.trim().orEmpty()
        val what = when {
            type in TRAVEL && to.isNotEmpty() -> if (hindi) "$to ${hiTravel(type)}" else "${enTravel(type)} to $to"
            type == "hotel" -> if (hindi) "होटल" + (if (to.isNotEmpty()) " ($to)" else "") else "Hotel" + (if (to.isNotEmpty()) " in $to" else "")
            type in TRAVEL -> if (hindi) hiTravel(type) else enTravel(type)
            else -> appointmentSubject(text, b, facts) ?: return null
        }
        return joinWhen(what, whenText)
    }

    private fun fromPromise(facts: List<GistFact>, ctx: ExtractionContext, hindi: Boolean, secretText: Boolean): String? {
        val p = facts.firstOrNull { it.kind == "promise" } ?: return null
        val what = clean(p.attrs[PromiseAttrs.WHAT] ?: p.value).ifEmpty { return null }
        val mine = p.attrs[PromiseAttrs.WHO] != "them"
        val who = ctx.sender?.trim()?.takeIf { it.isNotEmpty() }
        val sentence = when {
            hindi && mine -> "आपने कहा था: $what"
            hindi -> "${who ?: "किसी"} ने कहा था: $what"
            mine -> "You said you'd ${lowerFirst(what)}"
            else -> "${who ?: "They"} said they'd ${lowerFirst(what)}"
        }
        return titled(sentence, hindi, secretText)
    }

    /** [sentence] cut to a title; the secret title when the whole of it would show a code (D411), before a cut could split the code. */
    private fun titled(sentence: String, hindi: Boolean, secretText: Boolean): String =
        if (SecretWords.hides(sentence, secretText)) (if (hindi) SECRET_TITLE_HI else SECRET_TITLE) else cut(sentence, MAX_TITLE)

    private fun fromQuestion(text: String, facts: List<GistFact>, ctx: ExtractionContext, hindi: Boolean, secretText: Boolean): String? {
        val q = facts.firstOrNull { it.kind == "question" && it.attrs[QuestionAttrs.ASKED_OF] == "me" } ?: return null
        // the sender of the item only: a person forgotten from the item (sender cleared) is not named again from a fact's details
        val asker = ctx.sender?.trim()?.takeIf { it.isNotEmpty() }
        // a plain date word in the question names what it is about ("Friday"); one that could mean two days ("kal") does not
        val date = facts.firstOrNull { it.kind == "date" && it.start >= q.start && it.end <= q.end && it.attrs[DateAttrs.AMBIGUOUS] != "true" }
        val sentence = if (date != null) {
            val about = date.value.trim()
            if (hindi) "${asker ?: "किसी"} ने $about के बारे में पूछा" else "${asker ?: "Someone"} asked about $about"
        } else {
            val asked = clean(text.substring(q.start.coerceIn(0, text.length), q.end.coerceIn(0, text.length))).ifEmpty { return null }
            if (hindi) "${asker ?: "किसी"} ने पूछा: $asked" else "${asker ?: "Someone"} asked: $asked"
        }
        return titled(sentence, hindi, secretText)
    }

    private fun fromDate(text: String, facts: List<GistFact>, ctx: ExtractionContext, hindi: Boolean): String? {
        val d = facts.firstOrNull { it.kind == "date" && it.epochMs != null } ?: return null
        val subject = subjectAround(text, d.start, d.end) ?: return null
        val whenText = formatWhen(d.epochMs!!, d.attrs[DateAttrs.PRECISION] == Precision.DAY, ctx, hindi)
        return joinWhen(subject, whenText)
    }

    /** "Dentist appointment" → "Dentist"; a bare "Appointment" takes its subject from the line it is on. */
    internal fun appointmentSubject(text: String, b: GistFact, facts: List<GistFact>): String? {
        val own = stripWords(clean(b.value), APPOINTMENT_WORDS)
        if (own.isNotEmpty()) return own
        val date = facts.firstOrNull { it.kind == "date" && sameLine(text, it.start, b.start) }
        val line = subjectAround(text, date?.start ?: b.end, date?.end ?: b.end) ?: return clean(b.value).ifEmpty { null }
        return stripWords(line, APPOINTMENT_WORDS).ifEmpty { line }
    }

    // ---- text helpers --------------------------------------------------------------------------------------------------------

    /** The line holding [start]..[end], without those characters, the joining words left at its edges and extra spaces; a few words. */
    private fun subjectAround(text: String, start: Int, end: Int): String? {
        val s = start.coerceIn(0, text.length); val e = end.coerceIn(s, text.length)
        val lineStart = text.lastIndexOf('\n', (s - 1).coerceAtLeast(0)).let { if (it < 0 || it >= s) 0 else it + 1 }
        val lineEnd = text.indexOf('\n', e).let { if (it < 0) text.length else it }
        // only the sentence the date is in (D313): "Policy renewal: last date 20 Dec. Pay the premium." is about the renewal
        val from = SENTENCE_END.findAll(text.substring(lineStart, s)).lastOrNull()?.let { lineStart + it.range.last + 1 } ?: lineStart
        val to = SENTENCE_END.find(text.substring(e, lineEnd))?.let { e + it.range.first + 1 } ?: lineEnd
        var left = clean(text.substring(from, s)).split(' ').filter { it.isNotBlank() }
        // the words after the date are cleaned as the words before it, but for a list's bullet or number, which only opens a line
        var right = plain(text.substring(e, to)).split(' ').filter { it.isNotBlank() }
        // the date ended a clause ("expires on 20 Dec, change it"): its joining word goes with it and the comma joins what is left,
        // so no hole is left where the date was ("expires, change it", not "expires on , change it")
        val mark = right.firstOrNull()?.takeWhile { it in CLAUSE_MARKS }.orEmpty()
        if (mark.isNotEmpty()) {
            while (left.isNotEmpty() && left.last().lowercase() in EDGE_WORDS) left = left.dropLast(1)
            right = listOf(right.first().drop(mark.length)).filter { it.isNotEmpty() } + right.drop(1)
            if (left.isNotEmpty() && right.isNotEmpty() && left.last().last() !in CLAUSE_MARKS) left = left.dropLast(1) + (left.last() + mark.first())
        }
        // the date sat between two joining words ("Launch on 20 Dec at Toit"): the one before it went with it ("Launch at Toit")
        if (mark.isEmpty() && right.firstOrNull()?.lowercase() in EDGE_WORDS) {
            while (left.size > 1 && left.last().lowercase() in EDGE_WORDS) left = left.dropLast(1)
        }
        var words = left + right
        // a danda ends a Hindi sentence as a full stop does (D313)
        while (words.isNotEmpty() && words.last().lowercase().trim(',', '.', ':', ';', '-', '।') in EDGE_WORDS) words = words.dropLast(1)
        while (words.isNotEmpty() && words.first().lowercase().trim(',', '.', ':', ';', '-', '।') in EDGE_WORDS) words = words.drop(1)
        val out = words.take(6).joinToString(" ").trim(',', '.', ':', ';', '-', '।', ' ')
        return out.ifEmpty { null }
    }

    private fun sameLine(text: String, a: Int, b: Int): Boolean {
        val lo = minOf(a, b).coerceIn(0, text.length); val hi = maxOf(a, b).coerceIn(0, text.length)
        return text.substring(lo, hi).indexOf('\n') < 0
    }

    /** The meaningful lines of [text]: no greetings, no bare links or punctuation, bullets and numbering dropped, the own title skipped. */
    internal fun firstLines(text: String, ownTitle: String = ""): Sequence<String> = text.lineSequence()
        .map { clean(it) }
        .filter { it.isNotEmpty() && it.any(Char::isLetterOrDigit) }
        .filter { !(ownTitle.isNotBlank() && it.equals(clean(ownTitle), ignoreCase = true)) }
        .map { stripGreeting(it) }
        .filter { it.isNotEmpty() }
        .map { if (URL.matches(it)) hostOf(it) else it }

    /** Spaces collapsed, markdown and list markers off the front, edges trimmed. */
    internal fun clean(s: String): String =
        plain(s.replace(Regex("[\\t\\u00a0 ]+"), " ").trim().replace(Regex("^([#>*•·\\-–—]+|${Rx.D}{1,3}[.)])\\s+"), ""))

    /** One line of words: spaces made one, the marks of bold, italic and code taken out ("**Toit**" is "Toit"). */
    private fun plain(s: String): String = s.replace(Regex("[\\t\\u00a0 ]+"), " ").replace(Regex("[*_`]{2,}"), "").trim()

    private fun stripGreeting(line: String): String {
        val m = GREETING.find(line) ?: return line
        return line.substring(m.range.last + 1).trim().replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString() }
    }

    private fun hostOf(url: String): String = url.substringAfter("://").substringBefore('/').removePrefix("www.").ifEmpty { url }

    /** At most [max] characters, cut at a word, with an ellipsis when cut. */
    internal fun cut(s: String, max: Int): String {
        if (s.length <= max) return s
        val head = s.substring(0, max - 1)
        val space = head.lastIndexOf(' ')
        return (if (space >= max / 2) head.substring(0, space) else head).trimEnd(',', ';', ':', '-', ' ') + "…"
    }

    /**
     * [s] without [words]; a comma or a colon a dropped word carried goes to the word before it ("Doctor appointment, bring reports" is
     * "Doctor, bring reports").
     */
    private fun stripWords(s: String, words: Set<String>): String {
        val out = ArrayList<String>()
        for (w in s.split(' ').filter { it.isNotBlank() }) {
            if (w.lowercase().trim(',', '.', ':') !in words) { out += w; continue }
            val mark = w.takeLastWhile { it in ",;:" }
            if (mark.isNotEmpty() && out.isNotEmpty() && out.last().last() !in ",;:") out[out.lastIndex] = out.last() + mark
        }
        return out.joinToString(" ").trim()
    }

    private fun sameWords(a: String, b: String): Boolean = a.lowercase().filter(Char::isLetterOrDigit) == b.lowercase().filter(Char::isLetterOrDigit)

    private fun upperFirst(s: String): String = s.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString() }

    private fun lowerFirst(s: String): String =
        if (s.length > 1 && s[0].isUpperCase() && !s[1].isUpperCase() && !s.startsWith("I ")) s[0].lowercase() + s.substring(1) else s

    internal fun joinWhen(what: String, whenText: String?): String = cut(what, MAX_TITLE - (whenText?.length?.plus(3) ?: 0)) + (whenText?.let { " · $it" } ?: "")

    internal fun isMostlyDevanagari(s: String): Boolean {
        var dev = 0; var latin = 0
        for (c in s) {
            if (c in 'ऀ'..'ॿ') dev++ else if (c in 'a'..'z' || c in 'A'..'Z') latin++
        }
        return dev > latin
    }

    /**
     * "Mon 9:40", "Thu 4 pm", "Sun 20 Dec" (a week or more away), "Mon" for a date without a time. Hindi: the Hindi day and month
     * names and a 24-hour clock.
     */
    internal fun formatWhen(epochMs: Long, dayOnly: Boolean, ctx: ExtractionContext, hindi: Boolean): String {
        val t: ZonedDateTime = Instant.ofEpochMilli(epochMs).atZone(ctx.zone)
        val today: LocalDate = Instant.ofEpochMilli(ctx.nowMs).atZone(ctx.zone).toLocalDate()
        val days = ChronoUnit.DAYS.between(today, t.toLocalDate())
        val locale = if (hindi) HINDI else Locale.ENGLISH
        val day = DateTimeFormatter.ofPattern(if (days in 0..6) "EEE" else "EEE d MMM", locale).format(t)
        if (dayOnly) return day
        val clock = when {
            hindi -> DateTimeFormatter.ofPattern("H:mm", locale).format(t)
            t.minute == 0 -> DateTimeFormatter.ofPattern("h a", Locale.ENGLISH).format(t).lowercase(Locale.ENGLISH)
            else -> DateTimeFormatter.ofPattern("H:mm", Locale.ENGLISH).format(t)
        }
        return "$day $clock"
    }

    private val HINDI: Locale = Locale.forLanguageTag("hi-IN")
    private val TRAVEL = setOf("flight", "train", "bus", "cab")
    private fun enTravel(type: String) = when (type) { "flight" -> "Flight"; "train" -> "Train"; "bus" -> "Bus"; else -> "Cab" }
    /** Follows the place: "दिल्ली की उड़ान". */
    private fun hiTravel(type: String) = when (type) { "flight" -> "की उड़ान"; "train" -> "की ट्रेन"; "bus" -> "की बस"; else -> "की कैब" }
    private val APPOINTMENT_WORDS = setOf("appointment", "appt", "booking", "booked", "अपॉइंटमेंट")
    private const val CLAUSE_MARKS = ",;"
    private val EDGE_WORDS = setOf(
        "on", "at", "by", "for", "is", "from", "till", "until", "the", "and", "&",
        "ko", "par", "pe", "se", "tak", "hai", "को", "पर", "में", "से", "तक",
    )
    private val GREETING = Regex(
        "^(hi|hii+|hey|hello|hola|dear|namaste|namaskar|नमस्ते|नमस्कार|good (morning|afternoon|evening))(?![\\p{L}\\p{M}])(\\s+[^\\s,!.:]+){0,2}?\\s*([,!.:]+\\s*|$)",
        RegexOption.IGNORE_CASE,
    )
    /** The end of a sentence: a danda, or '.', '!' or '?' before a capital or the end ("Rs. 1,240" is not one). */
    private val SENTENCE_END = Regex("[।]|[.!?](?=\\s+\\p{Lu}|\\s*$)")
    private val URL = Regex("^https?://\\S+$", RegexOption.IGNORE_CASE)
}
