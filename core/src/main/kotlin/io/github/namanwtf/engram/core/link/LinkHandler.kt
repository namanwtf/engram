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
import io.github.namanwtf.engram.core.model.FactOrigin
import io.github.namanwtf.engram.core.model.FactType
import io.github.namanwtf.engram.core.model.NewFact
import io.github.namanwtf.engram.core.model.RememberResult
import io.github.namanwtf.engram.core.model.SensitiveClass
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.model.LinkTodo
import io.github.namanwtf.engram.core.model.NewSession
import io.github.namanwtf.engram.core.model.NewTodo
import io.github.namanwtf.engram.core.model.SessionResult
import io.github.namanwtf.engram.core.model.TodoDone
import io.github.namanwtf.engram.core.model.TodoResult
import io.github.namanwtf.engram.core.store.LinkTodos
import io.github.namanwtf.engram.core.store.Todos
import io.github.namanwtf.engram.core.store.ActResult
import io.github.namanwtf.engram.core.store.AttachmentSource
import io.github.namanwtf.engram.core.store.AuditAction
import io.github.namanwtf.engram.core.store.CaptureResult
import io.github.namanwtf.engram.core.store.Digests
import io.github.namanwtf.engram.core.store.FactRules
import io.github.namanwtf.engram.core.store.Facts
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
import java.time.Instant
import java.time.ZoneOffset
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
    /** The one-time capability tokens Engram mints for a provider to read one of its files (D360). The app passes the same instance its caller side mints with. */
    private val tokens: CapabilityTokens = CapabilityTokens(),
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
     * `engram://file/<attachment id>`, with an optional `?once=<token>` (D360): the decrypted bytes.
     *
     * Without a token, grants are checked before anything is looked up, so a caller with no read grant learns nothing about which ids
     * exist. With a token, the token is the whole grant: it is checked first (never falling back to the data-class path), and a URI with a
     * wrong, used, expired, other-app or other-file token answers exactly as an unknown id does in the same state — `null` (NotFound), or
     * `Locked` while Engram is locked. Only after a valid token do `busy` and `too_large` apply; no approval is looked at. The token is
     * good for one file of one item; a call or a stay is never served even with one.
     */
    fun openFile(uri: String, caller: Caller): FileResult {
        val store = host.store() ?: return FileResult.Locked
        if (!uri.startsWith("engram://file/")) return FileResult.NotFound
        val rest = uri.removePrefix("engram://file/")
        val onceAt = rest.indexOf(CapabilityTokens.ONCE_PARAM)
        val id = (if (onceAt >= 0) rest.substring(0, onceAt) else rest).takeIf { it.isNotEmpty() && it.length <= 64 && it.all { c -> c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '_' || c == '-' } } ?: return FileResult.NotFound
        val token = if (onceAt >= 0) rest.substring(onceAt + CapabilityTokens.ONCE_PARAM.length) else null
        if (token != null) return openWithToken(id, token, caller, store)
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

    /**
     * Serves a file for a valid one-time token (D360). The token is the whole grant, so **no data class and no sensitivity is checked here**:
     * which items may be read, and the rule that a `sensitive` item is read only before its first read, are decided by the caller side when it
     * mints the token, not in `open`. This is the one place a mint bug would hand out a sensitive file, so the minting code must gate it. As
     * defence in depth this still refuses a call or a stay (local-only) and an archived item through [shareable], since no token is ever minted
     * for those. A bad token answers as an unknown id (NotFound), and the token is used up by the first `open` from the right app whatever the
     * outcome. A token is only ever minted while unlocked, and [store] is non-null here, so a read is served only while Engram is unlocked.
     */
    private fun openWithToken(id: String, token: String, caller: Caller, store: MemoryStore): FileResult {
        if (token.length !in 1..64 || token.any { c -> !(c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '_' || c == '-') }) return FileResult.NotFound
        if (!tokens.redeem(token, id, caller, host.now())) return FileResult.NotFound
        val row = store.db.query("SELECT item_id, size FROM attachments WHERE id = ?", listOf(id)) { it.getString(0) to it.getLong(1) }.firstOrNull() ?: return FileResult.NotFound
        // defence in depth: a call or a stay (local-only), or an archived item, is never served even with a token — tokens are never minted for them
        val item = shareable(store, row.first) ?: return FileResult.NotFound
        if (row.second > limits.maxOpenBytes) return FileResult.TooLarge
        val source = store.openAttachment(id) ?: return FileResult.NotFound
        store.audit.log(caller.label, AuditAction.OPEN, DataClass.readFor(item.sensitivity), "once", 1)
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
            add(tool("memory.profile", "A few lines the user lets apps know about them: current, confirmed facts and preferences, never sensitive ones. At most 1200 characters."))
            add(tool("memory.remember", "Keep one short fact, preference or lesson about the user. A newer fact replaces the ones it names; a guess (origin inferred) waits for the user. Secrets are never kept.",
                "text" to "string", "type" to "string", "about" to "string", "validFrom" to "integer", "validTo" to "integer", "supersedes" to "array",
                "confidence" to "number", "source" to "string", "origin" to "string", "sensitive" to "string", required = listOf("text")))
            add(tool("memory.session", "Keep what one AI task asked, how it ended, and what it decided, learned and left to do, as an AI chat note. Its to-dos join the user's TASKS; what it learned is kept as lessons. Sending the same workId again updates it.",
                "caller" to "string", "task" to "string", "outcome" to "string", "decided" to "array", "learned" to "array", "todo" to "array", "at" to "integer",
                "workId" to "string", "suggestion" to "object", required = listOf("caller", "task", "outcome", "at")))
            add(tool("memory.todo.add", "Add a to-do to the user's TASKS. The same open to-do from the same app is not added twice; secrets are never kept.",
                "text" to "string", "due" to "integer", "remindAt" to "integer", "from" to "string", "noteId" to "string", "people" to "array", required = listOf("text", "from")))
            add(tool("memory.todo.list", "The user's to-dos: open ones first, by when they are due. Never sensitive ones.", "open" to "boolean", "limit" to "integer", "cursor" to "string"))
            add(tool("memory.todo.done", "Tick off one of the user's to-dos.", "id" to "string", required = listOf("id")))
            add(tool("memory.upcoming", "What is coming up for the user in a time window, as signals (calendar events for now). Never sensitive ones.",
                "from" to "integer", "to" to "integer", "kinds" to "array", "limit" to "integer", "cursor" to "string", required = listOf("from", "to")))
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
            "memory.remember" -> remember(args, caller, grants, store)
            "memory.session" -> session(args, caller, grants, store)
            "memory.todo.add" -> todoAdd(args, caller, grants, store)
            "memory.todo.done" -> todoDone(args, caller, grants, store)
            else -> {
                if (store == null) throw RpcError(-32001, "locked", "Engram is locked")
                when (name) {
                    "memory.search" -> heavy(caller) { search(rpcId, args, caller, grants, store) }
                    "memory.get" -> get(rpcId, args, caller, grants, store)
                    "memory.forget" -> forget(args, caller, grants, store)
                    "cards.list" -> heavy(caller) { cardsList(rpcId, args, caller, grants, store) }
                    "cards.act" -> cardsAct(args, caller, grants, store)
                    "memory.profile" -> profile(caller, grants, store)
                    "memory.todo.list" -> heavy(caller) { todoList(rpcId, args, caller, grants, store) }
                    "memory.upcoming" -> heavy(caller) { upcoming(rpcId, args, caller, grants, store) }
                    else -> throw IllegalStateException("$name is offered but not served")
                }
            }
        }
        return toolResult(out)
    }

    private fun <T> heavy(caller: Caller, block: () -> T): T {
        val gate = heavy.computeIfAbsent(caller.label) { Semaphore(1) }
        if (!gate.tryAcquire()) throw busy("one search or card list at a time: try again in a moment", BUSY_IN_FLIGHT_RETRY_MS)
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
            // a kind another app cannot make: a screenshot, voice note or meeting without its recording, a call or stay that no call log or location made
            source = CaptureSource.LINK, kind = ItemKind.parse(args.str("kind") ?: "note").let { if (it == ItemKind.SCREENSHOT || it == ItemKind.VOICE || it == ItemKind.MEETING || it in LocalOnly.kinds) ItemKind.OTHER else it },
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

    // ---- what Engram knows about the person (D439, spec/cosmos-link-v1-memory.md sections 3.1 and 3.2) -------------------------

    /**
     * `memory.remember`: one fact. While locked, a pinned caller that may write has it sealed into the inbox and filed at the next unlock
     * (`queued`); a secret is refused before anything is sealed. A caller that may not read facts closes none with `supersedes`.
     */
    private fun remember(args: JsonObject, caller: Caller, grants: Grants, store: MemoryStore?): JsonObject {
        val f = newFact(args, caller, grants)
        if (store == null) {
            if (grants.pinned == null || !grants.has(DataClass.WRITE)) throw RpcError(-32001, "locked", "Engram is locked")
            if (FactRules.anySecret(f)) return refused(RememberResult.Reason.SECRET)
            val queued = NewCapture(source = CaptureSource.LINK, kind = ItemKind.NOTE, text = "", createdAt = f.at, actor = caller.label, fact = f)
            // the inbox is full: try again later, as the contract says for a full inbox
            try { host.enqueue(queued) } catch (e: Exception) { throw busy("the sealed inbox is full", BUSY_BACKLOG_RETRY_MS) }
            return buildJsonObject { put("v", 1); put("status", "queued"); put("queuedId", "q_" + Ids.new(host.now())) }
        }
        need(grants, DataClass.WRITE, caller, store)
        val r = store.facts.remember(f)
        store.audit.log(caller.label, AuditAction.REMEMBER, DataClass.WRITE, AuditAction.rememberDetail(r), if (r is RememberResult.Stored) 1 else 0)
        return when (r) {
            is RememberResult.Refused -> refused(r.reason)
            is RememberResult.Stored -> buildJsonObject {
                put("v", 1); put("status", "stored"); put("id", r.id)
                putJsonArray("superseded") { r.superseded.forEach { add(JsonPrimitive(it)) } }
                put("gated", r.gated); put("duplicate", r.duplicate)
            }
        }
    }

    private fun refused(reason: RememberResult.Reason) = buildJsonObject { put("v", 1); put("status", "refused"); put("reason", reason.wire) }

    /** The arguments of `memory.remember`, checked: a field of the wrong type or over its limit is `-32602`, never read as absent. */
    private fun newFact(args: JsonObject, caller: Caller, grants: Grants): NewFact {
        fun text(k: String, max: Int, required: Boolean = false): String? {
            val e = args[k]
            if (e == null || e is JsonNull) { if (required) throw invalidParams("$k is required"); return null }
            val raw = (e as? JsonPrimitive)?.takeIf { it.isString }?.content ?: throw invalidParams("$k must be a string")
            val t = FactRules.clean(raw)
            if (t.length > max) throw invalidParams("$k is longer than $max characters")
            if (required && t.isEmpty()) throw invalidParams("$k is required")
            return t.takeIf { it.isNotEmpty() }
        }
        fun time(k: String): Long? {
            val e = args[k]
            if (e == null || e is JsonNull) return null
            return (e as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull?.takeIf { it >= 0 } ?: throw invalidParams("$k must be a time in milliseconds")
        }
        fun <T> word(k: String, parse: (String) -> T?): T? = text(k, 40)?.let { w -> parse(w) ?: throw invalidParams("$k: unknown value") }
        val body = text("text", FactRules.MAX_TEXT_CHARS, required = true)!!
        val validFrom = time("validFrom")
        val validTo = time("validTo")
        val now = host.now()
        if (validTo != null && validTo < (validFrom ?: now)) throw invalidParams("validTo is before validFrom")
        val supersedes = when (val e = args["supersedes"]) {
            null, is JsonNull -> emptyList()
            is JsonPrimitive -> listOf(e.takeIf { it.isString }?.content ?: throw invalidParams("supersedes must be ids"))
            is JsonArray -> e.map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: throw invalidParams("supersedes must be ids") }
            else -> throw invalidParams("supersedes must be ids")
        }
        if (supersedes.size > FactRules.MAX_SUPERSEDES) throw invalidParams("supersedes names more than ${FactRules.MAX_SUPERSEDES} facts")
        if (supersedes.any { !LINK_ID.matches(it) }) throw invalidParams("supersedes must be ids")
        val confidence = when (val e = args["confidence"]) {
            null, is JsonNull -> null
            else -> (e as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull?.takeIf { it in 0.0..1.0 } ?: throw invalidParams("confidence must be 0 to 1")
        }
        return NewFact(
            text = body, type = word("type", FactType::parse) ?: FactType.FACT, about = text("about", FactRules.MAX_ABOUT_CHARS),
            validFrom = validFrom, validTo = validTo, supersedes = supersedes, confidence = confidence,
            source = text("source", FactRules.MAX_SOURCE_CHARS), origin = word("origin", FactOrigin::parse) ?: FactOrigin.EXTRACTED,
            sensitive = word("sensitive", SensitiveClass::parse),
            // who wrote it, as Engram knows the caller: its pinned name, else its package
            author = grants.pinned?.name ?: caller.label,
            // closing a fact needs reading facts: a caller cannot close what it may not see
            canSupersede = grants.has(DataClass.READ_PERSONAL), at = now,
        )
    }

    /** `memory.profile`: what the person lets apps know about them, under the personal read class. */
    private fun profile(caller: Caller, grants: Grants, store: MemoryStore): JsonObject {
        need(grants, DataClass.READ_PERSONAL, caller, store)
        val lines = store.facts.profile()
        store.audit.log(caller.label, AuditAction.PROFILE, DataClass.READ_PERSONAL, "", lines.size)
        return buildJsonObject {
            put("v", 1)
            putJsonArray("lines") {
                for (l in lines) add(buildJsonObject { put("id", l.id); put("text", l.text); put("source", l.source); put("updatedAt", l.updatedAt) })
            }
            put("capChars", Facts.PROFILE_CAP_CHARS)
        }
    }

    // ---- sessions and to-dos (D441, spec/cosmos-link-v1-memory.md sections 3.4 and 3.10) -----------------------------------------

    /** Who wrote it, as Engram knows the caller: its pinned name, else its package. */
    private fun authorOf(caller: Caller, grants: Grants) = grants.pinned?.name ?: caller.label

    /**
     * A write that may wait while Engram is locked: a pinned caller that may write has [queued] sealed into the inbox and filed at the next
     * unlock; any other caller is told Engram is locked. A full inbox is `busy`, as for every queued write.
     */
    private fun queue(grants: Grants, queued: NewCapture): JsonObject {
        lockedWriter(grants)
        try { host.enqueue(queued) } catch (e: Exception) { throw busy("the sealed inbox is full", BUSY_BACKLOG_RETRY_MS) }
        return buildJsonObject { put("v", 1); put("status", "queued"); put("queuedId", "q_" + Ids.new(host.now())) }
    }

    /** While locked only a pinned caller that may write is heard: everyone else is told Engram is locked. */
    private fun lockedWriter(grants: Grants) {
        if (grants.pinned == null || !grants.has(DataClass.WRITE)) throw RpcError(-32001, "locked", "Engram is locked")
    }

    /** `memory.session`: one AI task, kept as an AI chat note with its to-dos and lessons. */
    private fun session(args: JsonObject, caller: Caller, grants: Grants, store: MemoryStore?): JsonObject {
        val a = Args(args)
        val label = a.text("caller", LinkTodos.MAX_LABEL_CHARS, required = true)!!
        val task = a.text("task", LinkTodos.MAX_TASK_CHARS, required = true)!!
        val outcome = a.text("outcome", LinkTodos.MAX_OUTCOME_CHARS, required = true)!!
        val decided = a.lines("decided", LinkTodos.MAX_LINES, LinkTodos.MAX_LINE_CHARS)
        val learned = a.lines("learned", LinkTodos.MAX_LINES, LinkTodos.MAX_LINE_CHARS)
        val todo = a.lines("todo", LinkTodos.MAX_LINES, LinkTodos.MAX_LINE_CHARS)
        val at = a.time("at") ?: throw invalidParams("at is required")
        val workId = a.text("workId", MAX_WORK_ID_CHARS)
        // how the person answered a suggestion feeds the nudges, which come later: checked, then not kept
        when (val sg = args["suggestion"]) {
            null, is JsonNull -> {}
            is JsonObject -> {
                val sa = Args(sg)
                sa.text("id", MAX_WORK_ID_CHARS, required = true)
                if (sa.text("outcome", 40, required = true) !in SUGGESTION_OUTCOMES) throw invalidParams("suggestion.outcome: unknown value")
            }
            else -> throw invalidParams("suggestion must be an object")
        }
        val s = NewSession(label, task, outcome, decided, learned, todo, at, workId, authorOf(caller, grants))
        if (store == null) {
            lockedWriter(grants)
            if (FactRules.holdsSecret(task) || FactRules.holdsSecret(outcome)) return refused(RememberResult.Reason.SECRET)
            return queue(grants, NewCapture(source = CaptureSource.LINK, kind = ItemKind.NOTE, text = "", createdAt = at, actor = caller.label, session = s))
        }
        need(grants, DataClass.WRITE, caller, store)
        val r = store.linkTodos.session(s)
        store.audit.log(caller.label, AuditAction.SESSION, DataClass.WRITE, AuditAction.sessionDetail(r), if (r is SessionResult.Stored) 1 else 0)
        return when (r) {
            is SessionResult.Stored -> buildJsonObject { put("v", 1); put("status", "stored"); put("id", r.id) }
            is SessionResult.Refused -> refused(r.reason)
            SessionResult.Forgotten -> buildJsonObject { put("v", 1); put("status", "refused"); put("reason", "forgotten") }
        }
    }

    /** `memory.todo.add`: one to-do on the note the caller names (one it may read), else on its own "AI to-dos" note. */
    private fun todoAdd(args: JsonObject, caller: Caller, grants: Grants, store: MemoryStore?): JsonObject {
        val a = Args(args)
        val text = a.text("text", Todos.MAX_CHARS, required = true)!!
        val label = a.text("from", LinkTodos.MAX_LABEL_CHARS, required = true)!!
        val due = a.time("due")
        val remindAt = a.time("remindAt")
        val noteId = a.text("noteId", MAX_ID)?.also { if (!LINK_ID.matches(it)) throw invalidParams("noteId must be an id") }
        val people = a.lines("people", LinkTodos.MAX_PEOPLE, LinkTodos.MAX_NAME_CHARS)
        val t = NewTodo(text, due, remindAt, label, noteId, people, authorOf(caller, grants), grants.readable, host.now())
        if (store == null) {
            lockedWriter(grants)
            if ((listOf(text, label) + people).any(FactRules::holdsSecret)) return refused(RememberResult.Reason.SECRET)
            return queue(grants, NewCapture(source = CaptureSource.LINK, kind = ItemKind.NOTE, text = "", createdAt = t.at, actor = caller.label, todo = t))
        }
        need(grants, DataClass.WRITE, caller, store)
        // a note it may not read answers as one that is not there: a caller cannot learn which ids exist
        if (noteId != null && store.linkTodos.noteFor(noteId, grants.readable) == null) throw RpcError(-32005, "not_found", "no such note")
        val r = store.linkTodos.add(t)
        store.audit.log(caller.label, AuditAction.TODO_ADD, DataClass.WRITE, AuditAction.todoDetail(r), if (r is TodoResult.Stored) 1 else 0)
        return when (r) {
            is TodoResult.Stored -> buildJsonObject { put("v", 1); put("status", "stored"); put("id", r.id) }
            is TodoResult.Refused -> refused(r.reason)
        }
    }

    /** `memory.todo.done`: ticks off a to-do the caller may see in `memory.todo.list`. */
    private fun todoDone(args: JsonObject, caller: Caller, grants: Grants, store: MemoryStore?): JsonObject {
        val id = Args(args).text("id", MAX_ID, required = true)!!
        if (!LINK_ID.matches(id)) throw invalidParams("id must be an id")
        if (store == null) {
            lockedWriter(grants)
            // ticking one needs reading it: a caller that may not read to-dos ticks none, locked or not
            if (!grants.has(DataClass.READ_PERSONAL)) throw RpcError(-32001, "locked", "Engram is locked")
            return queue(grants, NewCapture(source = CaptureSource.LINK, kind = ItemKind.NOTE, text = "", createdAt = host.now(), actor = caller.label,
                todoDone = TodoDone(id, authorOf(caller, grants), host.now())))
        }
        need(grants, DataClass.WRITE, caller, store)
        need(grants, DataClass.READ_PERSONAL, caller, store)
        if (!store.linkTodos.done(id)) throw RpcError(-32005, "not_found", "no such to-do")
        store.audit.log(caller.label, AuditAction.TODO_DONE, DataClass.WRITE, "done", 1)
        return buildJsonObject { put("v", 1); put("status", "stored"); put("ok", true); put("id", id) }
    }

    /** `memory.todo.list`: the person's to-dos another app may see, under the personal read class. */
    private fun todoList(rpcId: JsonElement, args: JsonObject, caller: Caller, grants: Grants, store: MemoryStore): JsonObject {
        need(grants, DataClass.READ_PERSONAL, caller, store)
        val open = when (val e = args["open"]) {
            null, is JsonNull -> true
            else -> (e as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull ?: throw invalidParams("open must be true or false")
        }
        val limit = when (val e = args["limit"]) {
            null, is JsonNull -> TODO_PAGE
            else -> (e as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull?.takeIf { it in 1..MAX_TODO_PAGE } ?: throw invalidParams("limit must be 1 to $MAX_TODO_PAGE")
        }
        val scope = arrayOf(caller.label, "todos", open.toString())
        val offset = decodeCursor(args.str("cursor"), scope)
        val page = store.linkTodos.list(open, limit, offset)
        val body = fitPage(rpcId, "todos", page.todos, page.more, { kept -> encodeCursor(offset + kept, scope) }) { t, _ -> todoJson(t) }
        store.audit.log(caller.label, AuditAction.TODO_LIST, DataClass.READ_PERSONAL, "", (body["todos"] as JsonArray).size)
        return body
    }

    /**
     * `memory.upcoming` (spec 3.6): signals of what is coming up in `[from, to)`, sorted by `at` then `id`, under the personal read
     * class. v1 serves calendar events (D456); other kinds (trips, deadlines, birthdays) follow as Engram grows the data behind them.
     */
    private fun upcoming(rpcId: JsonElement, args: JsonObject, caller: Caller, grants: Grants, store: MemoryStore): JsonObject {
        need(grants, DataClass.READ_PERSONAL, caller, store)
        val from = args.long("from") ?: throw invalidParams("from is required")
        val to = args.long("to") ?: throw invalidParams("to is required")
        // from >= 0 keeps `to - from` from overflowing Long, so a negative from can't wrap past the 31-day cap into an unbounded scan.
        if (from < 0 || to <= from || to - from > UPCOMING_WINDOW_MS) throw invalidParams("from must be >= 0 and to after from, at most 31 days later")
        val kinds = (args["kinds"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.contentOrNull }?.toSet()
        val limit = when (val e = args["limit"]) {
            null, is JsonNull -> UPCOMING_PAGE
            else -> (e as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull?.takeIf { it in 1..UPCOMING_MAX_PAGE } ?: throw invalidParams("limit must be 1 to $UPCOMING_MAX_PAGE")
        }
        val scope = arrayOf(caller.label, "upcoming", from.toString(), to.toString(), kinds?.toSortedSet()?.joinToString(",") ?: "")
        val offset = decodeCursor(args.str("cursor"), scope)
        // v1 emits only "event" signals; a kinds filter that leaves it out matches nothing.
        val all = if (kinds != null && "event" !in kinds) emptyList()
        else store.eventsBetween(from, to, UPCOMING_SCAN).map { signalFor(it) }.sortedWith(compareBy({ it.at }, { it.id }))
        val shown = all.drop(offset).take(limit)
        val more = all.size > offset + shown.size
        val body = fitPage(rpcId, "signals", shown, more, { kept -> encodeCursor(offset + kept, scope) }) { s, _ -> signalJson(s) }
        store.audit.log(caller.label, AuditAction.UPCOMING, DataClass.READ_PERSONAL, "", (body["signals"] as JsonArray).size)
        return body
    }

    private class UpcomingSignal(val id: String, val kind: String, val title: String, val at: Long, val people: List<String>, val noteId: String, val source: String)

    private fun signalFor(e: Item): UpcomingSignal {
        val at = e.dueAt ?: 0L
        // The day that seeds the id is taken in UTC, never the device zone, so a signal keeps the same id across a restore onto a
        // differently-zoned device (spec 2.4). Engram materialises each occurrence as its own item, so the item id already separates
        // two days of a recurring event; the day here is a stable extra discriminator, not something the user ever sees.
        val day = Instant.ofEpochMilli(at).atZone(ZoneOffset.UTC).toLocalDate().toEpochDay()
        val title = e.title.ifBlank { e.autoTitle }.take(MAX_SIGNAL_TITLE)
        val source = if (e.source == CaptureSource.CALENDAR) "calendar" else "note"
        return UpcomingSignal(signalId(e.id, "event", day), "event", title, at, e.people, e.id, source)
    }

    private fun signalJson(s: UpcomingSignal) = buildJsonObject {
        put("id", s.id); put("kind", s.kind); put("title", s.title); put("at", s.at)
        putJsonArray("people") { s.people.take(MAX_SIGNAL_PEOPLE).forEach { add(buildJsonObject { put("name", it.take(MAX_SIGNAL_NAME)) }) } }
        put("noteId", s.noteId); put("source", s.source)
    }

    /** A stable `sg_` id (spec 2.4): the same signal keeps its id across calls and across devices restored from the same memory. */
    private fun signalId(sourceId: String, kind: String, localDay: Long): String {
        val h = MessageDigest.getInstance("SHA-256").digest("$sourceId|$kind|$localDay".toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(26)
        var acc = 0; var bits = 0; var i = 0
        while (sb.length < 26) {
            if (bits < 5) { acc = (acc shl 8) or (h[i % h.size].toInt() and 0xff); bits += 8; i++ }
            sb.append(CROCKFORD[(acc ushr (bits - 5)) and 31]); bits -= 5
        }
        return "sg_$sb"
    }

    private fun todoJson(t: LinkTodo) = buildJsonObject {
        put("id", t.id); put("text", t.text); put("due", t.due?.let { JsonPrimitive(it) } ?: JsonNull); put("remindAt", t.remindAt?.let { JsonPrimitive(it) } ?: JsonNull)
        put("from", t.from); put("noteId", t.noteId)
        putJsonArray("people") { t.people.forEach { add(JsonPrimitive(it.take(MAX_NAME_CHARS))) } }
        put("done", t.done); put("doneAt", t.doneAt?.let { JsonPrimitive(it) } ?: JsonNull); put("createdAt", t.createdAt); put("updatedAt", t.updatedAt)
    }

    /**
     * The arguments of a write, checked: a field of the wrong type or over its limit is `-32602`, never read as absent. Text is cleaned
     * as it is kept ([FactRules.clean]) before it is measured.
     */
    private inner class Args(private val args: JsonObject) {
        fun text(k: String, max: Int, required: Boolean = false): String? {
            val e = args[k]
            if (e == null || e is JsonNull) { if (required) throw invalidParams("$k is required"); return null }
            val raw = (e as? JsonPrimitive)?.takeIf { it.isString }?.content ?: throw invalidParams("$k must be a string")
            val t = FactRules.clean(raw)
            if (t.length > max) throw invalidParams("$k is longer than $max characters")
            if (required && t.isEmpty()) throw invalidParams("$k is required")
            return t.takeIf { it.isNotEmpty() }
        }

        fun time(k: String): Long? {
            val e = args[k]
            if (e == null || e is JsonNull) return null
            return (e as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull?.takeIf { it >= 0 } ?: throw invalidParams("$k must be a time in milliseconds")
        }

        /** A list of at most [maxItems] strings of at most [maxChars] each; blank ones are left out. */
        fun lines(k: String, maxItems: Int, maxChars: Int): List<String> {
            val e = args[k]
            if (e == null || e is JsonNull) return emptyList()
            val arr = e as? JsonArray ?: throw invalidParams("$k must be a list of strings")
            if (arr.size > maxItems) throw invalidParams("$k has more than $maxItems entries")
            return arr.map { x ->
                val t = FactRules.clean((x as? JsonPrimitive)?.takeIf { it.isString }?.content ?: throw invalidParams("$k must be a list of strings"))
                if (t.length > maxChars) throw invalidParams("$k: an entry is longer than $maxChars characters")
                t
            }.filter { it.isNotEmpty() }
        }
    }

    private fun busy(why: String, retryAfterMs: Long) = RpcError(-32006, "busy", why, mapOf("retryAfterMs" to JsonPrimitive(retryAfterMs)))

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

    private fun busyPending() = busy("too many requests are waiting for the user: ask again after they have answered some", BUSY_BACKLOG_RETRY_MS)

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
        /**
         * What a caller is told to wait when a backlog is full: the sealed inbox, or 20 of its requests waiting for the person. The most
         * Engram ever says (spec section 1).
         */
        const val BUSY_BACKLOG_RETRY_MS = 900_000L
        /** What a caller is told to wait when its own search or card list is still in flight. */
        const val BUSY_IN_FLIGHT_RETRY_MS = 1_000L
        /** An id on the Link: at most 200 characters from `A-Z a-z 0-9 _ : . -` (spec/cosmos-link-v1-memory.md section 1). */
        private val LINK_ID = Regex("[A-Za-z0-9_:.\\-]{1,200}")
        /** The tools Engram serves, as `tools/list` lists them; any other name is [unknownTool]. */
        val TOOL_NAMES: Set<String> = setOf(
            "memory.capture", "memory.search", "memory.get", "memory.forget", "cards.list", "cards.act", "memory.profile", "memory.remember",
            "memory.session", "memory.todo.add", "memory.todo.list", "memory.todo.done", "memory.upcoming",
        )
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
        /** The longest id an argument may be (spec section 1). */
        private const val MAX_ID = 200
        private const val MAX_WORK_ID_CHARS = 200
        /** `memory.todo.list`'s page: the default and the most (spec section 3.10). */
        private const val TODO_PAGE = 50
        private const val MAX_TODO_PAGE = 200
        /** `memory.upcoming` (spec 3.6): the default and largest page, the longest window, and how many events one call scans. */
        private const val UPCOMING_PAGE = 50
        private const val UPCOMING_MAX_PAGE = 100
        private const val UPCOMING_WINDOW_MS = 31L * 24 * 60 * 60 * 1000
        private const val UPCOMING_SCAN = SearchEngine.POOL
        private const val MAX_SIGNAL_TITLE = 120
        private const val MAX_SIGNAL_NAME = 60
        private const val MAX_SIGNAL_PEOPLE = 10
        /** Crockford base 32, as [io.github.namanwtf.engram.core.Ids] uses, for the derived part of a signal id. */
        private const val CROCKFORD = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
        private val SUGGESTION_OUTCOMES = setOf("done", "dismissed", "not_now")
    }
}
