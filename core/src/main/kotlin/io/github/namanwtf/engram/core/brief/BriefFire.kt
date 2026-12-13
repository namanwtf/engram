package io.github.namanwtf.engram.core.brief

import java.time.LocalDate
import java.time.ZoneId

/**
 * What the fire-time code may read besides the digest, none of it from the memory (D163): the events of a day from the system calendar
 * (only the calendars the digest names, only while the calendar source is on and calendar access is granted), and the automatic
 * backup's state from its plain preferences.
 */
interface LiveFacts {
    fun events(date: LocalDate, zone: ZoneId, calendars: List<DigestCalendar>): List<BriefEvent>
    fun backup(now: Long): BackupProblem?
}

/** Which brief was posted for which date (plain preferences), and the note the next unlock writes to the activity log (D166). */
interface BriefLedger {
    fun lastPosted(kind: BriefKind): LocalDate?
    fun posted(kind: BriefKind, date: LocalDate, at: Long, counts: Map<String, Int>)
}

/** Posts the notification. False when Android does not let Engram post (notifications off, the channel blocked). */
fun interface BriefPoster {
    fun post(notice: Notice): Boolean
}

/**
 * A brief's notification. [text] is the collapsed line (the first event, or "Nothing due today"); [lines] the expanded ones, each at
 * most [BriefWords.MAX_CHARS]. [publicTitle] and [publicText] are what a locked screen shows: they name nothing (D162).
 */
data class Notice(
    val kind: BriefKind,
    val date: LocalDate,
    val title: String,
    val text: String,
    val lines: List<String>,
    val publicTitle: String,
    val publicText: String,
    val counts: Map<String, Int>,
)

/** Puts a notification together from the digest and the live facts. Pure. */
object BriefNotice {
    const val MAX_LINES = 6
    const val MAX_EVENTS = 2

    fun compose(
        kind: BriefKind, date: LocalDate, part: DigestPart?, mode: BriefMode, events: List<BriefEvent>, backup: BackupProblem?,
        p: BriefPhrases, zone: ZoneId, now: Long,
    ): Notice {
        val fresh = part?.takeIf { it.localDate() == date }
        val lines = ArrayList<String>()
        val counts = LinkedHashMap<String, Int>()
        fun eventLine(e: BriefEvent, tomorrow: Boolean): String = when {
            mode == BriefMode.COUNTS && e.allDay -> if (tomorrow) p.tomorrowFirstAllDay() else p.firstEventAllDay()
            mode == BriefMode.COUNTS -> if (tomorrow) p.tomorrowFirstAt(p.time(e.start, zone)) else p.firstEventAt(p.time(e.start, zone))
            else -> {
                val l = BriefLine(if (tomorrow) LineKind.TOMORROW_EVENT else LineKind.EVENT, "", e.title, Why(WhyKind.CALENDAR), at = e.start, allDay = e.allDay)
                BriefWords.line(l, p, now, zone)
            }
        }
        val sorted = events.sortedWith(compareBy<BriefEvent>({ !it.allDay }, { it.start }))
        when (kind) {
            BriefKind.MORNING -> {
                val shown = if (mode == BriefMode.COUNTS) sorted.take(1) else sorted.take(MAX_EVENTS)
                shown.forEach { lines += eventLine(it, tomorrow = false) }
                counts["events"] = events.size
                when {
                    fresh == null -> lines += p.stale()
                    else -> {
                        lines += said(fresh, mode, DigestCounts.MORNING, p)
                        counts += fresh.counts
                    }
                }
                backup?.let { lines += BriefWords.cut(p.backup(it.days), BriefWords.MAX_CHARS); counts[DigestCounts.BACKUP] = 1 }
                if (fresh != null && fresh.empty && backup == null) lines.add(0, p.nothingDue())
            }
            BriefKind.NIGHT -> {
                when {
                    fresh == null -> lines += p.stale()
                    else -> {
                        if (mode == BriefMode.LINES) fresh.day?.let { lines += it }
                        lines += said(fresh, mode, DigestCounts.NIGHT, p)
                        counts += fresh.counts
                        if (fresh.empty) lines.add(0, p.nightNothing())
                    }
                }
                sorted.firstOrNull()?.let { lines += eventLine(it, tomorrow = true) }
            }
        }
        val capped = lines.map { BriefWords.cut(it, BriefWords.MAX_CHARS) }.take(MAX_LINES)
        return Notice(kind, date, p.title(kind), capped.firstOrNull() ?: p.publicText(kind), capped, p.title(kind), p.publicText(kind), counts)
    }

    private fun said(part: DigestPart, mode: BriefMode, order: List<String>, p: BriefPhrases): List<String> = when (mode) {
        BriefMode.LINES -> part.lines
        BriefMode.COUNTS -> order.mapNotNull { k -> part.counts[k]?.takeIf { it > 0 }?.let { p.count(k, it) } }
    }
}

/**
 * The alarm went off (D163). Its only inputs are these interfaces: it cannot reach the vault or the store, by construction (a test
 * checks its constructor), so it can never open the memory. Decides whether a brief is due ([BriefSchedule.due]), reads the digest
 * and the live facts, posts, and notes what it posted.
 */
class BriefFire(
    private val digests: DigestReader,
    private val live: LiveFacts,
    private val ledger: BriefLedger,
    private val poster: BriefPoster,
    private val phrases: BriefPhrases,
) {
    sealed interface Outcome {
        data class Posted(val notice: Notice) : Outcome
        /** Not due now: off, early, late (past its deadline) or already posted for that date. */
        data object NotDue : Outcome
        /** Android did not let Engram post. */
        data class Blocked(val notice: Notice) : Outcome
    }

    fun fire(kind: BriefKind, settings: BriefSettings, now: Long, zone: ZoneId): Outcome {
        val slot = BriefSchedule.due(kind, settings, now, zone, ledger.lastPosted(kind)) ?: return Outcome.NotDue
        val digest = runCatching { digests.read() }.getOrNull()
        val eventsDate = if (kind == BriefKind.MORNING) slot.date else slot.date.plusDays(1)
        val events = runCatching { live.events(eventsDate, zone, digest?.calendars.orEmpty()) }.getOrDefault(emptyList())
        val backup = if (kind == BriefKind.MORNING) runCatching { live.backup(now) }.getOrNull() else null
        val notice = BriefNotice.compose(kind, slot.date, digest?.part(kind), settings.mode, events, backup, phrases, zone, now)
        if (!poster.post(notice)) return Outcome.Blocked(notice)
        ledger.posted(kind, slot.date, now, notice.counts)
        return Outcome.Posted(notice)
    }
}
