package io.github.namanwtf.engram.core.retention

import io.github.namanwtf.engram.core.db.queryOne
import io.github.namanwtf.engram.core.shots.DAY
import io.github.namanwtf.engram.core.shots.ImageExpiry
import io.github.namanwtf.engram.core.shots.ShotFiles
import java.time.Instant
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * D427, randomized: stores of notes each broken in random ways; every note the plan and the dry run would delete passed every check
 * at that moment, both as [Retention.failing] asks it and as an oracle written here in Kotlin, from the rows, without the checks' SQL;
 * and the plan is exactly the oracle's (the window, then the budget, oldest first, all or none).
 */
class RetentionRandomTest {
    /** One way to break (or not) a note. */
    private val breaks: List<Pair<String, (RetentionFixture, String, Random) -> Unit>> = listOf(
        "pin" to { r, id, _ -> r.store.setPinned(id, true) },
        "archive" to { r, id, _ -> r.db.execute("UPDATE items SET state = 'archived' WHERE id = ?", listOf(id)) },
        "keep" to { r, id, _ -> ImageExpiry(r.store).keep(listOf(id)) },
        "job" to { r, id, rnd -> r.db.execute("INSERT INTO jobs(id, item_id, kind, state, created_at) VALUES(?, ?, ?, ?, 1)", listOf("j$id${rnd.nextInt()}", id, listOf("ocr", "digest", "preview", "transcribe").random(rnd), listOf("pending", "done", "failed").random(rnd))) },
        "blank" to { r, id, rnd -> r.db.execute("UPDATE recognized_text SET text = ? WHERE item_id = ?", listOf(listOf("", " ", "\t\n", " x ").random(rnd), id)) },
        "unread" to { r, id, _ -> r.db.execute("DELETE FROM recognized_text WHERE item_id = ?", listOf(id)) },
        "thumb row" to { r, id, _ -> r.db.execute("DELETE FROM attachments WHERE item_id = ? AND kind = 'thumb'", listOf(id)) },
        "thumb size" to { r, id, rnd -> r.db.execute("UPDATE attachments SET size = ? WHERE item_id = ? AND kind = 'thumb'", listOf(listOf(0L, 1L, ShotFiles.MAX_THUMB_BYTES.toLong(), ShotFiles.MAX_THUMB_BYTES + 1L).random(rnd), id)) },
        "thumb mime" to { r, id, rnd -> r.db.execute("UPDATE attachments SET mime = ? WHERE item_id = ? AND kind = 'thumb'", listOf(listOf("text/plain", "image/png", "video/mp4").random(rnd), id)) },
        "thumb file" to { r, id, _ -> r.s.blobs.delete(r.thumbBlob(id)) },
        "origin" to { r, id, _ -> r.db.execute("DELETE FROM origins WHERE item_id = ?", listOf(id)) },
        "digest" to { r, id, _ -> r.store.digests.delete(id) },
        "title" to { r, id, _ -> r.db.execute("UPDATE items SET title = 'mine' WHERE id = ?", listOf(id)) },
        "summary" to { r, id, rnd -> r.db.execute("UPDATE items SET summary = ? WHERE id = ?", listOf(listOf("mine", " ", "\n\t").random(rnd), id)) },
        "due" to { r, id, rnd -> r.db.execute("UPDATE items SET due_at = ? WHERE id = ?", listOf(r.now + rnd.nextLong(-3 * DAY, 3 * DAY), id)) },
        "card" to { r, id, rnd -> r.card(id, listOf("open", "snoozed", "dismissed", "done").random(rnd)) },
        "commitment" to { r, id, rnd -> r.db.execute("INSERT INTO commitments(id, item_id, direction, what, state, confidence, created_at) VALUES(?, ?, 'self', 'x', ?, 0.9, 1)", listOf("c$id${rnd.nextInt()}", id, listOf("open", "done").random(rnd))) },
        "date" to { r, id, rnd -> r.db.execute(
            "INSERT INTO extractions(id, item_id, kind, value, span_start, span_end, confidence, extractor, epoch_ms, user_state, created_at) VALUES(?, ?, 'date', 'x', 0, 1, 0.9, 't', ?, ?, 1)",
            listOf("x$id${rnd.nextInt()}", id, r.now + rnd.nextLong(-5 * DAY, 5 * DAY), listOf("auto", "confirmed", "rejected").random(rnd))) },
        "pdf" to { r, id, _ -> r.extra(id, "file", "application/pdf") },
        "image" to { r, id, _ -> r.extra(id, "image", "image/png") },
        "no original" to { r, id, _ -> r.db.execute("DELETE FROM attachments WHERE item_id = ? AND kind != 'thumb'", listOf(id)) },
    )

