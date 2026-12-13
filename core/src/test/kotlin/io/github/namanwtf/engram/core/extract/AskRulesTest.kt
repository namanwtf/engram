package io.github.namanwtf.engram.core.extract

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** "I asked them" in the owner's own notes (D182): English, Hinglish and Hindi; never in what someone else sent. */
class AskRulesTest {
    private fun owner(text: String) = RuleExtractor.extract(text, ctx(Direction.SELF).copy(ownerWrote = true)).questions()
        .filter { it.attrs[QuestionAttrs.ASKED_OF] == "them" }

    private fun assertAsk(text: String, to: String, confident: Boolean = true) {
        val q = owner(text)
        assertEquals(1, q.size, "one ask in \"$text\": $q")
        assertEquals(to, q.single().attrs[QuestionAttrs.TO], text)
        if (confident) assertTrue(q.single().confidence >= 0.6f, "$text: ${q.single().confidence}")
        else assertTrue(q.single().confidence in 0.5f..0.59f, "$text: ${q.single().confidence}")
    }

    @Test fun englishAsks() {
        assertAsk("Asked Asha to send the deck by Friday.", "Asha")
        assertAsk("I asked Ravi Kumar about the invoice", "Ravi Kumar")
        assertAsk("Requested Meera for the signed copy.", "Meera")
        assertAsk("Reminded Dev about the rent, he said he will check", "Dev")
        assertAsk("Asha, can you send the deck by Friday?", "Asha")
    }

    @Test fun hinglishAndHindiAsks() {
        assertAsk("Maine Asha se pucha deck ke baare mein", "Asha")
        assertAsk("Ravi ko request kiya bill ke liye", "Ravi")
        assertAsk("asha se pucha kal ka plan", "asha", confident = false)
        assertAsk("आशा से पूछा कि डेक कब भेजेगी", "आशा", confident = false)
    }

    @Test fun noNameNoAsk() {
        for (t in listOf("Asked him to send the deck.", "unse pucha kal ka plan", "उनसे पूछा कि कब आएंगे", "I asked whether the deck is ready",
            "What should I cook tonight?", "Tomorrow, can we start early?", "Asked everyone to join at 5")) {
            assertTrue(owner(t).isEmpty(), "no ask in \"$t\": ${owner(t)}")
        }
    }

    @Test fun onlyInWhatTheOwnerWrote() {
        val text = "Asked Asha to send the deck by Friday."
        assertTrue(RuleExtractor.extract(text, ctx(Direction.SELF)).questions().none { it.attrs[QuestionAttrs.ASKED_OF] == "them" })
        assertTrue(RuleExtractor.extract(text, ctx(Direction.INCOMING).copy(ownerWrote = false)).questions().none { it.attrs[QuestionAttrs.TO] != null })
    }
}
