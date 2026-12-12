package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.db.queryOne
import io.github.namanwtf.engram.core.extract.Direction
import io.github.namanwtf.engram.core.extract.Extraction
import io.github.namanwtf.engram.core.extract.ExtractionKind
import io.github.namanwtf.engram.core.extract.PromiseAttrs
import io.github.namanwtf.engram.core.extract.QuestionAttrs
import io.github.namanwtf.engram.core.model.EntityType
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewAttachment
import io.github.namanwtf.engram.core.model.Sensitivity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReviewFixesTest {
    private val day = 86_400_000L
    private fun stub() = StubExtractor { text, ctx ->
        buildList {
            if ("Asha" in text) add(Extraction(ExtractionKind.PERSON, "Asha", text.indexOf("Asha"), text.indexOf("Asha") + 4, 0.9f, "stub"))
            if ("?" in text && ctx.direction == Direction.INCOMING) add(Extraction(ExtractionKind.QUESTION, "Can you send the deck?", 0, text.length, 0.9f, "stub", attrs = mapOf(QuestionAttrs.ASKED_OF to "me")))
            if ("I will send" in text) add(Extraction(ExtractionKind.PROMISE, "send the deck", 0, text.length, 0.9f, "stub", attrs = mapOf(PromiseAttrs.WHO to "me", PromiseAttrs.WHAT to "send the deck")))
        }
    }

    @Test fun forgettingAPersonWithoutTheirItemsRemovesWhatNamesThem() {
        val f = StoreFixture(extractor = stub())
        val id = f.note("Hi. Can you send the deck?", direction = Direction.INCOMING, sender = "Asha", thread = "t", kind = ItemKind.MESSAGE)
        val asha = f.store.graph.entities(EntityType.PERSON).single()
        assertEquals(1, f.store.cards.list().size)
        f.store.forgetter.forgetEntity(asha.id)
        assertEquals(0, f.store.graph.entities(EntityType.PERSON).size)
        assertNull(f.store.getItem(id)!!.sender)
        assertEquals(0, f.db.count("SELECT COUNT(*) FROM extractions WHERE kind = 'person'"))
        assertTrue(f.store.cards.list().none { "Asha" in it.title + it.subtitle + it.reason }, "no card names the person any more")
        assertTrue(f.store.search.search("Asha").none { h -> "words match" in h.reasons || h.reasons.any { it.startsWith("mentions") } }, "the name is gone from the word and graph indexes")
        assertNotNull(f.store.getItem(id), "the item itself stays")
    }

    @Test fun forgettingAPersonWithTheirItemsTakesRejectedAndArchivedLinksToo() {
        val f = StoreFixture(extractor = stub())
        val a = f.note("Asha called")
        val b = f.note("Asha again")
        f.store.updateItem(b, text = "Asha again, edited")
        f.db.execute("UPDATE items SET state = 'archived' WHERE id = ?", listOf(b))
        val asha = f.store.graph.entities(EntityType.PERSON).single()
        f.store.forgetter.forgetEntity(asha.id, withItems = true)
        assertNull(f.store.getItem(a)); assertNull(f.store.getItem(b))
        assertEquals(0, f.db.count("SELECT COUNT(*) FROM entities"))
    }

    @Test fun aConfirmedPersonDoesNotOutliveTheirLastItem() {
        val f = StoreFixture(extractor = stub())
        val id = f.note("Asha called")
        f.store.graph.confirmEntity(f.store.graph.entities(EntityType.PERSON).single().id)
        f.store.forgetter.forgetItem(id)
        assertEquals(0, f.db.count("SELECT COUNT(*) FROM entities"))
        assertEquals(0, f.db.count("SELECT COUNT(*) FROM entity_aliases"))
    }

    @Test fun forgetDoesNotTreatTheIdAsAPattern() {
        val f = StoreFixture(extractor = stub())
        f.note("one"); val keep = f.note("two")
        f.db.execute("INSERT INTO pending_confirmations(id, kind, payload, caller, created_at) VALUES('p1','forget',?,'x',1)", listOf(keep))
        f.store.forgetter.forgetItem("%")
        assertEquals(1, f.db.count("SELECT COUNT(*) FROM pending_confirmations"))
    }

    @Test fun aTickedOffPromiseStaysDoneWhenTheTextIsAnalysedAgain() {
        val f = StoreFixture(extractor = stub())
        val id = f.note("I will send the deck", direction = Direction.OUTGOING)
        f.db.execute("UPDATE commitments SET state = 'done' WHERE item_id = ?", listOf(id))
        f.store.updateItem(id, text = "I will send the deck, thanks")
        assertEquals("done", f.store.db.queryOne("SELECT state FROM commitments WHERE item_id = ?", listOf(id)) { it.getString(0) })
    }

    @Test fun onePromiseDoneDoesNotCloseTheOthers() {
        val f = StoreFixture(extractor = stub())
        val id = f.note("I will send the deck", direction = Direction.OUTGOING)
        f.db.execute("INSERT INTO commitments(id, item_id, direction, what, confidence, created_at) VALUES('c2', ?, 'mine', 'call Meera', 0.9, 1)", listOf(id))
        f.clock += 3 * day
        val cards = f.store.cards.list().filter { it.kind.wire == "follow_up" }
        assertEquals(2, cards.size)
        f.store.cards.act(cards.first { it.id != "follow_up:c2" }.id, "done")
        assertEquals("open", f.store.db.queryOne("SELECT state FROM commitments WHERE id = 'c2'") { it.getString(0) })
    }

    @Test fun anOtpInAScreenshotBecomesSensitiveOnceTheTextIsKnown() {
        val f = StoreFixture(extractor = stub())
        val id = f.note("", kind = ItemKind.SCREENSHOT, attachments = listOf(NewAttachment("image", "image/png", ByteArray(10))))
        assertEquals(Sensitivity.PERSONAL, f.store.getItem(id)!!.sensitivity)
        f.store.setImageText(id, null, "Your OTP is 482913. Do not share.", 0.9f, "test")
        assertEquals(Sensitivity.SENSITIVE, f.store.getItem(id)!!.sensitivity)
        f.store.updateItem(id, sensitivity = Sensitivity.GENERAL) // the user's own choice is respected
        assertEquals(Sensitivity.GENERAL, f.store.getItem(id)!!.sensitivity)
    }

    @Test fun aHugeTextIsCutSoListsKeepWorking() {
        val f = StoreFixture(extractor = stub())
        val id = f.note("x".repeat(1_000_000))
        assertEquals(MemoryStore.MAX_TEXT_CHARS, f.store.getItem(id)!!.text.length)
        assertTrue(f.store.items(10).isNotEmpty())
    }

    @Test fun cardSensitivityFollowsTheItem() {
        val f = StoreFixture(extractor = stub())
        val id = f.note("Hi. Can you send the deck?", direction = Direction.INCOMING, sender = "Asha", thread = "t", kind = ItemKind.MESSAGE)
        assertEquals(1, f.store.cards.list(allowed = setOf(Sensitivity.GENERAL, Sensitivity.PERSONAL)).size)
        f.store.updateItem(id, sensitivity = Sensitivity.SENSITIVE)
        assertEquals(0, f.store.cards.list(allowed = setOf(Sensitivity.GENERAL, Sensitivity.PERSONAL)).size)
    }
}
