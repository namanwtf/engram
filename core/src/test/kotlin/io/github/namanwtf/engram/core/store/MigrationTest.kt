package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.JdbcSqlDb
import io.github.namanwtf.engram.core.JdbcSqlDb.Companion.dropSchemaFive
import io.github.namanwtf.engram.core.crypto.VaultKeys
import io.github.namanwtf.engram.core.db.Schema
import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.db.queryOne
import io.github.namanwtf.engram.core.extract.GistRules
import io.github.namanwtf.engram.core.extract.RuleExtractor
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewAttachment
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.model.TranscriptWrite
import io.github.namanwtf.engram.core.model.UserState
import io.github.namanwtf.engram.core.search.HashingEmbedder
import io.github.namanwtf.engram.core.voice.VoiceFormat
import io.github.namanwtf.engram.core.voice.Wav
import java.nio.file.Files
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Databases made by earlier releases (schema 1 to 4, with data in them) open with this build and keep everything. */
class MigrationTest {
    @Test fun aPopulatedVersionOneDatabaseMovesToTheCurrentVersion() {
        val db = JdbcSqlDb()
        db.transaction {
            db.executeScript(Schema.MIGRATIONS[0])
            db.execute("PRAGMA user_version = 1")
        }
        // what the first release wrote: a consent, an event, an item and its full-text row (by hand: this build's store writes the
        // current schema), and a voice note without a transcript
        db.execute("INSERT INTO capture_consents(source, enabled, updated_at) VALUES('calendar', 1, 1000)")
        db.execute("INSERT INTO events(id, ts, source, kind, sensitivity, consent, item_id) VALUES('e1', 1000, 'manual', 'capture', 'personal', 'consent:manual@0', 'i1')")
        db.execute("INSERT INTO items(id, kind, source, created_at, updated_at, title, text, sensitivity, event_id) VALUES('i1', 'note', 'manual', 1000, 1000, '', 'the old note', 'personal', 'e1')")
        db.execute("INSERT INTO items_fts(rowid, title, text, extra) SELECT rid, title, text, '' FROM items WHERE id = 'i1'")
        db.execute("INSERT INTO events(id, ts, source, kind, sensitivity, consent, item_id) VALUES('e2', 1000, 'voice', 'capture', 'personal', 'consent:voice@0', 'v1')")
        db.execute("INSERT INTO items(id, kind, source, created_at, updated_at, title, text, sensitivity, event_id) VALUES('v1', 'voice', 'voice', 1000, 1000, '', '', 'personal', 'e2')")
        db.execute("INSERT INTO items_fts(rowid, title, text, extra) SELECT rid, title, text, '' FROM items WHERE id = 'v1'")
        val note = "i1"
        assertEquals(1, db.queryOne("PRAGMA user_version") { it.getInt(0) })
        check(runCatching { db.query("SELECT source_key FROM items") { 0 } }.isFailure) { "really schema 1" }
        val keys = VaultKeys(VaultKeys.newMasterKey())

        Schema.migrate(db)
        assertEquals(Schema.VERSION, db.queryOne("PRAGMA user_version") { it.getInt(0) })
        val store = MemoryStore(db, keys, MemoryBlobStore()).also { it.open() }
        val old = store.getItem(note)!!
        assertEquals("the old note", old.text)
        assertNull(db.queryOne("SELECT source_key FROM items WHERE id = ?", listOf(note)) { it.getStringOrNull(0) })
        assertEquals(0, db.count("SELECT COUNT(*) FROM source_tombstones"))
        assertEquals(0, db.count("SELECT COUNT(*) FROM transcripts"))
        assertEquals(1, db.count("SELECT COUNT(*) FROM items_fts WHERE items_fts MATCH 'old'"))
        // the consent survived and the new columns work
        assertEquals(true, store.consents.isEnabled("calendar"))
        store.consents.set("calendar:1", true)
        val i = CalendarInstance("1", 5, 2_000_000L, 2_100_000L, false, "Standup")
        assertIs<CaptureResult.Stored>(store.capture(CalendarMapping.toCapture(i, 3_000L, store.zone)))
        assertEquals(CaptureResult.Change.UNCHANGED, (store.capture(CalendarMapping.toCapture(i, 3_000L, store.zone)) as CaptureResult.Stored).change)
        // and so does the transcripts table: the old voice note's words, written by the person, are recorded as theirs
        store.updateItem("v1", text = "call the plumber")
        assertEquals(UserState.CORRECTED, store.transcriptOf("v1")!!.userState)
        // migrating again does nothing
        Schema.migrate(db)
        assertEquals(3, db.count("SELECT COUNT(*) FROM items"))
        assertEquals(1, db.count("SELECT COUNT(*) FROM transcripts"))
    }

