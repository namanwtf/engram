package io.github.namanwtf.engram.core.link

import io.github.namanwtf.engram.core.extract.Direction
import io.github.namanwtf.engram.core.extract.Extraction
import io.github.namanwtf.engram.core.extract.ExtractionKind
import io.github.namanwtf.engram.core.extract.QuestionAttrs
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewAttachment
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.search.Embedder
import io.github.namanwtf.engram.core.search.HashingEmbedder
import io.github.namanwtf.engram.core.store.Audit
import io.github.namanwtf.engram.core.store.AuditAction
import io.github.namanwtf.engram.core.store.MemoryStore
import io.github.namanwtf.engram.core.store.SearchEngine
import io.github.namanwtf.engram.core.store.StoreFixture
import io.github.namanwtf.engram.core.store.StubExtractor
import io.github.namanwtf.engram.core.db.count
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The review fixes of Cosmos Link: one read rule, bounded and signed paging, real response sizes, files, caps. */
class LinkHardeningTest {
    private val aCert = "ab".repeat(32)
    private val appId = "com.example.app"
    private val trust = TrustPolicy(listOf(PinnedApp("valence", "io.github.namanwtf.valence", setOf(aCert), setOf(DataClass.READ_GENERAL, DataClass.READ_PERSONAL, DataClass.WRITE, DataClass.CARDS))))
    private val valence = Caller(1, listOf(CallerPackage("io.github.namanwtf.valence", setOf(aCert))))
    private val app = Caller(2, listOf(CallerPackage(appId, setOf(aCert))))
    private val other = Caller(3, listOf(CallerPackage("com.example.other", setOf(aCert))))

    private class Host(var store: MemoryStore?, val f: StoreFixture) : LinkHost {
        override fun store() = store
        override fun enqueue(capture: NewCapture) {}
        override fun now() = f.clock
    }

    private lateinit var f: StoreFixture
    private lateinit var host: Host
    private lateinit var handler: LinkHandler

    private fun setUp(extractor: io.github.namanwtf.engram.core.extract.Extractor = io.github.namanwtf.engram.core.extract.RuleExtractor, embedder: Embedder = HashingEmbedder(), limits: LinkLimits = LinkLimits()) {
        f = StoreFixture(extractor = extractor, embedder = embedder)
        host = Host(f.store, f)
        handler = LinkHandler(host, trust, "0.1.0", limits = limits)
    }

    private fun client(c: Caller, h: LinkHandler = handler) = SampleClient("t") { h.handle(it, c) }
    private fun consents() = LinkConsents(f.db) { f.clock }
    private fun grant(cls: String, pkg: String = appId) = consents().grant(pkg, aCert, cls)
    private fun id(o: kotlinx.serialization.json.JsonObject) = o["id"]!!.jsonPrimitive.content
    private fun item(text: String, sens: Sensitivity, attachments: List<NewAttachment> = emptyList()): String {
        val id = f.note(text, attachments = attachments)
        f.store.updateItem(id, sensitivity = sens)
        return id
    }
    private fun err(block: () -> Unit): LinkException = assertFailsWith<LinkException> { block() }
    private fun raw(c: Caller, method: String, params: String, id: String = "1") = handler.handle("""{"jsonrpc":"2.0","id":$id,"method":"$method","params":$params}""", c)
    private fun code(s: String) = Regex("\"code\":(-?\\d+)").find(s)?.groupValues?.get(1)?.toInt()

    // ---- B1: one read rule ------------------------------------------------------------------------------------------------

    /** What an app sees of three items (one per class), by search, by get and by open: the three must always agree. */
    private data class View(val search: Set<String>, val get: Set<String>, val open: Set<String>)

    private fun view(c: Caller, ids: Map<Sensitivity, String>, files: Map<Sensitivity, String>): View {
        val cl = client(c)
        val search = runCatching { cl.searchAll("memo").map { id(it) } }.getOrDefault(emptyList()).toSet()
        val get = ids.filterValues { runCatching { cl.get(it) }.isSuccess }.values.toSet()
        val open = files.filterValues { uri -> (handler.openFile(uri, c) as? LinkHandler.FileResult.Ok)?.also { it.close() } != null }.keys.map { ids[it]!! }.toSet()
        return View(search, get, open)
    }

    private fun threeItems(): Pair<Map<Sensitivity, String>, Map<Sensitivity, String>> {
        val ids = LinkedHashMap<Sensitivity, String>(); val files = LinkedHashMap<Sensitivity, String>()
        for (s in Sensitivity.entries) {
            val id = item("memo about ${s.wire}", s, listOf(NewAttachment("image", "image/png", ByteArray(100) { it.toByte() })))
            ids[s] = id
            files[s] = "engram://file/" + f.store.getItem(id)!!.attachments.single().id
        }
        return ids to files
    }

