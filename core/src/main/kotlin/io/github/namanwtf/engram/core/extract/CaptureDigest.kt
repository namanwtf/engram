package io.github.namanwtf.engram.core.extract

import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Where a to-do came from: what "Why" says, and how it reads. */
enum class TodoKind(val wire: String) {
    /** The person's own promise ("I'll send the deck"). */
    PROMISE("promise"),
    /** A question put to the person: a reply is owed. */
    REPLY("reply"),
    /** Pay a bill or a fee by a date. */
    PAY("pay"),
    /** Renew or recharge something before it runs out. */
    RENEW("renew"),
    /** Submit or apply by a date. */
    SUBMIT("submit"),
    /** Any other date the text says something must be done by. */
    DEADLINE("deadline"),
    /** Use a code or coupon before it runs out. */
    CODE("code"),
    /** A flight's web check-in, which opens 48 hours before it. */
    CHECK_IN("check_in"),
    /** Leave for an appointment or event that has a time and a place. */
    LEAVE("leave"),
}

/**
 * One to-do the rules found. [start]..[end] is the span of the text it came from (what "Why" shows). [dueAt]: when it is due, if the
 * text says; [dueDayOnly]: the text names a day without a time (show the day only). [fact]: the fact it was made from (the promise,
 * the question, the date that is the deadline, the booking), one of the facts given to [CaptureDigestRules.of]; a stored to-do is tied
 * to it, so the person's word on it holds when the text is read again.
 */
data class DigestTodo(
    val text: String,
    val kind: TodoKind,
    val start: Int,
    val end: Int,
    val confidence: Float,
    val dueAt: Long? = null,
    val dueDayOnly: Boolean = false,
    val fact: GistFact? = null,
)

/**
 * What a capture gets from the rules (D310): a [title], a [summary] of up to three short lines, and up to five [todos]. One shape for
 * both engines (a later on-device model fills the same one); this one is made by rules, on the phone, at once.
 */
data class CaptureDigest(val title: String, val summary: List<String>, val todos: List<DigestTodo>) {
    companion object { val EMPTY = CaptureDigest("", emptyList(), emptyList()) }
}

/**
 * The rules' digest of a capture (D310 to D313), from its text and the facts the extractor found (fresh, or kept for it):
 *  - the title is [GistRules]';
 *  - the summary is up to three fact lines, in this order: each booking ("Flight 6E 2134, BLR to DEL, Mon 14 Dec 9:40. Booking
 *    code ABX12K."), each deadline ("₹1,240 due by Fri 18 Dec."), each question put to the person ("Riya asked: is dinner still on?");
 *    with none of those, the first two meaningful lines that are not the title;
 *  - the to-dos are the person's own promises, a reply to each question put to them, each deadline ([DeadlineRules]), a code to use
 *    before it runs out, a flight's web check-in ([BookingRules.webCheckInAt]) and leaving for an appointment or event with a time
 *    and a place. Soonest due first (undated ones last, in the order of the text), at most [MAX_TODOS], none twice, and none due on a
 *    day that was over when the capture was made.
 *
 * Never from a quoted reply or a forwarded message: those words are someone else's (the summary may still say what a forwarded
 * booking is, the to-dos never come from it). No title, line or to-do shows a code or a secret's value in a text that speaks of one
 * ([SecretWords.hides], D411). Only facts at or above [MIN_CONFIDENCE]. Calls and places ([localOnly]) get nothing:
 * they are the phone's own records, not something the person wrote or kept. Text in Devanagari gets Hindi words, Latin text (English
 * and Hinglish) English ones. Deterministic: the result depends only on the arguments, never on the clock, the locale or chance.
 */
object CaptureDigestRules {
    /** Bumped when the rules change; stored digests are made again. */
    const val VERSION = 1
    const val MAX_LINES = 3
    const val MAX_TODOS = 5
    const val MAX_LINE = GistRules.MAX_SUMMARY
    const val MAX_TODO = 80
    const val MIN_CONFIDENCE = 0.6f
    /** "Leave for ..." is due this long before the appointment starts. */
    const val LEAVE_BEFORE_MS = 30L * 60_000

