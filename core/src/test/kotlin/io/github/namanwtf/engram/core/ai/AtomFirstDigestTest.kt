package io.github.namanwtf.engram.core.ai

import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.db.queryOne
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.store.MemoryStore
import io.github.namanwtf.engram.core.store.StoreFixture
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Atom first (D418): a capture is queued for Atom from its words alone, has only its plain first line until Atom answers, and what Atom
 * writes (cleaned of the ids its model puts in the text) is stored, shown and found by search. The answers go through the real
 * protocol check ([AiFlow.finish]), so the privacy and the id rules are the ones a phone would apply.
 */
class AtomFirstDigestTest {
    private val f = StoreFixture()
    private var settings = AiSettings(on = true)

    private val host = object : DigestHost {
        override suspend fun <T> store(block: MemoryStore.() -> T): T? = synchronized(f.store.lock) { f.store.block() }
    }

    /** Answers every request with [text] from [where], as raw JSON through [AiFlow.finish]; remembers the waits it was given. */
    private inner class Session(val text: String, val where: String = "on_device") : DigestSession {
        override val provider = "io.github.namanwtf.atom"
        val waits = ArrayList<Long>()
        val asked = ArrayList<AiPlan>()

        override suspend fun generate(plan: AiPlan, waitMs: Long, beforeSend: suspend (String) -> AiErrorKind?, mayHandOver: () -> Boolean): DigestSent {
            beforeSend(provider)?.let { return DigestSent(AiOutcome.Err(it), false) }
            waits += waitMs
            asked += plan
            val sc = buildJsonObject {
                put("v", 1); put("text", text); put("model", "Gemma"); put("where", where)
                put("citations", buildJsonArray { plan.packed.ids.forEach { add(JsonPrimitive(it)) } })
            }
            val raw = buildJsonObject {
                put("jsonrpc", "2.0"); put("id", plan.requestId)
                put("result", buildJsonObject { put("v", 1); put("isError", false); put("structuredContent", sc) })
            }.toString()
            return DigestSent(AiFlow.finish(plan, raw), true)
        }
    }

    private suspend fun run(s: DigestSession) = DigestWork.run(host, { settings }, s, DigestWork.PER_OPENING)

    private fun extra(id: String) = f.db.queryOne("SELECT extra FROM items_fts WHERE rowid = (SELECT rid FROM items WHERE id = ?)", listOf(id)) { it.getString(0) }

    private fun found(query: String, id: String) = f.store.search.search(query).any { it.item.id == id }

    @Test fun aCaptureIsQueuedWithItsPlainFirstLineAndNothingTheRulesWrite() {
        val id = f.note("Your electricity bill of Rs. 1,240 is due on 18 Dec.\nPay by 18 Dec to avoid late fee.")
        val item = f.store.getItem(id)!!
        assertTrue(f.store.isJobPending(id, DigestWork.JOB), "asked for straight away")
        assertEquals("Your electricity bill of Rs. 1,240 is due on 18 Dec.", item.autoTitle)
        assertEquals("", item.autoSummary)
        assertNull(item.atom)
        assertEquals(0L, f.db.count("SELECT COUNT(*) FROM commitments WHERE item_id = ?", listOf(id)), "no rule to-do")
        // the rules still find the date, for the features built on it, but it is not in the full-text row
        assertTrue(f.store.graph.extractionsOf(id).any { it.kind == "date" })
        assertEquals("", extra(id))
    }

    @Test fun atomsAnswerIsStoredWithoutItsIdsAndFoundBySearch() = runTest {
        val id = f.note("Your electricity bill of Rs. 1,240 is due on 18 Dec.")
        assertFalse(found("tariff", id))
        val s = Session("Title: Electricity tariff [n1]\nSummary: The bill is due on 18 Dec [n1].\nTo-do: Settle the wattage dues [n1]")
        assertEquals(DigestRun(1), run(s))
        val item = f.store.getItem(id)!!
        assertEquals("Electricity tariff", item.atom!!.title)
        assertTrue(item.atom!!.onDevice)
        assertEquals("The bill is due on 18 Dec.", item.atom!!.summary)
        assertEquals(listOf("Settle the wattage dues"), f.store.atomTodos(id))
        assertFalse("[n1]" in extra(id)!!)
        assertTrue(found("tariff", id), "Atom's title is searched")
        assertTrue(found("wattage", id), "Atom's to-do is searched")
        // the plain title stays under Atom's, for when Atom's is gone
        assertEquals("Your electricity bill of Rs. 1,240 is due on 18 Dec.", item.autoTitle)
    }

