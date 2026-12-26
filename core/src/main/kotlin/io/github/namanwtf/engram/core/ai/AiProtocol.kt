package io.github.namanwtf.engram.core.ai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

/** Why an AI request did not give an answer: what the provider said (the contract's error names), or what Engram found before or after. */
enum class AiErrorKind(val wire: String) {
    // from the provider (spec/cosmos-link-v1-ai.md, section 2)
    NOT_ALLOWED("not_allowed"),
    APPROVAL_REQUIRED("approval_required"),
    TOO_LARGE("too_large"),
    BUSY("busy"),
    NOT_AVAILABLE("not_available"),
    CLOUD_REFUSED("cloud_refused"),
    TIMEOUT("timeout"),
    USER_DISABLED("user_disabled"),
    /** The provider does not take this picture or recording: a format it does not read, or bytes it cannot decode (ai.read_text / ai.transcribe). */
    UNSUPPORTED_MEDIA("unsupported_media"),
    /** Any other JSON-RPC error (unknown method, invalid params, internal). */
    FAILED("failed"),
    // found by Engram
    /** The answer was not what the contract says (not JSON, wrong id, no text, an unknown `where`). */
    BAD_RESPONSE("bad_response"),
    /** The answer says it ran in the cloud although the request said on_device_only: it is not shown. */
    PRIVACY_BROKEN("privacy_broken"),
    /** The setting is off. */
    OFF("off"),
    /** Nothing that may be sent matched (or everything was sensitive, or personal with that switch off). */
    NOTHING_TO_SEND("nothing_to_send"),
    NOT_INSTALLED("not_installed"),
    /** Atom is installed but does not offer the AI provider role yet (no meta-data). */
    NO_AI("no_ai"),
    /** The package is Atom's but it is not signed with Atom's pinned key: refused, never bound. */
    CERT_MISMATCH("cert_mismatch"),
    /** This build has no fingerprint for Atom, so nothing can be checked: refused. */
    UNVERIFIED("unverified"),
    BIND_FAILED("bind_failed"),
    /** Engram stopped waiting (its own deadline). */
    DEADLINE("deadline"),
    /** The provider's process went away during the call. */
    GONE("gone"),
    /** The request's audit row could not be written (a database error), so nothing was sent. */
    NOT_LOGGED("not_logged"),
    /** The memory locked before the request's audit row could be written, so nothing was sent. */
    LOCKED("locked"),
    /** An item of the request was forgotten after it was planned, so nothing was sent. */
    FORGOTTEN("forgotten"),
    /** An item of the request may no longer be sent (now sensitive, or personal with that switch off), so nothing was sent. */
    CHANGED("changed"),
}

/** [where]: for [AiErrorKind.PRIVACY_BROKEN], where the provider says it ran (kept in the audit row). */
data class AiError(val kind: AiErrorKind, val approveAction: String? = null, val where: AiWhere? = null)

sealed interface AiOutcome<out T> {
    data class Ok<T>(val value: T) : AiOutcome<T>
    data class Err(val error: AiError) : AiOutcome<Nothing> {
        constructor(kind: AiErrorKind) : this(AiError(kind))
    }
}

/** [can] is what this model does: `generate`, `read_text`, `transcribe`. A model that lists none is taken to do `generate` (all it could do before `can` existed). */
data class AiModelInfo(val id: String, val name: String, val where: AiWhere, val provider: String?, val can: List<String> = listOf(AiProtocol.CAN_GENERATE))

/** [can] (top level) is what the provider can do now, with a ready model (`generate`, `read_text`, `transcribe`); empty is taken as `generate` only. */
data class AiInfo(val models: List<AiModelInfo>, val default: String?, val accepts: List<String>, val can: List<String> = listOf(AiProtocol.CAN_GENERATE)) {
    val onDevice: List<AiModelInfo> get() = models.filter { it.where == AiWhere.ON_DEVICE }
    val cloud: List<AiModelInfo> get() = models.filter { it.where == AiWhere.CLOUD }
    /** The provider offers a capability now AND has an on-device model that does it: the only state in which Engram sends that method (media is on-device only). */
    fun canOnDevice(capability: String): Boolean = capability in can && models.any { it.where == AiWhere.ON_DEVICE && capability in it.can }
}

