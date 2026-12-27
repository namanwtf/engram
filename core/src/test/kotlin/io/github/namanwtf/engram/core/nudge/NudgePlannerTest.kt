package io.github.namanwtf.engram.core.nudge

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Spec 5.3, 6.6 and 6.9: the pure planner that turns worked-out signals into a plan of reminders to show or hold. */
class NudgePlannerTest {
    private fun fatigue(vararg streaks: Pair<String, Int>): FatigueView {
        val m = streaks.toMap()
        return FatigueView { m[it] ?: 0 }
    }

    private fun candidate(kind: String = "followup", id: String = "sg_$kind", at: Long = 1L, day: Long = 20_800L,
                          recipients: List<NudgeRecipient> = emptyList(), exempt: Boolean = false) =
        NudgeCandidate(id, kind, day, at, recipients, exempt)

    private fun plan(vararg c: NudgeCandidate, fatigue: FatigueView = fatigue(), postedToday: Int = 0, cap: Int = 4, off: Set<String> = emptySet()) =
        NudgePlanner.plan(c.toList(), fatigue, postedToday, cap, off)

    @Test fun aSignalWithNoRecipientsIsOnePlainReminder() {
        val out = plan(candidate(kind = "birthday"))
        assertEquals(1, out.size)
        assertEquals(null, out[0].personKey)
        assertFalse(out[0].sendable)
        assertEquals(NudgeVerdict.POST, out[0].verdict)
        assertEquals(NudgeId.of("sg_birthday", "birthday", 20_800L), out[0].id)
    }

    @Test fun aSendableSignalSplitsOnePerDistinctPerson() {
        val out = plan(candidate(recipients = listOf(NudgeRecipient("Asha"), NudgeRecipient("Dev"))))
        assertEquals(2, out.size)
        assertTrue(out.all { it.sendable && it.personKey != null && it.verdict == NudgeVerdict.POST })
        assertEquals(out.map { it.id }.toSet().size, 2, "each person gets their own id")
        assertEquals(NudgeId.of("sg_followup", "followup", 20_800L, NudgeId.personKey("Asha")), out.first { it.personKey == NudgeId.personKey("Asha") }.id)
    }

    @Test fun twoPeopleWhoFoldToOneKeyFallBackToOnePlainReminder() {
        // the D457/6.9 guard: two name-only "David"s cannot be told apart, so one plain reminder, never a send to the wrong David
        val out = plan(candidate(recipients = listOf(NudgeRecipient("David"), NudgeRecipient("David"))))
        assertEquals(1, out.size)
        assertEquals(null, out[0].personKey)
        assertFalse(out[0].sendable)
    }

    @Test fun peopleTheSignalCanTellApartDoNotCollapse() {
        val out = plan(candidate(recipients = listOf(NudgeRecipient("David", phone = "+1"), NudgeRecipient("David", phone = "+2"))))
        assertEquals(2, out.size, "a phone distinguishes the two Davids")
    }

    @Test fun aKindTurnedOffYieldsNothing() {
        assertTrue(plan(candidate(kind = "promise"), off = setOf("promise")).isEmpty())
    }

    @Test fun aFatiguedKindIsHeldForTheWeeklySummary() {
        val out = plan(candidate(kind = "followup"), fatigue = fatigue("followup" to 5))
        assertEquals(NudgeVerdict.HOLD, out[0].verdict)
        assertEquals(PlannedNudge.Reason.FATIGUED, out[0].reason)
    }

    @Test fun oneShortOfTheStreakStillPosts() {
        assertEquals(NudgeVerdict.POST, plan(candidate(kind = "followup"), fatigue = fatigue("followup" to 4))[0].verdict)
    }

    @Test fun exemptKindsAreNeverHeldNorCounted() {
        // a meeting, past the cap and with a long ignored streak, still shows and does not use up the cap
        val out = plan(candidate(kind = "event", exempt = true), fatigue = fatigue("event" to 9), postedToday = 10, cap = 4)
        assertEquals(NudgeVerdict.POST, out[0].verdict)
        assertEquals(PlannedNudge.Reason.FRESH, out[0].reason)
    }

    @Test fun theDailyCapHoldsTheRestButNotExemptOnes() {
        val out = plan(
            candidate(kind = "followup", id = "sg_a", at = 1L),
            candidate(kind = "event", id = "sg_b", at = 2L, exempt = true),
            fatigue = fatigue(), postedToday = 4, cap = 4,
        )
        assertEquals(NudgeVerdict.HOLD, out.first { it.signalId == "sg_a" }.verdict)
        assertEquals(PlannedNudge.Reason.OVER_CAP, out.first { it.signalId == "sg_a" }.reason)
        assertEquals(NudgeVerdict.POST, out.first { it.signalId == "sg_b" }.verdict, "the meeting shows past the cap")
    }

