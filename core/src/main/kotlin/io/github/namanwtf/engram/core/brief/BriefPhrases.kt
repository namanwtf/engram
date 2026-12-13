package io.github.namanwtf.engram.core.brief

import io.github.namanwtf.engram.core.matters.Ranker
import io.github.namanwtf.engram.core.matters.Reason
import io.github.namanwtf.engram.core.matters.Reasons
import java.text.BreakIterator
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The words of the briefs, as small templates (D164): each fills in a short fragment ([BriefLine.text], a name, a time) and nothing
 * else, so another language is a translation of these. The app gives its own, made from string resources (with plurals); [English] is
 * the same text for tests. [BriefWords] puts a line together and keeps it within [BriefWords.MAX_CHARS].
 */
interface BriefPhrases {
    fun title(kind: BriefKind): String
    /** The lock screen's version: names nothing. */
    fun publicText(kind: BriefKind): String
    fun time(at: Long, zone: ZoneId): String
    /** "today", "yesterday", "Tuesday", "12 Dec". */
    fun day(at: Long, now: Long, zone: ZoneId): String

    fun event(time: String, title: String): String
    fun allDayEvent(title: String): String
    fun tomorrowEvent(time: String, title: String): String
    fun tomorrowAllDay(title: String): String
    /** In place of the title of an event a notification must not name (forgotten, or sensitive): "Private event". */
    fun privateEvent(): String
    fun reminder(time: String, title: String): String
    fun promiseDue(what: String, who: String?): String
    fun promiseOverdue(what: String, who: String?): String
    fun loop(kind: BriefLoopKind, what: String, who: String?, count: Int): String
    fun theirPromise(who: String?, what: String): String
    fun quiet(name: String, since: String?): String
    fun backup(days: Int?): String
    fun screenshotsWaiting(n: Int): String
    fun promiseMade(what: String): String
    fun oldScreenshots(n: Int): String

    /** "Counts only": one short phrase per count ([DigestCounts] keys). */
    fun count(key: String, n: Int): String
    fun firstEventAt(time: String): String
    fun firstEventAllDay(): String
    fun tomorrowFirstAt(time: String): String
    fun tomorrowFirstAllDay(): String
    fun nothingDue(): String
    fun nightNothing(): String
    /** The digest is for another day (Engram was not opened since): nothing from it is said. */
    fun stale(): String

    fun whyCalendar(): String
    fun whyReminder(): String
    fun whyDueToday(): String
    fun whyOverdue(day: String): String
    fun whyQuiet(perDay: Int, since: String?): String
    fun whyBackup(days: Int?): String
    fun whyWaiting(day: String): String
    fun whyDay(): String
    fun whyOpenedToday(): String
    /** A loop with nothing that ranks it higher: how long it has been open. */
    fun whyOpenSince(day: String): String
    fun whyOldImages(): String
    fun reason(r: Reason, now: Long, zone: ZoneId): String

    /** The same words in English, for tests and anything outside the app. */
    object English : BriefPhrases {
        override fun title(kind: BriefKind) = if (kind == BriefKind.MORNING) "Morning brief" else "Night review"
        override fun publicText(kind: BriefKind) = if (kind == BriefKind.MORNING) "Your morning brief is ready" else "Your night review is ready"
        override fun time(at: Long, zone: ZoneId): String = Instant.ofEpochMilli(at).atZone(zone).format(DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH))
        override fun day(at: Long, now: Long, zone: ZoneId) = Reasons.day(at, now, zone)

        override fun event(time: String, title: String) = "$time $title"
        override fun allDayEvent(title: String) = "All day: $title"
        override fun tomorrowEvent(time: String, title: String) = "Tomorrow $time $title"
        override fun tomorrowAllDay(title: String) = "Tomorrow, all day: $title"
        override fun privateEvent() = "Private event"
        override fun reminder(time: String, title: String) = "Reminder at $time: $title"
        override fun promiseDue(what: String, who: String?) = "Due today: $what" + (who?.let { ", for $it" } ?: "")
        override fun promiseOverdue(what: String, who: String?) = "Overdue: $what" + (who?.let { ", for $it" } ?: "")
        override fun loop(kind: BriefLoopKind, what: String, who: String?, count: Int): String {
            val w = who ?: "someone"
            return when (kind) {
                BriefLoopKind.REPLY_OWED -> "Reply to $w: $what"
                BriefLoopKind.MY_PROMISE -> "You said you would $what"
                BriefLoopKind.MISSED_CALL -> if (count > 1) "Call back $w ($count missed)" else "Call back $w"
                BriefLoopKind.THEIR_PROMISE -> "${who ?: "They"} said they would $what"
                BriefLoopKind.I_ASKED -> "You asked $w: $what"
            }
        }
        override fun theirPromise(who: String?, what: String) = "${who ?: "Someone"} said they would $what"
        override fun quiet(name: String, since: String?) = if (since == null) "$name has kept nothing for weeks" else "$name quiet since $since"
        override fun backup(days: Int?) = if (days == null) "No backup made yet" else "No backup for $days days"
        override fun screenshotsWaiting(n: Int) = if (n == 1) "1 screenshot waiting for its text" else "$n screenshots waiting for their text"
        override fun promiseMade(what: String) = "You promised: $what"
        override fun oldScreenshots(n: Int) = when {
            n >= OLD_SHOTS_CAP -> "$OLD_SHOTS_CAP+ old screenshots can go"
            n == 1 -> "1 old screenshot can go"
            else -> "$n old screenshots can go"
        }

