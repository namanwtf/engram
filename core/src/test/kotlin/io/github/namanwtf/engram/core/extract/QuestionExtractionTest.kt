package io.github.namanwtf.engram.core.extract

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class QuestionExtractionTest {

    private fun question(text: String, direction: Direction = Direction.OUTGOING, sender: String? = null): Extraction =
        extract(text, direction, sender).questions().let {
            assertEquals(1, it.size, "expected one QUESTION in \"$text\" but got ${it.map { q -> q.value }}")
            it[0]
        }

    private fun assertNoQuestion(text: String, direction: Direction = Direction.OUTGOING) {
        val q = extract(text, direction).questions()
        assertTrue(q.isEmpty(), "unexpected QUESTION in \"$text\": ${q.map { it.value }}")
    }

    @Test fun incomingQuestionIsAskedOfMe() {
        val text = "Can you send the deck by Friday?"
        val q = question(text, Direction.INCOMING, sender = "Asha")
        assertEquals("me", q.attrs[QuestionAttrs.ASKED_OF])
        assertEquals("Asha", q.attrs[QuestionAttrs.ASKER])
        assertEquals(0.85f, q.confidence)
        assertEquals(text, q.span(text))
    }

    @Test fun outgoingQuestionIsAskedOfThem() {
        val q = question("Can you send the deck by Friday?", Direction.OUTGOING)
        assertEquals("them", q.attrs[QuestionAttrs.ASKED_OF])
    }

    @Test fun noAskerWhenSenderUnknown() = assertNull(question("Where are you?", Direction.INCOMING).attrs[QuestionAttrs.ASKER])

    @Test fun selfQuestionsAreWeak() = assertEquals(0.4f, question("Why did I do that?", Direction.SELF).confidence)

    @Test fun whWordsWithQuestionMark() {
        assertEquals(0.8f, question("Where is the meeting?").confidence)
        assertEquals(0.8f, question("Who is coming to the party?").confidence)
    }

    @Test fun openersWithoutQuestionMark() {
        assertEquals(0.7f, question("Can you send the deck").confidence)
        assertEquals(0.65f, question("what time is the meeting").confidence)
        assertEquals(0.7f, question("are you free tomorrow").confidence)
    }

    @Test fun leadingGreetingDoesNotHideTheQuestion() {
        assertEquals(0.85f, question("Hey, can you check this?").confidence)
        assertEquals(0.7f, question("Hi Asha, can you send it").confidence)
    }

    @Test fun onlyTheQuestionSentenceIsExtracted() {
        val text = "Are you free tomorrow? Let me know!"
        val q = question(text)
        assertEquals("Are you free tomorrow?", q.span(text))
    }

    @Test fun twoQuestionsAreTwoFindings() {
        val qs = extract("Where are you? When can you come?").questions()
        assertEquals(listOf("Where are you?", "When can you come?"), qs.map { it.value })
    }

    @Test fun statementsAreNotQuestions() {
        assertNoQuestion("I'll call you tomorrow.")
        assertNoQuestion("When I'm free I'll call you")
        assertNoQuestion("What a day!")
    }

    @Test fun greetingsAreLowConfidence() {
        assertEquals(0.3f, question("how are you?").confidence)
        assertEquals(0.3f, question("kaise ho?").confidence)
        assertEquals(0.3f, question("आप कैसे हैं?").confidence)
        assertEquals(0.3f, question("what's up?").confidence)
    }

    @Test fun rhetoricalQuestionsAreWeak() = assertEquals(0.4f, question("Who cares?").confidence)

    @Test fun noiseIsIgnored() {
        assertNoQuestion("What?!?!")
        assertNoQuestion("???")
        assertNoQuestion("?")
        assertNoQuestion("😀 ?!")
    }

    @Test fun doubleQuestionMarkIsStillAQuestion() = assertEquals(0.85f, question("are you coming??").confidence)

    @Test fun questionMarksInUrlsAreIgnored() {
        assertNoQuestion("check https://example.com/a?b=1&c=2 please")
        assertNoQuestion("https://example.com/watch?v=abc123")
    }

    @Test fun trailingEmojiAfterTheQuestionMark() {
        val text = "Can you call me? 🙏"
        assertEquals("Can you call me?", question(text).span(text))
    }

    @Test fun tagQuestionAfterAPromiseIsNotAQuestion() = assertNoQuestion("I'll call you tomorrow, ok?")

    // ---- Hinglish and Hindi ----

    @Test fun hinglishKyaWithoutQuestionMark() = assertEquals(0.7f, question("kya tum aa rahe ho").confidence)
    @Test fun hinglishWithQuestionMark() = assertEquals(0.85f, question("deck bhej doge?").confidence)
    @Test fun hinglishKab() = assertEquals(0.7f, question("kab aaoge").confidence)
    @Test fun devanagariKya() = assertEquals(0.85f, question("क्या आप कल आ सकते हैं?").confidence)
    @Test fun devanagariKyun() = assertEquals(0.8f, question("ऐसा क्यों?").confidence)
    @Test fun indirectQuestionIsNotAnAsk() = assertNoQuestion("Pata nahi kya hua")
    @Test fun exclamationIsNotAnAsk() = assertNoQuestion("kya baat hai!")
    @Test fun hinglishQuestionInTheMiddleOfAChat() {
        val text = "haan bhai. tum kab aa rahe ho? main ghar pe hu"
        assertEquals("tum kab aa rahe ho?", question(text).span(text))
    }
}