    /** A memory made by the release before voice notes (schema 2) opens with everything in it, and voice notes then work on it. */
    @Test fun aPopulatedVersionTwoDatabaseMovesToTheCurrentVersion() {
        val file = Files.createTempFile("engram-v2", ".db").toFile()
        try {
            val keys = VaultKeys(VaultKeys.newMasterKey())
            val blobs = MemoryBlobStore()
            val zone = ZoneId.of("Asia/Kolkata")
            val wav = Wav.encode(ShortArray(8_000) { (it % 100).toShort() })
            // the old build wrote with this build's store (which reads every current table), then the tables of the later steps are
            // dropped: what is left is the first two steps
            val old = JdbcSqlDb.migrated(file)
            val oldStore = MemoryStore(old, keys, blobs, HashingEmbedder(), RuleExtractor, { 1_700_000_000_000L }, zone).also { it.open() }
            val note = (oldStore.capture(NewCapture(CaptureSource.MANUAL, ItemKind.NOTE, "pay the electricity bill on friday", createdAt = 1_700_000_000_000L)) as CaptureResult.Stored).itemId
            oldStore.consents.set("calendar", true); oldStore.consents.set("calendar:1", true)
            val event = (oldStore.capture(CalendarMapping.toCapture(CalendarInstance("1", 7, 2_000_000L, 2_100_000L, false, "Dentist"), 3_000L, zone)) as CaptureResult.Stored).itemId
            oldStore.consents.set("voice", true)
            // a voice note kept without a transcript
            val voice = (oldStore.capture(NewCapture(CaptureSource.VOICE, ItemKind.VOICE, "", createdAt = 1_700_000_000_000L,
                attachments = listOf(NewAttachment(VoiceFormat.ATTACHMENT_KIND, VoiceFormat.MIME, wav)))) as CaptureResult.Stored).itemId
            old.dropSchemaFive()
            old.execute("DROP TABLE recognized_text")
            old.execute("DROP TABLE transcripts")
            old.execute("PRAGMA user_version = 2")
            check(runCatching { old.query("SELECT 1 FROM transcripts") { 0 } }.isFailure) { "really schema 2" }
            old.close()

            val db = JdbcSqlDb(file)
            Schema.migrate(db)
            assertEquals(Schema.VERSION, db.queryOne("PRAGMA user_version") { it.getInt(0) })
            assertEquals(0, db.count("SELECT COUNT(*) FROM transcripts"))
            assertEquals(0, db.count("SELECT COUNT(*) FROM recognized_text"))
            val store = MemoryStore(db, keys, blobs, HashingEmbedder(), RuleExtractor, { 1_700_000_100_000L }, zone).also { it.open() }
            assertEquals("pay the electricity bill on friday", store.getItem(note)!!.text)
            assertTrue(store.search.search("electricity").any { it.item.id == note })
            assertEquals("Dentist", store.getItem(event)!!.title)
            assertTrue(db.queryOne("SELECT source_key FROM items WHERE id = ?", listOf(event)) { it.getStringOrNull(0) } != null, "schema 2's columns kept")
            val att = store.getItem(voice)!!.attachments.single()
            assertContentEquals(wav, store.readAttachment(att.id))
            assertEquals("pending", store.jobState(voice, "transcribe"))
            assertEquals(TranscriptWrite.STORED, store.setTranscript(voice, att.id, "call the electrician", "speech-whisper-tiny", "en", 0.7f))
            assertTrue(store.search.search("electrician").any { it.item.id == voice })
            // migrating again is a no-op
            Schema.migrate(db)
            assertEquals(1, db.count("SELECT COUNT(*) FROM transcripts"))
            db.close()
        } finally { file.delete() }
    }

