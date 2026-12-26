package io.github.namanwtf.engram.core.ai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** `ai.read_text` (D360): the request shape, the checked answer, and the `can`/`accepts` discovery fields of `ai.info`. */
class AiReadTextTest {
    private val json = Json
    private val id = 9
    private fun ok(result: String) = """{"jsonrpc":"2.0","id":$id,"result":{"v":1,"isError":false,"structuredContent":$result}}"""
    private fun err(code: Int, name: String) = """{"jsonrpc":"2.0","id":$id,"error":{"code":$code,"message":"x","data":{"v":1,"name":"$name"}}}"""

    // ---- request --------------------------------------------------------------------------------------------------------

    @Test fun theRequestIsOnDeviceOnlyWithTheFileUriAndMime() {
        val uri = "engram://file/01JABC?once=3q2-7wE1Ylm0Kd9xQe4ZJw"
        val req = AiProtocol.readTextRequest(id, uri, "image/png", listOf("en", "hi"), 30_000)!!
        val params = json.parseToJsonElement(req).jsonObject["params"]!!.jsonObject
        assertEquals("ai.read_text", params["name"]!!.jsonPrimitive.content)
        val args = params["arguments"]!!.jsonObject
        assertEquals(uri, args["input"]!!.jsonPrimitive.content)
        assertEquals("image/png", args["mime"]!!.jsonPrimitive.content)
        assertEquals("on_device_only", args["privacy"]!!.jsonPrimitive.content, "a person's own pictures are never sent to the cloud")
        assertEquals(30_000, args["deadline_ms"]!!.jsonPrimitive.content.toInt())
        assertEquals(listOf("en", "hi"), args["languages"]!!.jsonArray.map { it.jsonPrimitive.content })
    }

    @Test fun theDeadlineIsNeverOverTheHoldLimit() {
        val req = AiProtocol.readTextRequest(id, "engram://file/x?once=t", "image/jpeg", emptyList(), 999_999)!!
        val args = json.parseToJsonElement(req).jsonObject["params"]!!.jsonObject["arguments"]!!.jsonObject
        assertEquals(AiProtocol.MAX_HOLD_MS, args["deadline_ms"]!!.jsonPrimitive.content.toLong())
        assertNull(args["languages"], "no languages field when none are given")
    }

    // ---- answer ---------------------------------------------------------------------------------------------------------

    @Test fun aGoodAnswerIsLinesInReadingOrderJoinedAsText() {
        val r = ok("""{"v":1,"lines":[
            {"text":"IndiGo 6E-512","confidence":0.97,"box":[48,212,310,36]},
            {"text":"PNQ → DEL  Fri 9:40","confidence":0.91,"box":[48,252,402,34]}],
            "language":"en","model":"Example Reader","where":"on_device"}""")
        val out = assertIs<AiOutcome.Ok<AiReadText>>(AiProtocol.parseReadText(r, id)).value
        assertEquals(2, out.lines.size)
        assertEquals("IndiGo 6E-512\nPNQ → DEL  Fri 9:40", out.text)
        assertEquals(listOf(48, 212, 310, 36), out.lines[0].box)
        assertEquals(0.97, out.lines[0].confidence)
        assertEquals("en", out.language)
        assertEquals(AiWhere.ON_DEVICE, out.where)
        assertFalse(out.truncated)
    }

    @Test fun aPictureWithNoTextIsEmptyNotAnError() {
        val out = assertIs<AiOutcome.Ok<AiReadText>>(AiProtocol.parseReadText(ok("""{"v":1,"lines":[],"model":"R","where":"on_device"}"""), id)).value
        assertTrue(out.lines.isEmpty())
        assertEquals("", out.text)
    }

    @Test fun aCloudWhereIsRefusedAsPrivacyBroken() {
        val r = ok("""{"v":1,"lines":[{"text":"hi","confidence":0.9}],"model":"R","where":"cloud"}""")
        val e = assertIs<AiOutcome.Err>(AiProtocol.parseReadText(r, id))
        assertEquals(AiErrorKind.PRIVACY_BROKEN, e.error.kind)
    }

