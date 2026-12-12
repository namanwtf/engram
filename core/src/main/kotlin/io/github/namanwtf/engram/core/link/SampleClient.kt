package io.github.namanwtf.engram.core.link

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/** A Cosmos Link v1 error as a client sees it. */
class LinkException(val code: Int, val name: String, message: String, val data: JsonObject) : Exception(message) {
    val dataClass: String? get() = (data["dataClass"] as? JsonPrimitive)?.contentOrNull
    val approveAction: String? get() = (data["approveAction"] as? JsonPrimitive)?.contentOrNull
}

/**
 * The smallest useful client of Cosmos Link v1, over any [transport] that sends one request string and returns the response string
 * (a bound `ICosmosProvider.call` on a phone, a [LinkHandler] in tests). It is also the reference for how Atom, Valence and others
 * should talk to a provider: one JSON-RPC message per call, `"v":1` in every payload, cursors followed until none is left.
 */
class SampleClient(private val clientName: String = "sample", private val transport: (String) -> String) {
    private val json = Json { ignoreUnknownKeys = true }
    private var next = 1

    private fun rpc(method: String, params: JsonObject): JsonObject {
        val req = buildJsonObject { put("jsonrpc", "2.0"); put("id", next++); put("method", method); put("params", params) }
        val resp = json.parseToJsonElement(transport(json.encodeToString(JsonObject.serializer(), req))).jsonObject
        (resp["error"] as? JsonObject)?.let { e ->
            val data = (e["data"] as? JsonObject) ?: JsonObject(emptyMap())
            throw LinkException(((e["code"] as? JsonPrimitive)?.intOrNull ?: -32603), (data["name"] as? JsonPrimitive)?.contentOrNull ?: "error", (e["message"] as? JsonPrimitive)?.contentOrNull ?: "", data)
        }
        return resp["result"]!!.jsonObject
    }

    fun initialize(): JsonObject = rpc("initialize", buildJsonObject { put("v", 1); put("clientInfo", buildJsonObject { put("name", clientName); put("version", "1") }) })

    fun tools(): List<String> = (rpc("tools/list", buildJsonObject { put("v", 1) })["tools"] as JsonArray).map { (it.jsonObject["name"] as JsonPrimitive).content }

    /** Calls a tool and returns its `structuredContent`. */
    fun call(tool: String, args: Map<String, JsonElement> = emptyMap()): JsonObject {
        val r = rpc("tools/call", buildJsonObject { put("v", 1); put("name", tool); put("arguments", JsonObject(args)) })
        return r["structuredContent"]!!.jsonObject
    }

    fun capture(text: String, title: String? = null, sensitivity: String? = null): JsonObject =
        call("memory.capture", buildMap { put("text", JsonPrimitive(text)); title?.let { put("title", JsonPrimitive(it)) }; sensitivity?.let { put("sensitivity", JsonPrimitive(it)) } })

    /** All pages of a search, following `nextCursor`. */
    fun searchAll(query: String, pageSize: Int = 50, maxPages: Int = 100): List<JsonObject> =
        paged("memory.search", "items", mapOf("query" to JsonPrimitive(query), "limit" to JsonPrimitive(pageSize)), maxPages)

    fun cardsAll(pageSize: Int = 50): List<JsonObject> = paged("cards.list", "cards", mapOf("limit" to JsonPrimitive(pageSize)), 100)

    fun get(id: String): JsonObject = call("memory.get", mapOf("id" to JsonPrimitive(id)))["item"]!!.jsonObject

    fun forget(id: String): JsonObject = call("memory.forget", mapOf("id" to JsonPrimitive(id)))

    fun act(cardId: String, actionId: String): JsonObject = call("cards.act", mapOf("id" to JsonPrimitive(cardId), "actionId" to JsonPrimitive(actionId)))

    private fun paged(tool: String, field: String, base: Map<String, JsonElement>, maxPages: Int): List<JsonObject> {
        val out = ArrayList<JsonObject>()
        var cursor: String? = null
        repeat(maxPages) {
            val r = call(tool, if (cursor == null) base else base + ("cursor" to JsonPrimitive(cursor)))
            (r[field] as JsonArray).forEach { out += it.jsonObject }
            cursor = (r["nextCursor"] as? JsonPrimitive)?.contentOrNull
            if (cursor == null) return out
        }
        error("too many pages")
    }
}
