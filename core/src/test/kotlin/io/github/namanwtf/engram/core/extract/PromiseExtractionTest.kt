package io.github.namanwtf.engram.core.extract

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PromiseExtractionTest {

    private fun promise(text: String, direction: Direction = Direction.OUTGOING): Extraction =
        extract(text, direction).promises().let {
            assertEquals(1, it.size, "expected one PROMISE in \"$text\" but got ${it.map { p -> p.value }}")
            it[0]
        }

    private fun assertNoPromise(text: String, direction: Direction = Direction.OUTGOING) {
        val p = extract(text, direction).promises()
        assertTrue(p.isEmpty(), "unexpected PROMISE in \"$text\": ${p.map { it.value }}")
    }

    // ---- English ----

    @Test fun illSendItFriday() {
        val text = "I'll send it Friday"
        val p = promise(text)
        assertEquals("me", p.attrs[PromiseAttrs.WHO])
        assertEquals("send it", p.attrs[PromiseAttrs.WHAT])
        assertEquals(epoch(2026, 12, 18).toString(), p.attrs[PromiseAttrs.DUE])
        assertEquals(Precision.DAY, p.attrs[DateAttrs.DUE_PRECISION])
        assertEquals(text, p.span(text))
        assertTrue(p.confidence >= 0.85f)
    }

    @Test fun incomingPromiseIsOwedToMe() {
        val p = promise("I'll send it Friday", Direction.INCOMING)
        assertEquals("them", p.attrs[PromiseAttrs.WHO])
    }

    @Test fun selfNoteIsMine() {
        assertEquals("me", promise("I will renew the passport next week", Direction.SELF).attrs[PromiseAttrs.WHO])
    }

    @Test fun iWillCallYouTomorrow() {
        val p = promise("I will call you tomorrow")
        assertEquals("call you", p.attrs[PromiseAttrs.WHAT])
        assertEquals(epoch(2026, 12, 12).toString(), p.attrs[PromiseAttrs.DUE])
    }

    @Test fun letMeGetBackToYouByEod() {
        val p = promise("let me get back to you by EOD")
        assertEquals("get back to you", p.attrs[PromiseAttrs.WHAT])
        assertEquals(epoch(2026, 12, 11, 18).toString(), p.attrs[PromiseAttrs.DUE])
        assertEquals(Precision.DAYPART, p.attrs[DateAttrs.DUE_PRECISION])
    }

    @Test fun subjectlessWillSharesTheDeckOnMonday() {
        val p = promise("will share the deck on Monday")
        assertEquals("share the deck", p.attrs[PromiseAttrs.WHAT])
        assertEquals(epoch(2026, 12, 14).toString(), p.attrs[PromiseAttrs.DUE])
    }

    @Test fun dueIncludesTheTimeWhenGiven() {
        val p = promise("I'll call you tomorrow at 5pm")
        assertEquals(epoch(2026, 12, 12, 17).toString(), p.attrs[PromiseAttrs.DUE])
        assertEquals(Precision.TIME, p.attrs[DateAttrs.DUE_PRECISION])
    }

    @Test fun noDueWhenNoDateInTheSentence() {
        val p = promise("I'll take care of it")
        assertNull(p.attrs[PromiseAttrs.DUE])
        assertEquals("take care of it", p.attrs[PromiseAttrs.WHAT])
    }

    @Test fun dateBeforeTheCueStillCounts() {
        val p = promise("On Monday, I'll send the report")
        assertEquals(epoch(2026, 12, 14).toString(), p.attrs[PromiseAttrs.DUE])
        assertEquals("send the report", p.attrs[PromiseAttrs.WHAT])
    }

    @Test fun twoPromisesInOneSentenceGetTheirOwnDates() {
        val ps = extract("I'll send the invoice on 12 Dec and call you Monday").promises()
        assertEquals(2, ps.size)
        assertEquals("send the invoice", ps[0].attrs[PromiseAttrs.WHAT])
        assertEquals(epoch(2026, 12, 12).toString(), ps[0].attrs[PromiseAttrs.DUE])
        assertEquals("call you", ps[1].attrs[PromiseAttrs.WHAT])
        assertEquals(epoch(2026, 12, 14).toString(), ps[1].attrs[PromiseAttrs.DUE])
    }

    @Test fun beThereIsACommitment() {
        val p = promise("I'll be there at 5pm")
        assertEquals("be there", p.attrs[PromiseAttrs.WHAT])
    }

    @Test fun emojiAroundThePromiseDoNotMoveOffsets() {
        val text = "👍 I'll call you tomorrow 😀"
        val p = promise(text)
        assertEquals("I'll call you tomorrow", p.span(text))
    }

    @Test fun curlyApostropheWorks() = assertEquals("send it", promise("I’ll send it tonight").attrs[PromiseAttrs.WHAT])

    // ---- hedges and things that are not firm promises ----

    @Test fun illTryIsHalfAPromise() {
        val p = promise("I'll try to send it Friday")
        assertEquals(0.5f, p.confidence)
        assertEquals("send it", p.attrs[PromiseAttrs.WHAT])
    }

    @Test fun conditionalPromiseIsWeak() {
        val p = promise("if I can, I'll send it")
        assertEquals(0.4f, p.confidence)
    }

    @Test fun maybeIsWeak() = assertEquals(0.45f, promise("maybe I'll send it tomorrow").confidence)

    @Test fun illBeDamnedIsNotAPromise() = assertNoPromise("I'll be damned")

    @Test fun willSmithIsNotAPromise() {
        assertNoPromise("Will Smith called me")
        assertNoPromise("I watched a Will Smith movie")
    }

    @Test fun questionsAreNotPromises() {
        assertNoPromise("Will you send it?")
        assertNoPromise("Can I call you tomorrow?")
    }

    @Test fun thirdPartyFutureIsNotMyPromise() = assertNoPromise("she will send it tomorrow")

    @Test fun letMeKnowIsARequest() = assertNoPromise("let me know when you land")

    @Test fun bareWillDoIsAnAcknowledgementNotAPromise() = assertNoPromise("ok will do")

    @Test fun refusalIsNotAPromise() {
        assertNoPromise("I will not send it")
        assertNoPromise("nahi bhejunga")
        assertNoPromise("नहीं भेजूँगा")
    }

    // ---- Hinglish and Hindi ----

    @Test fun mainKalBhejDunga() {
        val p = promise("main kal bhej dunga")
        assertEquals("me", p.attrs[PromiseAttrs.WHO])
        assertEquals("bhej dunga", p.attrs[PromiseAttrs.WHAT])
        assertEquals(epoch(2026, 12, 12).toString(), p.attrs[PromiseAttrs.DUE])
    }

    @Test fun devanagariBhejDunga() {
        val p = promise("कल भेज दूँगा")
        assertEquals("भेज दूँगा", p.attrs[PromiseAttrs.WHAT])
        assertEquals(epoch(2026, 12, 12).toString(), p.attrs[PromiseAttrs.DUE])
    }

    @Test fun feminineForm() = assertEquals("kar dungi", promise("parso kar dungi").attrs[PromiseAttrs.WHAT])

    @Test fun bareKarDunga() {
        val p = promise("kar dunga")
        assertEquals("kar dunga", p.attrs[PromiseAttrs.WHAT])
        assertNull(p.attrs[PromiseAttrs.DUE])
    }

    @Test fun yaadSeIsStrippedFromWhat() {
        val p = promise("yaad se bhej dunga kal subah")
        assertEquals("bhej dunga", p.attrs[PromiseAttrs.WHAT])
        assertEquals(epoch(2026, 12, 12, 9).toString(), p.attrs[PromiseAttrs.DUE])
    }

    @Test fun mainCallKartaHu() {
        val p = promise("main call karta hu")
        assertEquals(0.7f, p.confidence)
        assertEquals("call karta hu", p.attrs[PromiseAttrs.WHAT])
    }

    @Test fun devanagariPresentTense() {
        val p = promise("मैं कल कॉल करता हूँ")
        assertEquals(epoch(2026, 12, 12).toString(), p.attrs[PromiseAttrs.DUE])
    }

    @Test fun habitualPresentWithoutCommitmentWordsIsNotAPromise() = assertNoPromise("main roz gym karta hu")

    @Test fun hinglishConditionalIsWeak() = assertEquals(0.4f, promise("agar time mila toh kal call karunga").confidence)

    @Test fun koshishKarungaIsHalfAPromise() = assertEquals(0.5f, promise("koshish karunga kal bhej du").confidence)

    @Test fun requestsToSomeoneElseAreNotPromises() {
        assertNoPromise("bhai kal tak deck bhej dena")
        assertNoPromise("deck bhej doge?")
    }

    @Test fun hinglishSecondClauseIsSeparate() {
        val ps = extract("haan bhai main aa jaunga, aur tum bhi 9 baje tak pahunch jaana").promises()
        assertEquals(1, ps.size)
        assertEquals("aa jaunga", ps[0].attrs[PromiseAttrs.WHAT])
    }
}
