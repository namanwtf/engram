package io.github.namanwtf.engram.core.extract

import io.github.namanwtf.engram.core.Timing
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Regex hygiene. Every shape here once took seconds (cubic or quadratic backtracking on a run of spaces, dashes or
 * repeated words) or could. Each must finish well inside a second *without* the deadline guard stepping in: a guard
 * that trips means a regex is still too slow, it only hides it.
 */
class PerformanceTest {
    private val ws = listOf(" ", "\t", "\n", "\r\n", " \n", "\u00A0", "\u202F")

    /** Trigger words by class: day parts, references, trains, flights, airlines, and the other anchors of the rules. */
    private val dayParts = listOf("morning", "afternoon", "evening", "night", "subah", "shaam", "raat", "dopahar", "सुबह", "शाम")
    private val references = listOf("PNR", "pnr", "ref", "reference", "ref no", "ticket", "ticket no", "confirmation", "confirmation code", "booking id", "booking ref", "booking", "record locator")
    private val transport = listOf("train", "trn", "train no", "flight", "flight no", "indigo", "air india", "air asia", "vistara", "bus", "your uber", "cab")
    private val others = listOf(
        "baje", "I'll", "main", "मैं", "Rs", "kal", "at", "in", "with", "Hotel", "Dr.", "Mr.", "Delhi to", "from", "will", "let me",
        "check-in", "5", "5pm", "Dec", "12", "tomorrow", "Friday", "Asha", "said", "appointment", "meeting", "Airport", "Bank", "Ltd",
        "kya", "?", "Hi", "dear", "sawa", "saade", "UTC", "10:30", "Dep:", "On Monday",
    )
    private val allWords = dayParts + references + transport + others

    /**
     * One case: the thread's CPU time of the extraction ([Timing]), so other builds on the machine do not count. A case over the limit
     * (or that trips the guard) is run again, up to three times, and fails only when no run was within it: a regex that backtracks is
     * slow every time, a pause of the machine is not.
     */
    private fun timed(name: String, text: String, slow: MutableList<String>) {
        val t = text.take(RuleExtractor.MAX_CHARS)
        val runs = ArrayList<String>()
        repeat(3) {
            val trips = Deadline.tripped.get()
            val (_, ms) = Timing.ms { extract(t, Direction.INCOMING) }
            val tripped = Deadline.tripped.get() != trips
            if (ms <= LIMIT_MS && !tripped) return
            runs += "${ms.toLong()} ms ${Timing.kind}${if (tripped) " (deadline tripped)" else ""}"
        }
        slow += "${runs.joinToString(", ")}: $name"
    }

    private fun label(s: String) = s.replace("\n", "\\n").replace("\t", "\\t").replace("\r", "\\r").replace("\u00A0", "NBSP").replace("\u202F", "NNBSP")

    /** A wide budget, so that a slow regex shows up as a slow test instead of being cut short by the deadline. */
    @BeforeTest fun wideBudget() {
        Deadline.budgetMs = 10_000
    }

    @AfterTest fun restoreBudget() {
        Deadline.budgetMs = 300
    }

    @Test fun whitespaceRunsAfterEveryTriggerWordAreFast() {
        val slow = ArrayList<String>()
        for (w in allWords) {
            for (s in ws) {
                // 2,500 characters: cubic backtracking needs 10^10 steps there, so a slow pattern cannot hide
                val n = 2_500 / s.length
                timed("\"$w\" + ${label(s)} x $n + x", w + s.repeat(n) + "x", slow)
                timed("\"$w\" + ${label(s)} x $n + 5 baje", w + s.repeat(n) + "5 baje", slow)
                if (w in references || w in transport) {
                    timed("\"$w\" + ${label(s)} x $n + ABC123", w + s.repeat(n) + "ABC123", slow)
                    timed("\"$w\" + ${label(s)} x $n + 6E-512", w + s.repeat(n) + "6E-512", slow)
                }
            }
        }
        assertEquals(emptyList(), slow)
    }