    fun of(text: String, facts: List<GistFact>, ctx: ExtractionContext, ownTitle: String = "", localOnly: Boolean = false): CaptureDigest {
        if (localOnly || text.isBlank()) return CaptureDigest.EMPTY
        val t = if (text.length > RuleExtractor.MAX_CHARS) text.substring(0, RuleExtractor.MAX_CHARS) else text
        val hindi = GistRules.isMostlyDevanagari(t)
        val sure = facts.filter { it.confidence >= MIN_CONFIDENCE && it.start >= 0 && it.end <= t.length && it.start <= it.end }
        // a one-time, login or security code (D317): no line, title or to-do holds it
        val secret = SecretWords.hasSecretCode(t)
        // a text that speaks of one: no line holding a code-like token is shown, wherever the words are
        val secretText = secret || SecretWords.speaksOfSecret(t)
        val made = Deadline.scope {
            try {
                val masked = Masking.mask(t)
                val sentences = Sentences.split(masked)
                val deadlines = DeadlineRules.find(t, masked, sentences, sure).filter { usable(it, ctx, t) }
                // what is still ahead names the capture and makes to-dos; one already over is only said
                val today = startOfDay(ctx.nowMs, ctx)
                val ahead = deadlines.filter { it.dueAt >= today }
                // nor does its date: a bill that was due names the capture by its first line, not by a day gone ("was due on · Wed 2 Dec")
                val gone = deadlines.filter { it.dueAt < today }.mapNotNull { it.date }.toSet()
                val titleFacts = if (gone.isEmpty()) sure else sure.filter { it !in gone }
                val ownWords = ownWordsEnd(t)
                // a deadline in the person's own words names the capture when no booking, promise or question does
                val deadlineTitle = ahead.firstOrNull { it.start < ownWords }?.let { d ->
                    GistRules.joinWhen(todoText(d, hindi), GistRules.formatWhen(d.dueAt, d.dayOnly, ctx, hindi))
                }
                val title = GistRules.titleOf(t, titleFacts, ctx, ownTitle, hindi, deadlineTitle, secret, secretText)
                val summary = summaryOf(t, sure, deadlines, ctx, hindi, title, ownTitle, secret, secretText)
                val todos = todosOf(t, masked, sure, ahead, ctx, hindi, ownWords, secretText)
                CaptureDigest(title, summary, todos)
            } catch (e: DeadlineExceeded) {
                Deadline.recordTrip()
                null
            }
        }
        if (made != null) return made
        // out of time: the title and the first lines, made after the deadline's scope (they are cheap), and no to-dos
        val title = GistRules.titleOf(t, sure, ctx, ownTitle, hindi, secret = secret, secretText = secretText)
        return CaptureDigest(title, fallbackLines(t, title, ownTitle, secret, secretText), emptyList())
    }

    /** How far ahead a deadline named by a day with no year may be: further, it is more often a year read wrong than meant. */
    const val MAX_AHEAD_DAYS = 300L

    /**
     * A deadline the digest uses: not a day with no year said more than [MAX_AHEAD_DAYS] after the capture ("by 20 Nov 2027" says its
     * year and is kept); and a code only when it is valid for at least the rest of the day after the capture, with no time of day (a
     * coupon; a code that runs out at "10:30 pm today" is a one-time code whatever its words).
     */
    private fun usable(d: DeadlineRules.Hit, ctx: ExtractionContext, text: String): Boolean {
        if (d.dayOnly && d.dueAt > ctx.nowMs + MAX_AHEAD_DAYS * 86_400_000L && !yearSaid(d, text)) return false
        if (d.kind == DeadlineRules.Kind.CODE && (!d.dayOnly || d.dueAt <= startOfDay(ctx.nowMs, ctx))) return false
        return true
    }

    /** "20 Nov 2027", "20/11/27": the words of the date name a year. */
    private val YEAR_SAID = Regex("""(?<!${Rx.D})(?:19|20)${Rx.D}{2}(?!${Rx.D})|${Rx.D}{1,2}[/.-]${Rx.D}{1,2}[/.-]${Rx.D}{2,4}|['’]${Rx.D}{2}(?!${Rx.D})""")

    private fun yearSaid(d: DeadlineRules.Hit, text: String): Boolean {
        val f = d.date ?: return false
        if (f.start < 0 || f.end > text.length || f.start >= f.end) return false
        return YEAR_SAID.containsMatchIn(text.substring(f.start, f.end))
    }

    private fun startOfDay(ms: Long, ctx: ExtractionContext): Long =
        java.time.Instant.ofEpochMilli(ms).atZone(ctx.zone).toLocalDate().atStartOfDay(ctx.zone).toInstant().toEpochMilli()

