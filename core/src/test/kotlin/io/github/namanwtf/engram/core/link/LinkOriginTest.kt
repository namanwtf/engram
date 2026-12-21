package io.github.namanwtf.engram.core.link

import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.model.NewOrigin
import io.github.namanwtf.engram.core.store.CaptureResult
import io.github.namanwtf.engram.core.store.MemoryStore
import io.github.namanwtf.engram.core.store.StoreFixture
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Where a note's thing lives (D426) is shown on the Note screen only. Cosmos Link does not hand it out yet (step 6 decides that): an
 * item of memory.search and memory.get has the same fields as before, and reads the same, byte for byte, whatever its origin says.
 */
class LinkOriginTest {
    private val cert = "ab".repeat(32)
    private val trust = TrustPolicy(listOf(PinnedApp("valence", "io.github.namanwtf.valence", setOf(cert), DataClass.all.toSet())))
    private val app = Caller(10001, listOf(CallerPackage("io.github.namanwtf.valence", setOf(cert))))
    private val f = StoreFixture().also { it.store.consents.set("share", true) }
    private val c = SampleClient("t") { LinkHandler(Host(f), trust, "0.1.0").handle(it, app) }

    private class Host(val f: StoreFixture) : LinkHost {
        override fun store(): MemoryStore = f.store
        override fun enqueue(capture: NewCapture) = Unit
        override fun now() = f.clock
    }

    /** The fields of an item over Link, as of D418. */
    private val itemFields = setOf("id", "kind", "source", "createdAt", "title", "text", "textTruncated", "people", "dueAt", "sensitivity", "attachments")

    private fun hit(id: String): JsonObject = c.searchAll("plumber").single { it["id"]!!.jsonPrimitive.content == id }

    @Test fun anItemOverLinkHasNoOriginAndReadsTheSameWhateverItSays() {
        val id = (f.store.capture(NewCapture(CaptureSource.SHARE, ItemKind.WEB, "The plumber's page https://plumber.example/rates", createdAt = f.clock,
            origin = NewOrigin(app = "com.android.chrome"))) as CaptureResult.Stored).itemId
        assertEquals("https://plumber.example/rates", f.store.origins.of(id)!!.url)
        val got = c.get(id)
        val found = hit(id)
        assertTrue(itemFields.containsAll(got.keys), "memory.get: ${got.keys - itemFields}")
        assertTrue((itemFields + "snippet").containsAll(found.keys), "memory.search: ${found.keys - itemFields - "snippet"}")
        for (o in listOf(got, found)) assertTrue(o.toString().let { "com.android.chrome" !in it && "origin" !in it.lowercase() }, "no origin over Link yet")

        f.db.execute("UPDATE origins SET app = 'com.other', at = at + 1 WHERE item_id = ?", listOf(id))
        assertEquals(got.toString(), c.get(id).toString(), "memory.get reads the same")
        assertEquals(found.toString(), hit(id).toString(), "memory.search reads the same")
        f.db.execute("DELETE FROM origins")
        assertEquals(got.toString(), c.get(id).toString())
    }

    @Test fun aCaptureOverLinkKeepsTheCallingAppAndAnswersAsBefore() {
        val r = c.call("memory.capture", mapOf("text" to kotlinx.serialization.json.JsonPrimitive("Read later https://example.com/a")))
        assertEquals(setOf("v", "id", "status"), r.keys, "the answer has the fields it always had")
        val id = r["id"]!!.jsonPrimitive.content
        val o = f.store.origins.of(id)!!
        assertEquals("io.github.namanwtf.valence", o.app)
        assertEquals("https://example.com/a", o.url)
    }
}
