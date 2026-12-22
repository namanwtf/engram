package io.github.namanwtf.engram.core.link

import io.github.namanwtf.engram.core.Ids
import io.github.namanwtf.engram.core.model.Card
import io.github.namanwtf.engram.core.model.CardKind
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.LocalOnly
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.model.NewOrigin
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.store.ActResult
import io.github.namanwtf.engram.core.store.AttachmentSource
import io.github.namanwtf.engram.core.store.AuditAction
import io.github.namanwtf.engram.core.store.CaptureResult
import io.github.namanwtf.engram.core.store.Digests
import io.github.namanwtf.engram.core.store.MemoryStore
import io.github.namanwtf.engram.core.store.SearchEngine
import io.github.namanwtf.engram.core.store.SearchFilter
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.Closeable
import java.io.IOException
import java.io.OutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Semaphore
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** What the handler needs from the app around it. */
interface LinkHost {
    /** The open memory, or null while Engram is locked. */
    fun store(): MemoryStore?
    /** Seals a capture into the inbox (works while locked). */
    fun enqueue(capture: NewCapture)
    fun now(): Long = System.currentTimeMillis()
}

/** Sizes the handler keeps to. The defaults are the contract (spec/cosmos-link-v1.md); tests pass smaller ones to reach the edges. */
data class LinkLimits(
    /** Target for one response, measured on the real serialised response. */
    val targetBytes: Int = LinkHandler.TARGET_BYTES,
    /** Characters of an item's text in a search result (the full text is `memory.get`). */
    val searchTextChars: Int = LinkHandler.SEARCH_TEXT_CHARS,
    val maxQueryChars: Int = LinkHandler.MAX_QUERY_CHARS,
    /** The largest attachment `open` serves. */
    val maxOpenBytes: Long = LinkHandler.MAX_OPEN_BYTES,
)

/**
 * Cosmos Link v1, server side: JSON-RPC 2.0 (MCP style) over one string in, one string out. Pure Kotlin, so the contract is tested on
 * the JVM with a sample client; the Android service only identifies the caller and hands the request here.
 * See spec/cosmos-link-v1.md. Captured text is data: nothing here ever executes or interprets it.
 */