    @Test fun controlCharactersAreCleanedAndEmptyLinesDropped() {
        val r = ok("""{"v":1,"lines":[{"text":"a\u202eb","confidence":2.0},{"text":"   ","confidence":0.5}],"model":"R","where":"on_device"}""")
        val out = assertIs<AiOutcome.Ok<AiReadText>>(AiProtocol.parseReadText(r, id)).value
        assertEquals(1, out.lines.size, "a blank line is dropped")
        assertEquals("ab", out.lines[0].text, "the direction override is removed")
        assertEquals(1.0, out.lines[0].confidence, "confidence is clamped to 0..1")
    }

    @Test fun unsupportedMediaIsItsOwnError() {
        val e = assertIs<AiOutcome.Err>(AiProtocol.parseReadText(err(-32014, "unsupported_media"), id))
        assertEquals(AiErrorKind.UNSUPPORTED_MEDIA, e.error.kind)
    }

    // ---- discovery: can / accepts ---------------------------------------------------------------------------------------

    @Test fun infoReadsTopLevelAndPerModelCan() {
        val r = ok("""{"v":1,
            "models":[{"id":"gemma","name":"Gemma","where":"on_device","can":["generate"]},
                      {"id":"reader","name":"Reader","where":"on_device","can":["read_text"]}],
            "default":"gemma","can":["generate","read_text"],"accepts":["text","image"]}""")
        val info = assertIs<AiOutcome.Ok<AiInfo>>(AiProtocol.parseInfo(r, id)).value
        assertEquals(listOf("generate", "read_text"), info.can)
        assertTrue(info.canOnDevice(AiProtocol.CAN_READ_TEXT), "an on-device model can read text")
        assertFalse(info.canOnDevice(AiProtocol.CAN_TRANSCRIBE), "no model transcribes")
        assertEquals(listOf("read_text"), info.models.single { it.id == "reader" }.can)
        assertTrue("image" in info.accepts)
    }

    @Test fun anOlderProviderWithoutCanDoesGenerateOnly() {
        val r = ok("""{"v":1,"models":[{"id":"gemma","name":"Gemma","where":"on_device"}],"default":"gemma","accepts":["text"]}""")
        val info = assertIs<AiOutcome.Ok<AiInfo>>(AiProtocol.parseInfo(r, id)).value
        assertEquals(listOf("generate"), info.can)
        assertEquals(listOf("generate"), info.models.single().can, "a model with no can is taken to generate")
        assertFalse(info.canOnDevice(AiProtocol.CAN_READ_TEXT), "an older provider offers no reading")
    }

    @Test fun readTextIsOnlyOnDeviceWhenAModelCanDoItOnDevice() {
        // read_text is offered, but only a cloud model does it: Engram never sends media to the cloud, so canOnDevice is false
        val r = ok("""{"v":1,"models":[{"id":"c","name":"C","where":"cloud","can":["read_text"]}],"can":["generate","read_text"],"accepts":["text","image"]}""")
        val info = assertIs<AiOutcome.Ok<AiInfo>>(AiProtocol.parseInfo(r, id)).value
        assertFalse(info.canOnDevice(AiProtocol.CAN_READ_TEXT))
    }

    @Test fun truncatedIsReadAndAWrongArityBoxIsDropped() {
        val r = ok("""{"v":1,"lines":[{"text":"a","confidence":0.5,"box":[1,2,3]},{"text":"b","confidence":0.5,"box":[1,2,3,4,5]}],
            "model":"R","where":"on_device","truncated":true}""")
        val out = assertIs<AiOutcome.Ok<AiReadText>>(AiProtocol.parseReadText(r, id)).value
        assertTrue(out.truncated)
        assertNull(out.lines[0].box, "a three-int box is not a box")
        assertNull(out.lines[1].box, "a five-int box is not a box")
    }

    @Test fun tooManyLinesAreCapped() {
        val many = (1..3_000).joinToString(",") { """{"text":"L$it","confidence":0.9}""" }
        val out = assertIs<AiOutcome.Ok<AiReadText>>(AiProtocol.parseReadText(ok("""{"v":1,"lines":[$many],"model":"R","where":"on_device"}"""), id)).value
        assertTrue(out.lines.size <= 2_000, "lines are capped; got ${out.lines.size}")
    }
}
