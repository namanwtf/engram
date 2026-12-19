package io.github.namanwtf.engram.core.extract

import io.github.namanwtf.engram.core.extract.Lexicon.Part
import io.github.namanwtf.engram.core.extract.Rx.D
import io.github.namanwtf.engram.core.extract.Rx.LB
import io.github.namanwtf.engram.core.extract.Rx.RB
import java.time.DateTimeException
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.temporal.TemporalAdjusters

enum class DatePrecision(val attr: String) { DAY(Precision.DAY), DAYPART(Precision.DAYPART), TIME(Precision.TIME) }

/**
 * One date and/or time mention. [start]/[end] index the original text, [epochMs] is resolved in the context's zone.
 * [hasDate]/[hasTime] say which parts the text actually named.
 */
data class DateHit(
    val start: Int,
    val end: Int,
    val epochMs: Long,
    val precision: DatePrecision,
    val confidence: Float,
    val ambiguous: Boolean,
    val hasDate: Boolean,
    val hasTime: Boolean,
)

/**
 * Finds dates and times in English, Hindi and Hinglish text and resolves them against `ctx.nowMs` / `ctx.zone`.
 *
 * How it works: small named patterns find *atoms* (a date, a clock time, a part of day such as "evening"); atoms that sit
 * next to each other with only a connector between them ("tomorrow at", "kal ko", ",") are merged into one hit
 * ("tomorrow at 5pm"). Resolution rules, all deterministic in (text, ctx):
 *  - Date only: epoch is local midnight of that day, precision `day`. Part of day only ("kal shaam"): a default hour
 *    (morning 09, afternoon 14, evening 18, night 21), precision `daypart`. A clock time: precision `time`.
 *  - Year-less absolute dates ("12 Dec") use the current year, or the next year if that day has already passed.
 *  - A bare weekday ("Friday", "by Friday", "somwar") is the next occurrence strictly after today. "this Friday" is the
 *    occurrence in the current Monday-Sunday week (today counts), "next Friday" the one in the following week,
 *    "last Friday" the latest one before today.
 *  - "next week" is the Monday of the next week, "next month" its first day, "end of month" its last day.
 *  - "kal" (and "parso") can point backwards or forwards. Past-tense cues in the sentence make them yesterday (the day
 *    before yesterday); future cues, or no cue at all, make them tomorrow (day after tomorrow). The hit is flagged
 *    `ambiguous` and its confidence is lower than for unambiguous words.
 *  - A clock time without am/pm and without a day part is read as business hours: 1-6 pm, 7-11 am, 12 noon, 13-23 as is.
 *  - A bare time ("at 5pm", "17:30") with no date is today, unless it is already earlier than now and the sentence is
 *    in the future tense, in which case it is tomorrow.
 *  - EOD / COB is today 18:00, "tonight" today 21:00. "midnight" and "12 baje raat" are the coming midnight.
 *  - A year-less date in a past-tense phrase ("paid on 5 Dec") is the most recent such day, this year or last; the tense is
 *    read from the few words before the date, so "paid on 5 Dec, flight on 15 Jan" gets one of each.
 *  - A year-less date at most three months back that has "was", "had", "expired" or "overdue" ("था", "थी", "tha", "thi") just
 *    before or after it is this year's, even beside a future word: "was due on 2 Dec" read on 11 Dec is the 2 Dec just gone.
 *  - Numeric dates read day first ("03/04/2026" is 3 April) and are flagged `ambiguous` (confidence 0.7) when both numbers
 *    are 12 or less and differ. A dotted date needs a four digit year, and a number followed by `.digit` or preceded by a
 *    letter is a version or an address ("v2.5.10", "10.2.15.3"), not a date.
 *  - A time zone after a clock time ("5pm PST", "15:00 UTC+5:30") converts the time to an instant; CST, BST and IST are
 *    flagged `ambiguous` unless the device zone is that zone. A time may follow a label directly ("Dep:17:00").
 *  - Digits may be Devanagari everywhere ("१५ दिसंबर २०२६", "५ बजे").
 */
object DateParser {
    /** "last year", "pichhle saal", "पिछले साल": the year before this one. */
    internal val LAST_YEAR = Regex("""(?<![\p{L}\p{M}])(?:last\s+year|previous\s+year|pich+h?le\s+saal|pichle\s+sal|पिछले\s+साल|पिछले\s+वर्ष)(?![\p{L}\p{M}])""", RegexOption.IGNORE_CASE)

    fun parse(text: String, ctx: ExtractionContext): List<DateHit> =
        try {
            Deadline.scope { Run(text, ctx).hits() }
        } catch (e: DeadlineExceeded) {
            throw e
        } catch (e: Exception) {
            emptyList()
        } catch (e: StackOverflowError) {
            emptyList()
        }
}

private enum class Form { ABSOLUTE, WEEKDAY, RELATIVE }