    // ---- the summary ---------------------------------------------------------------------------------------------------------

    private fun summaryOf(
        text: String, facts: List<GistFact>, deadlines: List<DeadlineRules.Hit>, ctx: ExtractionContext, hindi: Boolean, title: String, ownTitle: String,
        secret: Boolean, secretText: Boolean,
    ): List<String> {
        val lines = ArrayList<String>()
        for (b in facts.filter { it.kind == "booking" && it.attrs[BookingExtraAttrs.STATUS] == null }) bookingLine(text, b, facts, ctx, hindi)?.let(lines::add)
        for (d in deadlines) lines.add(deadlineLine(d, ctx, hindi))
        for (q in facts.filter { it.kind == "question" && it.attrs[QuestionAttrs.ASKED_OF] == "me" }) questionLine(text, q, ctx, hindi, secretText)?.let(lines::add)
        // a fact's line never shows a code (D411): the question without it ("Riya asked: What is the wifi password?"), or no line
        val facts3 = lines.mapNotNull { SecretWords.withoutSecret(it, secretText) }.map { GistRules.cut(it, MAX_LINE) }.distinctBy(::norm).filter { norm(it) != norm(title) }.take(MAX_LINES)
        return facts3.ifEmpty { fallbackLines(text, title, ownTitle, secret, secretText) }
    }

    /**
     * The first two meaningful lines that are not the title (nor quoted, nor a line holding a secret code). A text with a one-time,
     * login or security code gets none: its other lines ("Valid for 10 minutes") say nothing worth showing.
     */
    private fun fallbackLines(text: String, title: String, ownTitle: String, secret: Boolean, secretText: Boolean): List<String> {
        if (secret) return emptyList()
        val own = text.substring(0, Masking.quoteStart(text)).lineSequence().filterNot(Masking::isQuotedLine).joinToString("\n")
        return GistRules.firstLines(own, ownTitle)
            .filter { line -> !SecretWords.hides(line, secretText) }
            .filter { line -> norm(line) != norm(title) && !title.startsWith(GistRules.cut(line, GistRules.MAX_TITLE).removeSuffix("…")) }
            .map { GistRules.cut(it, MAX_LINE) }
            .distinctBy(::norm)
            .take(2)
            .toList()
    }

    private fun bookingLine(text: String, b: GistFact, facts: List<GistFact>, ctx: ExtractionContext, hindi: Boolean): String? {
        val type = b.attrs[BookingAttrs.TYPE].orEmpty()
        val start = b.attrs[BookingAttrs.START]?.toLongOrNull() ?: b.epochMs
        val whenText = start?.let { fullWhen(it, b.attrs[DateAttrs.START_PRECISION] == Precision.DAY, ctx, hindi) }
        val number = b.attrs[BookingExtraAttrs.NUMBER]?.replace('-', ' ')
        val ref = b.attrs[BookingAttrs.REF]?.takeIf { it != b.attrs[BookingExtraAttrs.NUMBER] }
        val from = b.attrs[BookingAttrs.FROM]; val to = b.attrs[BookingAttrs.TO]
        val parts = ArrayList<String>()
        when (type) {
            "flight", "train", "bus", "cab", "hotel" -> {
                parts += listOfNotNull(typeWord(type, hindi), number).joinToString(" ")
                if (from != null && to != null) parts += if (hindi) "$from से $to" else "$from to $to"
                else if (to != null) parts += if (hindi) to else "in $to"
            }
            else -> parts += (GistRules.appointmentSubject(text, b, facts) ?: GistRules.clean(b.value)).ifEmpty { return null }
        }
        whenText?.let { parts += it }
        if (parts.size == 1 && ref == null && whenText == null) return null
        val end = if (hindi) "।" else "."
        val head = parts.joinToString(", ") + end
        return if (ref != null) head + (if (hindi) " बुकिंग कोड $ref$end" else " Booking code $ref$end") else head
    }

    private fun deadlineLine(d: DeadlineRules.Hit, ctx: ExtractionContext, hindi: Boolean): String {
        val day = fullWhen(d.dueAt, d.dayOnly, ctx, hindi)
        val amount = d.amount?.let(::money)
        return when {
            d.kind == DeadlineRules.Kind.CODE -> if (hindi) "कोड ${d.what}, $day तक मान्य।" else "Code ${d.what}, valid till $day."
            d.kind == DeadlineRules.Kind.PAY && amount != null -> if (hindi) "$amount, $day तक देय।" else "$amount due by $day."
            else -> if (hindi) "$day तक: ${todoText(d, hindi)}।" else "${todoText(d, hindi)} by $day."
        }
    }

