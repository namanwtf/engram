package io.github.namanwtf.engram.core.link

import io.github.namanwtf.engram.core.Ids
import io.github.namanwtf.engram.core.model.Card
import io.github.namanwtf.engram.core.model.CardKind
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.store.ActResult
import io.github.namanwtf.engram.core.store.CaptureResult
import io.github.namanwtf.engram.core.store.MemoryStore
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
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.security.MessageDigest
import java.util.Base64

/** What the handler needs from the app around it. */
interface LinkHost {
    /** The open memory, or null while Engram is locked. */
    fun store(): MemoryStore?
    /** Seals a capture into the inbox (works while locked). */
    fun enqueue(capture: NewCapture)
    fun now(): Long = System.currentTimeMillis()
}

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
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private class RpcError(val code: Int, val name: String, override val message: String, val extra: Map<String, JsonElement> = emptyMap()) : Exception(message)

    fun handle(request: String, caller: Caller): String {
        var id: JsonElement = JsonNull
        try {
            if (request.toByteArray(Charsets.UTF_8).size >= MAX_BYTES) throw RpcError(-32600, "invalid_request", "request too large")
            val root = try { json.parseToJsonElement(request) } catch (_: Exception) { throw RpcError(-32700, "parse_error", "parse error") }
            val obj = root as? JsonObject ?: throw RpcError(-32600, "invalid_request", "not an object")
            id = obj["id"] ?: JsonNull
            val method = (obj["method"] as? JsonPrimitive)?.contentOrNull ?: throw RpcError(-32600, "invalid_request", "no method")
            val params = (obj["params"] as? JsonObject) ?: JsonObject(emptyMap())
            val result = when (method) {
                "initialize" -> initialize()
                "tools/list" -> tools()
                "tools/call" -> call(params, caller)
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
        class Ok(val mime: String, val bytes: ByteArray) : FileResult
        data object NotFound : FileResult
        data object Locked : FileResult
        class Denied(val dataClass: String, val approvable: Boolean) : FileResult
    }

    /** `engram://file/<attachment id>`: the decrypted bytes, if the caller may read the item that owns the file. */
    fun openFile(uri: String, caller: Caller): FileResult {
        val store = host.store() ?: return FileResult.Locked
        val id = uri.removePrefix("engram://file/").takeIf { uri.startsWith("engram://file/") && it.isNotEmpty() && it.length <= 64 && it.all { c -> c.isLetterOrDigit() || c == '_' || c == '-' } } ?: return FileResult.NotFound
        val grants = grantsOf(caller, store)
        val row = store.db.query("SELECT item_id, mime FROM attachments WHERE id = ?", listOf(id)) { it.getString(0) to it.getString(1) }.firstOrNull() ?: return FileResult.NotFound
        val item = store.getItem(row.first) ?: return FileResult.NotFound
        val cls = DataClass.readFor(item.sensitivity)
        val max = grants.maxRead
        if (max == null || item.sensitivity.ordinal > max.ordinal) {
            store.audit.log(caller.label, "refused", cls, "", 0, allowed = false)
            return FileResult.Denied(cls, approvable = cls !in grants.revoked)
        }
        val bytes = store.readAttachment(id) ?: return FileResult.NotFound
        store.audit.log(caller.label, "open", cls, "", 1)
        return FileResult.Ok(row.second, bytes)
    }

    // ---- envelope -------------------------------------------------------------------------------------------------------

    private fun respond(id: JsonElement, result: JsonObject): String {
        val s = json.encodeToString(JsonObject.serializer(), buildJsonObject { put("jsonrpc", "2.0"); put("id", id); put("result", result) })
        if (s.toByteArray(Charsets.UTF_8).size >= MAX_BYTES) return error(id, RpcError(-32004, "too_large", "the result is too large"))
        return s
    }

    private fun error(id: JsonElement, e: RpcError): String = json.encodeToString(JsonObject.serializer(), buildJsonObject {
        put("jsonrpc", "2.0"); put("id", id)
        putJsonObject("error") {
            put("code", e.code); put("message", e.message ?: e.name)
            putJsonObject("data") { put("v", 1); put("name", e.name); e.extra.forEach { (k, v) -> put(k, v) } }
        }
    })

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

    private fun call(params: JsonObject, caller: Caller): JsonObject {
        val name = (params["name"] as? JsonPrimitive)?.contentOrNull ?: throw RpcError(-32602, "invalid_params", "missing tool name")
        val args = (params["arguments"] as? JsonObject) ?: JsonObject(emptyMap())
        val store = host.store()
        val grants = grantsOf(caller, store)
        val out = when (name) {
            "memory.capture" -> capture(args, caller, grants, store)
            else -> {
                if (store == null) throw RpcError(-32001, "locked", "Engram is locked")
                when (name) {
                    "memory.search" -> search(args, caller, grants, store)
                    "memory.get" -> get(args, caller, grants, store)
                    "memory.forget" -> forget(args, caller, grants, store)
                    "cards.list" -> cardsList(args, caller, grants, store)
                    "cards.act" -> cardsAct(args, caller, grants, store)
                    else -> throw RpcError(-32602, "invalid_params", "unknown tool")
                }
            }
        }
        val text = json.encodeToString(JsonObject.serializer(), out)
        return buildJsonObject {
            put("v", 1); put("isError", false); put("structuredContent", out)
            putJsonArray("content") { add(buildJsonObject { put("type", "text"); put("text", text) }) }
        }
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
        store?.audit?.log(caller.label, "refused", dataClass, "", 0, allowed = false)
        if (dataClass in grants.revoked) throw RpcError(-32002, "not_allowed", "the user turned this off", mapOf("dataClass" to JsonPrimitive(dataClass)))
        throw RpcError(-32003, "approval_required", "needs the user's approval", mapOf("dataClass" to JsonPrimitive(dataClass), "approveAction" to JsonPrimitive(approveAction)))
    }

    private fun needRead(grants: Grants, caller: Caller, store: MemoryStore?): Sensitivity {
        grants.maxRead?.let { return it }
        need(grants, DataClass.READ_GENERAL, caller, store)
        error("unreachable")
    }

    // ---- memory.* -------------------------------------------------------------------------------------------------------

    private fun capture(args: JsonObject, caller: Caller, grants: Grants, store: MemoryStore?): JsonObject {
        val text = args.str("text")?.takeIf { it.isNotBlank() } ?: throw RpcError(-32602, "invalid_params", "text is required")
        if (text.length > MAX_CAPTURE_CHARS) throw RpcError(-32602, "invalid_params", "text is too long")
        if (store == null) {
            // locked: only a caller on the pinned allowlist that may write is taken into the sealed inbox; everyone else must wait
            if (grants.pinned == null || !grants.has(DataClass.WRITE)) throw RpcError(-32001, "locked", "Engram is locked")
        } else {
            need(grants, DataClass.WRITE, caller, store)
        }
        val c = NewCapture(
            source = CaptureSource.LINK, kind = ItemKind.parse(args.str("kind") ?: "note").let { if (it == ItemKind.SCREENSHOT || it == ItemKind.VOICE) ItemKind.OTHER else it },
            text = text, title = args.str("title").orEmpty().take(200), createdAt = host.now(),
            sensitivity = args.str("sensitivity")?.let { s -> Sensitivity.entries.firstOrNull { it.wire == s } },
            dueAt = args.long("dueAt"), people = args.list("people").map { it.take(100) }.take(20), actor = caller.label,
        )
        if (store == null) {
            host.enqueue(c)
            return buildJsonObject { put("v", 1); put("id", "q_" + Ids.new(host.now())); put("status", "queued") }
        }
        return when (val r = store.capture(c)) {
            is CaptureResult.Stored -> { store.audit.log(caller.label, "memory.capture", DataClass.WRITE, "", 1); buildJsonObject { put("v", 1); put("id", r.itemId); put("status", "stored") } }
            is CaptureResult.Refused -> throw RpcError(-32002, "not_allowed", r.reason)
        }
    }

    private fun search(args: JsonObject, caller: Caller, grants: Grants, store: MemoryStore): JsonObject {
        val max = needRead(grants, caller, store)
        val query = args.str("query") ?: ""
        val limit = (args.int("limit") ?: 20).coerceIn(1, 50)
        val kinds = args.list("kinds").mapNotNull { k -> ItemKind.entries.firstOrNull { it.wire == k } }.toSet().ifEmpty { null }
        val since = args.long("since")
        val fp = fingerprint(caller.label, query, args.list("kinds").joinToString(","), since?.toString().orEmpty(), max.wire)
        val offset = decodeCursor(args.str("cursor"), fp)
        val hits = store.search.search(query, limit + 1, offset, SearchFilter(kinds, since, max))
        val more = hits.size > limit
        val shown = hits.take(limit)
        var kept = shown.size
        var body: JsonObject
        while (true) {
            body = buildJsonObject {
                put("v", 1)
                put("items", JsonArray(shown.take(kept).map { itemJson(it.item, trim = SEARCH_TEXT_CHARS, score = it.score, snippet = it.snippet) }))
                if (more || kept < shown.size) put("nextCursor", encodeCursor(offset + kept, fp))
            }
            if (envelopeSize(body) <= TARGET_BYTES || kept <= 1) break
            kept--
        }
        if (kept == 1 && envelopeSize(body) >= MAX_BYTES) throw RpcError(-32004, "too_large", "one result is larger than the limit")
        store.audit.log(caller.label, "memory.search", DataClass.readFor(max), "query of ${query.length} characters", kept)
        return body
    }

    private fun get(args: JsonObject, caller: Caller, grants: Grants, store: MemoryStore): JsonObject {
        val id = args.str("id") ?: throw RpcError(-32602, "invalid_params", "id is required")
        needRead(grants, caller, store)
        val item = store.getItem(id) ?: throw RpcError(-32005, "not_found", "no such item")
        need(grants, DataClass.readFor(item.sensitivity), caller, store)
        val body = buildJsonObject { put("v", 1); put("item", itemJson(item, trim = Int.MAX_VALUE)) }
        if (envelopeSize(body) >= TARGET_BYTES) throw RpcError(-32004, "too_large", "this item is larger than the limit")
        store.audit.log(caller.label, "memory.get", DataClass.readFor(item.sensitivity), "", 1)
        return body
    }

    private fun forget(args: JsonObject, caller: Caller, grants: Grants, store: MemoryStore): JsonObject {
        val id = args.str("id") ?: throw RpcError(-32602, "invalid_params", "id is required")
        need(grants, DataClass.WRITE, caller, store)
        val item = store.getItem(id) ?: throw RpcError(-32005, "not_found", "no such item")
        need(grants, DataClass.readFor(item.sensitivity), caller, store)
        val req = Confirmations(store).request("forget", item.id, caller.label)
        return buildJsonObject { put("v", 1); put("status", "pending_confirmation"); put("requestId", req) }
    }

    // ---- cards.* --------------------------------------------------------------------------------------------------------

    private fun cardsList(args: JsonObject, caller: Caller, grants: Grants, store: MemoryStore): JsonObject {
        need(grants, DataClass.CARDS, caller, store)
        val max = grants.maxRead ?: Sensitivity.GENERAL
        val limit = (args.int("limit") ?: 20).coerceIn(1, 50)
        val kinds = args.list("kinds").mapNotNull { k -> CardKind.entries.firstOrNull { it.wire == k } }.toSet().ifEmpty { null }
        val fp = fingerprint(caller.label, "cards", args.list("kinds").joinToString(","), max.wire)
        val offset = decodeCursor(args.str("cursor"), fp)
        val cards = store.cards.list(kinds, limit + 1, offset, maxSensitivity = max)
        val more = cards.size > limit
        val shown = cards.take(limit)
        var kept = shown.size
        var body: JsonObject
        while (true) {
            body = buildJsonObject {
                put("v", 1)
                put("cards", JsonArray(shown.take(kept).map(::cardJson)))
                if (more || kept < shown.size) put("nextCursor", encodeCursor(offset + kept, fp))
            }
            if (envelopeSize(body) <= TARGET_BYTES || kept <= 1) break
            kept--
        }
        store.audit.log(caller.label, "cards.list", DataClass.CARDS, "", kept)
        return body
    }

    private fun cardsAct(args: JsonObject, caller: Caller, grants: Grants, store: MemoryStore): JsonObject {
        val id = args.str("id") ?: throw RpcError(-32602, "invalid_params", "id is required")
        val action = args.str("actionId") ?: throw RpcError(-32602, "invalid_params", "actionId is required")
        need(grants, DataClass.CARDS, caller, store)
        val card = store.cards.get(id) ?: throw RpcError(-32005, "not_found", "no such card")
        if (card.sensitivity.ordinal > (grants.maxRead ?: Sensitivity.GENERAL).ordinal) need(grants, DataClass.readFor(card.sensitivity), caller, store)
        // a caller never gets to skip the user's tap: confirmed is always false here
        return when (val r = store.cards.act(id, action, confirmed = false)) {
            is ActResult.Done -> {
                store.audit.log(caller.label, "cards.act", DataClass.CARDS, action, 1)
                buildJsonObject { put("v", 1); put("status", "done"); r.deepLink?.let { put("deepLink", it) }; r.text?.let { put("text", it) } }
            }
            is ActResult.NeedsConfirmation -> {
                store.db.execute("UPDATE pending_confirmations SET caller = ? WHERE id = ?", listOf(caller.label, r.requestId))
                store.audit.log(caller.label, "cards.act", DataClass.CARDS, "$action (waiting for the user)", 1)
                buildJsonObject { put("v", 1); put("status", "pending_confirmation"); put("requestId", r.requestId) }
            }
            is ActResult.Failed -> throw RpcError(-32602, "invalid_params", r.reason)
        }
    }

    // ---- json shapes ----------------------------------------------------------------------------------------------------

    private fun itemJson(i: Item, trim: Int, score: Double? = null, snippet: String? = null) = buildJsonObject {
        put("id", i.id); put("kind", i.kind.wire); put("source", i.source.wire); put("createdAt", i.createdAt)
        put("title", i.title)
        if (i.text.length > trim) { put("text", i.text.take(trim)); put("textTruncated", true) } else put("text", i.text)
        putJsonArray("people") { i.people.forEach { add(JsonPrimitive(it)) } }
        i.dueAt?.let { put("dueAt", it) }
        put("sensitivity", i.sensitivity.wire)
        if (i.attachments.isNotEmpty()) putJsonArray("attachments") {
            i.attachments.forEach { a -> add(buildJsonObject { put("uri", "engram://file/${a.id}"); put("mime", a.mime); put("size", a.size) }) }
        }
        score?.let { put("score", Math.round(it * 1000.0) / 1000.0) }
        snippet?.let { put("snippet", it) }
    }

    private fun cardJson(c: Card) = buildJsonObject {
        put("id", c.id); put("kind", c.kind.wire); put("title", c.title); put("subtitle", c.subtitle); put("reason", c.reason)
        put("sourceRef", c.sourceRef); put("priority", c.priority); put("sensitivity", c.sensitivity.wire)
        c.expiresAt?.let { put("expiresAt", it) }
        putJsonArray("actions") { c.actions.forEach { a -> add(buildJsonObject { put("id", a.id); put("label", a.label); put("needsConfirm", a.needsConfirm) }) } }
    }

    /** Size of the whole response this body would be sent in (the result appears twice: structuredContent and content[0].text). */
    private fun envelopeSize(body: JsonObject): Int {
        val text = json.encodeToString(JsonObject.serializer(), body)
        return text.toByteArray(Charsets.UTF_8).size * 2 + 200
    }

    // ---- cursors and small helpers --------------------------------------------------------------------------------------

    private fun fingerprint(vararg parts: String): String =
        MessageDigest.getInstance("SHA-256").digest(parts.joinToString("\u0000").toByteArray()).take(6).joinToString("") { "%02x".format(it) }

    private fun encodeCursor(offset: Int, fp: String) = Base64.getUrlEncoder().withoutPadding().encodeToString("$offset.$fp".toByteArray())

    private fun decodeCursor(c: String?, fp: String): Int {
        if (c.isNullOrEmpty()) return 0
        val raw = try { String(Base64.getUrlDecoder().decode(c)) } catch (_: Exception) { throw RpcError(-32602, "invalid_params", "bad cursor") }
        val (o, f) = raw.split('.', limit = 2).let { (it.getOrNull(0) ?: "") to (it.getOrNull(1) ?: "") }
        if (f != fp) throw RpcError(-32602, "invalid_params", "this cursor belongs to another query")
        return o.toIntOrNull()?.takeIf { it >= 0 } ?: throw RpcError(-32602, "invalid_params", "bad cursor")
    }

    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
    private fun JsonObject.int(k: String) = (this[k] as? JsonPrimitive)?.intOrNull
    private fun JsonObject.long(k: String) = (this[k] as? JsonPrimitive)?.longOrNull
    private fun JsonObject.list(k: String): List<String> = (this[k] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.contentOrNull } ?: emptyList()

    companion object {
        const val MAX_BYTES = 262_144
        /** Target for one response: a Binder transaction buffer is about 1 MB per process and a Java string is two bytes per char in a Parcel. */
        const val TARGET_BYTES = 200_000
        const val MAX_CAPTURE_CHARS = 100_000
        const val SEARCH_TEXT_CHARS = 4_000
    }
}