    @Test fun veryLongWhitespaceRunsAfterTriggerWordsAreFast() {
        val slow = ArrayList<String>()
        for (w in dayParts.take(4) + references.take(6) + transport.take(6) + listOf("baje", "I'll", "main", "Rs", "kal", "at")) {
            for (s in listOf(" ", "\t", "\n")) {
                timed("\"$w\" + ${label(s)} x 18000 + x", w + s.repeat(18_000) + "x", slow)
                timed("\"$w\" + ${label(s)} x 18000 + 5 baje", w + s.repeat(18_000) + "5 baje", slow)
            }
        }
        assertEquals(emptyList(), slow)
    }

    @Test fun theRegressionsTheReviewerMeasured() {
        val slow = ArrayList<String>()
        timed("morning + 800 spaces (was > 20 s)", "morning" + " ".repeat(800) + "x", slow)
        timed("morning + 4000 spaces + 5 baje", "morning" + " ".repeat(4000) + "5 baje", slow)
        timed("PNR + 1600 spaces (was 7.9 s)", "PNR" + " ".repeat(1600) + "x", slow)
        timed("PNR + 18000 spaces", "PNR" + " ".repeat(18_000) + "ABC123", slow)
        timed("I'll send it + 1600 dashes + x (was 4.4 s)", "I'll send it" + "-".repeat(1600) + "x", slow)
        timed("main x4000 (was > 3 s)", "main ".repeat(4000), slow)
        timed("मैं x5000 (was > 3 s)", "मैं ".repeat(5000), slow)
        timed("Mary-Jane x2000", "Mary-Jane ".repeat(2000), slow)
        timed("A'a x6000", "A'a".repeat(6000), slow)
        assertEquals(emptyList(), slow)
    }

    @Test fun repeatedWordsAndPunctuationRunsAreFast() {
        val slow = ArrayList<String>()
        for (w in allWords) {
            timed("\"$w \" repeated", "$w ".repeat(6_000 / (w.length + 1)), slow)
            timed("\"$w, \" repeated", "$w, ".repeat(6_000 / (w.length + 2)), slow)
            timed("\"$w\" + 40 spaces repeated", (w + " ".repeat(40)).repeat(6_000 / (w.length + 40)), slow)
            timed("\"$w   \" repeated + x", (w + "   ").repeat(6_000 / (w.length + 3)) + "x", slow)
            if (w.length <= 5) timed("\"$w \" repeated to the cap", "$w ".repeat(20_000 / (w.length + 1)), slow)
        }
        for (p in listOf("-", ",", ".", ";", ":", "!", " -", ", ", "- ", "?", "'", "\u2013", "/", "(", ")", "#", "@", "_", "*")) {
            val run = p.repeat(6_000 / p.length)
            timed("I'll send it + \"$p\" run + x", "I'll send it$run" + "x", slow)
            timed("I'll send it by + \"$p\" run + x", "I'll send it by$run" + "x", slow)
            timed("kal + \"$p\" run + x", "kal$run" + "x", slow)
            timed("\"$p\" run alone", p.repeat(6_000 / p.length), slow)
        }
        for (p in listOf("-", "\u2013", ",", ".", " ")) {
            timed("I'll send it + \"$p\" run to the cap + x", "I'll send it" + p.repeat(19_000) + "x", slow)
            timed("\"$p\" run to the cap", p.repeat(20_000), slow)
        }
        assertEquals(emptyList(), slow)
    }

    @Test fun nameShapesAreFast() {
        val slow = ArrayList<String>()
        val shapes = mapOf(
            "Mary-Jane x2000" to "Mary-Jane ".repeat(2000),
            "Mary-Jane glued" to "Mary-Jane".repeat(2000),
            "A'a x6000" to "A'a".repeat(6000),
            "A'a spaced" to "A'a ".repeat(5000),
            "A x20000" to "A".repeat(20_000),
            "Aa x10000" to "Aa".repeat(10_000),
            "Aa spaced" to "Aa ".repeat(6000),
            "Aa-" to "Aa-".repeat(6000),
            "Hi Asha" to "Hi Asha ".repeat(2500),
            "Asha said" to "Asha said ".repeat(2000),
            "chat lines" to "Asha: hello\n".repeat(1800),
            "capitalised words in one sentence" to "so I met Asha and Rahul and Priya and Neha and Amit ".repeat(380),
            "Delhi" to "Delhi ".repeat(3300),
            "in Delhi" to "in Delhi ".repeat(2200),
            "Pvt Ltd" to "Acme Pvt Ltd ".repeat(1500),
            "Airport" to "Delhi Airport ".repeat(1400),
            "Hotel Taj" to "Hotel Taj Palace ".repeat(1100),
        )
        for ((n, t) in shapes) timed(n, t, slow)
        assertEquals(emptyList(), slow)
    }

