package io.github.namanwtf.engram.brief

import android.content.res.Resources
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.brief.BriefKind
import io.github.namanwtf.engram.core.brief.BriefLoopKind
import io.github.namanwtf.engram.core.brief.BriefPhrases
import io.github.namanwtf.engram.core.brief.DigestCounts
import io.github.namanwtf.engram.core.brief.OLD_SHOTS_CAP
import io.github.namanwtf.engram.core.matters.Reason
import io.github.namanwtf.engram.ui.home.Why
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.temporal.ChronoUnit
import java.util.Locale

/** The briefs' words from string resources (strings_briefs.xml), so a translation is all another language needs (D164). */
class ResourceBriefPhrases(private val r: Resources) : BriefPhrases {
    override fun title(kind: BriefKind) = r.getString(if (kind == BriefKind.MORNING) R.string.brief_title_morning else R.string.brief_title_night)
    override fun publicText(kind: BriefKind) = r.getString(if (kind == BriefKind.MORNING) R.string.brief_public_morning else R.string.brief_public_night)
    override fun time(at: Long, zone: ZoneId): String =
        DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(Locale.getDefault()).format(Instant.ofEpochMilli(at).atZone(zone))

    override fun day(at: Long, now: Long, zone: ZoneId): String {
        val day = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
        val d = ChronoUnit.DAYS.between(Instant.ofEpochMilli(now).atZone(zone).toLocalDate(), day)
        return when {
            d == 0L -> r.getString(R.string.why_today)
            d == -1L -> r.getString(R.string.why_yesterday)
            d == 1L -> r.getString(R.string.why_tomorrow)
            d in -6..6 -> DateTimeFormatter.ofPattern("EEEE", Locale.getDefault()).format(day)
            else -> DateTimeFormatter.ofPattern("d MMM", Locale.getDefault()).format(day)
        }
    }

    override fun event(time: String, title: String) = r.getString(R.string.brief_event, time, title)
    override fun allDayEvent(title: String) = r.getString(R.string.brief_all_day, title)
    override fun tomorrowEvent(time: String, title: String) = r.getString(R.string.brief_tomorrow_event, time, title)
    override fun tomorrowAllDay(title: String) = r.getString(R.string.brief_tomorrow_all_day, title)
    override fun privateEvent() = r.getString(R.string.brief_event_private)
    override fun reminder(time: String, title: String) = r.getString(R.string.brief_reminder, time, title)
    override fun promiseDue(what: String, who: String?) =
        if (who == null) r.getString(R.string.brief_promise_due, what) else r.getString(R.string.brief_promise_due_for, what, who)
    override fun promiseOverdue(what: String, who: String?) =
        if (who == null) r.getString(R.string.brief_promise_overdue, what) else r.getString(R.string.brief_promise_overdue_for, what, who)

    override fun loop(kind: BriefLoopKind, what: String, who: String?, count: Int): String {
        val w = who ?: r.getString(R.string.brief_someone)
        return when (kind) {
            BriefLoopKind.REPLY_OWED -> r.getString(R.string.brief_loop_reply, w, what)
            BriefLoopKind.MY_PROMISE -> r.getString(R.string.brief_loop_mine, what)
            BriefLoopKind.MISSED_CALL -> if (count > 1) r.getQuantityString(R.plurals.brief_loop_calls, count, w, count) else r.getString(R.string.brief_loop_call, w)
            BriefLoopKind.THEIR_PROMISE -> r.getString(R.string.brief_loop_theirs, who ?: r.getString(R.string.brief_someone_they), what)
            BriefLoopKind.I_ASKED -> r.getString(R.string.brief_loop_asked, w, what)
        }
    }

