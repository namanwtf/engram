package io.github.namanwtf.engram.core.shots

import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.store.MemoryStore
import io.github.namanwtf.engram.core.store.StoreFixture
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * D195: two years of screenshots (15 a day, 10,965 of them, beside 40 notifications a day) with their text, facts, links and preview
 * rows, written straight into the tables. The old-screenshot count, the waiting list and a day's items stay fast, and each comes from an
 * index, not a walk over the whole table. The files themselves are not made: only their rows matter to these queries.
 */
class ShotsScaleTest {
    private val perDay = 15
    private val days = 731
    private val otherPerDay = 40

    private class Built(val f: StoreFixture, val expectedCandidates: Int, val expectedWaiting: Int, val expectedLate: Int)

    private fun build(): Built {
        val f = StoreFixture()
        val db = f.db
        val now = f.clock
        var n = 0L
        fun id(prefix: String) = prefix + (++n).toString().padStart(10, '0')
        var candidates = 0
        var waiting = 0
        var late = 0
        db.transaction {
            db.execute("INSERT INTO entities(id, type, name, norm, created_at, user_state) VALUES('E-asha', 'person', 'Asha Sharma', 'asha sharma', 1, 'confirmed')")
            for (p in 0 until 50) db.execute("INSERT INTO entities(id, type, name, norm, created_at) VALUES(?, 'person', ?, ?, 1)", listOf("E-p$p", "Person $p", "person $p"))
            for (d in 0 until days) {
                for (k in 0 until perDay) {
                    val at = now - d * DAY - k * (DAY / perDay)
                    val item = id("S")
                    db.execute(
                        "INSERT INTO items(id, kind, source, created_at, updated_at, title, text, sensitivity, event_id) VALUES(?,?,?,?,?,?,?,?,?)",
                        listOf(item, ItemKind.SCREENSHOT.wire, CaptureSource.SCREENSHOT.wire, at, at, "", "", "personal", id("V")),
                    )
                    val pending = d < 1 || (d in 6..7 && k in 5..6)
                    val removed = k == 4 && d >= 60
                    if (!removed) db.execute(
                        "INSERT INTO attachments(id, item_id, kind, mime, size, blob_name, wrapped_key, created_at) VALUES(?,?,?,?,?,?,?,?)",
                        listOf(id("A"), item, "image", "image/png", 450_000L, id("B"), ByteArray(60), at),
                    )
                    db.execute(
                        "INSERT INTO attachments(id, item_id, kind, mime, size, blob_name, wrapped_key, created_at) VALUES(?,?,?,?,?,?,?,?)",
                        listOf(id("A"), item, "thumb", "image/webp", 14_000L, id("B"), ByteArray(60), at),
                    )
                    db.execute("INSERT INTO jobs(id, item_id, kind, state, created_at) VALUES(?,?,?,?,?)", listOf(id("J"), item, MemoryStore.JOB_OCR, if (pending) "pending" else "done", at))
                    if (pending) { waiting++; if (d >= 5 && at <= now - ScreenshotBacklog.OVERDUE_MS) late++; continue }
                    db.execute(
                        "INSERT INTO recognized_text(id, item_id, attachment_id, kind, text, confidence, model_id, created_at) VALUES(?,?,NULL,?,?,0.9,'ocr',?)",
                        listOf(id("R"), item, MemoryStore.KIND_OCR, reading(d, k), at),
                    )
                    // a date already past on every fifth, a booking on k = 1, an important person on k = 2
                    if (k % 5 == 0) db.execute(
                        "INSERT INTO extractions(id, item_id, kind, value, span_start, span_end, confidence, extractor, epoch_ms, created_at) VALUES(?,?,'date','day',0,3,0.9,'rules',?,?)",
                        listOf(id("X"), item, at - DAY, at),
                    )
                    if (k == 1) db.execute(
                        "INSERT INTO extractions(id, item_id, kind, value, span_start, span_end, confidence, extractor, created_at) VALUES(?,?,'booking','PNR',0,3,0.9,'rules',?)",
                        listOf(id("X"), item, at),
                    )
                    // Asha (confirmed) on k = 2; on k = 6 one of fifty people, each named only two or three times in 90 days
                    val person = when (k) { 2 -> "E-asha"; 6 -> "E-p${d % 50}"; else -> null }
                    if (person != null) db.execute(
                        "INSERT INTO links(id, src_type, src_id, rel, dst_type, dst_id, confidence, item_id, how, created_at) VALUES(?, 'item', ?, 'mentions', 'entity', ?, 0.9, ?, 'rules', ?)",
                        listOf(id("L"), item, person, item, at),
                    )
                    val kept = k == 3 && d % 10 == 0
                    if (kept) db.execute("INSERT INTO image_expiry(item_id, state, at) VALUES(?, 'keep', ?)", listOf(item, at))
                    if (removed) db.execute("INSERT INTO image_expiry(item_id, state, at) VALUES(?, 'removed', ?)", listOf(item, at + 31 * DAY))
                    if (d >= 30 && k != 1 && k != 2 && !kept && !removed) candidates++
                }
                for (k in 0 until otherPerDay) {
                    val at = now - d * DAY - k * (DAY / otherPerDay) - 1_000
                    val item = id("N")
                    db.execute(
                        "INSERT INTO items(id, kind, source, created_at, updated_at, title, text, sensitivity, event_id) VALUES(?,?,?,?,?,?,?,?,?)",
                        listOf(item, ItemKind.MESSAGE.wire, CaptureSource.NOTIFICATION.wire, at, at, "Chat", "See you at 5", "personal", id("V")),
                    )
                    // Asha comes up in a message a day
                    if (k == 0) db.execute(
                        "INSERT INTO links(id, src_type, src_id, rel, dst_type, dst_id, confidence, item_id, how, created_at) VALUES(?, 'item', ?, 'mentions', 'entity', 'E-asha', 0.9, ?, 'rules', ?)",
                        listOf(id("L"), item, item, at),
                    )
                }
            }
        }
        return Built(f, candidates, waiting, late)
    }