/** A checked answer. [citations] are only ids Engram sent, in the order they were sent; [dropped] counts the others the provider named. */
data class AiAnswer(val text: String, val model: String, val where: AiWhere, val citations: List<String>, val dropped: Int = 0)

/** One line of text read from a picture: plain [text], [confidence] 0..1, and [box] `[x, y, width, height]` in pixels of the decoded picture (null when the provider gave none). */
data class AiTextLine(val text: String, val confidence: Double, val box: List<Int>?)

/** A checked `ai.read_text` answer: [lines] in reading order, the main [language] read (BCP 47, or null), the [model] and [where] (always on_device), and [truncated] when the provider dropped trailing lines. */
data class AiReadText(val lines: List<AiTextLine>, val language: String?, val model: String, val where: AiWhere, val truncated: Boolean) {
    /** The lines joined top to bottom into one block of plain text, the shape Engram stores as the picture's text. */
    val text: String get() = lines.joinToString("\n") { it.text }
}

/**
 * The messages of the AI provider role over Cosmos Link v1: building the requests and checking the answers. Nothing here trusts the
 * provider: every field of an answer is checked, cut to size and cleaned of control characters before the screen sees it.
 */
object AiProtocol {
    const val ACTION = "io.github.namanwtf.cosmos.action.LINK"
    const val META_PROVIDER = "io.github.namanwtf.cosmos.PROVIDER"
    const val META_AI = "io.github.namanwtf.cosmos.AI"
    const val TOOL_INFO = "ai.info"
    const val TOOL_GENERATE = "ai.generate"
    const val TOOL_READ_TEXT = "ai.read_text"
    /** The capability words of `ai.info`'s `can` (top level and per model). `transcribe` is specified but not yet offered by any provider (no offline speech model). */
    const val CAN_GENERATE = "generate"
    const val CAN_READ_TEXT = "read_text"
    const val CAN_TRANSCRIBE = "transcribe"
    /** The picture formats `ai.read_text` takes; the provider checks the bytes against this too (unsupported_media otherwise). */
    val READ_TEXT_MIMES = setOf("image/png", "image/jpeg", "image/webp")
    private const val MAX_INPUT_CHARS = 2_048
    private const val MAX_READ_LINES = 2_000
    private const val MAX_LINE_CHARS = 2_000
    /** Strictly under this, measured on the UTF-8 of the whole message (base contract, section 2). */
    const val MAX_MESSAGE_BYTES = 262_144
    /**
     * [DEADLINE_MS] is what Engram gives the provider by default; `deadline_ms` is never sent above [MAX_HOLD_MS]. For Atom it holds
     * for each model call, not for the whole request, and Atom may call its model a second time, so Engram's own wait for one request
     * may run longer than the deadline it sent: a one-off question's binding is still never held longer than [MAX_HOLD_MS], while a
     * digest waits up to `DigestWork.WAIT_MS` (130 seconds) inside its batch binding (D418).
     */
    const val DEADLINE_MS = 45_000L
    const val MAX_HOLD_MS = 60_000L
    const val MAX_QUESTION_CHARS = 1_000
    private const val MAX_MODEL_CHARS = 80
    private const val MAX_MODELS = 20

    private val json = Json { ignoreUnknownKeys = true }

    private fun rpc(id: Int, tool: String, arguments: JsonObject): String = json.encodeToString(
        JsonObject.serializer(),
        buildJsonObject {
            put("jsonrpc", "2.0"); put("id", id); put("method", "tools/call")
            put("params", buildJsonObject { put("v", 1); put("name", tool); put("arguments", arguments) })
        },
    )

    fun initializeRequest(id: Int, version: String): String = json.encodeToString(
        JsonObject.serializer(),
        buildJsonObject {
            put("jsonrpc", "2.0"); put("id", id); put("method", "initialize")
            put("params", buildJsonObject { put("v", 1); put("clientInfo", buildJsonObject { put("name", "engram"); put("version", version) }) })
        },
    )

    fun infoRequest(id: Int): String = rpc(id, TOOL_INFO, buildJsonObject { put("v", 1) })

