package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.JdbcSqlDb
import io.github.namanwtf.engram.core.JdbcSqlDb.Companion.dropSchemaEleven
import io.github.namanwtf.engram.core.db.Schema
import io.github.namanwtf.engram.core.db.queryOne
import io.github.namanwtf.engram.core.model.Sensitivity
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Schema 11 (D419): a note the person pinned on the Note screen, first on the Memory screen. A pin changes nothing else. */
class PinnedNotesTest {
    private val f = StoreFixture()

    @Test fun aNoteIsUnpinnedUntilThePersonPinsIt() {
        val id = f.note("Wifi password is on the fridge")
        assertFalse(f.store.getItem(id)!!.pinned)
        assertTrue(f.store.setPinned(id, true))
        assertTrue(f.store.getItem(id)!!.pinned)
        assertTrue(f.store.setPinned(id, false))
        assertFalse(f.store.getItem(id)!!.pinned)
        assertFalse(f.store.setPinned("no-such-note", true))
    }

    @Test fun aPinIsNotAnEditOfTheNote() {
        val id = f.note("Dinner with Riya on Friday at 8")
        val before = f.store.getItem(id)!!
        val fts = f.db.queryOne("SELECT title || '|' || text || '|' || extra FROM items_fts WHERE rowid = (SELECT rid FROM items WHERE id = ?)", listOf(id)) { it.getString(0) }
        f.clock += 60_000
        f.store.setPinned(id, true)
        val after = f.store.getItem(id)!!
        assertEquals(before.copy(pinned = true), after, "only the pin changed: not the updated time, the titles or the summary")
        assertEquals(fts, f.db.queryOne("SELECT title || '|' || text || '|' || extra FROM items_fts WHERE rowid = (SELECT rid FROM items WHERE id = ?)", listOf(id)) { it.getString(0) })
    }

    @Test fun pinnedNotesComeFirstAndAreNotListedTwice() {
        val old = f.note("Passport renewal form", createdAt = f.clock - 3 * DAY)
        val mid = f.note("Riya's birthday next week", createdAt = f.clock - 2 * DAY)
        val new = f.note("Book the cab for Friday", createdAt = f.clock - DAY)
        f.store.setPinned(old, true)
        assertEquals(listOf(old), f.store.pinnedItems().map { it.id })
        assertEquals(listOf(new, mid), f.store.newestUnpinned(10).map { it.id })
        assertEquals(listOf(new), f.store.newestUnpinned(1).map { it.id })
    }

    @Test fun aSensitiveNoteCanBePinnedAndStaysSensitive() {
        val id = f.note("Your OTP is 482913. Do not share it.")
        f.store.updateItem(id, sensitivity = Sensitivity.SENSITIVE)
        f.store.setPinned(id, true)
        val item = f.store.pinnedItems().single()
        assertEquals(Sensitivity.SENSITIVE, item.sensitivity)
        assertNull(item.atom, "a pin never asks Atom for anything")
    }

    @Test fun onlyZeroOrOneIsAPin() {
        val id = f.note("x")
        assertTrue(runCatching { f.db.execute("UPDATE items SET pinned = 2 WHERE id = ?", listOf(id)) }.isFailure)
    }

    @Test fun aVersionTenDatabaseGetsThePinColumnWithEveryNoteUnpinned() {
        val file = Files.createTempFile("engram-v10", ".db").toFile()
        try {
            val old = JdbcSqlDb.migrated(file)
            old.execute(
                "INSERT INTO items(id, kind, source, created_at, updated_at, title, text, sensitivity, event_id) VALUES('A1', 'note', 'manual', 1, 1, '', 'x', 'personal', 'E1')",
            )
            old.dropSchemaEleven()
            old.execute("PRAGMA user_version = 10")
            assertTrue(runCatching { old.queryOne("SELECT pinned FROM items") { it.getLong(0) } }.isFailure, "really schema 10")
            old.close()
            val db = JdbcSqlDb(file)
            assertNull(Schema.migrate(db))
            assertEquals(Schema.VERSION, db.queryOne("PRAGMA user_version") { it.getInt(0) }, "on through the newest schema")
            assertEquals(0L, db.queryOne("SELECT pinned FROM items WHERE id = 'A1'") { it.getLong(0) })
            db.close()
        } finally { file.delete() }
    }

    private companion object { const val DAY = 86_400_000L }
}
