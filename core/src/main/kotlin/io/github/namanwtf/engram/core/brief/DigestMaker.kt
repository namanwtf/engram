package io.github.namanwtf.engram.core.brief

import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.store.MemoryStore
import java.time.LocalDate
import java.time.ZoneId

/**
 * Works out the digest (D161) for the next morning brief and the next night review, each as of its own slot: composed with no calls or
 * places, no events (they are read live at fire time) and no backup line (read live too), then cut down by [DigestPolicy]. Runs under
 * the store's lock while Engram is open. Null when both briefs are off.
 */
class DigestMaker(private val store: MemoryStore, private val feeds: BriefFeeds) {
    fun make(
        settings: BriefSettings,
        phrases: BriefPhrases,
        now: Long,
        zone: ZoneId,
        lastHandled: (BriefKind) -> LocalDate?,
        reminders: Map<String, Long> = emptyMap(),
        quiet: List<QuietSource> = emptyList(),
        calendars: List<DigestCalendar> = emptyList(),
    ): BriefDigest? = synchronized(store.lock) {
        val slots = BriefSchedule.upcoming(settings, now, zone, lastHandled)
        if (slots.isEmpty()) return null
        val assembler = BriefAssembler(store, feeds)
        fun part(kind: BriefKind): DigestPart? {
            val slot = slots[kind] ?: return null
            val ctx = BriefContext(
                now = maxOf(slot.at, now), zone = zone, date = slot.date, includeLocal = false, reminders = reminders,
                quiet = if (kind == BriefKind.MORNING) quiet else emptyList(), events = emptyList(), tomorrowEvents = emptyList(),
            )
            return DigestPolicy.part(assembler.assemble(kind, ctx), settings.mode, phrases, zone, now)
        }
        BriefDigest(
            mode = settings.mode.wire, calendars = calendars, morning = part(BriefKind.MORNING), night = part(BriefKind.NIGHT),
            withheld = if (calendars.isEmpty()) emptyList() else withheld(now),
        )
    }

    /**
     * The calendar instances a notification must name by time only (D162): every instance forgotten one by one (its tombstone holds the
     * SHA-256 of its key; the newest [MAX_FORGOTTEN]) and the instances of the next [WITHHELD_DAYS] days the memory holds as sensitive,
     * whether the rules said so or the person marked it.
     */
    private fun withheld(now: Long): List<String> {
        val forgotten = store.db.query(
            "SELECT key_hash FROM source_tombstones WHERE source = ? ORDER BY created_at DESC LIMIT ?", listOf(CaptureSource.CALENDAR.wire, MAX_FORGOTTEN),
        ) { it.getString(0).take(16) }
        val sensitive = store.db.query(
            "SELECT source_key FROM items WHERE source = ? AND source_key IS NOT NULL AND sensitivity = ? AND due_at >= ? AND due_at < ?",
            listOf(CaptureSource.CALENDAR.wire, Sensitivity.SENSITIVE.wire, now - DAY, now + WITHHELD_DAYS * DAY),
        ) { CalendarWithheld.hash(it.getString(0)) }
        return (forgotten + sensitive).distinct()
    }

    private companion object {
        const val DAY = 86_400_000L
        const val WITHHELD_DAYS = 3
        const val MAX_FORGOTTEN = 2_000
    }
}

/**
 * Ties the digest to the forget cascade (D161): any forget deletes the file at once, under the store's lock, and forgetting everything
 * deletes the key too; then [recompute] is asked for (the app does it on its own thread, after the forget, from what is left).
 */
object DigestKeeper {
    /** [onForget] runs first: the app takes a brief that is on screen away, as it does for a reminder's notification. */
    fun attach(store: MemoryStore, digests: DigestStore, onForget: () -> Unit = {}, recompute: () -> Unit) {
        store.forgetter.onAnyForget = { everything ->
            runCatching { onForget() }
            if (everything) digests.destroy() else digests.delete()
            recompute()
        }
    }
}