private class Atom(
    var start: Int,
    var end: Int,
    var conf: Float,
    var date: LocalDate? = null,
    var form: Form? = null,
    var hour: Int? = null,
    var minute: Int = 0,
    /** am/pm or 24 hour notation: [hour] is already 0..23. */
    var explicit: Boolean = false,
    var part: Part? = null,
    var instant: ZonedDateTime? = null,
    var ambiguous: Boolean = false,
    /** A lone part of day that is meaningful by itself (EOD). */
    var standalone: Boolean = false,
    /** The clock time carried its own zone ("5pm PST", "15:00 UTC+5:30"). */
    var tz: ZoneOffset? = null,
    /** "midnight" / "12 baje raat": with no date it is the coming midnight, not the one that just passed. */
    var midnight: Boolean = false,
)

private object P {
    private val IC = RegexOption.IGNORE_CASE

    /**
     * Every pattern starts with a letter, a digit or '@'. Saying so up front keeps long runs of blanks and punctuation
     * cheap to scan: the engine would otherwise try every alternation at every position.
     */
    private fun re(p: String) = Regex("(?=[\\p{L}\\p{N}@])$p", IC)

    private val M = Lexicon.MONTHS.pattern
    // Digits are ASCII or Devanagari (the times already allowed both): the pieces below are built from these classes.
    private const val D0 = "[0\u0966]"
    private const val D01 = "[01\u0967\u0966]"
    private const val D12 = "[12\u0967\u0968]"
    private const val D3 = "[3\u0969]"
    private const val NZ = "[1-9\u0967-\u096F]"
    private const val DAY = "(?:$D3$D01|$D12$D|$D0?$NZ)(?!$D)"
    private const val MONTH_NUM = "(?:$D0?$NZ|[1\u0967][0-2\u0966-\u0968])"
    private const val YEAR20 = "[2\u0968][0\u0966]$D{2}"
    private const val YEAR4 = "(?:[1\u0967][9\u096F]|[2\u0968][0\u0966])$D{2}"
    private const val ORD = "(?:st|nd|rd|th)"
    private val NUMWORD = Lexicon.NUMBER_WORDS.pattern
    private val NUMTOK_EN = "(?:[0-9]{1,3}|a|an|$NUMWORD)"
    private val NUMTOK_HI = "(?:$D{1,3}|$NUMWORD)"
    private val PART = Lexicon.PARTS.pattern
    /** Time zone abbreviations and offsets that may follow a clock time ("5pm PST", "15:00 UTC+5:30"). */
    private const val TZ = """(?:(?:utc|gmt)(?:[ ]?[+\u2212-][0-9]{1,2}(?::?[0-9]{2})?)?|pst|pdt|mst|mdt|cst|cdt|est|edt|bst|cet|cest|eet|eest|ist|sgt|hkt|jst|kst|aest|aedt|nzst|nzdt|pkt|msk|sast|wib)(?![\p{L}\p{N}])"""
    private const val TZ_TAIL = "(?:[ \t]{0,2}($TZ))?"

    // --- absolute dates ---
    val ISO = re("""(?<![\p{L}\p{N}/.-])($YEAR4)[-/.]($MONTH_NUM)[-/.]($DAY)(?!$D|\.$D)""")
    val NUMERIC = re("""(?<![\p{L}\p{N}/.-])($DAY)([/.-])($DAY)\2($YEAR20|$D{2})(?!$D|/|\.$D)""")
    private const val YEAR_TAIL = """(?:[\s,]{1,3}($YEAR20)(?!$D)|[-/'’]($YEAR20)(?!$D)|[-/'’]($D{2})(?!$D|:|[ \t]{0,2}[ap]\.?m))?"""
    val DAY_MONTH = re("""$LB($DAY)$ORD?(?:[ \t]{1,3}of)?[\s.,/-]{0,2}($M)(?![\p{L}\p{M}])(?:\.(?=[ \t]{0,2}$YEAR20))?$YEAR_TAIL""")
    val MONTH_DAY = re("""$LB($M)(?![\p{L}\p{M}])\.?[ \t]{0,3}($DAY)$ORD?(?![0-9:])(?:[\s,]{1,3}($YEAR20)(?!$D))?""")
    val DAY_TARIKH = re("""$LB($DAY)[ \t]{0,3}(?:${Lexicon.alt("tarikh", "tareekh", "taarikh", "\u0924\u093E\u0930\u0940\u0916")})$RB""")
    val DAY_ORDINAL = re("""(?<![0-9])(?:on|by|before|until|till|due|the)[ \t]{1,3}($DAY)$ORD$RB""")

