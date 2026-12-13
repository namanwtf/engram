package io.github.namanwtf.engram.core.link

import io.github.namanwtf.engram.core.calls.CallLogRow
import io.github.namanwtf.engram.core.calls.CallRules
import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.extract.Direction
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.places.DetectedStay
import io.github.namanwtf.engram.core.store.CaptureResult
import io.github.namanwtf.engram.core.store.LocalSources
import io.github.namanwtf.engram.core.store.MemoryStore
import io.github.namanwtf.engram.core.store.PlaceLabel
import io.github.namanwtf.engram.core.store.StoreFixture
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * A name from the call log, or a place name, never reaches anything another item or another app shares (D142): not the people graph
 * (where a bare first name in a note would resolve to it), not another item's full-text row or vector, not a card. The probe of the
 * review: a call from "Asha Raghunathan", then a note "Lunch with Asha on Friday", with the real rules.
 */
class LocalOnlyGraphTest {
    private val cert = "ab".repeat(32)
    private val trust = TrustPolicy(listOf(PinnedApp("valence", "io.github.namanwtf.valence", setOf(cert), DataClass.all.toSet())))
    private val app = Caller(10001, listOf(CallerPackage("io.github.namanwtf.valence", setOf(cert))))
    private val h = 3_600_000L

    private class Host(val f: StoreFixture) : LinkHost {
        override fun store(): MemoryStore = f.store
        override fun enqueue(capture: NewCapture) = Unit
        override fun now() = f.clock
    }

    private val f = StoreFixture() // the real rules, which find people in text
    private val c: SampleClient
    private val call: String
    private val stay: String

    init {
        f.store.consents.set(CallRules.CONSENT, true)
        f.store.consents.set(LocalSources.CONSENT_PLACES, true)
        call = (f.store.capture(CallRules.capture(CallLogRow(1, "+91 98765 43210", "Asha Raghunathan", CallRules.TYPE_INCOMING, f.clock - 2 * h, 300))!!) as CaptureResult.Stored).itemId
        stay = (f.store.capture(f.store.local.capture(DetectedStay(28.6139, 77.2090, 20.0, f.clock - 5 * h, f.clock - 4 * h, 5))) as CaptureResult.Stored).itemId
        f.store.local.nameFromStay(stay, "Raghunathan house", PlaceLabel.OTHER)
        val handler = LinkHandler(Host(f), trust, "0.1.0")
        c = SampleClient("t") { handler.handle(it, app) }
    }

    private fun noSurname(what: String, text: String) = assertFalse("Raghunathan" in text, "$what: $text")

    @Test fun theReviewProbe() {
        val note = f.note("Lunch with Asha on Friday")
        val got = c.get(note)
        noSurname("memory.get", got.toString())
        assertTrue((got["people"] as JsonArray).map { it.jsonPrimitive.content }.none { "Raghunathan" in it })
        assertTrue(c.searchAll("Raghunathan").isEmpty(), "memory.search finds nothing by the surname")
        noSurname("memory.search Asha", c.searchAll("Asha").toString())
        noSurname("cards.list", c.cardsAll().toString())
        // another app saying "Asha" does not get the call's Asha
        val id = c.call("memory.capture", mapOf("text" to JsonPrimitive("Call Asha back"), "people" to JsonArray(listOf(JsonPrimitive("Asha")))))["id"]!!.jsonPrimitive.content
        assertTrue(f.store.getItem(id)!!.people.none { "Raghunathan" in it }, f.store.getItem(id)!!.people.toString())
        noSurname("memory.get of that capture", c.get(id).toString())
    }

    @Test fun noEntityLinkVectorOrFactComesFromACallOrAStay() {
        assertEquals(0L, f.db.count("SELECT COUNT(*) FROM entities"), "nothing in the people graph")
        assertEquals(0L, f.db.count("SELECT COUNT(*) FROM entity_aliases"))
        for (id in listOf(call, stay)) {
            assertEquals(0L, f.db.count("SELECT COUNT(*) FROM links WHERE item_id = ? OR src_id = ?", listOf(id, id)), id)
            assertEquals(0L, f.db.count("SELECT COUNT(*) FROM extractions WHERE item_id = ?", listOf(id)), id)
            assertEquals(0L, f.db.count("SELECT COUNT(*) FROM commitments WHERE item_id = ?", listOf(id)), id)
            assertEquals(0L, f.db.count("SELECT COUNT(*) FROM embeddings WHERE item_id = ?", listOf(id)), "no vector: $id")
            assertTrue(f.store.getItem(id)!!.people.isEmpty())
        }
        // even asked directly, the graph does not take a call or a stay
        f.store.graph.mention(call, "person", "Asha Raghunathan", 1f, null, "user")
        f.store.graph.mention(stay, "person", "Asha Raghunathan", 1f, null, "user")
        assertEquals(0L, f.db.count("SELECT COUNT(*) FROM entities"))
        // nor after the name is corrected, or the place renamed, or both are analysed again
        f.store.local.correctCallName(call, "Asha Raghunathan Iyer")
        f.store.local.rename(f.store.local.places().single().id, "Raghunathan family home", PlaceLabel.HOME)
        f.store.analyze(call); f.store.analyze(stay)
        assertEquals(0L, f.db.count("SELECT COUNT(*) FROM entities"))
        assertEquals(0L, f.db.count("SELECT COUNT(*) FROM embeddings WHERE item_id IN (?, ?)", listOf(call, stay)))
    }

    @Test fun anotherItemsFullTextRowAndVectorDoNotCarryTheName() {
        val note = f.note("Lunch with Asha on Friday")
        val rid = f.db.count("SELECT rid FROM items WHERE id = ?", listOf(note))
        assertEquals(0L, f.db.count("SELECT COUNT(*) FROM items_fts WHERE items_fts MATCH 'Raghunathan' AND rowid = ?", listOf(rid)))
        // Engram's own search still finds the call and the stay by name; no other app's does
        val mine = f.store.search.search("Raghunathan").map { it.item.id }.toSet()
        assertEquals(setOf(call, stay), mine)
        assertTrue(f.store.search.search("Raghunathan").none { it.item.id == note })
    }

    @Test fun aMessageFromAshaMakesItsOwnPersonNotTheCallers() {
        f.note("Are we still on for Friday?", direction = Direction.INCOMING, sender = "Asha", kind = ItemKind.MESSAGE)
        val people = f.store.graph.entities().map { it.name }
        assertTrue(people.none { "Raghunathan" in it }, people.toString())
        noSurname("cards.list", c.cardsAll().toString())
    }

    @Test fun callsDoNotCrowdANoteOutOfAnotherAppsSearch() {
        // more short calls with the name than the search pool holds: ranked first by the full-text index, they would fill it
        val pool = io.github.namanwtf.engram.core.store.SearchEngine.POOL
        for (i in 2..pool + 50L) f.store.capture(CallRules.capture(CallLogRow(i, "+91 98765 4${i}", "Ravi", CallRules.TYPE_INCOMING, f.clock - 3 * h - i * 60_000, 60))!!)
        val note = f.note("Ravi said the plumber comes on Tuesday morning, before the school run, and to keep the gate open")
        val shared = f.store.search.search("Ravi", limit = 50, filter = io.github.namanwtf.engram.core.store.SearchFilter(shareableOnly = true))
        assertEquals(listOf(note), shared.map { it.item.id })
        // found by its words (with its snippet), not only by a vector that happened to be near
        assertTrue("words match" in shared.single().reasons, shared.single().reasons.toString())
        assertTrue("[Ravi]" in shared.single().snippet)
    }
}
