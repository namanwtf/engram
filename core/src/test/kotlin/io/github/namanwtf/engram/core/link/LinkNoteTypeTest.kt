package io.github.namanwtf.engram.core.link

import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.model.NoteType
import io.github.namanwtf.engram.core.store.MemoryStore
import io.github.namanwtf.engram.core.store.StoreFixture
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A note's type (D425) is shown on the Note screen only. Cosmos Link does not hand it out yet (that waits for step 6), so an item of
 * memory.search and memory.get has the same fields as before and reads the same, byte for byte, after the person changes its type.
 */
class LinkNoteTypeTest {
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

    /** The fields of an item over Link, as of D418; a new one is a change of the contract, not of this build. */
    private val itemFields = setOf("id", "kind", "source", "createdAt", "title", "text", "textTruncated", "people", "dueAt", "sensitivity", "attachments")

    private fun hit(id: String): JsonObject = c.searchAll("plumber").single { it["id"]!!.jsonPrimitive.content == id }

    @Test fun anItemOverLinkHasNoTypeAndReadsTheSameAfterThePersonGivesOne() {
        val id = f.note("The plumber comes on Tuesday morning, keep the gate open")
        val got = c.get(id)
        val found = hit(id)
        assertTrue(itemFields.containsAll(got.keys), "memory.get: ${got.keys - itemFields}")
        assertTrue((itemFields + "snippet").containsAll(found.keys), "memory.search: ${found.keys - itemFields - "snippet"}")
        for (o in listOf(got, found)) assertTrue(o.keys.none { "type" in it.lowercase() }, "no type over Link yet")

        assertTrue(f.store.setType(id, NoteType.LEARNED))
        assertEquals(got.toString(), c.get(id).toString(), "memory.get reads the same")
        assertEquals(found.toString(), hit(id).toString(), "memory.search reads the same")
    }
}
