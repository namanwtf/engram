package io.github.namanwtf.engram.core.matters

import io.github.namanwtf.engram.core.model.CaptureSource
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The ranking on made-up things, with a fixed clock: Friday 11 December 2026, 10:00 in Kolkata. */
class RankerTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private fun at(d: Int, h: Int = 10) = ZonedDateTime.of(2026, 12, d, h, 0, 0, 0, zone).toInstant().toEpochMilli()
    private val now = at(11)
    private val tuesday = at(8)
    private val asha = ImportantPerson("p1", "Asha", "e1", setOf("asha", "asha sharma"))
    private val visa = Goal("g1", "Visa application", null, at(1))
    private val ctx = RankContext(now, zone, listOf(asha), listOf(visa))

    private fun why(c: Candidate, context: RankContext = ctx) = Ranker.score(c, context).reasons.map { Reasons.english(it, now, zone) }

    @Test fun everyShownThingSaysWhyInPlainWords() {
        val reply = Candidate(Shown.REPLY_OWED, "i1", "Reply to Asha Sharma", "Can you check the visa form?", people = listOf("Asha Sharma"), fromFirst = true,
            createdAt = tuesday, loop = Loop(LoopType.REPLY_OWED, tuesday, "Asha Sharma"), base = 0.6)
        // strongest first: the person (0.35), three days of waiting (0.21), half the goal's words (0.15)
        assertEquals(listOf("From Asha (important to you)", "You owe a reply since Tuesday", "About your goal: Visa application"), why(reply))

        val due = Candidate(Shown.FOLLOW_UP, "i2", "Send the deck", createdAt = at(10), due = Due(at(12, 9)), loop = Loop(LoopType.PROMISED, at(10)))
        assertEquals(listOf("Due tomorrow", "You promised this yesterday"), why(due))

        val about = Candidate(Shown.ITEM, "i3", "Dinner plan", "Dinner with Asha and Ravi", people = listOf("Ravi", "Asha"), createdAt = at(11, 8))
        assertEquals("About Asha (important to you)", why(about).first())
        assertTrue("New today" in why(about))

        val late = Candidate(Shown.FOLLOW_UP, "i4", "Pay the rent", createdAt = at(1), due = Due(tuesday), loop = Loop(LoopType.PROMISED, at(1)))
        assertEquals("Overdue since Tuesday", why(late).first())
        assertEquals("You promised this on 1 Dec", why(late)[1])

        val trip = Candidate(Shown.TRAVEL, "i5", "Flight to Pune", createdAt = at(5), due = Due(at(12, 7), event = true), base = 0.85)
        assertEquals(listOf("Coming up tomorrow"), why(trip))

        val theirs = Candidate(Shown.FOLLOW_UP, "i6", "Ravi sends the invoice", createdAt = at(9), loop = Loop(LoopType.THEY_PROMISED, at(9), "Ravi"))
        assertEquals("Ravi promised this on Wednesday", why(theirs).first())
    }

    @Test fun anImportantPersonAndAGoalLiftAThingAboveTheRest() {
        val plain = Candidate(Shown.FOLLOW_UP, "a", "Call the plumber", createdAt = at(9), loop = Loop(LoopType.PROMISED, at(9)), base = 0.38)
        val fromAsha = plain.copy(itemId = "b", title = "Call Asha back", people = listOf("Asha"), fromFirst = true)
        val visaThing = plain.copy(itemId = "c", title = "Book the visa appointment")
        val ranked = Ranker.rank(listOf(plain, fromAsha, visaThing), ctx) { it }.map { it.first.itemId }
        assertEquals(listOf("b", "c", "a"), ranked)
        // without anything set, the engine's own order stands
        val bare = RankContext(now, zone)
        val s1 = Ranker.score(Candidate(Shown.TRAVEL, "x", "Trip", createdAt = at(1), base = 0.9), bare).value
        val s2 = Ranker.score(Candidate(Shown.TRAVEL, "y", "Trip", createdAt = at(1), base = 0.5), bare).value
        assertTrue(s1 > s2)
    }

    @Test fun anEndedGoalNoLongerCounts() {
        val ended = RankContext(now, zone, goals = listOf(visa.copy(endsAt = at(10, 23))))
        val c = Candidate(Shown.ITEM, "i", "Visa photos", createdAt = at(1))
        assertEquals(null, Ranker.goalMatch(c, ended))
        val running = RankContext(now, zone, goals = listOf(visa.copy(endsAt = at(11, 23))))
        assertEquals("g1", Ranker.goalMatch(c, running)?.first?.id)
    }

    @Test fun theSentenceModelCanFindAGoalTheWordsMiss() {
        val c = Candidate(Shown.ITEM, "i", "Embassy appointment", "Biometrics at VFS on Monday", createdAt = at(1))
        assertEquals(null, Ranker.goalMatch(c, ctx))
        val withModel = RankContext(now, zone, goals = listOf(visa), similarity = { id, g -> if (id == "i" && g.id == "g1") 0.72f else 0.1f })
        val (g, s) = Ranker.goalMatch(c, withModel)!!
        assertEquals("g1", g.id)
        assertEquals(0.72, s, 1e-6)
        assertEquals("About your goal: Visa application", why(c, withModel).first())
        // below the line it is no match
        assertEquals(null, Ranker.goalMatch(c, RankContext(now, zone, goals = listOf(visa), similarity = { _, _ -> 0.5f })))
    }

    @Test fun theFeaturesOfATapAreItsPersonAppKindAndGoal() {
        val c = Candidate(Shown.REPLY_OWED, "i", "Visa form", people = listOf("Asha Sharma"), app = "com.whatsapp", source = CaptureSource.NOTIFICATION, createdAt = at(1))
        assertEquals(
            listOf(Feature(FeatureType.PERSON, "asha sharma"), Feature(FeatureType.APP, "com.whatsapp"), Feature(FeatureType.KIND, Shown.REPLY_OWED), Feature(FeatureType.GOAL, "g1")),
            Ranker.features(c, ctx),
        )
        // no app: the source stands for it
        assertEquals(Feature(FeatureType.APP, "source:screenshot"), Ranker.features(c.copy(app = null, source = CaptureSource.SCREENSHOT, people = emptyList()), ctx).first())
    }

    @Test fun reasonsWordDaysPlainly() {
        assertEquals("today", Reasons.day(at(11, 18), now, zone))
        assertEquals("yesterday", Reasons.day(at(10), now, zone))
        assertEquals("Monday", Reasons.day(at(14), now, zone))
        assertEquals("25 Dec", Reasons.day(at(25), now, zone))
        val s = Score(1.0, listOf(Reason(ReasonKind.GOAL, "Health", weight = 0.3), Reason(ReasonKind.DUE, at = at(12), weight = 0.25), Reason(ReasonKind.NEW_TODAY, weight = 0.1)))
        assertEquals("About your goal: Health · Due tomorrow", Reasons.line(s, now, zone))
    }

    @Test fun rankingThreeHundredThingsAgainstFiftyGoalsIsQuick() {
        val now = 1_765_000_000_000L
        val goals = (1..50).map { Goal("G$it", "Project ${listOf("alpha", "kestrel", "marathon", "visa", "garden")[it % 5]} milestone $it planning", null, 0L) }
        val long = (1..900).joinToString(" ") { "word$it lorem ipsum dolor kestrel" }
        val cs = (1..300).map { i ->
            Candidate(Shown.ITEM, "I$i", "Thing $i about the kestrel milestone", text = if (i % 3 == 0) long else "short text $i about visa planning", createdAt = now - i * 60_000L)
        }
        val ctx = RankContext(now, java.time.ZoneId.of("Asia/Kolkata"), goals = goals)
        Ranker.rank(cs.take(10), ctx) { it } // warm up
        val started = System.nanoTime()
        val ranked = Ranker.rank(cs, ctx) { it }
        val ms = (System.nanoTime() - started) / 1_000_000
        assertEquals(300, ranked.size)
        assertTrue(ranked.first().second.reasons.any { it.kind == ReasonKind.GOAL })
        assertTrue(ms < 3_000, "300 things against 50 goals took $ms ms")
    }
}
