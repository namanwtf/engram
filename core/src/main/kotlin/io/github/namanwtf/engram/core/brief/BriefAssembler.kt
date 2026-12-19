package io.github.namanwtf.engram.core.brief

import io.github.namanwtf.engram.core.health.HealthProblem
import io.github.namanwtf.engram.core.health.HealthReport
import io.github.namanwtf.engram.core.extract.Direction
import io.github.namanwtf.engram.core.matters.Candidates
import io.github.namanwtf.engram.core.matters.RankContext
import io.github.namanwtf.engram.core.matters.Shown
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.Commitment
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.store.MemoryStore
import io.github.namanwtf.engram.core.extract.EventAttrs
import io.github.namanwtf.engram.core.extract.SecretWords
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt

/** An event as the briefs show it: from the memory (the brief screen) or read live from the system calendar (the notification). */
/**
 * An event of the day. [key] is the calendar instance's key (`calendar:<calendar>:<event>:<begin>`, as the memory keeps it) when it was
 * read live from the calendar, so the notification can tell one the memory forgot or holds as sensitive ([CalendarWithheld]).
 */
data class BriefEvent(val title: String, val start: Long, val end: Long, val allDay: Boolean, val itemId: String? = null, val key: String? = null)

/** A chosen source that went quiet ([HealthProblem.Quiet]): its name on screen, its usual rate and its last capture. */
data class QuietSource(val key: String, val name: String, val perDay: Double, val lastAt: Long?)

/** The automatic backup's problem (D135): [days] since the last good one, null when none was made yet. */
data class BackupProblem(val days: Int?)

/**
 * What a brief is composed with, beyond the memory. [now]: the moment it is composed as of (its fire time for the digest, the real
 * time on screen). [date]: the day it is for. [events]: given (read live), or null to read the calendar's events kept in the memory.
 * [includeLocal]: calls and places may be in it (the screen only; never the digest).
 */
data class BriefContext(
    val now: Long,
    val zone: ZoneId,
    val date: LocalDate,
    val includeLocal: Boolean,
    val reminders: Map<String, Long> = emptyMap(),
    val quiet: List<QuietSource> = emptyList(),
    val backup: BackupProblem? = null,
    val events: List<BriefEvent>? = null,
    val tomorrowEvents: List<BriefEvent>? = null,
)

/**
 * Composes the morning brief and the night review from the open memory (D164), under the store's lock. Each line says why it is there,
 * leads to its source and offers its corrections. Only indexed reads by time and the open promises (D169).
 */
class BriefAssembler(private val store: MemoryStore, private val feeds: BriefFeeds) {
    fun assemble(kind: BriefKind, ctx: BriefContext): Brief = synchronized(store.lock) {
        var more = 0
        val lines = when (kind) {
            BriefKind.MORNING -> morning(ctx) { more = it }
            BriefKind.NIGHT -> night(ctx)
        }
        val shown = lines.filter { ctx.includeLocal || !it.localOnly }
        // "Not important" teaches What matters: with it off there is nothing to teach, so the line does not offer it (D301)
        Brief(kind, ctx.date, ctx.now, if (store.matters.enabled) shown else shown.map { it.copy(fixes = it.fixes - Fix.NOT_IMPORTANT) }, more)
    }

