package io.github.namanwtf.engram.core.link

import io.github.namanwtf.engram.core.crypto.SealedBox
import io.github.namanwtf.engram.core.inbox.Envelope
import io.github.namanwtf.engram.core.model.FactOrigin
import io.github.namanwtf.engram.core.model.FactType
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.model.SensitiveClass
import io.github.namanwtf.engram.core.store.AuditAction
import io.github.namanwtf.engram.core.store.CaptureResult
import io.github.namanwtf.engram.core.store.MemoryStore
import io.github.namanwtf.engram.core.store.StoreFixture
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** D439, spec 3.1 and 3.2: `memory.remember` and `memory.profile` over the Link. */
class LinkFactsTest {
    private val atomCert = "ab".repeat(32)
    private val strangerCert = "cd".repeat(32)
    private val readerCert = "ef".repeat(32)
    private val onlyReadsCert = "12".repeat(32)
    private val trust = TrustPolicy(
        listOf(
            PinnedApp("atom", "io.github.namanwtf.atom", setOf(atomCert), setOf(DataClass.READ_GENERAL, DataClass.READ_PERSONAL, DataClass.WRITE, DataClass.CARDS)),
            PinnedApp("writer", "io.github.namanwtf.writer", setOf(readerCert), setOf(DataClass.WRITE)), // may write, may not read
            PinnedApp("reader", "io.github.namanwtf.reader", setOf(onlyReadsCert), setOf(DataClass.READ_GENERAL, DataClass.READ_PERSONAL)), // may read, may not write
        ),
    )
    private val atom = Caller(10001, listOf(CallerPackage("io.github.namanwtf.atom", setOf(atomCert))))
    private val writer = Caller(10003, listOf(CallerPackage("io.github.namanwtf.writer", setOf(readerCert))))
    private val stranger = Caller(10002, listOf(CallerPackage("com.example.stranger", setOf(strangerCert))))
    private val reader = Caller(10004, listOf(CallerPackage("io.github.namanwtf.reader", setOf(onlyReadsCert))))

    private class Host(var store: MemoryStore?, val f: StoreFixture) : LinkHost {
        val queued = ArrayList<NewCapture>()
        var full = false
        override fun store() = store
        override fun enqueue(capture: NewCapture) { if (full) error("the inbox is full"); queued += capture }
        override fun now() = f.clock
    }

    private lateinit var f: StoreFixture
    private lateinit var host: Host
    private lateinit var handler: LinkHandler
    private fun setUp() { f = StoreFixture(); host = Host(f.store, f); handler = LinkHandler(host, trust, "0.1.0") }
    private fun client(c: Caller = atom) = SampleClient("t") { handler.handle(it, c) }

    private fun remember(text: String, c: Caller = atom, vararg more: Pair<String, JsonElement>) =
        client(c).call("memory.remember", mapOf("text" to JsonPrimitive(text)) + more)
    private fun profile(c: Caller = atom) = client(c).call("memory.profile")
    private fun lines(c: Caller = atom) = profile(c)["lines"]!!.jsonArray.map { it.jsonObject["text"]!!.jsonPrimitive.content }
    private fun s(v: String) = JsonPrimitive(v)
    private fun error(name: String, args: String, c: Caller = atom) =
        Json.parseToJsonElement(handler.handle("""{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"v":1,"name":"$name","arguments":$args}}""", c)).jsonObject["error"]!!.jsonObject

    @Test fun toolsListOffersBothAndTheyAreServed() {
        setUp()
        val tools = client(stranger).tools()
        assertTrue("memory.profile" in tools && "memory.remember" in tools)
        assertEquals(tools.toSet(), LinkHandler.TOOL_NAMES)
        // the next slice's tools are still not offered (D438)
        assertEquals(-32601, error("memory.annotate", "{}")["code"]!!.jsonPrimitive.int)
        assertEquals(-32601, error("todo.add", "{}")["code"]!!.jsonPrimitive.int)
    }

