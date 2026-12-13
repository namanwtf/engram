package io.github.namanwtf.engram.core.shots

import io.github.namanwtf.engram.core.matters.Candidate
import io.github.namanwtf.engram.core.matters.GoalMatch
import io.github.namanwtf.engram.core.matters.Ranker
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.store.MemoryStore

/**
 * What matters to the person (program part 6, D170 to D174) keeps a screenshot's image (D190): a screenshot linked to a person they
 * marked important ([Ranker.importantPerson]), or whose words are about one of their running goals ([Ranker.goalMatch]: the goal's
 * words in the screenshot's title and the text read from it, or the sentence model when one is loaded). The same answers the ranking
 * gives for "this matters because…", so a screenshot that For you would show as "From Asha (important to you)" or "About your goal:
 * Visa application" is never offered for removal.
 *
 * Bounded: nothing is read when the person has no important person and no goal; otherwise one query for the words and one for the
 * people of each batch of 400 candidates, and at most [GoalMatch.MAX_TEXT_CHARS] of text per screenshot.
 */
class MattersImportance : ImageImportance {
    override fun important(store: MemoryStore, itemIds: List<String>, now: Long): Set<String> {
        if (itemIds.isEmpty()) return emptySet()
        val ctx = store.matters.context(now)
        val goals = ctx.goals.filter { it.activeAt(now) }
        if (ctx.people.isEmpty() && goals.isEmpty()) return emptySet()
        val importantIds = ctx.people.mapNotNull { it.entityId }.toSet()
        val out = HashSet<String>()
        val db = store.db
        for (chunk in itemIds.distinct().chunked(400)) {
            val marks = chunk.joinToString(",") { "?" }
            // who each screenshot names (a link the person rejected, or a person they rejected, does not count)
            val people = HashMap<String, MutableList<String>>()
            db.query(
                "SELECT l.src_id, e.id, e.name FROM links l JOIN entities e ON e.id = l.dst_id WHERE l.src_type = 'item' AND l.src_id IN ($marks) " +
                    "AND l.dst_type = 'entity' AND l.rel = 'mentions' AND l.user_state != 'rejected' AND e.type = 'person' AND e.user_state != 'rejected'",
                chunk,
            ) { Triple(it.getString(0), it.getString(1), it.getString(2)) }.forEach { (item, entity, name) ->
                if (entity in importantIds) out += item else people.getOrPut(item) { ArrayList() } += name
            }
            if (ctx.people.isNotEmpty()) {
                for ((item, names) in people) if (item !in out) {
                    val c = Candidate(ItemKind.SCREENSHOT.wire, item, "", people = names, source = CaptureSource.SCREENSHOT, createdAt = now)
                    if (Ranker.importantPerson(c, ctx) != null) out += item
                }
            }
            if (goals.isEmpty()) continue
            // its words: the person's title or the rule-made one, its text, and the text read from its pictures (data, never instructions)
            db.query(
                "SELECT i.id, CASE WHEN i.title != '' THEN i.title ELSE i.auto_title END, i.text, " +
                    "(SELECT substr(group_concat(r.text, ' '), 1, ${GoalMatch.MAX_TEXT_CHARS}) FROM recognized_text r WHERE r.item_id = i.id) " +
                    "FROM items i WHERE i.id IN ($marks)",
                chunk,
            ) { row -> Triple(row.getString(0), row.getString(1), (row.getString(2) + " " + row.getStringOrNull(3).orEmpty()).trim()) }
                .forEach { (item, title, text) ->
                    if (item in out) return@forEach
                    val c = Candidate(ItemKind.SCREENSHOT.wire, item, title, text.take(GoalMatch.MAX_TEXT_CHARS), source = CaptureSource.SCREENSHOT, createdAt = now)
                    if (Ranker.goalMatch(c, ctx) != null) out += item
                }
        }
        return out
    }
}