    @Test fun everyWouldDeleteNotePassedEveryCheckAndThePlanIsTheOracles() {
        var sawWindow = 0
        var sawBudget = 0
        var sawUnmet = 0
        for (seed in 1..60) {
            val rnd = Random(seed)
            val r = RetentionFixture()
            val ids = (1..rnd.nextInt(4, 14)).map {
                val id = if (rnd.nextInt(5) == 0) r.voice(daysAgo = rnd.nextDouble(1.0, 200.0)) else r.ready(daysAgo = rnd.nextDouble(1.0, 200.0))
                repeat(rnd.nextInt(0, 3)) { _ ->
                    val (_, b) = breaks.random(rnd)
                    runCatching { b(r, id, rnd) }
                }
                id
            }
            val policy = listOf(RetentionPolicy.DEFAULT, RetentionPolicy(budgetBytes = rnd.nextLong(20_000, 400_000), floorPercent = rnd.nextInt(50, 101))).random(rnd)
            val oracle = Oracle(r, policy)
            val plan = r.plan(policy)
            val ran = r.retention.dryRun(r.now, policy)
            for (report in listOf(plan, ran)) {
                for (c in report.candidates) {
                    assertEquals(emptySet(), r.retention.failing(c.itemId, r.now, policy, skipAge = c.byBudget), "seed $seed: ${c.itemId}")
                    assertEquals(emptySet(), oracle.failing(c.itemId, skipAge = c.byBudget), "seed $seed: the oracle agrees on ${c.itemId}")
                    assertTrue(c.byBudget || RetentionCheck.AGE !in oracle.failing(c.itemId, skipAge = false), "seed $seed")
                }
            }
            for (id in ids) assertEquals(oracle.failing(id, skipAge = false), r.retention.failing(id, r.now, policy), "seed $seed: $id")
            val expected = oracle.plan(ids)
            assertEquals(expected, plan.copy(dryRun = true), "seed $seed: the plan is the oracle's")
            assertEquals(expected, ran, "seed $seed: the dry run is the plan")
            sawWindow += plan.candidates.count { !it.byBudget }
            sawBudget += plan.candidates.count { it.byBudget }
            if (plan.budgetUnmet) sawUnmet++
        }
        assertTrue(sawWindow > 10 && sawBudget > 5 && sawUnmet > 2, "the seeds cover the window ($sawWindow), the budget ($sawBudget) and an unmet budget ($sawUnmet)")
    }

    /** The checks again, read from the rows into Kotlin. */
    private class Oracle(val r: RetentionFixture, val policy: RetentionPolicy) {
        private val db = r.db
        private val now = r.now
        private val cutoff = Instant.ofEpochMilli(now).atZone(r.f.zone).minusMonths(policy.months.toLong()).toInstant().toEpochMilli()

        private class Att(val id: String, val kind: String, val mime: String, val size: Long, val blob: String)

        private fun atts(id: String) = db.query("SELECT id, kind, mime, size, blob_name FROM attachments WHERE item_id = ?", listOf(id)) {
            Att(it.getString(0), it.getString(1), it.getString(2), it.getLong(3), it.getString(4))
        }
        private fun originals(id: String) = atts(id).filter { it.kind != "thumb" }
        private fun blank(s: String?) = s == null || s.all { it == ' ' || it == '\t' || it == '\n' || it == '\r' }
        private fun strings(sql: String, id: String) = db.query(sql, listOf(id)) { it.getStringOrNull(0) }