    private fun questionLine(text: String, q: GistFact, ctx: ExtractionContext, hindi: Boolean, secretText: Boolean): String? {
        // the question without a code or a secret's value; no line when nothing of it is left (D411)
        val asked = GistRules.clean(text.substring(q.start, q.end)).ifEmpty { return null }.let { SecretWords.withoutSecret(it, secretText) } ?: return null
        val who = ctx.sender?.trim()?.takeIf { it.isNotEmpty() }
        return if (hindi) "${who ?: "किसी"} ने पूछा: $asked" else "${who ?: "Someone"} asked: $asked"
    }

    // ---- the to-dos ----------------------------------------------------------------------------------------------------------

    private fun secretTitle(hindi: Boolean) = if (hindi) GistRules.SECRET_TITLE_HI else GistRules.SECRET_TITLE

    private fun todosOf(
        text: String, masked: String, facts: List<GistFact>, deadlines: List<DeadlineRules.Hit>, ctx: ExtractionContext, hindi: Boolean, ownEnd: Int,
        secretText: Boolean,
    ): List<DigestTodo> {
        // the person's own words only: not a quoted reply (blanked in [masked]), not a forwarded message (after [ownEnd])
        fun own(start: Int, end: Int) = start < ownEnd && end <= masked.length && (start until end).any { masked[it] != ' ' && masked[it] != '\n' }
        val out = ArrayList<DigestTodo>()
        for (p in facts.filter { it.kind == "promise" && it.attrs[PromiseAttrs.WHO] != "them" }) {
            if (!own(p.start, p.end)) continue
            val what = GistRules.clean(p.attrs[PromiseAttrs.WHAT] ?: p.value).ifEmpty { continue }
            val due = p.attrs[PromiseAttrs.DUE]?.toLongOrNull()
            out += DigestTodo(upperFirst(what), TodoKind.PROMISE, p.start, p.end, p.confidence, due, p.attrs[DateAttrs.DUE_PRECISION] == Precision.DAY, p)
        }
        if (ctx.direction == Direction.INCOMING) for (q in facts.filter { it.kind == "question" && it.attrs[QuestionAttrs.ASKED_OF] == "me" }) {
            if (!own(q.start, q.end)) continue
            val who = ctx.sender?.trim()?.takeIf { it.isNotEmpty() }
            val text1 = when {
                hindi -> if (who != null) "$who को जवाब दें" else "जवाब दें"
                else -> if (who != null) "Reply to $who" else "Reply"
            }
            out += DigestTodo(text1, TodoKind.REPLY, q.start, q.end, q.confidence, fact = q)
        }
        val promised = facts.filter { it.kind == "promise" }
        for (d in deadlines) {
            if (!own(d.start, d.end)) continue
            // "I will pay you back by 1 Jan" is one to-do, the promise; "I will send the papers by 15 March", from someone else, is
            // theirs to do: a deadline in the sentence of a promise adds nothing
            if (promised.any { it.start < d.end && d.start < it.end }) continue
            out += DigestTodo(todoText(d, hindi), kindOf(d.kind), d.start, d.end, d.confidence, d.dueAt, d.dayOnly, d.date)
        }
        for (b in facts.filter { it.kind == "booking" }) {
            if (!own(b.start, b.end)) continue
            BookingRules.webCheckInAt(b.attrs, b.epochMs, ctx.nowMs)?.let { at ->
                val number = b.attrs[BookingExtraAttrs.NUMBER]?.replace('-', ' ')
                val words = when {
                    hindi -> if (number != null) "$number का वेब चेक-इन करें" else "वेब चेक-इन करें"
                    else -> if (number != null) "Web check-in for $number" else "Web check-in"
                }
                out += DigestTodo(words, TodoKind.CHECK_IN, b.start, b.end, b.confidence, at, fact = b)
            }
            leaveFor(text, b, facts, ctx, hindi)?.let(out::add)
        }
        // a day that was already over when the capture was made is no longer something to do (an old bill read from a screenshot)
        val today = java.time.Instant.ofEpochMilli(ctx.nowMs).atZone(ctx.zone).toLocalDate().atStartOfDay(ctx.zone).toInstant().toEpochMilli()
        return out
            .filter { it.confidence >= MIN_CONFIDENCE && it.text.isNotBlank() && (it.dueAt == null || it.dueAt >= today) }
            // no to-do shows a code (D411): the verb stays ("Share the OTP with you"), or the secret title when nothing safe is left
            .map { it.copy(text = GistRules.cut(SecretWords.withoutSecret(it.text, secretText) ?: secretTitle(hindi), MAX_TODO)) }
            .distinctBy { norm(it.text) }
            .sortedWith(compareBy<DigestTodo>({ it.dueAt == null }, { it.dueAt ?: 0L }, { it.start }, { it.kind.ordinal }))
            .take(MAX_TODOS)
    }

