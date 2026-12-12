package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.extract.Direction
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.EventDetails
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewCapture
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * One calendar instance as the phone's calendar describes it (no Android types, so the mapping is tested on the JVM). [begin] and [end]
 * are what the calendar stores: for an all-day event that is midnight UTC of its first and its day after the last.
 */
data class CalendarInstance(
    val calendarId: String,
    val eventId: Long,
    val begin: Long,
    val end: Long,
    val allDay: Boolean,
    val title: String,
    val location: String = "",
    val description: String = "",
    /** The other people invited: a name, or an address when the calendar has no name. */
    val attendees: List<String> = emptyList(),
)

/**
 * The source key of a kept notification: `notification:<package>:<Android's key>:<hash of title and text>`. The same notification with
 * the same content gives the same key in any process (SHA-256, not a JVM hash), so a repeat after a restart is the same item and one
 * the person forgot is not kept again (see [Forgetter.forgetItems]).
 */
object NotificationKey {
    fun of(pkg: String, key: String, title: String, body: String): String {
        val d = MessageDigest.getInstance("SHA-256").digest((title + "\u0000" + body).toByteArray(Charsets.UTF_8))
        return "notification:$pkg:$key:" + d.take(8).joinToString("") { "%02x".format(it) }
    }
}

/** How a calendar instance becomes a capture. Pure: the same instance always gives the same capture (apart from [now]). */
object CalendarMapping {
    const val MAX_DESCRIPTION = 4_000
    const val MAX_ATTENDEES = 50

    /** Stable across re-imports: the event and the start of this instance (a moved instance is a different one). */
    fun key(i: CalendarInstance): String = "calendar:${i.calendarId}:${i.eventId}:${i.begin}"

    /** What a calendar is, beyond its id on the phone (which can be reused): its account, the account's type and its name. */
    fun identity(account: String, accountType: String, name: String): String = listOf(account, accountType, name).joinToString("\u001f")

    /** The instance's begin, as the calendar stores it, from a [key]. */
    fun beginOf(key: String): Long? = key.substringAfterLast(':').toLongOrNull()

    /** An all-day event is stored at midnight UTC; on this phone it starts at local midnight of that date. */
    fun localTime(epochMs: Long, allDay: Boolean, zone: ZoneId): Long =
        if (!allDay) epochMs else Instant.ofEpochMilli(epochMs).atZone(ZoneOffset.UTC).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()

    fun toCapture(i: CalendarInstance, now: Long, zone: ZoneId): NewCapture {
        val start = localTime(i.begin, i.allDay, zone)
        val end = localTime(i.end, i.allDay, zone).coerceAtLeast(start)
        val people = i.attendees.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(MAX_ATTENDEES)
        val text = listOf(i.location.trim(), people.joinToString(", "), i.description.trim().take(MAX_DESCRIPTION)).filter { it.isNotEmpty() }.joinToString("\n")
        return NewCapture(
            source = CaptureSource.CALENDAR, kind = ItemKind.EVENT, text = text, title = i.title.trim(), createdAt = now,
            direction = Direction.SELF, dueAt = start, actor = "calendar", sourceKey = key(i),
            event = EventDetails(i.calendarId, i.eventId, start, end, i.allDay, i.location.trim(), people),
        )
    }
}

data class CalendarSyncReport(
    val added: Int = 0, val updated: Int = 0, val unchanged: Int = 0, val removed: Int = 0, val refused: Int = 0,
    /** Instances the person forgot one by one: not brought back. */
    val forgotten: Int = 0,
    /** Calendars switched on whose id now belongs to another calendar (or whose consent says nothing about which): not read. */
    val needsChoosing: Set<String> = emptySet(),
)

/**
 * Brings the memory in line with what the calendar says for a window of time. Each instance goes through [MemoryStore.capture] (so the
 * consent of its calendar, sensitivity, the audit log and forget apply); a re-import updates the same item. Instances that were kept
 * from a calendar that is still switched on, start inside the window, and are no longer in the calendar are forgotten, so a cancelled
 * meeting leaves Today. Nothing is ever written to the calendar.
 */
class CalendarSync(private val store: MemoryStore) {
    /**
     * [instances] are everything read from [calendarsRead] between [from] and [to]. A calendar that could not be read must not be in
     * [calendarsRead], or its events would be taken for removed. A calendar whose reading stopped early (too many instances) says up to
     * which begin it was read in [readUntil]: only instances before that are checked for removal.
     *
     * Removals are not compacted now (that would rewrite the whole file under the store's lock at every opening): compaction is noted as
     * due. The audit log names the calendar as the one that removed them.
     *
     * [identities] is what the phone says each calendar is now ([CalendarMapping.identity]); a calendar whose consent was given for
     * another one (its id was reused) is neither read nor emptied, and is reported in [CalendarSyncReport.needsChoosing]. Null skips
     * the check (tests of other behaviour).
     */
    fun sync(
        instances: List<CalendarInstance>, calendarsRead: Set<String>, from: Long, to: Long, readUntil: Map<String, Long> = emptyMap(),
        identities: Map<String, String>? = null,
    ): CalendarSyncReport = synchronized(store.lock) {
        var added = 0; var updated = 0; var unchanged = 0; var refused = 0; var forgotten = 0
        val mismatched = if (identities == null) emptySet() else calendarsRead.filterTo(HashSet()) { cal ->
            val now = identities[cal]
            now == null || !store.consents.calendarMatches(cal, now)
        }
        val read = calendarsRead - mismatched
        val seen = HashSet<String>()
        for (i in instances) {
            if (i.calendarId !in read) continue
            seen += CalendarMapping.key(i)
            when (val r = store.capture(CalendarMapping.toCapture(i, store.now(), store.zone), collectOrphans = false)) {
                is CaptureResult.Stored -> when (r.change) {
                    CaptureResult.Change.NEW -> added++
                    CaptureResult.Change.UPDATED -> updated++
                    CaptureResult.Change.UNCHANGED -> unchanged++
                }
                is CaptureResult.Refused -> if (r.reason == MemoryStore.FORGOTTEN) forgotten++ else refused++
            }
        }
        // people who were attendees of an updated event and are named nowhere else: once for the whole sync
        if (updated > 0) store.db.transaction { store.graph.collectOrphans() }
        val gone = ArrayList<String>()
        if (store.consents.isEnabled(CaptureSource.CALENDAR.wire)) {
            for (cal in read) {
                if (!store.consents.isEnabled("calendar:$cal")) continue
                val until = readUntil[cal]
                store.db.query(
                    "SELECT id, source_key FROM items WHERE source = ? AND source_key LIKE ? ESCAPE '!' AND due_at >= ? AND due_at < ?",
                    listOf(CaptureSource.CALENDAR.wire, "calendar:" + escapeLike(cal) + ":%", from, to),
                ) { it.getString(0) to it.getString(1) }.forEach { (id, key) ->
                    if (key in seen) return@forEach
                    // beyond where the reading stopped nothing is known: keep it
                    if (until != null && (CalendarMapping.beginOf(key) ?: Long.MAX_VALUE) >= until) return@forEach
                    gone += id
                }
            }
        }
        if (gone.isNotEmpty()) store.forgetter.forgetItems(gone, "calendar_removed", actor = "calendar", tombstone = false, compactNow = false)
        CalendarSyncReport(added, updated, unchanged, gone.size, refused, forgotten, mismatched)
    }

    private fun escapeLike(s: String) = s.replace("!", "!!").replace("%", "!%").replace("_", "!_")
}