    // --- durations ---
    val IN_EN = re("""$LB(?:in|within|after)[ \t]{1,3}($NUMTOK_EN)[ \t]{0,3}(${Lexicon.UNITS_EN.pattern})$RB""")
    val IN_HI = re("""$LB($NUMTOK_HI)[ \t]{0,3}(${Lexicon.UNITS_HI.pattern})[ \t]{1,3}(?:${Lexicon.AFTER_WORDS})$RB""")
    val AGO_EN = re("""$LB($NUMTOK_EN)[ \t]{0,3}(${Lexicon.UNITS_EN.pattern})[ \t]{1,3}ago$RB""")
    val AGO_HI = re("""$LB($NUMTOK_HI)[ \t]{0,3}(${Lexicon.UNITS_HI.pattern})[ \t]{1,3}(?:${Lexicon.AGO_WORDS})$RB""")

    // --- clock times ---
    private val HOURTOK = "(?:$D{1,2}|$NUMWORD)"
    /** "shaam ko 5 baje", "5 baje shaam", "saade teen baje". Every gap is bounded: whitespace runs must not multiply. */
    val BAJE = re(
        """$LB(?:($PART)(?![\p{L}\p{M}])(?:[ \t]{0,3}(?:${Lexicon.PART_CONNECTORS})(?![\p{L}\p{M}]))?[\s,:-]{0,6})?""" +
            """(?:(${Lexicon.FRACTIONS.pattern})[ \t]{1,3})?($HOURTOK)(?:[:.]($D{2}))?[ \t]{0,3}(?:${Lexicon.BAJE})(?![\p{L}\p{M}])""" +
            """(?:[ \t]{1,3}(?:ko[ \t]{1,3})?($PART)(?![\p{L}\p{M}]))?""",
    )
    val DEDH_DHAI = re("""$LB(${Lexicon.DEDH_DHAI.pattern})[ \t]{0,3}(?:${Lexicon.BAJE})$RB""")
    /** "5-6pm", "10 to 11:30 am": a range; the hit is its start. The meridiem of the end applies to the start unless that would run backwards. */
    val AM_PM_RANGE = re(
        """(?<![\p{L}\p{N}.]|[\p{N}]:|[.]:)($D{1,2})(?:[:.]($D{2}))?[ \t]{0,3}(?:-|\u2013|\u2014|to|till|until)[ \t]{0,3}($D{1,2})(?:[:.]($D{2}))?[ \t]{0,3}(a\.m\.|p\.m\.|am|pm)(?![\p{L}\p{N}])$TZ_TAIL""",
    )
    val AM_PM = re("""(?<![\p{L}\p{N}.]|[\p{N}]:|[.]:)($D{1,2})(?:[:.]($D{2}))?[ \t]{0,3}(a\.m\.|p\.m\.|am|pm)(?![\p{L}\p{N}])$TZ_TAIL""")
    /** 24-hour "17:00", also straight after a label ("Dep:17:00"); "hrs" makes it explicit; a time zone may follow. */
    val H24 = re("""(?<![\p{L}\p{N}.]|[\p{N}]:|[.]:)([01]?[0-9]|2[0-3]):([0-5][0-9])(?![\p{N}]|:[0-9])([ \t]{0,3}(?:hrs?|hours)(?![\p{L}]))?$TZ_TAIL""")
    val MILITARY = re("""(?<![\p{L}\p{N}.]|[\p{N}]:|[.]:)([01][0-9]|2[0-3])([0-5][0-9])[ \t]{0,3}(?:hrs|hours|hr)(?![\p{L}])$TZ_TAIL""")
    val NOON = re("""$LB(?:at[ \t]{1,3})?noon$RB""")
    val MIDNIGHT = re("""$LB(?:at[ \t]{1,3})?(?:12[ \t]{1,3})?mid-?night$RB""")
    val OCLOCK = re("""$LB($D{1,2})[ \t]{0,3}o['’]?[ \t]?clock$RB""")
    private const val NOT_A_HOUR =
        """(?!$D|:|%|[./,-]$D|[ \t]{0,3}(?:%|(?:people|persons?|pax|times?|rs|inr|km|kg|years?|yrs?|months?|days?|weeks?|hours?|hrs?|mins?|minutes?|items?|rupees?|am|pm|a\.m|p\.m|baje|seats?|guests?|of|\u0915\u094D\u092F\u093E|\u092C\u091C\u0947)(?![\p{L}\p{M}])))"""
    val AT_HOUR = re("""(?:$LB(at|around|by|before|till|until)[ \t]{0,3}|(@)[ \t]{0,3})($D{1,2})$NOT_A_HOUR""")

