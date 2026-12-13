package io.github.namanwtf.engram.core.brief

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
        lastPosted: (BriefKind) -> LocalDate?,
        reminders: Map<String, Long> = emptyMap(),
        quiet: List<QuietSource> = emptyList(),
        calendars: List<DigestCalendar> = emptyList(),
    ): BriefDigest? = synchronized(store.lock) {
        val slots = BriefSchedule.upcoming(settings, now, zone, lastPosted)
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
        BriefDigest(mode = settings.mode.wire, calendars = calendars, morning = part(BriefKind.MORNING), night = part(BriefKind.NIGHT))
    }
}

/**
 * Ties the digest to the forget cascade (D161): any forget deletes the file at once, under the store's lock, and forgetting everything
 * deletes the key too; then [recompute] is asked for (the app does it on its own thread, after the forget, from what is left).
 */
object DigestKeeper {
    fun attach(store: MemoryStore, digests: DigestStore, recompute: () -> Unit) {
        store.forgetter.onAnyForget = { everything ->
            if (everything) digests.destroy() else digests.delete()
            recompute()
        }
    }
}