    private fun morning(ctx: BriefContext, more: (Int) -> Unit): List<BriefLine> {
        val (from, to) = window(ctx.date, ctx.zone)
        val out = ArrayList<BriefLine>()
        val rank = store.matters.context(ctx.now)
        // today's events, the first one first (all-day ones before)
        for (e in ctx.events ?: eventsBetween(from, to)) out += eventLine(LineKind.EVENT, e)
        // the person's promises: overdue (most recent date first), then due today
        val open = store.graph.commitments(openOnly = true)
        val mine = open.filter { it.direction == "mine" && it.dueAt != null && it.dueAt < to }
        val overdue = mine.filter { it.dueAt!! < from }.sortedByDescending { it.dueAt }.take(MAX_OVERDUE)
        val dueToday = mine.filter { it.dueAt!! >= from }.sortedBy { it.dueAt }
        val theirs = open.filter { it.direction == "theirs" && it.dueAt != null && it.dueAt >= from && it.dueAt < to }.sortedBy { it.dueAt }
        val listed = overdue + dueToday + theirs
        val items = itemsOf(listed.map { it.itemId } + ctx.reminders.keys)
        val names = store.namesOf(listed.map { it.entityId })
        // the person the promise is with; with none linked, the one who sent the message it came from
        fun nameOf(c: Commitment) = c.entityId?.let { names[it] }
            ?: items[c.itemId]?.takeIf { it.direction == Direction.INCOMING }?.sender?.takeIf { it.isNotBlank() }
        val listedPromises = HashSet<String>()
        for (c in overdue + dueToday) {
            val item = items[c.itemId]
            val isOverdue = c.dueAt!! < from
            val cand = Candidates.ofPromise(c, item, nameOf(c))
            if (rank.learned.isHidden(cand.itemId, cand.kind)) continue
            listedPromises += c.id
            out += BriefLine(
                if (isOverdue) LineKind.PROMISE_OVERDUE else LineKind.PROMISE_DUE, "promise:${c.id}", shownWhat(c, item),
                if (isOverdue) Why(WhyKind.OVERDUE, at = c.dueAt) else Why(WhyKind.DUE_TODAY, at = c.dueAt),
                who = nameOf(c), at = c.dueAt, ref = LineRef.Promise(c.id, c.itemId), fixes = listOf(Fix.DONE, Fix.NOT_A_LOOP, Fix.NOT_IMPORTANT),
                sensitive = item?.sensitivity == Sensitivity.SENSITIVE, candidate = cand,
            )
        }
        // reminders the person set for today
        for ((id, at) in ctx.reminders.entries.sortedBy { it.value }) {
            if (at < from || at >= to) continue
            val item = items[id] ?: continue
            out += BriefLine(
                LineKind.REMINDER, "reminder:$id", titleOf(item), Why(WhyKind.REMINDER_SET, at = at), at = at, ref = LineRef.Item(id),
                fixes = listOf(Fix.DONE), localOnly = isLocal(item), sensitive = item.sensitivity == Sensitivity.SENSITIVE,
            )
        }
        // someone's promises to the person, due today
        for (c in theirs) {
            val item = items[c.itemId]
            listedPromises += c.id
            out += BriefLine(
                LineKind.THEIR_PROMISE, "theirs:${c.id}", shownWhat(c, item), Why(WhyKind.DUE_TODAY, at = c.dueAt), who = nameOf(c), at = c.dueAt,
                ref = LineRef.Promise(c.id, c.itemId), fixes = listOf(Fix.DONE, Fix.NOT_A_LOOP, Fix.NOT_IMPORTANT),
                sensitive = item?.sensitivity == Sensitivity.SENSITIVE, candidate = Candidates.ofPromise(c, item, nameOf(c)).copy(kind = Shown.FOLLOW_UP),
            )
        }
        // the open loops, in the order of what matters (D170), without the promises already listed
        val loops = rankedLoops(ctx, rank).filter { it.first.commitmentId == null || it.first.commitmentId !in listedPromises }
        out += loops.take(MAX_LOOPS).map { it.second }
        more(loops.size - loops.size.coerceAtMost(MAX_LOOPS))
        // sources that went quiet, a backup problem, screenshots waiting five days
        for (q in ctx.quiet) {
            out += BriefLine(
                LineKind.QUIET, "quiet:${q.key}", q.name, Why(WhyKind.QUIET, at = q.lastAt, count = q.perDay.roundToInt().coerceAtLeast(1)),
                at = q.lastAt, ref = LineRef.Page(Pages.SETUP),
            )
        }
        ctx.backup?.let { b -> out += BriefLine(LineKind.BACKUP, "backup", "", Why(WhyKind.BACKUP, count = b.days), count = b.days ?: -1, ref = LineRef.Page(Pages.BACKUP)) }
        val backlog = feeds.backlog.backlog(ctx.now)
        if (backlog.late) {
            out += BriefLine(
                LineKind.SCREENSHOTS_WAITING, "screenshots", "", Why(WhyKind.WAITING, at = backlog.oldestSince), count = backlog.waiting,
                ref = LineRef.Page(Pages.SCREENSHOTS),
            )
        }
        return out
    }

    private fun night(ctx: BriefContext): List<BriefLine> {
        val (from, to) = window(ctx.date, ctx.zone)
        val out = ArrayList<BriefLine>()
        val rank = store.matters.context(ctx.now)
        feeds.day.header(ctx.date, ctx.zone)?.let { h ->
            out += BriefLine(LineKind.DAY, "day", h.full, Why(WhyKind.DAY), ref = LineRef.Page(Pages.day(ctx.date)), shareable = h.shareable)
        }
        // promises the person made today (kept today): each listed once, as a promise made
        val made = store.db.query(
            "SELECT c.id FROM commitments c JOIN items i ON i.id = c.item_id WHERE c.direction = 'mine' AND c.state = 'open' AND c.user_state != 'rejected' " +
                "AND i.created_at >= ? AND i.created_at < ?",
            listOf(from, to),
        ) { it.getString(0) }.toSet()
        // loops that began today, to confirm or correct, but for those promises
        val opened = rankedLoops(ctx, rank).filter { (l, _) -> l.since in from until to && (l.commitmentId == null || l.commitmentId !in made) }
        out += opened.map { (_, line) -> line.copy(kind = LineKind.LOOP_OPENED, why = Why(WhyKind.OPENED_TODAY)) }
        val promises = store.graph.commitments(openOnly = true).filter { it.id in made }
        val items = itemsOf(promises.map { it.itemId })
        val madeNames = store.namesOf(promises.map { it.entityId })
        for (c in promises) {
            val item = items[c.itemId]
            val who = c.entityId?.let { madeNames[it] }
            out += BriefLine(
                LineKind.PROMISE_MADE, "made:${c.id}", shownWhat(c, item), Why(WhyKind.OPENED_TODAY), who = who, at = item?.createdAt,
                ref = LineRef.Promise(c.id, c.itemId), fixes = listOf(Fix.DONE, Fix.NOT_A_LOOP, Fix.NOT_IMPORTANT),
                sensitive = item?.sensitivity == Sensitivity.SENSITIVE, candidate = Candidates.ofPromise(c, item, who),
            )
        }
        val old = feeds.oldShots.count(ctx.now)
        if (old > 0) out += BriefLine(LineKind.OLD_SCREENSHOTS, "old_screenshots", "", Why(WhyKind.OLD_IMAGES), count = old, ref = LineRef.Page(Pages.OLD_SCREENSHOTS))
        // tomorrow's first event
        val (tFrom, tTo) = window(ctx.date.plusDays(1), ctx.zone)
        (ctx.tomorrowEvents ?: eventsBetween(tFrom, tTo)).firstOrNull()?.let { out += eventLine(LineKind.TOMORROW_EVENT, it) }
        return out
    }