    // --- named moments ---
    val EOD = re("""$LB(?:eod|cob|e\.o\.d\.?|end\s+of\s+(?:the\s+)?day|close\s+of\s+business)$RB""")
    val END_OF_MONTH = re(
        """$LB(?:end\s+of\s+(?:the\s+)?month|month[\s-]*end|eom|(?:${Lexicon.alt("mahine", "महीने")})\s+(?:ke|के)\s+(?:${Lexicon.alt("end", "ant", "aakhir", "akhir", "अंत", "आखिर")}))$RB""",
    )
    val END_OF_WEEK = re("""$LB(?:end\s+of\s+(?:the\s+)?week|eow)$RB""")
    val TONIGHT = re("""$LB(?:tonight|tonite|2nite|this\s+(morning|afternoon|evening))$RB""")
    val NEXT_WEEK = re("""$LB(?:${Lexicon.NEXT_WORDS})\s+(?:${Lexicon.WEEK_WORDS})$RB""")
    val NEXT_MONTH = re("""$LB(?:${Lexicon.NEXT_WORDS})\s+(?:${Lexicon.MONTH_WORDS})$RB""")
    val WEEKDAY = re(
        """$LB(?:(?:(${Lexicon.NEXT_WORDS})|(${Lexicon.THIS_WORDS})|(${Lexicon.LAST_WORDS}))\s+)?(${Lexicon.WEEKDAYS.pattern})$RB""",
    )
    val DAY_AFTER_TOMORROW = re("""$LB(?:${Lexicon.DAY_AFTER_TOMORROW})$RB""")
    val DAY_BEFORE_YESTERDAY = re("""$LB(?:${Lexicon.DAY_BEFORE_YESTERDAY})$RB""")
    val TOMORROW = re("""$LB(?:${Lexicon.TOMORROW})$RB""")
    val YESTERDAY = re("""$LB(?:${Lexicon.YESTERDAY})$RB""")
    val TODAY = re("""$LB(?:${Lexicon.TODAY})$RB""")
    val KAL = re("""$LB(?:${Lexicon.KAL})$RB""")
    val PARSO = re("""$LB(?:${Lexicon.PARSO})$RB""")
    val DAYPART = re("""$LB($PART)$RB""")

    val SHORT_WEEKDAY_CUE = re("""(?:on|by|this|next|last|till|until|before|from|coming)\s+$""")
    val RECURRING_CUE = re("""(?:every|each|har|हर)\s+$""")
    val TAK_AFTER = Regex("""^\s{0,3}(?:tak|तक)$RB""", IC)
}

private class Run(private val text: String, private val ctx: ExtractionContext) {
    private val masked = Masking.mask(text)
    private val sentences = Sentences.split(masked)
    private val now: ZonedDateTime = Instant.ofEpochMilli(ctx.nowMs).atZone(ctx.zone)
    private val today: LocalDate = now.toLocalDate()
    private val claimed = BooleanArray(masked.length)
    private val atoms = ArrayList<Atom>()
    private val tenseCache = HashMap<Int, Tense.Score>()

    fun hits(): List<DateHit> {
        findAll()
        atoms.sortBy { it.start }
        val merged = ArrayList<Atom>()
        var cur: Atom? = null
        for (a in atoms) {
            val c = cur
            if (c == null) { cur = a; continue }
            val m = tryMerge(c, a)
            if (m != null) cur = m else { merged.add(c); cur = a }
        }
        cur?.let { merged.add(it) }
        return merged.mapNotNull { toHit(it) }
    }

    // ---------- atom discovery ----------

