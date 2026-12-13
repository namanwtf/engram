package io.github.namanwtf.engram.core.matters

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GoalMatchTest {
    @Test fun theSmallWordsAndEmptyVerbsAreNotLookedFor() {
        assertEquals(listOf("q1", "launch"), GoalMatch.keywords("Finish the Q1 launch"))
        assertEquals(listOf("health"), GoalMatch.keywords("Health"))
        assertEquals(listOf("visa", "application"), GoalMatch.keywords("Visa application"))
        assertEquals(listOf("work"), GoalMatch.keywords("Work"))
        // Hinglish and Hindi: the particles go, the subject stays
        assertEquals(listOf("ghar", "shifting"), GoalMatch.keywords("ghar ki shifting karna hai"))
        assertEquals(listOf("वीज़ा"), GoalMatch.keywords("मेरा वीज़ा"))
    }

    @Test fun wordsMatchByTheirStem() {
        assertTrue(GoalMatch.sameStem("launch", "launching"))
        assertTrue(GoalMatch.sameStem("visa", "visas"))
        assertTrue(GoalMatch.sameStem("apply", "application"))
        assertFalse(GoalMatch.sameStem("visa", "visit"))
        assertFalse(GoalMatch.sameStem("launch", "lunch"))
        // short words and words with digits are equal or nothing
        assertFalse(GoalMatch.sameStem("q1", "q2"))
        assertFalse(GoalMatch.sameStem("gym", "gyms"))
    }

    @Test fun aGoalMatchesTheTitleOrTheText() {
        assertEquals(1.0, GoalMatch.score("Visa application", "", "The visa applications open on Monday, bring two photos"))
        assertEquals(1.0, GoalMatch.score("Finish the Q1 launch", "Q1 launch checklist", ""))
        // half the words of a two-word goal is enough; none is nothing
        assertEquals(0.5, GoalMatch.score("Finish the Q1 launch", "", "Launching the new menu at the cafe"))
        assertEquals(0.0, GoalMatch.score("Visa application", "", "Lunch with Ravi on Friday"))
        // a third of a three-word goal is not
        assertEquals(0.0, GoalMatch.score("Marathon training plan Pune", "", "Pune trip"))
        assertEquals(1.0, GoalMatch.score("Health", "", "Health checkup booked for Saturday"))
    }

    @Test fun hindiAndHinglishMatchToo() {
        assertEquals(1.0, GoalMatch.score("मेरा वीज़ा", "", "वीज़ा के लिए दस्तावेज़ कल जमा करने हैं"))
        assertEquals(1.0, GoalMatch.score("ghar ki shifting karna hai", "", "Shifting ke liye packers ko call kiya, ghar ka saaman kal"))
        assertEquals(0.0, GoalMatch.score("ghar ki shifting karna hai", "", "kal office jaana hai"))
    }
}