    @Test fun rememberStoresAndAnswersInTheContractShape() {
        setUp()
        val r = remember("Prefers window seats", atom, "type" to s("pref"), "source" to s("chat"))
        assertEquals(1, r["v"]!!.jsonPrimitive.int)
        assertEquals("stored", r["status"]!!.jsonPrimitive.content)
        val id = r["id"]!!.jsonPrimitive.content
        assertTrue(id.startsWith("f_"))
        assertEquals(emptyList(), r["superseded"]!!.jsonArray.toList())
        assertFalse(r["gated"]!!.jsonPrimitive.boolean); assertFalse(r["duplicate"]!!.jsonPrimitive.boolean)
        val k = f.store.facts.get(id)!!
        assertEquals(FactType.PREF, k.type); assertEquals("chat", k.source)
        // who wrote it is the pinned name, never what the caller says
        assertEquals("atom", k.author)
        // the same again is a duplicate
        val again = remember("prefers  WINDOW seats", atom, "type" to s("pref"))
        assertEquals(id, again["id"]!!.jsonPrimitive.content); assertTrue(again["duplicate"]!!.jsonPrimitive.boolean)
        // the audit names the app and what came of it, never the words
        val log = f.store.audit.list(10).filter { it.action == AuditAction.REMEMBER }
        assertEquals(listOf("duplicate", "stored"), log.map { it.detail })
        assertTrue(log.all { it.actor == "io.github.namanwtf.atom" && it.dataClass == DataClass.WRITE })
    }

