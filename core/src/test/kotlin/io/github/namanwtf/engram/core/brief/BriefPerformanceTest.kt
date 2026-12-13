package io.github.namanwtf.engram.core.brief

import io.github.namanwtf.engram.core.JdbcSqlDb
import io.github.namanwtf.engram.core.crypto.VaultKeys
import io.github.namanwtf.engram.core.day.DayPerformanceTest
import io.github.namanwtf.engram.core.extract.RuleExtractor
import io.github.namanwtf.engram.core.search.HashingEmbedder
import io.github.namanwtf.engram.core.store.MemoryBlobStore
import io.github.namanwtf.engram.core.store.MemoryStore
import java.io.File
import java.sql.DriverManager
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * D169: two years of a plausible life (the Day page's generator: about 150 notifications, 6 stays, 8 calls, 15 screenshots, 3 events and
 * 1 promise a day, none of them kept, 40 people), plus the questions of the last month waiting for a reply; then the morning brief and
 * the night review of each of the last two weeks, each day seeing only its own past (so every sample has about two years of history),
 * composed as the brief screen does (calls included) and as the digest does. 95 % of each must take under [LIMIT_MS].
 * The bound is on the 95th percentile, so one pause of the build machine's JVM does not fail it. Times are printed with every run.
 */
class BriefPerformanceTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val last = LocalDate.of(2026, 12, 12)

    /**
     * Takes out the memories made after [t], with what was found in them: a day of the two years sees its past only, as on the phone
     * (part 7's open loops otherwise walk every newer memory, and count promises from memories not yet made).
     */
    private fun forgetAfter(db: JdbcSqlDb, t: Long) {
        val newer = "SELECT id FROM items WHERE created_at > ?"
        for (table in listOf("attachments", "extractions", "links", "commitments", "embeddings", "cards", "calls", "stays", "recognized_text", "transcripts")) {
            db.execute("DELETE FROM $table WHERE item_id IN ($newer)", listOf(t))
        }
        db.execute("DELETE FROM items WHERE created_at > ?", listOf(t))
    }

    @Test fun bothBriefsOfAnyDayOfTwoYearsAreComposedFast() {
        val dir = File.createTempFile("engram-briefs", "").also { it.delete(); it.mkdirs() }
        val file = File(dir, "memory.db")
        try {
            JdbcSqlDb.migrated(file).close()
            DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}").use { c ->
                DayPerformanceTest().generate(c)
                // the questions of the last 30 days, waiting for a reply
                val from = last.minusDays(30).atStartOfDay(zone).toInstant().toEpochMilli()
                c.createStatement().use {
                    // with the attributes the rules give a question (who it was asked of), so part 7 makes loops of them: a reply owed for
                    // one put to the owner, an "I asked" for one the owner put
                    it.executeUpdate(
                        "INSERT INTO extractions(id, item_id, kind, value, span_start, span_end, confidence, extractor, created_at, attrs) " +
                            "SELECT 'q' || id, id, 'question', text, 0, length(text), 0.9, 'rules', created_at, " +
                            "CASE WHEN direction = 'incoming' THEN '{\"askedOf\":\"me\"}' ELSE '{\"askedOf\":\"them\"}' END FROM items " +
                            "WHERE kind = 'message' AND created_at >= $from AND text LIKE '%?' AND rid % 7 = 0",
                    )
                }
                c.commit()
            }
            val db = JdbcSqlDb(file)
            var now = 0L
            val store = MemoryStore(db, VaultKeys(VaultKeys.newMasterKey()), MemoryBlobStore(), HashingEmbedder(), RuleExtractor, { now }, zone)
            val feeds = BriefFeeds(OpenLoopsFeed(store), DayHeadlines(store), { io.github.namanwtf.engram.core.shots.Backlog(3, 1, null) }, { 23 })
            val briefs = BriefAssembler(store, feeds)
            val maker = DigestMaker(store, feeds)
            // the last two weeks, newest first, each seeing only its own past ([forgetAfter]): every sample has about two years behind it
            val days = (0 until DAYS).map { last.minusDays(it.toLong()) }
            val morning = ArrayList<Double>(); val night = ArrayList<Double>(); val digest = ArrayList<Double>()
            var lines = 0
            val kinds = HashMap<String, Int>()
            for ((n, d) in days.withIndex()) {
                forgetAfter(db, d.atTime(21, 15).atZone(zone).toInstant().toEpochMilli())
                for (round in 0 until (if (n == 0) WARM_UP + REPEAT else REPEAT)) {
                    val measured = n > 0 || round >= WARM_UP
                    now = d.atTime(7, 15).atZone(zone).toInstant().toEpochMilli()
                    var t0 = System.nanoTime()
                    val m = briefs.assemble(BriefKind.MORNING, BriefContext(now, zone, d, includeLocal = true))
                    if (measured) morning += (System.nanoTime() - t0) / 1e6
                    now = d.atTime(21, 15).atZone(zone).toInstant().toEpochMilli()
                    t0 = System.nanoTime()
                    val b = briefs.assemble(BriefKind.NIGHT, BriefContext(now, zone, d, includeLocal = true))
                    if (measured) night += (System.nanoTime() - t0) / 1e6
                    // at the lock before the morning: both parts of the digest (the night of the same day, the morning of the next)
                    now = d.atTime(6, 0).atZone(zone).toInstant().toEpochMilli()
                    t0 = System.nanoTime()
                    val dg = maker.make(BriefSettings(), BriefPhrases.English, now, zone, { null })
                    if (measured) { digest += (System.nanoTime() - t0) / 1e6; lines += m.lines.size + b.lines.size }
                    assertTrue(m.lines.isNotEmpty() && b.lines.isNotEmpty() && dg?.morning != null, "$d has both briefs")
                    if (round == 0) for (l in m.lines) l.loopKind?.let { k -> kinds.merge(k.wire, 1, Int::plus) }
                }
            }
            // the loops the briefs listed include replies owed (the questions put to the owner)
            assertTrue((kinds[BriefLoopKind.REPLY_OWED.wire] ?: 0) > 0, "loops listed: $kinds")
            db.close()
            fun p95(t: List<Double>) = t.sorted()[(t.size * 95 / 100).coerceAtMost(t.size - 1)]
            fun median(t: List<Double>) = t.sorted()[t.size / 2]
            println(
                "Briefs, two years: ${days.size} days x $REPEAT, ${lines / morning.size} lines a day on average, loops listed $kinds; morning median ${"%.1f".format(median(morning))} ms, " +
                    "p95 ${"%.1f".format(p95(morning))} ms; night median ${"%.1f".format(median(night))} ms, p95 ${"%.1f".format(p95(night))} ms; " +
                    "digest (both) median ${"%.1f".format(median(digest))} ms, p95 ${"%.1f".format(p95(digest))} ms",
            )
            assertTrue(p95(morning) < LIMIT_MS, "morning brief p95 ${p95(morning)} ms: ${morning.sorted()}")
            assertTrue(p95(night) < LIMIT_MS, "night review p95 ${p95(night)} ms: ${night.sorted()}")
            assertTrue(p95(digest) < 2 * LIMIT_MS, "digest p95 ${p95(digest)} ms: ${digest.sorted()}")
        } finally {
            dir.deleteRecursively()
        }
    }

    private companion object {
        const val WARM_UP = 5
        const val DAYS = 14
        const val REPEAT = 3
        const val LIMIT_MS = 300.0
    }
}