    private fun findAll() {
        scan(P.ISO) { m ->
            atom(m, 0.95f, date = ymd(m.int(1), m.int(2), m.int(3)), form = Form.ABSOLUTE)
        }
        scan(P.NUMERIC) { m ->
            var d = m.int(1)
            var mo = m.int(3)
            val sep = m.groupValues[2]
            val yearText = m.groupValues[4]
            // "2.5.10" and "10.2.15.3" are version numbers and addresses: a dotted date needs a four digit year
            if (sep == "." && yearText.length < 4) return@scan null
            if (mo > 12 && d <= 12) { val t = d; d = mo; mo = t }
            // "03/04/2026" reads as 3 April or 4 March: dd/mm is assumed, but the hit is flagged and less sure
            val ambiguous = d <= 12 && mo <= 12 && d != mo
            val y = m.int(4).let { if (it < 100) 2000 + it else it }
            atom(m, if (ambiguous) 0.7f else 0.95f, date = ymd(y, mo, d), form = Form.ABSOLUTE)?.also { it.ambiguous = ambiguous }
        }
        scan(P.DAY_MONTH) { m ->
            val month = Lexicon.MONTHS.lookup(m.groupValues[2]) ?: return@scan null
            val year = m.groupValues[3].ifEmpty { m.groupValues[4] }.ifEmpty { m.groupValues[5] }.let { y ->
                if (y.isEmpty()) null else Rx.intOf(y).let { if (it < 100) 2000 + it else it }
            }
            atom(m, if (year != null) 0.95f else 0.9f, date = absolute(m.int(1), month, year, m.range.first, m.range.last + 1), form = Form.ABSOLUTE)
        }
        scan(P.MONTH_DAY) { m ->
            val month = Lexicon.MONTHS.lookup(m.groupValues[1]) ?: return@scan null
            val year = m.groupValues[3].ifEmpty { null }?.let { Rx.intOf(it) }
            atom(m, if (year != null) 0.95f else 0.9f, date = absolute(m.int(2), month, year, m.range.first, m.range.last + 1), form = Form.ABSOLUTE)
        }
        scan(P.DAY_TARIKH) { m -> atom(m, 0.8f, date = nextDayOfMonth(m.int(1)), form = Form.ABSOLUTE) }
        scan(P.DAY_ORDINAL) { m ->
            val g = m.groups[1]!!
            Atom(g.range.first, m.range.last + 1, 0.7f, date = nextDayOfMonth(m.int(1)), form = Form.ABSOLUTE).takeIf { it.date != null }
        }

        scan(P.IN_EN) { m -> duration(m, number(m.groupValues[1]), Lexicon.UNITS_EN.lookup(m.groupValues[2]), 1) }
        scan(P.IN_HI) { m -> duration(m, number(m.groupValues[1]), Lexicon.UNITS_HI.lookup(m.groupValues[2]), 1) }
        scan(P.AGO_EN) { m -> duration(m, number(m.groupValues[1]), Lexicon.UNITS_EN.lookup(m.groupValues[2]), -1) }
        scan(P.AGO_HI) { m -> duration(m, number(m.groupValues[1]), Lexicon.UNITS_HI.lookup(m.groupValues[2]), -1) }

        scan(P.BAJE) { m -> baje(m) }
        scan(P.DEDH_DHAI) { m ->
            val v = Lexicon.DEDH_DHAI.lookup(m.groupValues[1]) ?: return@scan null
            Atom(m.range.first, m.range.last + 1, 0.85f, hour = v / 60, minute = v % 60)
        }
        scan(P.AM_PM_RANGE) { m ->
            val h1 = Rx.intOf(m.groupValues[1])
            val h2 = Rx.intOf(m.groupValues[3])
            val min = m.groupValues[2].ifEmpty { "0" }.let { Rx.intOf(it) }
            if (h1 !in 1..12 || h2 !in 1..12 || min !in 0..59) return@scan null
            val endPm = m.groupValues[5].startsWith("p", ignoreCase = true)
            val startPm = if (h1 % 12 > h2 % 12) !endPm else endPm
            clock(m, 0.9f, (h1 % 12) + if (startPm) 12 else 0, min, true, m.groupValues[6])
        }
        scan(P.AM_PM) { m ->
            val h = Rx.intOf(m.groupValues[1])
            val min = m.groupValues[2].ifEmpty { "0" }.let { Rx.intOf(it) }
            if (h !in 1..12 || min !in 0..59) return@scan null
            val pm = m.groupValues[3].startsWith("p", ignoreCase = true)
            clock(m, 0.95f, (h % 12) + if (pm) 12 else 0, min, true, m.groupValues[4])
        }
        scan(P.H24) { m ->
            val hs = m.groupValues[1]
            val h = Rx.intOf(hs)
            val explicit = h >= 13 || hs.length == 2 || m.groupValues[3].isNotEmpty()
            clock(m, if (explicit) 0.9f else 0.7f, h, m.int(2), explicit, m.groupValues[4])
        }
        scan(P.MILITARY) { m -> clock(m, 0.9f, m.int(1), m.int(2), true, m.groupValues[3]) }
        scan(P.NOON) { m -> Atom(m.range.first, m.range.last + 1, 0.9f, hour = 12, explicit = true) }
        scan(P.MIDNIGHT) { m -> Atom(m.range.first, m.range.last + 1, 0.85f, hour = 0, explicit = true, midnight = true) }
        scan(P.OCLOCK) { m ->
            val h = Rx.intOf(m.groupValues[1])
            if (h !in 1..12) null else Atom(m.range.first, m.range.last + 1, 0.75f, hour = h)
        }
        scan(P.AT_HOUR) { m ->
            val h = Rx.intOf(m.groupValues[3])
            if (h !in 1..12) return@scan null
            val soft = m.groupValues[1].lowercase() in setOf("by", "before", "till", "until")
            Atom(m.range.first, m.range.last + 1, if (soft) 0.6f else 0.7f, hour = h)
        }

        scan(P.EOD) { m -> Atom(m.range.first, m.range.last + 1, 0.8f, part = Part.EOD, standalone = true) }
        scan(P.END_OF_MONTH) { m ->
            atom(m, 0.85f, date = today.with(TemporalAdjusters.lastDayOfMonth()), form = Form.RELATIVE)
        }
        scan(P.END_OF_WEEK) { m ->
            val friday = today.with(DayOfWeek.MONDAY).plusDays(4)
            atom(m, 0.75f, date = if (friday.isBefore(today)) friday.plusWeeks(1) else friday, form = Form.RELATIVE)
        }
        scan(P.TONIGHT) { m ->
            val part = if (m.groupValues[1].isEmpty()) Part.NIGHT else Lexicon.partOf(m.groupValues[1])
            Atom(m.range.first, m.range.last + 1, 0.9f, date = today, form = Form.RELATIVE, part = part)
        }
        scan(P.NEXT_WEEK) { m ->
            atom(m, 0.85f, date = today.with(TemporalAdjusters.next(DayOfWeek.MONDAY)), form = Form.RELATIVE)
        }
        scan(P.NEXT_MONTH) { m ->
            atom(m, 0.85f, date = today.with(TemporalAdjusters.firstDayOfNextMonth()), form = Form.RELATIVE)
        }
        scan(P.WEEKDAY) { m -> weekday(m) }

        scan(P.DAY_AFTER_TOMORROW) { m -> atom(m, 0.9f, date = today.plusDays(2), form = Form.RELATIVE) }
        scan(P.DAY_BEFORE_YESTERDAY) { m -> atom(m, 0.9f, date = today.minusDays(2), form = Form.RELATIVE) }
        scan(P.TOMORROW) { m -> atom(m, 0.9f, date = today.plusDays(1), form = Form.RELATIVE) }
        scan(P.YESTERDAY) { m -> atom(m, 0.9f, date = today.minusDays(1), form = Form.RELATIVE) }
        scan(P.TODAY) { m -> atom(m, 0.9f, date = today, form = Form.RELATIVE) }
        scan(P.KAL) { m -> hindiAmbiguousDay(m, 1) }
        scan(P.PARSO) { m -> hindiAmbiguousDay(m, 2) }
        scan(P.DAYPART) { m ->
            val part = Lexicon.partOf(m.value) ?: return@scan null
            Atom(m.range.first, m.range.last + 1, 0.85f, part = part)
        }
    }