        override fun count(key: String, n: Int): String = when (key) {
            DigestCounts.LOOPS -> plural(n, "open loop", "open loops")
            DigestCounts.PROMISES_DUE -> plural(n, "promise due", "promises due")
            DigestCounts.OVERDUE -> "$n overdue"
            DigestCounts.REMINDERS -> plural(n, "reminder", "reminders")
            DigestCounts.THEIR_PROMISES -> plural(n, "promise to you due", "promises to you due")
            DigestCounts.QUIET -> plural(n, "app quiet", "apps quiet")
            DigestCounts.SCREENSHOTS_WAITING -> plural(n, "screenshot waiting", "screenshots waiting")
            DigestCounts.LOOPS_OPENED -> plural(n, "new loop", "new loops")
            DigestCounts.PROMISES_MADE -> plural(n, "promise made", "promises made")
            DigestCounts.OLD_SCREENSHOTS -> if (n >= OLD_SHOTS_CAP) "$OLD_SHOTS_CAP+ old screenshots can go" else plural(n, "old screenshot can go", "old screenshots can go")
            DigestCounts.BACKUP -> "Backup needs a look"
            else -> "$n"
        }
        override fun firstEventAt(time: String) = "First event at $time"
        override fun firstEventAllDay() = "An all-day event today"
        override fun tomorrowFirstAt(time: String) = "Tomorrow's first event at $time"
        override fun tomorrowFirstAllDay() = "An all-day event tomorrow"
        override fun nothingDue() = "Nothing due today"
        override fun nightNothing() = "Nothing to confirm today"
        override fun stale() = "Open Engram for today's brief"

        override fun whyCalendar() = "In your calendar"
        override fun whyReminder() = "You asked to be reminded"
        override fun whyDueToday() = "Due today"
        override fun whyOverdue(day: String) = "Overdue since $day"
        override fun whyQuiet(perDay: Int, since: String?) = "Usually keeps about $perDay a day" + (since?.let { "; nothing since $it" } ?: "")
        override fun whyBackup(days: Int?) = if (days == null) "A backup folder is chosen and nothing was written yet" else "The last backup was $days days ago"
        override fun whyWaiting(day: String) = "Waiting since $day"
        override fun whyDay() = "What Engram kept today"
        override fun whyOpenedToday() = "Started today: is it right?"
        override fun whyOpenSince(day: String) = "Open since $day"
        override fun whyOldImages() = "Old screenshots nothing keeps: not from an important person, no reminder"
        override fun reason(r: Reason, now: Long, zone: ZoneId) = Reasons.english(r, now, zone)

        private fun plural(n: Int, one: String, many: String) = "$n ${if (n == 1) one else many}"
    }
}

/** Puts the lines of a brief into words, each at most [MAX_CHARS] long (D162). */
object BriefWords {
    const val MAX_CHARS = 60
    const val ELLIPSIS = "…"

    /** The line's words. A long fragment is cut (at a whole character) so the line fits; the template's own words are kept. */
    fun line(l: BriefLine, p: BriefPhrases, now: Long, zone: ZoneId, max: Int = MAX_CHARS): String {
        val time = l.at?.let { p.time(it, zone) }.orEmpty()
        val template: (String) -> String = when (l.kind) {
            LineKind.EVENT -> { t -> if (l.allDay) p.allDayEvent(t) else p.event(time, t) }
            LineKind.TOMORROW_EVENT -> { t -> if (l.allDay) p.tomorrowAllDay(t) else p.tomorrowEvent(time, t) }
            LineKind.REMINDER -> { t -> p.reminder(time, t) }
            LineKind.PROMISE_DUE -> { t -> p.promiseDue(t, whoUnlessNamed(l.who, l.text)) }
            LineKind.PROMISE_OVERDUE -> { t -> p.promiseOverdue(t, whoUnlessNamed(l.who, l.text)) }
            LineKind.LOOP, LineKind.LOOP_OPENED -> { t -> p.loop(l.loopKind ?: BriefLoopKind.REPLY_OWED, t, l.who, l.count) }
            LineKind.THEIR_PROMISE -> { t -> p.theirPromise(l.who, t) }
            LineKind.QUIET -> { t -> p.quiet(t, l.at?.let { since(it, p, now, zone) }) }
            LineKind.BACKUP -> { _ -> p.backup(l.count.takeIf { it >= 0 }) }
            LineKind.SCREENSHOTS_WAITING -> { _ -> p.screenshotsWaiting(l.count) }
            LineKind.DAY -> { t -> t }
            LineKind.PROMISE_MADE -> { t -> p.promiseMade(t) }
            LineKind.OLD_SCREENSHOTS -> { _ -> p.oldScreenshots(l.count) }
        }
        return fit(l.text, max, template)
    }