    @Test fun supersedesClosesTheOldFactForAReader() {
        setUp()
        val old = remember("Works at Acme")["id"]!!.jsonPrimitive.content
        f.clock += 60_000
        val r = remember("Works at Globex", atom, "supersedes" to JsonArray(listOf(s(old))), "validFrom" to JsonPrimitive(f.clock - 1000))
        assertEquals(listOf(old), r["superseded"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals(f.clock - 1000, f.store.facts.get(old)!!.validTo)
        assertEquals(listOf("Works at Globex"), lines())
        // a single id is read as a list of one
        val third = remember("Works at Initech", atom, "supersedes" to s(r["id"]!!.jsonPrimitive.content))
        assertEquals(1, third["superseded"]!!.jsonArray.size)
    }

    @Test fun aCallerThatMayNotReadClosesNothing() {
        setUp()
        val old = remember("Works at Acme")["id"]!!.jsonPrimitive.content
        val r = remember("Works at Globex", writer, "supersedes" to JsonArray(listOf(s(old))))
        assertEquals("stored", r["status"]!!.jsonPrimitive.content)
        assertEquals(emptyList(), r["superseded"]!!.jsonArray.toList())
        assertNull(f.store.facts.get(old)!!.validTo)
        assertEquals("writer", f.store.facts.get(r["id"]!!.jsonPrimitive.content)!!.author)
        // and may not read the profile
        val e = assertFailsWith<LinkException> { profile(writer) }
        assertEquals(-32003, e.code); assertEquals(DataClass.READ_PERSONAL, e.dataClass)
    }

    @Test fun aGuessIsGated() {
        setUp()
        val r = remember("Likes jazz", atom, "origin" to s("inferred"), "confidence" to JsonPrimitive(0.6))
        assertTrue(r["gated"]!!.jsonPrimitive.boolean)
        assertEquals(emptyList(), lines())
        assertEquals(FactOrigin.INFERRED, f.store.facts.get(r["id"]!!.jsonPrimitive.content)!!.origin)
        assertEquals("gated", f.store.audit.list(10).first { it.action == AuditAction.REMEMBER }.detail)
    }

    @Test fun secretsAndRejectedTextsAreRefused() {
        setUp()
        for (t in listOf("My OTP is 482913", "Card 4111 1111 1111 1111", "PAN ABCDE1234F")) {
            val r = remember(t)
            assertEquals("refused", r["status"]!!.jsonPrimitive.content, t)
            assertEquals("secret", r["reason"]!!.jsonPrimitive.content, t)
            assertNull(r["id"])
        }
        val id = remember("Is a cat")["id"]!!.jsonPrimitive.content
        assertTrue(f.store.facts.reject(id))
        assertEquals("rejected", remember("is a CAT")["reason"]!!.jsonPrimitive.content)
        assertEquals(0, f.store.facts.all().size)
        assertEquals(listOf("refused rejected", "stored", "refused secret", "refused secret", "refused secret"),
            f.store.audit.list(10).filter { it.action == AuditAction.REMEMBER }.map { it.detail })
    }

    @Test fun theClassIsRaisedNeverLowered() {
        setUp()
        val a = remember("Likes tea", atom, "sensitive" to s("money"))["id"]!!.jsonPrimitive.content
        assertEquals(SensitiveClass.MONEY, f.store.facts.get(a)!!.sensitive)
        val b = remember("Takes insulin", atom, "sensitive" to JsonPrimitive(null as String?))["id"]!!.jsonPrimitive.content
        assertEquals(SensitiveClass.HEALTH, f.store.facts.get(b)!!.sensitive)
        assertEquals(emptyList(), lines())
    }

    @Test fun badArgumentsAreInvalidParams() {
        setUp()
        val long = "x".repeat(301)
        for (args in listOf(
            "{}", """{"text":"   "}""", """{"text":7}""", """{"text":"$long"}""", """{"text":"a","type":"opinion"}""",
            """{"text":"a","origin":"guess"}""", """{"text":"a","sensitive":"food"}""", """{"text":"a","confidence":2}""",
            """{"text":"a","confidence":"high"}""", """{"text":"a","validFrom":"today"}""", """{"text":"a","validFrom":-1}""",
            """{"text":"a","validFrom":20,"validTo":10}""", """{"text":"a","validTo":10}""", """{"text":"a","supersedes":[7]}""", """{"text":"a","supersedes":{}}""", """{"text":"a","supersedes":["f_A B"]}""", """{"text":"a","supersedes":["${"f".repeat(201)}"]}""",
            """{"text":"a","supersedes":[${(0..10).joinToString(",") { "\"f_$it\"" }}]}""", """{"text":"a","about":"${"y".repeat(81)}"}""",
            """{"text":"a","source":"${"y".repeat(81)}"}""", """{"text":"a","type":3}""",
        )) {
            val e = error("memory.remember", args)
            assertEquals(-32602, e["code"]!!.jsonPrimitive.int, args)
            assertEquals("invalid_params", e["data"]!!.jsonObject["name"]!!.jsonPrimitive.content, args)
        }
        assertEquals(0, f.store.facts.all().size)
        // nulls are absent, unknown fields ignored
        assertEquals("stored", client().call("memory.remember", mapOf("text" to s("a"), "about" to JsonPrimitive(null as String?), "future" to s("x")))["status"]!!.jsonPrimitive.content)
    }

    @Test fun aStrangerNeedsApprovalToWrite() {
        setUp()
        val e = assertFailsWith<LinkException> { remember("Likes tea", stranger) }
        assertEquals(-32003, e.code); assertEquals(DataClass.WRITE, e.dataClass)
        val p = assertFailsWith<LinkException> { profile(stranger) }
        assertEquals(-32003, p.code); assertEquals(DataClass.READ_PERSONAL, p.dataClass)
        // general reading is not enough for the profile
        LinkConsents(f.db) { f.clock }.grant("com.example.stranger", strangerCert, DataClass.READ_GENERAL)
        assertEquals(-32003, assertFailsWith<LinkException> { profile(stranger) }.code)
        LinkConsents(f.db) { f.clock }.grant("com.example.stranger", strangerCert, DataClass.READ_PERSONAL)
        assertEquals(emptyList(), lines(stranger))
        assertEquals(0, f.store.facts.all().size)
    }

    @Test fun lockedRememberIsQueuedForAPinnedWriterOnly() {
        setUp()
        host.store = null
        val r = remember("Likes tea", atom, "origin" to s("user"))
        assertEquals("queued", r["status"]!!.jsonPrimitive.content)
        assertTrue(r["queuedId"]!!.jsonPrimitive.content.startsWith("q_"))
        val q = host.queued.single()
        assertEquals("Likes tea", q.fact!!.text); assertEquals("atom", q.fact!!.author); assertEquals(FactOrigin.USER, q.fact!!.origin)
        assertEquals("", q.text)
        // a secret is refused before anything is sealed
        assertEquals("secret", remember("My OTP is 482913")["reason"]!!.jsonPrimitive.content)
        assertEquals(1, host.queued.size)
        // a stranger, a pinned app that may not write, and the profile, are locked
        assertEquals(-32001, assertFailsWith<LinkException> { remember("Likes tea", stranger) }.code)
        assertEquals(-32001, assertFailsWith<LinkException> { remember("Likes tea", reader) }.code)
        assertEquals(-32001, assertFailsWith<LinkException> { profile() }.code)
        // a full inbox: busy, with when to try again
        host.full = true
        val busy = error("memory.remember", """{"text":"Likes coffee"}""")
        assertEquals(-32006, busy["code"]!!.jsonPrimitive.int)
        assertEquals("busy", busy["data"]!!.jsonObject["name"]!!.jsonPrimitive.content)
        assertEquals(LinkHandler.BUSY_BACKLOG_RETRY_MS, busy["data"]!!.jsonObject["retryAfterMs"]!!.jsonPrimitive.long)
        assertEquals(900_000L, LinkHandler.BUSY_BACKLOG_RETRY_MS) // the most the addendum lets Engram say (section 1)
        // filed at the next unlock: remembered, not a note
        host.store = f.store
        val filed = assertIs<CaptureResult.Stored>(f.store.capture(q))
        assertEquals(listOf("Likes tea"), lines())
        assertEquals(filed.itemId, profile()["lines"]!!.jsonArray.single().jsonObject["id"]!!.jsonPrimitive.content)
    }

    /** A fact queued by an app that may not read facts closes nothing when it is filed, after the envelope's round trip too. */
    @Test fun aQueuedFactFromAnAppThatMayNotReadClosesNothing() {
        setUp()
        val old = remember("Works at Acme")["id"]!!.jsonPrimitive.content
        host.store = null
        assertEquals("queued", remember("Works at Globex", writer, "supersedes" to JsonArray(listOf(s(old))))["status"]!!.jsonPrimitive.content)
        val q = host.queued.single()
        assertFalse(q.fact!!.canSupersede)
        val kp = SealedBox.generateKeyPair()
        val filed = Envelope.open(kp.private.encoded, kp.public.encoded, Envelope.seal(kp.public.encoded, q))
        host.store = f.store
        assertIs<CaptureResult.Stored>(f.store.capture(filed))
        assertNull(f.store.facts.get(old)!!.validTo)
        assertEquals(setOf("Works at Acme", "Works at Globex"), lines().toSet())
    }

    @Test fun theProfileShapeOrderAndCap() {
        setUp()
        val a = remember("Prefers window seats", atom, "type" to s("pref"))["id"]!!.jsonPrimitive.content; f.clock += 1000
        remember("Works at Acme"); f.clock += 1000
        remember("Check the cache first", atom, "type" to s("lesson")); f.clock += 1000
        remember("Has asthma"); f.clock += 1000
        val p = profile()
        assertEquals(1, p["v"]!!.jsonPrimitive.int)
        assertEquals(1200, p["capChars"]!!.jsonPrimitive.int)
        assertEquals(listOf("Works at Acme", "Prefers window seats"), lines())
        val first = p["lines"]!!.jsonArray.first().jsonObject
        assertEquals(setOf("id", "text", "source", "updatedAt"), first.keys)
        assertEquals("atom", first["source"]!!.jsonPrimitive.content)
        f.store.facts.setPinned(a, true)
        assertEquals(listOf("Prefers window seats", "Works at Acme"), lines())
        for (i in 0 until 10) { remember("Fact $i " + "z".repeat(250)); f.clock += 1000 }
        val capped = lines()
        assertTrue(capped.all { it.length <= 200 })
        assertTrue(capped.sumOf { it.length + 1 } <= 1200)
        assertEquals("Prefers window seats", capped.first())
        // each read is in the audit, with how many lines it gave
        val read = f.store.audit.list(1).first()
        assertEquals(AuditAction.PROFILE, read.action); assertEquals(capped.size, read.n); assertEquals(DataClass.READ_PERSONAL, read.dataClass)
        assertTrue(AuditAction.PROFILE in AuditAction.reads)
    }
}
