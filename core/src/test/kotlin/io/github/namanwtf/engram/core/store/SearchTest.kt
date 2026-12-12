package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.search.FtsQuery
import io.github.namanwtf.engram.core.search.HashingEmbedder
import io.github.namanwtf.engram.core.search.Text
import io.github.namanwtf.engram.core.search.VectorIndex
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SearchTest {
    @Test fun tokensKeepDevanagariWordsWhole() {
        assertEquals(listOf("कल", "शाम", "को", "रमेश", "से", "मिलना"), Text.tokens("कल शाम को रमेश से मिलना!"))
        assertEquals(listOf("cafe", "deck"), Text.tokens("Café, DECK."))
    }

    @Test fun ftsQueryIsSafe() {
        assertEquals("\"flight\"* OR \"friday\"*", FtsQuery.build("Flight, Friday!"))
        assertEquals(null, FtsQuery.build("  ?! "))
        assertEquals("\"x\"*", FtsQuery.build("\"x\""))
    }

    @Test fun findsEnglishHindiAndHinglish() {
        val f = StoreFixture()
        val en = f.note("Flight to Pune on Friday at 6pm", "Trip")
        val hi = f.note("कल शाम को रमेश से मिलना है")
        val hing = f.note("kal Asha ko deck bhejna hai")
        assertEquals(en, f.store.search.search("pune").first().item.id)
        assertEquals(hi, f.store.search.search("रमेश").first().item.id)
        assertEquals(hi, f.store.search.search("मिलना").first().item.id)
        assertEquals(hing, f.store.search.search("bhej").first().item.id) // prefix of "bhejna"
        assertEquals(en, f.store.search.search("TRIP").first().item.id)   // title, case-insensitive
    }

    @Test fun vectorsFindSpellingVariants() {
        val f = StoreFixture()
        val id = f.note("send the deck to Asha")
        f.note("buy groceries and milk")
        val hit = f.store.search.search("decks").first()
        assertEquals(id, hit.item.id)
        assertTrue("similar wording" in hit.reasons)
    }

    @Test fun recencyBreaksTies() {
        val f = StoreFixture()
        val old = f.note("passport renewal form", createdAt = f.clock - 200L * 86_400_000)
        val new = f.note("passport renewal form")
        assertEquals(listOf(new, old), f.store.search.search("passport renewal").map { it.item.id })
    }

    @Test fun sensitivityCapHidesItems() {
        val f = StoreFixture()
        f.note("Your OTP is 482913 for the bank")
        val ok = f.note("bank statement downloaded")
        assertEquals(2, f.store.search.search("bank").size)
        val capped = f.store.search.search("bank", filter = SearchFilter(maxSensitivity = Sensitivity.PERSONAL))
        assertEquals(listOf(ok), capped.map { it.item.id })
    }

    @Test fun kindFilterAndEmptyQuery() {
        val f = StoreFixture()
        f.note("alpha", kind = ItemKind.NOTE)
        val w = f.note("alpha link", kind = ItemKind.WEB)
        assertEquals(listOf(w), f.store.search.search("alpha", filter = SearchFilter(kinds = setOf(ItemKind.WEB))).map { it.item.id })
        assertEquals(2, f.store.search.search("").size)
    }

    @Test fun malformedQueriesDoNotThrow() {
        val f = StoreFixture()
        f.note("hello world")
        for (q in listOf("\"", "AND OR NOT", "(((", "*", "a:b", "NEAR(", "héllo", "' OR 1=1 --")) f.store.search.search(q)
    }

    @Test fun vectorIndexTopK() {
        val e = HashingEmbedder()
        val idx = VectorIndex()
        idx.put("a", e.embed("red apple pie")); idx.put("b", e.embed("blue ocean waves"))
        assertEquals("a", idx.topK(e.embed("apple"), 5).first().first)
        idx.remove("a")
        assertTrue(idx.topK(e.embed("apple"), 5).none { it.first == "a" })
        idx.clear()
        assertEquals(0, idx.size)
        assertNotNull(e.embed(""))
    }
}