    /** The line that may leave Engram: the day's sentence without calls and places; otherwise the line itself. */
    fun shareableLine(l: BriefLine, p: BriefPhrases, now: Long, zone: ZoneId): String? = when {
        l.localOnly -> null
        l.kind == LineKind.DAY -> l.shareable?.let { fit(it, MAX_CHARS) { s -> s } }
        else -> line(l, p, now, zone)
    }

    /** Why the line is there, in words. */
    fun why(w: Why, p: BriefPhrases, now: Long, zone: ZoneId): String = when (w.kind) {
        WhyKind.CALENDAR -> p.whyCalendar()
        WhyKind.REMINDER_SET -> p.whyReminder()
        WhyKind.DUE_TODAY -> p.whyDueToday()
        WhyKind.OVERDUE -> p.whyOverdue(p.day(w.at ?: now, now, zone))
        WhyKind.RANKED -> if (w.reasons.isNotEmpty()) w.reasons.take(2).joinToString(" · ") { p.reason(it, now, zone) }
            else w.at?.let { p.whyOpenSince(since(it, p, now, zone)) } ?: ""
        WhyKind.QUIET -> p.whyQuiet(w.count ?: 0, w.at?.let { since(it, p, now, zone) })
        WhyKind.BACKUP -> p.whyBackup(w.count)
        WhyKind.WAITING -> p.whyWaiting(p.day(w.at ?: now, now, zone))
        WhyKind.DAY -> p.whyDay()
        WhyKind.OPENED_TODAY -> p.whyOpenedToday()
        WhyKind.OLD_IMAGES -> p.whyOldImages()
    }

    /** The person a promise is for, unless its words already name them ("send the deck to Asha", not "…, for Asha"). */
    internal fun whoUnlessNamed(who: String?, words: String): String? {
        val first = who?.trim()?.split(Regex("\\s+"))?.firstOrNull()?.takeIf { it.isNotEmpty() } ?: return who
        return if (Regex("(?i)(?<![\\p{L}\\p{M}\\p{N}])" + Regex.escape(first) + "(?![\\p{L}\\p{M}\\p{N}])").containsMatchIn(words)) null else who
    }

    /** A time today ("08:10"), else the day ("yesterday", "Tuesday"). */
    private fun since(at: Long, p: BriefPhrases, now: Long, zone: ZoneId): String =
        if (Ranker.daysBetween(at, now, zone) == 0L) p.time(at, zone) else p.day(at, now, zone)

    /**
     * [template] applied to [fragment], cut to [max] characters: the fragment is shortened (at a whole character, so no letter of
     * Devanagari or an emoji is split) and ends with an ellipsis; if the template alone is too long, the whole line is cut.
     */
    fun fit(fragment: String, max: Int, template: (String) -> String): String {
        val clean = fragment.replace(Regex("\\s+"), " ").trim()
        val full = template(clean)
        if (full.length <= max) return full
        // a long fragment is first cut near the limit (at a whole character), then shortened one character at a time
        var f = if (clean.length > max) clean.substring(0, boundaryAtMost(clean, max)) else clean
        while (f.isNotEmpty()) {
            f = dropLastChar(f).trimEnd()
            val s = template(f + ELLIPSIS)
            if (s.length <= max) return s
        }
        return cut(template(""), max)
    }

    /** [s] cut to at most [max] characters at a character boundary, with an ellipsis when cut. */
    fun cut(s: String, max: Int): String {
        if (s.length <= max) return s
        var t = s
        while (t.length > max - 1 && t.isNotEmpty()) t = dropLastChar(t)
        return t.trimEnd() + ELLIPSIS
    }

    private fun boundaryAtMost(s: String, at: Int): Int {
        val it = BreakIterator.getCharacterInstance(Locale.ROOT)
        it.setText(s)
        return if (it.isBoundary(at)) at else it.preceding(at).coerceAtLeast(0)
    }

    private fun dropLastChar(s: String): String {
        val it = BreakIterator.getCharacterInstance(Locale.ROOT)
        it.setText(s)
        val end = it.last()
        val prev = it.previous()
        return if (prev == BreakIterator.DONE || end == 0) "" else s.substring(0, prev)
    }
}
