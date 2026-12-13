package io.github.namanwtf.engram.core.day

import io.github.namanwtf.engram.core.Timing
import io.github.namanwtf.engram.core.JdbcSqlDb
import io.github.namanwtf.engram.core.crypto.VaultKeys
import io.github.namanwtf.engram.core.extract.RuleExtractor
import io.github.namanwtf.engram.core.search.HashingEmbedder
import io.github.namanwtf.engram.core.store.MemoryBlobStore
import io.github.namanwtf.engram.core.store.MemoryStore
import java.io.File
import java.sql.Connection
import java.sql.DriverManager
import java.sql.PreparedStatement
import java.time.LocalDate
import java.time.ZoneId
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Two years of a plausible life in one memory (notifications about 150 a day, stays 6, calls 8, screenshots 15, calendar events 3, with
 * the event log, full-text rows, vectors, people and promises a real capture leaves), written in batches straight into the schema, then
 * any day assembled: half the days must take under [LIMIT_MS] and 95 % under twice that (D150), counted in the test thread's CPU time
 * ([Timing]) so that other builds on the machine do not fail it. Prints the measured times and the size of the database per year.
 */
class DayPerformanceTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val last = LocalDate.of(2026, 12, 12)
    private val first = last.minusDays(DAYS - 1L)

    @Test fun anyDayOfTwoYearsIsAssembledFast() {
        val dir = File.createTempFile("engram-days", "").also { it.delete(); it.mkdirs() }
        val file = File(dir, "memory.db")
        try {
            val started = System.nanoTime()
            JdbcSqlDb.migrated(file).close()
            val counts = DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}").use { generate(it) }
            val genS = (System.nanoTime() - started) / 1e9
            val bytes = file.length()

            val db = JdbcSqlDb(file)
            val now = last.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            // the vectors are not loaded (open() is not called): the Day page does not use them
            val store = MemoryStore(db, VaultKeys(VaultKeys.newMasterKey()), MemoryBlobStore(), HashingEmbedder(), RuleExtractor, { now }, zone)
            val days = DayAssembler(store)
            val rnd = Random(7)
            repeat(WARM_UP) { days.day(first.plusDays(rnd.nextLong(DAYS.toLong())), zone, now = now) }
            val picked = (listOf(first, first.plusDays(1), last) + List(MEASURED) { first.plusDays(rnd.nextLong(DAYS.toLong())) }).distinct()
            val times = ArrayList<Double>()
            var entries = 0
            for (d in picked) {
                val (day, ms) = Timing.ms { days.day(d, zone, now = now) }
                times += ms
                entries += day.entries.size
                assertTrue(day.entries.isNotEmpty() && day.summary.calls > 0, "$d is a full day")
            }
            // filtered to a person: the same reads, one more pass
            val person = days.day(last, zone, now = now).people.first().key
            val filteredMs = Timing.ms { days.day(last, zone, person = person, now = now) }.second
            db.close()

            val sorted = times.sorted()
            val median = sorted[sorted.size / 2]; val p95 = sorted[(sorted.size * 95 / 100).coerceAtMost(sorted.size - 1)]; val max = sorted.last()
            println(
                "Day page, two years ($DAYS days, ${counts.entries.joinToString { "${it.key} ${it.value}" }}): generated in ${"%.1f".format(genS)} s; " +
                    "database ${"%.1f".format(bytes / 1e6)} MB, ${"%.1f".format(bytes / 1e6 / (DAYS / 365.0))} MB per year; " +
                    "assembling a day (${Timing.kind} time, ${picked.size} days, ${entries / picked.size} entries each on average): median ${"%.1f".format(median)} ms, " +
                    "p95 ${"%.1f".format(p95)} ms, max ${"%.1f".format(max)} ms; filtered to one person ${"%.1f".format(filteredMs)} ms",
            )
            assertEquals(DAYS * NOTIFICATIONS, counts["notifications"])
            // CPU time and the median, so a busy build machine does not fail it; the 95th percentile has a looser bound. The reads by
            // the time indexes (DayStoreTest's plans) are the real guard; this catches a day that got many times slower
            assertTrue(median < LIMIT_MS, "half the days within ${"%.1f".format(median)} ms ${Timing.kind} (limit $LIMIT_MS ms): $sorted")
            assertTrue(p95 < LIMIT_MS * 2, "95 % of days within ${"%.1f".format(p95)} ms ${Timing.kind} (loose limit ${LIMIT_MS * 2} ms): $sorted")
        } finally {
            dir.deleteRecursively()
        }
    }

    /** Writes [DAYS] days of data in batches, as a real capture would leave them (minus the files of pictures, which are not in the database). */
    internal fun generate(c: Connection): Map<String, Int> {
        c.autoCommit = false
        val rnd = Random(42)
        val people = List(40) { "Person ${NAMES[it % NAMES.size]} ${it / NAMES.size}" }
        val apps = listOf("com.whatsapp", "com.slack", "com.google.android.gm", "org.telegram.messenger", "com.instagram.android", "in.amazon.mShop.android.shopping")
        val counts = LinkedHashMap<String, Int>()
        fun bump(k: String) { counts[k] = (counts[k] ?: 0) + 1 }

        c.prepareStatement("INSERT INTO entities(id, type, name, norm, created_at) VALUES(?,?,?,?,0)").use { st ->
            people.forEachIndexed { i, n -> st.set("e$i", "person", n, n.lowercase()); st.addBatch() }
            st.executeBatch()
        }
        c.prepareStatement("INSERT INTO places(id, name, label, lat, lon, radius_m, state, created_at, updated_at) VALUES(?,?,?,?,?,?,'named',0,0)").use { st ->
            for ((id, p) in PLACES) { st.set(id, p.first, p.first.lowercase(), p.second, p.third, 200.0); st.addBatch() }
            st.executeBatch()
        }
        val item = c.prepareStatement(
            "INSERT INTO items(rid, id, kind, source, created_at, updated_at, title, text, due_at, sensitivity, direction, sender, app, thread, event_id, state, source_key, source_hash, auto_title, auto_summary, gist_v) " +
                "VALUES(?,?,?,?,?,?,?,?,?,'personal',?,?,?,?,?,'active',?,?,?,?,1)",
        )
        val event = c.prepareStatement("INSERT INTO events(id, ts, source, kind, sensitivity, consent, app, item_id) VALUES(?,?,?,'capture','personal',?,?,?)")
        val fts = c.prepareStatement("INSERT INTO items_fts(rowid, title, text, extra) VALUES(?,?,?,?)")
        val vec = c.prepareStatement("INSERT INTO embeddings(item_id, model_id, dim, vec) VALUES(?,'hash-ngram-v1-256',256,?)")
        val link = c.prepareStatement("INSERT INTO links(id, src_type, src_id, rel, dst_type, dst_id, confidence, item_id, how, created_at) VALUES(?,'item',?,'mentions','entity',?,0.95,?,'sender',0)")
        val att = c.prepareStatement("INSERT INTO attachments(id, item_id, kind, mime, size, blob_name, wrapped_key, created_at) VALUES(?,?,'image','image/png',?,?,?,?)")
        val call = c.prepareStatement("INSERT INTO calls(item_id, number, name, type, started_at, duration_s, presentation) VALUES(?,?,?,?,?,?,'')")
        val stay = c.prepareStatement("INSERT INTO stays(item_id, lat, lon, accuracy_m, arrived_at, left_at, place_id) VALUES(?,?,?,20,?,?,?)")
        val fact = c.prepareStatement("INSERT INTO extractions(id, item_id, kind, value, span_start, span_end, confidence, extractor, epoch_ms, attrs, created_at) VALUES(?,?,'booking',?,0,0,1,'source:calendar',?,?,0)")
        val promise = c.prepareStatement("INSERT INTO commitments(id, item_id, direction, entity_id, what, due_at, confidence, created_at) VALUES(?,?,'mine',?,?,?,0.8,0)")
        val statements = listOf(item, event, fts, vec, link, att, call, stay, fact, promise)
        var rid = 0L
        val wrapped = ByteArray(60) { it.toByte() }

        fun addItem(kind: String, source: String, at: Long, title: String, text: String, sender: String? = null, app: String? = null, due: Long? = null,
                    key: String? = null, local: Boolean = false): String {
            rid++
            val id = "i$rid"
            item.set(rid, id, kind, source, at, at, title, text, due, if (sender != null) "incoming" else "self", sender, app, sender, "ev$rid", key, key?.hashCode()?.toString(),
                if (local) "" else title.take(40), if (local) "" else text.take(80))
            item.addBatch()
            event.set("ev$rid", at, source, "consent:$source@0", app, id); event.addBatch()
            fts.set(rid, title, text, sender ?: ""); fts.addBatch()
            if (!local) { vec.set(id, ByteArray(1024) { (rid + it).toByte() }); vec.addBatch() }
            return id
        }

        var day = first
        var homeFrom = first.atStartOfDay(zone).toInstant().toEpochMilli() - 3 * HOUR
        while (!day.isAfter(last)) {
            val base = day.atStartOfDay(zone).toInstant().toEpochMilli()
            fun at(h: Double) = base + (h * HOUR).toLong()
            // stays: home overnight, work, lunch somewhere unnamed, work, a stop on the way, the gym or an errand, then home until the next morning
            val leave = at(8.0 + rnd.nextDouble())
            val plan = listOf(
                Triple("home", homeFrom, leave),
                Triple("work", leave + 25 * MIN, at(13.0)),
                Triple(null, at(13.1), at(13.1) + (30 + rnd.nextInt(30)) * MIN),
                Triple("work", at(14.1), at(17.5 + rnd.nextDouble() / 2)),
                Triple(null, at(18.2), at(18.6)),
                Triple(if (rnd.nextBoolean()) "gym" else null, at(19.0), at(20.0)),
            )
            for ((place, from, to) in plan) addStay(place, from, to, rnd, stay, ::addItem).also { bump("stays") }
            homeFrom = at(20.5)
            // calls
            repeat(CALLS) {
                val t = at(8.0 + rnd.nextDouble() * 14)
                val type = listOf("outgoing", "incoming", "incoming", "missed")[rnd.nextInt(4)]
                val name = if (rnd.nextInt(5) == 0) null else people[rnd.nextInt(people.size)]
                val id = addItem("call", "call_log", t, "", listOfNotNull(name, "+91 98765 ${10000 + rnd.nextInt(89999)}").joinToString(" "), key = "call:$rid:$t", local = true)
                call.set(id, "+91 98765 4321", name, type, t, if (type == "missed") 0L else rnd.nextLong(20, 1200)); call.addBatch(); bump("calls")
            }
            // notifications, each with its sender in the people graph
            repeat(NOTIFICATIONS) {
                val t = at(7.0 + rnd.nextDouble() * 16.9)
                val who = rnd.nextInt(people.size)
                val app = apps[rnd.nextInt(apps.size)]
                val id = addItem("message", "notification", t, people[who], MESSAGES[rnd.nextInt(MESSAGES.size)], sender = people[who], app = app, key = "notification:$app:$rid")
                link.set("l$rid", id, "e$who", id); link.addBatch(); bump("notifications")
                if (it == 0) { promise.set("c$rid", id, "e$who", "send the report", t + DAY); promise.addBatch(); bump("promises") }
            }
            // screenshots, each with its picture's row (the file itself is outside the database)
            repeat(SCREENSHOTS) {
                val t = at(8.0 + rnd.nextDouble() * 15)
                val id = addItem("screenshot", "screenshot", t, "Screenshot", "Order #${rnd.nextInt(100000)} delivered by Friday, total Rs ${rnd.nextInt(5000)}")
                att.set("a$rid", id, 200_000L + rnd.nextInt(800_000), "b$rid", wrapped, t); att.addBatch(); bump("screenshots")
            }
            // calendar events, imported weeks before, placed by their start
            repeat(EVENTS) { n ->
                val start = at(9.5 + n * 3 + rnd.nextDouble())
                val a = rnd.nextInt(people.size); val b = (a + 1 + rnd.nextInt(people.size - 1)) % people.size
                val id = addItem("event", "calendar", base - 20 * DAY, "Meeting $n", "Meeting $n with ${people[a]} and ${people[b]}", due = start, key = "calendar:1:$rid:$start")
                fact.set("x$rid", id, "Meeting $n", start, """{"type":"event","start":"$start","end":"${start + HOUR}","allDay":"false","calendar":"1","attendees":"${people[a]}; ${people[b]}"}""")
                fact.addBatch()
                link.set("la$rid", id, "e$a", id); link.addBatch(); link.set("lb$rid", id, "e$b", id); link.addBatch()
                bump("events")
            }
            if (day.dayOfMonth == 1) { statements.forEach { it.executeBatch() }; c.commit() }
            day = day.plusDays(1)
        }
        addStay("home", homeFrom, last.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(), rnd, stay, ::addItem)
        statements.forEach { it.executeBatch(); it.close() }
        c.commit()
        return counts
    }

    private fun addStay(place: String?, from: Long, to: Long, rnd: Random, stay: PreparedStatement, addItem: (String, String, Long, String, String, String?, String?, Long?, String?, Boolean) -> String) {
        val p = place?.let { PLACES.getValue(it) }
        val lat = p?.second ?: (28.55 + rnd.nextDouble() * 0.1); val lon = p?.third ?: (77.15 + rnd.nextDouble() * 0.1)
        val id = addItem("stay", "places", from, "", p?.first ?: "", null, null, null, "stay:$from", true)
        stay.set(id, lat, lon, from, to, place); stay.addBatch()
    }

    private fun PreparedStatement.set(vararg args: Any?) {
        args.forEachIndexed { i, a ->
            when (a) {
                null -> setObject(i + 1, null)
                is Int -> setLong(i + 1, a.toLong())
                is Long -> setLong(i + 1, a)
                is Double -> setDouble(i + 1, a)
                is String -> setString(i + 1, a)
                is ByteArray -> setBytes(i + 1, a)
                else -> error("unsupported ${a::class}")
            }
        }
    }

    private companion object {
        const val DAYS = 730
        const val NOTIFICATIONS = 150
        const val CALLS = 8
        const val SCREENSHOTS = 15
        const val EVENTS = 3
        const val WARM_UP = 10
        const val MEASURED = 60
        /** The limit asked for on CI (D150). Measured times are printed with every run. */
        const val LIMIT_MS = 150.0
        const val MIN = 60_000L
        const val HOUR = 3_600_000L
        const val DAY = 24 * HOUR
        val PLACES = mapOf("home" to Triple("Home", 28.6139, 77.2090), "work" to Triple("Work", 28.6339, 77.2190), "gym" to Triple("Gym", 28.6239, 77.2290))
        val NAMES = listOf("Asha", "Ravi", "Meera", "Arjun", "Priya", "Kabir", "Neha", "Vikram", "Sana", "Rohan")
        val MESSAGES = listOf(
            "Are we still on for lunch tomorrow?", "kal milte hain office mein", "Sent you the deck, please check", "Your OTP is 482913, do not share",
            "मैं शाम को फोन करूँगा", "Reminder: rent due on the 5th", "Can you call me back?", "Order shipped, arriving Thursday",
        )
    }
}
