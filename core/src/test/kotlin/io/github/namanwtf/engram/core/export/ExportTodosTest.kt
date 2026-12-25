package io.github.namanwtf.engram.core.export

import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.db.queryOne
import io.github.namanwtf.engram.core.model.NewSession
import io.github.namanwtf.engram.core.model.NewTodo
import io.github.namanwtf.engram.core.model.NoteType
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.model.SessionResult
import io.github.namanwtf.engram.core.model.TodoResult
import io.github.namanwtf.engram.core.store.StoreFixture
import java.io.ByteArrayInputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull

/** Schema 16 (D441): other apps' to-dos and sessions go out and come back; an older file restores its to-dos without the new fields. */
class ExportTodosTest {
    private val p = Phrase()

    private fun restore(bytes: ByteArray): StoreFixture = fixture().also { Restorer(it.store).restore(ByteArrayInputStream(bytes), p.words) }

    private fun rejected(bytes: ByteArray): ExportException.Reason {
        val b = fixture()
        val e = assertFailsWith<ExportException> { Restorer(b.store).restore(ByteArrayInputStream(bytes), p.words) }
        return e.reason
    }

    private fun item(id: String) = listOf(id, "note", "manual", 1L, 1L, "", "x", null, "personal", "self", null, null, null, "E$id", "active", null, null, null, 0L, "note", "capture")

    /** A commitment row in the order of [Table.COMMITMENTS]: the twelve fields of schemas 10 to 15, then schema 16's five. */
    private fun commitment(state: String = "open", userState: String = "auto", origin: String = "app", author: String? = "atom", label: String? = "Atom",
                           remindAt: Long? = 5L, doneAt: Long? = null, updatedAt: Long? = 2L) =
        old(state, userState, origin) + listOf(author, label, remindAt, doneAt, updatedAt)

    private fun old(state: String = "open", userState: String = "confirmed", origin: String = "rules") =
        listOf<Any?>("C1", "N1", null, "mine", null, "Send the deck", null, state, 0.7, 1L, userState, origin)

    @Test fun anAppsToDosAndSessionsGoOutAndComeBack() {
        val a = fixture()
        val r = a.store.linkTodos
        val t = assertIs<TodoResult.Stored>(r.add(NewTodo("Send Asha the deck", a.clock + 60_000, a.clock + 30_000, "Atom", null, listOf("Asha"), "atom",
            setOf(Sensitivity.PERSONAL), a.clock))).id
        val s = assertIs<SessionResult.Stored>(r.session(NewSession("Atom", "Book a cab", "Booked Uber", listOf("Leave at 7:10"), listOf("Prefers Uber"),
            listOf("Pack charger"), a.clock, "n_1", "atom"))).id
        a.clock += 60_000
        r.done(t)
        val bytes = exportOf(a, p)
        assertEquals(ExportFormat.SCHEMA, ExportFormat.readHeader(ByteArrayInputStream(bytes)).schema)
        assertEquals(16, ExportFormat.LINK_TODOS_SCHEMA)
        val b = restore(bytes)
        b.clock = a.clock
        assertEquals(r.list(false, 200, 0), b.store.linkTodos.list(false, 200, 0))
        assertEquals(2, b.store.linkTodos.list(false, 200, 0).todos.size, "an app's open to-do, which no analysis finds again, is in the file")
        val note = b.store.getItem(s.removePrefix("s_"))!!
        assertEquals(NoteType.AI_SESSION, note.type)
        assertEquals(a.store.facts.all(), b.store.facts.all())
        // the same session sent again after the restore is the same note
        assertEquals(s, assertIs<SessionResult.Stored>(b.store.linkTodos.session(NewSession("Atom", "Book a cab", "Booked Ola", emptyList(), emptyList(), emptyList(), b.clock, "n_1", "atom"))).id)
        // and the app's next to-do joins its note
        val holder = b.db.queryOne("SELECT item_id FROM commitments WHERE what = 'Send Asha the deck'") { it.getString(0) }
        val next = assertIs<TodoResult.Stored>(b.store.linkTodos.add(NewTodo("Call Ravi", null, null, "Atom", null, emptyList(), "atom", emptySet(), b.clock))).id
        assertEquals(holder, b.db.queryOne("SELECT item_id FROM commitments WHERE id = ?", listOf(next.removePrefix("t_"))) { it.getString(0) })
    }

    @Test fun anOlderFileRestoresItsToDosWithoutTheNewFields() {
        val b = restore(craft(p, schema = 15) { w -> w.row(Table.ITEMS, item("N1")); w.row(Table.COMMITMENTS, old()); w.end() })
        assertEquals<List<Any?>?>(listOf("rules", null, null, null, null, null),
            b.db.queryOne("SELECT origin, author, label, remind_at, done_at, updated_at FROM commitments WHERE id = 'C1'") { r -> (0..5).map { if (r.isNull(it)) null else r.getString(it) } })
        // an older file cannot hold an app's to-do
        assertEquals(ExportException.Reason.DAMAGED, rejected(craft(p, schema = 15) { w -> w.row(Table.ITEMS, item("N1")); w.row(Table.COMMITMENTS, old(origin = "app")); w.end() }))
        // nor the fields that came with schema 16
        assertEquals(ExportException.Reason.DAMAGED, rejected(craft(p, schema = 15) { w -> w.row(Table.ITEMS, item("N1")); w.row(Table.COMMITMENTS, commitment()); w.end() }))
    }

    @Test fun aSchemaSixteenFileHoldsOnlyWhatTheStoreWrites() {
        fun file(c: List<Any?>) = craft(p, schema = 16) { w -> w.row(Table.ITEMS, item("N1")); w.row(Table.COMMITMENTS, c); w.end() }
        val ok = restore(file(commitment()))
        assertEquals("atom", ok.db.queryOne("SELECT author FROM commitments WHERE id = 'C1'") { it.getString(0) })
        assertEquals(1L, restore(file(commitment(state = "done", doneAt = 9L))).db.count("SELECT COUNT(*) FROM commitments WHERE done_at = 9"))
        // the person's own, with no app, restores too
        assertNull(restore(file(commitment(origin = "person", userState = "kept", author = null, label = null))).db.queryOne("SELECT author FROM commitments") { it.getStringOrNull(0) })
        for (bad in listOf(
            commitment(author = null), // an app's to-do says which app
            commitment(author = ""), commitment(author = "a".repeat(201)),
            commitment(label = ""), commitment(label = "l".repeat(41)),
            commitment(remindAt = -1L), commitment(updatedAt = -1L), commitment(state = "done", doneAt = -1L),
            commitment(doneAt = 9L), // ticked off, yet open
            commitment(origin = "robot"),
        )) assertEquals(ExportException.Reason.DAMAGED, rejected(file(bad)), bad.toString())
    }
}