    /** The `ai.generate` request, or null when it would not fit in one message (the packer's budget makes that impossible in practice). */
    fun generateRequest(id: Int, task: AiTask, question: String?, data: List<AiDataItem>, privacy: AiPrivacy, deadlineMs: Long = DEADLINE_MS): String? {
        val args = buildJsonObject {
            put("v", 1)
            put("task", task.wire)
            put("instructions", AiTemplates.instructions(task))
            question?.trim()?.take(MAX_QUESTION_CHARS)?.takeIf { it.isNotEmpty() }?.let { put("question", it) }
            put("data", AiPacker.toJson(data))
            put("privacy", privacy.wire)
            put("max_output_chars", task.maxOutputChars)
            put("deadline_ms", deadlineMs.coerceIn(1_000L, MAX_HOLD_MS))
        }
        val s = rpc(id, TOOL_GENERATE, args)
        return s.takeIf { it.toByteArray(Charsets.UTF_8).size < MAX_MESSAGE_BYTES }
    }

    /** The tool's result object of a `tools/call` answer, or the error it carries. */
    internal fun result(response: String, id: Int): AiOutcome<JsonObject> {
        if (response.toByteArray(Charsets.UTF_8).size >= MAX_MESSAGE_BYTES) return AiOutcome.Err(AiErrorKind.BAD_RESPONSE)
        val root = runCatching { json.parseToJsonElement(response) as? JsonObject }.getOrNull() ?: return AiOutcome.Err(AiErrorKind.BAD_RESPONSE)
        val rid = root["id"] as? JsonPrimitive
        if (rid == null || rid is JsonNull || rid.intOrNull != id) return AiOutcome.Err(AiErrorKind.BAD_RESPONSE)
        (root["error"] as? JsonObject)?.let { return AiOutcome.Err(mapError(it)) }
        val result = root["result"] as? JsonObject ?: return AiOutcome.Err(AiErrorKind.BAD_RESPONSE)
        if ((result["isError"] as? JsonPrimitive)?.contentOrNull == "true") return AiOutcome.Err(AiErrorKind.FAILED)
        val structured = result["structuredContent"] as? JsonObject
            ?: ((result["content"] as? JsonArray)?.firstOrNull() as? JsonObject)?.let { c ->
                (c["text"] as? JsonPrimitive)?.contentOrNull?.let { t -> runCatching { json.parseToJsonElement(t) as? JsonObject }.getOrNull() }
            }
            ?: return AiOutcome.Err(AiErrorKind.BAD_RESPONSE)
        return AiOutcome.Ok(structured)
    }

    /** A JSON-RPC error of the provider, by its code first (the contract's table), then by `data.name`. */
    fun mapError(error: JsonObject): AiError {
        val code = (error["code"] as? JsonPrimitive)?.intOrNull
        val data = error["data"] as? JsonObject
        val name = (data?.get("name") as? JsonPrimitive)?.contentOrNull
        val kind = when (code) {
            -32002 -> AiErrorKind.NOT_ALLOWED
            -32003 -> AiErrorKind.APPROVAL_REQUIRED
            -32004 -> AiErrorKind.TOO_LARGE
            -32006 -> AiErrorKind.BUSY
            -32010 -> AiErrorKind.NOT_AVAILABLE
            -32011 -> AiErrorKind.CLOUD_REFUSED
            -32012 -> AiErrorKind.TIMEOUT
            -32013 -> AiErrorKind.USER_DISABLED
            -32014 -> AiErrorKind.UNSUPPORTED_MEDIA
            else -> PROVIDER_ERRORS.firstOrNull { it.wire == name } ?: AiErrorKind.FAILED
        }
        // the activity to start is the provider's own: only a plain action name is kept (it is started explicitly in the provider's package)
        val approve = (data?.get("approveAction") as? JsonPrimitive)?.contentOrNull?.takeIf { kind == AiErrorKind.APPROVAL_REQUIRED && ACTION_NAME.matches(it) }
        return AiError(kind, approve)
    }

    private val PROVIDER_ERRORS = listOf(
        AiErrorKind.NOT_ALLOWED, AiErrorKind.APPROVAL_REQUIRED, AiErrorKind.TOO_LARGE, AiErrorKind.BUSY, AiErrorKind.NOT_AVAILABLE,
        AiErrorKind.CLOUD_REFUSED, AiErrorKind.TIMEOUT, AiErrorKind.USER_DISABLED, AiErrorKind.UNSUPPORTED_MEDIA,
    )
    private val ACTION_NAME = Regex("[A-Za-z0-9_.]{1,200}")