    @Test fun theCapCountsOnlyNonExemptThatArePosted() {
        // three non-exempt with cap 2 starting from 0: first two post, third holds; an exempt one between does not consume the cap
        val out = plan(
            candidate(kind = "followup", id = "sg_1", at = 1L),
            candidate(kind = "event", id = "sg_2", at = 2L, exempt = true),
            candidate(kind = "followup", id = "sg_3", at = 3L),
            candidate(kind = "followup", id = "sg_4", at = 4L),
            cap = 2,
        )
        assertEquals(NudgeVerdict.POST, out.first { it.signalId == "sg_1" }.verdict)
        assertEquals(NudgeVerdict.POST, out.first { it.signalId == "sg_2" }.verdict)
        assertEquals(NudgeVerdict.POST, out.first { it.signalId == "sg_3" }.verdict)
        assertEquals(NudgeVerdict.HOLD, out.first { it.signalId == "sg_4" }.verdict)
    }

    @Test fun aCapOfZeroOrAlreadyFullHoldsEveryNonExemptOne() {
        assertEquals(NudgeVerdict.HOLD, plan(candidate(kind = "followup"), cap = 0)[0].verdict)
        assertEquals(NudgeVerdict.HOLD, plan(candidate(kind = "followup"), postedToday = 9, cap = 4)[0].verdict)
        assertEquals(NudgeVerdict.POST, plan(candidate(kind = "event", exempt = true), cap = 0)[0].verdict, "a cap of zero still shows a meeting")
    }

    @Test fun oneDistinguishablePersonIsStillLostWhenAnotherCollapses() {
        // deliberate (D459): a safe single plain reminder beats guessing, even though Asha could have had her own send
        val out = plan(candidate(recipients = listOf(NudgeRecipient("David"), NudgeRecipient("David"), NudgeRecipient("Asha", phone = "+91"))))
        assertEquals(1, out.size)
        assertEquals(null, out[0].personKey)
        assertFalse(out[0].sendable)
    }

    @Test fun threeOfTheOneKeyAreOnePlainReminder() {
        val out = plan(candidate(recipients = listOf(NudgeRecipient("Mom"), NudgeRecipient("Mom"), NudgeRecipient("Mom"))))
        assertEquals(1, out.size); assertFalse(out[0].sendable)
    }

    @Test fun noCandidatesPlanNothing() = assertTrue(NudgePlanner.plan(emptyList(), fatigue(), 0).isEmpty())

    @Test fun anExemptKindTurnedOffStillYieldsNothing() {
        assertTrue(plan(candidate(kind = "event", exempt = true), off = setOf("event")).isEmpty(), "off wins over the exemption")
    }

    @Test fun theCapCanCutOffInsideOneSendableSignalsPeople() {
        // one sendable signal splitting to three people, cap 2: the first two by sorted key post, the third holds
        val out = plan(candidate(recipients = listOf(NudgeRecipient("Cy"), NudgeRecipient("Al"), NudgeRecipient("Bo"))), cap = 2)
        assertEquals(3, out.size)
        assertEquals(2, out.count { it.verdict == NudgeVerdict.POST })
        val held = out.single { it.verdict == NudgeVerdict.HOLD }
        assertEquals(NudgeId.personKey("Cy"), held.personKey, "Cy sorts last, so Cy is the one held")
        assertEquals(PlannedNudge.Reason.OVER_CAP, held.reason)
    }

    @Test fun anEmailTellsTwoSameNamedPeopleApart() {
        val out = plan(candidate(recipients = listOf(NudgeRecipient("Sam", email = "a@x.com"), NudgeRecipient("Sam", email = "b@x.com"))))
        assertEquals(2, out.size, "the folded email makes two distinct keys")
    }

    @Test fun candidatesAreOrderedByTimeThenId() {
        val out = plan(
            candidate(kind = "birthday", id = "sg_z", at = 5L),
            candidate(kind = "birthday", id = "sg_a", at = 5L),
            candidate(kind = "birthday", id = "sg_m", at = 1L),
        )
        assertEquals(listOf("sg_m", "sg_a", "sg_z"), out.map { it.signalId })
    }
}