    @Test fun denseAndPathologicalShapesAreFast() {
        val slow = ArrayList<String>()
        val shapes = mapOf(
            "I'll to" to "I'll " + "to ".repeat(6000),
            "I'll send it and call" to "I'll send it and call ".repeat(900),
            "I'll send it Friday and" to "I'll send it Friday and call you Monday ".repeat(500),
            "I'll be" to "I'll be ".repeat(2500),
            "will do" to "will do ".repeat(2500),
            "Can you" to "Can you send it, ok? ".repeat(1000),
            "12 Dec 5pm" to "12 Dec 5pm ".repeat(1800),
            "dates" to "5pm 6pm 7pm Friday Monday tomorrow ".repeat(560),
            "flight" to "IndiGo 6E-512 DEL to BOM PNR ABC123 Departure 14 Dec 2026 06:45. ".repeat(300),
            "train" to "Train 12951 PNR 4521896321 15-Dec-2026 Mumbai to Delhi. ".repeat(350),
            "hotel" to "Hotel Taj booked check-in 14 Dec check-out 16 Dec. ".repeat(380),
            "appointment" to "Appointment with Dr. Mehta on 15 Dec at 11:30 AM. ".repeat(390),
            "sentences" to "Hello there. ".repeat(1500),
            "a.a." to "a.".repeat(10_000),
            "digits" to "1".repeat(20_000),
            "1,111" to "1,111".repeat(4000),
            "Rs digits" to "Rs " + "1".repeat(19_000),
            "hotel lower case" to "hotel ".repeat(3300),
            "quoted" to "> hello there tomorrow 5pm\n".repeat(700),
            "email" to "a.b".repeat(6000) + "@x",
            "devanagari" to "क".repeat(20_000),
            "kal in devanagari" to "कल ".repeat(6000),
            "version numbers" to "v2.5.10 10.2.15.3 1.2.26 ".repeat(800),
            "numeric dates" to "03/04/2026 11-12-26 ".repeat(1000),
            "time zones" to "5pm PST 15:00 UTC+5:30 ".repeat(900),
            "wrote header" to "On Mon, Dec 7, 2026 at 5:00 PM Asha wrote:\n".repeat(400),
            "From block" to "From: Asha\nSent: Monday\nTo: me\n".repeat(600),
            "no-break spaces" to "10:30\u202FPM \u00A0 \u3000".repeat(1500),
        )
        for ((n, t) in shapes) timed(n, t, slow)
        assertEquals(emptyList(), slow)
    }

    @Test fun anExhaustedBudgetReturnsWhatWasCollectedWithoutThrowing() {
        val text = "Can you send the deck by Friday? I'll call tomorrow at 5pm. Rs 500 to Asha in Delhi.\n".repeat(200)
        val full = extract(text)
        assertTrue(full.isNotEmpty())
        Deadline.budgetMs = 0
        val before = Deadline.tripped.get()
        val partial = extract(text)
        assertEquals(before + 1, Deadline.tripped.get())
        assertTrue(partial.size < full.size, "the empty budget should cut the work short: ${partial.size} vs ${full.size}")
        assertTrue(partial.all { it.start >= 0 && it.end <= text.length })
    }

    @Test fun theDeadlineIsPerExtractionNotPerProcess() {
        Deadline.budgetMs = 0
        extract("tomorrow at 5pm")
        Deadline.budgetMs = 300
        assertEquals(1, extract("tomorrow at 5pm").dates().size)
    }

    @Test fun theGuardedViewReadsLikeTheText() {
        assertTrue(Deadline.begin())
        try {
            val s = g("hello world")
            assertEquals("hello world", s.toString())
            assertEquals('w', s[6])
            assertEquals("lo w", s.subSequence(3, 7).toString())
            assertEquals(11, s.length)
        } finally {
            Deadline.end()
        }
    }

    private companion object {
        const val LIMIT_MS = 1000L
    }
}
