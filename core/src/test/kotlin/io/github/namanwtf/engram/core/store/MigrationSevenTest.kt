package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.JdbcSqlDb
import io.github.namanwtf.engram.core.JdbcSqlDb.Companion.dropSchemaSeven
import io.github.namanwtf.engram.core.crypto.VaultKeys
import io.github.namanwtf.engram.core.db.Schema
import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.db.queryOne
import io.github.namanwtf.engram.core.extract.RuleExtractor
import io.github.namanwtf.engram.core.matters.Candidates
import io.github.namanwtf.engram.core.matters.Label
import io.github.namanwtf.engram.core.matters.Signal
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.search.HashingEmbedder
import java.nio.file.Files
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A database of schema 6, with data in it, moves to schema 7 (what matters, D170), keeps everything, and takes what matters after. */
class MigrationSevenTest {
    @Test fun aPopulatedVersionSixDatabaseGetsTheTablesOfWhatMatters() {
        val file = Files.createTempFile("engram-v6", ".db").toFile()
        try {
            val keys = VaultKeys(VaultKeys.newMasterKey())
            val blobs = MemoryBlobStore()
            val zone = ZoneId.of("Asia/Kolkata")
            val t = 1_765_000_000_000L
            val old = JdbcSqlDb.migrated(file)
            val oldStore = MemoryStore(old, keys, blobs, HashingEmbedder(), RuleExtractor, { t }, zone).also { it.open() }
            val note = (oldStore.capture(NewCapture(CaptureSource.MANUAL, ItemKind.NOTE, "visa papers for Asha on Friday", "", createdAt = t)) as CaptureResult.Stored).itemId
            old.dropSchemaSeven()
            old.execute("PRAGMA user_version = 6")
            assertTrue(runCatching { old.count("SELECT COUNT(*) FROM matters") }.isFailure, "really schema 6")
            assertEquals(0L, old.count("SELECT COUNT(*) FROM calls"), "schema 6 has its calls table")
            old.close()

            val db = JdbcSqlDb(file)
            Schema.migrate(db)
            assertEquals(Schema.VERSION, db.queryOne("PRAGMA user_version") { it.getInt(0) })
            for (table in listOf("matters", "feedback")) assertEquals(0, db.count("SELECT COUNT(*) FROM $table"))
            val store = MemoryStore(db, keys, blobs, HashingEmbedder(), RuleExtractor, { t + 1000 }, zone).also { it.open() }
            assertEquals("visa papers for Asha on Friday", store.getItem(note)!!.text)
            // and what matters can be kept from now on
            assertTrue(store.matters.addGoal("Visa application") != null)
            store.matters.setItemLabel(note, Label.WORK)
            store.matters.record(Candidates.ofItem(store.getItem(note)!!), Signal.MORE)
            assertEquals(2L, db.count("SELECT COUNT(*) FROM matters"))
            assertEquals(1, store.matters.events().size)
            Schema.migrate(db) // again: nothing to do
            assertEquals(Schema.VERSION, db.queryOne("PRAGMA user_version") { it.getInt(0) })
            db.close()
        } finally { file.delete() }
    }
}
