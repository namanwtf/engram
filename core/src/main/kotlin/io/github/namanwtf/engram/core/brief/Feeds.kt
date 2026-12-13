package io.github.namanwtf.engram.core.brief

import io.github.namanwtf.engram.core.day.DayAssembler
import io.github.namanwtf.engram.core.day.DayPhrases
import io.github.namanwtf.engram.core.day.DaySummary
import io.github.namanwtf.engram.core.matters.Candidate
import io.github.namanwtf.engram.core.matters.Candidates
import io.github.namanwtf.engram.core.model.CardKind
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.store.MemoryStore
import java.time.LocalDate
import java.time.ZoneId

/**
 * One open loop as the briefs read it (D165). [ref] is what its corrections act on; [fixes] the corrections its source supports.
 * [localOnly]: built from calls (a missed call); never in a notification.
 */
data class BriefLoop(
    val id: String,
    val kind: BriefLoopKind,
    val who: String?,
    val itemId: String,
    val what: String,
    val since: Long,
    val dueAt: Long? = null,
    val count: Int = 1,
    val localOnly: Boolean = false,
    val sensitive: Boolean = false,
    /** The promise behind it, when it is one (so the brief does not list it twice). */
    val commitmentId: String? = null,
    val ref: LineRef,
    val fixes: List<Fix>,
    val candidate: Candidate,
)

/**
 * The open loops (part 7's `OpenLoops.list`, D180 to D186). Called under the store's lock. [includeLocal] false leaves missed calls out:
 * the digest always passes false; only the brief screen may pass true.
 */
fun interface LoopFeed {
    fun loops(now: Long, includeLocal: Boolean): List<BriefLoop>
}

/** The day's sentence (part 4's `DayAssembler` header): [full] for the screen, [shareable] without calls and places (null: nothing). */
data class DayHeadline(val full: String, val shareable: String?)

fun interface DayHeaderFeed {
    fun header(date: LocalDate, zone: ZoneId): DayHeadline?

    companion object { val NONE = DayHeaderFeed { _, _ -> null } }
}

/** Screenshots waiting for their text (part 8's `ScreenshotBacklog.backlog`): [overdue] have waited five days, the oldest since [oldestSince]. */
data class ShotBacklog(val waiting: Int, val overdue: Int, val oldestSince: Long?)

fun interface BacklogFeed {
    fun backlog(now: Long): ShotBacklog

    companion object { val NONE = BacklogFeed { ShotBacklog(0, 0, null) } }
}

/** Old screenshots whose images can go (part 8's `ExpiryCandidates(store, Shots.importance(context)).count(now)`). */
fun interface OldShotsFeed {
    fun count(now: Long): Int

    companion object { val NONE = OldShotsFeed { 0 } }
}

/** What the briefs read that other parts of the program provide. */
class BriefFeeds(
    val loops: LoopFeed,
    val day: DayHeaderFeed = DayHeaderFeed.NONE,
    val backlog: BacklogFeed = BacklogFeed.NONE,
    val oldShots: OldShotsFeed = OldShotsFeed.NONE,
)

/**
 * Loops from what main has before part 7's open loops (D165): the card engine's reply-owed and follow-up cards (a promise either way
 * that is due within three days, overdue, or undated for two days). Corrections act on the card: Done, Not a loop (the card's
 * "Dismiss"), Snooze (the card's "Tomorrow"), and Not important (the feedback of D173). No missed calls: main has no such loop.
 */
class CardLoops(private val store: MemoryStore) : LoopFeed {
    override fun loops(now: Long, includeLocal: Boolean): List<BriefLoop> = synchronized(store.lock) {
        val cards = store.cards.list(kinds = setOf(CardKind.REPLY_OWED, CardKind.FOLLOW_UP), limit = MAX)
        if (cards.isEmpty()) return emptyList()
        val items = store.itemsByIds(cards.map { it.sourceRef }.distinct()).associateBy { it.id }
        val open = store.graph.commitments(openOnly = true).associateBy { it.id }
        val names = store.namesOf(cards.mapNotNull { open[it.id.removePrefix("follow_up:")]?.entityId })
        val out = ArrayList<BriefLoop>()
        for (card in cards) {
            val item = items[card.sourceRef] ?: continue
            val fixes = listOf(Fix.DONE, Fix.NOT_A_LOOP, Fix.NOT_IMPORTANT, Fix.SNOOZE)
            val ref = LineRef.Card(card.id, item.id)
            when (card.kind) {
                CardKind.REPLY_OWED -> {
                    val question = store.db.query(
                        "SELECT value FROM extractions WHERE item_id = ? AND kind = 'question' AND user_state != 'rejected' ORDER BY span_start LIMIT 1",
                        listOf(item.id),
                    ) { it.getString(0) }.firstOrNull() ?: item.title.ifEmpty { item.autoTitle }
                    out += BriefLoop(
                        card.id, BriefLoopKind.REPLY_OWED, item.sender, item.id, question, item.createdAt,
                        sensitive = item.sensitivity == Sensitivity.SENSITIVE, ref = ref, fixes = fixes,
                        candidate = Candidates.ofCard(card, item, null, null),
                    )
                }
                CardKind.FOLLOW_UP -> {
                    val c = open[card.id.removePrefix("follow_up:")] ?: continue
                    val who = c.entityId?.let { names[it] }
                    val mine = c.direction == "mine"
                    out += BriefLoop(
                        card.id, if (mine) BriefLoopKind.MY_PROMISE else BriefLoopKind.THEIR_PROMISE, who, item.id, c.what, item.createdAt, c.dueAt,
                        sensitive = item.sensitivity == Sensitivity.SENSITIVE, commitmentId = c.id, ref = ref, fixes = fixes,
                        candidate = Candidates.ofCard(card, item, c, who),
                    )
                }
                else -> Unit
            }
        }
        out
    }

    private companion object { const val MAX = 200 }
}

/**
 * The night review's day sentence from the Day page (part 4, D150): [DayHeadline.full] is the header as the Day page says it;
 * [DayHeadline.shareable] keeps only what comes from neither calls nor places (the promises, or the things kept), for the notification
 * (D162). The people met are left out of it too: the Day page counts the people on answered calls among them.
 */
class DayHeadlines(private val store: MemoryStore, private val phrases: DayPhrases = DayPhrases.English) : DayHeaderFeed {
    override fun header(date: LocalDate, zone: ZoneId): DayHeadline? = synchronized(store.lock) {
        val s = DayAssembler(store).day(date, zone).summary
        if (s.isEmpty) return null
        DayHeadline(s.sentence(phrases), shareable(s)?.sentence(phrases))
    }

    companion object {
        /** The summary without calls, places and the people met; null when nothing is left. */
        fun shareable(s: DaySummary): DaySummary? =
            s.copy(places = emptyList(), otherPlaces = 0, met = emptyList(), metMore = 0, calls = 0, missedCalls = 0).takeIf { !it.isEmpty }
    }
}

/** People's names by id, read in one query (not [io.github.namanwtf.engram.core.store.Graph.entity], which also counts every link). */
internal fun MemoryStore.namesOf(ids: Collection<String?>): Map<String, String> {
    val wanted = ids.filterNotNull().distinct()
    if (wanted.isEmpty()) return emptyMap()
    val out = HashMap<String, String>()
    for (chunk in wanted.chunked(400)) db.query(
        "SELECT id, name FROM entities WHERE id IN (${chunk.joinToString(",") { "?" }}) AND user_state != 'rejected'", chunk,
    ) { it.getString(0) to it.getString(1) }.forEach { out[it.first] = it.second }
    return out
}
