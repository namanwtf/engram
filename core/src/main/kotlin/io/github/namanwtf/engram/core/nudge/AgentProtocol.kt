package io.github.namanwtf.engram.core.nudge

import io.github.namanwtf.engram.core.ai.AiPrivacy
import io.github.namanwtf.engram.core.ai.AiProtocol
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * Why an `agent.*` worker call (spec/cosmos-link-v1-memory.md, section 5) did not succeed: what Atom said (the contract's
 * JSON-RPC codes in section 5.5), or what Engram found in the answer. Nothing here trusts Atom: every field of an answer is
 * checked, cut to size and cleaned of control characters before the screen sees it ([AiProtocol.clean]).
 */
enum class AgentErrorKind(val wire: String) {
    /** -32601: Atom does not offer this tool (built before this addendum). Engram falls back to "Open Atom" and waits 6 hours. */
    TOOL_NOT_OFFERED("tool_not_offered"),
    /** -32602: bad arguments — a bug on one side. (An older Atom that answers -32602 "Unknown tool." is read as [TOOL_NOT_OFFERED].) */
    BAD_ARGUMENTS("bad_arguments"),
    /** -32006: busy, or past an hourly limit. [AgentError.retryAfterMs] carries `data.retryAfterMs`, or is null when Atom gave none — the caller then waits [AgentProtocol.DEFAULT_BUSY_RETRY_MS] (section 5.5). */
    BUSY("busy"),
    /** -32003: Atom has not been allowed for Engram yet; [AgentError.approveAction] is the action to start on the person's tap. */
    APPROVAL_REQUIRED("approval_required"),
    /** -32002: refused in Atom. */
    NOT_ALLOWED("not_allowed"),
    /** -32013: switched off in Atom. */
    USER_DISABLED("user_disabled"),
    /** -32010: no model (agent.prepare). */
    NO_MODEL("no_model"),
    /** -32011: cloud not allowed (agent.prepare). */
    CLOUD_REFUSED("cloud_refused"),
    /** -32012: timed out (agent.prepare). */
    TIMEOUT("timeout"),
    /** Any other JSON-RPC error. */
    FAILED("failed"),
    /** The answer was not what the contract says (not JSON, wrong id, an unknown status, a missing required field). */
    BAD_RESPONSE("bad_response"),
    // ---- found by Engram's transport (the app client), not from Atom ----
    /** Atom is not installed. */
    NOT_INSTALLED("not_installed"),
    /** Atom is installed but offers no Cosmos Link provider service to bind. */
    NO_PROVIDER("no_provider"),
    /** Atom's package is not signed with Atom's pinned key: refused, never bound. */
    CERT_MISMATCH("cert_mismatch"),
    /** This build has no fingerprint for Atom, so nothing can be checked: refused. */
    UNVERIFIED("unverified"),
    /** The service would not bind. */
    BIND_FAILED("bind_failed"),
    /** Engram stopped waiting (its own deadline). */
    DEADLINE("deadline"),
    /** Atom's process went away during the call. */
    GONE("gone"),
}

/**
 * [approveAction]: for [AgentErrorKind.APPROVAL_REQUIRED], Atom's own action to start on a tap. [retryAfterMs]: for
 * [AgentErrorKind.BUSY] — Atom's own backoff, or null when it gave none, in which case the caller waits
 * [AgentProtocol.DEFAULT_BUSY_RETRY_MS]. It is never defaulted here, so the caller can tell "Atom asked for X" from "Atom said nothing".
 * [providerPackage]: the package of the provider that answered, filled in by the transport (not the wire) for an
 * [AgentErrorKind.APPROVAL_REQUIRED] so the one-time OK is opened in the exact Atom that was bound — the debug or the release build —
 * rather than a fixed name that may not be installed. Null when there was no bound provider (the stop came before binding).
 */
data class AgentError(val kind: AgentErrorKind, val approveAction: String? = null, val retryAfterMs: Long? = null, val providerPackage: String? = null)

sealed interface AgentOutcome<out T> {
    data class Ok<T>(val value: T) : AgentOutcome<T>
    data class Err(val error: AgentError) : AgentOutcome<Nothing> {
        constructor(kind: AgentErrorKind) : this(AgentError(kind))
    }
}

/** `agent.prepare` result: the id of the preparation to poll with `agent.prepared`. */
data class Prepared(val preparedId: String)

/** The state of a preparation (`agent.prepared`, section 5.2). */
enum class PrepStatus { PENDING, READY, FAILED, EXPIRED }

/** What a ready draft is for (section 5.2): a message to send, or a brief to read. Null when Atom did not say (an older Atom). */
enum class PrepAction { SEND, READ }

