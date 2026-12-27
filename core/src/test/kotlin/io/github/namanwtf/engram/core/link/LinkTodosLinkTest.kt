package io.github.namanwtf.engram.core.link

import io.github.namanwtf.engram.core.crypto.SealedBox
import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.db.queryOne
import io.github.namanwtf.engram.core.inbox.Envelope
import io.github.namanwtf.engram.core.model.FactType
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.store.AuditAction
import io.github.namanwtf.engram.core.store.CaptureResult
import io.github.namanwtf.engram.core.store.MemoryStore
import io.github.namanwtf.engram.core.store.StoreFixture
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** D441, spec 3.4 and 3.10: `memory.session`, `memory.todo.add`, `memory.todo.list` and `memory.todo.done` over the Link. */
class LinkTodosLinkTest {
    private val atomCert = "ab".repeat(32)
    private val strangerCert = "cd".repeat(32)
    private val writerCert = "ef".repeat(32)
    private val readerCert = "12".repeat(32)
    private val trust = TrustPolicy(
        listOf(
            PinnedApp("atom", "io.github.namanwtf.atom", setOf(atomCert), setOf(DataClass.READ_GENERAL, DataClass.READ_PERSONAL, DataClass.WRITE, DataClass.CARDS)),
            PinnedApp("writer", "io.github.namanwtf.writer", setOf(writerCert), setOf(DataClass.WRITE)), // may write, may not read
            PinnedApp("reader", "io.github.namanwtf.reader", setOf(readerCert), setOf(DataClass.READ_GENERAL, DataClass.READ_PERSONAL)), // may read, may not write
        ),
    )
    private val atom = Caller(10001, listOf(CallerPackage("io.github.namanwtf.atom", setOf(atomCert))))
    private val stranger = Caller(10002, listOf(CallerPackage("com.example.stranger", setOf(strangerCert))))
    private val writer = Caller(10003, listOf(CallerPackage("io.github.namanwtf.writer", setOf(writerCert))))
    private val reader = Caller(10004, listOf(CallerPackage("io.github.namanwtf.reader", setOf(readerCert))))

    private class Host(var store: MemoryStore?, val f: StoreFixture) : LinkHost {
        val queued = ArrayList<NewCapture>()
        var full = false
        override fun store() = store
        override fun enqueue(capture: NewCapture) { if (full) error("the inbox is full"); queued += capture }
        override fun now() = f.clock
    }

    private val f = StoreFixture()
    private val host = Host(f.store, f)
    private val handler = LinkHandler(host, trust, "0.1.0")
    private fun client(c: Caller = atom) = SampleClient("t") { handler.handle(it, c) }
    private fun s(v: String) = JsonPrimitive(v)
    private fun n(v: Long) = JsonPrimitive(v)
    private fun list(vararg v: String) = JsonArray(v.map { JsonPrimitive(it) })
    private fun call(name: String, c: Caller = atom, vararg args: Pair<String, JsonElement>): JsonObject = client(c).call(name, args.toMap())
    private fun add(text: String, c: Caller = atom, vararg more: Pair<String, JsonElement>) = call("memory.todo.add", c, "text" to s(text), "from" to s("Atom"), *more)
    private fun session(c: Caller = atom, vararg more: Pair<String, JsonElement>) = call("memory.session", c,
        *(mapOf<String, JsonElement>("caller" to s("Atom"), "task" to s("Book a cab"), "outcome" to s("Booked Uber for 7:10"), "at" to n(f.clock),
            "todo" to list("Pack charger"), "learned" to list("Prefers Uber over Ola"), "decided" to list("Leave at 7:10")) + more).toList().toTypedArray())
    private fun todoList(c: Caller = atom, vararg more: Pair<String, JsonElement>) = call("memory.todo.list", c, *more)
    private fun texts(r: JsonObject) = r["todos"]!!.jsonArray.map { it.jsonObject["text"]!!.jsonPrimitive.content }
    private fun error(name: String, args: String, c: Caller = atom) =
        Json.parseToJsonElement(handler.handle("""{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"v":1,"name":"$name","arguments":$args}}""", c)).jsonObject["error"]!!.jsonObject
    private fun code(name: String, args: String, c: Caller = atom) = error(name, args, c)["code"]!!.jsonPrimitive.int