    private fun scan(re: Regex, build: (MatchResult) -> Atom?) {
        for (m in re.findAll(g(masked))) {
            val a = build(m) ?: continue
            if (a.date == null && a.hour == null && a.part == null && a.instant == null) continue
            if (!claim(a.start, a.end)) continue
            atoms.add(a)
        }
    }

    private fun claim(s: Int, e: Int): Boolean {
        for (i in s until e) if (claimed[i]) return false
        for (i in s until e) claimed[i] = true
        return true
    }

    private fun MatchResult.int(group: Int): Int = Rx.intOf(groupValues[group])

    private fun atom(m: MatchResult, conf: Float, date: LocalDate?, form: Form): Atom? =
        if (date == null) null else Atom(m.range.first, m.range.last + 1, conf, date = date, form = form)

    /** A clock-time atom; [tzText] is the zone suffix the pattern captured ("PST", "UTC+5:30") or empty. */
    private fun clock(m: MatchResult, conf: Float, hour: Int, minute: Int, explicit: Boolean, tzText: String): Atom? {
        if (hour !in 0..23 || minute !in 0..59) return null
        val a = Atom(m.range.first, m.range.last + 1, conf, hour = hour, minute = minute, explicit = explicit)
        if (tzText.isNotEmpty()) {
            val z = Zones.parse(tzText) ?: return a
            a.tz = z.offset
            // CST, BST, IST ... mean different zones in different countries; unless the device zone settles it, say so
            if (z.ambiguous && ctx.zone.rules.getOffset(now.toInstant()) != z.offset) {
                a.ambiguous = true
                a.conf = minOf(a.conf, 0.75f)
            }
        }
        return a
    }

    private fun ymd(y: Int, m: Int, d: Int): LocalDate? =
        try { LocalDate.of(y, m, d) } catch (e: DateTimeException) { null }

    /**
     * Year-less dates: this year, or next year when this year's day is already behind us. In a past-tense phrase
     * ("paid on 5 Dec") it is the other way round: the most recent such day, this year or last. A day of this year that is behind
     * us, however far, stays this year's when the phrase says "was", "had", "expired" or "overdue" (or "था", "थी", "tha", "thi") just
     * before or after it, even beside a future word: "was due on 2 Dec" read on 11 Dec is the 2 Dec just gone, and "was due on 5 Sep"
     * the 5 Sep gone, never next year's.
     */
    private fun absolute(day: Int, month: Int, year: Int?, at: Int, end: Int): LocalDate? {
        if (year != null) return ymd(year, month, day)
        // "last year" beside it names the year: the day of the year before, whatever the tense
        if (wordsNear(at, end, DateParser.LAST_YEAR)) return ymd(today.year - 1, month, day)
        val thisYear = ymd(today.year, month, day)
        if (localTense(at).isPast) {
            if (thisYear != null && !thisYear.isAfter(today)) return thisYear
            return ymd(today.year - 1, month, day) ?: thisYear
        }
        if (thisYear != null && !thisYear.isBefore(today)) return thisYear
        if (thisYear != null && pastMarkerNear(at, end)) return thisYear
        return ymd(today.year + 1, month, day) ?: thisYear
    }

    /** "was", "had", "था", "tha" in the few words before [at] or after [end], in the same sentence. */
    private fun pastMarkerNear(at: Int, end: Int): Boolean {
        val idx = Sentences.indexAt(sentences, at)
        val sStart = if (idx < 0) 0 else sentences[idx].start
        val sEnd = if (idx < 0) masked.length else sentences[idx].end
        val before = masked.substring(maxOf(sStart, at - 24), at)
        val after = if (end < sEnd) masked.substring(end, minOf(sEnd, end + 32)) else ""
        return Tense.hasPastMarker(before) || Tense.hasPastMarker(after)
    }