class LinkHandler(
    private val host: LinkHost,
    private val trust: TrustPolicy,
    private val serverVersion: String,
    /** The approval screen's action, returned to callers that may ask the user. */
    private val approveAction: String = "io.github.namanwtf.engram.action.APPROVE_LINK",
    private val limits: LinkLimits = LinkLimits(),
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /** Signs cursors. Random for each handler (so for each process): a cursor is only good for the caller, the query and the process that made it. */
    private val cursorKey = ByteArray(32).also { SecureRandom().nextBytes(it) }

    /** One search or card list at a time per caller; another one meanwhile is answered `busy` at once. */
    private val heavy = ConcurrentHashMap<String, Semaphore>()

    private class RpcError(val code: Int, val name: String, override val message: String, val extra: Map<String, JsonElement> = emptyMap()) : Exception(message)

    private fun invalidParams(message: String) = RpcError(-32602, "invalid_params", message)

    /**
     * A tool Engram does not offer (D438, spec/cosmos-link-v1-memory.md section 1): `-32601` with `data.name` `unknown_tool`, not
     * `-32602`, so a caller can tell "not offered" from "bad arguments" and wait hours before it asks again. It is answered before the
     * lock is looked at: a locked Engram offers the same tools, so a caller in the background learns this at once, not at its next
     * unlocked call.
     */
    private fun unknownTool() = RpcError(-32601, "unknown_tool", "unknown tool")

    fun handle(request: String, caller: Caller): String {
        var id: JsonElement = JsonNull
        try {
            if (request.length >= MAX_BYTES || request.toByteArray(Charsets.UTF_8).size >= MAX_BYTES) throw RpcError(-32600, "invalid_request", "request too large")
            val root = try { json.parseToJsonElement(request) } catch (_: Exception) { throw RpcError(-32700, "parse_error", "parse error") }
            val obj = root as? JsonObject ?: throw RpcError(-32600, "invalid_request", "not an object")
            obj["id"]?.let { raw ->
                // JSON-RPC: a string, a number or null; anything else (an object, an array, a boolean) is not a request id, and a long
                // string would have to be sent back in every answer
                val ok = raw is JsonNull || (raw is JsonPrimitive && if (raw.isString) raw.content.length <= MAX_ID_CHARS else (raw.longOrNull != null || raw.doubleOrNull != null))
                if (!ok) throw RpcError(-32600, "invalid_request", "invalid id")
                id = raw
            }
            val method = (obj["method"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull ?: throw RpcError(-32600, "invalid_request", "no method")
            val params = (obj["params"] as? JsonObject) ?: JsonObject(emptyMap())
            val result = when (method) {
                "initialize" -> initialize()
                "tools/list" -> tools()
                "tools/call" -> call(id, params, caller)
                else -> throw RpcError(-32601, "method_not_found", "unknown method")
            }
            return respond(id, result)
        } catch (e: RpcError) {
            return error(id, e)
        } catch (e: Exception) {
            return error(id, RpcError(-32603, "internal", "internal error"))
        }
    }

    /** The answer to `open(uri)`. */
    sealed interface FileResult {
        /** The file, ready to be decrypted into [copyTo]. The caller must call [copyTo] or [close] exactly once. */
        class Ok internal constructor(
            val mime: String, val size: Long, private val source: AttachmentSource, private val stillOpen: () -> Boolean, private val maxBytes: Long,
        ) : FileResult, Closeable {
            /** Decrypts chunk by chunk (never more than a few chunks in memory). Stops with an [IOException] when Engram locks meanwhile or the file is over the cap. */
            fun copyTo(out: OutputStream) {
                source.copyTo(object : OutputStream() {
                    private var written = 0L
                    private fun check(n: Int) {
                        if (!stillOpen()) throw IOException("locked")
                        written += n
                        if (written > maxBytes) throw IOException("too large")
                    }
                    override fun write(b: Int) { check(1); out.write(b) }
                    override fun write(b: ByteArray, off: Int, len: Int) { check(len); out.write(b, off, len) }
                    override fun flush() = out.flush()
                })
            }
            override fun close() = source.close()
        }
        data object NotFound : FileResult
        data object Locked : FileResult
        /** Over the cap of what `open` serves (see [LinkLimits.maxOpenBytes]). */
        data object TooLarge : FileResult
        class Denied(val dataClass: String, val approvable: Boolean) : FileResult
    }

    /**
     * `engram://file/<attachment id>`: the decrypted bytes, if the caller may read the item that owns the file. Grants are checked before
     * anything is looked up, so a caller with no read grant learns nothing about which ids exist.
     */
    fun openFile(uri: String, caller: Caller): FileResult {
        val store = host.store() ?: return FileResult.Locked
        val id = uri.removePrefix("engram://file/").takeIf { uri.startsWith("engram://file/") && it.isNotEmpty() && it.length <= 64 && it.all { c -> c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '_' || c == '-' } } ?: return FileResult.NotFound
        val grants = grantsOf(caller, store)
        if (grants.readable.isEmpty()) {
            store.audit.logRefusal(caller.label, DataClass.READ_GENERAL)
            return FileResult.Denied(DataClass.READ_GENERAL, approvable = DataClass.READ_GENERAL !in grants.revoked)
        }
        val row = store.db.query("SELECT item_id, size FROM attachments WHERE id = ?", listOf(id)) { it.getString(0) to it.getLong(1) }.firstOrNull() ?: return FileResult.NotFound
        val item = shareable(store, row.first) ?: return FileResult.NotFound
        val cls = DataClass.readFor(item.sensitivity)
        if (!grants.canRead(item.sensitivity)) {
            store.audit.logRefusal(caller.label, cls)
            return FileResult.Denied(cls, approvable = cls !in grants.revoked)
        }
        if (row.second > limits.maxOpenBytes) return FileResult.TooLarge
        val source = store.openAttachment(id) ?: return FileResult.NotFound
        store.audit.log(caller.label, AuditAction.OPEN, cls, "", 1)
        return FileResult.Ok(source.mime, source.size, source, { host.store() === store }, limits.maxOpenBytes)
    }

    // ---- envelope -------------------------------------------------------------------------------------------------------

    private fun utf8Size(s: String) = s.toByteArray(Charsets.UTF_8).size

    private fun envelope(id: JsonElement, result: JsonObject): String =
        json.encodeToString(JsonObject.serializer(), buildJsonObject { put("jsonrpc", "2.0"); put("id", id); put("result", result) })

    private fun respond(id: JsonElement, result: JsonObject): String {
        val s = envelope(id, result)
        if (utf8Size(s) >= MAX_BYTES) return error(id, RpcError(-32004, "too_large", "the result is too large"))
        return s
    }

    private fun error(id: JsonElement, e: RpcError): String {
        fun build(i: JsonElement) = json.encodeToString(JsonObject.serializer(), buildJsonObject {
            put("jsonrpc", "2.0"); put("id", i)
            putJsonObject("error") {
                put("code", e.code); put("message", e.message ?: e.name)
                putJsonObject("data") { put("v", 1); put("name", e.name); e.extra.forEach { (k, v) -> put(k, v) } }
            }
        })
        val s = build(id)
        return if (utf8Size(s) < MAX_BYTES) s else build(JsonNull) // an error is never larger than the limit either
    }

    private fun initialize() = buildJsonObject {
        put("v", 1); put("protocolVersion", "2025-06-18")
        putJsonObject("capabilities") { putJsonObject("tools") {} }
        putJsonObject("serverInfo") { put("name", "engram"); put("version", serverVersion) }
    }

    private fun tool(name: String, description: String, vararg props: Pair<String, String>, required: List<String> = emptyList()) = buildJsonObject {
        put("name", name); put("description", description)
        putJsonObject("inputSchema") {
            put("type", "object")
            putJsonObject("properties") { for ((k, t) in props) putJsonObject(k) { put("type", t) } }
            putJsonArray("required") { required.forEach { add(JsonPrimitive(it)) } }
        }
    }

    private fun tools() = buildJsonObject {
        put("v", 1)
        putJsonArray("tools") {
            add(tool("memory.capture", "Save a note into the user's memory. While Engram is locked it is queued.", "text" to "string", "title" to "string", "kind" to "string", "people" to "array", "dueAt" to "integer", "sensitivity" to "string", required = listOf("text")))
            add(tool("memory.search", "Search the user's memory. Returns items the caller is allowed to read.", "query" to "string", "limit" to "integer", "cursor" to "string", "kinds" to "array", "since" to "integer", required = listOf("query")))
            add(tool("memory.get", "Get one item by id.", "id" to "string", required = listOf("id")))
            add(tool("memory.forget", "Ask to delete an item. The user must confirm in Engram.", "id" to "string", required = listOf("id")))
            add(tool("cards.list", "Quiet suggestions: replies owed, follow-ups, travel. Each card says why.", "kinds" to "array", "limit" to "integer", "cursor" to "string"))
            add(tool("cards.act", "Run a card action. Actions that send or book need the user's confirmation.", "id" to "string", "actionId" to "string", required = listOf("id", "actionId")))
        }
    }

    // ---- tools/call -----------------------------------------------------------------------------------------------------

    /** The `tools/call` result: the tool's JSON in `structuredContent` and again, as text, in `content[0].text`. */
    private fun toolResult(out: JsonObject): JsonObject {
        val text = json.encodeToString(JsonObject.serializer(), out)
        return buildJsonObject {
            put("v", 1); put("isError", false); put("structuredContent", out)
            putJsonArray("content") { add(buildJsonObject { put("type", "text"); put("text", text) }) }
        }
    }

    private fun call(rpcId: JsonElement, params: JsonObject, caller: Caller): JsonObject {
        val name = (params["name"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull ?: throw invalidParams("missing tool name")
        if (name !in TOOL_NAMES) throw unknownTool()
        val args = (params["arguments"] as? JsonObject) ?: JsonObject(emptyMap())
        val store = host.store()
        val grants = grantsOf(caller, store)
        val out = when (name) {
            "memory.capture" -> capture(args, caller, grants, store)
            else -> {
                if (store == null) throw RpcError(-32001, "locked", "Engram is locked")
                when (name) {
                    "memory.search" -> heavy(caller) { search(rpcId, args, caller, grants, store) }
                    "memory.get" -> get(rpcId, args, caller, grants, store)
                    "memory.forget" -> forget(args, caller, grants, store)
                    "cards.list" -> heavy(caller) { cardsList(rpcId, args, caller, grants, store) }
                    "cards.act" -> cardsAct(args, caller, grants, store)
                    else -> throw IllegalStateException("$name is offered but not served")
                }
            }
        }
        return toolResult(out)
    }

    private fun <T> heavy(caller: Caller, block: () -> T): T {
        val gate = heavy.computeIfAbsent(caller.label) { Semaphore(1) }
        if (!gate.tryAcquire()) throw RpcError(-32006, "busy", "one search or card list at a time: try again in a moment")
        try { return block() } finally { gate.release() }
    }

    private fun grantsOf(caller: Caller, store: MemoryStore?): Grants {
        val pinned = trust.pinnedEntry(caller)
        val classes = HashSet<String>()
        val revoked = HashSet<String>()
        if (pinned != null) classes += pinned.classes
        if (store != null) {
            val certs = caller.packages.flatMap { it.certSha256 }.toSet()
            val label = caller.label
            LinkConsents(store.db, store.now).also { c ->
                classes += c.granted(label, certs)
                revoked += c.denied(label)
            }
        }
        classes -= revoked.filter { pinned == null || it !in pinned.classes }.toSet()
        return Grants(pinned, classes, revoked)
    }

    /** Throws the right error when [dataClass] is not granted: ask the user, or refuse when the user already said no. */
    private fun need(grants: Grants, dataClass: String, caller: Caller, store: MemoryStore?) {
        if (grants.has(dataClass)) return
        store?.audit?.logRefusal(caller.label, dataClass)
        if (dataClass in grants.revoked) throw RpcError(-32002, "not_allowed", "the user turned this off", mapOf("dataClass" to JsonPrimitive(dataClass)))
        throw RpcError(-32003, "approval_required", "needs the user's approval", mapOf("dataClass" to JsonPrimitive(dataClass), "approveAction" to JsonPrimitive(approveAction)))
    }

    /** Before anything is looked up: a caller that may read nothing must not learn which ids exist. Returns what it may read. */
    private fun needAnyRead(grants: Grants, caller: Caller, store: MemoryStore?): Set<Sensitivity> {
        val readable = grants.readable
        if (readable.isEmpty()) need(grants, DataClass.READ_GENERAL, caller, store)
        return readable
    }

    /** The class named in the audit log for a read that covers [readable]: the most private one. */
    private fun auditClass(readable: Set<Sensitivity>) = DataClass.readFor(readable.maxByOrNull { it.ordinal } ?: Sensitivity.GENERAL)

    // ---- memory.* -------------------------------------------------------------------------------------------------------

    private fun capture(args: JsonObject, caller: Caller, grants: Grants, store: MemoryStore?): JsonObject {
        val text = args.str("text")?.takeIf { it.isNotBlank() } ?: throw invalidParams("text is required")
        if (text.length > MAX_CAPTURE_CHARS) throw invalidParams("text is too long")
        if (store == null) {
            // locked: only a caller on the pinned allowlist that may write is taken into the sealed inbox; everyone else must wait
            if (grants.pinned == null || !grants.has(DataClass.WRITE)) throw RpcError(-32001, "locked", "Engram is locked")
        } else {
            need(grants, DataClass.WRITE, caller, store)
        }
        val c = NewCapture(
            // a kind another app cannot make: a screenshot or voice note without its file, a call or stay that no call log or location made
            source = CaptureSource.LINK, kind = ItemKind.parse(args.str("kind") ?: "note").let { if (it == ItemKind.SCREENSHOT || it == ItemKind.VOICE || it in LocalOnly.kinds) ItemKind.OTHER else it },
            text = text, title = args.str("title").orEmpty().take(200), createdAt = host.now(),
            sensitivity = args.str("sensitivity")?.let { s -> Sensitivity.entries.firstOrNull { it.wire == s } },
            dueAt = args.long("dueAt"), people = args.list("people").map { it.take(100) }.take(20), actor = caller.label,
            // where it came from (D426): the calling app, known from its uid; none when the uid is shared by several packages
            origin = caller.packages.singleOrNull()?.let { NewOrigin(app = it.packageName) },
        )
        if (store == null) {
            host.enqueue(c)
            return buildJsonObject { put("v", 1); put("id", "q_" + Ids.new(host.now())); put("status", "queued") }
        }
        return when (val r = store.capture(c)) {
            is CaptureResult.Stored -> { store.audit.log(caller.label, AuditAction.CAPTURE, DataClass.WRITE, "", 1); buildJsonObject { put("v", 1); put("id", r.itemId); put("status", "stored") } }
            is CaptureResult.Refused -> throw RpcError(-32002, "not_allowed", r.reason)
        }
    }

    private fun search(rpcId: JsonElement, args: JsonObject, caller: Caller, grants: Grants, store: MemoryStore): JsonObject {
        val readable = needAnyRead(grants, caller, store)
        val query = args.str("query") ?: ""
        if (query.length > limits.maxQueryChars) throw invalidParams("query is too long (at most ${limits.maxQueryChars} characters)")
        val limit = (args.int("limit") ?: 20).coerceIn(1, 50)
        val kindArgs = args.list("kinds")
        // a list of kinds that names none we know matches nothing; it never widens the search to everything
        // calls and stays are never searched for another app (D142): naming them matches nothing, as an unknown kind does
        val kinds = if (kindArgs.isEmpty()) null else kindArgs.mapNotNull { k -> ItemKind.entries.firstOrNull { it.wire == k && it !in LocalOnly.kinds } }.toSet()
        val since = args.long("since")
        val scope = arrayOf(caller.label, "search", query, kindArgs.joinToString(","), since?.toString().orEmpty(), readable.joinToString(",") { it.wire })
        val offset = decodeCursor(args.str("cursor"), scope)
        // one more than the page, to know whether there is more; the engine caps the offset at its pool and returns nothing past it
        val hits = store.search.search(query, limit + 1, offset, SearchFilter(kinds, since, readable, shareableOnly = true))
        val more = hits.size > limit
        val shown = hits.take(limit)
        // `score` is not returned: it would tell a caller something about the rank of items it may not read
        val digests = shown.associate { it.item.id to digestJson(store, it.item) }
        val body = fitPage(rpcId, "items", shown, more, { kept -> encodeCursor(offset + kept, scope) }) { h, level ->
            itemJson(h.item, trim = limits.searchTextChars shr level, snippet = h.snippet, digest = digests[h.item.id])
        }
        store.audit.log(caller.label, AuditAction.SEARCH, auditClass(readable), "query of ${query.length} characters", (body["items"] as JsonArray).size)
        return body
    }

    private fun get(rpcId: JsonElement, args: JsonObject, caller: Caller, grants: Grants, store: MemoryStore): JsonObject {
        val id = args.str("id") ?: throw invalidParams("id is required")
        needAnyRead(grants, caller, store)
        val item = shareable(store, id) ?: throw RpcError(-32005, "not_found", "no such item")
        need(grants, DataClass.readFor(item.sensitivity), caller, store)
        val body = buildJsonObject { put("v", 1); put("item", itemJson(item, trim = Int.MAX_VALUE, digest = digestJson(store, item))) }
        if (realSize(rpcId, body) > limits.targetBytes) throw RpcError(-32004, "too_large", "this item is larger than the limit")
        store.audit.log(caller.label, AuditAction.GET, DataClass.readFor(item.sensitivity), "", 1)
        return body
    }

    private fun forget(args: JsonObject, caller: Caller, grants: Grants, store: MemoryStore): JsonObject {
        val id = args.str("id") ?: throw invalidParams("id is required")
        need(grants, DataClass.WRITE, caller, store)
        needAnyRead(grants, caller, store)
        val item = shareable(store, id) ?: throw RpcError(-32005, "not_found", "no such item")
        need(grants, DataClass.readFor(item.sensitivity), caller, store)
        val req = try { Confirmations(store).request("forget", item.id, caller.label) } catch (e: TooManyPending) { throw busyPending() }
        return buildJsonObject { put("v", 1); put("status", "pending_confirmation"); put("requestId", req) }
    }

    /**
     * An item another app may be told about: one that exists, is not archived, and is not a call or a stay (D142). A call or a stay
     * answers exactly as an id that does not exist, so a caller cannot even learn that it is there.
     */
    private fun shareable(store: MemoryStore, id: String): Item? = store.getItem(id)?.takeIf { it.state != "archived" && !LocalOnly.isLocalOnly(it) }

    private fun busyPending() = RpcError(-32006, "busy", "too many requests are waiting for the user: ask again after they have answered some")

    // ---- cards.* --------------------------------------------------------------------------------------------------------

    private fun cardsList(rpcId: JsonElement, args: JsonObject, caller: Caller, grants: Grants, store: MemoryStore): JsonObject {
        need(grants, DataClass.CARDS, caller, store)
        // a card quotes the item it comes from, so it is shown to a caller that may read that item's class
        val readable = needAnyRead(grants, caller, store)
        val limit = (args.int("limit") ?: 20).coerceIn(1, 50)
        val kindArgs = args.list("kinds")
        val kinds = if (kindArgs.isEmpty()) null else kindArgs.mapNotNull { k -> CardKind.entries.firstOrNull { it.wire == k } }.toSet()
        val scope = arrayOf(caller.label, "cards", kindArgs.joinToString(","), readable.joinToString(",") { it.wire })
        val offset = decodeCursor(args.str("cursor"), scope)
        val cards = if (offset >= SearchEngine.POOL) emptyList() else store.cards.list(kinds, limit + 1, offset, allowed = readable, shareableOnly = true)
        val more = cards.size > limit && offset + limit < SearchEngine.POOL
        val shown = cards.take(limit)
        val body = fitPage(rpcId, "cards", shown, more, { kept -> encodeCursor(offset + kept, scope) }) { c, _ -> cardJson(c) }
        store.audit.log(caller.label, AuditAction.CARDS_LIST, DataClass.CARDS, "", (body["cards"] as JsonArray).size)
        return body
    }

    /**
     * Runs a card action for the caller. Needs the `cards` class and the read class of the card's item. Actions that leave Engram wait for
     * the user's tap. Note what the others do: `done`, `dismiss` and `snooze` change the state of the card and of what is behind it (an
     * owed reply or a promise is marked done) with no tap: they are allowed with the `cards` class alone, as the user's own taps on Today are.
     */
    private fun cardsAct(args: JsonObject, caller: Caller, grants: Grants, store: MemoryStore): JsonObject {
        val id = args.str("id") ?: throw invalidParams("id is required")
        val action = args.str("actionId") ?: throw invalidParams("actionId is required")
        need(grants, DataClass.CARDS, caller, store)
        needAnyRead(grants, caller, store)
        val card = store.cards.get(id, shareableOnly = true) ?: throw RpcError(-32005, "not_found", "no such card")
        if (!grants.canRead(card.sensitivity)) need(grants, DataClass.readFor(card.sensitivity), caller, store)
        // a caller never gets to skip the user's tap: confirmed is always false here, and the request is made with the caller's name
        val result = try { store.cards.act(id, action, caller.label) } catch (e: TooManyPending) { throw busyPending() }
        return when (result) {
            is ActResult.Done -> {
                store.audit.log(caller.label, AuditAction.CARDS_ACT, DataClass.CARDS, action, 1)
                buildJsonObject { put("v", 1); put("status", "done"); result.deepLink?.let { put("deepLink", it) }; result.text?.let { put("text", it) } }
            }
            is ActResult.NeedsConfirmation -> {
                store.audit.log(caller.label, AuditAction.CARDS_ACT, DataClass.CARDS, "$action (waiting for the user)", 1)
                buildJsonObject { put("v", 1); put("status", "pending_confirmation"); put("requestId", result.requestId) }
            }
            is ActResult.Failed -> throw invalidParams(result.reason)
        }
    }

    // ---- json shapes ----------------------------------------------------------------------------------------------------

    /**
     * Atom's digest of [i] for another app (D418): `{"title", "summary", "todos": [...], "by": "atom", "model"}`, added to the item only
     * when Atom made a current one and the item may be shared: never for a sensitive item, a call or a stay (they have none). Optional
     * and additive: the item's `title` stays the person's own, and `v` stays 1.
     */
    private fun digestJson(store: MemoryStore, i: Item): JsonObject? {
        val d = i.atom ?: return null
        if (i.sensitivity == Sensitivity.SENSITIVE || LocalOnly.isLocalOnly(i)) return null
        val todos = store.atomTodos(i.id)
        return buildJsonObject {
            put("title", d.title.take(MAX_TITLE_CHARS))
            put("summary", d.summary.take(MAX_DIGEST_SUMMARY_CHARS))
            putJsonArray("todos") { todos.take(MAX_LIST).forEach { add(JsonPrimitive(it.take(MAX_TITLE_CHARS))) } }
            put("by", Digests.ENGINE_ATOM) // where Atom ran it is not said: "by" names who wrote it
            put("model", d.model.take(MAX_NAME_CHARS))
        }
    }

    private fun itemJson(i: Item, trim: Int, snippet: String? = null, digest: JsonObject? = null) = buildJsonObject {
        put("id", i.id); put("kind", i.kind.wire); put("source", i.source.wire); put("createdAt", i.createdAt)
        put("title", i.title.take(MAX_TITLE_CHARS))
        if (i.text.length > trim) { put("text", i.text.take(trim) + "…"); put("textTruncated", true) } else put("text", i.text)
        putJsonArray("people") { i.people.take(MAX_LIST).forEach { add(JsonPrimitive(it.take(MAX_NAME_CHARS))) } }
        i.dueAt?.let { put("dueAt", it) }
        put("sensitivity", i.sensitivity.wire)
        if (i.attachments.isNotEmpty()) putJsonArray("attachments") {
            i.attachments.take(MAX_LIST).forEach { a -> add(buildJsonObject { put("uri", "engram://file/${a.id}"); put("kind", a.kind.take(MAX_NAME_CHARS)); put("mime", a.mime.take(MAX_NAME_CHARS)); put("size", a.size) }) }
        }
        snippet?.let { put("snippet", it.take(MAX_SNIPPET_CHARS)) }
        digest?.let { put("digest", it) }
    }

    private fun cardJson(c: Card) = buildJsonObject {
        put("id", c.id); put("kind", c.kind.wire); put("title", c.title.take(MAX_TITLE_CHARS)); put("subtitle", c.subtitle.take(MAX_TITLE_CHARS)); put("reason", c.reason.take(MAX_SNIPPET_CHARS * 2))
        put("sourceRef", c.sourceRef); put("priority", c.priority); put("sensitivity", c.sensitivity.wire)
        c.expiresAt?.let { put("expiresAt", it) }
        putJsonArray("actions") { c.actions.take(MAX_LIST).forEach { a -> add(buildJsonObject { put("id", a.id); put("label", a.label); put("needsConfirm", a.needsConfirm) }) } }
    }

    // ---- paging and sizes -----------------------------------------------------------------------------------------------

    /** The real size, in UTF-8 bytes, of the whole response these results would be sent in (the body appears twice, the second time escaped again). */
    private fun realSize(rpcId: JsonElement, body: JsonObject): Int = utf8Size(envelope(rpcId, toolResult(body)))

    /**
     * One page that fits: the most items of [shown] whose real response stays within the target (found by bisection, since the size only
     * grows with the number of items). When even the first item is too big, it is returned alone with its text cut (and marked) until it
     * fits, with a cursor to the rest: a client that pages always makes progress. [render] gets the item and how many times to halve its text.
     */
    private fun <T> fitPage(rpcId: JsonElement, field: String, shown: List<T>, more: Boolean, cursorAfter: (Int) -> String, render: (T, Int) -> JsonObject): JsonObject {
        fun body(items: List<JsonObject>, kept: Int) = buildJsonObject {
            put("v", 1)
            put(field, JsonArray(items.take(kept)))
            if (more || kept < shown.size) put("nextCursor", cursorAfter(kept))
        }
        fun fits(b: JsonObject) = realSize(rpcId, b) <= limits.targetBytes
        if (shown.isEmpty()) return body(emptyList(), 0)
        val all = shown.map { render(it, 0) }
        var lo = 0; var hi = all.size
        while (lo < hi) { val mid = (lo + hi + 1) / 2; if (fits(body(all, mid))) lo = mid else hi = mid - 1 }
        if (lo >= 1) return body(all, lo)
        for (level in 1..MAX_TRIM_STEPS) {
            val first = listOf(render(shown[0], level))
            if (fits(body(first, 1))) return body(first, 1)
        }
        throw RpcError(-32004, "too_large", "one result is larger than the limit")
    }

    // ---- cursors and small helpers --------------------------------------------------------------------------------------

    /** A cursor is `<offset>.<mac>`: the offset, and an HMAC over it and over everything that identifies the request (caller, query, filters). */
    private fun cursorMac(offset: Int, scope: Array<out String>): String {
        val mac = Mac.getInstance("HmacSHA256").also { it.init(SecretKeySpec(cursorKey, "HmacSHA256")) }
        return mac.doFinal("$offset\u0000${scope.joinToString("\u0000")}".toByteArray(Charsets.UTF_8)).take(16).joinToString("") { "%02x".format(it) }
    }

    private fun encodeCursor(offset: Int, scope: Array<out String>) = Base64.getUrlEncoder().withoutPadding().encodeToString("$offset.${cursorMac(offset, scope)}".toByteArray())

    /** The offset a cursor stands for; 0 for none. A cursor that was not made by this handler for this caller and request is `invalid_params`: it never widens anything. */
    private fun decodeCursor(c: String?, scope: Array<out String>): Int {
        if (c.isNullOrEmpty()) return 0
        if (c.length > 120) throw invalidParams("bad cursor")
        val raw = try { String(Base64.getUrlDecoder().decode(c), Charsets.UTF_8) } catch (_: Exception) { throw invalidParams("bad cursor") }
        val dot = raw.indexOf('.')
        val offset = if (dot > 0 && dot <= 4) raw.substring(0, dot).takeIf { it.all { ch -> ch in '0'..'9' } }?.toIntOrNull() else null
        if (offset == null || offset > SearchEngine.POOL || !MessageDigest.isEqual(raw.substring(dot + 1).toByteArray(), cursorMac(offset, scope).toByteArray())) throw invalidParams("bad cursor")
        return offset
    }

    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
    private fun JsonObject.int(k: String) = (this[k] as? JsonPrimitive)?.intOrNull
    private fun JsonObject.long(k: String) = (this[k] as? JsonPrimitive)?.longOrNull
    private fun JsonObject.list(k: String): List<String> = (this[k] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.contentOrNull }?.take(MAX_LIST) ?: emptyList()

    companion object {
        /** The tools Engram serves, as `tools/list` lists them; any other name is [unknownTool]. */
        val TOOL_NAMES: Set<String> = setOf("memory.capture", "memory.search", "memory.get", "memory.forget", "cards.list", "cards.act")
        const val MAX_BYTES = 262_144
        /** Target for one response: a Binder transaction buffer is about 1 MB per process and a Java string is two bytes per char in a Parcel. */
        const val TARGET_BYTES = 200_000
        const val MAX_CAPTURE_CHARS = 100_000
        const val SEARCH_TEXT_CHARS = 4_000
        const val MAX_QUERY_CHARS = 1_000
        /** The largest attachment served over `open`. */
        const val MAX_OPEN_BYTES = 32L * 1024 * 1024
        private const val MAX_ID_CHARS = 1_024
        private const val MAX_TITLE_CHARS = 500
        private const val MAX_NAME_CHARS = 100
        private const val MAX_SNIPPET_CHARS = 300
        private const val MAX_LIST = 50
        /** The longest summary of Atom's digest given to another app (D418). */
        private const val MAX_DIGEST_SUMMARY_CHARS = 1000
        private const val MAX_TRIM_STEPS = 12
    }
}