/**
 * A checked `agent.prepared` answer. [summary] and [draft] are present when [status] is [PrepStatus.READY] (and [summary] may
 * explain a [PrepStatus.FAILED]); both are Atom's words, cleaned and cut, shown as plain text attributed to Atom. [action] is
 * read straight from the answer, never inferred from the kind; it is null when Atom did not give a word Engram knows, and the
 * app then decides send-versus-read by the section 5.2 rules (a single recipient, and the interim kind list for an older Atom).
 */
data class Preparation(val status: PrepStatus, val action: PrepAction?, val summary: String?, val draft: String?)

/** The outcome of starting an action (`agent.act`, section 5.3). */
enum class ActStatus { STARTED, FAILED }

/**
 * A checked `agent.act` answer. [taskId] is present with [ActStatus.STARTED]. [retryAt] (epoch ms, nullable) marks a `failed`
 * that is only early — a window that has not opened yet — so Engram re-posts at that time rather than dropping the nudge.
 * [message] is Atom's plain-words reason, cleaned and cut, shown word for word.
 */
data class Acted(val status: ActStatus, val taskId: String?, val retryAt: Long?, val message: String?)

/** The state of a running or finished task (`agent.status`, section 5.4). An unrecognised word is read as [UNKNOWN]. */
enum class TaskStatus { RUNNING, WAITING_FOR_APPROVAL, DONE, FAILED, CANCELLED, UNKNOWN }

/** A checked `agent.status` answer. [retryAt] and [message] as in [Acted]. */
data class TaskState(val status: TaskStatus, val retryAt: Long?, val message: String?)

/**
 * The messages of the worker calls Engram makes to Atom over Cosmos Link v1 (section 5): building the four requests and
 * checking the four answers. The same transport, trust check and `initialize` handshake as the AI role ([AiProtocol]); only
 * the tool names, arguments and results differ. The `signal` argument is assembled by the caller (it needs the memory) and
 * passed here as a JSON object, already cut to the sensitivity rules; this layer only bounds its size.
 */
object AgentProtocol {
    const val TOOL_PREPARE = "agent.prepare"
    const val TOOL_PREPARED = "agent.prepared"
    const val TOOL_ACT = "agent.act"
    const val TOOL_STATUS = "agent.status"

    /** `data.retryAfterMs` default for a -32006 that gives none (section 5.5). */
    const val DEFAULT_BUSY_RETRY_MS = 15 * 60_000L

    private const val MAX_ID = 200
    private const val MAX_KIND = 40
    private const val MAX_TITLE = 200
    private const val MAX_INSTRUCTION = 4_000
    /** The `signal` JSON, measured in characters (section 5.1). */
    private const val MAX_SIGNAL_CHARS = 20_000
    private const val MAX_DRAFT = 4_000
    private const val MAX_SUMMARY = 300
    private const val MAX_MESSAGE = 300

    private val json = Json { ignoreUnknownKeys = true }

    private fun rpc(id: Int, tool: String, arguments: JsonObject): String = json.encodeToString(
        JsonObject.serializer(),
        buildJsonObject {
            put("jsonrpc", "2.0"); put("id", id); put("method", "tools/call")
            put("params", buildJsonObject { put("v", 1); put("name", tool); put("arguments", arguments) })
        },
    )

    /** Strictly under this, or the request cannot be sent (null). The short argument limits make that impossible in practice. */
    private fun sized(s: String): String? = s.takeIf { it.toByteArray(Charsets.UTF_8).size < AiProtocol.MAX_MESSAGE_BYTES }

    /** The `signal` object serialised and bounded to [MAX_SIGNAL_CHARS]; null when it is too large to send. */
    private fun signalJson(signal: JsonObject): JsonObject? =
        signal.takeIf { json.encodeToString(JsonObject.serializer(), it).length <= MAX_SIGNAL_CHARS }

    /** `agent.prepare` (5.1). Null when the signal is too large, or the whole message would not fit. */
    fun prepareRequest(
        rpcId: Int, id: String, kind: String, title: String, instruction: String, signal: JsonObject,
        by: Long? = null, privacy: AiPrivacy = AiPrivacy.ON_DEVICE_ONLY,
    ): String? {
        val sig = signalJson(signal) ?: return null
        val args = buildJsonObject {
            put("v", 1)
            put("id", id.take(MAX_ID))
            put("kind", kind.take(MAX_KIND))
            put("title", title.take(MAX_TITLE))
            put("instruction", instruction.take(MAX_INSTRUCTION))
            put("signal", sig)
            by?.let { put("by", it) }
            put("privacy", privacy.wire)
        }
        return sized(rpc(rpcId, TOOL_PREPARE, args))
    }