    /** What a screenshot's reading is like: 1 to 2 KB of a receipt, a chat or an article, different every day (D195). */
    private fun reading(d: Int, k: Int): String {
        val sb = StringBuilder()
        val target = 1_000 + (d * 37 + k * 101) % 1_000
        var i = 0
        while (sb.length < target) {
            sb.append(LINES[(d + k * 7 + i) % LINES.size].replace("#", (d * 31 + i).toString())).append(' ')
            i++
        }
        return sb.toString()
    }

    private fun <T> best(block: () -> T): Pair<T, Long> {
        var result: T? = null
        var bestMs = Long.MAX_VALUE
        repeat(3) {
            val t0 = System.nanoTime()
            result = block()
            bestMs = minOf(bestMs, (System.nanoTime() - t0) / 1_000_000)
        }
        @Suppress("UNCHECKED_CAST")
        return (result as T) to bestMs
    }

    private fun plan(f: StoreFixture, sql: String, args: List<Any?>): List<String> = f.db.query("EXPLAIN QUERY PLAN $sql", args) { it.getString(3) }

    @Test fun twoYearsOfScreenshotsStayFast() {
        val b = build()
        val f = b.f
        val now = f.clock
        assertEquals((perDay + otherPerDay).toLong() * days, f.db.count("SELECT COUNT(*) FROM items"))
        // the fifty people are seldom named (fewer than ten items in 90 days each), so only Asha's screenshots matter
        val (count, countMs) = best { ExpiryCandidates(f.store).count(now) }
        assertEquals(b.expectedCandidates, count)
        val (page, pageMs) = best { ExpiryCandidates(f.store).list(now, limit = 60) }
        assertEquals(60, page.size)
        assertTrue(page.zipWithNext().all { (a, c) -> a.createdAt >= c.createdAt }, "newest first")
        val (backlog, backlogMs) = best { ScreenshotBacklog(f.store).backlog(now) }
        assertEquals(Backlog(b.expectedWaiting, b.expectedLate, backlog.oldestSince), backlog)
        assertTrue(backlog.late)
        val (queue, queueMs) = best { ScreenshotBacklog(f.store).queue(now) }
        assertEquals(b.expectedWaiting, queue.size)
        // a day two years back: all its items, and its screenshots, by time
        val dayStart = now - 700 * DAY
        val (day, dayMs) = best { f.db.query("SELECT id FROM items WHERE created_at >= ? AND created_at < ? ORDER BY created_at", listOf(dayStart, dayStart + DAY)) { it.getString(0) } }
        assertEquals(perDay + otherPerDay, day.size)
        val (shots, shotsMs) = best { f.store.items(limit = 50, beforeCreatedAt = dayStart + DAY, source = CaptureSource.SCREENSHOT) }
        assertEquals(50, shots.size)
        // with what matters to the person set (part 6): a goal's words are looked for in every old screenshot's text, still well bounded
        f.store.matters.addPerson("Asha Sharma")
        f.store.matters.addGoal("Visa application for the Berlin conference")
        f.store.matters.addGoal("Learn to cook South Indian food")
        val (mattersCount, mattersCountMs) = best { ExpiryCandidates(f.store).count(now) }
        assertTrue(mattersCount <= count)
        val (mattersPage, mattersPageMs) = best { ExpiryCandidates(f.store).list(now, limit = 60) }
        assertEquals(mattersPage, ExpiryCandidates(f.store).list(now).take(60))
        val (capped, cappedMs) = best { ExpiryCandidates(f.store).count(now, cap = 100) }
        assertEquals(100, capped, "the night review's count stops at its cap")
        val times = mapOf("count" to countMs, "page" to pageMs, "count with goals" to mattersCountMs, "page with goals" to mattersPageMs, "count to 100" to cappedMs, "backlog" to backlogMs, "queue" to queueMs, "day" to dayMs, "screenshots of a day" to shotsMs)
        println("two years of screenshots, best of three: $times")
        // wide margins: a laptop JVM does these in tens of milliseconds; the bound is there to catch a walk over every row
        for ((what, ms) in times) assertTrue(ms < (if (what == "count with goals") GOALS_COUNT_LIMIT_MS else LIMIT_MS), "$what took $ms ms")

        // and each comes from an index
        val candidatePlan = plan(f, ExpiryCandidates.SQL, listOf(CaptureSource.SCREENSHOT.wire, ItemKind.SCREENSHOT.wire, now - 30 * DAY, MemoryStore.JOB_OCR, now, now))
        assertTrue(candidatePlan.any { "items_source_created" in it }, "the old screenshots come from the index on source and time: $candidatePlan")
        val backlogPlan = plan(f, ScreenshotBacklog.BACKLOG_SQL, listOf(now, MemoryStore.JOB_OCR, CaptureSource.SCREENSHOT.wire, MemoryStore.JOB_OCR, CaptureSource.SCREENSHOT.wire))
        assertTrue(backlogPlan.any { "jobs_kind_state" in it }, "the waiting jobs come from their index: $backlogPlan")
        val queuePlan = plan(f, ScreenshotBacklog.QUEUE_SQL, listOf(MemoryStore.JOB_OCR))
        assertTrue(queuePlan.any { "jobs_kind_state" in it }, "the waiting jobs come from their index: $queuePlan")
        for (p in candidatePlan + backlogPlan + queuePlan) assertTrue(!Regex("^SCAN (i|j|f|fi|items|jobs)\\b").containsMatchIn(p) || "INDEX" in p, "no walk over a whole table: $p")

        // the index on source alone is gone (schema 8): every lookup by source still comes from an index
        val indexes = f.db.query("SELECT name FROM sqlite_master WHERE type = 'index' AND tbl_name = 'items'") { it.getString(0) }
        assertTrue("items_source" !in indexes, indexes.toString())
        val shot = CaptureSource.SCREENSHOT.wire
        val bySource = listOf(
            "SELECT id FROM items WHERE source = ?" to listOf(shot),
            "SELECT COUNT(*) FROM items WHERE source = ? AND created_at >= ?" to listOf(shot, now),
            "SELECT COUNT(*) FROM items WHERE source = ? AND app = ? AND created_at >= ?" to listOf(shot, "x", now),
            "SELECT COUNT(*) FROM items WHERE source = ? AND source_key = ?" to listOf(shot, "k"),
            "SELECT source, app, created_at FROM items WHERE created_at >= ? AND created_at <= ? AND source IN (?, ?)" to listOf(now - DAY, now, shot, "share"),
        )
        for ((sql, args) in bySource) {
            val p = plan(f, sql, args)
            assertTrue(p.all { !it.startsWith("SCAN items") || "INDEX" in it } && p.any { "INDEX" in it }, "$sql: $p")
        }
    }

