package io.github.namanwtf.engram.core.shots

import io.github.namanwtf.engram.core.JdbcSqlDb
import io.github.namanwtf.engram.core.JdbcSqlDb.Companion.dropSchemaEight
import io.github.namanwtf.engram.core.crypto.VaultKeys
import io.github.namanwtf.engram.core.db.Schema
import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.db.queryOne
import io.github.namanwtf.engram.core.extract.RuleExtractor
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewAttachment
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.search.HashingEmbedder
import io.github.namanwtf.engram.core.store.CaptureResult
import io.github.namanwtf.engram.core.store.LegacyRows
import io.github.namanwtf.engram.core.store.MemoryBlobStore
import io.github.namanwtf.engram.core.store.MemoryStore
import java.nio.file.Files
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A database of schema 7 (with what matters to the person) and screenshots in it gets the image states and indexes of D190 to D195, and its old screenshots are offered. */
class ShotsMigrationTest {
    @Test fun aVersionSevenDatabaseWithScreenshotsGetsImageStates() {
        val file = Files.createTempFile("engram-v7-shots", ".db").toFile()
        try {
            val keys = VaultKeys(VaultKeys.newMasterKey())
            val blobs = MemoryBlobStore()
            val zone = ZoneId.of("Asia/Kolkata")
            val t = 1_765_000_000_000L
            val old = JdbcSqlDb.migrated(file)
            val oldStore = MemoryStore(old, keys, blobs, HashingEmbedder(), RuleExtractor, { t }, zone).also { it.open() }
            oldStore.consents.set(CaptureSource.SCREENSHOT.wire, true)
            val shot = (oldStore.capture(NewCapture(CaptureSource.SCREENSHOT, ItemKind.SCREENSHOT, "", "", createdAt = t,
                attachments = listOf(NewAttachment("image", "image/png", ByteArray(5_000) { it.toByte() })))) as CaptureResult.Stored).itemId
            val image = oldStore.getItem(shot)!!.attachments.single().id
            check(oldStore.setImageText(shot, image, "Order delivered", 0.9f, "ocr"))
            // what matters to the person (schema 7) is there and stays (dormant since D421, kept for a restore and a forget)
            val legacy = LegacyRows(old) { t }
            val goal = legacy.goal("Move to Pune by March")
            legacy.person("Asha Sharma")
            old.dropSchemaEight()
            old.execute("PRAGMA user_version = 7")
            assertTrue(runCatching { old.count("SELECT COUNT(*) FROM image_expiry") }.isFailure, "really schema 7")
            old.close()

            val db = JdbcSqlDb(file)
            Schema.migrate(db)
            assertEquals(Schema.VERSION, db.queryOne("PRAGMA user_version") { it.getInt(0) })
            assertEquals(0, db.count("SELECT COUNT(*) FROM image_expiry"))
            val indexes = db.query("SELECT name FROM sqlite_master WHERE type = 'index'") { it.getString(0) }
            assertTrue(indexes.containsAll(listOf("jobs_kind_state", "items_source_created")))
            assertTrue("items_source" !in indexes, "the index on source alone goes: $indexes")
            val store = MemoryStore(db, keys, blobs, HashingEmbedder(), RuleExtractor, { t + 40 * DAY }, zone).also { it.open() }
            assertEquals(listOf(goal), db.query("SELECT id FROM matters WHERE kind = 'goal'") { it.getString(0) })
            assertEquals(listOf("Asha Sharma"), db.query("SELECT name FROM matters WHERE kind = 'person'") { it.getString(0) })
            // an old screenshot without a preview yet: not offered until the app has made one (while charging, or as the review opens)
            assertEquals(listOf(shot to image), ShotPreviews(store).missing(10))
            assertEquals(emptyList(), ExpiryCandidates(store).list().map { it.itemId })
            assertEquals(listOf(shot to image), ExpiryCandidates(store).needingPreview(limit = 10))
            assertTrue(ShotPreviews(store).add(shot, "image/webp", ByteArray(2_000) { 1 }))
            assertEquals(listOf(shot), ExpiryCandidates(store).list().map { it.itemId })
            assertEquals(listOf(shot), ImageExpiry(store).remove(listOf(shot)))
            assertEquals("Order delivered", store.recognizedText(shot).single().text)
            Schema.migrate(db)
            db.close()
        } finally { file.delete() }
    }