    /** `agent.prepared` (5.2). */
    fun preparedRequest(rpcId: Int, preparedId: String): String =
        rpc(rpcId, TOOL_PREPARED, buildJsonObject { put("v", 1); put("preparedId", preparedId.take(MAX_ID)) })

    /** `agent.act` (5.3). Null when a given signal is too large, or the whole message would not fit. */
    fun actRequest(
        rpcId: Int, id: String, kind: String, title: String, instruction: String,
        signal: JsonObject? = null, preparedId: String? = null, draft: String? = null, confirmed: Boolean? = null,
    ): String? {
        val sig = if (signal != null) (signalJson(signal) ?: return null) else null
        val args = buildJsonObject {
            put("v", 1)
            put("id", id.take(MAX_ID))
            put("kind", kind.take(MAX_KIND))
            put("title", title.take(MAX_TITLE))
            put("instruction", instruction.take(MAX_INSTRUCTION))
            sig?.let { put("signal", it) }
            preparedId?.let { put("preparedId", it.take(MAX_ID)) }
            draft?.let { put("draft", it.take(MAX_DRAFT)) }
            confirmed?.let { put("confirmed", it) }
        }
        return sized(rpc(rpcId, TOOL_ACT, args))
    }

    /** `agent.status` (5.4). */
    fun statusRequest(rpcId: Int, taskId: String): String =
        rpc(rpcId, TOOL_STATUS, buildJsonObject { put("v", 1); put("taskId", taskId.take(MAX_ID)) })

    /** The tool's result object of a `tools/call` answer, or the error it carries (mirrors [AiProtocol]'s own envelope handling). */
    private fun result(response: String, id: Int): AgentOutcome<JsonObject> {
        if (response.toByteArray(Charsets.UTF_8).size >= AiProtocol.MAX_MESSAGE_BYTES) return AgentOutcome.Err(AgentErrorKind.BAD_RESPONSE)
        val root = runCatching { json.parseToJsonElement(response) as? JsonObject }.getOrNull() ?: return AgentOutcome.Err(AgentErrorKind.BAD_RESPONSE)
        val rid = root["id"] as? JsonPrimitive
        if (rid == null || rid is JsonNull || rid.intOrNull != id) return AgentOutcome.Err(AgentErrorKind.BAD_RESPONSE)
        (root["error"] as? JsonObject)?.let { return AgentOutcome.Err(mapError(it)) }
        val res = root["result"] as? JsonObject ?: return AgentOutcome.Err(AgentErrorKind.BAD_RESPONSE)
        if ((res["isError"] as? JsonPrimitive)?.contentOrNull == "true") return AgentOutcome.Err(AgentErrorKind.FAILED)
        val structured = res["structuredContent"] as? JsonObject
            ?: ((res["content"] as? JsonArray)?.firstOrNull() as? JsonObject)?.let { c ->
                (c["text"] as? JsonPrimitive)?.contentOrNull?.let { t -> runCatching { json.parseToJsonElement(t) as? JsonObject }.getOrNull() }
            }
            ?: return AgentOutcome.Err(AgentErrorKind.BAD_RESPONSE)
        return AgentOutcome.Ok(structured)
    }

    /** A JSON-RPC error of Atom, by its code (section 5.5). A -32602 whose message is exactly "Unknown tool." is an older Atom, read as [AgentErrorKind.TOOL_NOT_OFFERED]. */
    fun mapError(error: JsonObject): AgentError {
        val code = (error["code"] as? JsonPrimitive)?.intOrNull
        val msg = (error["message"] as? JsonPrimitive)?.contentOrNull
        val data = error["data"] as? JsonObject
        val kind = when (code) {
            -32601 -> AgentErrorKind.TOOL_NOT_OFFERED
            -32602 -> if (msg?.trim() == "Unknown tool.") AgentErrorKind.TOOL_NOT_OFFERED else AgentErrorKind.BAD_ARGUMENTS
            -32006 -> AgentErrorKind.BUSY
            -32003 -> AgentErrorKind.APPROVAL_REQUIRED
            -32002 -> AgentErrorKind.NOT_ALLOWED
            -32013 -> AgentErrorKind.USER_DISABLED
            -32010 -> AgentErrorKind.NO_MODEL
            -32011 -> AgentErrorKind.CLOUD_REFUSED
            -32012 -> AgentErrorKind.TIMEOUT
            else -> AgentErrorKind.FAILED
        }
        val approve = (data?.get("approveAction") as? JsonPrimitive)?.contentOrNull
            ?.takeIf { kind == AgentErrorKind.APPROVAL_REQUIRED && ACTION_NAME.matches(it) }
        val retry = (data?.get("retryAfterMs") as? JsonPrimitive)?.takeIf { !it.isString }?.asEpochMs()
            ?.takeIf { kind == AgentErrorKind.BUSY }
        return AgentError(kind, approve, retry)
    }

