package io.github.namanwtf.engram.link

import android.app.Service
import android.content.Intent
import android.os.IBinder
import io.github.namanwtf.cosmos.ICosmosProvider
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/**
 * A stand-in AI provider (spec/cosmos-link-v1-ai.md) for the instrumented tests of [AiClient] (D117). Debug builds only, not exported,
 * and it refuses to bind until a test sets [enabled]: a debug build that is just being used never has an AI provider in it.
 */
class FakeAiProviderService : Service() {
    /** SLOW: a slow `ai.generate`; SLOW_INIT: a slow `initialize` (8 s each). */
    /** [CLOUD_REFUSED]: an Atom with no on-device model, refusing an `on_device_only` request. */
    /** [DIGEST]: answers with the lines of a capture's digest (D390); [NO_LOCAL]: `ai.info` lists only a cloud model. */
    enum class Mode { ANSWER, CLOUD_ANSWER, CLOUD_REFUSED, BUSY, SLOW, SLOW_INIT, DIGEST, NO_LOCAL }

    companion object {
        /** Its own action (debug manifest), so it is never a second Cosmos Link service of Engram's package. */
        const val ACTION = "io.github.namanwtf.engram.debug.action.FAKE_AI_PROVIDER"
        @Volatile var enabled = false
        @Volatile var mode = Mode.ANSWER
        /** When set, every `agent.*` call answers this JSON-RPC error code instead of its happy-path result (AgentClient tests). */
        @Volatile var agentErrorCode: Int? = null
        /** Carried in a `-32006` error's `data.retryAfterMs`. */
        @Volatile var agentRetryAfterMs: Long? = null
        /** Carried in a `-32003` error's `data.approveAction`. */
        @Volatile var agentApproveAction: String? = null
        /** What `agent.prepared` reports. */
        @Volatile var agentPreparedStatus = "ready"
        /** The `summary` `agent.prepared` returns — Atom's own words, shown only for an explained failure (failed). */
        @Volatile var agentPreparedSummary = "A warm note"
        /** The `action` `agent.prepared` returns: "send" (a message to send) or "read" (a brief). It picks the reminder screen's heading (D477). */
        @Volatile var agentPreparedAction = "send"
        /** The `draft` `agent.prepared` returns — the message or brief itself. Blank it to exercise the fallback to the summary (D477). */
        @Volatile var agentPreparedDraft = "Happy birthday, Asha!"
        /** When true, every `agent.*` call throws across the binder (AgentClient maps it to FAILED). */
        @Volatile var agentThrows = false
        /** Every request string received, in order. */
        val received = CopyOnWriteArrayList<String>()
        /** Bindings open right now (the client must leave none behind). */
        val bound = AtomicInteger(0)

        fun reset() {
            enabled = false; mode = Mode.ANSWER; received.clear()
            agentErrorCode = null; agentRetryAfterMs = null; agentApproveAction = null; agentPreparedStatus = "ready"; agentPreparedSummary = "A warm note"; agentPreparedAction = "send"; agentPreparedDraft = "Happy birthday, Asha!"; agentThrows = false
        }
    }

    private val json = Json { ignoreUnknownKeys = true }