    @Test fun searchGetAndOpenAlwaysAgreeWhateverTheUserApprovedOrRevoked() {
        setUp()
        val (ids, files) = threeItems()
        fun agree(expected: Set<Sensitivity>) {
            val v = view(app, ids, files)
            val want = expected.map { ids[it]!! }.toSet()
            assertEquals(want, v.search, "search shows $expected"); assertEquals(want, v.get, "get answers for $expected"); assertEquals(want, v.open, "open serves $expected")
        }
        agree(emptySet())
        grant(DataClass.READ_PERSONAL) // approving personal approves general with it
        agree(setOf(Sensitivity.GENERAL, Sensitivity.PERSONAL))
        grant(DataClass.READ_SENSITIVE)
        agree(Sensitivity.entries.toSet())
        // the review's case: revoke personal while sensitive "stays granted" -> sensitive goes too, and every path says the same
        consents().revoke(appId, DataClass.READ_PERSONAL)
        agree(setOf(Sensitivity.GENERAL))
        consents().revoke(appId, DataClass.READ_GENERAL)
        agree(emptySet())
        // an app approved for sensitive only through a pinned-style exact set: nothing in between is guessed
        grant(DataClass.READ_SENSITIVE)
        agree(Sensitivity.entries.toSet())
    }

    @Test fun anAppApprovedOnlyForPersonalCanGetAGeneralItem() {
        setUp()
        val general = item("memo general", Sensitivity.GENERAL)
        grant(DataClass.READ_PERSONAL)
        assertEquals(general, id(client(app).get(general)))
        val sensitive = item("memo secret", Sensitivity.SENSITIVE)
        assertEquals(DataClass.READ_SENSITIVE, err { client(app).get(sensitive) }.dataClass)
    }

    @Test fun aRefusalOfGeneralReadsIsNotAskedAgainForAnyHigherClass() {
        setUp()
        val personal = item("memo personal", Sensitivity.PERSONAL)
        consents().deny(appId, aCert, DataClass.READ_GENERAL)
        assertEquals(-32002, err { client(app).searchAll("memo") }.code)
        assertEquals(-32002, err { client(app).get(personal) }.code, "personal went with general")
    }

    @Test fun forgetUsesTheSameReadRuleAsTheOtherTools() {
        setUp()
        val personal = item("memo personal", Sensitivity.PERSONAL)
        val sensitive = item("memo sensitive", Sensitivity.SENSITIVE)
        grant(DataClass.READ_PERSONAL); grant(DataClass.WRITE)
        assertEquals("pending_confirmation", client(app).forget(personal)["status"]!!.jsonPrimitive.content)
        assertEquals(DataClass.READ_SENSITIVE, err { client(app).forget(sensitive) }.dataClass)
    }

    // ---- cards ------------------------------------------------------------------------------------------------------------

    private fun questionExtractor() = StubExtractor { text, ctx ->
        if ("?" in text && ctx.direction == Direction.INCOMING)
            listOf(Extraction(ExtractionKind.QUESTION, "can you send the deck?", 0, text.length, 0.9f, "stub", attrs = mapOf(QuestionAttrs.ASKED_OF to "me")))
        else emptyList()
    }

    @Test fun cardsFollowTheReadClassOfTheirItem() {
        setUp(questionExtractor())
        val asked = f.note("Hi. Can you send the deck?", direction = Direction.INCOMING, sender = "Asha", thread = "t", kind = ItemKind.MESSAGE)
        f.store.updateItem(asked, sensitivity = Sensitivity.SENSITIVE)
        grant(DataClass.CARDS); grant(DataClass.READ_PERSONAL)
        val c = client(app)
        assertEquals(0, c.cardsAll().size, "a card of a sensitive item is not listed to an app that may read personal")
        f.store.updateItem(asked, sensitivity = Sensitivity.PERSONAL)
        val card = c.cardsAll().single()
        f.store.updateItem(asked, sensitivity = Sensitivity.SENSITIVE) // the card follows its item at once
        assertEquals(DataClass.READ_SENSITIVE, err { c.act(card["id"]!!.jsonPrimitive.content, "dismiss") }.dataClass)
        assertEquals("open", f.db.query("SELECT state FROM cards WHERE id = ?", listOf(card["id"]!!.jsonPrimitive.content)) { it.getString(0) }.single(), "nothing was done")
        grant(DataClass.READ_SENSITIVE)
        assertEquals("done", c.act(card["id"]!!.jsonPrimitive.content, "dismiss")["status"]!!.jsonPrimitive.content)
    }

    @Test fun cardsNeedAReadClassAsWellAsTheCardsClass() {
        setUp(questionExtractor())
        f.note("Hi. Can you send the deck?", direction = Direction.INCOMING, sender = "Asha", thread = "t", kind = ItemKind.MESSAGE)
        grant(DataClass.CARDS)
        assertEquals(DataClass.READ_GENERAL, err { client(app).cardsAll() }.dataClass)
        assertEquals(DataClass.READ_GENERAL, err { client(app).act("anything", "open") }.dataClass, "not told whether the card exists")
    }

    // ---- nothing is looked up before the grants are checked ---------------------------------------------------------------