    /**
     * The loops in the feed's order (part 7 ranks them by "What matters", D170 and D185), with its reasons; "Not important" ones are left
     * out (D173).
     */
    private fun rankedLoops(ctx: BriefContext, rank: RankContext): List<Pair<BriefLoop, BriefLine>> =
        feeds.loops.loops(ctx.now, ctx.includeLocal)
            .filter { ctx.includeLocal || !it.localOnly }
            .filter { l -> l.candidate?.let { rank.learned.isHidden(it.itemId, it.kind) } != true }
            .map { l ->
                l to BriefLine(
                    LineKind.LOOP, "loop:${l.id}", l.what, Why(WhyKind.RANKED, at = l.since, reasons = l.why), who = l.who, at = l.dueAt ?: l.since,
                    count = l.count, loopKind = l.kind, ref = l.ref, fixes = l.fixes, localOnly = l.localOnly, sensitive = l.sensitive,
                    candidate = l.candidate,
                )
            }

    private fun eventLine(kind: LineKind, e: BriefEvent) = BriefLine(
        kind, "event:${e.itemId ?: e.start.toString() + e.title.hashCode()}", e.title, Why(WhyKind.CALENDAR), at = e.start, end = e.end,
        allDay = e.allDay, ref = e.itemId?.let { LineRef.Item(it) },
    )

    /** The calendar's events kept in the memory that start in [from, to): all-day ones first, then by start. */
    private fun eventsBetween(from: Long, to: Long): List<BriefEvent> =
        store.db.query(
            "SELECT i.id, i.title, i.due_at, e.attrs FROM items i LEFT JOIN extractions e ON e.item_id = i.id AND e.extractor = ? AND e.kind = 'booking' " +
                "WHERE i.source = ? AND i.kind = ? AND i.state != 'archived' AND i.due_at >= ? AND i.due_at < ?",
            listOf(MemoryStore.SOURCE_CALENDAR, CaptureSource.CALENDAR.wire, ItemKind.EVENT.wire, from, to),
        ) { r ->
            val attrs = r.getStringOrNull(3)?.let { a -> runCatching { Json.parseToJsonElement(a).jsonObject }.getOrNull() }
            fun attr(k: String) = attrs?.get(k)?.jsonPrimitive?.contentOrNull
            val start = r.getLong(2)
            BriefEvent(r.getString(1), start, attr(EventAttrs.END)?.toLongOrNull() ?: start, attr(EventAttrs.ALL_DAY) == "true", r.getString(0))
        }.distinctBy { it.itemId }.sortedWith(compareBy<BriefEvent>({ !it.allDay }, { it.start }))

    /** A promise's words in the brief: stored without a code since D411, and one stored before is shown without it too. */
    private fun shownWhat(c: Commitment, item: Item?): String = SecretWords.shown(c.what, item?.sensitivity == Sensitivity.SENSITIVE)

    private fun itemsOf(ids: Collection<String>): Map<String, Item> = store.itemsByIdsLight(ids.distinct()).associateBy { it.id }

    private fun titleOf(i: Item) = i.title.ifEmpty { i.autoTitle }.ifEmpty { SecretWords.titleFrom(i.text.take(80), i.text) }

    private fun isLocal(i: Item) = i.kind == ItemKind.CALL || i.kind == ItemKind.STAY

    companion object {
        /** Overdue promises shown at most (the most recent first): older ones are on the person's pages. */
        const val MAX_OVERDUE = 20
        /** The open loops the morning lists, best first; the rest are counted ([Brief.moreLoops]) and left to the Open loops screen. */
        const val MAX_LOOPS = 10

        fun window(date: LocalDate, zone: ZoneId): Pair<Long, Long> =
            date.atStartOfDay(zone).toInstant().toEpochMilli() to date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()

        /** The quiet sources of a health report, named by [label] (an app's name on the phone, or the source's). */
        fun quietOf(report: HealthReport?, label: (source: String, app: String?) -> String): List<QuietSource> =
            report?.problems.orEmpty().filterIsInstance<HealthProblem.Quiet>().map {
                QuietSource(it.key, label(it.source, it.app), it.rhythm.perDay, it.rhythm.lastAt)
            }
    }
}

