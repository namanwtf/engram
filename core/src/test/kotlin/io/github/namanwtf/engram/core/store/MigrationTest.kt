package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.JdbcSqlDb
import io.github.namanwtf.engram.core.crypto.VaultKeys
import io.github.namanwtf.engram.core.db.Schema
import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.db.queryOne
import io.github.namanwtf.engram.core.model.CaptureSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

/** A database made by the first release (schema 1, with items in it) opens with this build and keeps everything. */
class MigrationTest {
    @Test fun aPopulatedVersionOneDatabaseMovesToVersionTwo() {
        val db = JdbcSqlDb()
        db.transaction {
            db.executeScript(Schema.MIGRATIONS[0])
            db.execute("PRAGMA user_version = 1")
        }
        // what the first release wrote: a consent, an event, an item and its full-text row (by hand: this build's store writes schema 2)
        db.execute("INSERT INTO capture_consents(source, enabled, updated_at) VALUES('calendar', 1, 1000)")
        db.execute("INSERT INTO events(id, ts, source, kind, sensitivity, consent, item_id) VALUES('e1', 1000, 'manual', 'capture', 'personal', 'consent:manual@0', 'i1')")
        db.execute("INSERT INTO items(id, kind, source, created_at, updated_at, title, text, sensitivity, event_id) VALUES('i1', 'note', 'manual', 1000, 1000, '', 'the old note', 'personal', 'e1')")
        db.execute("INSERT INTO items_fts(rowid, title, text, extra) SELECT rid, title, text, '' FROM items WHERE id = 'i1'")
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
        assertEquals(1, db.count("SELECT COUNT(*) FROM items_fts WHERE items_fts MATCH 'old'"))
        // the consent survived and the new columns work
        assertEquals(true, store.consents.isEnabled("calendar"))
        store.consents.set("calendar:1", true)
        val i = CalendarInstance("1", 5, 2_000_000L, 2_100_000L, false, "Standup")
        assertIs<CaptureResult.Stored>(store.capture(CalendarMapping.toCapture(i, 3_000L, store.zone)))
        assertEquals(CaptureResult.Change.UNCHANGED, (store.capture(CalendarMapping.toCapture(i, 3_000L, store.zone)) as CaptureResult.Stored).change)
        // migrating again does nothing
        Schema.migrate(db)
        assertEquals(2, db.count("SELECT COUNT(*) FROM items"))
    }
}