    /** [re] in the few words before [at] or after [end], in the same sentence. */
    private fun wordsNear(at: Int, end: Int, re: Regex): Boolean {
        val idx = Sentences.indexAt(sentences, at)
        val sStart = if (idx < 0) 0 else sentences[idx].start
        val sEnd = if (idx < 0) masked.length else sentences[idx].end
        val before = masked.substring(maxOf(sStart, at - 24), at)
        val after = if (end < sEnd) masked.substring(end, minOf(sEnd, end + 24)) else ""
        return re.containsMatchIn(before) || re.containsMatchIn(after)
    }

    /** Tense cues in the few words before [pos] (same sentence): "paid on", "was on", "debited on". */
    private fun localTense(pos: Int): Tense.Score {
        val idx = Sentences.indexAt(sentences, pos)
        val from = if (idx < 0) maxOf(0, pos - 24) else maxOf(sentences[idx].start, pos - 24)
        return Tense.score(masked.substring(from, pos))
    }

    /** "the 15th": the next day with that number, today included. */
    private fun nextDayOfMonth(day: Int): LocalDate? {
        var ym = java.time.YearMonth.from(today)
        repeat(14) {
            if (day <= ym.lengthOfMonth()) {
                val d = ym.atDay(day)
                if (!d.isBefore(today)) return d
            }
            ym = ym.plusMonths(1)
        }
        return null
    }

    private fun number(token: String): Int? {
        val t = token.trim()
        if (t.equals("a", true) || t.equals("an", true)) return 1
        return t.toIntOrNull() ?: Rx.intOf(t).takeIf { it >= 0 } ?: Lexicon.NUMBER_WORDS.lookup(t)
    }

    private fun duration(m: MatchResult, n: Int?, unit: Int?, sign: Int): Atom? {
        if (n == null || unit == null) return null
        val k = (n * sign).toLong()
        val start = m.range.first
        val end = m.range.last + 1
        return when (unit) {
            Lexicon.U_MIN -> Atom(start, end, 0.9f, instant = now.plusMinutes(k).withSecond(0).withNano(0))
            Lexicon.U_HOUR -> Atom(start, end, 0.9f, instant = now.plusHours(k).withSecond(0).withNano(0))
            Lexicon.U_DAY -> Atom(start, end, 0.9f, date = today.plusDays(k), form = Form.RELATIVE)
            Lexicon.U_WEEK -> Atom(start, end, 0.9f, date = today.plusWeeks(k), form = Form.RELATIVE)
            Lexicon.U_MONTH -> Atom(start, end, 0.85f, date = today.plusMonths(k), form = Form.RELATIVE)
            else -> null
        }
    }

    private fun baje(m: MatchResult): Atom? {
        val partWord = m.groupValues[1].ifEmpty { m.groupValues[5] }
        val part = if (partWord.isEmpty()) null else Lexicon.partOf(partWord)
        val token = m.groupValues[3]
        var hour = if (token.firstOrNull()?.let { Character.digit(it, 10) >= 0 } == true) Rx.intOf(token) else Lexicon.NUMBER_WORDS.lookup(token) ?: -1
        var minute = m.groupValues[4].ifEmpty { "0" }.let { Rx.intOf(it) }
        val frac = m.groupValues[2]
        if (frac.isNotEmpty()) {
            when (Lexicon.FRACTIONS.lookup(frac)) {
                30 -> minute = 30
                15 -> minute = 15
                45 -> { minute = 45; hour = if (hour <= 1) 12 else hour - 1 }
            }
        }
        if (hour !in 0..23 || minute !in 0..59) return null
        val explicit = hour > 12 || hour == 0
        return Atom(
            m.range.first, m.range.last + 1, if (part != null || explicit) 0.9f else 0.75f, hour = hour, minute = minute,
            explicit = explicit, part = part, midnight = part == Part.NIGHT && hour == 12 && minute == 0,
        )
    }

    private fun weekday(m: MatchResult): Atom? {
        val key = Lexicon.norm(m.groupValues[4])
        val dow = Lexicon.WEEKDAYS.map[key] ?: return null
        val mod = when {
            m.groupValues[1].isNotEmpty() -> 'N'
            m.groupValues[2].isNotEmpty() -> 'T'
            m.groupValues[3].isNotEmpty() -> 'L'
            else -> 'B'
        }
        val before = masked.substring(maxOf(0, m.range.first - 12), m.range.first)
        if (mod == 'B' && P.RECURRING_CUE.containsMatchIn(before)) return null
        if (key in Lexicon.SHORT_WEEKDAYS && mod == 'B' && !P.SHORT_WEEKDAY_CUE.containsMatchIn(before)) return null
        val target = DayOfWeek.of(dow)
        val date = when (mod) {
            'N' -> today.with(TemporalAdjusters.next(DayOfWeek.MONDAY)).plusDays((dow - 1).toLong())
            'T' -> today.with(DayOfWeek.MONDAY).plusDays((dow - 1).toLong()).let { if (it.isBefore(today)) it.plusWeeks(1) else it }
            'L' -> today.with(TemporalAdjusters.previous(target))
            else -> today.with(TemporalAdjusters.next(target))
        }
        return Atom(m.range.first, m.range.last + 1, if (mod == 'B') 0.85f else 0.9f, date = date, form = Form.WEEKDAY)
    }