    private val ACTION_NAME = Regex("[A-Za-z0-9_.]{1,200}")

    fun parsePrepare(response: String, id: Int): AgentOutcome<Prepared> {
        val o = when (val r = result(response, id)) { is AgentOutcome.Err -> return r; is AgentOutcome.Ok -> r.value }
        val pid = o.str("preparedId")?.let(AiProtocol::clean)?.trim()?.take(MAX_ID)?.takeIf { it.isNotEmpty() }
            ?: return AgentOutcome.Err(AgentErrorKind.BAD_RESPONSE)
        return AgentOutcome.Ok(Prepared(pid))
    }

    fun parsePrepared(response: String, id: Int): AgentOutcome<Preparation> {
        val o = when (val r = result(response, id)) { is AgentOutcome.Err -> return r; is AgentOutcome.Ok -> r.value }
        val status = when (o.str("status")?.trim()?.lowercase()) {
            "pending" -> PrepStatus.PENDING
            "ready" -> PrepStatus.READY
            "failed" -> PrepStatus.FAILED
            "expired" -> PrepStatus.EXPIRED
            else -> return AgentOutcome.Err(AgentErrorKind.BAD_RESPONSE)
        }
        val action = when (o.str("action")?.trim()?.lowercase()) {
            "send" -> PrepAction.SEND
            "read" -> PrepAction.READ
            else -> null
        }
        val summary = o.str("summary")?.let(AiProtocol::clean)?.let { AiProtocol.cut(it, MAX_SUMMARY) }?.trim()?.ifEmpty { null }
        val draft = o.str("draft")?.let(AiProtocol::clean)?.let { AiProtocol.cut(it, MAX_DRAFT) }?.trim()?.ifEmpty { null }
        return AgentOutcome.Ok(Preparation(status, action, summary, draft))
    }

    fun parseAct(response: String, id: Int): AgentOutcome<Acted> {
        val o = when (val r = result(response, id)) { is AgentOutcome.Err -> return r; is AgentOutcome.Ok -> r.value }
        val status = when (o.str("status")?.trim()?.lowercase()) {
            "started" -> ActStatus.STARTED
            "failed" -> ActStatus.FAILED
            else -> return AgentOutcome.Err(AgentErrorKind.BAD_RESPONSE)
        }
        val taskId = o.str("taskId")?.let(AiProtocol::clean)?.trim()?.take(MAX_ID)?.ifEmpty { null }
        if (status == ActStatus.STARTED && taskId == null) return AgentOutcome.Err(AgentErrorKind.BAD_RESPONSE)
        return AgentOutcome.Ok(Acted(status, taskId, o.epochMs("retryAt"), o.message()))
    }

    fun parseStatus(response: String, id: Int): AgentOutcome<TaskState> {
        val o = when (val r = result(response, id)) { is AgentOutcome.Err -> return r; is AgentOutcome.Ok -> r.value }
        val status = when (o.str("status")?.trim()?.lowercase()) {
            "running" -> TaskStatus.RUNNING
            "waiting_for_approval" -> TaskStatus.WAITING_FOR_APPROVAL
            "done" -> TaskStatus.DONE
            "failed" -> TaskStatus.FAILED
            "cancelled" -> TaskStatus.CANCELLED
            else -> TaskStatus.UNKNOWN
        }
        return AgentOutcome.Ok(TaskState(status, o.epochMs("retryAt"), o.message()))
    }

    private fun JsonObject.str(k: String): String? = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

    /** A non-negative epoch-ms number, or null (a string, a negative, or absent is null). A number Atom wrote as a float (e.g. `1.76e12`) is still read, so an early-`failed` nudge is re-posted rather than dropped. */
    private fun JsonObject.epochMs(k: String): Long? = (this[k] as? JsonPrimitive)?.takeIf { !it.isString }?.asEpochMs()

    /** This numeric primitive as a non-negative Long, tolerating an integer or a float, else null. */
    private fun JsonPrimitive.asEpochMs(): Long? = (longOrNull ?: doubleOrNull?.takeIf { it.isFinite() }?.toLong())?.takeIf { it >= 0 }

    /** Atom's plain-words `message`, cleaned and cut; shown word for word (section 5.4). */
    private fun JsonObject.message(): String? = str("message")?.let(AiProtocol::clean)?.let { AiProtocol.cut(it, MAX_MESSAGE) }?.trim()?.ifEmpty { null }
}
