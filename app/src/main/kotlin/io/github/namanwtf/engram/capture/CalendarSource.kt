package io.github.namanwtf.engram.capture

import android.Manifest
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import android.provider.CalendarContract.Attendees
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Instances
import androidx.core.content.ContextCompat
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.store.CalendarInstance
import io.github.namanwtf.engram.core.store.CalendarSync
import io.github.namanwtf.engram.core.store.CalendarSyncReport
import io.github.namanwtf.engram.engram
import java.time.LocalDate
import java.time.ZoneId

/** A calendar on the phone, as the Privacy screen lists it. */
data class PhoneCalendar(val id: String, val name: String, val account: String, val owner: String?)

/**
 * Reads the phone's calendars (never writes to them) into the memory: the instances of the next 30 days of every calendar the person
 * switched on. It runs when the memory is opened, when the person asks, and from a JobScheduler job that Android starts after the
 * calendar changed and only while the phone is charging and idle (no polling, no wake lock). Reading needs the open memory (a
 * re-import updates and removes items, which the sealed inbox cannot do), so the job does nothing while Engram is locked: the calendar
 * still holds everything, and the next opening catches up.
 */
object CalendarSource {
    private const val JOB_ID = 4202
    const val WINDOW_DAYS = 30L
    private const val MAX_PER_CALENDAR = 1_000

    fun hasAccess(context: Context) = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    /** Every calendar on the phone (needs calendar access; empty without it). */
    fun calendars(context: Context): List<PhoneCalendar> {
        if (!hasAccess(context)) return emptyList()
        val out = ArrayList<PhoneCalendar>()
        runCatching {
            context.contentResolver.query(Calendars.CONTENT_URI, arrayOf(Calendars._ID, Calendars.CALENDAR_DISPLAY_NAME, Calendars.ACCOUNT_NAME, Calendars.OWNER_ACCOUNT), null, null, null)?.use { cur ->
                while (cur.moveToNext()) out += PhoneCalendar(cur.getLong(0).toString(), cur.getString(1).orEmpty(), cur.getString(2).orEmpty(), cur.getString(3))
            }
        }
        return out.sortedWith(compareBy({ it.account.lowercase() }, { it.name.lowercase() }))
    }

    /** From the start of today to 30 days later, in the phone's time zone. */
    fun window(zone: ZoneId = ZoneId.systemDefault()): Pair<Long, Long> {
        val from = LocalDate.now(zone).atStartOfDay(zone).toInstant().toEpochMilli()
        return from to from + WINDOW_DAYS * 86_400_000L
    }

    /** The instances of one calendar between [from] and [to], without cancelled ones and ones the person declined. Throws when it cannot read. */
    fun instances(context: Context, cal: PhoneCalendar, from: Long, to: Long): List<CalendarInstance> {
        val uri = Instances.CONTENT_URI.buildUpon().also { ContentUris.appendId(it, from); ContentUris.appendId(it, to) }.build()
        val projection = arrayOf(
            Instances.EVENT_ID, Instances.BEGIN, Instances.END, Instances.TITLE, Instances.EVENT_LOCATION, Instances.DESCRIPTION, Instances.ALL_DAY,
            Instances.STATUS, Instances.SELF_ATTENDEE_STATUS,
        )
        val out = ArrayList<CalendarInstance>()
        val attendees = HashMap<Long, List<String>>()
        context.contentResolver.query(uri, projection, "${Instances.CALENDAR_ID} = ?", arrayOf(cal.id), "${Instances.BEGIN} ASC")?.use { c ->
            while (c.moveToNext() && out.size < MAX_PER_CALENDAR) {
                if (!c.isNull(7) && c.getInt(7) == CalendarContract.Events.STATUS_CANCELED) continue
                if (!c.isNull(8) && c.getInt(8) == Attendees.ATTENDEE_STATUS_DECLINED) continue
                val eventId = c.getLong(0)
                out += CalendarInstance(
                    calendarId = cal.id, eventId = eventId, begin = c.getLong(1), end = if (c.isNull(2)) c.getLong(1) else c.getLong(2),
                    allDay = !c.isNull(6) && c.getInt(6) == 1, title = c.getString(3).orEmpty(), location = c.getString(4).orEmpty(),
                    description = c.getString(5).orEmpty(), attendees = attendees.getOrPut(eventId) { attendeesOf(context, eventId, cal.owner) },
                )
            }
        } ?: error("calendar provider unavailable")
        return out
    }