    /** The same from a database built by the first seven migrations themselves, as the build of schema 7 left it, not one cut back. */
    @Test fun aDatabaseBuiltBySevenMigrationsGetsSchemaEight() {
        val file = Files.createTempFile("engram-true-v7", ".db").toFile()
        try {
            val keys = VaultKeys(VaultKeys.newMasterKey())
            val blobs = MemoryBlobStore()
            val zone = ZoneId.of("Asia/Kolkata")
            val t = 1_765_000_000_000L
            val old = JdbcSqlDb(file)
            Schema.MIGRATIONS.take(7).forEachIndexed { v, script ->
                old.transaction { old.executeScript(script); old.execute("PRAGMA user_version = ${v + 1}") }
            }
            assertTrue(runCatching { old.count("SELECT COUNT(*) FROM image_expiry") }.isFailure, "really schema 7")
            assertTrue("items_source" in old.query("SELECT name FROM sqlite_master WHERE type = 'index'") { it.getString(0) })
            // this build's store reads Atom's digests and who wrote a commitment (schema 10) when it analyses an item, and a note's pin
            // (schema 11), its type (schema 13) and where it came from (schema 14) when it reads one: stand-ins while the old data is written, dropped again before the
            // migrations make the real ones
            old.execute("CREATE TABLE digests(item_id TEXT PRIMARY KEY, summary TEXT, title TEXT, engine TEXT, model TEXT, input_hash TEXT, template_v INTEGER, created_at INTEGER)")
            old.execute("ALTER TABLE commitments ADD COLUMN origin TEXT NOT NULL DEFAULT 'rules'")
            old.execute("ALTER TABLE items ADD COLUMN pinned INTEGER NOT NULL DEFAULT 0")
            old.execute("ALTER TABLE items ADD COLUMN type TEXT NOT NULL DEFAULT 'note'")
            old.execute("ALTER TABLE items ADD COLUMN type_by TEXT NOT NULL DEFAULT 'capture'")
            old.execute("CREATE TABLE origins(item_id TEXT PRIMARY KEY, kind TEXT, url TEXT, app TEXT, location TEXT, label TEXT, at INTEGER, how TEXT)")
            val oldStore = MemoryStore(old, keys, blobs, HashingEmbedder(), RuleExtractor, { t }, zone).also { it.open() }
            oldStore.consents.set(CaptureSource.SCREENSHOT.wire, true)
            val shot = (oldStore.capture(NewCapture(CaptureSource.SCREENSHOT, ItemKind.SCREENSHOT, "", "", createdAt = t,
                attachments = listOf(NewAttachment("image", "image/png", ByteArray(5_000) { it.toByte() })))) as CaptureResult.Stored).itemId
            val image = oldStore.getItem(shot)!!.attachments.single().id
            check(oldStore.setImageText(shot, image, "Visa application form, page 2", 0.9f, "ocr"))
            val other = (oldStore.capture(NewCapture(CaptureSource.SCREENSHOT, ItemKind.SCREENSHOT, "", "", createdAt = t + 1,
                attachments = listOf(NewAttachment("image", "image/png", ByteArray(5_000) { 2 })))) as CaptureResult.Stored).itemId
            check(oldStore.setImageText(other, oldStore.getItem(other)!!.attachments.single().id, "Order delivered", 0.9f, "ocr"))
            val goal = LegacyRows(old) { t }.goal("Visa application")
            old.execute("DROP TABLE digests")
            old.execute("ALTER TABLE commitments DROP COLUMN origin")
            old.execute("ALTER TABLE items DROP COLUMN pinned")
            for (c in listOf("type_by", "type")) old.execute("ALTER TABLE items DROP COLUMN $c")
            old.execute("DROP TABLE origins")
            old.close()

            val db = JdbcSqlDb(file)
            assertEquals(null, Schema.migrate(db))
            assertEquals(Schema.VERSION, db.queryOne("PRAGMA user_version") { it.getInt(0) })
            val indexes = db.query("SELECT name FROM sqlite_master WHERE type = 'index'") { it.getString(0) }
            assertTrue(indexes.containsAll(listOf("jobs_kind_state", "items_source_created", "items_due")), indexes.toString())
            assertTrue("items_source" !in indexes, indexes.toString())
            val store = MemoryStore(db, keys, blobs, HashingEmbedder(), RuleExtractor, { t + 40 * DAY }, zone).also { it.open() }
            for (id in listOf(shot, other)) assertTrue(ShotPreviews(store).add(id, "image/webp", ByteArray(2_000) { 1 }))
            // the goal of schema 7 stays, dormant: since D421 it no longer keeps its screenshot, so both are offered; an image goes, its text stays
            assertEquals(listOf(goal), db.query("SELECT id FROM matters WHERE kind = 'goal'") { it.getString(0) })
            assertEquals(setOf(shot, other), ExpiryCandidates(store).list().map { it.itemId }.toSet())
            assertEquals(listOf(other), ImageExpiry(store).remove(listOf(other)))
            assertEquals("Order delivered", store.recognizedText(other).single().text)
            db.close()
        } finally { file.delete() }
    }
}