    /**
     * A memory made by the release with voice notes but before OCR (schema 3) opens with its notes, transcripts and queued picture
     * readings, gains the table for text read from pictures, and forgetting still reaches every table.
     */
    @Test fun aPopulatedVersionThreeDatabaseWithATranscriptMovesToTheCurrentVersion() {
        val file = Files.createTempFile("engram-v3", ".db").toFile()
        try {
            val keys = VaultKeys(VaultKeys.newMasterKey())
            val blobs = MemoryBlobStore()
            val zone = ZoneId.of("Asia/Kolkata")
            val wav = Wav.encode(ShortArray(8_000) { (it % 100).toShort() })
            val png = listOf(NewAttachment("image", "image/png", ByteArray(3000) { 3 }))
            val old = JdbcSqlDb.migrated(file)
            val oldStore = MemoryStore(old, keys, blobs, HashingEmbedder(), RuleExtractor, { 1_700_000_000_000L }, zone).also { it.open() }
            val note = (oldStore.capture(NewCapture(CaptureSource.MANUAL, ItemKind.NOTE, "pay the electricity bill on friday", createdAt = 1_700_000_000_000L)) as CaptureResult.Stored).itemId
            oldStore.consents.set("voice", true)
            val voice = (oldStore.capture(NewCapture(CaptureSource.VOICE, ItemKind.VOICE, "", createdAt = 1_700_000_000_000L,
                attachments = listOf(NewAttachment(VoiceFormat.ATTACHMENT_KIND, VoiceFormat.MIME, wav)))) as CaptureResult.Stored).itemId
            val audio = oldStore.getItem(voice)!!.attachments.single().id
            assertEquals(TranscriptWrite.STORED, oldStore.setTranscript(voice, audio, "call the electrician", "speech-whisper-tiny", "en", 0.7f))
            oldStore.consents.set(CaptureSource.SCREENSHOT.wire, true)
            val shot = (oldStore.capture(NewCapture(CaptureSource.SCREENSHOT, ItemKind.SCREENSHOT, "", createdAt = 1_700_000_000_000L, attachments = png)) as CaptureResult.Stored).itemId
            // make it what the voice release left: its three steps, without the OCR table
            old.dropSchemaFive()
            old.execute("DROP TABLE recognized_text")
            old.execute("PRAGMA user_version = 3")
            check(runCatching { old.query("SELECT 1 FROM recognized_text") { 0 } }.isFailure) { "really schema 3" }
            old.close()

            val db = JdbcSqlDb(file)
            Schema.migrate(db)
            assertEquals(Schema.VERSION, db.queryOne("PRAGMA user_version") { it.getInt(0) })
            assertEquals(0, db.count("SELECT COUNT(*) FROM recognized_text"))
            val store = MemoryStore(db, keys, blobs, HashingEmbedder(), RuleExtractor, { 1_700_000_100_000L }, zone).also { it.open() }
            assertEquals("pay the electricity bill on friday", store.getItem(note)!!.text)
            // the transcript, its record and the audio are all still there
            assertEquals("call the electrician", store.getItem(voice)!!.text)
            val t = store.transcriptOf(voice)!!
            assertEquals("speech-whisper-tiny", t.modelId)
            assertEquals(UserState.AUTO, t.userState)
            assertContentEquals(wav, store.readAttachment(audio))
            assertTrue(store.search.search("electrician").any { it.item.id == voice })
            // the screenshot's queued reading survives, and the new table takes its text
            assertEquals(listOf(shot to "ocr"), store.pendingJobs("ocr"))
            assertTrue(store.setImageText(shot, store.getItem(shot)!!.attachments.single().id, "quokkaticket PNR XYZ123", 0.8f, "ocr-rec-latin-ppocrv4"))
            assertEquals(shot, store.search.search("quokkaticket").single().item.id)
            // forgetting reaches the old table and the new one
            store.forgetter.forgetItem(voice)
            store.forgetter.forgetItem(shot)
            assertEquals(0, db.count("SELECT COUNT(*) FROM transcripts"))
            assertEquals(0, db.count("SELECT COUNT(*) FROM recognized_text"))
            assertTrue(store.search.search("quokkaticket").isEmpty())
            // migrating again is a no-op
            Schema.migrate(db)
            assertEquals(1, db.count("SELECT COUNT(*) FROM items"))
            db.close()
        } finally { file.delete() }
    }
    @Test fun aPopulatedVersionFourDatabaseGetsTitlesAndKeepsEverything() {
        val file = Files.createTempFile("engram-v4", ".db").toFile()
        try {
            val keys = VaultKeys(VaultKeys.newMasterKey())
            val blobs = MemoryBlobStore()
            val zone = ZoneId.of("Asia/Kolkata")
            val old = JdbcSqlDb.migrated(file)
            val oldStore = MemoryStore(old, keys, blobs, HashingEmbedder(), RuleExtractor, { 1_700_000_000_000L }, zone).also { it.open() }
            val note = (oldStore.capture(NewCapture(CaptureSource.MANUAL, ItemKind.NOTE, "- pay the electricity bill\nbefore the weekend", "My title", createdAt = 1_700_000_000_000L)) as CaptureResult.Stored).itemId
            old.dropSchemaFive()
            old.execute("PRAGMA user_version = 4")
            old.close()

            val db = JdbcSqlDb(file)
            Schema.migrate(db)
            assertEquals(Schema.VERSION, db.queryOne("PRAGMA user_version") { it.getInt(0) })
            assertEquals(1, db.count("SELECT COUNT(*) FROM items WHERE gist_v = 0 AND auto_title = '' AND summary IS NULL"), "new columns start empty")
            val store = MemoryStore(db, keys, blobs, HashingEmbedder(), RuleExtractor, { 1_700_000_100_000L }, zone).also { it.open() }
            // the app gives older items their titles in the background after the unlock
            while (store.backfillGists() > 0) Unit
            val item = store.getItem(note)!!
            assertEquals("My title", item.title, "the person's title is kept")
            assertEquals("", item.autoTitle, "the background pass after opening: the person's title wins, no plain title beside it (D418)")
            assertEquals("", item.autoSummary, "no rule summary (D418)")
            assertEquals(GistRules.VERSION, db.queryOne("SELECT gist_v FROM items WHERE id = ?", listOf(note)) { it.getInt(0) }, "the background pass reached it")
            assertNull(item.summary)
            assertTrue(store.search.search("weekend").any { it.item.id == note })
            Schema.migrate(db)
            assertEquals(1, db.count("SELECT COUNT(*) FROM items"))
            db.close()
        } finally { file.delete() }
    }
}