    @Test fun aCallerWithNoGrantCannotTellARealIdFromAMissingOne() {
        setUp(questionExtractor())
        val real = item("memo real", Sensitivity.GENERAL, listOf(NewAttachment("image", "image/png", ByteArray(10))))
        val fileId = f.store.getItem(real)!!.attachments.single().id
        val nobody = client(other)
        fun shape(block: () -> Unit) = err(block).let { Triple(it.code, it.name, it.dataClass) }
        assertEquals(shape { nobody.get("01NOSUCHITEM") }, shape { nobody.get(real) })
        assertEquals(shape { nobody.forget("01NOSUCHITEM") }, shape { nobody.forget(real) })
        assertEquals(shape { nobody.act("nope", "open") }, shape { nobody.act("reply_owed:$real", "open") })
        val a = handler.openFile("engram://file/$fileId", other); val b = handler.openFile("engram://file/NOSUCHFILE", other)
        assertTrue(a is LinkHandler.FileResult.Denied && b is LinkHandler.FileResult.Denied)
        assertEquals((a as LinkHandler.FileResult.Denied).dataClass, (b as LinkHandler.FileResult.Denied).dataClass)
        assertEquals(a.approvable, b.approvable)
        // a caller with only write also learns nothing from forget about ids it may not read
        grant(DataClass.WRITE, "com.example.other")
        assertEquals(shape { nobody.forget("01NOSUCHITEM") }, shape { nobody.forget(real) })
    }

    @Test fun getSaysTheKindOfEachFile() {
        setUp()
        val id = item("memo with a picture", Sensitivity.GENERAL, listOf(NewAttachment("image", "image/png", ByteArray(100)), NewAttachment("file", "application/pdf", ByteArray(50))))
        grant(DataClass.READ_GENERAL)
        val files = client(app).get(id)["attachments"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("image", "file"), files.map { it["kind"]!!.jsonPrimitive.content })
        assertEquals(listOf("image/png", "application/pdf"), files.map { it["mime"]!!.jsonPrimitive.content })
    }

    @Test fun anArchivedItemIsNotFoundByGetOrOpenJustAsSearchHidesIt() {
        setUp()
        val id = item("memo archived", Sensitivity.GENERAL, listOf(NewAttachment("image", "image/png", ByteArray(10))))
        val uri = "engram://file/" + f.store.getItem(id)!!.attachments.single().id
        grant(DataClass.READ_GENERAL); grant(DataClass.WRITE)
        assertEquals(1, client(app).searchAll("memo").size)
        f.db.execute("UPDATE items SET state = 'archived' WHERE id = ?", listOf(id))
        assertEquals(0, client(app).searchAll("memo").size)
        assertEquals(-32005, err { client(app).get(id) }.code)
        assertEquals(-32005, err { client(app).forget(id) }.code)
        assertEquals(LinkHandler.FileResult.NotFound, handler.openFile(uri, app))
    }

    @Test fun searchResultsCarryNoScore() {
        setUp()
        item("memo ranked", Sensitivity.GENERAL)
        grant(DataClass.READ_GENERAL)
        val hit = client(app).searchAll("memo").single()
        assertFalse("score" in hit)
        assertTrue("snippet" in hit)
    }

    // ---- open(uri) --------------------------------------------------------------------------------------------------------

    private fun bytesOf(n: Int) = ByteArray(n) { (it * 31 + 7).toByte() }
    private fun fileItem(sens: Sensitivity, bytes: ByteArray): String {
        val id = item("memo file", sens, listOf(NewAttachment("file", "application/octet-stream", bytes)))
        return "engram://file/" + f.store.getItem(id)!!.attachments.single().id
    }

    @Test fun openServesTheDecryptedBytesToAGrantedCaller() {
        setUp()
        val bytes = bytesOf(300_000) // several 64 KiB chunks
        val uri = fileItem(Sensitivity.PERSONAL, bytes)
        grant(DataClass.READ_PERSONAL)
        val ok = assertNotNull(handler.openFile(uri, app) as? LinkHandler.FileResult.Ok)
        assertEquals(bytes.size.toLong(), ok.size); assertEquals("application/octet-stream", ok.mime)
        val out = ByteArrayOutputStream()
        ok.copyTo(out)
        assertContentEquals(bytes, out.toByteArray())
        assertTrue(f.store.audit.list(10).any { it.action == AuditAction.OPEN && it.actor == appId })
    }

    @Test fun openRefusesWhatTheCallerMayNotReadAndSaysWhetherItCanAsk() {
        setUp()
        val uri = fileItem(Sensitivity.SENSITIVE, bytesOf(100))
        grant(DataClass.READ_PERSONAL)
        val denied = handler.openFile(uri, app) as LinkHandler.FileResult.Denied
        assertEquals(DataClass.READ_SENSITIVE, denied.dataClass); assertTrue(denied.approvable)
        consents().deny(appId, aCert, DataClass.READ_SENSITIVE)
        assertFalse((handler.openFile(uri, app) as LinkHandler.FileResult.Denied).approvable, "the user already said no")
        // a caller nobody has approved
        assertTrue(handler.openFile(uri, other) is LinkHandler.FileResult.Denied)
        // refusals are in the log
        assertTrue(f.store.audit.list(20).any { it.action == AuditAction.REFUSED && !it.allowed })
    }

