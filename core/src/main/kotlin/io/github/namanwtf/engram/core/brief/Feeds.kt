package io.github.namanwtf.engram.core.brief

import io.github.namanwtf.engram.core.day.DayAssembler
import io.github.namanwtf.engram.core.day.DayPhrases
import io.github.namanwtf.engram.core.day.DaySummary
import io.github.namanwtf.engram.core.matters.Candidate
import io.github.namanwtf.engram.core.matters.Reason
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.people.LoopFilter
import io.github.namanwtf.engram.core.people.LoopKind
import io.github.namanwtf.engram.core.people.MattersRanker
import io.github.namanwtf.engram.core.people.OpenLoop
import io.github.namanwtf.engram.core.shots.Backlog
import io.github.namanwtf.engram.core.shots.ExpiryCandidates
import io.github.namanwtf.engram.core.shots.ImageImportance
import io.github.namanwtf.engram.core.shots.ScreenshotBacklog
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
    /** What "Not important" teaches (D173); null for a loop built from calls, which is never given to "What matters". */
    val candidate: Candidate?,
    /** Why "What matters" puts it where it is (part 7 passes the Ranker's reasons on); empty for a local-only loop. */
    val why: List<Reason> = emptyList(),
)

/**
 * The open loops (part 7's `OpenLoops.list`, D180 to D186), best first. Called under the store's lock. [includeLocal] false leaves missed calls out:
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

/** Screenshots waiting for their text (part 8's `ScreenshotBacklog.backlog`, D191): a line only when one waited five days. */
fun interface BacklogFeed {
    fun backlog(now: Long): Backlog

    companion object { val NONE = BacklogFeed { Backlog.NONE } }
}

/**
 * Old screenshots whose images can go (part 8's `ExpiryCandidates.count`, D190), counted no further than [OLD_SHOTS_CAP]: a result equal
 * to the cap means "that many or more".
 */
fun interface OldShotsFeed {
    fun count(now: Long): Int

    companion object { val NONE = OldShotsFeed { 0 } }
}

/** How far the night review counts old screenshots: "100+ old screenshots can go". */
const val OLD_SHOTS_CAP = 100

/** Part 8's backlog of screenshots waiting for their text. */
class ShotsBacklog(private val store: MemoryStore) : BacklogFeed {
    override fun backlog(now: Long): Backlog = ScreenshotBacklog(store).backlog(now)
}

/**
 * Part 8's old screenshots, asked with the same [importance] as its review screen (the app passes `Shots.importance(context)`), so the
 * number said is the number of tiles shown.
 */
class OldShots(private val store: MemoryStore, private val importance: ImageImportance = ImageImportance.DEFAULT) : OldShotsFeed {
    override fun count(now: Long): Int = ExpiryCandidates(store, importance).count(now, OLD_SHOTS_CAP)
}

/** What the briefs read that other parts of the program provide. */
class BriefFeeds(
    val loops: LoopFeed,
    val day: DayHeaderFeed = DayHeaderFeed.NONE,
    val backlog: BacklogFeed = BacklogFeed.NONE,
    val oldShots: OldShotsFeed = OldShotsFeed.NONE,
)

/**
 * The loops from part 7's [io.github.namanwtf.engram.core.people.OpenLoops] (D165), in its order ("What matters" first, the probably
 * done ones last, D183 and D185), with its reasons. [includeLocal] is passed through as given: the digest passes false, so missed calls
 * never reach it (D142, D181). A loop that is probably done is left out: the brief is for what still needs the person; the Loops
 * screen keeps asking about it. Corrections act on the loop through `OpenLoops` (Done, Not a loop, Snooze) and on "What matters"
 * (Not important, never for a missed call, which is never given to it).
 */
class OpenLoopsFeed(private val store: MemoryStore) : LoopFeed {
    override fun loops(now: Long, includeLocal: Boolean): List<BriefLoop> = synchronized(store.lock) {
        val list = store.loops.list(now, LoopFilter(includeLocal = includeLocal)).loops.filter { !it.probablyDone }
        if (list.isEmpty()) return emptyList()
        // the memories of the first loops only, which a brief can list (a long tail is counted, and its "Not important" is learned from
        // the loop's own fields, as part 7 does when a memory is missing)
        val items = store.itemsByIdsLight(list.asSequence().filter { !it.localOnly }.map { it.itemId }.distinct().take(WITH_ITEMS).toList()).associateBy { it.id }
        val promises = promiseIds(list)
        list.map { l ->
            val local = l.localOnly || l.kind == LoopKind.MISSED_CALL
            BriefLoop(
                l.id, kindOf(l.kind), l.personName, l.itemId, l.what, l.since, l.dueAt, l.count, localOnly = local,
                sensitive = l.sensitivity == Sensitivity.SENSITIVE, commitmentId = promises[l.id], ref = LineRef.Loop(l.id, l.itemId),
                fixes = if (local) listOf(Fix.DONE, Fix.SNOOZE) else listOf(Fix.DONE, Fix.NOT_A_LOOP, Fix.NOT_IMPORTANT, Fix.SNOOZE),
                candidate = if (local) null else MattersRanker.candidate(l, items[l.itemId]), why = l.why,
            )
        }
    }

    /** The commitment behind each promise loop (so a promise already listed is not listed again as a loop). */
    private fun promiseIds(list: List<OpenLoop>): Map<String, String> {
        val wanted = list.filter { it.kind == LoopKind.MY_PROMISE || it.kind == LoopKind.THEIR_PROMISE }
        if (wanted.isEmpty()) return emptyMap()
        val byItem = wanted.map { it.itemId }.distinct()
        val out = HashMap<String, String>()
        for (chunk in byItem.chunked(400)) store.db.query(
            "SELECT id, item_id, direction, what FROM commitments WHERE item_id IN (${chunk.joinToString(",") { "?" }}) AND state = 'open'", chunk,
        ) { r -> OpenLoop.promiseId(r.getString(1), r.getString(2), r.getString(3)) to r.getString(0) }.forEach { (loopId, cid) -> out.putIfAbsent(loopId, cid) }
        return out
    }

    private companion object { const val WITH_ITEMS = 4 * BriefAssembler.MAX_LOOPS }

    private fun kindOf(k: LoopKind): BriefLoopKind = when (k) {
        LoopKind.REPLY_OWED -> BriefLoopKind.REPLY_OWED
        LoopKind.MY_PROMISE -> BriefLoopKind.MY_PROMISE
        LoopKind.MISSED_CALL -> BriefLoopKind.MISSED_CALL
        LoopKind.THEIR_PROMISE -> BriefLoopKind.THEIR_PROMISE
        LoopKind.I_ASKED -> BriefLoopKind.I_ASKED
    }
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
