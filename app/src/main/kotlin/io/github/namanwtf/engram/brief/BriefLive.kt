package io.github.namanwtf.engram.brief

import android.content.ContentUris
import android.content.Context
import android.provider.CalendarContract
import android.provider.CalendarContract.Instances
import io.github.namanwtf.engram.AppPrefs
import io.github.namanwtf.engram.backup.BackupPrefs
import io.github.namanwtf.engram.capture.CalendarSource
import io.github.namanwtf.engram.core.backup.BackupHealth
import io.github.namanwtf.engram.core.brief.BackupProblem
import io.github.namanwtf.engram.core.brief.BriefEvent
import io.github.namanwtf.engram.core.brief.DigestCalendar
import io.github.namanwtf.engram.core.brief.LiveFacts
import io.github.namanwtf.engram.core.model.CaptureSource
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * What the alarm reads besides the digest (D163): the day's events straight from Android's calendar, only from the calendars the digest
 * names, only while the calendar source is on and its access is granted, and only from a calendar that is still the one it was switched
 * on for; and whether the automatic backup is late, from its plain preferences. Never the memory.
 */
class BriefLive(private val context: Context) : LiveFacts {
    override fun events(date: LocalDate, zone: ZoneId, calendars: List<DigestCalendar>): List<BriefEvent> {
        if (calendars.isEmpty() || !AppPrefs(context).sourceOn(CaptureSource.CALENDAR.wire, false) || !CalendarSource.hasAccess(context)) return emptyList()
        val wanted = calendars.associate { it.id to it.identity }
        val ids = CalendarSource.calendars(context).filter { wanted[it.id] == it.identity }.map { it.id }.toSet()
        if (ids.isEmpty()) return emptyList()
        val start = date.atStartOfDay(zone).toInstant().toEpochMilli()
        val end = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        // an all-day event is stored at midnight UTC of its dates: read a day around, then keep what is on [date]
        val uri = Instances.CONTENT_URI.buildUpon().also { ContentUris.appendId(it, start - DAY); ContentUris.appendId(it, end + DAY) }.build()
        // never the location (D162): a title is all of an event a notification may name, and not even that for one the memory forgot or
        // holds as sensitive (the event's id makes the key the digest's list is made of)
        val projection = arrayOf(Instances.CALENDAR_ID, Instances.BEGIN, Instances.END, Instances.TITLE, Instances.ALL_DAY, Instances.STATUS, Instances.SELF_ATTENDEE_STATUS, Instances.EVENT_ID)
        val out = ArrayList<BriefEvent>()
        runCatching {
            context.contentResolver.query(uri, projection, null, null, "${Instances.BEGIN} ASC")?.use { c ->
                while (c.moveToNext() && out.size < MAX) {
                    if (c.getLong(0).toString() !in ids) continue
                    if (!c.isNull(5) && c.getInt(5) == CalendarContract.Events.STATUS_CANCELED) continue
                    if (!c.isNull(6) && c.getInt(6) == CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED) continue
                    val begin = c.getLong(1)
                    val finish = if (c.isNull(2)) begin else c.getLong(2)
                    val allDay = !c.isNull(4) && c.getInt(4) == 1
                    val on = if (allDay) {
                        val first = Instant.ofEpochMilli(begin).atZone(ZoneOffset.UTC).toLocalDate()
                        val after = Instant.ofEpochMilli(maxOf(finish, begin + 1)).atZone(ZoneOffset.UTC).toLocalDate()
                        !date.isBefore(first) && date.isBefore(maxOf(after, first.plusDays(1)))
                    } else begin in start until end
                    if (on) out += BriefEvent(c.getString(3).orEmpty(), begin, finish, allDay, null, key = "calendar:${c.getLong(0)}:${c.getLong(7)}:$begin")
                }
            }
        }
        return out.sortedWith(compareBy({ !it.allDay }, { it.start }))
    }

    override fun backup(now: Long): BackupProblem? = runCatching {
        val p = BackupPrefs(context)
        val status = BackupHealth.status(p.folder != null, true, p.lastGoodAt, now)
        if (status == BackupHealth.Status.LATE) BackupProblem(BackupHealth.lastBackupAgeDays(p.lastGoodAt, now)) else null
    }.getOrNull()

    private companion object {
        const val DAY = 86_400_000L
        const val MAX = 50
    }
}