    @Test fun openWhileLockedAndForBadIds() {
        setUp()
        val uri = fileItem(Sensitivity.GENERAL, bytesOf(10))
        grant(DataClass.READ_GENERAL)
        assertNotNull(handler.openFile(uri, app) as? LinkHandler.FileResult.Ok)?.close()
        for (bad in listOf("engram://file/", "engram://file/../../etc/passwd", "engram://file/a b", "engram://file/a/b", "file:///etc/passwd", "engram://file/" + "a".repeat(65), "engram://file/ünï", "engram://file/a;b", "", "engram://files/x")) {
            assertEquals(LinkHandler.FileResult.NotFound, handler.openFile(bad, app), "id: $bad")
        }
        assertEquals(LinkHandler.FileResult.NotFound, handler.openFile("engram://file/NOSUCHFILE", app))
        host.store = null
        assertEquals(LinkHandler.FileResult.Locked, handler.openFile(uri, app))
        assertEquals(LinkHandler.FileResult.Locked, handler.openFile("engram://file/NOSUCHFILE", other), "locked is said before anything else")
    }

    @Test fun openRefusesFilesOverTheCapAndNeverReadsThem() {
        setUp(limits = LinkLimits(maxOpenBytes = 1_000))
        val uri = fileItem(Sensitivity.GENERAL, bytesOf(1_001))
        val small = fileItem(Sensitivity.GENERAL, bytesOf(1_000))
        grant(DataClass.READ_GENERAL)
        assertEquals(LinkHandler.FileResult.TooLarge, handler.openFile(uri, app))
        assertNotNull(handler.openFile(small, app) as? LinkHandler.FileResult.Ok)?.close()
        assertEquals(32L * 1024 * 1024, LinkHandler.MAX_OPEN_BYTES)
        assertTrue(f.store.audit.list(10).none { it.action == AuditAction.OPEN && it.n == 1 && it.actor == appId && it.detail == "big" })
    }

    @Test fun theCopyStopsWhenEngramLocksMidwayAndWhenTheFileIsOverTheCap() {
        setUp()
        val uri = fileItem(Sensitivity.GENERAL, bytesOf(400_000))
        grant(DataClass.READ_GENERAL)
        val ok = handler.openFile(uri, app) as LinkHandler.FileResult.Ok
        var chunks = 0
        val locking = object : OutputStream() {
            override fun write(b: Int) {}
            override fun write(b: ByteArray, off: Int, len: Int) { if (++chunks == 2) host.store = null }
        }
        assertFailsWith<IOException> { ok.copyTo(locking) }
        assertEquals(2, chunks, "no chunk was decrypted after the lock")
        host.store = f.store

        val liar = handler.openFile(uri, app) as LinkHandler.FileResult.Ok
        val capped = LinkHandler(host, trust, "0.1.0", limits = LinkLimits(maxOpenBytes = 100_000))
        // the cap is also counted while copying, whatever the stored size says
        f.db.execute("UPDATE attachments SET size = 5")
        val c = capped.openFile(uri, app) as LinkHandler.FileResult.Ok
        assertFailsWith<IOException> { c.copyTo(ByteArrayOutputStream()) }
        liar.close()
    }

    @Test fun aSourceThatWasNotCopiedCanBeClosedAndCannotBeUsedAfterwards() {
        setUp()
        val uri = fileItem(Sensitivity.GENERAL, bytesOf(10))
        grant(DataClass.READ_GENERAL)
        val ok = handler.openFile(uri, app) as LinkHandler.FileResult.Ok
        ok.close()
        assertFailsWith<IllegalStateException> { ok.copyTo(ByteArrayOutputStream()) }
    }

    // ---- S2: cursors ------------------------------------------------------------------------------------------------------

    private fun cursor(raw: String) = Base64.getUrlEncoder().withoutPadding().encodeToString(raw.toByteArray())
    private fun search(c: Caller, query: String, cursor: String? = null, limit: Int = 10, extra: Map<String, kotlinx.serialization.json.JsonElement> = emptyMap()) =
        client(c).call("memory.search", buildMap { put("query", JsonPrimitive(query)); put("limit", JsonPrimitive(limit)); cursor?.let { put("cursor", JsonPrimitive(it)) }; putAll(extra) })

    @Test fun aForgedOrMalformedCursorIsRefusedAndNeverWidensTheResults() {
        setUp()
        repeat(30) { item("memo number $it", Sensitivity.GENERAL) }
        grant(DataClass.READ_GENERAL)
        val first = search(app, "memo")
        val good = first["nextCursor"]!!.jsonPrimitive.content
        assertEquals(10, search(app, "memo", good)["items"]!!.jsonArray.size)
        val forged = listOf(
            cursor("5.00000000000000000000000000000000"), cursor("0.00000000000000000000000000000000"), cursor("9999.00000000000000000000000000000000"),
            cursor("-1.00000000000000000000000000000000"), cursor("x.y"), cursor("10"), cursor("."), cursor("10.zz"),
            "!!!", "A".repeat(500), good + "A", good.dropLast(2), cursor(String(Base64.getUrlDecoder().decode(good)).replaceFirst(Regex("^\\d+"), "20")),
        )
        for (c in forged) assertEquals(-32602, err { search(app, "memo", c) }.code, "cursor $c")
    }