        fun failing(id: String, skipAge: Boolean): Set<RetentionCheck> {
            val asked = if (skipAge) RetentionCheck.BUT_AGE.toSet() else RetentionCheck.entries.toSet()
            val row = db.queryOne("SELECT state, pinned, title, summary, due_at, created_at, text FROM items WHERE id = ?", listOf(id)) {
                listOf(it.getString(0), it.getLong(1), it.getString(2), it.getStringOrNull(3), if (it.isNull(4)) null else it.getLong(4), it.getLong(5), it.getString(6))
            }
            val origs = originals(id)
            if (row == null || origs.isEmpty()) return asked
            val (state, pinned, _, summary, due, created, text) = Row(row)
            val read = db.query("SELECT attachment_id, text FROM recognized_text WHERE item_id = ?", listOf(id)) { it.getStringOrNull(0) to it.getString(1) }
            val transcribed = strings("SELECT attachment_id FROM transcripts WHERE item_id = ?", id).toSet()
            val thumbs = atts(id).filter { it.kind == "thumb" }
            val out = mutableSetOf<RetentionCheck>()
            val kept = strings("SELECT state FROM image_expiry WHERE item_id = ?", id).any { it == "keep" }
            if (state != "active" || pinned != 0L || kept) out += RetentionCheck.ACTIVE_NOT_PINNED_NOT_KEPT
            val pending = strings("SELECT state FROM jobs WHERE item_id = ?", id).any { it == "pending" }
            val allRead = origs.all { a -> (a.kind == "image" && read.any { it.first == a.id }) || (a.kind == "audio" && a.id in transcribed) }
            if (pending || !allRead) out += RetentionCheck.DONE
            val meaning = origs.all { a -> (a.kind == "image" && read.any { it.first == a.id && !blank(it.second) }) || (a.kind == "audio" && !blank(text)) }
            if (!meaning) out += RetentionCheck.MEANING_KEPT
            val hasImage = atts(id).any { it.kind == "image" }
            val preview = thumbs.any { it.mime.startsWith("image/") && it.size in 1..ShotFiles.MAX_THUMB_BYTES }
            if (hasImage && (!preview || thumbs.none { r.s.blobs.blobs.containsKey(it.blob) })) out += RetentionCheck.PREVIEW
            if (strings("SELECT item_id FROM origins WHERE item_id = ?", id).isEmpty()) out += RetentionCheck.LINK_BACK
            if (strings("SELECT item_id FROM digests WHERE item_id = ?", id).isEmpty() && blank(summary)) out += RetentionCheck.CHECKED // a title never checks
            val openTodo = strings("SELECT state FROM commitments WHERE item_id = ?", id).any { it == "open" }
            val openCard = strings("SELECT state FROM cards WHERE item_id = ?", id).any { it == "open" || it == "snoozed" }
            val dateAhead = db.query("SELECT epoch_ms, user_state FROM extractions WHERE item_id = ?", listOf(id)) {
                (if (it.isNull(0)) null else it.getLong(0)) to it.getString(1)
            }.any { (at, us) -> at != null && at >= now && us != "rejected" }
            if (openTodo || openCard || (due != null && due >= now) || dateAhead) out += RetentionCheck.NOTHING_DUE
            if (created > cutoff) out += RetentionCheck.AGE
            return out intersect asked
        }

        fun plan(ids: List<String>): RetentionReport {
            val held = ids.sumOf { id -> originals(id).sumOf { it.size } }
            fun cand(id: String, byBudget: Boolean): RetentionCandidate {
                val o = originals(id)
                val created = db.queryOne("SELECT created_at FROM items WHERE id = ?", listOf(id)) { it.getLong(0) }!!
                return RetentionCandidate(id, created, o.sumOf { it.size }, o.size, byBudget)
            }
            val order = compareBy<RetentionCandidate>({ it.createdAt }, { it.itemId })
            val window = ids.filter { failing(it, skipAge = false).isEmpty() }.map { cand(it, false) }
            var left = held - window.sumOf { it.bytes }
            var budget = emptyList<RetentionCandidate>()
            var unmet = false
            if (left > policy.budgetBytes) {
                val pool = ids.filter { id -> window.none { it.itemId == id } && failing(id, skipAge = true).isEmpty() }.map { cand(it, true) }.sortedWith(order)
                val took = ArrayList<RetentionCandidate>()
                for (c in pool) {
                    if (left <= policy.floorBytes) break
                    took += c
                    left -= c.bytes
                }
                if (left <= policy.floorBytes) budget = took else unmet = true
            }
            return RetentionReport((window + budget).sortedWith(order), held, unmet, dryRun = true)
        }
    }

    private class Row(val v: List<Any?>) {
        operator fun component1() = v[0] as String
        operator fun component2() = v[1] as Long
        operator fun component3() = v[2] as String
        operator fun component4() = v[3] as String?
        operator fun component5() = v[4] as Long?
        operator fun component6() = v[5] as Long
        operator fun component7() = v[6] as String
    }
}
