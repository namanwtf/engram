package io.github.namanwtf.engram.ai

import io.github.namanwtf.engram.core.ai.AiErrorKind
import io.github.namanwtf.engram.core.ai.DigestRun
import io.github.namanwtf.engram.core.ai.DigestWork
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** D390: the queue works only while Engram is open, unlocked and the switch is on, twenty requests per opening at most. */
@OptIn(ExperimentalCoroutinesApi::class)
class DigestQueueTest {
    /** A worker that pretends [waiting] captures wait and asks about as many as the budget allows, one per request. */
    private class Fake(var waiting: Int) : DigestWorker {
        val budgets = ArrayList<Int>()
        var asked = 0
        var hold: CompletableDeferred<Unit>? = null
        var stopWith: AiErrorKind? = null
        var cancelled = 0

        override suspend fun run(budget: Int, doing: (String?) -> Unit): DigestRun {
            budgets += budget
            var n = 0
            try {
                while (n < budget && waiting > 0) {
                    doing("item-$n")
                    hold?.await()
                    stopWith?.let { return DigestRun(n + 1, it) }
                    n++; waiting--; asked++
                    doing(null)
                }
            } catch (e: CancellationException) {
                cancelled++
                throw e
            }
            return DigestRun(n)
        }
    }

    /** Lets the queue's settle delay pass and runs what is due (its coroutines are background ones, which advanceUntilIdle skips). */
    private fun TestScope.settle() { advanceTimeBy(1_000); runCurrent() }

    private class Rig(scope: TestScope, val worker: Fake) {
        val active = MutableStateFlow(false)
        val nudges = MutableSharedFlow<Any?>(extraBufferCapacity = 8)
        var runs = 0
        val queue = DigestQueue(scope.backgroundScope, active, nudges, worker, settleMs = 10, afterRun = { runs++ })
    }

    @Test fun nothingRunsUntilOpenAndAtMostTwentyPerOpening() = runTest {
        val r = Rig(this, Fake(waiting = 50))
        r.nudges.emit(Unit); settle()
        assertTrue(r.worker.budgets.isEmpty(), "closed, locked or switched off: nothing is asked")
        r.active.value = true; settle()
        assertEquals(DigestWork.PER_OPENING, r.worker.asked)
        assertEquals(0, r.queue.budgetLeft)
        // more captures come in: no more requests in this opening
        r.nudges.emit(Unit); settle()
        assertEquals(DigestWork.PER_OPENING, r.worker.asked)
        // left and opened again: twenty more
        r.active.value = false; settle()
        r.active.value = true; settle()
        assertEquals(2 * DigestWork.PER_OPENING, r.worker.asked)
    }

    @Test fun theCloudSwitchLetsARunGoAndStartsAgainOnlyAfterIt() = runTest {
        val r = Rig(this, Fake(waiting = 3))
        r.worker.hold = CompletableDeferred()
        r.active.value = true; settle()
        assertTrue(r.queue.state.value.running)
        // "Let Atom use a cloud model" changed while a request waited: that run is let go, and one run goes again
        r.queue.restart(); settle()
        assertEquals(1, r.worker.cancelled)
        assertEquals(listOf(DigestWork.PER_OPENING, DigestWork.PER_OPENING), r.worker.budgets, "the second run starts once the first is over")
        r.worker.hold!!.complete(Unit); settle()
        assertEquals(3, r.worker.asked)
        // a run that stopped for good (not set up for on-device AI) may go again after the switch changes
        r.worker.waiting = 2; r.worker.stopWith = AiErrorKind.CLOUD_REFUSED
        r.nudges.emit(Unit); settle()
        val before = r.worker.budgets.size
        r.worker.stopWith = null
        r.nudges.emit(Unit); settle()
        assertEquals(before, r.worker.budgets.size, "stopped for good in this opening")
        r.queue.restart(); settle()
        assertEquals(before + 1, r.worker.budgets.size)
        // switched off or Engram closed: nothing starts
        r.active.value = false; settle()
        r.queue.restart(); settle()
        assertEquals(before + 1, r.worker.budgets.size)
    }

    @Test fun theBudgetIsSharedByTheRunsOfOneOpening() = runTest {
        val r = Rig(this, Fake(waiting = 5))
        r.active.value = true; settle()
        assertEquals(5, r.worker.asked)
        r.worker.waiting = 30
        r.nudges.emit(Unit); settle()
        assertEquals(listOf(20, 15), r.worker.budgets)
        assertEquals(20, r.worker.asked)
        assertEquals(2, r.runs)
    }

    @Test fun leavingLockingOrTheSwitchPausesAtOnceAndOpeningResumes() = runTest {
        val r = Rig(this, Fake(waiting = 3))
        r.worker.hold = CompletableDeferred()
        r.active.value = true; settle()
        assertTrue(r.queue.state.value.running)
        assertEquals("item-0", r.queue.state.value.doing)
        // the switch turned off (AiModel tells the queue first), or Engram left the foreground or locked
        r.queue.pause()
        settle()
        assertEquals(1, r.worker.cancelled, "the run, and with it the binding, is cancelled")
        assertFalse(r.queue.state.value.running)
        assertNull(r.queue.state.value.doing)
        assertEquals(0, r.worker.asked)
        r.active.value = false; settle()
        r.nudges.emit(Unit); settle()
        assertEquals(1, r.worker.budgets.size, "paused: a change starts nothing")
        // opened again: it goes on where it stopped
        r.worker.hold = null
        r.active.value = true; settle()
        assertEquals(3, r.worker.asked)
        assertEquals(0, r.worker.waiting)
    }

    @Test fun goingToTheBackgroundCancelsTheRun() = runTest {
        val r = Rig(this, Fake(waiting = 3))
        r.worker.hold = CompletableDeferred()
        r.active.value = true; settle()
        r.active.value = false; settle()
        assertEquals(1, r.worker.cancelled)
        assertFalse(r.queue.state.value.running)
    }

    @Test fun aProvidersErrorIsNotRetriedInTheSameOpening() = runTest {
        val r = Rig(this, Fake(waiting = 3))
        r.worker.stopWith = AiErrorKind.CLOUD_REFUSED
        r.active.value = true; settle()
        assertEquals(1, r.worker.budgets.size)
        r.nudges.emit(Unit); settle()
        assertEquals(1, r.worker.budgets.size, "Atom not set up: not asked again until the next opening")
        r.worker.stopWith = null
        r.active.value = false; settle()
        r.active.value = true; settle()
        assertEquals(2, r.worker.budgets.size)
        assertEquals(3, r.worker.asked)
    }

    @Test fun aFailingWorkerDoesNotTakeTheAppDown() = runTest {
        val boom = object : DigestWorker {
            var calls = 0
            override suspend fun run(budget: Int, doing: (String?) -> Unit): DigestRun { calls++; throw IllegalStateException("database") }
        }
        val active = MutableStateFlow(true)
        val q = DigestQueue(backgroundScope, active, MutableSharedFlow(), boom, settleMs = 10)
        settle()
        assertEquals(1, boom.calls)
        q.kick(); settle()
        assertEquals(1, boom.calls)
        assertFalse(q.state.value.running)
    }
}
