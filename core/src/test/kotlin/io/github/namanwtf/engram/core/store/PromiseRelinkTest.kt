package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.db.queryOne
import io.github.namanwtf.engram.core.extract.Direction
import io.github.namanwtf.engram.core.model.UserState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** A judged promise is tied again to its fact when the fact is found again under a new id (third review of D314). */
class PromiseRelinkTest {
    private fun factKind(f: StoreFixture, commitmentId: String): String? =
        f.db.queryOne("SELECT x.kind FROM commitments c LEFT JOIN extractions x ON x.id = c.extraction_id WHERE c.id = ?", listOf(commitmentId)) { it.getStringOrNull(0) }

    @Test fun anEditThatMovesAConfirmedPromiseKeepsItAPromise() {
        val f = StoreFixture()
        val text = "I will send the deck to Riya by Friday."
        val id = f.note(text, direction = Direction.OUTGOING)
        val c = f.store.graph.commitments(itemId = id).single()
        f.db.execute("UPDATE commitments SET user_state = 'confirmed' WHERE id = ?", listOf(c.id))
        val before = f.db.queryOne("SELECT extraction_id FROM commitments WHERE id = ?", listOf(c.id)) { it.getString(0) }
        // the promise moves in the text: its fact is found again at a new place, with a new id
        f.store.updateItem(id, text = "Hi Riya, sorry for the delay. $text")
        val after = f.store.graph.commitments(openOnly = false, itemId = id)
        assertEquals(listOf(c.id to UserState.CONFIRMED), after.map { it.id to it.userState }, "one promise, still the person's")
        assertEquals("promise", factKind(f, c.id))
        assertEquals(0L, f.db.count("SELECT COUNT(*) FROM extractions WHERE id = ?", listOf(before)), "the old fact is gone")
    }

    @Test fun aJudgedRowWhoseWordsMatchNoPromiseStaysATaskOnly() {
        val f = StoreFixture()
        val id = f.note("I will send the deck to Riya by Friday.", direction = Direction.OUTGOING)
        val c = f.store.graph.commitments(itemId = id).single()
        f.db.execute("UPDATE commitments SET user_state = 'corrected', what = 'Send Riya the deck' WHERE id = ?", listOf(c.id))
        f.store.updateItem(id, text = "Riya, I will share the slides by Friday.")
        // its fact is gone and no promise has its words: of no known kind, never a follow-up
        assertNull(factKind(f, c.id))
    }
}