    private val binder = object : ICosmosProvider.Stub() {
        override fun call(request: String?): String {
            val r = request ?: ""
            received += r
            val o = json.parseToJsonElement(r).jsonObject
            val id = o["id"] ?: JsonPrimitive(0)
            fun result(sc: JsonObject) = buildJsonObject { put("jsonrpc", "2.0"); put("id", id); put("result", buildJsonObject { put("v", 1); put("structuredContent", sc) }) }.toString()
            fun agentError(code: Int) = buildJsonObject {
                put("jsonrpc", "2.0"); put("id", id)
                put("error", buildJsonObject {
                    put("code", code); put("message", "agent error")
                    if (agentRetryAfterMs != null || agentApproveAction != null) put("data", buildJsonObject {
                        put("v", 1); agentRetryAfterMs?.let { put("retryAfterMs", it) }; agentApproveAction?.let { put("approveAction", it) }
                    })
                })
            }.toString()
            if ((o["method"] as? JsonPrimitive)?.contentOrNull == "initialize") {
                if (mode == Mode.SLOW_INIT) Thread.sleep(8_000)
                return result(buildJsonObject { put("v", 1); put("serverInfo", buildJsonObject { put("name", "fake-ai") }) })
            }
            val params = o["params"]?.jsonObject
            val name = (params?.get("name") as? JsonPrimitive)?.contentOrNull
            val args = params?.get("arguments")?.jsonObject
            return when (name) {
                "ai.info" -> result(buildJsonObject {
                    put("v", 1)
                    put("models", buildJsonArray {
                        if (mode != Mode.NO_LOCAL) add(buildJsonObject { put("id", "fake-local"); put("name", "Fake Local"); put("where", "on_device") })
                        add(buildJsonObject { put("id", "fake-cloud"); put("name", "Fake Cloud"); put("where", "cloud"); put("provider", "Example AI") })
                    })
                    put("default", if (mode == Mode.NO_LOCAL) "fake-cloud" else "fake-local")
                    put("accepts", buildJsonArray { add(JsonPrimitive("text")) })
                })
                "ai.generate" -> when (mode) {
                    Mode.BUSY -> buildJsonObject {
                        put("jsonrpc", "2.0"); put("id", id)
                        put("error", buildJsonObject { put("code", -32006); put("message", "busy"); put("data", buildJsonObject { put("v", 1); put("name", "busy") }) })
                    }.toString()
                    Mode.CLOUD_REFUSED -> buildJsonObject {
                        put("jsonrpc", "2.0"); put("id", id)
                        put("error", buildJsonObject { put("code", -32011); put("message", "no on-device model"); put("data", buildJsonObject { put("v", 1); put("name", "cloud_refused") }) })
                    }.toString()
                    Mode.SLOW -> { Thread.sleep(8_000); result(buildJsonObject { put("v", 1); put("text", "late"); put("where", "on_device") }) }
                    Mode.DIGEST -> result(buildJsonObject {
                        put("v", 1)
                        put("text", "Title: Flight to Pune\nSummary: A flight to Pune on Friday at 9:40.\nTo-do: Pack the charger")
                        put("model", "Fake Local")
                        put("where", "on_device")
                    })
                    else -> {
                        val data = (args?.get("data") as? JsonArray).orEmpty().map { it.jsonObject }
                        val first = data.firstOrNull()
                        result(buildJsonObject {
                            put("v", 1)
                            put("text", "Fake answer from ${data.size} items")
                            put("model", "Fake Local")
                            put("where", if (mode == Mode.CLOUD_ANSWER) "cloud" else "on_device")
                            put("citations", buildJsonArray {
                                first?.get("id")?.let { add(it) }
                                add(JsonPrimitive("not-an-id-that-was-sent"))
                            })
                        })
                    }
                }
                "agent.prepare", "agent.prepared", "agent.act", "agent.status" -> {
                    if (agentThrows) throw IllegalStateException("boom") // a provider that throws across the binder (-> FAILED)
                    if (mode == Mode.SLOW) Thread.sleep(8_000) // a slow agent call, to test the deadline and the abandon
                    agentErrorCode?.let { agentError(it) } ?: when (name) {
                        "agent.prepare" -> result(buildJsonObject { put("v", 1); put("preparedId", "p-1") })
                        "agent.prepared" -> result(buildJsonObject { put("v", 1); put("status", agentPreparedStatus); put("action", agentPreparedAction); put("summary", agentPreparedSummary); put("draft", agentPreparedDraft) })
                        "agent.act" -> result(buildJsonObject { put("v", 1); put("status", "started"); put("taskId", "t-1") })
                        else -> result(buildJsonObject { put("v", 1); put("status", "done"); put("message", "Sent to Asha on WhatsApp") })
                    }
                }
                else -> buildJsonObject {
                    put("jsonrpc", "2.0"); put("id", id)
                    put("error", buildJsonObject { put("code", -32601); put("message", "unknown") })
                }.toString()
            }
        }

        override fun open(uri: String?) = null
    }

    override fun onBind(intent: Intent?): IBinder? {
        if (!enabled) return null
        bound.incrementAndGet()
        return binder
    }

    override fun onUnbind(intent: Intent?): Boolean {
        bound.updateAndGet { if (it > 0) it - 1 else 0 }
        return false
    }
}
