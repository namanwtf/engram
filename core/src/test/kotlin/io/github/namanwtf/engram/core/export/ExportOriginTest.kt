package io.github.namanwtf.engram.core.export

import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.model.UserState
import io.github.namanwtf.engram.core.store.Digests
import io.github.namanwtf.engram.core.store.StoredDigest
import io.github.namanwtf.engram.core.store.StoreFixture
import io.github.namanwtf.engram.core.store.Todos
import java.io.ByteArrayInputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull

/** Format 2 (D352): commitments carry who wrote them, digests are not exported, and format 1 files (schemas 5 to 9) still restore. */
class ExportOriginTest {
    private val p = Phrase()

    private val item = listOf("A1", "note", "manual", 1L, 1L, "", "x", null, "personal", "self", null, null, null, "E1", "active", null, null, null)

    private fun restore(bytes: ByteArray): StoreFixture = fixture().also { Restorer(it.store).restore(ByteArrayInputStream(bytes), p.words) }

    private fun origins(f: StoreFixture): Map<String, Pair<String, String>> =
        f.db.query("SELECT what, user_state, origin FROM commitments ORDER BY what") { it.getString(0) to (it.getString(1) to it.getString(2)) }.toMap()

    private fun rejected(bytes: ByteArray): ExportException.Reason {
        val b = fixture()
        val e = assertFailsWith<ExportException> { Restorer(b.store).restore(ByteArrayInputStream(bytes), p.words) }
        assertEquals(0, b.db.count("SELECT COUNT(*) FROM items"))
        return e.reason
    }

    @Test fun originsComeBackAndDigestsAreMadeAgain() {
        val a = fixture()
        val id = a.note("I will send the deck")
        assertNotNull(Todos.add(a.store, id, "Call the plumber"))
        val found = a.store.graph.commitments(itemId = id).single { it.userState == UserState.AUTO }
        val kept = a.store.graph.commitments(itemId = id).single { it.userState == UserState.KEPT }
        // a to-do the rules found and the person reworded is theirs too
        assertEquals(true, Todos.edit(a.store, found.id, "Send Asha the deck"))
        a.store.digests.put(StoredDigest(id, "Deck", "Send the deck.", Digests.ENGINE_ATOM, "m", Digests.inputHash(listOf("x")), 1, 1L))
        val bytes = exportOf(a, p)
        val h = ExportFormat.readHeader(ByteArrayInputStream(bytes))
        assertEquals(2, h.format)
        assertEquals(ExportFormat.SCHEMA, h.schema, "format 2 now holds schemas 11 and 12 too (D419, D424)")
        val b = restore(bytes)
        // the reworded promise keeps its fact through the restore, so the rules do not make it again in their own words
        assertEquals(mapOf("Call the plumber" to ("kept" to "person"), "Send Asha the deck" to ("corrected" to "person")), origins(b))
        assertEquals(kept.id, b.db.query("SELECT id FROM commitments WHERE user_state = 'kept'") { it.getString(0) }.single())
        // Atom's digest is not in the file: it is made again from the text
        assertEquals(0L, b.db.count("SELECT COUNT(*) FROM digests"))
    }

    @Test fun aSchemaNineFileRestoresWithOrigins() {
        // format 1: eleven fields; a hand-written to-do is the person's, everything else the rules'
        val bytes = craft(p, schema = 9) { w ->
            w.row(Table.ITEMS, item)
            w.row(Table.COMMITMENTS, listOf("C1", "A1", null, "mine", null, "Call the plumber", null, "open", 1.0, 1L, "kept"))
            w.row(Table.COMMITMENTS, listOf("C2", "A1", "X1", "mine", null, "Pay the bill", null, "open", 0.8, 1L, "corrected"))
            w.row(Table.COMMITMENTS, listOf("C3", "A1", "X2", "outgoing", null, "send deck", null, "done", 0.9, 1L, "confirmed"))
            w.end()
        }
        assertEquals(1, bytes[4].toInt())
        val b = restore(bytes)
        assertEquals(mapOf("Call the plumber" to ("kept" to "person"), "Pay the bill" to ("corrected" to "rules"), "send deck" to ("confirmed" to "rules")), origins(b))
    }

    @Test fun aSchemaEightFileRestoresWithTheRulesOrigin() {
        val bytes = craft(p, schema = 8) { w ->
            w.row(Table.ITEMS, item)
            w.row(Table.COMMITMENTS, listOf("C1", "A1", "X1", "outgoing", null, "send deck", null, "open", 0.9, 1L, "confirmed"))
            w.end()
        }
        assertEquals(mapOf("send deck" to ("confirmed" to "rules")), origins(restore(bytes)))
    }

    @Test fun aFormatTwoFileHoldsOriginsAndOnlyKnownOnes() {
        fun file(vararg c: List<Any?>) = craft(p) { w -> w.row(Table.ITEMS, item); for (r in c) w.row(Table.COMMITMENTS, r); w.end() }
        val ok = restore(file(listOf("C1", "A1", "X1", "mine", null, "Reply to Riya", null, "done", 0.9, 1L, "confirmed", "atom")))
        assertEquals(mapOf("Reply to Riya" to ("confirmed" to "atom")), origins(ok))
        val cases = listOf(
            listOf("C1", "A1", null, "mine", null, "Call", null, "open", 1.0, 1L, "kept"), // a format 2 record without its origin
            listOf("C1", "A1", null, "mine", null, "Call", null, "open", 1.0, 1L, "kept", "rules"), // hand-written, but not the person's
            listOf("C1", "A1", null, "mine", null, "Call", null, "open", 1.0, 1L, "confirmed", "robot"), // no such origin
            listOf("C1", "A1", null, "mine", null, "Call", null, "done", 1.0, 1L, "auto", "person"), // the person's words, judged by no one
        )
        for (c in cases) assertEquals(ExportException.Reason.DAMAGED, rejected(file(c)), c.toString())
    }
}