    fun parseInfo(response: String, id: Int): AiOutcome<AiInfo> {
        val r = result(response, id)
        if (r is AiOutcome.Err) return r
        val o = (r as AiOutcome.Ok).value
        val models = (o["models"] as? JsonArray).orEmpty().mapNotNull { e ->
            val m = e as? JsonObject ?: return@mapNotNull null
            val mid = m.str("id")?.let(::clean)?.take(MAX_MODEL_CHARS)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val where = AiWhere.parse(m.str("where")) ?: return@mapNotNull null
            AiModelInfo(mid, m.str("name")?.let(::clean)?.take(MAX_MODEL_CHARS)?.ifBlank { null } ?: mid, where, m.str("provider")?.let(::clean)?.take(MAX_MODEL_CHARS)?.ifBlank { null }, can = caps(m["can"]))
        }.distinctBy { it.id }.take(MAX_MODELS)
        val accepts = (o["accepts"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.take(10)
        // top-level `can`: what the provider can do now; absent (an older provider) is `generate` only
        val can = (o["can"] as? JsonArray)?.let { caps(it) } ?: listOf(CAN_GENERATE)
        return AiOutcome.Ok(AiInfo(models, o.str("default")?.takeIf { d -> models.any { it.id == d } }, accepts, can))
    }

    /** A `can` array, read as the known capability words only; a missing or empty array is `generate` (what a model did before `can` existed). */
    private fun caps(e: JsonElement?): List<String> {
        val words = (e as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            .filter { it == CAN_GENERATE || it == CAN_READ_TEXT || it == CAN_TRANSCRIBE }.distinct()
        return words.ifEmpty { listOf(CAN_GENERATE) }
    }

    /**
     * The `ai.read_text` request: reads the text in the picture named by the one-time capability URI [input] (section 2). [privacy] is always
     * `on_device_only` — a person's own pictures never go to a cloud model, whatever they chose for `ai.generate` (proposal section 5). Returns
     * null only if it would not fit one message, which the short argument limits make impossible in practice.
     */
    fun readTextRequest(id: Int, input: String, mime: String, languages: List<String>, deadlineMs: Long = DEADLINE_MS): String? {
        val args = buildJsonObject {
            put("v", 1)
            put("input", input.take(MAX_INPUT_CHARS))
            put("mime", mime)
            if (languages.isNotEmpty()) put("languages", JsonArray(languages.take(8).map { JsonPrimitive(it.take(MAX_MODEL_CHARS)) }))
            put("privacy", AiPrivacy.ON_DEVICE_ONLY.wire)
            put("deadline_ms", deadlineMs.coerceIn(1_000L, MAX_HOLD_MS))
        }
        val s = rpc(id, TOOL_READ_TEXT, args)
        return s.takeIf { it.toByteArray(Charsets.UTF_8).size < MAX_MESSAGE_BYTES }
    }

    /**
     * Checks an `ai.read_text` answer: `where` must be `on_device` (a picture read anywhere else is not kept, [AiErrorKind.PRIVACY_BROKEN]);
     * each line's text is cleaned of control and direction characters and cut to size; a line with no text is dropped. A picture with no text
     * gives an empty list, which is not an error.
     */
    fun parseReadText(response: String, id: Int): AiOutcome<AiReadText> {
        val r = result(response, id)
        if (r is AiOutcome.Err) return r
        val o = (r as AiOutcome.Ok).value
        val where = AiWhere.parse(o.str("where")) ?: return AiOutcome.Err(AiErrorKind.BAD_RESPONSE)
        if (where != AiWhere.ON_DEVICE) return AiOutcome.Err(AiError(AiErrorKind.PRIVACY_BROKEN, where = where))
        val lines = (o["lines"] as? JsonArray).orEmpty().take(MAX_READ_LINES).mapNotNull { e ->
            val l = e as? JsonObject ?: return@mapNotNull null
            val text = l.str("text")?.let(::clean)?.let { cut(it, MAX_LINE_CHARS) }?.trim().orEmpty()
            if (text.isEmpty()) return@mapNotNull null
            val confidence = (l["confidence"] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull?.coerceIn(0.0, 1.0) ?: 0.0
            val box = (l["box"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> !p.isString }?.intOrNull }?.takeIf { it.size == 4 }
            AiTextLine(text, confidence, box)
        }
        val language = o.str("language")?.let(::clean)?.trim()?.take(MAX_MODEL_CHARS)?.ifBlank { null }
        val model = o.str("model")?.let(::clean)?.trim()?.take(MAX_MODEL_CHARS).orEmpty()
        val truncated = (o["truncated"] as? JsonPrimitive)?.takeIf { !it.isString }?.contentOrNull == "true"
        return AiOutcome.Ok(AiReadText(lines, language, model, where, truncated))
    }

    /**
     * Checks an `ai.generate` answer against what was asked: the text must be there (it is cut to [maxChars] and cleaned), `where` must be
     * one of the two words, and `on_device` when the request was `on_device_only` (D370; a cloud answer is allowed only when [privacy] is
     * `allow_cloud`, D418). Only ids from [sent] are kept as citations, read from `citations` alone, never from the text: ids the model
     * wrote into its text in brackets ("... at 9:40 [n1]") are taken out of it ([stripIds]).
     */
    fun parseGenerate(response: String, id: Int, sent: List<String>, privacy: AiPrivacy, maxChars: Int): AiOutcome<AiAnswer> {
        val r = result(response, id)
        if (r is AiOutcome.Err) return r
        val o = (r as AiOutcome.Ok).value
        val text = o.str("text")?.let(::clean)?.let { stripIds(it, sent) }?.trim().orEmpty()
        if (text.isEmpty()) return AiOutcome.Err(AiErrorKind.BAD_RESPONSE)
        val where = AiWhere.parse(o.str("where")) ?: return AiOutcome.Err(AiErrorKind.BAD_RESPONSE)
        // an on_device_only request answered from anywhere else is not shown (D370); allow_cloud lets the cloud answer (D418)
        if (where != AiWhere.ON_DEVICE && privacy != AiPrivacy.ALLOW_CLOUD) return AiOutcome.Err(AiError(AiErrorKind.PRIVACY_BROKEN, where = where))
        val named = (o["citations"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }.distinct()
        val known = sent.toSet()
        val citations = sent.filter { it in named }
        val dropped = named.count { it !in known }
        val model = o.str("model")?.let(::clean)?.trim()?.take(MAX_MODEL_CHARS).orEmpty()
        return AiOutcome.Ok(AiAnswer(cut(text, maxChars), model, where, citations, dropped))
    }

    private fun JsonObject.str(k: String): String? = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

    /** A bracket holding only ids, "[n1]" or "[n1, n3]", with the spaces before it. */
    private val ID_BRACKET = Regex("""[ \t]*\[([^\[\]\n]{1,200})]""")
    private val NUMBERED_ID = Regex("""n[0-9]{1,3}""")

    /**
     * [text] without the brackets of ids the provider's model may write into it (Atom's model can end a line with them): a bracket
     * is taken out only when every entry in it is an id that was sent, or Atom's own `n1`-style label, so a bracket of ordinary words
     * stays. The ids themselves are read from `citations` only.
     */
    internal fun stripIds(text: String, sent: List<String>): String {
        val known = sent.toHashSet()
        return ID_BRACKET.replace(text) { m ->
            val parts = m.groupValues[1].split(',').map { it.trim() }
            if (parts.isNotEmpty() && parts.all { it in known || NUMBERED_ID.matches(it) }) "" else m.value
        }
    }

    /**
     * Drops what must not reach the screen from a provider's text: control characters (tabs and new lines stay) and the Unicode
     * direction overrides and isolates, which could make a line read differently from what it is.
     */
    fun clean(s: String): String = buildString(s.length) {
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            val keep = when {
                cp == '\n'.code || cp == '\t'.code -> true
                cp == '\r'.code -> false
                cp < 0x20 || cp in 0x7F..0x9F -> false
                cp in 0x202A..0x202E || cp in 0x2066..0x2069 || cp == 0x200E || cp == 0x200F -> false
                cp == 0xFEFF -> false
                else -> true
            }
            if (keep) appendCodePoint(cp)
            i += Character.charCount(cp)
        }
    }

    /** [text] cut to [max] characters on a safe boundary, with "…", when longer. */
    fun cut(text: String, max: Int): String {
        if (text.length <= max) return text
        return text.substring(0, AiPacker.safeCut(text, max - 1)).trimEnd() + "…"
    }
}
