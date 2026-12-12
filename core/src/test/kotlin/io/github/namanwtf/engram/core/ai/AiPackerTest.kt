package io.github.namanwtf.engram.core.ai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AiPackerTest {
    private fun d(id: String, text: String) = AiDataItem(id, "note", text, 1_765_500_000_000L)

    private fun roundTrips(s: String) = assertEquals(s, String(s.toByteArray(Charsets.UTF_8), Charsets.UTF_8), "not valid UTF-16/UTF-8: $s")

    @Test fun shortItemsGoWholeInTheGivenOrder() {
        val p = AiPacker.pack(listOf(d("a", "Flight to Pune on Friday"), d("b", "Dentist Thursday 4 pm")))
        assertEquals(listOf("a", "b"), p.ids)
        assertEquals("Flight to Pune on Friday", p.items[0].text)
        assertFalse(p.items.any { it.truncated })
        assertEquals(p.bytes, AiPacker.encodedSize(p.items))
    }

    @Test fun atMostEightItemsAndBlankOnesAreLeftOut() {
        val p = AiPacker.pack((1..12).map { d("i$it", if (it == 2) "   " else "note $it") })
        assertEquals(8, p.items.size)
        assertFalse("i2" in p.ids)
        assertEquals((listOf(1) + (3..9)).map { "i$it" }, p.ids)
    }

    @Test fun theBudgetIsMeasuredOnTheSerialisedJsonWithEscapes() {
        // quotes, backslashes, new lines and control characters each cost more than one byte once escaped
        val nasty = "\"quoted\"\\path\n\u0001".repeat(4_000)
        val p = AiPacker.pack(listOf(d("a", nasty), d("b", nasty), d("c", "short")), budget = 9_000)
        assertTrue(p.bytes <= 9_000, "packed ${p.bytes} bytes")
        assertEquals(p.bytes, Json.encodeToString(JsonArray.serializer(), AiPacker.toJson(p.items)).toByteArray(Charsets.UTF_8).size)
        assertEquals(listOf("a", "b", "c"), p.ids)
        assertEquals("short", p.items[2].text) // the short one stays whole; the long ones share what is left
        assertTrue(p.items[0].truncated && p.items[0].text.endsWith("…"))
    }

    @Test fun waterFillingKeepsShortItemsWhole() {
        assertEquals(100, AiPacker.waterLevel(listOf(10, 100, 50), 1_000))
        assertEquals(45, AiPacker.waterLevel(listOf(10, 100, 100), 100))
        assertEquals(33, AiPacker.waterLevel(listOf(100, 100, 100), 100))
    }

    @Test fun oneLongItemIsCappedSoItDoesNotCrowdTheOthersOut() {
        val p = AiPacker.pack(listOf(d("long", "word ".repeat(10_000)), d("b", "second")))
        assertTrue(AiPacker.escapedSize(p.items[0].text) <= AiPacker.PER_ITEM_MAX_BYTES)
        assertEquals("second", p.items[1].text)
    }

    @Test fun cutsNeverSplitUtf8OrAGraphemeInHindiOrEmoji() {
        val samples = listOf(
            "क्षमा कीजिए, कल मीटिंग शाम पाँच बजे है। ".repeat(300), // Devanagari with conjuncts and vowel signs
            "Kal meeting 5 baje hai, please confirm karna 👨‍👩‍👧‍👦🇮🇳👍🏽 ".repeat(300), // Hinglish with ZWJ, flag and skin tone
            "😀".repeat(5_000), // surrogate pairs only
        )
        for (s in samples) {
            for (budget in listOf(900, 1_001, 2_503, 4_000)) {
                val p = AiPacker.pack(listOf(d("a", s)), budget = budget)
                val t = p.items.single().text
                assertTrue(p.bytes <= budget)
                roundTrips(t)
                val body = t.removeSuffix("…")
                assertTrue(s.startsWith(body), "the cut text is a start of the original")
                val next = s.codePointAt(body.length)
                // what follows the cut starts a new character: not a mark, a joiner, a variation selector or a skin tone
                val type = Character.getType(next)
                assertFalse(type == Character.NON_SPACING_MARK.toInt() || type == Character.COMBINING_SPACING_MARK.toInt(), "cut before a mark in $budget")
                assertFalse(next == 0x200D || next in 0xFE00..0xFE0F || next in 0x1F3FB..0x1F3FF, "cut inside an emoji sequence")
                assertFalse(body.isNotEmpty() && (body.codePointBefore(body.length) == 0x094D || body.last() == '\u200D'), "cut after a virama or joiner")
            }
        }
    }

    @Test fun safeCutBacksOffToTheStartOfTheCharacter() {
        assertEquals(0, AiPacker.safeCut("क्ष", 2)) // after the virama: the conjunct would break
        assertEquals(0, AiPacker.safeCut("क्ष", 1)) // before the virama
        assertEquals(0, AiPacker.safeCut("कि", 1)) // before the vowel sign
        assertEquals(2, AiPacker.safeCut("ab😀", 3)) // between the halves of a surrogate pair
        val family = "👨‍👩‍👧"
        assertEquals(0, AiPacker.safeCut(family, 3)) // after a joiner
        assertEquals(0, AiPacker.safeCut(family, 2)) // before a joiner
        val flags = "🇮🇳🇮🇳"
        assertEquals(4, AiPacker.safeCut(flags, 6)) // between two flags is fine
        assertEquals(4, AiPacker.safeCut(flags, 4))
        assertEquals(0, AiPacker.safeCut(flags, 2)) // inside the first flag
        assertEquals(3, AiPacker.safeCut("abc", 3))
    }

    @Test fun aCutPrefersASpaceNearby() {
        val t = AiPacker.cutToBytes("the quick brown fox jumps", 12)
        assertEquals("the quick", t)
    }

    @Test fun nothingFitsGivesNothing() {
        val p = AiPacker.pack(listOf(d("a", "x".repeat(1_000))), budget = 50)
        assertTrue(p.items.isEmpty())
    }

    @Test fun theDataJsonCarriesTheFieldsOfTheContract() {
        val o = AiPacker.toJson(listOf(AiDataItem("a", "message", "hi", 5L, truncated = true)))[0].jsonObject
        assertEquals("a", o["id"]!!.jsonPrimitive.content)
        assertEquals("message", o["kind"]!!.jsonPrimitive.content)
        assertEquals("hi", o["text"]!!.jsonPrimitive.content)
        assertEquals(5L, o["time"]!!.jsonPrimitive.content.toLong())
        assertEquals("true", o["truncated"]!!.jsonPrimitive.content)
    }
}
