package io.github.namanwtf.engram.core.link

import io.github.namanwtf.engram.core.ai.AiDataItem
import io.github.namanwtf.engram.core.ai.AiEligibility
import io.github.namanwtf.engram.core.ai.AiPacker
import io.github.namanwtf.engram.core.ai.AiSettings
import io.github.namanwtf.engram.core.calls.CallLogRow
import io.github.namanwtf.engram.core.calls.CallRules
import io.github.namanwtf.engram.core.extract.Direction
import io.github.namanwtf.engram.core.extract.Extraction
import io.github.namanwtf.engram.core.extract.ExtractionKind
import io.github.namanwtf.engram.core.extract.QuestionAttrs
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.places.DetectedStay
import io.github.namanwtf.engram.core.store.CaptureResult
import io.github.namanwtf.engram.core.store.LocalSources
import io.github.namanwtf.engram.core.store.MemoryStore
import io.github.namanwtf.engram.core.store.PlaceLabel
import io.github.namanwtf.engram.core.store.StoreFixture
import io.github.namanwtf.engram.core.store.StubExtractor
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Calls and places never leave the phone (owner decision, D142): no Cosmos Link tool returns them or acts on them, and no AI request
 * carries them, whatever the settings.
 */
class LocalOnlyLinkTest {
    private val cert = "ab".repeat(32)
    private val trust = TrustPolicy(listOf(PinnedApp("valence", "io.github.namanwtf.valence", setOf(cert), DataClass.all.toSet())))
    private val app = Caller(10001, listOf(CallerPackage("io.github.namanwtf.valence", setOf(cert))))

    private class Host(val f: StoreFixture) : LinkHost {
        override fun store(): MemoryStore = f.store
        override fun enqueue(capture: NewCapture) = Unit
        override fun now() = f.clock
    }

    private lateinit var f: StoreFixture
    private lateinit var c: SampleClient
    private lateinit var call: String
    private lateinit var stay: String
    private lateinit var note: String

    private fun setUp() {
        f = StoreFixture(extractor = StubExtractor { text, ctx ->
            if ("?" in text && ctx.direction == Direction.INCOMING)
                listOf(Extraction(ExtractionKind.QUESTION, text.substringBefore("?") + "?", 0, text.length, 0.9f, "stub", attrs = mapOf(QuestionAttrs.ASKED_OF to "me")))
            else emptyList()
        })
        f.store.consents.set(CallRules.CONSENT, true)
        f.store.consents.set(LocalSources.CONSENT_PLACES, true)
        call = (f.store.capture(CallRules.capture(CallLogRow(1, "+91 98765 43210", "Asha Rao", CallRules.TYPE_MISSED, f.clock - 60_000, 0))!!) as CaptureResult.Stored).itemId
        stay = (f.store.capture(f.store.local.capture(DetectedStay(28.6139, 77.2090, 20.0, f.clock - 7_200_000, f.clock - 3_600_000, 5))) as CaptureResult.Stored).itemId
        f.store.local.nameFromStay(stay, "Asha Rao home", PlaceLabel.OTHER)
        note = f.note("Lunch with Asha Rao on Friday")
        val handler = LinkHandler(Host(f), trust, "0.1.0")
        c = SampleClient("t") { handler.handle(it, app) }
    }

    private fun ids(items: List<kotlinx.serialization.json.JsonObject>) = items.map { it["id"]!!.jsonPrimitive.content }.toSet()

    @Test fun searchNeverReturnsACallOrAStay() {
        setUp()
        // the app's own search finds all three
        assertEquals(setOf(call, stay, note), f.store.search.search("Asha Rao").map { it.item.id }.toSet())
        assertEquals(setOf(note), ids(c.searchAll("Asha Rao")))
        assertEquals(setOf(note), ids(c.searchAll("")), "the newest items, unfiltered by words")
        assertTrue(ids(c.searchAll("43210")).isEmpty(), "not even by number")
        for (kind in listOf("call", "stay")) {
            val r = c.call("memory.search", mapOf("query" to JsonPrimitive(""), "kinds" to JsonArray(listOf(JsonPrimitive(kind)))))
            assertTrue((r["items"] as JsonArray).isEmpty(), kind)
        }
    }

    @Test fun getAndForgetAnswerAsIfTheItemDidNotExist() {
        setUp()
        for (id in listOf(call, stay)) {
            assertEquals(-32005, assertFailsWith<LinkException> { c.get(id) }.code)
            assertEquals(-32005, assertFailsWith<LinkException> { c.forget(id) }.code)
        }
        assertEquals(note, c.get(note)["id"]!!.jsonPrimitive.content)
    }

    @Test fun anotherAppCannotMakeACallOrAStay() {
        setUp()
        for (kind in listOf("call", "stay")) {
            val id = c.call("memory.capture", mapOf("text" to JsonPrimitive("I called"), "kind" to JsonPrimitive(kind)))["id"]!!.jsonPrimitive.content
            assertEquals(ItemKind.OTHER, f.store.getItem(id)!!.kind)
        }
    }

    /** A recording only Engram's own microphone makes: a meeting, a voice note or a screenshot sent over the Link is kept as a plain note, not forged as the real kind (D451). */
    @Test fun anotherAppCannotMakeAMeetingOrVoiceNoteOrScreenshot() {
        setUp()
        for (kind in listOf("meeting", "voice", "screenshot")) {
            val id = c.call("memory.capture", mapOf("text" to JsonPrimitive("a fake recording"), "kind" to JsonPrimitive(kind)))["id"]!!.jsonPrimitive.content
            assertEquals(ItemKind.OTHER, f.store.getItem(id)!!.kind, kind)
        }
    }

    @Test fun noCardAboutACallOrAStayIsListedOrActedOn() {
        setUp()
        val msg = f.note("Hi. Can you call me back?", direction = Direction.INCOMING, sender = "Asha Rao", kind = ItemKind.MESSAGE)
        assertEquals(1, c.cardsAll().size)
        // the same card, if one were ever made about a call (none is today: no rule runs on a call)
        f.db.execute("UPDATE items SET kind = 'call', source = 'call_log' WHERE id = ?", listOf(msg))
        val mine = f.store.cards.list()
        assertEquals(1, mine.size, "the app's own screens still see it")
        assertTrue(c.cardsAll().isEmpty())
        assertEquals(-32005, assertFailsWith<LinkException> { c.act(mine.single().id, "draft") }.code)
    }

    @Test fun noAiRequestCarriesACallOrAStay() {
        setUp()
        val all = AiSettings(on = true)
        for (id in listOf(call, stay)) {
            val item = f.store.getItem(id)!!
            assertFalse(AiEligibility.mayUse(item, all), item.kind.wire)
            assertFalse(AiEligibility.mayOpenInAtom(item), item.kind.wire)
        }
        assertTrue(AiEligibility.mayUse(f.store.getItem(note)!!, all))
        val packed = AiPacker.pack(listOf(AiDataItem("a", "call", "Asha +91 98765 43210"), AiDataItem("b", "stay", "Home"), AiDataItem("c", "note", "lunch")))
        assertEquals(listOf("c"), packed.items.map { it.id })
    }
}
