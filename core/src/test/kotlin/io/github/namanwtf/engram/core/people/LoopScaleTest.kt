package io.github.namanwtf.engram.core.people

import io.github.namanwtf.engram.core.store.StoreFixture
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Two years of messages, questions and promises (D183): every loop ages out, so the list stays short, and every query reads a window of
 * time through an index, so its cost does not grow with the years kept.
 */
class LoopScaleTest {
    private val day = 86_400_000L

    private fun twoYears(): StoreFixture {
        val f = StoreFixture()
        val db = f.db
        val start = f.clock - 730 * day
        db.transaction {
            for (i in 0 until 40_000) {
                val id = "it%06d".format(i)
                val at = start + i * (730 * day / 40_000)
                db.execute(
                    "INSERT INTO items(id, kind, source, created_at, updated_at, text, sensitivity, direction, sender, thread, event_id) VALUES(?,?,?,?,?,?,?,?,?,?,?)",
                    listOf(id, "message", "notification", at, at, "x", "personal", if (i % 7 == 0) "outgoing" else "incoming", "S${i % 300}", "T${i % 300}", "e$i"),
                )
                if (i % 5 == 0) db.execute(
                    "INSERT INTO extractions(id, item_id, kind, value, span_start, span_end, confidence, extractor, attrs, created_at) VALUES(?,?,?,?,?,?,?,?,?,?)",
                    listOf("x$i", id, "question", "q?", 0, 1, 0.8, "extractor:rules@1", "{\"askedOf\":\"me\"}", at),
                )
                if (i % 8 == 0) db.execute(
                    "INSERT INTO commitments(id, item_id, direction, what, due_at, confidence, created_at) VALUES(?,?,?,?,?,?,?)",
                    listOf("c$i", id, if (i % 16 == 0) "mine" else "theirs", "do thing $i", if (i % 24 == 0) at + 3 * day else null, 0.7, at),
                )
            }
        }
        f.clock = start + 730 * day
        return f
    }

    private fun plan(f: StoreFixture, sql: String): List<String> =
        f.db.query("EXPLAIN QUERY PLAN $sql", List(sql.count { it == '?' }) { 1L }) { it.getString(3) }

    @Test fun everyQueryReadsAWindowThroughAnIndex() {
        val f = twoYears()
        val queries = mapOf(
            "replies owed" to OpenLoops.questionSql("i.direction = 'incoming'", byIds = 0),
            "asks" to OpenLoops.questionSql("i.direction != 'incoming'", byIds = 0),
            "marked questions" to OpenLoops.questionSql("i.direction = 'incoming'", byIds = 3),
            "recent promises" to OpenLoops.promiseSql(OpenLoops.PromiseWindow.RECENT),
            "marked promises" to OpenLoops.promiseSql(OpenLoops.PromiseWindow.BY_IDS, 3),
        )
        for ((name, sql) in queries) {
            val p = plan(f, sql)
            assertTrue(p.none { it.startsWith("SCAN") }, "$name scans a table: $p")
            assertTrue(p.none { it.contains("extractions_kind") }, "$name goes through every question: $p")
            val first = p.first()
            assertTrue(first.contains("items_created") || first.contains("sqlite_autoindex_items_1"), "$name starts from the items by time or id: $p")
            if ("marked" !in name) assertTrue(first.contains("items_created"), "$name starts from the time index: $p")
            assertTrue(p.any { it.contains("extractions_item") || it.contains("commitments_item") }, "$name joins by the item index: $p")
        }
        // promises made before the window whose date is recent or ahead: from the due index, then each memory by its id
        val dated = plan(f, OpenLoops.promiseSql(OpenLoops.PromiseWindow.DATED))
        assertTrue(dated.none { it.startsWith("SCAN") }, "dated promises scan a table: $dated")
        assertTrue(dated.first().contains("commitments_due"), "dated promises start from the due index: $dated")
        assertTrue(dated.any { it.contains("sqlite_autoindex_items_1") || it.contains("PRIMARY KEY") }, "dated promises join each memory by id: $dated")
    }

    @Test fun twoYearsListFast() {
        val f = twoYears()
        repeat(3) { f.store.loops.list(f.clock) } // warm up
        val times = (1..20).map {
            val t0 = System.nanoTime()
            val r = f.store.loops.list(f.clock)
            assertTrue(r.count < 600, "only the open loops of the last weeks: ${r.count}")
            (System.nanoTime() - t0) / 1_000_000.0
        }.sorted()
        val p95 = times[(times.size * 95 / 100).coerceAtMost(times.size - 1)]
        println("open loops on two years: p50 ${times[times.size / 2]} ms, p95 $p95 ms, ${f.store.loops.list(f.clock).count} loops")
        assertTrue(p95 < 150.0, "p95 $p95 ms")
    }
}
