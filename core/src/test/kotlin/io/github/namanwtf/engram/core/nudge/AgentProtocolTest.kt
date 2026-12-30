package io.github.namanwtf.engram.core.nudge

import io.github.namanwtf.engram.core.ai.AiPrivacy
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AgentProtocolTest {
    private val json = Json { ignoreUnknownKeys = true }
    private fun parse(s: String) = json.parseToJsonElement(s).jsonObject
    private fun signal() = buildJsonObject { put("id", "sg_abc"); put("kind", "birthday"); put("at", 1_765_700_000_000L) }

    /** A `tools/call` success carrying [fields] as structuredContent. */
    private fun ok(id: Int, build: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit): String = json.encodeToString(
        JsonObject.serializer(),
        buildJsonObject {
            put("jsonrpc", "2.0"); put("id", id)
            put("result", buildJsonObject { put("structuredContent", buildJsonObject { put("v", 1); build() }) })
        },
    )

    private fun err(id: Int, code: Int, message: String? = null, data: JsonObject? = null): String = json.encodeToString(
        JsonObject.serializer(),
        buildJsonObject {
            put("jsonrpc", "2.0"); put("id", id)
            put("error", buildJsonObject { put("code", code); message?.let { put("message", it) }; data?.let { put("data", it) } })
        },
    )

    // ---- request builders ----

    @Test fun prepareBuildsTheToolCallWithEveryArgument() {
        val req = AgentProtocol.prepareRequest(7, "n_x", "birthday", "Asha's birthday", "Wish Asha a happy birthday.", signal(), by = 42L, privacy = AiPrivacy.ALLOW_CLOUD)!!
        val o = parse(req)
        assertEquals(7, o["id"]!!.jsonPrimitive.intOrNull)
        assertEquals("tools/call", o["method"]!!.jsonPrimitive.content)
        val p = o["params"]!!.jsonObject
        assertEquals(AgentProtocol.TOOL_PREPARE, p["name"]!!.jsonPrimitive.content)
        val a = p["arguments"]!!.jsonObject
        assertEquals("n_x", a["id"]!!.jsonPrimitive.content)
        assertEquals("birthday", a["kind"]!!.jsonPrimitive.content)
        assertEquals("Asha's birthday", a["title"]!!.jsonPrimitive.content)
        assertEquals("Wish Asha a happy birthday.", a["instruction"]!!.jsonPrimitive.content)
        assertEquals(42L, a["by"]!!.jsonPrimitive.content.toLong())
        assertEquals("allow_cloud", a["privacy"]!!.jsonPrimitive.content)
        assertEquals("sg_abc", a["signal"]!!.jsonObject["id"]!!.jsonPrimitive.content)
    }

    @Test fun prepareDefaultsToOnDeviceAndOmitsByWhenAbsent() {
        val a = parse(AgentProtocol.prepareRequest(1, "n", "event", "t", "i", signal())!!)["params"]!!.jsonObject["arguments"]!!.jsonObject
        assertEquals("on_device_only", a["privacy"]!!.jsonPrimitive.content)
        assertNull(a["by"])
    }

    @Test fun prepareCapsTheLongFields() {
        val a = parse(AgentProtocol.prepareRequest(1, "x".repeat(500), "k".repeat(80), "t".repeat(500), "i".repeat(9000), signal())!!)["params"]!!.jsonObject["arguments"]!!.jsonObject
        assertEquals(200, a["id"]!!.jsonPrimitive.content.length)
        assertEquals(40, a["kind"]!!.jsonPrimitive.content.length)
        assertEquals(200, a["title"]!!.jsonPrimitive.content.length)
        assertEquals(4_000, a["instruction"]!!.jsonPrimitive.content.length)
    }

    @Test fun prepareRefusesAnOversizeSignal() {
        val big = buildJsonObject { put("id", "sg"); put("blob", "z".repeat(21_000)) }
        assertNull(AgentProtocol.prepareRequest(1, "n", "k", "t", "i", big))
    }

    @Test fun actCarriesOnlyTheGivenOptionalArguments() {
        val a = parse(AgentProtocol.actRequest(3, "n_x", "birthday", "t", "i", draft = "Happy birthday!", confirmed = true)!!)["params"]!!.jsonObject["arguments"]!!.jsonObject
        assertEquals(AgentProtocol.TOOL_ACT, parse(AgentProtocol.actRequest(3, "n_x", "birthday", "t", "i")!!)["params"]!!.jsonObject["name"]!!.jsonPrimitive.content)
        assertEquals("Happy birthday!", a["draft"]!!.jsonPrimitive.content)
        assertTrue(a["confirmed"]!!.jsonPrimitive.content.toBoolean())
        assertNull(a["signal"])
        assertNull(a["preparedId"])
    }

    @Test fun statusAndPreparedBuildTheirCalls() {
        assertEquals(AgentProtocol.TOOL_STATUS, parse(AgentProtocol.statusRequest(2, "t-1"))["params"]!!.jsonObject["name"]!!.jsonPrimitive.content)
        assertEquals("p-9", parse(AgentProtocol.preparedRequest(2, "p-9"))["params"]!!.jsonObject["arguments"]!!.jsonObject["preparedId"]!!.jsonPrimitive.content)
    }

    // ---- parse prepare / prepared ----

    @Test fun parsePrepareReadsThePreparedId() {
        val r = AgentProtocol.parsePrepare(ok(5) { put("preparedId", "p-123") }, 5)
        assertEquals("p-123", (r as AgentOutcome.Ok).value.preparedId)
    }

    @Test fun parsePreparedReadsReadyWithActionAndCleansTheDraft() {
        val r = AgentProtocol.parsePrepared(ok(5) { put("status", "ready"); put("action", "send"); put("summary", "A warm note"); put("draft", "Happy\u202ebirthday") }, 5)
        val p = (r as AgentOutcome.Ok).value
        assertEquals(PrepStatus.READY, p.status)
        assertEquals(PrepAction.SEND, p.action)
        assertEquals("A warm note", p.summary)
        assertEquals("Happybirthday", p.draft) // the RTL override is stripped
    }

    @Test fun parsePreparedTreatsAnUnknownActionAsNull() {
        val p = (AgentProtocol.parsePrepared(ok(5) { put("status", "ready"); put("action", "whatever"); put("draft", "d") }, 5) as AgentOutcome.Ok).value
        assertNull(p.action)
    }

    @Test fun parsePreparedPendingHasNoDraft() {
        val p = (AgentProtocol.parsePrepared(ok(5) { put("status", "pending") }, 5) as AgentOutcome.Ok).value
        assertEquals(PrepStatus.PENDING, p.status)
        assertNull(p.draft)
    }

    @Test fun parsePreparedRejectsAnUnknownStatus() {
        assertTrue(AgentProtocol.parsePrepared(ok(5) { put("status", "weird") }, 5) is AgentOutcome.Err)
    }

    // ---- parse act / status ----

    @Test fun parseActStartedNeedsATaskId() {
        val good = AgentProtocol.parseAct(ok(5) { put("status", "started"); put("taskId", "t-1") }, 5)
        assertEquals("t-1", (good as AgentOutcome.Ok).value.taskId)
        val bad = AgentProtocol.parseAct(ok(5) { put("status", "started") }, 5) // no taskId
        assertTrue(bad is AgentOutcome.Err)
    }

    @Test fun parseActReadsAnEarlyRetryAt() {
        val a = (AgentProtocol.parseAct(ok(5) { put("status", "failed"); put("retryAt", 1_765_706_000_000L); put("message", "opens at 14:30") }, 5) as AgentOutcome.Ok).value
        assertEquals(ActStatus.FAILED, a.status)
        assertEquals(1_765_706_000_000L, a.retryAt)
        assertEquals("opens at 14:30", a.message)
        assertNull(a.taskId)
    }

    @Test fun parseStatusMapsEveryKnownWordAndUnknownForTheRest() {
        assertEquals(TaskStatus.WAITING_FOR_APPROVAL, (AgentProtocol.parseStatus(ok(1) { put("status", "waiting_for_approval") }, 1) as AgentOutcome.Ok).value.status)
        assertEquals(TaskStatus.DONE, (AgentProtocol.parseStatus(ok(1) { put("status", "done") }, 1) as AgentOutcome.Ok).value.status)
        assertEquals(TaskStatus.UNKNOWN, (AgentProtocol.parseStatus(ok(1) { put("status", "something_new") }, 1) as AgentOutcome.Ok).value.status)
    }

    @Test fun contentTextFallbackIsRead() {
        val resp = json.encodeToString(JsonObject.serializer(), buildJsonObject {
            put("jsonrpc", "2.0"); put("id", 8)
            put("result", buildJsonObject {
                put("content", kotlinx.serialization.json.buildJsonArray {
                    add(buildJsonObject { put("type", "text"); put("text", """{"v":1,"preparedId":"p-fb"}""") })
                })
            })
        })
        assertEquals("p-fb", (AgentProtocol.parsePrepare(resp, 8) as AgentOutcome.Ok).value.preparedId)
    }

    @Test fun aWrongIdIsABadResponse() {
        assertTrue(AgentProtocol.parsePrepare(ok(5) { put("preparedId", "p") }, 6) is AgentOutcome.Err)
    }

    // ---- error mapping (section 5.5) ----

    @Test fun errorCodesMapToTheirKinds() {
        fun kind(code: Int, message: String? = null) = (AgentProtocol.parseAct(err(5, code, message), 5) as AgentOutcome.Err).error.kind
        assertEquals(AgentErrorKind.TOOL_NOT_OFFERED, kind(-32601))
        assertEquals(AgentErrorKind.BAD_ARGUMENTS, kind(-32602))
        assertEquals(AgentErrorKind.TOOL_NOT_OFFERED, kind(-32602, "Unknown tool.")) // older Atom
        assertEquals(AgentErrorKind.BUSY, kind(-32006))
        assertEquals(AgentErrorKind.APPROVAL_REQUIRED, kind(-32003))
        assertEquals(AgentErrorKind.NOT_ALLOWED, kind(-32002))
        assertEquals(AgentErrorKind.USER_DISABLED, kind(-32013))
        assertEquals(AgentErrorKind.NO_MODEL, kind(-32010))
        assertEquals(AgentErrorKind.CLOUD_REFUSED, kind(-32011))
        assertEquals(AgentErrorKind.TIMEOUT, kind(-32012))
        assertEquals(AgentErrorKind.FAILED, kind(-32099))
    }

    @Test fun busyCarriesRetryAfterMsAndApprovalCarriesItsAction() {
        val busy = (AgentProtocol.parseAct(err(5, -32006, data = buildJsonObject { put("retryAfterMs", 900_000L) }), 5) as AgentOutcome.Err).error
        assertEquals(900_000L, busy.retryAfterMs)
        val appr = (AgentProtocol.parseAct(err(5, -32003, data = buildJsonObject { put("approveAction", "io.github.namanwtf.atom.ALLOW") }), 5) as AgentOutcome.Err).error
        assertEquals("io.github.namanwtf.atom.ALLOW", appr.approveAction)
    }

    @Test fun approvalActionWithOddCharactersIsDropped() {
        val appr = (AgentProtocol.parseAct(err(5, -32003, data = buildJsonObject { put("approveAction", "no spaces allowed!") }), 5) as AgentOutcome.Err).error
        assertNull(appr.approveAction)
    }

    // ---- sanitisation of every untrusted field (spec section 6.8); the ids and message, not only the draft (M1) ----

    @Test fun summaryAndDraftAreCleanedOfDirectionAndControlCharacters() {
        val p = (AgentProtocol.parsePrepared(ok(5) { put("status", "ready"); put("summary", "warm\u202enote\u0007"); put("draft", "hi\u200f there") }, 5) as AgentOutcome.Ok).value
        assertEquals("warmnote", p.summary)
        assertEquals("hi there", p.draft)
    }

    @Test fun summaryAndDraftAreCutToSize() {
        val p = (AgentProtocol.parsePrepared(ok(5) { put("status", "ready"); put("summary", "a".repeat(400)); put("draft", "b".repeat(5000)) }, 5) as AgentOutcome.Ok).value
        val sum = p.summary!!; val dr = p.draft!!
        assertTrue(sum.length <= 300 && sum.endsWith("…"))
        assertTrue(dr.length <= 4000 && dr.endsWith("…"))
    }

    @Test fun aSummaryThatIsOnlyControlCharactersBecomesNull() {
        val p = (AgentProtocol.parsePrepared(ok(5) { put("status", "failed"); put("summary", "\u202e\u0007") }, 5) as AgentOutcome.Ok).value
        assertNull(p.summary)
    }

    @Test fun theMessageIsCleanedAndCutInActAndStatus() {
        val a = (AgentProtocol.parseAct(ok(5) { put("status", "failed"); put("message", "opens\u202e at 14:30") }, 5) as AgentOutcome.Ok).value
        assertEquals("opens at 14:30", a.message)
        val s = (AgentProtocol.parseStatus(ok(5) { put("status", "running"); put("message", "c".repeat(400)) }, 5) as AgentOutcome.Ok).value
        val m = s.message!!
        assertTrue(m.length <= 300 && m.endsWith("…"))
    }

    @Test fun thePreparedIdAndTaskIdAreCleaned() {
        assertEquals("p-123", (AgentProtocol.parsePrepare(ok(5) { put("preparedId", "p-\u0007123") }, 5) as AgentOutcome.Ok).value.preparedId)
        assertEquals("t-1", (AgentProtocol.parseAct(ok(5) { put("status", "started"); put("taskId", "t-\u200f1") }, 5) as AgentOutcome.Ok).value.taskId)
    }

    @Test fun aPreparedIdThatIsOnlyControlCharactersIsABadResponse() {
        assertTrue(AgentProtocol.parsePrepare(ok(5) { put("preparedId", "\u0007\u202e") }, 5) is AgentOutcome.Err)
    }

    // ---- adversarial parse paths (L3/L4) ----

    @Test fun aFloatRetryAtIsStillRead() {
        val a = (AgentProtocol.parseAct(ok(5) { put("status", "failed"); put("retryAt", 1_765_700_000_000.0) }, 5) as AgentOutcome.Ok).value
        assertEquals(1_765_700_000_000L, a.retryAt)
    }

    @Test fun aNegativeOrStringRetryAtIsDropped() {
        assertNull((AgentProtocol.parseAct(ok(5) { put("status", "failed"); put("retryAt", -5L) }, 5) as AgentOutcome.Ok).value.retryAt)
        assertNull((AgentProtocol.parseAct(ok(5) { put("status", "failed"); put("retryAt", "soon") }, 5) as AgentOutcome.Ok).value.retryAt)
    }

    @Test fun retryAfterMsOnlyAttachesToBusyAndIsNullWhenAbsent() {
        assertNull((AgentProtocol.parseAct(err(5, -32006), 5) as AgentOutcome.Err).error.retryAfterMs) // caller applies DEFAULT_BUSY_RETRY_MS
        assertNull((AgentProtocol.parseAct(err(5, -32003, data = buildJsonObject { put("retryAfterMs", 900_000L) }), 5) as AgentOutcome.Err).error.retryAfterMs)
    }

    @Test fun approveActionOnlyAttachesToApprovalRequired() {
        assertNull((AgentProtocol.parseAct(err(5, -32006, data = buildJsonObject { put("approveAction", "io.x.Y") }), 5) as AgentOutcome.Err).error.approveAction)
    }

    @Test fun anIsErrorResultIsFailed() {
        val resp = json.encodeToString(JsonObject.serializer(), buildJsonObject {
            put("jsonrpc", "2.0"); put("id", 5)
            put("result", buildJsonObject { put("isError", true); put("structuredContent", buildJsonObject { put("status", "started"); put("taskId", "t") }) })
        })
        assertEquals(AgentErrorKind.FAILED, (AgentProtocol.parseAct(resp, 5) as AgentOutcome.Err).error.kind)
    }

    @Test fun malformedJsonIsABadResponse() {
        assertTrue(AgentProtocol.parsePrepare("not json {{{", 5) is AgentOutcome.Err)
    }

    @Test fun aHostileStatusTypeDoesNotCrash() {
        // status as an object, not a string: status reads as unknown, act as a bad response — never a throw
        val s = (AgentProtocol.parseStatus(ok(5) { put("status", buildJsonObject { put("x", 1) }) }, 5) as AgentOutcome.Ok).value
        assertEquals(TaskStatus.UNKNOWN, s.status)
        assertTrue(AgentProtocol.parseAct(ok(5) { put("status", buildJsonObject { put("x", 1) }) }, 5) is AgentOutcome.Err)
    }

    @Test fun actRefusesAnOversizeSignal() {
        val big = buildJsonObject { put("id", "sg"); put("blob", "z".repeat(21_000)) }
        assertNull(AgentProtocol.actRequest(1, "n", "k", "t", "i", signal = big))
    }
}
