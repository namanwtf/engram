package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.JdbcSqlDb
import io.github.namanwtf.engram.core.JdbcSqlDb.Companion.dropSchemaSix
import io.github.namanwtf.engram.core.calls.CallLogRow
import io.github.namanwtf.engram.core.calls.CallRules
import io.github.namanwtf.engram.core.crypto.VaultKeys
import io.github.namanwtf.engram.core.db.Schema
import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.db.queryOne
import io.github.namanwtf.engram.core.extract.RuleExtractor
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.places.DetectedStay
import io.github.namanwtf.engram.core.search.HashingEmbedder
import java.nio.file.Files
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A database of schema 5, with data in it, moves to schema 6 (calls and places), keeps everything, and takes calls and stays after. */
class MigrationSixTest {
    @Test fun aPopulatedVersionFiveDatabaseGetsTheTablesOfCallsAndPlaces() {
        val file = Files.createTempFile("engram-v5", ".db").toFile()
        try {
            val keys = VaultKeys(VaultKeys.newMasterKey())
            val blobs = MemoryBlobStore()
            val zone = ZoneId.of("Asia/Kolkata")
            val t = 1_765_000_000_000L
            val old = JdbcSqlDb.migrated(file)
            val oldStore = MemoryStore(old, keys, blobs, HashingEmbedder(), RuleExtractor, { t }, zone).also { it.open() }
            val note = (oldStore.capture(NewCapture(CaptureSource.MANUAL, ItemKind.NOTE, "call Asha about the rent", "", createdAt = t)) as CaptureResult.Stored).itemId
            old.dropSchemaSix()
            old.execute("PRAGMA user_version = 5")
            assertTrue(runCatching { old.count("SELECT COUNT(*) FROM calls") }.isFailure, "really schema 5")
            old.close()

            val db = JdbcSqlDb(file)
            Schema.migrate(db)
            assertEquals(Schema.VERSION, db.queryOne("PRAGMA user_version") { it.getInt(0) })
            for (table in listOf("calls", "places", "stays")) assertEquals(0, db.count("SELECT COUNT(*) FROM $table"))
            // the time queries of the Day page read through an index
            val indexes = db.query("SELECT name FROM sqlite_master WHERE type = 'index'") { it.getString(0) }
            assertTrue(indexes.containsAll(listOf("calls_started", "stays_arrived", "stays_place")))
            val store = MemoryStore(db, keys, blobs, HashingEmbedder(), RuleExtractor, { t + 1000 }, zone).also { it.open() }
            assertEquals("call Asha about the rent", store.getItem(note)!!.text)
            store.consents.set(CallRules.CONSENT, true)
            store.consents.set(LocalSources.CONSENT_PLACES, true)
            store.capture(CallRules.capture(CallLogRow(1, "+91 98765 43210", "Asha", CallRules.TYPE_INCOMING, t, 60))!!)
            store.capture(store.local.capture(DetectedStay(28.6, 77.2, 20.0, t - 3_600_000, t, 4)))
            assertEquals(2, store.local.between(t - 7_200_000, t + 60_000).size)
            val plan = db.query("EXPLAIN QUERY PLAN SELECT item_id FROM calls WHERE started_at >= 1 AND started_at < 2") { it.getString(3) }.joinToString()
            assertTrue("calls_started" in plan, plan)
            Schema.migrate(db)
            db.close()
        } finally { file.delete() }
    }
}