    override fun theirPromise(who: String?, what: String) = r.getString(R.string.brief_loop_theirs, who ?: r.getString(R.string.brief_someone_they), what)
    override fun quiet(name: String, since: String?) = if (since == null) r.getString(R.string.brief_quiet_long, name) else r.getString(R.string.brief_quiet, name, since)
    override fun backup(days: Int?) = if (days == null) r.getString(R.string.brief_backup_never) else r.getQuantityString(R.plurals.brief_backup_days, days, days)
    override fun screenshotsWaiting(n: Int) = r.getQuantityString(R.plurals.brief_screenshots_waiting, n, n)
    override fun promiseMade(what: String) = r.getString(R.string.brief_promise_made, what)
    override fun oldScreenshots(n: Int) =
        if (n >= OLD_SHOTS_CAP) r.getString(R.string.brief_old_screenshots_many, OLD_SHOTS_CAP) else r.getQuantityString(R.plurals.brief_old_screenshots, n, n)

    override fun count(key: String, n: Int): String = when (key) {
        DigestCounts.LOOPS -> r.getQuantityString(R.plurals.brief_count_loops, n, n)
        DigestCounts.PROMISES_DUE -> r.getQuantityString(R.plurals.brief_count_promises_due, n, n)
        DigestCounts.OVERDUE -> r.getQuantityString(R.plurals.brief_count_overdue, n, n)
        DigestCounts.REMINDERS -> r.getQuantityString(R.plurals.brief_count_reminders, n, n)
        DigestCounts.THEIR_PROMISES -> r.getQuantityString(R.plurals.brief_count_their_promises, n, n)
        DigestCounts.QUIET -> r.getQuantityString(R.plurals.brief_count_quiet, n, n)
        DigestCounts.SCREENSHOTS_WAITING -> r.getQuantityString(R.plurals.brief_count_screenshots, n, n)
        DigestCounts.LOOPS_OPENED -> r.getQuantityString(R.plurals.brief_count_loops_opened, n, n)
        DigestCounts.PROMISES_MADE -> r.getQuantityString(R.plurals.brief_count_promises_made, n, n)
        DigestCounts.OLD_SCREENSHOTS ->
            if (n >= OLD_SHOTS_CAP) r.getString(R.string.brief_old_screenshots_many, OLD_SHOTS_CAP) else r.getQuantityString(R.plurals.brief_count_old_screenshots, n, n)
        DigestCounts.BACKUP -> r.getString(R.string.brief_count_backup)
        else -> n.toString()
    }

    override fun firstEventAt(time: String) = r.getString(R.string.brief_first_event, time)
    override fun firstEventAllDay() = r.getString(R.string.brief_first_all_day)
    override fun tomorrowFirstAt(time: String) = r.getString(R.string.brief_tomorrow_first, time)
    override fun tomorrowFirstAllDay() = r.getString(R.string.brief_tomorrow_first_all_day)
    override fun nothingDue() = r.getString(R.string.brief_nothing_due)
    override fun nightNothing() = r.getString(R.string.brief_night_nothing)
    override fun stale() = r.getString(R.string.brief_stale)

    override fun whyCalendar() = r.getString(R.string.brief_why_calendar)
    override fun whyReminder() = r.getString(R.string.brief_why_reminder)
    override fun whyDueToday() = r.getString(R.string.brief_why_due)
    override fun whyOverdue(day: String) = r.getString(R.string.brief_why_overdue, day)
    override fun whyQuiet(perDay: Int, since: String?): String {
        val usual = r.getQuantityString(R.plurals.brief_why_quiet, perDay, perDay)
        return if (since == null) usual else r.getString(R.string.brief_why_quiet_since, usual, since)
    }
    override fun whyBackup(days: Int?) = if (days == null) r.getString(R.string.brief_why_backup_never) else r.getQuantityString(R.plurals.brief_why_backup, days, days)
    override fun whyWaiting(day: String) = r.getString(R.string.brief_why_waiting, day)
    override fun whyDay() = r.getString(R.string.brief_why_day)
    override fun whyOpenedToday() = r.getString(R.string.brief_why_opened)
    override fun whyOpenSince(day: String) = r.getString(R.string.brief_why_open_since, day)
    override fun whyOldImages() = r.getString(R.string.brief_why_old)
    override fun reason(r: Reason, now: Long, zone: ZoneId) = Why.text(this.r, r)
}
