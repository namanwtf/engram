package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.extract.Direction
import io.github.namanwtf.engram.core.model.EntityType
import io.github.namanwtf.engram.core.model.ItemKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A person's corrections on a memory's page (D341): "About someone else…" and "Not a person", with their provenance. (Moved here from
 * the person pages' tests when D421 removed their engine; a person's memories are read from the graph, as the person pages read them.)
 */
class PersonFixesTest {
    private fun StoreFixture.message(text: String, from: String) =
        note(text, kind = ItemKind.MESSAGE, direction = Direction.INCOMING, sender = from, thread = "chat-$from")

    private fun StoreFixture.person(name: String) = store.graph.find("person", name, firstName = false)!!

    private fun StoreFixture.memoriesOf(entityId: String) = store.graph.itemsOf(entityId).toSet()

    @Test fun splitMovesOneMemoryToAnotherPersonAndStaysSplitWhenReadAgain() {
        val f = StoreFixture()
        val ours = f.message("Lunch on Friday? I will send the menu tomorrow.", from = "Asha Sharma")
        // a note that names a bare "Asha": the rules give it to the only Asha they know
        val other = f.note("Meeting Asha from the bank at 4 about the loan.")
        val asha = f.person("Asha Sharma")
        assertEquals(setOf(ours, other), f.memoriesOf(asha))
        val moved = f.store.personFixes.split(asha, other, "Asha Bank")
        assertNotNull(moved)
        assertEquals(setOf(ours), f.memoriesOf(asha))
        assertEquals(setOf(other), f.memoriesOf(moved))
        // provenance: the old link is kept, rejected; the new one says the person moved it and keeps the extraction it came from
        val oldLink = f.db.query("SELECT user_state, extraction_id FROM links WHERE src_id = ? AND dst_id = ?", listOf(other, asha)) { it.getString(0) to it.getStringOrNull(1) }.single()
        assertEquals("rejected", oldLink.first)
        val newLink = f.db.query("SELECT user_state, how, extraction_id FROM links WHERE src_id = ? AND dst_id = ?", listOf(other, moved)) { Triple(it.getString(0), it.getString(1), it.getStringOrNull(2)) }.single()
        assertEquals("corrected", newLink.first)
        assertEquals(Graph.HOW_SPLIT, newLink.second)
        assertEquals(oldLink.second, newLink.third)
        // read again: the rules find "Asha" again, and the split holds
        f.store.analyze(other)
        f.store.analyze(ours)
        assertEquals(setOf(ours), f.memoriesOf(asha))
        assertEquals(setOf(other), f.memoriesOf(moved))
        assertEquals(1L, f.db.count("SELECT COUNT(*) FROM audit WHERE action = 'person_split'"))
        assertNull(f.store.personFixes.split(asha, other, "Anyone"), "nothing left to move")
    }

    @Test fun splittingAPromiseMovesItAndItIsNotMadeTwice() {
        val f = StoreFixture()
        val m = f.message("I will send the invoice tomorrow.", from = "Asha")
        val asha = f.person("Asha")
        val ravi = f.store.personFixes.split(asha, m, "Ravi")!!
        f.store.analyze(m)
        val promises = f.db.query("SELECT entity_id FROM commitments WHERE item_id = ? AND direction = 'theirs' AND state = 'open'", listOf(m)) { it.getStringOrNull(0) }
        assertEquals(listOf(ravi), promises)
    }

    @Test fun notAPersonHidesThemForGood() {
        val f = StoreFixture()
        f.message("Your OTP is 1234", from = "HDFC Bank")
        val bank = f.person("HDFC Bank")
        assertTrue(f.store.personFixes.notAPerson(bank))
        assertTrue(f.store.graph.entities(EntityType.PERSON).none { it.id == bank })
        assertEquals(1L, f.db.count("SELECT COUNT(*) FROM audit WHERE action = 'person_rejected'"))
        f.message("Another one", from = "HDFC Bank")
        assertTrue(f.store.graph.entities(EntityType.PERSON).isEmpty())
        assertTrue(!f.store.personFixes.notAPerson("no-such-person"), "nothing to hide")
    }
}