    @Test fun aCursorIsBoundToTheCallerTheQueryTheFiltersTheGrantsAndTheProcess() {
        setUp()
        repeat(30) { item("memo number $it", Sensitivity.GENERAL); f.clock += 1000 }
        grant(DataClass.READ_GENERAL); grant(DataClass.READ_GENERAL, "com.example.other")
        val c = search(app, "memo")["nextCursor"]!!.jsonPrimitive.content
        assertEquals(-32602, err { search(other, "memo", c) }.code, "another app")
        assertEquals(-32602, err { search(app, "number", c) }.code, "another query")
        assertEquals(-32602, err { search(app, "memo", c, extra = mapOf("kinds" to JsonArray(listOf(JsonPrimitive("note"))))) }.code, "other filters")
        assertEquals(-32602, err { search(app, "memo", c, extra = mapOf("since" to JsonPrimitive(5))) }.code)
        // the same cursor from a handler of another process (another key) is no good
        val reborn = LinkHandler(host, trust, "0.1.0")
        assertEquals(-32602, err { client(app, reborn).call("memory.search", mapOf("query" to JsonPrimitive("memo"), "cursor" to JsonPrimitive(c))) }.code)
        // when the user changes the grants the cursor ends too: it must not carry a wider view over
        grant(DataClass.READ_PERSONAL)
        assertEquals(-32602, err { search(app, "memo", c) }.code)
    }

    @Test fun pagingStopsAtThePoolAndTheLastPageHasNoCursor() {
        setUp()
        repeat(SearchEngine.POOL + 30) { item("memo number $it", Sensitivity.GENERAL) }
        grant(DataClass.READ_GENERAL)
        val all = client(app).searchAll("memo", pageSize = 50)
        assertEquals(SearchEngine.POOL, all.size, "a query returns at most the pool over all its pages")
        assertEquals(SearchEngine.POOL, all.map { id(it) }.toSet().size)
        val emptyAll = client(app).searchAll("", pageSize = 50)
        assertEquals(SearchEngine.POOL, emptyAll.size)
    }

    @Test fun theEngineNeverOverflowsOrReadsPastItsPool() {
        setUp()
        repeat(60) { item("memo number $it", Sensitivity.GENERAL) }
        val s = f.store.search
        assertTrue(s.search("", Int.MAX_VALUE, 0).size <= SearchEngine.POOL)
        assertEquals(0, s.search("", 10, Int.MAX_VALUE).size)
        assertEquals(0, s.search("", Int.MAX_VALUE, Int.MAX_VALUE).size)
        assertEquals(0, s.search("memo", 10, SearchEngine.POOL).size)
        assertEquals(0, s.search("memo", 10, -1).size)
        assertEquals(0, s.search("memo", 0, 0).size)
        assertEquals(10, s.search("memo", 10, 0).size)
        assertEquals(0, s.search("memo", 10, 60).size, "past the last hit")
        assertTrue(s.search("memo", 10, SearchEngine.POOL - 1).size <= 1)
    }

    // ---- S9: load -----------------------------------------------------------------------------------------------------------

    @Test fun aLongQueryIsRefused() {
        setUp()
        grant(DataClass.READ_GENERAL)
        assertEquals(-32602, err { search(app, "x".repeat(LinkHandler.MAX_QUERY_CHARS + 1)) }.code)
        search(app, "x".repeat(LinkHandler.MAX_QUERY_CHARS))
    }

    private class BlockingEmbedder(private val inner: Embedder = HashingEmbedder()) : Embedder {
        @Volatile var armed = false
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        override val modelId get() = inner.modelId
        override val dim get() = inner.dim
        override fun embed(text: String): FloatArray {
            if (armed) { entered.countDown(); release.await(10, TimeUnit.SECONDS) }
            return inner.embed(text)
        }
    }

    @Test fun aCallerGetsOneSearchAtATimeAndTheNextIsToldToWait() {
        val embedder = BlockingEmbedder()
        setUp(embedder = embedder)
        item("memo something", Sensitivity.GENERAL)
        grant(DataClass.READ_GENERAL); grant(DataClass.READ_GENERAL, "com.example.other")
        embedder.armed = true
        var first: Result<Any>? = null
        val t = thread { first = runCatching { search(app, "memo") } }
        assertTrue(embedder.entered.await(10, TimeUnit.SECONDS))
        val e = err { search(app, "memo") }
        assertEquals(-32006, e.code); assertEquals("busy", e.name)
        // every busy says when to try again (spec/cosmos-link-v1-memory.md section 1, D439)
        assertEquals(LinkHandler.BUSY_IN_FLIGHT_RETRY_MS, e.data["retryAfterMs"]!!.jsonPrimitive.long)
        assertEquals(1_000L, LinkHandler.BUSY_IN_FLIGHT_RETRY_MS)
        embedder.armed = false
        embedder.release.countDown()
        t.join(10_000)
        assertTrue(first!!.isSuccess)
        search(app, "memo") // the gate is open again
    }

    // ---- S10: kinds filter --------------------------------------------------------------------------------------------------

