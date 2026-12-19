package io.github.namanwtf.engram.core.extract

import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Titles and summaries from what the rules found, in English, Hindi and Hinglish (the clock is Saturday 12 December 2026, 10:00 IST). */
class GistRulesTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val now = ZonedDateTime.of(2026, 12, 12, 10, 0, 0, 0, zone).toInstant().toEpochMilli()

    private fun gist(text: String, direction: Direction = Direction.SELF, sender: String? = null, ownTitle: String = ""): Gist {
        val ctx = ExtractionContext(now, zone, direction, sender)
        return GistRules.of(text, RuleExtractor.extract(text, ctx).map(GistFact::of), ctx, ownTitle)
    }

    @Test fun aFlightReadsAsWhereAndWhen() {
        val g = gist("Your flight AI 865 from Mumbai to Delhi departs Mon 14 Dec at 09:40. PNR ABC123")
        assertEquals("Flight to Delhi · Mon 9:40", g.title)
        // VERSION 2: the summary says the booking's facts (D310)
        assertEquals("Flight AI 865, Mumbai to Delhi, Mon 14 Dec 9:40. Booking code ABC123.", g.summary)
    }

    @Test fun aTrainMoreThanAWeekAwayShowsItsDate() {
        assertEquals("Train to Delhi · Sun 20 Dec", gist("Train 12951 Mumbai to Delhi on 20 Dec, PNR 4521367890").title)
    }

    @Test fun anAppointmentIsNamedByWhatItIsFor() {
        assertEquals("Dentist · Thu 4 pm", gist("Dentist appointment Thursday 4pm").title)
        assertEquals("Dentist · Thu 4 pm", gist("Dentist on Thursday at 4 pm").title)
    }

    @Test fun aPromiseOfMineReadsAsWhatISaid() {
        assertEquals("You said you'd send the deck to Riya", gist("I'll send the deck to Riya tomorrow", Direction.OUTGOING).title)
    }

    @Test fun aQuestionToMeSaysWhoAskedAndAboutWhat() {
        assertEquals("Riya asked about Friday", gist("Are we still on for Friday?", Direction.INCOMING, "Riya").title)
    }

    @Test fun hinglishQuestionWithAnUnclearDayQuotesTheQuestion() {
        // "kal" is tomorrow or yesterday: the title says what was asked instead of guessing the day
        assertEquals("Riya asked: kya tum kal aa rahe ho?", gist("kya tum kal aa rahe ho?", Direction.INCOMING, "Riya").title)
    }

    @Test fun hinglishPromise() {
        assertEquals("You said you'd deck bhej dunga", gist("main kal deck bhej dunga", Direction.OUTGOING).title)
    }

    @Test fun hindiPromiseUsesHindiWords() {
        assertEquals("आपने कहा था: रिपोर्ट भेज दूँगा", gist("मैं कल रिपोर्ट भेज दूँगा", Direction.OUTGOING).title)
    }

    @Test fun hindiDateKeepsTheRestOfTheLine() {
        val t = gist("कल शाम 5 बजे डॉक्टर के पास जाना है").title
        assertTrue(t.startsWith("डॉक्टर के पास जाना है · "), t)
        assertTrue(t.endsWith(" 17:00"), t)
    }

    @Test fun hindiFlightLineWithADate() {
        val t = gist("दिल्ली से मुंबई की फ्लाइट 15 दिसंबर सुबह 6:10 बजे").title
        assertTrue(t.startsWith("दिल्ली से मुंबई की फ्लाइट · "), t)
        assertTrue(t.endsWith(" 6:10"), t)
    }

    @Test fun aPlainNoteIsItsFirstMeaningfulLine() {
        val g = gist("Hi Riya,\n- buy milk and eggs\n- also call the plumber")
        assertEquals("Buy milk and eggs", g.title)
        assertEquals("also call the plumber", g.summary)
    }

    @Test fun aLongLineIsCutAtAWord() {
        val t = gist("This is a very long first line of a note that goes on and on about many different things at once").title
        assertTrue(t.length <= GistRules.MAX_TITLE, t)
        assertTrue(t.endsWith("…") && !t.endsWith(" …"), t)
    }

    @Test fun aBareLinkIsNamedByItsSite() {
        assertEquals("example.com", gist("https://www.example.com/some/long/path?x=1").title)
    }

    @Test fun theOwnTitleLineIsNotRepeated() {
        val g = gist("Groceries\nmilk, eggs, bread", ownTitle = "Groceries")
        assertEquals("Milk, eggs, bread", g.title)
    }

    @Test fun nothingToSayGivesNothing() {
        assertEquals(Gist.EMPTY, gist("   "))
        assertEquals("", gist("!!! ...").title)
    }

    @Test fun aGreetingOnlyDropsWhenFollowedByPunctuationOrEnd() {
        assertEquals("Hello world program notes", gist("Hello world program notes").title)
        assertEquals("Can you call me", gist("Hey there, can you call me").title)
    }
}
