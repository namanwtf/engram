package io.github.namanwtf.engram.core.shots

import io.github.namanwtf.engram.core.matters.Candidate
import io.github.namanwtf.engram.core.matters.GoalMatch
import io.github.namanwtf.engram.core.matters.RankContext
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
 * Bounded: what matters is read once per count or page ([prepare]); nothing more is read when the person has no important person and
 * no goal; otherwise one query for the people and, while a goal runs, one for the words of each batch of 400 candidates, at most
 * [GoalMatch.MAX_TEXT_CHARS] of text per screenshot, and a quick test ([mayMatch]) passes over words that cannot match before the
 * full match is made.
 */
class MattersImportance : ImageImportance {
    override fun important(store: MemoryStore, itemIds: List<String>, now: Long): Set<String> =
        if (itemIds.isEmpty()) emptySet() else of(store, itemIds, now, store.matters.context(now))

    /** What matters is read once (people, goals, the learned weights) for a whole count or page. */
    override fun prepare(store: MemoryStore, now: Long): ImageImportance {
        val ctx = store.matters.context(now)
        return ImageImportance { s, ids, t -> if (ids.isEmpty()) emptySet() else of(s, ids, t, ctx) }
    }

    private fun of(store: MemoryStore, itemIds: List<String>, now: Long, ctx: RankContext): Set<String> {
        val goals = ctx.goals.filter { it.activeAt(now) }
        if (ctx.people.isEmpty() && goals.isEmpty()) return emptySet()
        val importantIds = ctx.people.mapNotNull { it.entityId }.toSet()
        // without the sentence model a goal matches only by its words, so a text that cannot hold enough of them is passed over cheaply
        val goalWords = if (ctx.similarity == null) goals.map { ctx.keywords[it.id] ?: GoalMatch.keywords(it.text) } else null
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
            if (goals.isEmpty() || goalWords?.all { it.isEmpty() } == true) continue
            // its words: the person's title or the rule-made one, its text, and the text read from its pictures (data, never instructions)
            db.query(
                "SELECT i.id, CASE WHEN i.title != '' THEN i.title ELSE i.auto_title END, i.text, " +
                    "(SELECT substr(group_concat(r.text, ' '), 1, ${GoalMatch.MAX_TEXT_CHARS}) FROM recognized_text r WHERE r.item_id = i.id) " +
                    "FROM items i WHERE i.id IN ($marks)",
                chunk,
            ) { row -> Triple(row.getString(0), row.getString(1), (row.getString(2) + " " + row.getStringOrNull(3).orEmpty()).trim()) }
                .forEach { (item, title, full) ->
                    if (item in out) return@forEach
                    val text = full.take(GoalMatch.MAX_TEXT_CHARS)
                    if (goalWords != null) {
                        val plain = plainWords(title, text)
                        if (plain != null && goalWords.none { mayMatch(plain, it) }) return@forEach
                    }
                    val c = Candidate(ItemKind.SCREENSHOT.wire, item, title, text, source = CaptureSource.SCREENSHOT, createdAt = now)
                    if (Ranker.goalMatch(c, ctx) != null) out += item
                }
        }
        return out
    }

    internal companion object {
        /**
         * A quick necessary test before [GoalMatch]: a goal word is found only when the words hold it or another word that starts with
         * the same four characters, so words that hold the first four characters of too few of the goal's words cannot match. [plain]
         * is [plainWords]; a goal word that is not plain ASCII always counts as found.
         */
        fun mayMatch(plain: String, keywords: List<String>): Boolean {
            if (keywords.isEmpty()) return false
            val need = kotlin.math.ceil(keywords.size * GoalMatch.MIN_SHARE).toInt()
            var found = 0
            for (k in keywords) if (k.any { it.code >= 0x80 } || plain.contains(k.take(4))) { if (++found >= need) return true }
            return false
        }

        /** [mayMatch] on a title and a text: true when either has a letter that folding may change. */
        fun mayMatch(title: String, text: String, keywords: List<String>): Boolean = plainWords(title, text)?.let { mayMatch(it, keywords) } ?: true

        /**
         * The title and the text with A to Z lower-cased, or null when either holds a letter or mark that [GoalMatch]'s folding may turn
         * into a plain one or that lower-cases into one (Latin beyond ASCII, combining marks, letter-like signs such as the Kelvin sign).
         * Without those, a plain ASCII word in the folded text is in these words too.
         */
        fun plainWords(title: String, text: String): String? {
            val sb = StringBuilder(title.length + 1 + text.length)
            for (s in arrayOf(title, text)) {
                for (ch in s) {
                    val c = ch.code
                    if (c < 0x80) sb.append(if (ch in 'A'..'Z') ch + 32 else ch)
                    else if (c < 0x900 || c in 0x1AB0..0x1EFF || c in 0x20D0..0x214F || c in 0xFB00..0xFE2F) return null
                    else sb.append(ch)
                }
                sb.append(' ')
            }
            return sb.toString()
        }
    }
}
