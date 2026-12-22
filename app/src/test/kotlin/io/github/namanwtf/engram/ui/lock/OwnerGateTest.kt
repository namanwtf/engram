package io.github.namanwtf.engram.ui.lock

import io.github.namanwtf.engram.ui.state.AuthProblem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * "Confirm it's you" before a change that gives lasting access (D436): asked only when opening Engram did not check the person, and
 * only a check that succeeded lets the change through; backing out or a failure never does, not even later.
 */
class OwnerGateTest {
    private var covered = false
    private var checks = 0
    /** How the check answers at once: null shows the prompt (the answer comes through [OwnerGate.answered]). */
    private var atOnce: Boolean? = null
    private val gate = OwnerGate({ covered }) { proceed, fail ->
        checks++
        when (atOnce) { true -> proceed(); false -> fail(); null -> Unit }
    }
    private var done = 0
    private fun change() = gate.run { done++ }

    @Test fun coveredRunsAtOnceWithoutACheck() {
        covered = true
        change()
        assertEquals(1, done)
        assertEquals(0, checks)
    }

    @Test fun noScreenLockGoesOnAndAFailedCheckNever() {
        atOnce = true
        change()
        assertEquals(1, done, "D20: nobody to ask")
        atOnce = false
        change()
        gate.answered(AuthOutcome.Success) // nothing waits any more
        assertEquals(1, done, "a check that cannot be done is not a pass")
        assertEquals(2, checks)
    }

    @Test fun onlyASuccessfulPromptLetsItThrough() {
        change()
        assertEquals(0, done, "waits for the prompt")
        gate.answered(AuthOutcome.Cancelled)
        assertEquals(0, done, "backed out")
        gate.answered(AuthOutcome.Success)
        assertEquals(0, done, "the cancelled change does not come back")
        change()
        gate.answered(AuthOutcome.Failed(AuthProblem.LOCKED_OUT))
        assertEquals(0, done)
        change()
        gate.answered(AuthOutcome.Success)
        assertEquals(1, done)
        gate.answered(AuthOutcome.Success)
        assertEquals(1, done, "once")
    }

    @Test fun takingAccessAwayNeverAsks() {
        val set = mutableListOf<Boolean>()
        gate.grant(false) { set += it }
        assertEquals(listOf(false), set)
        assertEquals(0, checks)
        gate.grant(true) { set += it }
        assertEquals(1, checks, "giving access asks")
        assertEquals(listOf(false), set)
        gate.answered(AuthOutcome.Success)
        assertEquals(listOf(false, true), set)
    }

    @Test fun aScreensOtherUseOfThePromptGetsItsOwnAnswers() {
        val other = mutableListOf<AuthOutcome>()
        answerTo(gate, AuthOutcome.Success, other::add)
        assertEquals(listOf<AuthOutcome>(AuthOutcome.Success), other, "nothing waits: the unlock's answer")
        assertEquals(0, done)
        assertFalse(gate.waiting)
        change()
        assertTrue(gate.waiting)
        answerTo(gate, AuthOutcome.Success, other::add)
        assertEquals(1, done, "the change waited for this answer")
        assertEquals(1, other.size, "and the unlock did not get it")
        assertFalse(gate.waiting)
        change()
        answerTo(gate, AuthOutcome.Cancelled, other::add)
        assertEquals(1, done)
        assertEquals(1, other.size)
        answerTo(null, AuthOutcome.Cancelled, other::add)
        assertEquals(2, other.size)
    }

    @Test fun theRules() {
        assertTrue(needsOwnerCheck(covered = false))
        assertFalse(needsOwnerCheck(covered = true))
        assertTrue(passed(AuthOutcome.Success))
        assertFalse(passed(AuthOutcome.Cancelled))
        for (p in AuthProblem.entries) assertFalse(passed(AuthOutcome.Failed(p)), p.name)
        // Allow on another app's approval: asked unless the memory was opened through a check, or this screen just checked the person
        assertFalse(allowCovered(openedThroughACheck = false, checkedHere = false))
        assertTrue(allowCovered(openedThroughACheck = false, checkedHere = true))
        assertTrue(allowCovered(openedThroughACheck = true, checkedHere = false))
    }

    /** What every gate counts as a check by default: only a checked opening of the session open now. */
    @Test fun theDefaultIsACheckedOpeningOfThisSession() {
        var open: Any? = null
        val session = CheckedSession { open }
        assertFalse(openedThroughACheck(null), "no app to ask: not covered")
        assertFalse(openedThroughACheck(session), "locked")
        open = Any()
        assertFalse(openedThroughACheck(session), "opened without a check")
        session.openedViaCheck()
        assertTrue(openedThroughACheck(session))
        open = null
        assertFalse(openedThroughACheck(session), "locked again")
        open = Any()
        assertFalse(openedThroughACheck(session), "the next opening is a new session")
        session.openedViaCheck(); open = null; session.openedViaCheck(); open = Any()
        assertFalse(openedThroughACheck(session), "a check made while locked counts for nothing")
    }

    /** The one prompt of a screen: its answer goes to the gate while a change waits, else to the screen's own use. */
    @Test fun aRouterSendsEachAnswerWhereItBelongs() {
        val other = mutableListOf<AuthOutcome>()
        var asked = 0
        val router = PromptRouter({ false }, { _, _, _ -> asked++ }) { other += it }
        var made = 0
        assertFalse(router.answered(AuthOutcome.Success), "nothing waits: the screen's own answer")
        assertEquals(listOf<AuthOutcome>(AuthOutcome.Success), other)
        router.gate.run { made++ }
        assertEquals(1, asked)
        assertTrue(router.answered(AuthOutcome.Success), "the gate's")
        assertEquals(1, made)
        assertEquals(1, other.size)
        router.gate.run { made++ }
        assertTrue(router.answered(AuthOutcome.Cancelled))
        assertEquals(1, made)
        assertEquals(1, other.size)
    }
}
