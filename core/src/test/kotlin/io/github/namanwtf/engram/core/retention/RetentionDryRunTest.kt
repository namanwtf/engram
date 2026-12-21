package io.github.namanwtf.engram.core.retention

import io.github.namanwtf.engram.core.link.Caller
import io.github.namanwtf.engram.core.link.CallerPackage
import io.github.namanwtf.engram.core.link.DataClass
import io.github.namanwtf.engram.core.link.LinkHandler
import io.github.namanwtf.engram.core.link.LinkHost
import io.github.namanwtf.engram.core.link.PinnedApp
import io.github.namanwtf.engram.core.link.SampleClient
import io.github.namanwtf.engram.core.link.TrustPolicy
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.store.MemoryStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** D427: this build only reports. A dry run counts what would go and changes nothing; a real delete is refused; the sweep only reports. */
class RetentionDryRunTest {
    @Test fun aDryRunCountsWhatWouldGoAndChangesNothing() {
        val r = RetentionFixture()
        val a = r.ready(daysAgo = 200.0)
        val b = r.ready(daysAgo = 120.0)
        val v = r.voice(daysAgo = 150.0)
        r.ready(daysAgo = 10.0) // too young
        val before = r.snapshot()
        val report = r.retention.dryRun(r.now)
        assertEquals(listOf(a, v, b), report.candidates.map { it.itemId })
        assertEquals(40_000L + 30_000 + 40_000, report.bytes)
        assertEquals(3, report.originals)
        assertEquals(40_000L * 3 + 30_000, report.heldBytes)
        assertTrue(report.dryRun)
        assertEquals(before, r.snapshot(), "no row, file, journal line or audit line changed")
        // as often as it is asked
        repeat(3) { assertEquals(report, r.retention.dryRun(r.now)) }
        assertEquals(before, r.snapshot())
        for (id in listOf(a, b, v)) assertTrue(r.store.getItem(id)!!.attachments.any { it.kind != "thumb" }, "its original is still there")
    }

    @Test fun aRealDeleteIsRefusedInThisBuild() {
        val r = RetentionFixture()
        r.ready()
        val plan = r.plan()
        assertEquals(1, plan.candidates.size)
        val before = r.snapshot()
        val e = assertFailsWith<IllegalArgumentException> { r.retention.run(plan, r.now, dryRun = false) }
        assertTrue("not turned on" in e.message.orEmpty())
        assertEquals(before, r.snapshot())
    }

    @Test fun anEmptyMemoryHasNothingToReport() {
        val r = RetentionFixture()
        val report = r.retention.dryRun(r.now)
        assertEquals(RetentionReport(emptyList(), 0, budgetUnmet = false, dryRun = true), report)
        assertEquals(0L, report.bytes)
        assertEquals(0, report.originals)
    }

    @Test fun theSweepOnlyReportsTheOrphansAJournalLeft() {
        val r = RetentionFixture()
        val id = r.ready()
        assertEquals(emptyList(), r.retention.sweep())
        val held = r.db.queryList("SELECT blob_name FROM attachments WHERE item_id = ? AND kind = 'image'", id).single()
        // a delete that crashed: one line whose row is gone (its file an orphan), one whose transaction rolled back (its row is there)
        r.db.execute("INSERT INTO meta(key, value) VALUES(?, ?)", listOf("${Retention.JOURNAL}gone1", "gone1"))
        r.db.execute("INSERT INTO meta(key, value) VALUES(?, ?)", listOf("${Retention.JOURNAL}$held", held))
        r.s.blobs.write("gone1", byteArrayOf(1, 2, 3).inputStream())
        val before = r.snapshot()
        assertEquals(listOf("gone1"), r.retention.sweep())
        assertEquals(listOf("gone1"), r.retention.sweep(dryRun = true))
        assertEquals(before, r.snapshot(), "nothing deleted, no journal line cleared")
        assertTrue(r.s.blobs.exists("gone1"))
        // a real sweep is refused too
        assertFailsWith<IllegalArgumentException> { r.retention.sweep(dryRun = false) }
        assertEquals(before, r.snapshot())
    }

    @Test fun theBlobStoreSaysWhetherAFileIsThere() {
        val r = RetentionFixture()
        val id = r.ready()
        val thumb = r.thumbBlob(id)
        assertTrue(r.s.blobs.exists(thumb))
        r.s.blobs.delete(thumb)
        assertTrue(!r.s.blobs.exists(thumb))
        assertEquals(setOf(RetentionCheck.PREVIEW), r.failing(id))
    }

    @Test fun cosmosLinkShowsNothingOfRetention() {
        val r = RetentionFixture()
        val cert = "ab".repeat(32)
        val trust = TrustPolicy(listOf(PinnedApp("valence", "io.github.namanwtf.valence", setOf(cert), DataClass.all.toSet())))
        val app = Caller(10001, listOf(CallerPackage("io.github.namanwtf.valence", setOf(cert))))
        val host = object : LinkHost {
            override fun store(): MemoryStore = r.store
            override fun enqueue(capture: NewCapture) = Unit
            override fun now() = r.now
        }
        val c = SampleClient("t") { LinkHandler(host, trust, "0.1.0").handle(it, app) }
        val id = r.ready(text = "a receipt from the plumber")
        val voice = r.voice(transcript = "call the plumber about the leak")
        val got = listOf(c.get(id).toString(), c.get(voice).toString())
        val found = c.searchAll("plumber").map { it.toString() }.sorted()
        assertEquals(2, found.size)
        assertEquals(2, r.retention.dryRun(r.now).candidates.size)
        assertEquals(got, listOf(c.get(id).toString(), c.get(voice).toString()), "memory.get reads the same, byte for byte")
        assertEquals(found, c.searchAll("plumber").map { it.toString() }.sorted(), "memory.search reads the same")
        for (o in got + found) assertTrue(listOf("retention", "original", "budget", "would").none { it in o.lowercase() }, o)
    }

    private fun io.github.namanwtf.engram.core.db.SqlDb.queryList(sql: String, vararg args: Any): List<String> = query(sql, args.toList()) { it.getString(0) }
}