    @Test fun theFourToolsAreOfferedAndServed() {
        val tools = client(stranger).tools()
        for (t in listOf("memory.session", "memory.todo.add", "memory.todo.list", "memory.todo.done")) assertTrue(t in tools, t)
        assertEquals(tools.toSet(), LinkHandler.TOOL_NAMES)
        // a later slice's tool is still not offered (D438)
        assertEquals(-32601, code("memory.annotate", "{}"))
        // memory.upcoming is offered now (D456), so an empty call is invalid_params (missing from/to), not unknown-tool
        assertEquals(-32602, code("memory.upcoming", "{}"))
    }

    @Test fun addStoresListShowsAndDoneTicksInTheContractShape() {
        val r = add("Send Asha the deck", atom, "due" to n(f.clock + 3_600_000), "remindAt" to n(f.clock + 1_800_000), "people" to list("Asha"))
        assertEquals(1, r["v"]!!.jsonPrimitive.int); assertEquals("stored", r["status"]!!.jsonPrimitive.content)
        val id = r["id"]!!.jsonPrimitive.content
        assertTrue(id.startsWith("t_"))
        assertEquals(id, add("send asha  the deck")["id"]!!.jsonPrimitive.content, "the same open to-do is that to-do")
        val t = todoList()["todos"]!!.jsonArray.single().jsonObject
        assertEquals(id, t["id"]!!.jsonPrimitive.content)
        assertEquals("Send Asha the deck", t["text"]!!.jsonPrimitive.content)
        assertEquals(f.clock + 3_600_000, t["due"]!!.jsonPrimitive.long); assertEquals(f.clock + 1_800_000, t["remindAt"]!!.jsonPrimitive.long)
        assertEquals("Atom", t["from"]!!.jsonPrimitive.content)
        assertEquals(listOf("Asha"), t["people"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertFalse(t["done"]!!.jsonPrimitive.boolean); assertEquals(JsonNull, t["doneAt"])
        assertEquals(f.clock, t["createdAt"]!!.jsonPrimitive.long); assertEquals(f.clock, t["updatedAt"]!!.jsonPrimitive.long)
        assertTrue(f.store.getItem(t["noteId"]!!.jsonPrimitive.content) != null)
        // ticked off by another app that may read and write: gone from the open list, there in the full one
        val d = call("memory.todo.done", atom, "id" to s(id))
        assertEquals("stored", d["status"]!!.jsonPrimitive.content); assertTrue(d["ok"]!!.jsonPrimitive.boolean); assertEquals(id, d["id"]!!.jsonPrimitive.content)
        assertTrue(call("memory.todo.done", atom, "id" to s(id))["ok"]!!.jsonPrimitive.boolean, "done again is ok again")
        assertEquals(emptyList(), texts(todoList()))
        val all = todoList(atom, "open" to JsonPrimitive(false))["todos"]!!.jsonArray.single().jsonObject
        assertTrue(all["done"]!!.jsonPrimitive.boolean); assertEquals(f.clock, all["doneAt"]!!.jsonPrimitive.long)
        // the audit names the app and what came of it, never the words
        val log = f.store.audit.list(20)
        assertEquals(listOf("duplicate", "stored"), log.filter { it.action == AuditAction.TODO_ADD }.map { it.detail })
        assertEquals(2, log.count { it.action == AuditAction.TODO_DONE })
        assertTrue(log.filter { it.action == AuditAction.TODO_LIST }.all { it.dataClass == DataClass.READ_PERSONAL })
        assertTrue(AuditAction.TODO_LIST in AuditAction.reads)
        assertTrue(log.none { "Asha" in it.detail })
    }

    @Test fun theRightClassIsNeededForEach() {
        // a stranger is asked to get the person's approval; a writer may add but not read or tick; a reader may read but not add
        assertEquals(-32003, code("memory.todo.add", """{"text":"x","from":"me"}""", stranger))
        assertEquals(-32003, code("memory.session", """{"caller":"me","task":"t","outcome":"o","at":1}""", stranger))
        assertEquals(-32003, code("memory.todo.list", "{}", stranger))
        val id = add("Send the deck", writer)["id"]!!.jsonPrimitive.content
        assertEquals(-32003, code("memory.todo.list", "{}", writer))
        assertEquals(-32003, code("memory.todo.done", """{"id":"$id"}""", writer))
        assertEquals(-32003, code("memory.todo.add", """{"text":"x","from":"me"}""", reader))
        assertEquals(-32003, code("memory.todo.done", """{"id":"$id"}""", reader))
        assertEquals(listOf("Send the deck"), texts(todoList(reader)))
        // who sent it is the pinned name, not what it says it is
        assertEquals("writer", f.db.queryOne("SELECT author FROM commitments WHERE id = ?", listOf(id.removePrefix("t_"))) { it.getString(0) })
    }

    @Test fun badArgumentsAreInvalidParams() {
        for ((name, args) in listOf(
            "memory.todo.add" to """{"from":"Atom"}""",
            "memory.todo.add" to """{"text":"x"}""",
            "memory.todo.add" to """{"text":"${"x".repeat(301)}","from":"Atom"}""",
            "memory.todo.add" to """{"text":"x","from":"${"y".repeat(41)}"}""",
            "memory.todo.add" to """{"text":"x","from":"Atom","due":"tomorrow"}""",
            "memory.todo.add" to """{"text":"x","from":"Atom","remindAt":-1}""",
            "memory.todo.add" to """{"text":"x","from":"Atom","noteId":"not an id"}""",
            "memory.todo.add" to """{"text":"x","from":"Atom","people":"Asha"}""",
            "memory.todo.add" to """{"text":"x","from":"Atom","people":[${(1..11).joinToString(",") { "\"p$it\"" }}]}""",
            "memory.todo.add" to """{"text":"x","from":"Atom","people":["${"a".repeat(61)}"]}""",
            "memory.todo.list" to """{"limit":0}""",
            "memory.todo.list" to """{"limit":201}""",
            "memory.todo.list" to """{"open":"yes"}""",
            "memory.todo.list" to """{"cursor":"bogus"}""",
            "memory.todo.done" to """{}""",
            "memory.todo.done" to """{"id":"a b"}""",
            "memory.session" to """{"caller":"Atom","task":"t","outcome":"o"}""",
            "memory.session" to """{"caller":"Atom","task":"t","at":1}""",
            "memory.session" to """{"task":"t","outcome":"o","at":1}""",
            "memory.session" to """{"caller":"Atom","task":"${"t".repeat(301)}","outcome":"o","at":1}""",
            "memory.session" to """{"caller":"Atom","task":"t","outcome":"${"o".repeat(601)}","at":1}""",
            "memory.session" to """{"caller":"Atom","task":"t","outcome":"o","at":1,"todo":["1","2","3","4","5","6"]}""",
            "memory.session" to """{"caller":"Atom","task":"t","outcome":"o","at":1,"learned":["${"l".repeat(201)}"]}""",
            "memory.session" to """{"caller":"Atom","task":"t","outcome":"o","at":1,"workId":"${"w".repeat(201)}"}""",
            "memory.session" to """{"caller":"Atom","task":"t","outcome":"o","at":1,"suggestion":"done"}""",
            "memory.session" to """{"caller":"Atom","task":"t","outcome":"o","at":1,"suggestion":{"id":"n_1","outcome":"maybe"}}""",
            "memory.session" to """{"caller":"Atom","task":"t","outcome":"o","at":1,"suggestion":{"outcome":"done"}}""",
        )) assertEquals(-32602, code(name, args), "$name $args")
        // the limits themselves are fine
        assertEquals("stored", add("x".repeat(300), atom, "people" to JsonArray((1..10).map { s("p$it") }))["status"]!!.jsonPrimitive.content)
        assertTrue(todoList(atom, "limit" to JsonPrimitive(200))["todos"]!!.jsonArray.isNotEmpty())
        val ok = call("memory.session", atom, "caller" to s("A".repeat(40)), "task" to s("t".repeat(300)), "outcome" to s("o".repeat(600)), "at" to n(1),
            "workId" to s("w".repeat(200)), "suggestion" to JsonObject(mapOf("id" to s("n_1"), "outcome" to s("not_now"))))
        assertEquals("stored", ok["status"]!!.jsonPrimitive.content)
    }

    @Test fun aNoteTheAppMayNotReadIsNotFound() {
        val note = f.note("Plan the offsite")
        val on = add("Book the venue", atom, "noteId" to s(note))["id"]!!.jsonPrimitive.content
        assertEquals(note, todoList()["todos"]!!.jsonArray.first { it.jsonObject["id"]!!.jsonPrimitive.content == on }.jsonObject["noteId"]!!.jsonPrimitive.content)
        val private = f.note("Plan the surprise")
        f.db.execute("UPDATE items SET sensitivity = ? WHERE id = ?", listOf(Sensitivity.SENSITIVE.wire, private))
        assertEquals(-32005, code("memory.todo.add", """{"text":"Buy the ring","from":"Atom","noteId":"$private"}"""))
        assertEquals(-32005, code("memory.todo.add", """{"text":"Buy the ring","from":"Atom","noteId":"01NOPE"}"""))
        assertEquals(0L, f.db.count("SELECT COUNT(*) FROM commitments WHERE what = 'Buy the ring'"))
        // a to-do on a session names the session
        val sid = session()["id"]!!.jsonPrimitive.content
        val t = add("Print the ticket", atom, "noteId" to s(sid))["id"]!!.jsonPrimitive.content
        assertEquals(sid, todoList()["todos"]!!.jsonArray.first { it.jsonObject["id"]!!.jsonPrimitive.content == t }.jsonObject["noteId"]!!.jsonPrimitive.content)
    }

    @Test fun anUnknownOrHiddenToDoIsNotFound() {
        assertEquals(-32005, code("memory.todo.done", """{"id":"t_01NOPE"}"""))
        val hidden = add("Book the dentist")["id"]!!.jsonPrimitive.content
        assertEquals(-32005, code("memory.todo.done", """{"id":"$hidden"}"""))
        assertEquals(emptyList(), texts(todoList()))
    }

    @Test fun secretsAreRefusedAndNothingIsKept() {
        for (r in listOf(add("Use card 4111 1111 1111 1111"), add("Call", atom, "people" to list("password hunter2x")),
            session(atom, "outcome" to s("The OTP is 482913")))) {
            assertEquals("refused", r["status"]!!.jsonPrimitive.content); assertEquals("secret", r["reason"]!!.jsonPrimitive.content)
        }
        assertEquals(0L, f.db.count("SELECT COUNT(*) FROM commitments"))
        assertEquals(0L, f.db.count("SELECT COUNT(*) FROM items WHERE source = 'link'"))
    }

    @Test fun aSessionIsStoredAndUpdatedByItsWorkId() {
        val r = session(atom, "workId" to s("n_7Q"))
        assertEquals("stored", r["status"]!!.jsonPrimitive.content)
        val id = r["id"]!!.jsonPrimitive.content
        assertTrue(id.startsWith("s_"))
        assertEquals(listOf("Pack charger"), texts(todoList()))
        assertEquals(FactType.LESSON, f.store.facts.all().single().type)
        assertEquals(id, session(atom, "workId" to s("n_7Q"), "outcome" to s("Booked Ola"))["id"]!!.jsonPrimitive.content)
        assertEquals("Booked Ola\n• Leave at 7:10", f.store.getItem(id.removePrefix("s_"))!!.text)
        assertNotEquals(id, session(writer, "workId" to s("n_7Q"))["id"]!!.jsonPrimitive.content, "another app's is its own")
        assertEquals(listOf("stored todos 1 lessons 1", "updated todos 1 lessons 1", "stored todos 1 lessons 1").sorted(),
            f.store.audit.list(20).filter { it.action == AuditAction.SESSION }.map { it.detail }.sorted())
        // forgotten by the person, it stays forgotten
        f.store.forgetter.forgetItems(listOf(id.removePrefix("s_")))
        val again = session(atom, "workId" to s("n_7Q"))
        assertEquals("refused", again["status"]!!.jsonPrimitive.content); assertEquals("forgotten", again["reason"]!!.jsonPrimitive.content)
    }

    @Test fun thePagesFitAndTheCursorIsTheCallers() {
        repeat(5) { add("Task $it", atom, "due" to n(f.clock + it * 1000L)) }
        val first = todoList(atom, "limit" to JsonPrimitive(2))
        assertEquals(listOf("Task 0", "Task 1"), texts(first))
        val cursor = first["nextCursor"]!!.jsonPrimitive.content
        val second = todoList(atom, "limit" to JsonPrimitive(2), "cursor" to s(cursor))
        assertEquals(listOf("Task 2", "Task 3"), texts(second))
        assertEquals(listOf("Task 4"), texts(todoList(atom, "limit" to JsonPrimitive(2), "cursor" to second["nextCursor"]!!)))
        // a cursor is only good for the caller and the request that made it
        assertEquals(-32602, code("memory.todo.list", """{"limit":2,"cursor":"$cursor"}""", reader))
        assertEquals(-32602, code("memory.todo.list", """{"limit":2,"open":false,"cursor":"$cursor"}"""))
    }

    @Test fun whileLockedAPinnedWriterIsQueuedAndFiledAtUnlock() {
        val id = add("Send the deck")["id"]!!.jsonPrimitive.content
        val note = f.note("Plan the offsite")
        host.store = null
        // reads are locked, and so is everyone that is not a pinned writer
        assertEquals(-32001, code("memory.todo.list", "{}"))
        assertEquals(-32001, code("memory.todo.add", """{"text":"x","from":"me"}""", stranger))
        assertEquals(-32001, code("memory.todo.add", """{"text":"x","from":"me"}""", reader))
        assertEquals(-32001, code("memory.todo.done", """{"id":"$id"}""", writer), "ticking needs reading")
        // a secret is refused before anything is sealed
        assertEquals("secret", add("OTP 482913")["reason"]!!.jsonPrimitive.content)
        assertEquals("secret", session(atom, "task" to s("password hunter2x"))["reason"]!!.jsonPrimitive.content)
        assertTrue(host.queued.isEmpty())
        for (r in listOf(add("Book the venue", atom, "noteId" to s(note), "people" to list("Asha")), session(), call("memory.todo.done", atom, "id" to s(id)))) {
            assertEquals("queued", r["status"]!!.jsonPrimitive.content)
            assertTrue(r["queuedId"]!!.jsonPrimitive.content.startsWith("q_"))
        }
        // through a real envelope, as the inbox keeps them
        val kp = SealedBox.generateKeyPair()
        val filed = host.queued.map { Envelope.open(kp.private.encoded, kp.public.encoded, Envelope.seal(kp.public.encoded, it)) }
        assertEquals(setOf(Sensitivity.GENERAL, Sensitivity.PERSONAL), filed[0].todo!!.readable)
        host.store = f.store
        for (c in filed) assertIs<CaptureResult.Stored>(f.store.capture(c))
        assertEquals(listOf("Book the venue", "Pack charger"), texts(todoList()).sorted())
        assertEquals(note, f.db.queryOne("SELECT item_id FROM commitments WHERE what = 'Book the venue'") { it.getString(0) })
        assertEquals(listOf("Send the deck"), texts(todoList(atom, "open" to JsonPrimitive(false))).filter { it == "Send the deck" })
        assertEquals(3, f.store.audit.list(30).count { it.detail.endsWith("(waited while locked)") })
        // a tick of a to-do that has gone since is refused when it is filed
        val gone = f.store.capture(NewCapture(source = io.github.namanwtf.engram.core.model.CaptureSource.LINK, kind = io.github.namanwtf.engram.core.model.ItemKind.NOTE,
            text = "", createdAt = f.clock, actor = "x", todoDone = io.github.namanwtf.engram.core.model.TodoDone("t_01NOPE", "atom", f.clock)))
        assertEquals(CaptureResult.Refused(MemoryStore.NOT_FOUND), gone)
        // a full inbox is busy for the longest wait
        host.store = null; host.full = true
        val busy = error("memory.todo.add", """{"text":"x","from":"me"}""")
        assertEquals(-32006, busy["code"]!!.jsonPrimitive.int)
        assertEquals(LinkHandler.BUSY_BACKLOG_RETRY_MS, busy["data"]!!.jsonObject["retryAfterMs"]!!.jsonPrimitive.long)
    }

    @Test fun aQueuedToDoOnANoteItMayNoLongerReadGoesOnItsOwnNote() {
        val note = f.note("Plan the offsite")
        host.store = null
        add("Book the venue", atom, "noteId" to s(note))
        f.db.execute("UPDATE items SET sensitivity = 'sensitive' WHERE id = ?", listOf(note))
        host.store = f.store
        assertIs<CaptureResult.Stored>(f.store.capture(host.queued.single()))
        val on = f.db.queryOne("SELECT item_id FROM commitments WHERE what = 'Book the venue'") { it.getString(0) }!!
        assertNotEquals(note, on)
        assertEquals("todos:atom", f.db.queryOne("SELECT source_key FROM items WHERE id = ?", listOf(on)) { it.getString(0) })
    }
}