    @Test fun theKindsFilterIsAppliedBeforePagingSoLaterMatchesAreReturned() {
        setUp()
        repeat(20) { f.note("old web page number $it", kind = ItemKind.WEB, createdAt = f.clock - 10_000_000L - it * 1000L) }
        repeat(60) { f.note("fresh note number $it", kind = ItemKind.NOTE, createdAt = f.clock - it * 1000L) }
        for (i in f.store.items(200)) f.store.updateItem(i.id, sensitivity = Sensitivity.GENERAL)
        grant(DataClass.READ_GENERAL)
        val c = client(app)
        val kinds = mapOf("kinds" to JsonArray(listOf(JsonPrimitive("web"))))
        val seen = ArrayList<String>(); var cursor: String? = null; var pages = 0
        do {
            val page = search(app, "", cursor, limit = 8, extra = kinds)
            page["items"]!!.jsonArray.forEach { seen += id(it.jsonObject); assertEquals("web", it.jsonObject["kind"]!!.jsonPrimitive.content) }
            cursor = page["nextCursor"]?.jsonPrimitive?.content; pages++
        } while (cursor != null && pages < 20)
        assertEquals(20, seen.toSet().size, "every web item, although 60 newer notes come first")
        assertEquals(3, pages, "8 + 8 + 4: more is exact")
        // a kinds list of names nobody knows matches nothing instead of everything
        assertEquals(0, search(app, "", extra = mapOf("kinds" to JsonArray(listOf(JsonPrimitive("bogus")))))["items"]!!.jsonArray.size)
        // with a query, and with since
        assertEquals(20, c.call("memory.search", mapOf("query" to JsonPrimitive("page"), "limit" to JsonPrimitive(50), "kinds" to JsonArray(listOf(JsonPrimitive("web")))))["items"]!!.jsonArray.size)
        val since = f.clock - 10_000_000L - 10_500L
        assertEquals(11, search(app, "", limit = 50, extra = kinds + ("since" to JsonPrimitive(since)))["items"]!!.jsonArray.size)
    }

    // ---- S3: response sizes -------------------------------------------------------------------------------------------------

    private fun worstResponseOf(c: Caller, h: LinkHandler = handler, query: String = "memo", pageSize: Int = 50): Triple<Int, Int, Int> {
        var worst = 0; var pages = 0
        val cl = SampleClient("t") { req -> h.handle(req, c).also { worst = maxOf(worst, it.toByteArray().size); pages++ } }
        val all = cl.searchAll(query, pageSize = pageSize, maxPages = 400)
        return Triple(all.size, worst, pages)
    }

    @Test fun escapeHeavyItemsStillFitUnderTheTargetOnEveryPage() {
        for (filler in listOf("\"", "\n", "\\", "\u0001", " ", "😀")) {
            setUp()
            repeat(60) { item("memo $it " + filler.repeat(9_000), Sensitivity.GENERAL) }
            grant(DataClass.READ_GENERAL)
            val (n, worst, pages) = worstResponseOf(app)
            assertEquals(60, n, "every item is returned for filler ${filler.codePointAt(0)}")
            assertTrue(worst < LinkHandler.MAX_BYTES, "largest response $worst")
            assertTrue(worst <= LinkHandler.TARGET_BYTES, "largest response $worst is over the target for filler ${filler.codePointAt(0)}")
            assertTrue(pages > 1)
        }
    }

    @Test fun theSizeIsMeasuredOnTheRealResponseNotAnEstimate() {
        // 4,000 quote characters are 4 KB of text but 6 times that on the wire (escaped in the body, and again in the text copy)
        setUp()
        repeat(40) { item("memo $it " + "\"".repeat(5_000), Sensitivity.GENERAL) }
        grant(DataClass.READ_GENERAL)
        val page = handler.handle("""{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"v":1,"name":"memory.search","arguments":{"query":"memo","limit":50}}}""", app)
        val items = Regex("\"id\":\"[0-9A-Z]{26}\"").findAll(page).count() / 2 // each id is in the body and again in its text copy
        assertTrue(page.toByteArray().size <= LinkHandler.TARGET_BYTES, "page is ${page.toByteArray().size} bytes")
        assertTrue(items in 1..39, "the page was cut to fit ($items items)")
        assertTrue("nextCursor" in page)
    }

    @Test fun anItemThatCannotFitIsReturnedCutAndMarkedNotRefused() {
        setUp(limits = LinkLimits(targetBytes = 3_000))
        repeat(5) { item("memo $it " + "\"".repeat(4_000), Sensitivity.GENERAL) }
        grant(DataClass.READ_GENERAL)
        val sizes = ArrayList<Int>()
        val cl = SampleClient("t") { req -> handler.handle(req, app).also { sizes += it.toByteArray().size } }
        val all = cl.searchAll("memo", pageSize = 50)
        assertEquals(5, all.size, "a client that pages always makes progress")
        assertTrue(sizes.all { it <= 3_000 }, "sizes $sizes")
        assertTrue(all.all { it["textTruncated"]?.jsonPrimitive?.content == "true" && it["text"]!!.jsonPrimitive.content.endsWith("…") })
        assertTrue(sizes.size >= 5)
    }

    @Test fun getStillRefusesAnItemOverTheTargetAndAnswersOneUnderIt() {
        setUp()
        val big = item("memo " + "\"".repeat(40_000), Sensitivity.GENERAL) // 40 KB of text, 240 KB on the wire
        val small = item("memo small", Sensitivity.GENERAL)
        grant(DataClass.READ_GENERAL)
        assertEquals(-32004, err { client(app).get(big) }.code)
        assertEquals("memo small", client(app).get(small)["text"]!!.jsonPrimitive.content)
    }

    // ---- ids and errors -----------------------------------------------------------------------------------------------------

