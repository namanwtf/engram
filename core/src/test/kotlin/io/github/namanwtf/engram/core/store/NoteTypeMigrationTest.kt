package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.JdbcSqlDb
import io.github.namanwtf.engram.core.JdbcSqlDb.Companion.dropSchemaThirteen
import io.github.namanwtf.engram.core.db.Schema
import io.github.namanwtf.engram.core.db.queryOne
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NoteType
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Schema 13 (D425): every note kept before gets the type [NoteType.derive] gives it, in SQL. Runs the migration over every kind and
 * source this build knows (and one of each it does not) with every kind of set of files, and fails on any note where the two disagree.
 */
class NoteTypeMigrationTest {
    /** Sets of files (kind, mime), thumbnails among them, which never count. */
    private val fileSets: List<List<Pair<String, String>>> = listOf(
        emptyList(),
        listOf("image" to "image/jpeg"),
        listOf("file" to "video/mp4"),
        listOf("audio" to "audio/mp4"),
        listOf("file" to "application/pdf"),
        listOf("file" to "text/plain"),
        listOf("file" to ""),
        listOf("thumb" to "image/webp"),
        listOf("thumb" to "image/webp", "file" to "application/pdf"),
        listOf("image" to "image/png", "file" to "video/mp4"),
        listOf("file" to "video/mp4", "image" to "image/png"),
        listOf("file" to "application/pdf", "audio" to "audio/ogg"),
        listOf("file" to " VIDEO/MP4 "),
        // what only spaces and ASCII letters are, as SQLite's trim() and lower() see it
        listOf("file" to "\tvideo/mp4"),
        listOf("file" to "V\u0130DEO/mp4"),
    )

    @Test fun theMigrationGivesEveryNoteTheTypeTheRulesGive() {
        val file = Files.createTempFile("engram-v12", ".db").toFile()
        try {
            val old = JdbcSqlDb.migrated(file)
            old.dropSchemaThirteen()
            old.execute("PRAGMA user_version = 12")
            val kinds = ItemKind.entries.map { it.wire } + "hologram"
            val sources = CaptureSource.entries.map { it.wire } + "pigeon"
            val expected = HashMap<String, NoteType>()
            var n = 0
            for (kind in kinds) for (source in sources) for (files in fileSets) {
                val id = "I${n++}"
                old.execute(
                    "INSERT INTO items(id, kind, source, created_at, updated_at, title, text, sensitivity, event_id) VALUES(?, ?, ?, 1, 1, '', 'x', 'personal', ?)",
                    listOf(id, kind, source, "E$id"),
                )
                files.forEachIndexed { k, (fileKind, mime) ->
                    old.execute(
                        "INSERT INTO attachments(id, item_id, kind, mime, size, blob_name, wrapped_key, created_at) VALUES(?, ?, ?, ?, 1, ?, ?, 1)",
                        listOf("$id-$k", id, fileKind, mime, "$id-$k", ByteArray(1)),
                    )
                }
                expected[id] = NoteType.derive(kind, source, files.filter { it.first != "thumb" }.map { it.second })
            }
            old.close()

            val db = JdbcSqlDb(file)
            assertNull(Schema.migrate(db))
            assertEquals(Schema.VERSION, db.queryOne("PRAGMA user_version") { it.getInt(0) })
            val got = db.query("SELECT id, type, type_by FROM items") { Triple(it.getString(0), it.getString(1), it.getString(2)) }
            assertEquals(expected.size, got.size)
            val wrong = got.filter { (id, type, _) -> expected[id]!!.wire != type }
            assertTrue(wrong.isEmpty(), "the migration and the rules disagree on ${wrong.size} notes, e.g. ${wrong.take(5)}")
            assertTrue(got.all { it.third == "capture" }, "every note kept before has its type from the capture")
            // every type appears in the run but the ones only a person gives
            val seen = got.map { it.second }.toSet()
            assertEquals(NoteType.entries.map { it.wire }.toSet() - setOf("topic", "learned", "highlight", "skill", "code", "ai_session"), seen)
            db.close()
        } finally { file.delete() }
    }

    @Test fun onlyAKnownTypeAndAKnownGiverAreKept() {
        val db = JdbcSqlDb.migrated()
        db.execute("INSERT INTO items(id, kind, source, created_at, updated_at, title, text, sensitivity, event_id) VALUES('A', 'note', 'manual', 1, 1, '', 'x', 'personal', 'E')")
        for (t in NoteType.entries) db.execute("UPDATE items SET type = ? WHERE id = 'A'", listOf(t.wire))
        assertTrue(runCatching { db.execute("UPDATE items SET type = 'recipe' WHERE id = 'A'") }.isFailure, "a type this version does not know")
        assertTrue(runCatching {
            db.execute("INSERT INTO items(id, kind, source, created_at, updated_at, title, text, sensitivity, event_id, type) VALUES('B', 'note', 'manual', 1, 1, '', 'x', 'personal', 'F', 'recipe')")
        }.isFailure)
        assertEquals(NoteType.entries.last().wire, db.queryOne("SELECT type FROM items WHERE id = 'A'") { it.getString(0) }, "a refused change leaves the type as it was")
        for (by in listOf("capture", "person", "ai")) db.execute("UPDATE items SET type_by = ? WHERE id = 'A'", listOf(by))
        assertTrue(runCatching { db.execute("UPDATE items SET type_by = 'robot' WHERE id = 'A'") }.isFailure)
        assertEquals("ai", db.queryOne("SELECT type_by FROM items WHERE id = 'A'") { it.getString(0) })
    }
}
