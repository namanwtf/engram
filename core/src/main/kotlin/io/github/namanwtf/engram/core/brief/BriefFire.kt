package io.github.namanwtf.engram.core.brief

import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.store.SensitivityRules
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

/**
 * Which brief was dealt with for which date (plain preferences), and the note the next unlock writes to the activity log (D166). A date
 * is dealt with when its brief was posted, and also when Android did not let Engram post it or posting failed: the alarm is then armed
 * for the next date, never again for the same one (a refused post must not wake the phone every few minutes until noon).
 */
interface BriefLedger {
    /** The last date of [kind] that was dealt with: posted, refused or failed. The schedule arms the next date after it. */
    fun lastHandled(kind: BriefKind): LocalDate?
    /** Posted: dealt with, and noted for the activity log. */
    fun posted(kind: BriefKind, date: LocalDate, at: Long, counts: Map<String, Int>)
    /** Not posted (refused or failed), but dealt with: the date is not tried again. */
    fun handled(kind: BriefKind, date: LocalDate)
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

/**
 * Calendar events the notification names by their time only (D162): an instance the memory forgot or holds as sensitive, which the
 * digest lists by a short hash of its key ([BriefDigest.withheld]), and any event whose title the sensitivity rules call sensitive,
 * which covers an event added after the digest was made.
 */
object CalendarWithheld {
    /** The first 16 hex characters of the key's SHA-256, as the tombstones of forgotten items begin. */
    fun hash(key: String): String =
        java.security.MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8)).take(8).joinToString("") { "%02x".format(it) }

    /** An instance's series: its key without the start (`calendar:calId:eventId`), the same for every instance of a repeating event. */
    fun series(key: String): String = key.substringBeforeLast(':')

    fun withheld(e: BriefEvent, hashes: Set<String>): Boolean =
        (e.key != null && (hash(e.key) in hashes || hash(series(e.key)) in hashes)) || SensitivityRules.classify(e.title) == Sensitivity.SENSITIVE
}

/** Puts a notification together from the digest and the live facts. Pure. */
object BriefNotice {
    const val MAX_LINES = 6
    const val MAX_EVENTS = 2

    fun compose(
        kind: BriefKind, date: LocalDate, part: DigestPart?, mode: BriefMode, events: List<BriefEvent>, backup: BackupProblem?,
        p: BriefPhrases, zone: ZoneId, now: Long, withheld: Set<String> = emptySet(),
    ): Notice {
        // a night part made before its own day began knows nothing of that day: it is stale, like a missing one
        val fresh = part?.takeIf { it.localDate() == date && (kind == BriefKind.MORNING || it.computedAt >= date.atStartOfDay(zone).toInstant().toEpochMilli()) }
        val lines = ArrayList<String>()
        val counts = LinkedHashMap<String, Int>()
        fun eventLine(e: BriefEvent, tomorrow: Boolean): String = when {
            mode == BriefMode.COUNTS && e.allDay -> if (tomorrow) p.tomorrowFirstAllDay() else p.firstEventAllDay()
            mode == BriefMode.COUNTS -> if (tomorrow) p.tomorrowFirstAt(p.time(e.start, zone)) else p.firstEventAt(p.time(e.start, zone))
            else -> {
                // forgotten, sensitive or marked sensitive in the memory (the digest's list), or sensitive by its own words: time only
                val title = if (CalendarWithheld.withheld(e, withheld)) p.privateEvent() else e.title
                val l = BriefLine(if (tomorrow) LineKind.TOMORROW_EVENT else LineKind.EVENT, "", title, Why(WhyKind.CALENDAR), at = e.start, allDay = e.allDay)
                BriefWords.line(l, p, now, zone)
            }
        }
        val sorted = events.sortedWith(compareBy<BriefEvent>({ !it.allDay }, { it.start }))
        when (kind) {
            BriefKind.MORNING -> {
                val shown = if (mode == BriefMode.COUNTS) sorted.take(1) else sorted.take(MAX_EVENTS)
                shown.forEach { lines += eventLine(it, tomorrow = false) }
                counts["events"] = events.size
                // a backup problem comes before the digest's lines, so the cap never drops it
                backup?.let { lines += BriefWords.cut(p.backup(it.days), BriefWords.MAX_CHARS); counts[DigestCounts.BACKUP] = 1 }
                when {
                    fresh == null -> lines += p.stale()
                    else -> {
                        lines += said(fresh, mode, DigestCounts.MORNING, p)
                        counts += fresh.counts
                    }
                }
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
        /** Android did not let Engram post. The date is dealt with: the next alarm is for the next date. */
        data class Blocked(val notice: Notice) : Outcome
        /** Posting threw. The date is dealt with too. */
        data object Failed : Outcome
    }

    fun fire(kind: BriefKind, settings: BriefSettings, now: Long, zone: ZoneId): Outcome {
        val slot = BriefSchedule.due(kind, settings, now, zone, ledger.lastHandled(kind)) ?: return Outcome.NotDue
        val notice = try {
            val digest = runCatching { digests.read() }.getOrNull()
            val eventsDate = if (kind == BriefKind.MORNING) slot.date else slot.date.plusDays(1)
            val events = runCatching { live.events(eventsDate, zone, digest?.calendars.orEmpty()) }.getOrDefault(emptyList())
            val backup = if (kind == BriefKind.MORNING) runCatching { live.backup(now) }.getOrNull() else null
            BriefNotice.compose(kind, slot.date, digest?.part(kind), settings.mode, events, backup, phrases, zone, now, digest?.withheld.orEmpty().toSet())
        } catch (e: Exception) {
            ledger.handled(kind, slot.date); return Outcome.Failed
        }
        val posted = try { poster.post(notice) } catch (e: Exception) { ledger.handled(kind, slot.date); return Outcome.Failed }
        if (!posted) { ledger.handled(kind, slot.date); return Outcome.Blocked(notice) }
        ledger.posted(kind, slot.date, now, notice.counts)
        return Outcome.Posted(notice)
    }
}
