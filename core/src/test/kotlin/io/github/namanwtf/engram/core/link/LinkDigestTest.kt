package io.github.namanwtf.engram.core.link

import io.github.namanwtf.engram.core.ai.AiTemplates
import io.github.namanwtf.engram.core.ai.DigestWork
import io.github.namanwtf.engram.core.ai.ParsedDigest
import io.github.namanwtf.engram.core.calls.CallLogRow
import io.github.namanwtf.engram.core.calls.CallRules
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.store.CaptureResult
import io.github.namanwtf.engram.core.store.Digests
import io.github.namanwtf.engram.core.store.MemoryStore
import io.github.namanwtf.engram.core.store.StoreFixture
import io.github.namanwtf.engram.core.store.StoredDigest
import io.github.namanwtf.engram.core.store.Todos
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Atom's digest over Cosmos Link (D418): an optional, additive `digest` on an item of memory.search and memory.get, only when Atom made
 * a current one and the item may be shared. The item's own `title` stays the person's, and `v` stays 1.
 */
class LinkDigestTest {
    private val cert = "ab".repeat(32)
    private val trust = TrustPolicy(listOf(PinnedApp("valence", "io.github.namanwtf.valence", setOf(cert), DataClass.all.toSet())))
    private val app = Caller(10001, listOf(CallerPackage("io.github.namanwtf.valence", setOf(cert))))
    private val f = StoreFixture()
    private val c = SampleClient("t") { LinkHandler(Host(f), trust, "0.1.0").handle(it, app) }

    private class Host(val f: StoreFixture) : LinkHost {
        override fun store(): MemoryStore = f.store
        override fun enqueue(capture: NewCapture) = Unit
        override fun now() = f.clock
    }

    private fun digest(id: String, title: String, summary: String, vararg todos: String) {
        val item = f.store.getItem(id)!!
        assertEquals(DigestWork.Applied.WRITTEN, DigestWork.apply(f.store, id, DigestWork.inputHash(item), ParsedDigest(title, summary, todos.toList()), "Gemma"))
    }

    private fun byId(items: List<JsonObject>, id: String) = items.single { it["id"]!!.jsonPrimitive.content == id }

    @Test fun anItemWithAtomsDigestCarriesItAndKeepsItsOwnTitle() {
        val id = f.note("Lunch with the team on Friday at 1", title = "Team lunch")
        digest(id, "Friday team lunch", "Lunch with the team on Friday at 1 pm.", "Book a table for six")
        // a to-do the person wrote is theirs, not Atom's
        Todos.add(f.store, id, "Ask Riya")
        val got = c.get(id)
        assertEquals("Team lunch", got["title"]!!.jsonPrimitive.content, "the person's own title, as before")
        val d = got["digest"]!!.jsonObject
        assertEquals("Friday team lunch", d["title"]!!.jsonPrimitive.content)
        assertEquals("Lunch with the team on Friday at 1 pm.", d["summary"]!!.jsonPrimitive.content)
        assertEquals(listOf("Book a table for six"), d["todos"]!!.jsonArray.map { it.jsonPrimitive.content }, "Atom's to-dos only")
        assertEquals("atom", d["by"]!!.jsonPrimitive.content)
        assertEquals("Gemma", d["model"]!!.jsonPrimitive.content)
        assertEquals(setOf("title", "summary", "todos", "by", "model"), d.keys)
        val r = c.call("memory.get", mapOf("id" to JsonPrimitive(id)))
        assertEquals("1", r["v"]!!.jsonPrimitive.content)
        // and in search, found by what Atom wrote
        val hit = byId(c.searchAll("table for six"), id)
        assertEquals("Friday team lunch", hit["digest"]!!.jsonObject["title"]!!.jsonPrimitive.content)
    }

    @Test fun noDigestNoField() {
        val id = f.note("Pick up the parcel")
        assertNull(c.get(id)["digest"])
        assertNull(byId(c.searchAll("parcel"), id)["digest"])
    }

    @Test fun aSensitiveItemNeverCarriesOneAndACallIsNotThere() {
        val otp = f.note("Your OTP is 482913. Do not share it.")
        assertEquals(Sensitivity.SENSITIVE, f.store.getItem(otp)!!.sensitivity)
        // even a digest row written behind the store's back is not shown for it
        val hash = DigestWork.inputHash(f.store.getItem(otp)!!)
        assertTrue(f.store.digests.put(StoredDigest(otp, "Login code", "A one-time code.", Digests.ENGINE_ATOM, "Gemma", hash, AiTemplates.DIGEST_V, 1L)))
        assertNull(c.get(otp)["digest"])
        f.store.consents.set(CallRules.CONSENT, true)
        val call = (f.store.capture(CallRules.capture(CallLogRow(1, "+91 98765 43210", "Asha Rao", CallRules.TYPE_MISSED, f.clock - 60_000, 0))!!) as CaptureResult.Stored).itemId
        assertEquals(-32005, assertFailsWith<LinkException> { c.get(call) }.code)
        assertTrue((c.call("memory.search", mapOf("query" to JsonPrimitive("Asha")))["items"] as JsonArray).none { it.jsonObject["id"]!!.jsonPrimitive.content == call })
    }
}