    /** "kal" / "parso": [n] days forward or backward depending on the sentence's tense. */
    private fun hindiAmbiguousDay(m: MatchResult, n: Long): Atom {
        val score = tenseAt(m.range.first)
        val deadline = P.TAK_AFTER.containsMatchIn(masked.substring(m.range.last + 1, minOf(masked.length, m.range.last + 8)))
        val past = score.isPast && !deadline
        val future = (score.isFuture || deadline) && !past
        val conf = if (future) 0.75f else 0.6f
        return Atom(
            m.range.first, m.range.last + 1, conf,
            date = if (past) today.minusDays(n) else today.plusDays(n), form = Form.RELATIVE, ambiguous = true,
        )
    }

    private fun tenseAt(pos: Int): Tense.Score {
        val idx = Sentences.indexAt(sentences, pos)
        if (idx < 0) return Tense.Score(0, 0)
        return tenseCache.getOrPut(idx) { Tense.score(masked.substring(sentences[idx].start, sentences[idx].end)) }
    }

    // ---------- merging ----------

    private fun tryMerge(a: Atom, b: Atom): Atom? {
        if (a.instant != null || b.instant != null) return null
        if (b.start < a.end || b.start - a.end > 12) return null
        if (!Lexicon.DATE_TIME_CONNECTORS.matches(masked.substring(a.end, b.start))) return null
        val bothDates = a.date != null && b.date != null
        if (bothDates) {
            val forms = setOf(a.form, b.form)
            if (forms != setOf(Form.WEEKDAY, Form.ABSOLUTE)) return null
        }
        if (a.hour != null && b.hour != null) return null
        if (a.part != null && b.part != null) return null
        if (a.part == Part.EOD || b.part == Part.EOD) {
            if (a.hour != null || b.hour != null) return null
        }
        val abs = if (b.form == Form.ABSOLUTE) b else a
        val dateSrc = if (bothDates) abs else if (a.date != null) a else b
        val timeSrc = if (a.hour != null) a else b
        return Atom(
            a.start, b.end, minOf(a.conf, b.conf),
            date = dateSrc.date, form = dateSrc.form,
            hour = timeSrc.hour, minute = timeSrc.minute, explicit = timeSrc.explicit,
            part = a.part ?: b.part,
            ambiguous = a.ambiguous || b.ambiguous,
            tz = timeSrc.tz, midnight = timeSrc.midnight && dateSrc.date == null,
        )
    }

    // ---------- resolution ----------

    private fun hour24(a: Atom): Int {
        val h = a.hour!!
        if (a.explicit || h > 12) return h
        return when (a.part) {
            Part.MORNING -> h
            Part.AFTERNOON -> if (h in 1..6) h + 12 else h
            Part.EVENING -> if (h in 1..11) h + 12 else h
            Part.NIGHT -> if (h in 6..11) h + 12 else if (h == 12) 0 else h
            else -> if (h in 1..6) h + 12 else h
        }
    }

    private fun toHit(a: Atom): DateHit? {
        a.instant?.let {
            return DateHit(a.start, a.end, it.toInstant().toEpochMilli(), DatePrecision.TIME, a.conf, false, hasDate = true, hasTime = true)
        }
        val hasDate = a.date != null
        val hasTime = a.hour != null
        if (!hasDate && !hasTime && !(a.part != null && a.standalone)) return null
        val time: LocalTime
        val precision: DatePrecision
        when {
            hasTime -> { time = LocalTime.of(hour24(a), a.minute); precision = DatePrecision.TIME }
            a.part != null -> { time = LocalTime.of(a.part!!.defaultHour, 0); precision = DatePrecision.DAYPART }
            else -> { time = LocalTime.MIDNIGHT; precision = DatePrecision.DAY }
        }
        val zone: java.time.ZoneId = a.tz ?: ctx.zone
        var date = a.date
        if (date == null) {
            date = today
            if (hasTime && a.midnight) {
                date = date.plusDays(1)
            } else if (hasTime && ZonedDateTime.of(date, time, zone).isBefore(now) && tenseAt(a.start).isFuture) {
                date = date.plusDays(1)
            }
        }
        val epoch = ZonedDateTime.of(date, time, zone).toInstant().toEpochMilli()
        return DateHit(a.start, a.end, epoch, precision, a.conf, a.ambiguous, hasDate, hasTime)
    }
}