    /** "Leave for Apollo Clinic": an appointment or event with a clock time after now and a place named in its line or by its calendar. */
    private fun leaveFor(text: String, b: GistFact, facts: List<GistFact>, ctx: ExtractionContext, hindi: Boolean): DigestTodo? {
        if (b.attrs[BookingAttrs.TYPE] !in setOf("appointment", "event") || b.attrs[BookingExtraAttrs.STATUS] != null) return null
        val start = b.attrs[BookingAttrs.START]?.toLongOrNull() ?: b.epochMs ?: return null
        if (b.attrs[DateAttrs.START_PRECISION] != Precision.TIME || start <= ctx.nowMs) return null
        val lineStart = text.lastIndexOf('\n', (b.start - 1).coerceAtLeast(0)).let { if (it < 0 || it >= b.start) 0 else it + 1 }
        val lineEnd = text.indexOf('\n', b.end).let { if (it < 0) text.length else it }
        val place = b.attrs[EventAttrs.LOCATION]?.trim()?.takeIf { it.isNotEmpty() }
            ?: facts.firstOrNull { it.kind == "place" && it.start >= lineStart && it.end <= lineEnd }?.value?.trim()
            ?: AT_PLACE.findAll(g(text.substring(lineStart, lineEnd))).firstOrNull { m ->
                // "at 4 pm" is a time; "at Apollo Clinic" a place; a date word in capitals ("at Monday") is neither
                val s0 = lineStart + m.groups[1]!!.range.first; val e0 = lineStart + m.groups[1]!!.range.last + 1
                facts.none { it.kind == "date" && it.start < e0 && s0 < it.end }
            }?.groupValues?.get(1)?.trim()
            ?: return null
        val words = if (hindi) "$place के लिए निकलें" else "Leave for $place"
        return DigestTodo(words, TodoKind.LEAVE, b.start, b.end, b.confidence, maxOf(start - LEAVE_BEFORE_MS, ctx.nowMs), fact = b)
    }

    /** "at Apollo Clinic", "@ Café Mondegar": a name in capitals after "at". */
    private val AT_PLACE = Regex("""(?<![\p{L}])(?:at|@)\s{1,3}(\p{Lu}[\p{L}&'.-]+(?:\s{1,3}\p{Lu}[\p{L}&'.-]+){0,3})""")

    private fun todoText(d: DeadlineRules.Hit, hindi: Boolean): String {
        val amount = d.amount?.let(::money)
        val what = d.what
        return when (d.kind) {
            DeadlineRules.Kind.PAY -> when {
                hindi -> if (amount != null) "$amount का भुगतान करें" else "बिल का भुगतान करें"
                else -> if (amount != null) "Pay $amount" else "Pay the bill"
            }
            DeadlineRules.Kind.RENEW -> when {
                hindi -> if (what != null) "$what का नवीनीकरण करें" else "नवीनीकरण करें"
                else -> if (what != null) "Renew the ${objectWord(what)}" else "Renew it"
            }
            DeadlineRules.Kind.RECHARGE -> if (hindi) "रिचार्ज करें" else "Recharge"
            DeadlineRules.Kind.SUBMIT -> when {
                hindi -> if (what != null) "$what जमा करें" else "जमा करें"
                else -> if (what != null) "Submit the ${objectWord(what)}" else "Submit it"
            }
            DeadlineRules.Kind.CODE -> if (hindi) "कोड $what इस्तेमाल करें" else "Use code $what"
            DeadlineRules.Kind.DEADLINE -> upperFirst(what.orEmpty())
        }
    }

