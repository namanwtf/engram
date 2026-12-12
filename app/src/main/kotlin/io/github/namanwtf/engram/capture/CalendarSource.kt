package io.github.namanwtf.engram.capture

import android.Manifest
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
import io.github.namanwtf.engram.core.store.CalendarMapping
import io.github.namanwtf.engram.core.store.CalendarSync
import io.github.namanwtf.engram.core.store.CalendarSyncReport
import io.github.namanwtf.engram.engram
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicBoolean

/** A calendar on the phone, as the Privacy screen lists it. */
data class PhoneCalendar(val id: String, val name: String, val account: String, val owner: String?, val accountType: String = "") {
    /** What a consent for it is given for: the id alone can be reused by another calendar. */
    val identity: String get() = CalendarMapping.identity(account, accountType, name)
}

/**
 * Reads the phone's calendars (never writes to them) into the memory: the instances of the next 30 days of every calendar the person
 * switched on. It runs when the memory is opened, when a calendar or the source is switched on, and when the person asks ("Read now").
 * There is no background job: reading needs the open memory (a re-import updates and removes items, which the sealed inbox cannot do),
 * and a job that Android starts while the phone is idle would almost always find Engram locked. The calendar still holds everything;
 * the next opening catches up.
 */
object CalendarSource {
    const val WINDOW_DAYS = 30L
    private const val MAX_PER_CALENDAR = 1_000

    /** One sync at a time. A request that arrives while one runs is not dropped: the running one reads once more when it ends. */
    private val running = AtomicBoolean(false)
    private val again = AtomicBoolean(false)

    /** What was read from one calendar; [readUntil] is set when the reading stopped early, at the begin of the first instance left out. */
    class Read(val instances: List<CalendarInstance>, val readUntil: Long?)

    fun hasAccess(context: Context) = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    /** Every calendar on the phone (needs calendar access; empty without it). */
    fun calendars(context: Context): List<PhoneCalendar> {
        if (!hasAccess(context)) return emptyList()
        val out = ArrayList<PhoneCalendar>()
        runCatching {
            context.contentResolver.query(Calendars.CONTENT_URI, arrayOf(Calendars._ID, Calendars.CALENDAR_DISPLAY_NAME, Calendars.ACCOUNT_NAME, Calendars.OWNER_ACCOUNT, Calendars.ACCOUNT_TYPE), null, null, null)?.use { cur ->
                while (cur.moveToNext()) out += PhoneCalendar(cur.getLong(0).toString(), cur.getString(1).orEmpty(), cur.getString(2).orEmpty(), cur.getString(3), cur.getString(4).orEmpty())
            }
        }
        return out.sortedWith(compareBy({ it.account.lowercase() }, { it.name.lowercase() }))
    }

    /** From the start of today to 30 days later, in the phone's time zone. */
    fun window(zone: ZoneId = ZoneId.systemDefault()): Pair<Long, Long> {
        val from = LocalDate.now(zone).atStartOfDay(zone).toInstant().toEpochMilli()
        return from to from + WINDOW_DAYS * 86_400_000L
    }

    /**
     * The instances of one calendar between [from] and [to], without cancelled ones and ones the person declined, at most
     * [MAX_PER_CALENDAR] (the rest is left for later, see [Read.readUntil]). Throws when it cannot read.
     */
    fun instances(context: Context, cal: PhoneCalendar, from: Long, to: Long): Read {
        val uri = Instances.CONTENT_URI.buildUpon().also { ContentUris.appendId(it, from); ContentUris.appendId(it, to) }.build()
        val projection = arrayOf(
            Instances.EVENT_ID, Instances.BEGIN, Instances.END, Instances.TITLE, Instances.EVENT_LOCATION, Instances.DESCRIPTION, Instances.ALL_DAY,
            Instances.STATUS, Instances.SELF_ATTENDEE_STATUS,
        )
        val out = ArrayList<CalendarInstance>()
        var readUntil: Long? = null
        val attendees = HashMap<Long, List<String>>()
        context.contentResolver.query(uri, projection, "${Instances.CALENDAR_ID} = ?", arrayOf(cal.id), "${Instances.BEGIN} ASC")?.use { c ->
            while (c.moveToNext()) {
                if (out.size >= MAX_PER_CALENDAR) { readUntil = c.getLong(1); break }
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
        return Read(out, readUntil)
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
     * off, another sync is running: that one reads once more when it ends). Blocking: call it off the main thread. The calendar
     * provider is read outside the store's lock.
     */
    fun syncNow(context: Context): CalendarSyncReport? {
        if (!hasAccess(context)) return null
        if (!running.compareAndSet(false, true)) { again.set(true); return null }
        try {
            var report: CalendarSyncReport?
            do {
                again.set(false)
                report = syncOnce(context)
            } while (again.get())
            return report
        } finally {
            running.set(false)
        }
    }

    private fun syncOnce(context: Context): CalendarSyncReport? {
        val vault = context.engram.vault
        val s = vault.session ?: return null
        val enabled = synchronized(s.store.lock) {
            if (vault.session !== s || !s.store.consents.isEnabled(CaptureSource.CALENDAR.wire)) return null
            s.store.consents.calendarStates().filterValues { it }.keys
        }
        if (enabled.isEmpty()) return CalendarSyncReport()
        val (from, to) = window()
        val read = HashSet<String>()
        val until = HashMap<String, Long>()
        val all = ArrayList<CalendarInstance>()
        val phone = calendars(context).filter { it.id in enabled }
        for (cal in phone) {
            // a calendar that cannot be read is left out of the removal check, so its events are not taken for deleted
            runCatching { instances(context, cal, from, to) }.onSuccess { r ->
                all += r.instances; read += cal.id
                r.readUntil?.let { until[cal.id] = it }
            }
        }
        // the store reads only calendars that are still the ones their consent was given for
        val identities = phone.associate { it.id to it.identity }
        return try {
            synchronized(s.store.lock) { if (vault.session !== s) null else CalendarSync(s.store).sync(all, read, from, to, until, identities) }
        } catch (_: Exception) { null }
    }
}