    private companion object {
        const val LIMIT_MS = 1_500L

        /**
         * The whole count while goals run reads the words of every old screenshot (about 9,000 of 1 to 2 KB here): about 0.5 s on an idle
         * machine, near 1 s on a loaded build machine. Its own, looser bound keeps it from failing by chance; a walk that went wrong would
         * still pass it by far. The capped count and the pages stay under [LIMIT_MS], and the plans below still require their indexes.
         */
        const val GOALS_COUNT_LIMIT_MS = 4_000L

        val LINES = listOf(
            "Order #4471 delivered. Total Rs 1,299 paid by UPI. Thank you for shopping with us.",
            "Rahul: are we still on for dinner tomorrow at 8? Priya said she might be late",
            "Your OTP is never shared by our staff. Balance in account XX# is Rs 24,580.",
            "Bhai kal meeting hai kya? mujhe slides bhejna, main #-wale deck pe kaam kar raha hoon",
            "Weather today: 31 degrees, humid, light rain in the evening around Koramangala and HSR",
            "Trending: the new phone launch event, # comments, reactions from across the country",
            "Invoice INV-# for March services, due in 15 days. Please pay to the account below.",
            "आज शाम सात बजे मिलते हैं, पार्किंग के पास। टिकट मेरे पास हैं, # नंबर गेट से आना",
            "Step # of the recipe: heat oil, add mustard seeds, curry leaves, then the onions until golden",
            "Battery 23%, Wi-Fi connected, # notifications, Do not disturb until 7:00 AM",
        )
    }
}
