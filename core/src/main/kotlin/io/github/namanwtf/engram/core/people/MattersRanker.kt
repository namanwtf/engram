package io.github.namanwtf.engram.core.people

import io.github.namanwtf.engram.core.matters.Candidate
import io.github.namanwtf.engram.core.matters.Candidates
import io.github.namanwtf.engram.core.matters.Due
import io.github.namanwtf.engram.core.matters.Loop
import io.github.namanwtf.engram.core.matters.LoopType
import io.github.namanwtf.engram.core.matters.Ranker
import io.github.namanwtf.engram.core.matters.Shown
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.store.MemoryStore

/**
 * The order of open loops by "What matters" (part 6, D185): each loop is scored by [Ranker] like anything on For you (important people,
 * goals, what the taps taught, the loop's age and date) and carries the reasons ([OpenLoop.why]). Loops that are probably done stay last.
 *
 * A local-only loop (a missed call, D142) is never given to the ranking or to its learning: the caller's name and number stay out of it.
 * It is placed by its age alone, scored as the ranking scores a reply owed of that age (its constants, not its code), so it sits among
 * the others where an unanswered question of the same age would.
 */
class MattersRanker internal constructor(private val store: MemoryStore) : LoopRanker {

    override fun rank(loops: List<OpenLoop>, now: Long): List<OpenLoop> {
        if (loops.isEmpty()) return loops
        val ctx = runCatching { store.matters.context(now) }.getOrNull() ?: return DueAndAge.rank(loops, now)
        val shared = loops.filter { !it.localOnly }
        val items = store.itemsByIdsLight(shared.map { it.itemId }.distinct()).associateBy { it.id }
        val plain = DueAndAge.rank(loops, now).withIndex().associate { it.value.id to it.index }
        return loops.map { l ->
            if (l.localOnly) l to localScore(l, now, ctx.zone)
            else {
                val s = Ranker.score(candidate(l, items[l.itemId]), ctx)
                l.copy(why = s.reasons) to s.value
            }
        }.sortedWith(compareBy<Pair<OpenLoop, Double>>({ it.first.probablyDone }, { -it.second }, { plain[it.first.id] ?: 0 })).map { it.first }
    }

    private fun localScore(l: OpenLoop, now: Long, zone: java.time.ZoneId): Double =
        Ranker.REPLY + Ranker.REPLY_PER_DAY * Ranker.daysBetween(l.since, now, zone).coerceIn(0, 10)

    companion object {
        /**
         * What the ranking reads of a loop (never called for a local-only one): its memory's words, people, app and source, the loop's
         * kind and age, its date, and the person it is with. An "I asked" has no loop type of its own in the ranking; it is ranked by its
         * person, words and date, and learned as a follow-up.
         */
        internal fun candidate(l: OpenLoop, item: Item?): Candidate {
            require(!l.localOnly) { "a local-only loop is never ranked" }
            val (kind, loop) = when (l.kind) {
                LoopKind.REPLY_OWED -> Shown.REPLY_OWED to Loop(LoopType.REPLY_OWED, l.since, l.personName)
                LoopKind.MY_PROMISE -> Shown.PROMISE to Loop(LoopType.PROMISED, l.since, l.personName)
                LoopKind.THEIR_PROMISE -> Shown.PROMISE to Loop(LoopType.THEY_PROMISED, l.since, l.personName)
                LoopKind.I_ASKED -> Shown.FOLLOW_UP to null
                LoopKind.MISSED_CALL -> error("a missed call is local only")
            }
            val people = listOfNotNull(l.personName)
            val from = l.kind == LoopKind.REPLY_OWED || l.kind == LoopKind.THEIR_PROMISE
            val due = l.dueAt?.let { Due(it) }
            return if (item != null) Candidates.ofItem(item, kind, due, loop, people).copy(title = l.what, fromFirst = from && people.isNotEmpty())
            else Candidate(kind = kind, itemId = l.itemId, title = l.what, people = people, fromFirst = from && people.isNotEmpty(), app = l.app, source = l.source,
                createdAt = l.since, due = due, loop = loop)
        }

        /** The candidate of [l] for a tap ("Not a loop" teaches like "Not important"); null for a local-only loop. */
        internal fun candidateOf(store: MemoryStore, l: OpenLoop): Candidate? =
            if (l.localOnly || l.kind == LoopKind.MISSED_CALL) null else candidate(l, store.itemsByIdsLight(listOf(l.itemId)).firstOrNull())
    }
}
