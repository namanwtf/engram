package io.github.namanwtf.engram.core.extract

import java.util.Locale
import java.util.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RobustnessTest {

    /** Runs a correctness check with a generous time budget: these tests are about results, and a busy machine must not fail them. */
    private fun <T> unhurried(block: () -> T): T {
        val before = Deadline.budgetMs
        Deadline.budgetMs = 10_000
        try { return block() } finally { Deadline.budgetMs = before }
    }

    private val corpus = listOf(
        "I'll send it Friday",
        "main kal bhej dunga",
        "कल भेज दूँगा और परसों मिलेंगे",
        "Can you send the deck by Friday?",
        "kya tum aa rahe ho? kab aaoge?",
        "Your IndiGo flight 6E-512 DEL to BOM is confirmed. PNR: ABC123. Departure 14 Dec 2026 06:45.",
        "Reminder: your appointment with Dr. Mehta is on 15-Dec at 11:30 AM",
        "Rs 450.00 debited from A/c XX1234 on 11-12-26 to ABC Store. UPI Ref 123456789012",
        "bhai kal tak deck bhej dena, aur parso meeting hai 5 baje",
        "Hi Asha,\n\nCould you share the deck by EOD tomorrow? I'll review it on Monday.\n\nThanks,\nRahul",
        "12/12/2026, 10:30 - Asha: ok will do\n12/12/2026, 10:31 - Rahul: kal milte hain 5 baje 😀",
        "🎉🎉 party tonight at 8pm @ Olive Bistro, Delhi!!! bring ₹500 💰",
        "Hotel Taj booked. Check-in 14 Dec, check-out 16 Dec. Booking ID TAJ99812",
        "Train 12951 Mumbai Rajdhani. PNR 4521896321. 15-Dec-2026",
        "Your Uber ride is arriving at 9:30 am. Pay $20 or Rs 1,500.",
        "tomorrow tomorrow tomorrow Friday Friday 5pm 6pm 7pm",
        "www.example.com/?q=what? and someone@example.com asked: when?",
    )

    @Test fun emptyAndBlankTextGiveNothing() {
        assertEquals(emptyList(), extract(""))
        assertEquals(emptyList(), extract("   \n\t  "))
    }

    @Test fun emojiOnlyTextGivesNothing() {
        assertEquals(emptyList(), extract("😀😀😀🎉🎉"))
        assertEquals(emptyList(), extract("👨‍👩‍👧‍👦 🏳️‍🌈"))
    }

    @Test fun identityIsRulesVersionTwo() {
        assertEquals("rules", RuleExtractor.id)
        assertEquals(2, RuleExtractor.version) // 2: the ask rules (D182)
        assertTrue(extract("tomorrow").all { it.extractor == "rules" })
    }

    @Test fun resultsAreSortedAndOffsetsAreValid() {
        for (text in corpus) {
            val r = extract(text)
            assertEquals(r.sortedBy { it.start }, r, "not sorted for: $text")
            for (e in r) {
                assertTrue(e.start in 0 until e.end && e.end <= text.length, "bad range ${e.start}..${e.end} for ${e.kind} in: $text")
                assertTrue(e.confidence in 0f..1f, "bad confidence for ${e.kind} in: $text")
                assertTrue(e.value.isNotBlank(), "blank value for ${e.kind} in: $text")
            }
        }
    }

    @Test fun noOverlapsWithinAKind() {
        for (text in corpus) {
            for ((kind, list) in extract(text).groupBy { it.kind }) {
                val sorted = list.sortedBy { it.start }
                for (i in 1 until sorted.size) {
                    assertTrue(sorted[i - 1].end <= sorted[i].start, "overlapping $kind findings in: $text -> ${sorted.map { it.value }}")
                }
            }
        }
    }

    @Test fun dateSpansReproduceTheMatchedText() {
        for (text in corpus) for (d in extract(text).dates()) assertEquals(text.substring(d.start, d.end), d.value)
    }

    @Test fun deterministic() = unhurried {
        for (text in corpus) assertEquals(extract(text), extract(text))
    }

    @Test fun sameResultsUnderATurkishDefaultLocale() = unhurried {
        val saved = Locale.getDefault()
        try {
            val expected = corpus.map { extract(it) }
            Locale.setDefault(Locale.forLanguageTag("tr-TR"))
            assertEquals(expected, corpus.map { extract(it) })
            assertEquals("send it", extract("I'LL SEND IT FRIDAY").promises().single().attrs[PromiseAttrs.WHAT]?.lowercase(Locale.ROOT))
        } finally {
            Locale.setDefault(saved)
        }
    }

    @Test fun directionDoesNotChangeDates() = unhurried {
        val text = "call me tomorrow at 5pm or on 12 Dec"
        val a = extract(text, Direction.INCOMING).dates()
        assertEquals(a, extract(text, Direction.OUTGOING).dates())
        assertEquals(a, extract(text, Direction.SELF).dates())
    }

    @Test fun onlyTheFirstTwentyThousandCharactersAreAnalysed() = unhurried {
        val filler = "lorem ipsum dolor sit amet ".repeat(1_000) // 27k characters
        val text = "meet tomorrow at 5pm. $filler call me on 12 Dec"
        val r = extract(text)
        assertEquals(1, r.dates().size)
        assertTrue(r.all { it.end <= RuleExtractor.MAX_CHARS })
        assertEquals(20_000, RuleExtractor.MAX_CHARS)
    }

    @Test fun aDateJustInsideTheCapIsFound() = unhurried {
        val text = "x".repeat(19_000) + " tomorrow"
        assertEquals(1, extract(text).dates().size)
        val beyond = "x".repeat(20_005) + " tomorrow"
        assertEquals(0, extract(beyond).dates().size)
    }

    @Test(timeout = 60_000)
    fun pathologicalInputsFinishQuickly() {
        val inputs = listOf(
            "a".repeat(30_000),
            ", ".repeat(15_000),
            "Rs ".repeat(8_000),
            "1".repeat(30_000),
            "?".repeat(30_000),
            "Asha ".repeat(5_000),
            "12 ".repeat(8_000),
            "I'll ".repeat(5_000),
            "kal ".repeat(5_000),
            "\n".repeat(30_000),
            "(".repeat(30_000),
            "http://".repeat(4_000),
            "@".repeat(30_000),
            "क".repeat(30_000),
            "tomorrow at 5pm, ".repeat(1_500),
            "PNR ABC123 flight 6E-512 DEL-BOM ".repeat(600),
            "hey, ".repeat(5_000) + "x",
            "I'll send it ".repeat(2_000),
            "Mr. ".repeat(6_000),
            "check-in ".repeat(3_000),
            "6E-512 ".repeat(3_000),
            "Hotel Taj ".repeat(3_000) + "booked",
            "Delhi to ".repeat(3_000),
            "kya kab ".repeat(4_000),
            "12 Dec 5pm ".repeat(2_000),
        )
        for (t in inputs) extract(t)
    }

    @Test fun randomGarbageNeverThrows() {
        val rnd = Random(42)
        val alphabet = "abcXYZ019 \n\t,.;:!?@#\$%&*()-_/\\'\"₹€£क्षांँ़।😀\uD83D‍\uDE00pmamAMPMkal5:30 baje ?! Friday EOD Rs. PNR will I'll"
        repeat(400) {
            val len = rnd.nextInt(120)
            val sb = StringBuilder()
            repeat(len) { sb.append(alphabet[rnd.nextInt(alphabet.length)]) }
            val text = sb.toString()
            for (dir in Direction.values()) RuleExtractor.extract(text, ctx(dir))
        }
    }

    @Test fun loneSurrogatesAreHandled() {
        val text = "\uD83D call me tomorrow \uDE00 at 5pm \uD83D"
        val r = extract(text)
        assertTrue(r.dates().isNotEmpty())
        assertTrue(r.all { it.start >= 0 && it.end <= text.length })
    }

    @Test fun mixedScriptsKeepOffsetsInTheOriginalText() {
        val text = "मैं कल 5pm पर call karunga 😀 और Friday को मिलूँगा"
        val r = extract(text)
        val dates = r.dates()
        assertTrue(dates.size >= 2, "dates: ${dates.map { it.value }}")
        for (d in dates) assertEquals(text.substring(d.start, d.end), d.value)
        assertTrue(dates.any { it.value.contains("5pm") && it.epochMs == epoch(2026, 12, 12, 17) })
        assertTrue(dates.any { it.value == "Friday" })
    }

    @Test fun zeroWidthJoinersAndCombiningMarksDoNotCrashOffsets() {
        val text = "क‍ल tomorroẃ 5pm​"
        for (e in extract(text)) assertTrue(e.end <= text.length)
    }

    @Test fun windowsLineEndingsAndTabs() {
        val text = "Hi Asha,\r\n\r\nCan you call me tomorrow?\r\n\tThanks"
        val r = extract(text)
        assertEquals(1, r.questions().size)
        assertEquals("Can you call me tomorrow?", r.questions()[0].value)
    }

    @Test fun blankSenderIsIgnored() {
        val q = extract("Can you call?", Direction.INCOMING, sender = "  ").questions().single()
        assertTrue(QuestionAttrs.ASKER !in q.attrs)
    }

    @Test fun veryLongSingleSentenceStillWorks() = unhurried {
        val text = ("word ".repeat(3_000)) + "I'll send it Friday"
        assertEquals(1, extract(text).promises().size)
    }
}