    @Test fun aCaptureMarkedSensitiveLosesAtomsWordsFromSearch() = runTest {
        val id = f.note("Lunch with the team on Friday")
        run(Session("Title: Team lunch\nSummary: A quinoa place near the office.\nTo-do: Book the table\nTo-do: Order the zucchini starter"))
        assertTrue(found("quinoa", id))
        assertTrue(found("zucchini", id))
        // a to-do of Atom's the person ticked off is theirs: it stays when the capture turns sensitive, but not in the index
        val ticked = f.db.queryOne("SELECT id FROM commitments WHERE item_id = ? AND what LIKE '%zucchini%'", listOf(id)) { it.getString(0) }!!
        assertTrue(f.store.cards.promiseDone(ticked) != null)
        f.store.updateItem(id, sensitivity = Sensitivity.SENSITIVE)
        assertNull(f.store.getItem(id)!!.atom)
        assertFalse(found("quinoa", id))
        assertFalse(found("zucchini", id), "a ticked to-do of Atom's leaves search with the digest")
        assertTrue(f.store.atomTodos(id).isEmpty())
        assertEquals("", extra(id))
        assertEquals("done", f.db.queryOne("SELECT state FROM commitments WHERE id = ?", listOf(ticked)) { it.getString(0) })
        // and it stays out when the item is indexed again
        f.store.analyze(id)
        assertEquals("", extra(id))
        assertFalse(found("zucchini", id))
    }

    @Test fun aCloudAnswerIsKeptOnlyWhenThePersonAllowedIt() = runTest {
        val a = f.note("Dinner at Riya's on Friday at 8")
        val off = Session("Title: Dinner\nSummary: Dinner at Riya's.", where = "cloud")
        val r = run(off)
        assertEquals(AiErrorKind.PRIVACY_BROKEN, r.stoppedBy)
        assertTrue(off.asked.single().request.contains("\"privacy\":\"on_device_only\""))
        assertNull(f.store.getItem(a)!!.atom, "a cloud answer to an on-device request is not kept")
        settings = AiSettings(on = true, allowCloud = true)
        val on = Session("Title: Dinner\nSummary: Dinner at Riya's.", where = "cloud")
        assertEquals(DigestRun(1), run(on))
        assertTrue(on.asked.single().request.contains("\"privacy\":\"allow_cloud\""))
        assertEquals("Dinner", f.store.getItem(a)!!.atom!!.title)
        assertFalse(f.store.getItem(a)!!.atom!!.onDevice, "kept as made in the cloud, and said so on the screen")
        assertEquals(io.github.namanwtf.engram.core.store.Digests.ENGINE_ATOM_CLOUD, f.store.digests.get(a)!!.engine)
    }

    @Test fun atomIsGivenAMinuteAndEngramWaitsLonger() = runTest {
        f.note("Dinner at Riya's on Friday at 8")
        val s = Session("Title: Dinner\nSummary: Dinner at Riya's.")
        run(s)
        val args = Json.parseToJsonElement(s.asked.single().request).jsonObject["params"]!!.jsonObject["arguments"]!!.jsonObject
        assertEquals("60000", args["deadline_ms"]!!.jsonPrimitive.content)
        // two of Atom's model calls of a minute each (its retry) and the binder: the capture is not given up on sooner
        assertEquals(listOf(DigestWork.WAIT_MS), s.waits)
        assertTrue(DigestWork.WAIT_MS >= 2 * DigestWork.DEADLINE_MS)
    }
}