    @Test fun theRequestIdIsAStringANumberOrNull() {
        setUp()
        fun codeFor(id: String) = code(raw(valence, "tools/list", "{}", id))
        assertNull(codeFor("1")); assertNull(codeFor("\"abc\"")); assertNull(codeFor("null")); assertNull(codeFor("1.5"))
        assertEquals(-32600, codeFor("{\"a\":1}")); assertEquals(-32600, codeFor("[1]")); assertEquals(-32600, codeFor("true"))
        assertEquals(-32600, codeFor("\"" + "x".repeat(2_000) + "\""))
        val r = raw(valence, "tools/list", "{}", "{\"a\":1}")
        assertTrue("\"id\":null" in r, "an invalid id is answered with a null id")
        assertTrue("\"id\":\"abc\"" in raw(valence, "tools/list", "{}", "\"abc\""))
        // a method that is not a string is no method
        assertEquals(-32600, code(handler.handle("""{"jsonrpc":"2.0","id":1,"method":5}""", valence)))
        // a response is never over the limit, errors included, whatever the id was
        assertTrue(handler.handle("""{"jsonrpc":"2.0","id":"${"y".repeat(1_000)}","method":"nope"}""", valence).toByteArray().size < LinkHandler.MAX_BYTES)
    }

    // ---- S6: growth ---------------------------------------------------------------------------------------------------------

    @Test fun aCallerThatKeepsAskingIsRefusedOnceAMinute() {
        setUp()
        repeat(25) { assertEquals(-32003, err { client(other).searchAll("memo") }.code) }
        fun refusals() = f.store.audit.list(100).count { it.action == AuditAction.REFUSED && it.actor == "com.example.other" }
        assertEquals(1, refusals())
        f.clock += 30_000
        err { client(other).searchAll("memo") }
        assertEquals(1, refusals(), "still the same minute window")
        f.clock += 31_000
        err { client(other).searchAll("memo") }
        assertEquals(2, refusals())
        // another class or another caller is its own row
        err { client(other).capture("hello") }
        err { client(app).searchAll("memo") }
        assertEquals(4, f.store.audit.list(100).count { it.action == AuditAction.REFUSED })
    }

    @Test fun auditRowsAreKeptNinetyDaysAndCapped() {
        setUp()
        f.store.audit.log("com.x", AuditAction.SEARCH, DataClass.READ_GENERAL, "", 1)
        f.clock += 89L * 86_400_000
        f.store.audit.log("com.x", AuditAction.SEARCH, DataClass.READ_GENERAL, "", 1)
        f.clock += 2L * 86_400_000
        f.store.audit.prune()
        assertEquals(1, f.db.count("SELECT COUNT(*) FROM audit WHERE actor = 'com.x'"), "the 91-day-old row is gone, the 2-day-old row stays")

        val capped = Audit(f.db, { f.clock }, maxRows = 50)
        repeat(Audit.CHECK_EVERY * 2 + 10) { capped.log("com.y", AuditAction.SEARCH, DataClass.READ_GENERAL, "", 1) }
        assertTrue(f.db.count("SELECT COUNT(*) FROM audit") <= 50 + Audit.CHECK_EVERY, "never more than the cap plus one check interval")
        capped.prune()
        assertEquals(50L, f.db.count("SELECT COUNT(*) FROM audit"))
    }

    @Test fun everyReadOfAnApprovedAppIsCountedPerApp() {
        setUp(questionExtractor())
        val id = item("memo counted", Sensitivity.GENERAL, listOf(NewAttachment("image", "image/png", ByteArray(5))))
        f.note("Hi. Can you send the deck?", direction = Direction.INCOMING, sender = "Asha", thread = "t", kind = ItemKind.MESSAGE)
        grant(DataClass.READ_PERSONAL); grant(DataClass.CARDS); grant(DataClass.WRITE)
        val c = client(app)
        c.searchAll("memo"); c.get(id); c.cardsAll()
        (handler.openFile("engram://file/" + f.store.getItem(id)!!.attachments.single().id, app) as LinkHandler.FileResult.Ok).close()
        c.capture("not a read") // writes do not count
        val row = f.store.audit.readsByActor().single { it.first == appId }
        assertEquals(4, row.second, "search, get, cards.list and open")
        assertEquals(1 + 1 + 1 + 1, row.third)
        // a refused call is not a read
        err { client(other).searchAll("memo") }
        assertTrue(f.store.audit.readsByActor().none { it.first == "com.example.other" })
    }

    private fun forgetItems(n: Int, caller: Caller): List<String> =
        (0 until n).map { i -> client(caller).forget(item("memo forget me $i", Sensitivity.GENERAL))["requestId"]!!.jsonPrimitive.content }