    private fun kindOf(k: DeadlineRules.Kind) = when (k) {
        DeadlineRules.Kind.PAY -> TodoKind.PAY
        DeadlineRules.Kind.RENEW, DeadlineRules.Kind.RECHARGE -> TodoKind.RENEW
        DeadlineRules.Kind.SUBMIT -> TodoKind.SUBMIT
        DeadlineRules.Kind.DEADLINE -> TodoKind.DEADLINE
        DeadlineRules.Kind.CODE -> TodoKind.CODE
    }

    // ---- helpers -------------------------------------------------------------------------------------------------------------

    /**
     * Where the person's own words end: a forwarded message from here on is someone else's ("---------- Forwarded message ---------",
     * "Begin forwarded message:", a chat's "Forwarded" label on its own line). The text's length when there is none.
     */
    internal fun ownWordsEnd(text: String): Int = FORWARDED.find(text)?.range?.first ?: text.length

    private val FORWARDED = Regex(
        """(?mi)^[ \t]*(?:-{2,}[ \t]*forwarded[ \t]+message[ \t]*-{2,}|begin[ \t]+forwarded[ \t]+message:?|forwarded(?:[ \t]+many[ \t]+times)?|आगे[ \t]+भेजा[ \t]+गया)[ \t]*$""",
    )

    /** "INR 1240" → "₹1,240"; "USD 20.5" → "$20.50"; other codes stay as "AED 300". */
    internal fun money(value: String): String {
        val code = value.substringBefore(' ')
        val num = value.substringAfter(' ').toBigDecimalOrNull() ?: return value
        val whole = num.setScale(0, java.math.RoundingMode.DOWN)
        val cents = num.subtract(whole).movePointRight(2).setScale(0, java.math.RoundingMode.HALF_UP).toInt()
        val digits = if (code == "INR") indianGrouping(whole.toPlainString()) else western(whole.toPlainString())
        val tail = if (cents > 0) "." + cents.toString().padStart(2, '0') else ""
        val sign = when (code) { "INR" -> "₹"; "USD" -> "$"; "EUR" -> "€"; "GBP" -> "£"; else -> "$code " }
        return sign + digits + tail
    }

    private fun western(s: String): String = s.reversed().chunked(3).joinToString(",").reversed()

    /** 1240 → "1,240"; 125000 → "1,25,000". */
    private fun indianGrouping(s: String): String {
        if (s.length <= 3) return s
        val last3 = s.takeLast(3)
        val rest = s.dropLast(3).reversed().chunked(2).joinToString(",").reversed()
        return "$rest,$last3"
    }

    /** "Mon 14 Dec 9:40", "Fri 18 Dec" (no time), in Hindi "सोम 14 दिस॰ 9:40": always the date, so a line reads on its own later. */
    internal fun fullWhen(epochMs: Long, dayOnly: Boolean, ctx: ExtractionContext, hindi: Boolean): String {
        val t = Instant.ofEpochMilli(epochMs).atZone(ctx.zone)
        val locale = if (hindi) HINDI else Locale.ENGLISH
        val day = DateTimeFormatter.ofPattern("EEE d MMM", locale).format(t)
        if (dayOnly) return day
        val clock = when {
            hindi -> DateTimeFormatter.ofPattern("H:mm", locale).format(t)
            t.minute == 0 -> DateTimeFormatter.ofPattern("h a", Locale.ENGLISH).format(t).lowercase(Locale.ENGLISH)
            else -> DateTimeFormatter.ofPattern("H:mm", Locale.ENGLISH).format(t)
        }
        return "$day $clock"
    }

    private fun typeWord(type: String, hindi: Boolean) = if (hindi) {
        when (type) { "flight" -> "उड़ान"; "train" -> "ट्रेन"; "bus" -> "बस"; "hotel" -> "होटल"; else -> "कैब" }
    } else {
        when (type) { "flight" -> "Flight"; "train" -> "Train"; "bus" -> "Bus"; "hotel" -> "Hotel"; else -> "Cab" }
    }

    /** "Insurance" → "insurance"; a word with two capitals or more ("FASTag", "ITR", "KYC") keeps them. */
    private fun objectWord(w: String): String = if (w.count(Char::isUpperCase) >= 2) w else w.lowercase(Locale.ROOT)

    private fun upperFirst(s: String): String = s.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString() }

    private fun norm(s: String) = s.lowercase(Locale.ROOT).filter(Char::isLetterOrDigit)

    private val HINDI: Locale = Locale.forLanguageTag("hi-IN")
}