    /** The other people invited: a name, or the address when there is none. The calendar's own account (the person) is left out. */
    private fun attendeesOf(context: Context, eventId: Long, owner: String?): List<String> = runCatching {
        val out = ArrayList<String>()
        Attendees.query(context.contentResolver, eventId, arrayOf(Attendees.ATTENDEE_NAME, Attendees.ATTENDEE_EMAIL))?.use { c ->
            while (c.moveToNext()) {
                val name = c.getString(0).orEmpty().trim()
                val email = c.getString(1).orEmpty().trim()
                if (owner != null && email.equals(owner, ignoreCase = true)) continue
                (name.ifEmpty { email }).takeIf { it.isNotEmpty() }?.let { out += it }
            }
        }
        out
    }.getOrDefault(emptyList())

    /**
     * Reads the calendars that are switched on and brings the memory in line. Null when it cannot run (locked, no access, the source is
     * off). Blocking: call it off the main thread.
     */
    fun syncNow(context: Context): CalendarSyncReport? {
        val vault = context.engram.vault
        if (!hasAccess(context)) return null
        val s = vault.session ?: return null
        val enabled = synchronized(s.store.lock) {
            if (vault.session !== s || !s.store.consents.isEnabled(CaptureSource.CALENDAR.wire)) return null
            s.store.consents.calendarStates().filterValues { it }.keys
        }
        if (enabled.isEmpty()) return CalendarSyncReport()
        val (from, to) = window()
        val read = HashSet<String>()
        val all = ArrayList<CalendarInstance>()
        for (cal in calendars(context).filter { it.id in enabled }) {
            // a calendar that cannot be read is left out of the removal check, so its events are not taken for deleted
            runCatching { instances(context, cal, from, to) }.onSuccess { all += it; read += cal.id }
        }
        return try {
            synchronized(s.store.lock) { if (vault.session !== s) null else CalendarSync(s.store).sync(all, read, from, to) }
        } catch (_: Exception) { null }
    }

    /**
     * Arms the job that reads the calendar again after it changed, once the phone is charging and idle. A content-trigger job fires once,
     * so the service arms it again after each run; it is not kept across a restart (the boot receiver arms it).
     */
    fun schedule(context: Context): Boolean = try {
        val js = context.getSystemService(JobScheduler::class.java)
        if (!context.engram.prefs.sourceOn(CaptureSource.CALENDAR.wire, false) || !hasAccess(context)) { js.cancel(JOB_ID); false }
        else if (js.getPendingJob(JOB_ID) != null) true
        else {
            val info = JobInfo.Builder(JOB_ID, ComponentName(context, CalendarJobService::class.java))
                .addTriggerContentUri(JobInfo.TriggerContentUri(CalendarContract.CONTENT_URI, JobInfo.TriggerContentUri.FLAG_NOTIFY_FOR_DESCENDANTS))
                .setRequiresCharging(true)
                .setRequiresDeviceIdle(true)
                .build()
            js.schedule(info) == JobScheduler.RESULT_SUCCESS
        }
    } catch (_: Exception) { false }

    fun cancel(context: Context) { runCatching { context.getSystemService(JobScheduler::class.java).cancel(JOB_ID) } }
}

class CalendarJobService : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        Thread {
            try { CalendarSource.syncNow(applicationContext) } catch (_: Throwable) { /* the next change or opening tries again */ }
            jobFinished(params, false)
            CalendarSource.schedule(applicationContext) // watch for the next change
        }.start()
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean = false
}