    @Test fun anAppHasAtMostTwentyRequestsWaitingAndTheSameRequestIsOnlyMadeOnce() {
        setUp()
        grant(DataClass.READ_GENERAL); grant(DataClass.WRITE); grant(DataClass.READ_GENERAL, "com.example.other"); grant(DataClass.WRITE, "com.example.other")
        val ids = forgetItems(Confirmations.MAX_PENDING_PER_CALLER, app)
        assertEquals(20, ids.toSet().size)
        val over = item("memo one too many", Sensitivity.GENERAL)
        val e = err { client(app).forget(over) }
        assertEquals(-32006, e.code); assertEquals("busy", e.name)
        assertEquals(LinkHandler.BUSY_BACKLOG_RETRY_MS, e.data["retryAfterMs"]!!.jsonPrimitive.long)
        assertEquals(900_000L, LinkHandler.BUSY_BACKLOG_RETRY_MS)
        // asking again for something already waiting is not "too many": it returns the waiting request
        val again = f.db.query("SELECT payload FROM pending_confirmations WHERE id = ?", listOf(ids[3])) { it.getString(0) }.single()
        assertEquals(ids[3], client(app).forget(again)["requestId"]!!.jsonPrimitive.content)
        assertEquals(20L, f.db.count("SELECT COUNT(*) FROM pending_confirmations"))
        // another app is not held back by it
        assertEquals("pending_confirmation", client(other).forget(over)["status"]!!.jsonPrimitive.content)
        // the user answering one makes room
        Confirmations(f.store).reject(ids[0])
        assertEquals("pending_confirmation", client(app).forget(over)["status"]!!.jsonPrimitive.content)
    }

    @Test fun finishedAndLapsedRequestsAreDeletedAfterAWeek() {
        setUp()
        grant(DataClass.READ_GENERAL); grant(DataClass.WRITE)
        val ids = forgetItems(3, app)
        Confirmations(f.store).reject(ids[0])
        assertNotNull(Confirmations(f.store).confirm(ids[1]))
        f.clock += 25L * 3_600_000 // the third lapses
        assertEquals(0, Confirmations(f.store).pending().size)
        // (the one the user confirmed took its row with it: forgetting an item removes the requests about it)
        assertEquals(2L, f.db.count("SELECT COUNT(*) FROM pending_confirmations"), "the declined and the lapsed one are kept for the record for now")
        f.clock += 6L * 86_400_000
        Confirmations(f.store).pending()
        assertEquals(0L, f.db.count("SELECT COUNT(*) FROM pending_confirmations"), "a week old: gone")
        // the same purge runs when a new request is made
        val keep = forgetItems(1, app)
        f.clock += 8L * 86_400_000
        client(app).forget(item("memo again", Sensitivity.GENERAL))
        assertEquals(1L, f.db.count("SELECT COUNT(*) FROM pending_confirmations"))
        assertNull(f.db.query("SELECT id FROM pending_confirmations WHERE id = ?", listOf(keep[0])) { it.getString(0) }.firstOrNull())
    }

    @Test fun aCardActionThatWaitsIsMadeWithTheCallersNameInOneStepAndNotDuplicated() {
        val booking = StubExtractor { text, _ ->
            if ("Flight" !in text) emptyList() else listOf(
                Extraction(ExtractionKind.BOOKING, "Flight 6E-512 DEL to BOM", 0, text.length, 0.9f, "stub", epochMs = f.clock + 20 * 3_600_000L,
                    attrs = mapOf("type" to "flight", "ref" to "ABC123", "start" to (f.clock + 20 * 3_600_000L).toString())),
            )
        }
        setUp(booking)
        f.note("Flight 6E-512 DEL to BOM tomorrow 6am, PNR ABC123", kind = ItemKind.MESSAGE, direction = Direction.INCOMING)
        grant(DataClass.READ_PERSONAL); grant(DataClass.CARDS)
        val card = client(app).cardsAll().single { it["kind"]!!.jsonPrimitive.content == "travel" }
        val r = client(app).act(card["id"]!!.jsonPrimitive.content, "add_to_calendar")
        assertEquals("pending_confirmation", r["status"]!!.jsonPrimitive.content)
        assertEquals(listOf(appId), f.db.query("SELECT caller FROM pending_confirmations") { it.getString(0) }, "the row never had another name")
        assertEquals(r["requestId"]!!.jsonPrimitive.content, client(app).act(card["id"]!!.jsonPrimitive.content, "add_to_calendar")["requestId"]!!.jsonPrimitive.content)
        assertEquals(1L, f.db.count("SELECT COUNT(*) FROM pending_confirmations"))
        // the user's own tap is not a caller and is not limited
        assertTrue(f.store.cards.actAsUser(card["id"]!!.jsonPrimitive.content, "add_to_calendar") is io.github.namanwtf.engram.core.store.ActResult.Done)
    }

    @Test fun cardsActDoesNotRecomputeEveryCardToFindOne() {
        setUp(questionExtractor())
        f.note("Hi. Can you send the deck?", direction = Direction.INCOMING, sender = "Asha", thread = "t", kind = ItemKind.MESSAGE)
        val card = f.store.cards.list().single()
        // a card read by id is found without the refresh that list() does: remove its cause behind the engine's back and it is still found until the next refresh
        f.db.execute("UPDATE items SET state = 'archived'")
        assertEquals(card.id, f.store.cards.get(card.id)!!.id)
        assertNull(f.store.cards.get("no-such-card"))
        assertEquals(0, f.store.cards.list().size)
        assertNull(f.store.cards.get(card.id), "after a refresh it is resolved")
    }

    @Test fun nothingInTheContractLeaksThroughASecondCounter() {
        // sanity: a refusal never creates a confirmation, an item, or a read
        setUp()
        err { client(other).forget("x") }; err { client(other).capture("hi") }
        assertEquals(0L, f.db.count("SELECT COUNT(*) FROM pending_confirmations"))
        assertEquals(0L, f.store.itemCount())
    }
}
